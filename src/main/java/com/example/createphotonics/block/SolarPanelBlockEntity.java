package com.example.createphotonics.block;

import com.example.createphotonics.PhotonicsConfig;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 光伏板方块实体（基础板 / 高效板共用）。
 *
 * 发电：基础功率 × 太阳系数 × 天空光系数 × 天气系数
 *   - 基础板 40 FE/t，高效板 80 FE/t
 *   - 太阳系数 = sin(π × dayTime / 12000)，夜晚 0；天气 晴 1.0 / 雨 0.30 / 雷暴 0.15（PhotonicsConfig）
 *
 * 阵列（自动分段）：
 *   - 同类型面板水平相邻就连成一片，但整片会按上限（基础 1×2，高效 2×3，宽深可互换）自动切成若干"子阵列"
 *   - 切分按坐标顺序（x 优先，其次 z）贪心：先来的板子留在原阵列里，
 *     会让外接矩形超限的板子被分出去，自己另起一个子阵列
 *   - 每个子阵列都是合法的、都在正常发电，互不影响；边框画在子阵列的边界上
 *   - 每个子阵列有自己的能量池，存在它坐标最小的那块（阵列原点）里
 *   - 任意一块都能对外提供同一个能量能力 → 以后接电动机/导线接哪块都行
 *   - 整片连通区域超过 {@link #MAX_REGION} 时不再切分，整片置 {@link Status#OVERSIZED} 并停发
 *
 * 性能约定：阵列成员表是**缓存**，只在放置 / 破坏 / 邻居变化时失效，
 * 不允许在 tick 循环里无条件重扫（那会让每个方块实体每 4 tick 各跑一次完整 BFS）。
 */
public class SolarPanelBlockEntity extends BlockEntity implements IHaveGoggleInformation {

    /** 计算间隔（tick） */
    public static final int UPDATE_INTERVAL = 4;
    /** 流量统计窗口（以 UPDATE_INTERVAL 计），5 次 = 20 tick = 1 秒 */
    private static final int FLOW_WINDOW = 5;
    /** 无变化时的同步检查间隔（以 UPDATE_INTERVAL 计）；命中后还要过一次能量阈值才真的发包 */
    private static final int IDLE_SYNC_TICKS = 5;
    /** 原点向客户端发同步包的最小间隔（tick）：goggle 数字 ~2 次/秒更新即可 */
    private static final int SYNC_MIN_TICKS = 10;
    /** 相邻储能的能力缓存复核周期（tick）：期间完全走缓存，不做 capability 查询与模拟 */
    private static final int SINK_RECHECK_TICKS = 200;
    /**
     * 天空光采样周期（tick，0.6.4 用户同意由 20 放宽到 200）。
     *
     * <p>近处屋顶/遮挡变化由 {@code neighborChanged} 立即失效缓存；这里只兜"更高处/远处"的
     * 低频变化，200 tick（10 秒）足够。遮挡（{@code occlusionAt}）仍是 20 tick。
     */
    private static final int SKY_SAMPLE_TICKS = 200;
    /** 群系采样周期（tick）：registry 查询最贵，且群系在方块存在期间几乎不变 */
    private static final int BIOME_SAMPLE_TICKS = 100;
    /**
     * 遮挡采样周期（tick）。
     *
     * <p>近处变化由 {@code neighborChanged} 主动失效，所以这里只需兜底
     * 「更高处搭屋顶」「远处拆遮挡」这类不触发本块邻居更新的变化。
     * 20 tick = 1 秒，比结算间隔 4 tick 宽 5 倍，但数值长期一致。
     */
    private static final int OCCLUSION_SAMPLE_TICKS = 20;
    /**
     * Sable 投影：**不在结构内**时的复核周期（tick）。
     *
     * <p>普通世界里的面板全部返回 null，却每次都要两次反射调用。100 tick = 5 秒足够 ——
     * 结构覆盖到本块时方块状态会变化并触发邻居更新，那条路径会立即失效本缓存。
     */
    private static final int SABLE_ABSENT_RECHECK_TICKS = 100;
    /**
     * Sable「是否在结构内」的复核周期（tick）。
     *
     * <p>成员身份只在**装配/拆卸**时变化，而这两条路径都会让方块邻居变化 →
     * {@link #invalidateNeighborCaches()} 立刻清掉缓存。所以 20 tick（1 秒）纯属兜底，
     * 没必要每 4 tick 就向 Sable 问一次 {@code getContaining}。
     */
    private static final int SABLE_SUBLEVEL_RECHECK_TICKS = 20;
    /**
     * 阵列缓存自愈周期（tick）。
     *
     * 阵列成员只在「放置 / 破坏 / 邻居变化」时被主动失效，正常情况下走缓存、稳态零扫描。
     * 这里留一个低频心跳，专门兜住「跨区块的阵列因为一侧区块重新加载而应当合流」这类
     * 没有事件可监听的变化。40 tick = 2 秒，是显示滞后与自愈速度的折中。
     */
    private static final int SUBARRAY_REFRESH_TICKS = 40;
    /**
     * 连通区域硬上限（块）。
     *
     * 注意这**不是**阵列上限（阵列上限是子阵列的 1×2 / 2×3）。这里只防病态结构：
     * 超过就给整片置 OVERSIZED，而不是像以前那样按 BFS 顺序静默截断 ——
     * 截断位置依赖起点，会让同一片区域在不同面板上算出不同的子阵列。
     */
    private static final int MAX_REGION = 1088;

    public enum Status {
        RUNNING, NIGHT, BLOCKED, OVERSIZED
    }

    /** 一次连通扫描的结果：成员、最小坐标块、外接矩形宽深、是否因超上限被截断 */
    public record ArrayScan(List<BlockPos> members, BlockPos master, int width, int depth, boolean truncated) {
        public int size() {
            return members.size();
        }
    }

    /**
     * 切分后的一个子阵列（宽深一定在上限内）。
     *
     * {@code oversized} = 整片连通区域超过了 {@link #MAX_REGION}，此时不再切分，
     * 而是把整片作为一个"不合法的子阵列"返回，让上层置 {@link Status#OVERSIZED} 并停发。
     */
    public record SubArray(List<BlockPos> members, BlockPos master, int width, int depth, boolean oversized) {
        public int size() {
            return members.size();
        }
    }

    private int energy;
    private int currentRate;
    private Status status = Status.NIGHT;
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("create_photonics/panel");
    /** 0 = 地面面板已记录，1 = 结构面板已记录（各打一次，便于对照） */
    private static final boolean[] loggedSample = new boolean[2];
    // ---- 同步：只在数值真的变化时发包
    private int syncIdle;
    private int lastSyncedRate = Integer.MIN_VALUE;
    private int lastSyncedStatus = -1;
    private int lastSyncedEnergy = -1;
    /**
     * 上次同步出去的阵列规模。
     *
     * <p>必须参与差分判定：拼板/拆板后 {@code invalidateArray()} 只清缓存，
     * 若规模变了而 rate/status/energy 没变，客户端 tooltip 会一直显示旧的成员数。
     */
    private int lastSyncedArraySize = -1;
    /** 阵列原点（同步给客户端；goggle 在成员上读原点 BE 的同步字段） */
    @org.jetbrains.annotations.Nullable
    private BlockPos originPos;
    /** 上次同步给客户端的：原点 / 阵列宽深（成员只在形状或原点变化时发包） */
    @org.jetbrains.annotations.Nullable
    private BlockPos lastSyncedOrigin;
    private int lastSyncedArrayW = -1;
    private int lastSyncedArrayD = -1;
    /** 原点上次向客户端发包的 gameTime（同步节流） */
    private long lastBlockUpdateTick = Long.MIN_VALUE;

    // ---- 标脏：只在数值真的变化时 setChanged，避免区块永久 unsaved、存档反复重写
    private int lastMarkedRate = Integer.MIN_VALUE;
    private Status lastMarkedStatus;

    private SubArray cachedSub;
    private long cachedSubBorn = Long.MIN_VALUE;

    // ---- 相邻输出：能力缓存，避免每 4 tick 轮询 6 面
    private final IEnergyStorage[] sinkCache = new IEnergyStorage[6];
    private final BlockPos[] sinkPos = new BlockPos[6];
    private final long[] sinkTick = new long[6];
    private final boolean[] sinkKnown = new boolean[6];

    // ---- 采样缓存：把「逐块逐周期采样」降为「按需重采」
    private float cachedSky;
    private BlockPos cachedSkyPos;
    private long cachedSkyTick = Long.MIN_VALUE;
    private float cachedBiome;
    private BlockPos cachedBiomePos;
    private long cachedBiomeTick = Long.MIN_VALUE;
    private float cachedAltitude;
    private int cachedAltitudeY = Integer.MIN_VALUE;
    private int cachedAltitudeTop = Integer.MIN_VALUE;

    /**
     * 遮挡缓存。
     *
     * <p>与 {@link #cachedSky} 是**两份独立缓存**，刻意不合并：天空光采的是
     * {@code samplePos.above()}，遮挡采的是「面板朝外那一格」，侧放板两者不是同一格。
     * 合并会改变侧放板的采样位置 → 改变发电数值，那属于产品决策而不是优化。
     *
     * <p>失效由 {@code SolarPanelBlock#neighborChanged} 主动触发，这里的 TTL 只兜底
     * 「远方搭了屋顶」这类不会让本块收到邻居更新的变化。
     */
    private float cachedOcclusion = 1.0F;
    private BlockPos cachedOcclusionPos;
    private Direction cachedOcclusionFacing;
    private long cachedOcclusionTick = Long.MIN_VALUE;

    /**
     * Sable 投影结果缓存。
     *
     * <p>为什么按结果分档 TTL：普通世界里的面板**全部**返回 null，却每次都要付两次
     * {@code Method.invoke}。地面板占绝大多数，让它们的复核周期长到 100 tick，
     * 就把反射开销降到 1/25；而结构内的面板会随结构移动，必须保持每周期复核。
     */
    private Vec3 cachedSableWorld;
    private long cachedSableTick = Long.MIN_VALUE;
    /**
     * 所属子世界的**不透明句柄**（compat 层给的，主代码不解析）。
     *
     * <p>与 {@link #cachedSableWorld} 分开缓存：身份按 20 tick 复核，
     * 投影按 4 tick 复核 —— 问 Sable"我在哪个结构里"比"我投影到哪"更贵，
     * 而它的答案几乎不变。
     */
    private Object cachedSableSubLevel;
    private long cachedSableSubLevelTick = Long.MIN_VALUE;

    /**
     * 双玻组件"基底"判定缓存：正下方是否为「完整且非玻璃」的方块。
     *
     * <p>{@code null} = 未算过。失效点是 {@link #invalidateNeighborCaches()}，
     * 由 {@code neighborChanged} 触发 —— 正下方那一格变了必然走到那里，
     * 所以不需要每周期重查，也不需要 TTL。
     */
    private Boolean cachedSolidOpaqueFloor;

    // ---- 眼镜面板：只有这些同步字段，客户端零世界查询
    /*
     * 为什么要同步这些值，而不是让客户端自己算：
     * 眼镜 tooltip 是**客户端**每帧渲染的回调。客户端若调 subArray() 会跑 BFS，
     * 而服务器上阵列常跨区块 —— 客户端本地只加载了一部分，scan() 被 isLoaded 截断，
     * 玩家会看到「1 / 64 块」这种假数据。所以规模、池量、原点身份、总发电
     * 一律由服务端算好、随 BE 同步下发，客户端只做读取与排版。
     *
     * 也不能让客户端读 type().bufferCapacity()：那是 COMMON 配置的派生值，
     * 两端各读本地 toml，服务端调过参数后客户端显示会漂移。
     */
    private int syncArraySize = 1;
    private int syncArrayW = 1;
    private int syncArrayD = 1;
    private int syncPoolEnergy;
    private int syncPoolCap;
    private boolean syncIsMaster;
    /** 整片阵列总发电；只有 master 负责计算并写回所有成员 */
    private int syncTotalRate;

    /** 本块精确发电（FE/t，未取整）：原点聚合时用它，避免整数加总与真实电量不符 */
    private float currentRateExact;

    /** 阵列精确总发电（FE/t，一位小数显示） */
    private float syncTotalRateExact;

    /** 上次同步出去的遮挡系数（幕墙眼镜面板显示用） */
    private float lastSyncedOcclusion = -1.0F;
    private float lastSyncedTotalExact = -1.0F;

    // P1-3（0.6.1）：原点上次广播给成员的聚合值（用于节流判断；哨兵值保证首次必广播）
    private int lastBroadcastTotal = Integer.MIN_VALUE;
    private int lastBroadcastPool = Integer.MIN_VALUE;
    private int lastBroadcastSize = -1;
    private float lastBroadcastExact = -1.0F;
    private float lastBroadcastOcclusion = -1.0F;
    private Status lastBroadcastAgg;
    /** 整片阵列的聚合状态（任一被挡即 BLOCKED）；同样由 master 写回 */
    private Status syncAggStatus = Status.NIGHT;
    /** 原点写回聚合数据后置位：让成员立刻发包，否则客户端只看到旧的总发电/池电量 */
    private boolean aggregateDirty;

    /** 板子自带的接线盒（配方里就吃了一个），可以直接被扳手连成电能节点 */
    private int flowWindowPushes;
    private int movedInWindow;
    private int flowRate;
    private int lastSyncedFlow;

    public SolarPanelBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.SOLAR_PANEL_BE.get(), pos, state);
    }

    public SolarPanelType type() {
        Block b = getBlockState().getBlock();
        return b instanceof SolarPanelBlock panel ? panel.type() : SolarPanelType.BASIC;
    }

    // ---------------------------------------------------------------- 阵列扫描 / 切分

    /**
     * 从 pos 出发在"板面所在平面"内洪水填充，收集同类型、同朝向的整片阵列。
     * 平放（FACING=UP）在 XZ 平面找邻居；贴墙板在垂直于板面法线的平面内找邻居。
     */
    public static ArrayScan scan(Level level, BlockPos pos) {
        BlockState seedState = level.getBlockState(pos);
        if (!(seedState.getBlock() instanceof SolarPanelBlock)) {
            // 防御：种子不是面板时直接返回单块。
            // 否则 self 会取到空气，而 ns.is(air) 对相邻空气恒为真，
            // 洪水填充会把一整片空气当成"同种方块"扫到上限，返回一个完全虚构的阵列。
            BlockPos single = pos.immutable();
            return new ArrayScan(List.of(single), single, 1, 1, false);
        }
        Block self = seedState.getBlock();
        Direction facing = seedState.getValue(SolarPanelBlock.FACING);
        // 玻璃幕墙是满格立方体：6 向都算连通（不同高度也能连成一片）。
        // 其它面板是薄板，只能沿板面 4 向连 —— 保持原 planeAxes 语义。
        boolean cubeLike = seedState.getBlock() instanceof SolarPanelBlock panel
                && panel.type() == SolarPanelType.GLASS_CURTAIN;
        Direction[] axes = cubeLike ? Direction.values() : planeAxes(facing);

        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(pos);
        seen.add(pos);
        BlockPos master = pos;
        int minX = pos.getX(), maxX = pos.getX();
        int minY = pos.getY(), maxY = pos.getY();
        int minZ = pos.getZ(), maxZ = pos.getZ();

        int scanned = 0;
        boolean truncated = false;
        while (!queue.isEmpty()) {
            if (scanned >= MAX_REGION) {
                // 队列里还有节点 → 说明连通区域比硬上限还大，标记截断（结果与起点无关）
                truncated = true;
                break;
            }
            BlockPos p = queue.poll();
            scanned++;
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY());
            maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
            if (isEarlierOrigin(p, master)) {
                master = p;
            }
            for (Direction d : axes) {
                BlockPos n = p.relative(d);
                // 必须先用 isLoaded 判断：Level.getBlockState 在未加载区块上会同步拉取区块，
                // 在存档/关闭阶段这么做会和区块 IO 线程互相等死，表现就是"卡在保存页面"
                if (seen.contains(n) || !level.isLoaded(n)) {
                    continue;
                }
                BlockState ns = level.getBlockState(n);
                // 先 sameArray（挡掉空气/非面板），再读 FACING —— 对空气读属性会抛 IllegalArgumentException
                if (sameArray(ns, self, cubeLike) && ns.getValue(SolarPanelBlock.FACING) == facing) {
                    seen.add(n);
                    queue.add(n);
                }
            }
        }

        int width;
        int depth;
        if (facing.getAxis() == Direction.Axis.Y) {
            width = maxX - minX + 1;
            depth = maxZ - minZ + 1;
        } else if (facing.getAxis() == Direction.Axis.Z) {
            width = maxX - minX + 1;
            depth = maxY - minY + 1;
        } else {
            width = maxZ - minZ + 1;
            depth = maxY - minY + 1;
        }
        return new ArrayScan(List.copyOf(seen), master.immutable(), width, depth, truncated);
    }

    /**
     * 同阵列判定（0.6.0 §52 起）。
     *
     * <p>普通面板沿用 {@code blockState.is(self)}：不同面板类型（基础/高效/无缝/双玻/风帆）
     * 各有各的上限与发电量，混放必须隔离。
     *
     * <p>玻璃幕墙**只看类型**：16 色与无色只是外观差异，相邻就连成同一片阵列
     * （用户要求：换色不该把一整面墙切成碎片、也不该各自占一份缓存）。
     */
    private static boolean sameArray(BlockState state, Block self, boolean mergeCurtainColors) {
        if (!mergeCurtainColors) {
            return state.is(self);
        }
        return state.getBlock() instanceof SolarPanelBlock panel
                && panel.type() == SolarPanelType.GLASS_CURTAIN;
    }

    /** 板面所在平面的两个轴（用于找相邻板） */
    public static Direction[] planeAxes(Direction facing) {        return switch (facing.getAxis()) {
            case Y -> new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
            case Z -> new Direction[]{Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST};
            default -> new Direction[]{Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH};
        };
    }

    /**
     * 子阵列原点选取的<b>唯一</b>规则：x → z → y 字典序最小者。
     *
     * <p>{@link #scan}（{@link ArrayScan#master()}）与 {@code Group#snapshot}
     * （{@link SubArray#master()}）两处必须共用它，否则同一片阵列会算出两个不同的原点，
     * 能量池归属随之漂移。
     *
     * <p>历史上 {@code snapshot} 只比较了 x/z，竖直阵列（侧放板沿 Y 堆叠）依赖
     * 排序 {@code x↑ z↑ y↑} 的巧合才得到正确结果 —— 排序规则一改，原点就会漂到上面那块。
     */
    private static boolean isEarlierOrigin(BlockPos candidate, BlockPos current) {
        if (candidate.getX() != current.getX()) {
            return candidate.getX() < current.getX();
        }
        if (candidate.getZ() != current.getZ()) {
            return candidate.getZ() < current.getZ();
        }
        return candidate.getY() < current.getY();
    }

    /**
     * 把整片连通阵列按上限切成若干合法子阵列。
     * 顺序固定（x 升序、其次 z 升序）：先出现的板子优先留在已有子阵列里，
     * 加进去会超限的那块自己另起一个子阵列——效果就是"多出来的部分被断开，另行组队"。
     *
     * 契约：
     * <ul>
     *   <li>连通区域未超 {@link #MAX_REGION} 且单块上限内 → 返回 1 个子阵列</li>
     *   <li>连通区域未超 {@link #MAX_REGION} 但超单块上限 → 贪心切成多个合法子阵列</li>
     *   <li>连通区域超 {@link #MAX_REGION} → 不切分，返回 1 个 {@code oversized} 子阵列</li>
     * </ul>
     * 第三条是关键：切分必须建立在**完整**连通区域之上，否则结果会随起点变化。
     */
    public static List<SubArray> partition(Level level, BlockPos pos) {
        ArrayScan scan = scan(level, pos);
        BlockState seedState = level.getBlockState(pos);
        Block block = seedState.getBlock();
        SolarPanelType type = block instanceof SolarPanelBlock panel ? panel.type() : SolarPanelType.BASIC;
        Direction facing = block instanceof SolarPanelBlock
                ? seedState.getValue(SolarPanelBlock.FACING) : Direction.UP;

        if (type.seamless) {
            // 无缝模式：整片连通区域就是**一个**阵列，绝不切分。
            // 切分会让「64 块连成一体」这个卖点失效（退化成一堆小子阵列），
            // 所以超限时宁可置 oversized 停发，让玩家明确知道自己堆超了。
            // 判据用实际块数，与扫描起点无关，结果可复现。
            boolean tooBig = scan.truncated() || scan.members().size() > type.maxCells;
            return List.of(new SubArray(scan.members(), scan.master(),
                    scan.width(), scan.depth(), tooBig));
        }

        if (scan.truncated()) {
            return List.of(new SubArray(scan.members(), scan.master(),
                    scan.width(), scan.depth(), true));
        }
        // 玻璃幕墙：满格立方体，没有"板面平面"概念 → 不按平面切分。
        // 整片作为一个子阵列；成员数超过该类型上限就标 oversized（整片停发，符合用户决定）。
        BlockState cubeSeed = level.getBlockState(pos);
        if (cubeSeed.getBlock() instanceof SolarPanelBlock cubePanel
                && cubePanel.type() == SolarPanelType.GLASS_CURTAIN) {
            int limit = cubePanel.type().maxCells();
            return List.of(new SubArray(scan.members(), scan.master(), 1, 1, scan.size() > limit));
        }
        Direction.Axis axis = facing.getAxis();
        Direction[] axes = planeAxes(facing);

        List<BlockPos> sorted = new ArrayList<>(scan.members());
        sorted.sort(Comparator.comparingInt((BlockPos p) -> p.getX())
                .thenComparingInt(BlockPos::getZ)
                .thenComparingInt(BlockPos::getY));

        // 候选组只可能来自「板面平面内相邻」的那几块，最多 4 个。
        // 原实现是每个坐标都把**全部**组扫一遍，复杂度 O(块数 × 组数)：256 块的板场约 256×128×4
        // ≈ 13 万次查表，而每个方块实体都要各算一次 —— 大阵列上这是秒级卡顿。
        // 用「坐标 → 所属组」反查后降到 O(块数 × 4)，语义完全等价（能接纳 p 的组，必含 p 的平面邻居）。
        Map<BlockPos, Group> owner = new HashMap<>(sorted.size() * 2);
        List<Group> groups = new ArrayList<>();
        for (BlockPos p : sorted) {
            Group target = null;
            for (Direction d : axes) {
                Group g = owner.get(p.relative(d));
                if (g == null || g == target || !g.accepts(p, type, axis)) {
                    continue;
                }
                // 与原逻辑一致：块数更少者优先；块数相同则「更早创建」的组优先
                if (target == null || g.members.size() < target.members.size()
                        || (g.members.size() == target.members.size() && g.id < target.id)) {
                    target = g;
                }
            }
            if (target == null) {
                target = new Group(groups.size());
                groups.add(target);
            }
            target.add(p);
            owner.put(p, target);
        }

        List<SubArray> result = new ArrayList<>(groups.size());
        for (Group g : groups) {
            result.add(g.snapshot(axis));
        }
        return result;
    }

    /** 可变的分组，只在 partition 内部用 */
    private static final class Group {
        /** 创建顺序，用于「块数相同时谁优先」的稳定 tie-break，与改动前扫描 groups 列表的顺序等价 */
        private final int id;
        private final Set<BlockPos> members = new LinkedHashSet<>();
        private int minX = Integer.MAX_VALUE;
        private int minY = Integer.MAX_VALUE;
        private int minZ = Integer.MAX_VALUE;
        private int maxX = Integer.MIN_VALUE;
        private int maxY = Integer.MIN_VALUE;
        private int maxZ = Integer.MIN_VALUE;

        Group(int id) {
            this.id = id;
        }

        /**
         * 把 p 并进来之后外接矩形是否仍在上限内。
         *
         * 邻接性由调用方保证（只拿 p 的平面邻居所属的组来问），所以这里只判尺寸，
         * 不再自己遍历四个方向 —— 那样每问一次就要分配一个 Direction[4]。
         */
        boolean accepts(BlockPos p, SolarPanelType type, Direction.Axis axis) {
            int x0 = Math.min(minX, p.getX());
            int x1 = Math.max(maxX, p.getX());
            int y0 = Math.min(minY, p.getY());
            int y1 = Math.max(maxY, p.getY());
            int z0 = Math.min(minZ, p.getZ());
            int z1 = Math.max(maxZ, p.getZ());
            int w;
            int d2;
            if (axis == Direction.Axis.Y) {
                w = x1 - x0 + 1;
                d2 = z1 - z0 + 1;
            } else if (axis == Direction.Axis.Z) {
                w = x1 - x0 + 1;
                d2 = y1 - y0 + 1;
            } else {
                w = z1 - z0 + 1;
                d2 = y1 - y0 + 1;
            }
            return type.fits(w, d2);
        }

        void add(BlockPos p) {
            members.add(p.immutable());
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY());
            maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }

        SubArray snapshot(Direction.Axis axis) {
            int w;
            int d2;
            if (axis == Direction.Axis.Y) {
                w = maxX - minX + 1;
                d2 = maxZ - minZ + 1;
            } else if (axis == Direction.Axis.Z) {
                w = maxX - minX + 1;
                d2 = maxY - minY + 1;
            } else {
                w = maxZ - minZ + 1;
                d2 = maxY - minY + 1;
            }

            BlockPos master = null;
            for (BlockPos p : members) {
                if (master == null || isEarlierOrigin(p, master)) {
                    master = p;
                }
            }
            return new SubArray(List.copyOf(members), master, w, d2, false);
        }
    }

    /**
     * 自己所在的子阵列。
     *
     * 缓存策略（这是「不许逐 tick 轮询」的落地点）：
     * <ul>
     *   <li>结果**常驻**，不再每 tick 重算；正常路径下由 {@link #invalidateArray()}
     *       在放置 / 破坏 / 邻居变化时主动失效 —— 事件驱动，稳态零扫描</li>
     *   <li>保留 {@link #SUBARRAY_REFRESH_TICKS} 的低频心跳，兜住「区块重新加载导致
     *       原本被 isLoaded 截断的阵列应当合流」这类没有事件可听的变化</li>
     * </ul>
     * 相比原先「每个方块实体每 4 tick 各跑一次完整 BFS」，稳态扫描次数下降两个数量级。
     */
    public SubArray subArray() {
        if (level == null) {
            return singleBlockArray();
        }
        long now = level.getGameTime();
        // now < cachedSubBorn 同时防住 gameTime 回退与 Long.MIN_VALUE 的减法溢出
        if (cachedSub == null || now < cachedSubBorn || now - cachedSubBorn >= refreshInterval()) {
            recomputeSubArray(now);
        }
        return cachedSub;
    }

    /**
     * 阵列缓存的心跳间隔，带按坐标打散的抖动。
     *
     * <p>为什么需要抖动：无缝版单个阵列可达 128 块，而每个方块实体都会独立重算自己所属的
     * 子阵列。若所有块的心跳落在同一 tick（同一批放置时几乎必然如此），
     * 就会在那一 tick 集中触发上百次 BFS —— 每次 BFS 又要查一圈邻居。
     * 把间隔在 {@link #SUBARRAY_REFRESH_TICKS} 之上按坐标散开 0~15 tick，
     * 就能把尖峰摊平，代价是自愈最多延后 15 tick（0.75 秒），感知不到。
     *
     * <p>{@code invalidateArray()} 会把 {@code cachedSubBorn} 置为最小值，
     * 因此放置/破坏后的立即重算不受抖动影响。
     */
    private int refreshInterval() {
        return SUBARRAY_REFRESH_TICKS + (worldPosition.hashCode() & 15);
    }

    private void recomputeSubArray(long now) {
        SubArray found = null;
        for (SubArray sub : partition(level, worldPosition)) {
            if (sub.members().contains(worldPosition)) {
                found = sub;
                break;
            }
        }
        cachedSub = found != null ? found : singleBlockArray();
        cachedSubBorn = now;

        // 同一次 BFS 的结果推给其它成员：不做的话 N 块阵列在心跳窗口内要跑 N 次同样的 BFS，
        // 总量 O(N²)（128 块时约 16k 次方块访问）。共享后是 1 次 BFS + N 次 getBlockEntity。
        //
        // ## 为什么必须排除 oversized
        //
        // 「partition 结果与起点无关」只在**扫描未被截断**时成立：
        // scan() 到 MAX_REGION 就停，队列里剩下的直接丢掉 —— 此时成员集合取决于
        // BFS 从哪个格子出发，换个起点会得到另一个 256 块的子集。
        // oversized 同时覆盖「截断」与「超 maxCells」两种情形（见 partition），
        // 所以这里统一不推：代价是超大阵列少一项优化，换来的是绝不把
        // 「不包含邻块自己」的成员表推给别人。
        //
        // 未截断时：region 完整、master 取字典序最小、切分按固定排序遍历，
        // 三者都只依赖区域本身 → 同一区域的成员必然得到同一结果。
        //
        // 共享实例也是安全的：SubArray 是 record，所有构造点的 members 都是不可变列表
        // （scan 内 List.copyOf、切分处 List.copyOf、单块 List.of）。
        //
        // 守卫与 scan() 内一致：不查未加载区块，避免同步拉取区块（存档/关服死锁源）。
        // 未加载的那块会靠自己的心跳重算，结果不回退。
        if (!cachedSub.oversized() && cachedSub.size() > 1) {
            for (BlockPos p : cachedSub.members()) {
                if (p.equals(worldPosition) || !level.isLoaded(p)) {
                    continue;
                }
                if (level.getBlockEntity(p) instanceof SolarPanelBlockEntity other) {
                    other.adoptSubArray(cachedSub, now);
                }
            }
        }

        // 0.6.4：阵列归属有变化（加载 / 心跳发现新成员）时兜底排期，让到期队列接管原点
        scheduleArrayIfServer(cachedSub);
    }

    /**
     * 把当前 sub 的原点（超限时是每个成员）排进到期队列。
     * 空/重复排期由 {@link SolarPanelBlock#scheduleArrayTick} 去重（已有更早的到期时间就不动）。
     */
    private void scheduleArrayIfServer(SubArray sub) {
        if (level == null || level.isClientSide()) {
            return;
        }
        if (sub.oversized()) {
            for (BlockPos p : sub.members()) {
                SolarPanelBlock.scheduleArrayTick(level, p, UPDATE_INTERVAL);
            }
        } else {
            SolarPanelBlock.scheduleArrayTick(level, sub.master(), UPDATE_INTERVAL);
        }
    }

    /**
     * 接受邻块算出的同一子阵列，跳过本次自重算。
     *
     * <p>只由 {@link #recomputeSubArray} 的同区域推送调用；不校验成员是否包含自己，
     * 因为推送方取的正是「包含本块」的那一个 {@code SubArray}。
     */
    private void adoptSubArray(SubArray sub, long born) {
        cachedSub = sub;
        cachedSubBorn = born;
    }

    private SubArray singleBlockArray() {
        return new SubArray(List.of(worldPosition), worldPosition.immutable(), 1, 1, false);
    }

    /**
     * 让本块的阵列缓存失效，下一次 {@link #subArray()} 重新扫描。
     *
     * 调用方是方块侧的事件（放置 / 破坏的刷新路径），只对本块内存生效，
     * 不做任何跨区块查询 —— 因此可以安全地在批量 setBlock 里被高频调用。
     */
    public void invalidateArray() {
        cachedSub = null;
        cachedSubBorn = Long.MIN_VALUE;
        // 拼/拆后阵列外接盒变了 → 天空占比缓存立即作废，不等 20 tick
        skyRatioTick = Long.MIN_VALUE;
    }

    /** 子阵列原点（持有该子阵列能量池的那块）。自己就是原点时返回 this。 */
    public SolarPanelBlockEntity master() {
        if (level == null) {
            return this;
        }
        BlockPos masterPos = subArray().master();
        if (masterPos.equals(worldPosition)) {
            return this;
        }
        BlockEntity be = level.getBlockEntity(masterPos);
        return be instanceof SolarPanelBlockEntity panel ? panel : this;
    }

    // ---------------------------------------------------------------- 逻辑

    /**
     * 到期结算入口（0.6.4：面板不再有 block entity ticker）。
     *
     * <p>只有<b>阵列原点</b>会被 {@link SolarPanelBlock#scheduleArrayTick} 排期；到期时由
     * {@code LevelTickEvent.Post} 的到期队列调用这里（空队列时队列检查是 O(1)）。
     * 无世界轮询：成员发电/采样全部在这一趟里由原点统一做（采样本身仍按各自的 TTL 缓存）。
     */
    public void onArrayDue(ServerLevel level, long now) {
        if (isRemoved() || level.isClientSide() || !level.isLoaded(worldPosition)) {
            return;
        }
        if (!(getBlockState().getBlock() instanceof SolarPanelBlock)) {
            return;
        }
        SubArray sub = subArray();
        if (!sub.oversized() && !sub.master().equals(worldPosition)) {
            // 拆/合/加载顺序导致真实原点换了：把到期任务转交给真正的原点
            SolarPanelBlock.scheduleArrayTick(level, sub.master(), UPDATE_INTERVAL);
            return;
        }
        runArrayCycle(level);
        SolarPanelBlock.scheduleArrayTick(level, worldPosition, UPDATE_INTERVAL);
    }

    /**
     * 原点一趟结算（每 4 tick 一次）：流量窗口 → 全员 rate/池 → 聚合字段 → 同步 → 推送。
     *
     * <p>语义保持与旧 {@code serverTick} 一致（4 tick 周期、逐块取整、幕墙小数累积、推面预算）。
     * 旧实现是"每块各自 tick 一次、原点另外聚合"；现在由原点统一做，成员不再被 tick。
     */
    private void runArrayCycle(ServerLevel level) {
        SubArray sub = subArray();
        SolarPanelType type = type();
        BlockState state = getBlockState();

        // 流量窗口与结算同频：FLOW_WINDOW × UPDATE_INTERVAL = 20 tick
        if (++flowWindowPushes >= FLOW_WINDOW) {
            flowWindowPushes = 0;
            flowRate = movedInWindow / (FLOW_WINDOW * UPDATE_INTERVAL);
            movedInWindow = 0;
            if (flowRate != lastSyncedFlow) {
                lastSyncedFlow = flowRate;
                level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
            }
        }

        long now = level.getGameTime();

        if (sub.oversized()) {
            // 超限：停发；每个成员各自到期一次（与旧的每块各自 tick 的语义一致，但不需要再做任何采样/聚合循环）
            markOversized();
            syncArraySize = sub.size();
            syncArrayW = sub.width();
            syncArrayD = sub.depth();
            syncPoolCap = type.bufferCapacity();
            syncIsMaster = sub.master().equals(worldPosition);
            originPos = sub.master();
            syncTotalRate = 0;
            syncTotalRateExact = 0.0F;
            syncAggStatus = Status.NIGHT;
            syncPoolEnergy = 0;
            syncIfNeeded(level, worldPosition, state);
            return;
        }

        // 幕墙阵列级天空占比：只在原点算，按 SKY_RATIO_TICKS 缓存（0.6.4 放宽到 200 tick）；
        // 夜里不采（太阳为 0 时 rate 必为 0，采了也用不上）——下一个白天周期再补采
        if (type == SolarPanelType.GLASS_CURTAIN && sunFactor(level.getDayTime()) > 0.0F
                && (skyRatioTick == Long.MIN_VALUE || now < skyRatioTick
                    || now - skyRatioTick >= SKY_RATIO_TICKS)) {
            syncOcclusion = skyRatio(level, sub.members());
            skyRatioTick = now;
        }

        int total = 0;
        float totalExact = 0.0F;
        boolean anyBlocked = false;
        boolean anyRunning = false;
        int gainSum = 0;
        float curtainExactSum = 0.0F;
        List<SolarPanelBlockEntity> members = new ArrayList<>(sub.members().size());
        for (BlockPos p : sub.members()) {
            if (!level.isLoaded(p)) {
                continue;   // 与 scan 同一守卫：不查未加载区块
            }
            if (!(level.getBlockEntity(p) instanceof SolarPanelBlockEntity other)) {
                continue;
            }
            members.add(other);
            // 成员不再自己 tick/BFS：阵列归属与阵列级遮挡系数由原点统一写
            other.adoptSubArray(sub, now);
            if (type == SolarPanelType.GLASS_CURTAIN) {
                other.syncOcclusion = syncOcclusion;
            }
            other.refreshRate(level);
            total += other.currentRate;
            totalExact += other.currentRateExact;
            if (other.status == Status.BLOCKED) {
                anyBlocked = true;
            } else if (other.status == Status.RUNNING) {
                anyRunning = true;
            }
            if (type == SolarPanelType.GLASS_CURTAIN) {
                if (other.currentRateExact > 0.0F) {
                    curtainExactSum += other.currentRateExact * UPDATE_INTERVAL;
                }
            } else if (other.currentRate > 0) {
                gainSum += other.currentRate * UPDATE_INTERVAL;
            }
            other.syncArraySize = sub.size();
            other.syncArrayW = sub.width();
            other.syncArrayD = sub.depth();
            other.syncPoolCap = type.bufferCapacity();
            other.syncIsMaster = p.equals(worldPosition);
            other.originPos = worldPosition;
        }

        // 统一写池（只有原点持池）
        int gain;
        if (type == SolarPanelType.GLASS_CURTAIN) {
            if (curtainExactSum > 0.0F) {
                energyFraction += curtainExactSum;
                gain = (int) energyFraction;
                energyFraction -= gain;
            } else {
                gain = 0;
            }
        } else {
            gain = gainSum;
        }
        if (gain > 0) {
            int cap = type.bufferCapacity();
            int next = (int) Math.min((long) cap, (long) energy + (long) gain);
            if (next != energy) {
                energy = next;
                setChanged();   // 电量是真状态，必须落盘；满池后不再标脏
            }
            if (energy >= cap) {
                energyFraction = 0.0F;   // 满池后不再攒小数
            }
        }

        // 聚合状态：任一被挡 → BLOCKED；否则任一在发 → RUNNING；否则 NIGHT（与旧版逐条一致）
        Status agg = anyBlocked ? Status.BLOCKED
                : (anyRunning ? Status.RUNNING : Status.NIGHT);
        int pool = energy;
        boolean dirty = agg != lastBroadcastAgg
                || total != lastBroadcastTotal
                || Math.abs(totalExact - lastBroadcastExact) >= 0.1F
                || sub.size() != lastBroadcastSize
                || (type == SolarPanelType.GLASS_CURTAIN
                    && Math.abs(syncOcclusion - lastBroadcastOcclusion) >= 0.05F)
                || Math.abs(pool - lastBroadcastPool) >= poolSyncStep(total, this);
        if (dirty) {
            lastBroadcastAgg = agg;
            lastBroadcastTotal = total;
            lastBroadcastExact = totalExact;
            lastBroadcastSize = sub.size();
            lastBroadcastOcclusion = syncOcclusion;
            lastBroadcastPool = pool;
            for (SolarPanelBlockEntity other : members) {
                other.syncTotalRate = total;
                other.syncTotalRateExact = totalExact;
                other.syncAggStatus = agg;
                other.syncPoolEnergy = pool;
                if (type == SolarPanelType.GLASS_CURTAIN) {
                    other.syncOcclusion = syncOcclusion;
                }
                other.aggregateDirty = true;
            }
        }

        // 同步：原点按阈值节流发包；成员只在形状/原点变化时发包（显示数据由客户端读原点 BE）
        syncIfNeeded(level, worldPosition, state);
        for (SolarPanelBlockEntity other : members) {
            if (other != this) {
                other.syncMemberIfNeeded(level);
            }
        }

        // 推送：只推给缓存里能收电的非面板面（内部面不再浪费模拟/接收调用）
        for (SolarPanelBlockEntity other : members) {
            other.pushToAdjacent(level, this);
        }
    }

    /** 整片超限（OVERSIZED）：停发；与旧版一样只在 rate/status 真的变化时标脏。 */
    private void markOversized() {
        currentRate = 0;
        currentRateExact = 0.0F;
        if (lastMarkedRate != 0 || lastMarkedStatus != Status.OVERSIZED) {
            lastMarkedRate = 0;
            lastMarkedStatus = Status.OVERSIZED;
            status = Status.OVERSIZED;
            setChanged();
        }
    }

    /**
     * 单面每 {@link #UPDATE_INTERVAL} tick 的输电预算。
     *
     * 依据：单块的发电上界 = maxOutput × 生物群系上限 × 海拔上限
     * （太阳 / 天空光 / 遮挡 / 安装系数都不超过 1.0），整片阵列再乘块数。
     * 这里取「理论最大 × 1.1 余量」再乘结算间隔，保证一个周期内能搬空本周期新产出的电，
     * 不会因为贴合面少于面板数而出现缓冲堆积。
     */
    private int adjacentBudget() {
        SolarPanelType t = type();
        // maxCells 是阵列最大块数：矩形模式为边长乘积，无缝模式为 64 / 128。
        // 用它在两种模式下统一描述「整片阵列的功率上界」。
        double theoreticalMax = t.maxOutput * t.maxCells
                * PhotonicsConfig.BIOME_MAX.get()
                * PhotonicsConfig.ALTITUDE_MAX.get();
        return (int) Math.ceil(theoreticalMax * 1.1D) * UPDATE_INTERVAL;
    }

    /**
     * 取某个方向相邻方块的 FE 能力，带缓存。
     *
     * 缓存策略：查到的结果（包括 null）保留 {@link #SINK_RECHECK_TICKS} tick，
     * 期间不再做 capability 查询；方块变化由 `SolarPanelBlock#neighborChanged` 主动失效。
     * 缓存命中时仍校验目标区块是否加载 —— 区块卸载不会触发 neighborChanged，
     * 若不校验就可能调用到已卸载区块里的方块实体（那正是「卡在 Saving worlds」的成因）。
     *
     * <p>0.6.4：**相邻的同类面板直接当作没有 sink**（它们的 {@code receiveEnergy} 恒 0，
     * 大阵列里 4~5N 个内部面之前每周期都在做一次无用的模拟调用）；
     * 不能收电的方块也提前剔除（{@code canReceive()} 在缓存期只问一次）。
     */
    private IEnergyStorage cachedSink(Direction d) {
        int i = d.ordinal();
        long now = level.getGameTime();
        if (sinkKnown[i] && now - sinkTick[i] < SINK_RECHECK_TICKS) {
            BlockPos cached = sinkPos[i];
            IEnergyStorage storage = sinkCache[i];
            return storage != null && !level.isLoaded(cached) ? null : storage;
        }
        BlockPos target = worldPosition.relative(d);
        sinkPos[i] = target.immutable();
        IEnergyStorage found = null;
        if (level.isLoaded(target)) {
            BlockState neighbour = level.getBlockState(target);
            if (!(neighbour.getBlock() instanceof SolarPanelBlock)) {
                IEnergyStorage cap = level.getCapability(
                        Capabilities.EnergyStorage.BLOCK, target, d.getOpposite());
                if (cap != null && cap.canReceive()) {
                    found = cap;
                }
            }
        }
        sinkCache[i] = found;
        sinkKnown[i] = true;
        sinkTick[i] = now;
        return sinkCache[i];
    }

    /**
     * 邻居方块变化时调用：只丢缓存，不做任何查询（可能被批量 setBlock 高频触发）。
     *
     * <p>除了储能能力缓存，还要丢遮挡缓存与 Sable 投影缓存 ——
     * 三者的失效源是同一个事件：旁边那块方块变了。
     * 只丢 sink 缓存会让遮挡最多滞后 {@link #OCCLUSION_SAMPLE_TICKS}。
     */
    public void invalidateNeighborCaches() {
        java.util.Arrays.fill(sinkKnown, false);
        cachedOcclusionTick = Long.MIN_VALUE;
        cachedSableTick = Long.MIN_VALUE;
        // 结构装配/拆卸会走邻居更新：连带把"我在哪个结构里"也作废
        cachedSableSubLevelTick = Long.MIN_VALUE;
        cachedSolidOpaqueFloor = null;
    }

    /**
     * 相邻输出：把阵列缓冲（原点那一格）里的电，直接送给六面相邻且具备 FE 能力的方块。
     * 六个贴合面共享同一份额度 {@code budgetLeft}（跨面递减），
     * 所以一圈下来总输出不会超过「本周期理论最大产出 × 1.1」，不会出现 6 面同时抽干池子。
     */
    private void pushToAdjacent(Level level, SolarPanelBlockEntity pool) {
        if (level == null || level.isClientSide() || !PhotonicsConfig.ADJACENT_OUTPUT.get()) {
            return;
        }
        if (pool.energy <= 0) {
            return;   // 空池不探测：这就是「阈值」，不需要额外的魔法数字
        }
        int budgetLeft = adjacentBudget();
        for (Direction d : Direction.values()) {
            if (budgetLeft <= 0 || pool.energy <= 0) {
                break;
            }
            IEnergyStorage sink = cachedSink(d);
            if (sink == null) {
                continue;
            }
            // 一次模拟拿上限，避免「先问 room 再传 amount」两次进入对方实现
            int room = sink.receiveEnergy(Math.min(budgetLeft, pool.energy), true);
            if (room <= 0) {
                continue;   // 满了，或对方是只出不进的方块（例如另一块光伏板）
            }
            int accepted = sink.receiveEnergy(room, false);
            if (accepted > 0) {
                pool.energy -= accepted;
                pool.movedInWindow += accepted;
                pool.setChanged();
                budgetLeft -= accepted;
            }
        }
    }

    /**
     * 由原点在结算周期里调用：算本块的发电 rate / status（采样全部走各自 TTL 缓存）。
     * 不写池、不做聚合 —— 那些由 {@link #runArrayCycle} 统一做。
     */
    private void refreshRate(Level level) {
        SolarPanelType type = type();
        BlockPos pos = worldPosition;
        Direction facing = getBlockState().getValue(SolarPanelBlock.FACING);

        Status newStatus;
        int rate;
        // 精确值（未取整）：玻璃幕墙按它做小数累积，让 0.1 档位真的体现在发电上
        float exactRate = 0.0F;

        // 0.6.4 小改：先算太阳高度（纯 gameTime 的函数，不查世界）；夜里直接 NIGHT/0，
        // Sable 投影 / 遮挡 / 天空光 / 天气 / 群系 / 海拔 / 双玻基底全部跳过。
        // 副作用：夜里被挡死的板子显示 NIGHT 而不是 BLOCKED（用户选"小改"时确认的口径）。
        float sun = sunFactor(level.getDayTime());
        if (sun <= 0.0F) {
            newStatus = Status.NIGHT;
            rate = 0;
        } else {
            // Sable：结构内的面板必须用「投影到父世界的坐标」采样高度 / 群系 / 光照，
            // 否则拿到的是子世界自己的固定群系与另一套高度上限 → 同高度发电量不一致。
            BlockPos samplePos = pos;
            boolean inStructure = false;
            int heightLimit = level.getMaxBuildHeight();
            if (PhotonicsConfig.SABLE_HEIGHT_ENABLED.get()) {
                Vec3 world = sableWorldPosition(level);
                if (world != null) {
                    samplePos = BlockPos.containing(world);
                    // 结构内的 level 是子世界，限高与存档无关（恒为子世界的维度类型），
                    // 改取当前存档主世界的限高，保证同高度同系数。
                    heightLimit = saveHeightLimit(level);
                    inStructure = true;
                }
            }

            float occlusion;
            if (type == SolarPanelType.GLASS_CURTAIN) {
                // 幕墙用"阵列级天空占比"（由原点算好、写进本字段）替代单块遮挡
                occlusion = syncOcclusion;
            } else {
                occlusion = occlusionAt(level, samplePos, facing);
            }

            if (occlusion <= 0.0F) {
                // 被完整方块完全挡死
                newStatus = Status.BLOCKED;
                rate = 0;
            } else {
                float skyLight = skyLightAt(level, samplePos);
                // 天气系数：晴 1.0 / 雨 0.30 / 雷暴 0.15，统一从 PhotonicsConfig 读取
                float weather = 1.0F;
                if (level.isThundering()) {
                    weather = PhotonicsConfig.THUNDER_FACTOR.get().floatValue();
                } else if (level.isRaining()) {
                    weather = PhotonicsConfig.RAIN_FACTOR.get().floatValue();
                }
                // 贴墙板发电倍率（平放 1.0；侧放读本类型的竖向系数 ——
                // 多数板跟随 PhotonicsConfig.MOUNT_FACTOR，双玻组件固定 0.80）
                float mount = facing == Direction.UP ? 1.0F : type().verticalFactor();
                // 群系系数：平原≈1.0，高温群系最高到 biomeMax，低温群系更低
                float biome = biomeAt(level, samplePos);
                // 海拔系数：结构内用投影后的世界 Y，走同一条曲线 → 同高度必然同系数
                float altitude = altitudeAt(heightLimit, samplePos.getY());
                // 双玻组件的基底规则（仅此一种类型）：坐在「完整且非玻璃」的方块上时，
                // 效率退回高效板水平（80 FE/t）；悬空 / 非完整方块 / 玻璃材质时保留 130%（104 FE/t）。
                // 用 ADVANCED.maxOutput 而不是 104/1.3 —— 需求就是"与高效板相同"，
                // 高效板改了这里应该跟着改。
                float base = type.maxOutput;
                if (type == SolarPanelType.DOUBLE_GLASS && onSolidOpaqueFloor(level)) {
                    base = SolarPanelType.ADVANCED.maxOutput;
                }
                // 先算精确值（不取整）：玻璃幕墙按它做小数累积，0.1 档的天空占比才吃得进去
                exactRate = base * sun * skyLight * weather * occlusion * mount * biome * altitude;
                rate = Math.round(exactRate);
                newStatus = rate > 0 ? Status.RUNNING : Status.NIGHT;
                if (LOGGER.isInfoEnabled() && !loggedSample[inStructure ? 1 : 0]) {
                    loggedSample[inStructure ? 1 : 0] = true;
                    LOGGER.info("[采样] {} panel={} sample={} y={} top={} :: sun={} sky={} weather={} occl={} mount={} biome={} altitude={} → rate={}",
                            inStructure ? "结构" : "地面", pos, samplePos, samplePos.getY(), heightLimit,
                            String.format("%.3f", sun), String.format("%.3f", skyLight),
                            String.format("%.2f", weather), String.format("%.2f", occlusion),
                            String.format("%.2f", mount), String.format("%.3f", biome),
                            String.format("%.3f", altitude), rate);
                }
            }
        }

        currentRate = rate;
        // P1-1（0.6.1）：精确值必须在分支**外面**赋值 —— 停机（NIGHT/BLOCKED/OVERSIZED）时
        // 局部 exactRate 保持初值 0，否则成员会带着上一次的旧值参与聚合，眼镜面板显示就与实际不符
        currentRateExact = exactRate;
        // 只有元数据真的变化才标脏：否则每个周期都会把区块打回 unsaved，存档反复重写
        if (rate != lastMarkedRate || newStatus != lastMarkedStatus) {
            lastMarkedRate = rate;
            lastMarkedStatus = newStatus;
            status = newStatus;
            setChanged();
        }
    }

    /** 天空光采样：光照引擎查询较贵，按 {@link #SKY_SAMPLE_TICKS} 缓存 */
    private float skyLightAt(Level level, BlockPos samplePos) {
        // 玻璃幕墙不按天光衰减（采光构件，恒满日照）
        if (type() == SolarPanelType.GLASS_CURTAIN) {
            return 1.0F;
        }
        long now = level.getGameTime();
        // 显式判断空戳：cachedTick 初始为 Long.MIN_VALUE，直接做减法会溢出成负数
        if (cachedSkyTick == Long.MIN_VALUE || cachedSkyPos == null || !cachedSkyPos.equals(samplePos)
                || now - cachedSkyTick >= SKY_SAMPLE_TICKS) {
            cachedSky = level.getBrightness(LightLayer.SKY, samplePos.above()) / 15.0F;
            cachedSkyPos = samplePos.immutable();
            cachedSkyTick = now;
        }
        return cachedSky;
    }

    /** 群系采样：registry 查询最贵，按 {@link #BIOME_SAMPLE_TICKS} 缓存 */
    private float biomeAt(Level level, BlockPos samplePos) {
        long now = level.getGameTime();
        if (cachedBiomeTick == Long.MIN_VALUE || cachedBiomePos == null || !cachedBiomePos.equals(samplePos)
                || now - cachedBiomeTick >= BIOME_SAMPLE_TICKS) {
            cachedBiome = biomeFactor(level, samplePos);
            cachedBiomePos = samplePos.immutable();
            cachedBiomeTick = now;
        }
        return cachedBiome;
    }

    /** 海拔系数只依赖 Y 与限高，纯算术，按入参缓存即可（配置改动靠重载世界生效） */
    private float altitudeAt(int heightLimit, int y) {
        if (cachedAltitudeY != y || cachedAltitudeTop != heightLimit) {
            cachedAltitude = altitudeFactor(heightLimit, y);
            cachedAltitudeY = y;
            cachedAltitudeTop = heightLimit;
        }
        return cachedAltitude;
    }

    /**
     * 遮挡采样，按 {@link #OCCLUSION_SAMPLE_TICKS} 缓存。
     *
     * <p>缓存键必须包含 {@code facing}：面板朝向改变后即使坐标没变，
     * 「朝外那一格」也换了，只比坐标会读到上一个朝向的结果。
     * 这一点和天空光缓存不同 —— 那个只用 {@code samplePos}。
     */
    /**
     * 双玻组件的基底判定：正下方那一格是否为「完整且非玻璃」的方块。
     *
     * <h2>规格</h2>
     * <ul>
     *   <li>正下方是完整方块、且材质不是玻璃 → 效率按<b>高效板</b>算（80 FE/t）</li>
     *   <li>正下方是非完整方块 / 没有方块 / 玻璃材质 → 效率按 <b>1.3 倍</b>算（104 FE/t）</li>
     * </ul>
     *
     * <p>"玻璃材质"用原版 {@link BlockTags#IMPERMEABLE}（玻璃 + 全部 16 色染色玻璃 + 遮光玻璃）。
     * 不用 {@code SoundType.GLASS} 判断：那样会把本模组的风帆/双玻板自己也当成玻璃，
     * 而它们的碰撞箱只有 1/16 厚，本来就落在"非完整方块"分支里。
     *
     * <p>结果缓存，失效点是 {@link #invalidateNeighborCaches()}（邻居变了才会变）。
     * 未加载区块按"没有方块"处理 —— 与 {@code scan} 同一守卫，避免同步拉区块造成死锁。
     */
    private boolean onSolidOpaqueFloor(Level level) {
        Boolean cached = cachedSolidOpaqueFloor;
        if (cached != null) {
            return cached;
        }
        BlockPos below = worldPosition.below();
        boolean result = false;
        if (level.isLoaded(below)) {
            BlockState state = level.getBlockState(below);
            result = isFullOccluder(level, below, state) && !state.is(BlockTags.IMPERMEABLE);
        }
        cachedSolidOpaqueFloor = result;
        return result;
    }

    private float occlusionAt(Level level, BlockPos samplePos, Direction facing) {
        long now = level.getGameTime();
        if (cachedOcclusionTick == Long.MIN_VALUE
                || cachedOcclusionPos == null || !cachedOcclusionPos.equals(samplePos)
                || cachedOcclusionFacing != facing
                || now - cachedOcclusionTick >= OCCLUSION_SAMPLE_TICKS) {
            cachedOcclusion = occlusionFactor(level, samplePos, facing);
            cachedOcclusionPos = samplePos.immutable();
            cachedOcclusionFacing = facing;
            cachedOcclusionTick = now;
        }
        return cachedOcclusion;
    }

    /**
     * Sable 坐标投影，按「是否在结构内」分档缓存。
     *
     * <p>不在结构内（地面板，占绝大多数）→ {@link #SABLE_ABSENT_RECHECK_TICKS}；
     * 在结构内 → 每 {@link #UPDATE_INTERVAL} 复核一次，因为结构会移动。
     * 结构装配/拆卸会改变方块状态并触发 {@code neighborChanged}，那条路径立即失效本缓存，
     * 所以长 TTL 不会让「刚被结构覆盖」的面板长时间算错。
     */
    /**
     * Sable 坐标投影，两层缓存。
     *
     * <h2>为什么要分两层</h2>
     * <ul>
     *   <li><b>身份</b>（{@link #cachedSableSubLevel}）：{@code getContaining} 要在 Sable 的子世界索引里
     *       做一次空间查询，而"我在不在结构里"只在装配/拆卸时变 —— 按
     *       {@link #SABLE_SUBLEVEL_RECHECK_TICKS} 复核；不在结构内时仍用
     *       {@link #SABLE_ABSENT_RECHECK_TICKS}（地面板占绝大多数，别为它们多付查询）。</li>
     *   <li><b>投影</b>（{@link #cachedSableWorld}）：结构会动，所以按
     *       {@link #UPDATE_INTERVAL} 复核；同一 tick 内同结构的面板由 compat 层的共享帧
     *       统一算，每块只做一次线性变换。</li>
     * </ul>
     *
     * <p>结构装配/拆卸会改变方块状态并触发 {@code neighborChanged}，那条路径立即失效本缓存，
     * 所以长 TTL 不会让"刚被结构覆盖"的面板长时间算错。
     */
    private Vec3 sableWorldPosition(Level level) {
        long now = level.getGameTime();

        // ---- 第一层：身份
        int identityTtl = cachedSableSubLevel != null
                ? SABLE_SUBLEVEL_RECHECK_TICKS
                : SABLE_ABSENT_RECHECK_TICKS;
        if (cachedSableSubLevelTick == Long.MIN_VALUE || now < cachedSableSubLevelTick
                || now - cachedSableSubLevelTick >= identityTtl) {
            cachedSableSubLevel = com.example.createphotonics.compat.SableHeightCompat
                    .subLevelOf(level, this);
            cachedSableSubLevelTick = now;
            cachedSableTick = Long.MIN_VALUE;   // 身份变了，投影必须重算
        }
        if (cachedSableSubLevel == null) {
            cachedSableWorld = null;
            return null;
        }

        // ---- 第二层：投影
        if (cachedSableTick != Long.MIN_VALUE && now >= cachedSableTick
                && now - cachedSableTick < UPDATE_INTERVAL) {
            return cachedSableWorld;
        }
        cachedSableWorld = com.example.createphotonics.compat.SableHeightCompat
                .worldPosition(level, cachedSableSubLevel, this);
        cachedSableTick = now;
        return cachedSableWorld;
    }

    /**
     * 差分同步：数值没变就一个包都不发。
     *
     * 元数据（发电速率 / 状态 / 阵列规模）变化时立刻发包；其余情况只在
     * {@link #IDLE_SYNC_TICKS} 个周期检查一次「能量是否真的动了」，
     * 且要求变化量超过 1% 容量（或正好落到 0 / 满池这两个边界）才发包。
     * 于是静置的满池阵列、夜间的阵列都是 0 包/秒，而不是每块每秒 1 个包。
     *
     * <p>阵列规模必须参与判定：拼板/拆板只走 {@code invalidateArray()} 清缓存，
     * 若 rate 与 status 恰好没变，不带这一项客户端 tooltip 会一直显示旧的成员数。
     * 它每 4 tick 才可能变一次，且只在真的变化时多发一个包 —— 不增加稳态流量。
     */
    private void syncIfNeeded(Level level, BlockPos pos, BlockState state) {
        long now = level.getGameTime();
        if (lastBlockUpdateTick != Long.MIN_VALUE && now < lastBlockUpdateTick + SYNC_MIN_TICKS) {
            return;   // 0.6.4：原点发包节流（≤ 2 次/秒），goggle 数字不需要每周期刷新
        }
        int statusOrd = status.ordinal();
        boolean metaChanged = currentRate != lastSyncedRate
                || statusOrd != lastSyncedStatus
                || syncArraySize != lastSyncedArraySize
                || aggregateDirty
                || (originPos != null && !originPos.equals(lastSyncedOrigin))
                // 幕墙：整数 rate 恒为 1~2，精确值和遮挡系数变了也要让眼镜面板看到
                || Math.abs(syncTotalRateExact - lastSyncedTotalExact) >= 0.1F
                || syncOcclusion != lastSyncedOcclusion;

        if (metaChanged) {
            aggregateDirty = false;   // 本次已把聚合数据发出去
            syncIdle = 0;
            lastSyncedRate = currentRate;
            lastSyncedStatus = statusOrd;
            lastSyncedArraySize = syncArraySize;
            lastSyncedTotalExact = syncTotalRateExact;
            lastSyncedOcclusion = syncOcclusion;
            lastSyncedOrigin = originPos;
        } else {
            if (++syncIdle < IDLE_SYNC_TICKS) {
                return;
            }
            syncIdle = 0;
            if (!energyNeedsSync()) {
                return;
            }
        }

        lastSyncedEnergy = energy;
        lastBlockUpdateTick = now;
        level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
    }

    /**
     * 成员发包（0.6.4）：只有「阵列形状 / 原点」变了才发。
     *
     * <p>显示用的总发电 / 池量 / 状态由原点 BE 同步，客户端 goggle 在成员上读原点 BE；
     * 成员自己只需要把 {@code originPos} 与形状字段带过去一次。这样大阵列白天的包量
     * 从"每 4 tick N 个"降到"每个阵列每周期最多 1 个 + 形状变化时每个成员 1 个"。
     */
    private void syncMemberIfNeeded(Level level) {
        if (level.isClientSide() || isRemoved()) {
            return;
        }
        boolean changed = lastSyncedOrigin == null || originPos == null
                || !lastSyncedOrigin.equals(originPos)
                || syncArraySize != lastSyncedArraySize
                || syncArrayW != lastSyncedArrayW
                || syncArrayD != lastSyncedArrayD;
        aggregateDirty = false;
        if (!changed) {
            return;
        }
        lastSyncedOrigin = originPos;
        lastSyncedArraySize = syncArraySize;
        lastSyncedArrayW = syncArrayW;
        lastSyncedArrayD = syncArrayD;
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** 能量是否值得再发一次包：只有能量池持有者（原点）才有意义 */
    /** 池电量写回成员的阈值：约 5 个结算周期，至少 1，最多池容量的 5% */
    private static int poolSyncStep(int totalRate, SolarPanelBlockEntity master) {
        int cap = master.type().bufferCapacity();
        int step = Math.max(1, totalRate * UPDATE_INTERVAL * 5);
        return Math.min(step, Math.max(1, cap / 20));
    }

    private boolean energyNeedsSync() {
        if (this != master() || energy == lastSyncedEnergy) {
            return false;
        }
        int cap = type().bufferCapacity();
        // 阈值原来固定为 cap/100：幕墙池子 40,960 ⇒ 要涨 409 FE 才发一次包，
        // 而单块幕墙只有 1~2 FE/t，眼镜面板要 4 分钟才动一次，实测就是"缓存不动"。
        // 改成按**当前发电量**自适配：约 5 个结算周期为一个包，
        // 小功率阵列刷新快、大阵列仍然省带宽。
        int step = Math.max(1, Math.max(currentRate, syncTotalRate) * UPDATE_INTERVAL * 5);
        step = Math.min(step, Math.max(1, cap / 20));   // 大阵列最多 5% 一跳
        return energy == 0 || energy == cap
                || Math.abs(energy - lastSyncedEnergy) >= step;
    }

    /**
     * 遮挡系数：
     *   1.00  前方/上方是空气，且能看到天空
     *   0.10  被**非完整方块**挡住（台阶、栅栏、树叶等），或前方是空气但看不到天空（屋檐下）
     *   0.00  被完整方块挡死
     * 平放板看上方一格；贴墙板看朝外的那一格。
     */
    /** 天空占比采样的 h 上限（用户定 100）：h = min(阵列 Y 块数, 100) */


    /** 玻璃幕墙：阵列级天空占比（由原点算一次，写回全体） */
    private float syncOcclusion = 1.0F;

    /**
     * 玻璃幕墙的**小数电量残差**（&lt; 1 FE）。
     *
     * <p>每块 2 FE/t，天空占比每 0.1 一档；若按整数 FE/t 结算，0.4~0.9 七档都会被
     * {@code Math.round} 压成 1 FE/t，档位就等于白设。这里把小数部分攒在原点身上，
     * 攒满 1 FE 再进 {@link #energy}。**不落盘**：掉电最多丢 1 FE，不值得为它改存档格式。
     */
    private float energyFraction;
    /** 幕墙阵列级天空占比的采样周期（tick，0.6.4 用户同意由 20 放宽到 200） */
    private static final int SKY_RATIO_TICKS = 200;

    private long skyRatioTick = Long.MIN_VALUE;

    /**
     * 玻璃幕墙的阵列级天空占比。
     *
     * <p>规则（用户定，2026-12-12 回到原始公式）：h = min(配置上限 {@code glassCurtain.skySampleH},
     * 阵列 Y 块数)；采样平面取阵列**最下面一层**（y = minY，用户 2026-12-12 由最高点改来），XZ 范围是阵列外接盒向外各扩 h 格；
     * 逐格按几何高度图判"该列最高挡光块是否在本格之上"（不用光照，见 README §51.5），
     * 采样平面上的方块（含阵列自身）算被挡，故铺满即 0。
     *
     * <p>系数 = quantize( 可见 / (可见 + 被挡) )（面积占比，四舍五入到 0.1；阵列自身列不计）。
     */
    public static float skyRatio(Level level, List<BlockPos> members) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : members) {
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY());
            maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }
        if (minX > maxX) {
            return 1.0F;
        }
        int h = Math.max(1, Math.min(PhotonicsConfig.GLASS_CURTAIN_SKY_H.get(), maxY - minY + 1));
        int y = minY;   // 采样平面取阵列最低点（2026-12-12 由最高点改来）
        // 阵列自己占的列**不计入**：幕墙不遮自己，否则单块露天只有 8/9 = 0.9，永远给不满功率。
        // P2-5（0.6.1）：改用 long[] + 排序 + 二分，避免每次调用 new HashSet 与 Long 装箱。
        long[] selfColumns = new long[members.size()];
        int selfCount = 0;
        for (BlockPos p : members) {
            selfColumns[selfCount++] = packColumn(p.getX(), p.getZ());
        }
        Arrays.sort(selfColumns, 0, selfCount);
        // P2-4（0.6.1）：面积预算。半径 = 阵列高度（上限 100）→ 最高 201x201 = 40,401 格，
        // 对 1 宽 100 高的墙代价不成比例；超过预算就按 stride 跳采（比例保持无偏）。
        int sideX = maxX - minX + 1 + 2 * h;
        int sideZ = maxZ - minZ + 1 + 2 * h;
        int stride = skySampleStride(sideX, sideZ);
        int visible = 0;
        int blocked = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX - h; x <= maxX + h; x += stride) {
            for (int z = minZ - h; z <= maxZ + h; z += stride) {
                if (Arrays.binarySearch(selfColumns, 0, selfCount, packColumn(x, z)) >= 0) {
                    continue;
                }
                cursor.set(x, y, z);
                if (!level.isLoaded(cursor)) {
                    continue;
                }
                if (level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) <= y) {
                    visible++;
                } else {
                    blocked++;
                }
            }
        }
        int total = visible + blocked;
        if (total <= 0) {
            return 1.0F;
        }
        // 面积占比：可见 / 总格数。每多挡一格就掉一点，0.1 档位才会均匀出现
        return quantizeSkyRatio((float) visible / (float) total);
    }

    /** 每次天空采样最多多少格（0.6.1）：超过就按 stride 跳采，防止 201×201 的查询量 */
    private static final int SKY_SAMPLE_BUDGET = 4096;

    /**
     * 采样步长：面积 ≤ {@link #SKY_SAMPLE_BUDGET} 时为 1（与 0.6.0 完全一致），
     * 否则取 ceil(sqrt(面积/预算))，保证采样格数落回预算附近。
     * 公开给用例断言。
     */
    public static int skySampleStride(int sideX, int sideZ) {
        long cells = (long) sideX * (long) sideZ;
        if (cells <= SKY_SAMPLE_BUDGET) {
            return 1;
        }
        return (int) Math.ceil(Math.sqrt((double) cells / (double) SKY_SAMPLE_BUDGET));
    }

    /** XZ 列打包成 long（只关心水平坐标，用于排除阵列自身列） */
    private static long packColumn(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    /**
     * 把原始比值量化到 **0.1 一档**（四舍五入，用户 2026-12-12 定）。
     *
     * <p>3/6=0.5 → 0.5；10/15=0.667 → 0.7；1/8=0.125 → 0.1；超过 1 的先钳到 1.0。
     * 这样 0.9 / 0.8 / 0.7 … 这些"光照档位"才会出现（原来的连续值在实测里只剩 0 和 1）。
     */
    public static float quantizeSkyRatio(float raw) {
        float clamped = Math.min(1.0F, Math.max(0.0F, raw));
        return Math.round(clamped * 10.0F) / 10.0F;
    }

    /**
     * "完整方块"口径（用户定：**树叶算不完整方块**）。
     *
     * <p>树叶在碰撞箱上确实是满格立方体（`isCollisionShapeFullBlock` 返回 true），
     * 但它不漏光、可透视，按"完整方块"处理会让一块树叶直接把面板打到 0、
     * 天空占比被整片判成"被挡"。所以两处判定统一走这里：
     * 完整方块 = 碰撞箱满格 **且** 不在 {@link BlockTags#LEAVES}。
     * 树叶在 {@link #occlusionFactor} 里另有规则：整条扫描链只算一次 0.9。
     */
    private static boolean isFullOccluder(Level level, BlockPos pos, BlockState state) {
        return state.isCollisionShapeFullBlock(level, pos) && !state.is(BlockTags.LEAVES);
    }

    public static float occlusionFactor(Level level, BlockPos pos, Direction facing) {
        // 玻璃幕墙是"采光构件"：不按安装位置判遮挡（装在立面上也照常发电），恒 1.0
        if (level.getBlockState(pos).getBlock() instanceof SolarPanelBlock panelAt
                && panelAt.type() == SolarPanelType.GLASS_CURTAIN) {
            return 1.0F;
        }
        // 沿板面朝外方向扫描最多 6 格：
        //  · 遇到完整方块 → 完全挡死（0）
        //  · 每个"非完整方块"贡献 0.9，多个连乘；树叶例外：整条链只算一次 0.9（用户规则）
        //  · 超过 5 个非完整方块 → 直接 0（用户规则）
        //  · 一个都没有 → 看得到天空 1.0 / 看不到 0.10（保留原语义）
        BlockPos.MutableBlockPos cursor = pos.mutable();
        int nonFull = 0;
        boolean leavesCounted = false;
        for (int i = 0; i < 6; i++) {
            cursor.move(facing);
            if (!level.isLoaded(cursor)) {
                break;
            }
            BlockState state = level.getBlockState(cursor);
            if (state.isAir()) {
                continue;
            }
            // 玻璃幕墙：同类之间不互相遮挡（同一片幕墙不该挡自己人），直接跳过
            boolean curtain = state.getBlock() instanceof SolarPanelBlock panel
                    && panel.type() == SolarPanelType.GLASS_CURTAIN;
            if (curtain) {
                continue;
            }
            if (isFullOccluder(level, cursor, state)) {
                return 0.0F;
            }
            // 树叶算不完整方块，但整条扫描链**只算一次** 0.9：
            // 树叶是随机贴图的薄遮挡层，叠 3 块并不比 1 块更挡光，连乘会把露天树荫算成 0.729/0.59。
            if (state.is(BlockTags.LEAVES)) {
                if (leavesCounted) {
                    continue;
                }
                leavesCounted = true;
            }
            if (++nonFull > 5) {
                return 0.0F;
            }
        }
        if (nonFull == 0) {
            BlockPos first = pos.relative(facing);
            return level.canSeeSky(first) ? 1.0F : 0.10F;
        }
        return (float) Math.pow(0.9D, nonFull);
    }

    /**
     * 当前存档的"实际世界限高"：取主世界（overworld）的 getMaxBuildHeight()。
     *
     * 高度类模组通常改的是维度类型（dimension_type），而 Sable 子世界的维度类型
     * 是独立的、与存档无关，所以结构内不能直接用自身 Level 的限高。
     * 取不到服务端（纯客户端早期）时退回自身 Level 的限高。
     */
    /**
     * {@link #saveHeightLimit} 的缓存（存档级常量，进程内不变）。
     *
     * <p>原实现**每个面板每个结算周期**都要走一次 {@code level.getServer().overworld()}。
     * 这里只缓存一个有符号整型：值对所有维度都一样（取的是主世界限高），
     * 而且**刻意不持有 Level 引用** —— 那样会把已卸载的存档世界钉在内存里。
     * 服务端不可用时（客户端早期）不写缓存，避免把临时值钉死。
     */
    private static int cachedHeightTop = Integer.MIN_VALUE;

    private static int saveHeightLimit(Level level) {
        if (cachedHeightTop != Integer.MIN_VALUE) {
            return cachedHeightTop;
        }
        var server = level.getServer();
        var overworld = server != null ? server.overworld() : null;
        if (overworld == null) {
            return level.getMaxBuildHeight();   // 客户端早期：不缓存
        }
        int top = overworld.getMaxBuildHeight();
        cachedHeightTop = top;
        return top;
    }

    /**
     * 群系系数：以平原（baseTemperature ≈ 0.8）为基准 1.0，
     * 温度每比基准高 1 → +biomeSlope；结果夹在 [0, biomeMax]。
     * 沙漠 ≈ 1.20（触顶）、雪地 ≈ 0.8、下界温度 2.0 也触顶 1.20。
     * 下界 / 末地直接归 0（不产电）。
     */
    public static float biomeFactor(Level level, BlockPos pos) {
        if (level.dimension() == Level.NETHER || level.dimension() == Level.END) {
            return 0.0F;
        }
        float temp = level.getBiome(pos).value().getBaseTemperature();
        float f = 1.0F + (temp - 0.8F) * PhotonicsConfig.BIOME_SLOPE.get().floatValue();
        return Math.max(0.0F, Math.min(PhotonicsConfig.BIOME_MAX.get().floatValue(), f));
    }

    /**
     * 海拔系数：
     *   海平面(seaLevel)及以下 → min（默认 0.80）
     *   系数最高点 maxY 及以上 → max（默认 1.40）
     *   之间线性插值。
     * maxY = 世界限高 - (世界限高 - 海平面) / 4
     * 默认：320 - (320 - 64) / 4 = 256。
     */
    public static float altitudeFactor(Level level, BlockPos pos) {
        return altitudeFactor(level.getMaxBuildHeight(), pos.getY());
    }

    /**
     * 用显式世界限高计算海拔系数。
     *
     * 之所以要能传 top：Sable 结构内的面板拿到的是**子世界**的 Level，
     * 它的维度类型固定为某个高度（实测恒为 1024），与当前存档实际限高无关。
     * 结构内必须改用「当前存档主世界的限高」，才能和地面板保持一致。
     */
    public static float altitudeFactor(int top, int y) {
        int seaLevel = PhotonicsConfig.ALTITUDE_SEA_LEVEL.get();
        int maxY = top - (top - seaLevel) / 4;
        float min = PhotonicsConfig.ALTITUDE_MIN.get().floatValue();
        float max = PhotonicsConfig.ALTITUDE_MAX.get().floatValue();
        if (y <= seaLevel) {
            return min;
        }
        if (y >= maxY) {
            return max;
        }
        if (maxY <= seaLevel) {
            // 退化保护：世界限高低于海平面时，避免除零，直接取上限
            return max;
        }
        return min + (y - seaLevel) * (max - min) / (maxY - seaLevel);
    }

    /** 太阳高度系数：0 = 日出/日落，1 = 正午，夜晚 0 */
    public static float sunFactor(long dayTime) {
        long t = Math.floorMod(dayTime, 24000L);
        if (t >= 12000L) {
            return 0.0F;
        }
        double x = Math.PI * (t / 12000.0);
        return (float) Math.max(0.0D, Math.sin(x));
    }

    // ---------------------------------------------------------------- 眼镜提示

    /**
     * 眼镜面板：整片阵列的汇总。
     *
     * <p><b>这里只读同步字段，不做任何世界查询。</b>
     * 这个方法是 Create 的**客户端**每帧回调。早期版本在这里调 {@code subArray()}
     * 与 {@code getBlockEntity()} 遍历成员，有两个问题：
     * <ul>
     *   <li><b>正确性</b>：服务器上阵列常跨多个区块，客户端本地只加载了一部分，
     *       {@code scan()} 会被 {@code isLoaded} 截断 → 玩家看到「1 / 64 块」这种假数据。</li>
     *   <li><b>性能</b>：每 40~55 tick 一次 O(256) BFS，外加每 tick O(n) 次
     *       {@code getBlockEntity}，全部压在客户端渲染线程上。</li>
     * </ul>
     * 现在成员数 / 总发电 / 聚合状态 / 池量都由服务端在 {@code updateGeneration} 里算好，
     * 随方块实体同步下来 —— 客户端只做读取与排版，零推断。
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        // 0.6.4：成员只同步 originPos / 形状；显示数据在原点 BE 上，客户端按坐标取原点
        SolarPanelBlockEntity view = this;
        if (level != null && !syncIsMaster && originPos != null && !originPos.equals(worldPosition)
                && level.getBlockEntity(originPos) instanceof SolarPanelBlockEntity origin
                && origin.syncIsMaster) {
            view = origin;
        }
        SolarPanelType type = view.type();
        int members = view.syncArraySize;
        int totalRate = view.syncTotalRate;
        Status aggStatus = view.syncAggStatus;
        // 容量以服务端为准：COMMON 配置两端各读本地文件，客户端自己算会漂移。
        // 旧档/首次同步前 PoolCap 为 0，退回本地值（此时通常也正确，因为默认配置一致）。
        int cap = view.syncPoolCap > 0 ? view.syncPoolCap : type.bufferCapacity();

        int maxOutput = Math.round(type.maxOutput * members);

        tooltip.add(Component.translatable(type.titleKey())
                .append(Component.literal(" ×" + members))
                .withStyle(ChatFormatting.WHITE));

        // 幕墙按精确值显示（一位小数）：整数 rate 只有 0/1/2，和实际电量对不上
        String rateText = type == SolarPanelType.GLASS_CURTAIN
                ? String.format(java.util.Locale.ROOT, "%.1f", view.syncTotalRateExact)
                : String.valueOf(totalRate);
        tooltip.add(Component.translatable("tooltip.create_photonics.output")
                .withStyle(ChatFormatting.GRAY)
                .append(Component.literal(rateText + " FE/t")
                        .withStyle(view.syncTotalRateExact > 0.0F || totalRate > 0 ? ChatFormatting.AQUA : ChatFormatting.DARK_GRAY))
                .append(Component.literal("（满编 " + maxOutput + " FE/t）")
                        .withStyle(ChatFormatting.DARK_GRAY)));

        // 幕墙特有：把阵列级遮挡系数（天空占比）直接显示出来
        if (type == SolarPanelType.GLASS_CURTAIN) {
            tooltip.add(Component.translatable("tooltip.create_photonics.sky_ratio")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(String.format(java.util.Locale.ROOT, "%.1f", view.syncOcclusion))
                            .withStyle(ChatFormatting.YELLOW)));
        }

        tooltip.add(Component.translatable("tooltip.create_photonics.status")
                .withStyle(ChatFormatting.GRAY)
                .append(Component.translatable(keyOf(aggStatus)).withStyle(colorOf(aggStatus))));

        tooltip.add(Component.translatable("tooltip.create_photonics.array")
                .withStyle(ChatFormatting.GRAY)
                .append(Component.literal(members + " / " + type.maxCells + " 块（"
                                + view.syncArrayW + "×" + view.syncArrayD + "）")
                        .withStyle(ChatFormatting.WHITE)));

        tooltip.add(Component.translatable("tooltip.create_photonics.buffer")
                .withStyle(ChatFormatting.GRAY)
                .append(Component.literal(view.syncPoolEnergy + " / " + cap + " FE")
                        .withStyle(ChatFormatting.DARK_AQUA)));

        boolean isMaster = syncIsMaster;   // 本块是不是原点（"我"的身份，不是 view 的）
        tooltip.add(Component.translatable("tooltip.create_photonics.is_master")
                .withStyle(ChatFormatting.GRAY)
                .append(Component.translatable(isMaster
                                ? "tooltip.create_photonics.is_master.yes"
                                : "tooltip.create_photonics.is_master.no")
                        .withStyle(isMaster ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)));

        return true;
    }

    private static String keyOf(Status status) {
        return switch (status) {
            case RUNNING -> "tooltip.create_photonics.status.running";
            case NIGHT -> "tooltip.create_photonics.status.night";
            case BLOCKED -> "tooltip.create_photonics.status.blocked";
            case OVERSIZED -> "tooltip.create_photonics.status.oversized";
        };
    }

    private static ChatFormatting colorOf(Status status) {
        return switch (status) {
            case RUNNING -> ChatFormatting.GREEN;
            case NIGHT -> ChatFormatting.GRAY;
            case BLOCKED -> ChatFormatting.RED;
            case OVERSIZED -> ChatFormatting.GOLD;
        };
    }

    // ---------------------------------------------------------------- 能量

    private final IEnergyStorage energyStorage = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            return 0;
        }

        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            SolarPanelBlockEntity m = master();
            int extracted = Math.min(m.energy, Math.max(0, maxExtract));
            if (!simulate && extracted > 0) {
                m.energy -= extracted;
                m.setChanged();
            }
            return extracted;
        }

        @Override
        public int getEnergyStored() {
            return master().energy;
        }

        @Override
        public int getMaxEnergyStored() {
            return type().bufferCapacity();
        }

        @Override
        public boolean canExtract() {
            return true;
        }

        @Override
        public boolean canReceive() {
            return false;
        }
    };

    public IEnergyStorage getEnergyStorage() {
        return energyStorage;
    }

    public int getCurrentRate() {
        return currentRate;
    }

    public Status getStatus() {
        return status;
    }

    // ---------------------------------------------------------------- 阵列破坏联动

    /** 直接设置能量池（放置时清零用） */
    public void setEnergy(int value) {
        int clamped = Math.max(0, Math.min(type().bufferCapacity(), value));
        if (energy != clamped) {
            energy = clamped;
            energyFraction = 0.0F;   // P1-2（0.6.1）：清零时残差一起清，避免残留 ≤1 FE
            setChanged();
            if (level != null && !level.isClientSide()) {
                // 只同步外观/数值，不做邻居更新：面板不支撑红石元件、也没有形状依赖它。
                // 与 syncIfNeeded 保持同一 flags，避免 6 邻方块各跑一次 neighborChanged。
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(),
                        Block.UPDATE_CLIENTS);
            }
        }
    }

    /** 清空能量池（阵列被破坏时用） */
    void clearEnergy() {
        energyFraction = 0.0F;   // P1-2（0.6.1）：拆阵列时残差一起清
        if (energy != 0) {
            energy = 0;
            setChanged();
        }
    }

    public int getStoredEnergy() {
        return energy;
    }

    @Override
    public void setRemoved() {
        // 只在"方块真的被拆掉"时清掉自己的存量。
        // 这里绝不能去碰别的坐标（getBlockEntity / getBlockState / BFS）：
        // 区块卸载、保存存档都会走 setRemoved，跨区块查询会同步拉取区块导致死锁，
        // 表现为退出游戏时永久卡在 "Saving worlds"。
        // 邻接阵列的能量池清理放在 SolarPanelBlock#onRemove（正常破坏，区块一定是加载的）。
        if (level != null && !level.isClientSide()
                && level.isLoaded(worldPosition)
                && !(level.getBlockState(worldPosition).getBlock() instanceof SolarPanelBlock)) {
            energy = 0;
        }
        super.setRemoved();
    }

    // ---------------------------------------------------------------- 同步 / 存档

    /**
     * 存档与网络包共用的字段写入。
     *
     * <p>提取出来的原因：{@code saveAdditional} 与 {@code getUpdateTag} 原本各写一遍字段，
     * 改一处漏一处就会造成「客户端显示和服务端存档不一致」这类难查的问题。
     *
     * <p><b>这里只能读预置字段，不能做任何世界查询。</b>
     * 它被 {@code saveAdditional} 共用，而后者可能发生在区块卸载/存档阶段；
     * 此时调 {@code subArray()} / {@code master()} 会跨区块查询，
     * 正是「卡在 Saving worlds」那类死锁的成因。
     * 所有 sync* 字段都在 {@code updateGeneration} 里预先算好。
     */
    private void writeSync(CompoundTag tag) {
        tag.putInt("Energy", energy);
        tag.putInt("Rate", currentRate);
        tag.putInt("Status", status.ordinal());
        tag.putInt("Flow", flowRate);
        // 显示用的事实（服务端权威值）
        tag.putInt("ArraySize", syncArraySize);
        tag.putInt("ArrayW", syncArrayW);
        tag.putInt("ArrayD", syncArrayD);
        tag.putInt("PoolEnergy", syncPoolEnergy);
        tag.putInt("PoolCap", syncPoolCap);
        tag.putBoolean("IsMaster", syncIsMaster);
        tag.putInt("TotalRate", syncTotalRate);
        tag.putFloat("TotalRateExact", syncTotalRateExact);
        // 遮挡系数（天空占比）：不写进这里的话客户端永远读到字段默认值 1.0 → 眼镜面板上的数字不动
        tag.putFloat("SkyRatio", syncOcclusion);
        tag.putInt("AggStatus", syncAggStatus.ordinal());
        // 0.6.4：阵列原点。成员客户端靠它在 goggle 时读原点 BE 的同步字段。
        if (originPos != null) {
            tag.putLong("Origin", originPos.asLong());
        }
    }

    /**
     * 0.6.4：面板不再有 ticker。区块加载 / 放置后先走一次"登记 + 刷新"（会重算阵列并给原点排期），
     * 这样到期队列能接管；同时把并阵缓存失效，避免读到加载前/半加载时的旧阵列。
     */
    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        if (level != null && !level.isClientSide()) {
            originPos = null;
            invalidateArray();
            SolarPanelBlock.markDirty(level, worldPosition);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        writeSync(tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        // 坏档 / 手改 NBT 可能带进超容量或负值，这里夹一次，避免池子越界后永远抽不干
        energy = Math.max(0, Math.min(type().bufferCapacity(), tag.getInt("Energy")));
        currentRate = tag.getInt("Rate");
        int s = tag.getInt("Status");
        status = s >= 0 && s < Status.values().length ? Status.values()[s] : Status.NIGHT;
        flowRate = tag.getInt("Flow");
        // 显示用的事实：旧档没有这些键 → getInt 返回 0 → 用 max(1,…) 兜成「1 块」而不是「0 块」。
        // 服务端下一次 updateGeneration（≤4 tick）就会写对，所以不需要迁移脚本。
        syncArraySize = Math.max(1, tag.getInt("ArraySize"));
        syncArrayW = Math.max(1, tag.getInt("ArrayW"));
        syncArrayD = Math.max(1, tag.getInt("ArrayD"));
        syncPoolEnergy = tag.getInt("PoolEnergy");
        syncPoolCap = tag.getInt("PoolCap");
        syncIsMaster = tag.getBoolean("IsMaster");
        syncTotalRate = tag.getInt("TotalRate");
        syncTotalRateExact = tag.getFloat("TotalRateExact");
        syncOcclusion = tag.contains("SkyRatio") ? tag.getFloat("SkyRatio") : 1.0F;
        int agg = tag.getInt("AggStatus");
        syncAggStatus = agg >= 0 && agg < Status.values().length ? Status.values()[agg] : Status.NIGHT;
        originPos = tag.contains("Origin") ? BlockPos.of(tag.getLong("Origin")) : null;
        // 载入后强制重算一次并发包，别让「读完档显示上一帧的旧值」复活
        lastSyncedRate = Integer.MIN_VALUE;
        lastSyncedStatus = -1;
        lastSyncedEnergy = -1;
        lastSyncedArraySize = -1;
        lastSyncedOrigin = null;
        lastSyncedArrayW = -1;
        lastSyncedArrayD = -1;
        lastBlockUpdateTick = Long.MIN_VALUE;
        lastMarkedRate = Integer.MIN_VALUE;
        lastMarkedStatus = null;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        writeSync(tag);
        return tag;
    }
}

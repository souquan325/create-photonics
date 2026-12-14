package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 动力线：1 格方块，六向自动连接，把 FE 从一头直通到另一头（整条网上限 19200 FE/t）。
 *
 * <h2>渲染：核心 + 六条臂，不做"形态模型族"</h2>
 * 模型只有两个几何件：{@code power_cable_core}（5..11 的立方）和 {@code power_cable_arm}
 * （5,5,0 → 11,11,5 的一条臂）。blockstate 用 multipart 把核心和最多六条臂叠出来，
 * 每条臂只是**同一份几何**做 90° 步进旋转。
 *
 * <p>这一点是刻意的，也是这一版和之前最大的差别：不写 corner / T / cross 模型。
 * 拐角就是两条正交的臂在核心立方里相交，核心把内侧缺口填满 ——
 * 于是"拐角模型和直线模型截面差 0.25px"这类**错台问题在结构上不存在**，
 * 因为没有第二份可以对不齐的几何。
 *
 * <h2>连接规则</h2>
 * 邻居是<b>动力线</b> → {@link Connection#CABLE}；邻居在该面提供了
 * {@code IEnergyStorage} 能力 → {@link Connection#DEVICE}；其余 {@link Connection#NONE}。
 *
 * <p>CABLE 与 DEVICE 现在渲染完全一样，之所以还是分开记：接口套环（方案 B）要叠在
 * DEVICE 面上，而**给已有方块加属性会让旧存档的方块状态失配**（属性对不上 → 整块不渲染）。
 * 现在一次把状态定义到位，后面加外观就不用动存档语义。
 *
 * <h2>为什么没有碰撞</h2>
 * 电线不该挡路。{@code noCollission} 让玩家可以穿过，但 {@link #getShape} 仍返回整格，
 * 否则选中框只有细线那么点、根本点不到。
 */
public class PowerCableBlock extends Block implements EntityBlock {

    /** 这一面接了什么 */
    public enum Connection implements StringRepresentable {
        /** 空气 / 普通方块 / 接触面被手动断开 */
        NONE("none"),
        /** 另一根动力线 */
        CABLE("cable"),
        /** 在该面提供了能量能力的方块（电机 / 电瓶 / 光伏板…） */
        DEVICE("device");

        private final String name;

        Connection(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public static final EnumProperty<Connection> NORTH = EnumProperty.create("north", Connection.class);
    public static final EnumProperty<Connection> EAST = EnumProperty.create("east", Connection.class);
    public static final EnumProperty<Connection> SOUTH = EnumProperty.create("south", Connection.class);
    public static final EnumProperty<Connection> WEST = EnumProperty.create("west", Connection.class);
    public static final EnumProperty<Connection> UP = EnumProperty.create("up", Connection.class);
    public static final EnumProperty<Connection> DOWN = EnumProperty.create("down", Connection.class);

    private static final Direction[] DIRECTIONS = Direction.values();

    /** 负向对照开关：临时置 true 可让连接判定恒为 NONE，用来验证用例不是空转。 */
    private static final boolean NEGATIVE_CONTROL = false;

    public PowerCableBlock(Properties props) {
        super(props);
        BlockState state = defaultBlockState();
        for (Direction dir : DIRECTIONS) {
            state = state.setValue(property(dir), Connection.NONE);
        }
        registerDefaultState(state);
    }

    public static EnumProperty<Connection> property(Direction dir) {
        return switch (dir) {
            case NORTH -> NORTH;
            case EAST -> EAST;
            case SOUTH -> SOUTH;
            case WEST -> WEST;
            case UP -> UP;
            case DOWN -> DOWN;
        };
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(NORTH, EAST, SOUTH, WEST, UP, DOWN);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PowerCableBlockEntity(pos, state);
    }

    // ---------------------------------------------------------------- 连接状态

    /**
     * 判定 pos 这一格在 dir 方向上接了什么。
     *
     * <p>这是**双向谓词**：修的是"本格认为连上了、邻居认为没连"导致的单边半截臂。
     * 两侧都调同一个方法，所以结论天然一致。
     */
    public static Connection connection(LevelReader level, BlockPos pos, Direction dir) {
        if (NEGATIVE_CONTROL) {
            return Connection.NONE;      // 负向对照，验证完立刻改回 false
        }
        BlockPos neighborPos = pos.relative(dir);
        // 结构方块 / 世界生成阶段的 LevelReader 没有能力系统：只认线接线。
        if (!(level instanceof Level realLevel)) {
            return level.getBlockState(neighborPos).is(ModBlocks.POWER_CABLE.get())
                    ? Connection.CABLE
                    : Connection.NONE;
        }
        // 「先判加载，再读方块」：Level#getBlockState 在未加载区块上会同步拉取区块，
        // 这是本仓「卡在 Saving worlds」的死锁成因（其它扫描点都守着这一条）。
        //
        // 代价：边界线缆这一面会暂时判成 NONE。补齐路径有两条，缺一不可：
        //   ① 缺失区块里**有线缆** → 它的 onLoad 会登记本坐标（PowerCableBlockEntity#onLoad）；
        //   ② 缺失区块里**没有线缆**（只放了电瓶/光伏板）→ 走「未决面」登记 + ChunkEvent.Load
        //      （见 noteUnresolved / onChunkLoaded）。只做 ① 会让这种情形永远补不上。
        if (!realLevel.isLoaded(neighborPos)) {
            return Connection.NONE;
        }
        if (realLevel.getBlockState(neighborPos).is(ModBlocks.POWER_CABLE.get())) {
            return Connection.CABLE;
        }
        IEnergyStorage cap = realLevel.getCapability(
                Capabilities.EnergyStorage.BLOCK, neighborPos, null, null, dir.getOpposite());
        if (cap == null) {
            return Connection.NONE;
        }
        // 只认"真的能用"的池子：有些方块会挂一个什么都不做的 handler
        if (!cap.canReceive() && !cap.canExtract()) {
            return Connection.NONE;
        }
        return Connection.DEVICE;
    }

    /** 把六个方向重算一遍（放置时用） */
    public static BlockState refresh(LevelReader level, BlockPos pos, BlockState state) {
        BlockState result = state;
        for (Direction dir : DIRECTIONS) {
            result = result.setValue(property(dir), connection(level, pos, dir));
        }
        return result;
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (!level.getBlockState(pos).canBeReplaced(context)) {
            return null;
        }
        return refresh(level, pos, defaultBlockState());
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState,
                           boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide) {
            PowerCableNetwork.invalidate(level);
            // 刚放下：朝外那几个还没加载的面上"是不是设备"现在无从判断，记账等区块加载
            noteUnresolvedFaces(level, pos);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState,
                            boolean movedByPiston) {
        super.onRemove(state, level, pos, newState, movedByPiston);
        if (!level.isClientSide) {
            PowerCableNetwork.invalidate(level);
        }
    }

    /**
     * 邻居变了：只重算受影响的那一面。
     *
     * <p>连接值真的变了才清网络缓存 —— 否则每一次邻居更新都会让所有线缆重建 BFS。
     */
    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        BlockState result = super.updateShape(state, direction, neighborState, level, pos, neighborPos);
        if (!(level instanceof Level realLevel) || realLevel.isClientSide) {
            return result;
        }
        Connection conn = connection(realLevel, pos, direction);
        if (state.getValue(property(direction)) != conn) {
            result = result.setValue(property(direction), conn);
            PowerCableNetwork.invalidate(realLevel);
        }
        // 这一面是因为「邻居未加载」才判成 NONE 的话，记下来等那个区块加载再定论。
        // 只有这一个面需要记账（本次 updateShape 只重算了 direction 那一面）。
        if (conn == Connection.NONE && !realLevel.isLoaded(neighborPos)) {
            noteUnresolved(realLevel, pos, neighborPos);
        }
        return result;
    }

    // ---------------------------------------------------------------- 延迟合并刷新

    /**
     * 待刷新坐标，按 Level 分组。
     *
     * <h2>为什么需要这一层</h2>
     * 判定"这一面接了什么"必须先知道邻居区块有没有加载（未加载 = 不知道，不能猜）。
     * 把守卫摆到读方块之前以后，边界线缆在放置时会把那一面判成 {@link Connection#NONE}，
     * 而区块后来加载**不会**给线缆发邻居更新 —— 于是这一面会永久停在 NONE，
     * 表现为"电缆臂缺一截、再也不会长回来"。这是把守卫提前必须一起解决的代价。
     *
     * <p>补齐时机就是"对面区块加载"：那一刻对面区块里的线缆会走 {@code onLoad}，
     * 由 {@link PowerCableBlockEntity#onLoad()} 把两侧坐标登记到这里，tick 末尾重算六面。
     *
     * <h2>为什么用 WeakHashMap</h2>
     * 与 {@code SolarPanelBlock#PENDING} 同一套理由：Sable 这类会创建大量子世界的模组
     * 用维度 key 索引会造成无界增长，而 Level 实例被回收后条目自动失效。
     * 只由服务端主线程访问（登记与冲刷都被 {@code isClientSide()} 守着）。
     */
    private static final Map<Level, Set<BlockPos>> PENDING = new WeakHashMap<>();

    /** 每次 flush 最多处理多少个种子；单个种子的刷新只覆盖自己＋六个邻居，代价有界 */
    private static final int MAX_SEEDS_PER_TICK = 32;

    /** flush 期间抑制重复登记：刷新里的 setBlock 会再次触发 onPlace / updateShape */
    private static boolean duringFlush;

    /** 登记一个待刷新坐标。不做任何方块查询，因此可在 onLoad 里安全调用。 */
    public static void markDirty(Level level, BlockPos pos) {
        if (duringFlush || level.isClientSide()) {
            return;
        }
        PENDING.computeIfAbsent(level, k -> new LinkedHashSet<>()).add(pos.immutable());
    }

    /**
     * 「未决面」登记：{@code 缺失区块 → 该区块边上那些还没定论的线缆坐标}。
     *
     * <h2>为什么需要它</h2>
     * {@link #connection} 在邻居区块未加载时只能回答 {@link Connection#NONE}（不知道，不猜）。
     * 但 NONE 会被写进 blockstate，而区块后来加载**不会**给线缆发邻居更新 ——
     * 于是那一面永久停在 NONE。最典型的是"线缆在已加载区、电瓶在未加载区"：
     * 那个区块里没有线缆，靠线缆的 {@code onLoad} 永远等不到触发。
     *
     * <p>所以反向记一笔：判成未知时按"缺失的那个区块"索引本坐标；
     * 该区块加载时（{@link #onChunkLoaded}）把它重新丢进 {@link #PENDING}，
     * 由 tick 末尾重算 —— 那时区块已经收尾，能力查询才有意义。
     *
     * <p>只在服务端写入。{@code connection()} 本身也会跑客户端预测路径，所以登记不放在它里面。
     */
    private static final Map<Level, Map<Long, Set<BlockPos>>> UNRESOLVED = new WeakHashMap<>();

    private static long chunkKey(BlockPos pos) {
        return ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** 记下：{@code cablePos} 这一格朝向 {@code unknownNeighbor} 的那一面还没定论。 */
    private static void noteUnresolved(Level level, BlockPos cablePos, BlockPos unknownNeighbor) {
        if (level.isClientSide()) {
            return;
        }
        UNRESOLVED.computeIfAbsent(level, k -> new HashMap<>())
                .computeIfAbsent(chunkKey(unknownNeighbor), k -> new HashSet<>())
                .add(cablePos.immutable());
    }

    /** 六面扫一遍，把朝外未加载的面记下来。刷新收尾时调用（见 {@link #mergeRefresh}）。 */
    public static void noteUnresolvedFaces(Level level, BlockPos cablePos) {
        if (level.isClientSide()) {
            return;
        }
        for (Direction d : DIRECTIONS) {
            BlockPos n = cablePos.relative(d);
            if (!level.isLoaded(n)) {
                noteUnresolved(level, cablePos, n);
            }
        }
    }

    /**
     * 某个区块加载了：把它名下记着的"未决线缆"重新丢进 {@link #PENDING}。
     *
     * <p>丢进 PENDING 而不是当场重算，是因为 PENDING 由 {@code LevelTickEvent.Post} 消费 ——
     * 那时区块加载已经收尾、能力系统可用，不会查到半成品。
     */
    public static void onChunkLoaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        // PENDING / UNRESOLVED 都是"只由主线程访问"的普通集合（与 SolarPanelBlock 同约定）。
        // ChunkEvent.Load 正常就在主线程发放；万一有线程化模组把它挪到工作线程，
        // 这里重投回主线程，而不是让静态集合冒并发修改的风险。
        if (!level.getServer().isSameThread()) {
            level.getServer().execute(() -> onChunkLoaded(event));
            return;
        }
        Map<Long, Set<BlockPos>> byChunk = UNRESOLVED.get(level);
        if (byChunk == null) {
            return;
        }
        ChunkPos loaded = event.getChunk().getPos();
        Set<BlockPos> cables = byChunk.remove(ChunkPos.asLong(loaded.x, loaded.z));
        if (cables == null) {
            return;
        }
        for (BlockPos p : cables) {
            markDirty(level, p);
        }
        if (byChunk.isEmpty()) {
            UNRESOLVED.remove(level);
        }
    }

    /**
     * tick 末尾合并刷新。
     *
     * <p>没有待处理坐标时只做一次 Map 查找就返回 —— 稳态零成本，不遍历方块、不查世界。
     */
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Set<BlockPos> pending = PENDING.get(level);
        if (pending == null || pending.isEmpty()) {
            return;
        }
        flush(level, pending);
    }

    private static void flush(ServerLevel level, Set<BlockPos> pending) {
        Set<BlockPos> seeds = new HashSet<>(pending);
        pending.clear();
        duringFlush = true;
        try {
            int budget = MAX_SEEDS_PER_TICK;
            for (BlockPos seed : seeds) {
                if (budget-- <= 0) {
                    pending.add(seed);      // 超出本 tick 预算，顺延
                    continue;
                }
                mergeRefresh(level, seed);
            }
        } finally {
            duringFlush = false;
        }
    }

    /** 服务端停止时清空，避免静态容器跨存档残留 */
    public static void clearPending() {
        PENDING.clear();
        UNRESOLVED.clear();
        duringFlush = false;
    }

    /** 重算 seed 这一格的六个方向；状态真的变了才写回（外观变化用 UPDATE_CLIENTS 足够） */
    private static void mergeRefresh(ServerLevel level, BlockPos seed) {
        if (!level.isLoaded(seed)) {
            return;
        }
        BlockState state = level.getBlockState(seed);
        if (!state.is(ModBlocks.POWER_CABLE.get())) {
            return;
        }
        BlockState refreshed = refresh(level, seed, state);
        if (refreshed != state) {
            level.setBlock(seed, refreshed, Block.UPDATE_CLIENTS);
        }
        // 仍然朝外未加载的那些面要接着记账，否则这次刷新会把它们从"未决"里丢掉
        noteUnresolvedFaces(level, seed);
    }

    // ---------------------------------------------------------------- 形状与掉落

    /** 选中框用整格（线太细，按模型给形状会点不到）；碰撞由 {@code noCollission} 关掉 */
    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        return Shapes.block();
    }

    /** 没有战利品表：自己掉 1 个（创造模式不掉，与原版一致） */
    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (!level.isClientSide && !player.isCreative()) {
            Block.popResource(level, pos, new ItemStack(ModBlocks.POWER_CABLE_ITEM.get()));
        }
    }
}

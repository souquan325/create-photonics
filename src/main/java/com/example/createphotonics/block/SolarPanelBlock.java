package com.example.createphotonics.block;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 光伏板方块：厚 1/16、四周各内缩 1/16 的薄板，可悬空放置（不能贴天花板底面）。
 * 四个方向各有一个连接状态：true = 该方向与同组面板相邻 → 补上 1/16 的缺口，阵列内部无缝；
 * 只有阵列最外圈才保留内缩的收边。
 *
 * <p>连接状态的刷新是<b>延迟合并</b>的，不再是放置时同步完成 —— 见 {@link #markDirty}。
 */
public class SolarPanelBlock extends BaseEntityBlock implements IWrenchable {

    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("create_photonics/panel");
    public static final BooleanProperty NORTH = BooleanProperty.create("north");
    public static final BooleanProperty SOUTH = BooleanProperty.create("south");
    public static final BooleanProperty EAST = BooleanProperty.create("east");
    public static final BooleanProperty WEST = BooleanProperty.create("west");
    /** 侧放板面内上/下方向是否与邻板相连（平放时恒为 false） */
    public static final BooleanProperty UP = BooleanProperty.create("up");
    public static final BooleanProperty DOWN = BooleanProperty.create("down");
    /** 板面法线：UP=平放；水平=贴在该方向的墙面上（背后贴着方块） */
    public static final net.minecraft.world.level.block.state.properties.DirectionProperty FACING =
            net.minecraft.world.level.block.state.properties.DirectionProperty.create("facing");

    /** 板本体：14×14，高 1/16 */
    private static final VoxelShape BASE = Shapes.box(1 / 16.0, 0.0, 1 / 16.0, 15 / 16.0, 1 / 16.0, 15 / 16.0);
    private static final VoxelShape STRIP_N = Shapes.box(1 / 16.0, 0.0, 0.0, 15 / 16.0, 1 / 16.0, 1 / 16.0);
    private static final VoxelShape STRIP_S = Shapes.box(1 / 16.0, 0.0, 15 / 16.0, 15 / 16.0, 1 / 16.0, 1.0);
    private static final VoxelShape STRIP_W = Shapes.box(0.0, 0.0, 1 / 16.0, 1 / 16.0, 1 / 16.0, 15 / 16.0);
    private static final VoxelShape STRIP_E = Shapes.box(15 / 16.0, 0.0, 1 / 16.0, 1.0, 1 / 16.0, 15 / 16.0);
    private static final VoxelShape CORNER_NW = Shapes.box(0.0, 0.0, 0.0, 1 / 16.0, 1 / 16.0, 1 / 16.0);
    private static final VoxelShape CORNER_NE = Shapes.box(15 / 16.0, 0.0, 0.0, 1.0, 1 / 16.0, 1 / 16.0);
    private static final VoxelShape CORNER_SW = Shapes.box(0.0, 0.0, 15 / 16.0, 1 / 16.0, 1 / 16.0, 1.0);
    private static final VoxelShape CORNER_SE = Shapes.box(15 / 16.0, 0.0, 15 / 16.0, 1.0, 1 / 16.0, 1.0);

    /** 按四位连接掩码缓存的碰撞/选取形状（bit0 N, bit1 S, bit2 E, bit3 W） */
    private static final VoxelShape[] SHAPES = new VoxelShape[16];

    static {
        for (int mask = 0; mask < 16; mask++) {
            boolean n = (mask & 1) != 0;
            boolean s = (mask & 2) != 0;
            boolean e = (mask & 4) != 0;
            boolean w = (mask & 8) != 0;
            VoxelShape shape = BASE;
            if (n) {
                shape = Shapes.or(shape, STRIP_N);
            }
            if (s) {
                shape = Shapes.or(shape, STRIP_S);
            }
            if (e) {
                shape = Shapes.or(shape, STRIP_E);
            }
            if (w) {
                shape = Shapes.or(shape, STRIP_W);
            }
            if (n && w) {
                shape = Shapes.or(shape, CORNER_NW);
            }
            if (n && e) {
                shape = Shapes.or(shape, CORNER_NE);
            }
            if (s && w) {
                shape = Shapes.or(shape, CORNER_SW);
            }
            if (s && e) {
                shape = Shapes.or(shape, CORNER_SE);
            }
            SHAPES[mask] = shape;
        }
    }

    private final SolarPanelType type;

    public SolarPanelBlock(Properties props, SolarPanelType type) {
        super(props);
        this.type = type;
        registerDefaultState(stateDefinition.any()
                .setValue(NORTH, false).setValue(SOUTH, false)
                .setValue(EAST, false).setValue(WEST, false)
                .setValue(FACING, Direction.UP)
                .setValue(UP, false).setValue(DOWN, false));
    }

    public SolarPanelType type() {
        return type;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(NORTH, SOUTH, EAST, WEST, UP, DOWN, FACING);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(props -> new SolarPanelBlock(props, type));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SolarPanelBlockEntity(pos, state);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    // 0.6.4：不再注册 block entity ticker（逐 tick 写法被禁止）。发电结算改由"原点到期队列"驱动，
    // 见文件末尾的 scheduleArrayTick / runDueArrayTicks（由 onLevelTick 里 O(1) 的到期检查消费）。

    // ---------------------------------------------------------------- 放置

    /**
     * 允许悬空放置（不要求下方有支撑），只保留"不能贴在天花板底面"这一条。
     * 目标格由 BlockPlaceContext 决定，点方块底面时直接不响应。
     */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        // 玻璃幕墙：纯立方体，不看朝向、无任何放置限制（用户要求）
        if (type == SolarPanelType.GLASS_CURTAIN) {
            return defaultBlockState();
        }
        // 其余面板保持原规则：不能贴天花板、目标格必须可放
        Direction face = context.getClickedFace();
        if (face == Direction.DOWN) {
            return null;
        }
        if (!context.canPlace()) {
            return null;
        }
        return defaultBlockState().setValue(FACING, face);
    }

    // ---------------------------------------------------------------- 扳手换向

    /**
     * 扳手换向的目标状态：**与「机械动力」原版风帆同一套规则**。
     *
     * <p>原版风帆是 {@code WrenchableDirectionalBlock}，其 {@code getRotatedBlockState} 的逻辑是：
     * <ul>
     *   <li>点击面的轴与当前法线同轴 → 不动（点在自己朝的那个面上，没有意义）</li>
     *   <li>否则把法线<b>绕点击面的轴顺时针转 90°</b></li>
     * </ul>
     * 于是"平放 → 右键侧面 → 竖放"、"竖放 → 右键另一个侧面 → 回到平放"都自然成立。
     *
     * <p><b>与原创的唯一差异</b>：本模组的四块板没有 {@code facing=down} 的 blockstate
     * （放置时也明确拒绝贴天花板），旋转落到 {@code DOWN} 会变成紫黑方块。
     * 所以顺时针结果若是 {@code DOWN}，改取逆时针 —— 对竖放板来说逆时针结果正好是
     * {@code UP}，也就是玩家想要的"再按一次切回横向"。
     * 风帆虽然生成了 down 变体，也统一走这条规则，避免同一套操作在两种方块上手感不同。
     */
    @Override
    public BlockState getRotatedBlockState(BlockState state, Direction clickedFace) {
        // 玻璃幕墙不参与扳手旋转（用户决定：移除扳手功能）。
        // 返回原状态后，onWrenched 里的 rotated == state 分支会直接 PASS。
        if (type == SolarPanelType.GLASS_CURTAIN) {
            return state;
        }
        Direction facing = state.getValue(FACING);
        if (facing.getAxis() == clickedFace.getAxis()) {
            return state;
        }
        Direction clockwise = facing.getClockWise(clickedFace.getAxis());
        Direction rotated = clockwise == Direction.DOWN
                ? facing.getCounterClockWise(clickedFace.getAxis())
                : clockwise;
        return rotated == facing ? state : state.setValue(FACING, rotated);
    }

    /**
     * 扳手右键：换向（横向 ⇄ 竖向）。
     *
     * <p>为什么只要 implements {@link IWrenchable} 就够了：Create 的
     * {@code WrenchItem#useOn} 里就是
     * <pre>
     * if (state.getBlock() instanceof IWrenchable w) {
     *     if (player.isShiftKeyDown() &amp;&amp; canWrenchPickup(state)) return 拾取;
     * }
     * ...
     * return player.isShiftKeyDown() ? w.onSneakWrenched(...) : w.onWrenched(...);
     * </pre>
     * 所以：潜行 + 扳手仍走"拾取"（五块板都在 {@code create:wrench_pickup} 里），
     * 不潜行的右键才进到这里。不需要自己判断手上是不是扳手。
     *
     * <p><b>转向要按"拆掉再放回"处理</b>：转完之后板面所在平面变了，
     * {@code scan} 的连通判定要求 {@code FACING} 相同，所以它会退出旧阵列、并入新阵列。
     * 阵列成员、原点、能量池归属都必须作废并重算 —— 与 {@link #onRemove} 的清池规则一致
     * （旧阵列的电不留在残骸里，也不复制到新阵列）。
     */
    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        BlockState rotated = getRotatedBlockState(state, context.getClickedFace());
        if (rotated == state) {
            return InteractionResult.PASS;      // 没有可转的方向，交回给原版逻辑
        }
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (level.isClientSide()) {
            // 客户端只回成功让手臂摆动，真正的状态由服务端下发
            return InteractionResult.SUCCESS;
        }
        if (level.getBlockEntity(pos) instanceof SolarPanelBlockEntity be) {
            be.clearEnergy();
        }
        clearNeighbourPools(level, pos);
        // UPDATE_ALL：朝向变了，客户端要换模型，相邻方块也要重新评估（sink 缓存由 neighborChanged 失效）
        level.setBlock(pos, rotated, Block.UPDATE_ALL);
        // tick 末尾统一刷新：自身作为种子重算新平面的连通关系，六个邻位覆盖旧平面的邻板
        markDirty(level, pos);
        markNeighbours(level, pos);
        IWrenchable.playRotateSound(level, pos);
        return InteractionResult.SUCCESS;
    }

    private static int mask(BlockState state) {
        int m = 0;
        if (state.getValue(NORTH)) {
            m |= 1;
        }
        if (state.getValue(SOUTH)) {
            m |= 2;
        }
        if (state.getValue(EAST)) {
            m |= 4;
        }
        if (state.getValue(WEST)) {
            m |= 8;
        }
        return m;
    }

    /** 贴墙板的板体（14×14×1，贴在背后的那一侧） */
    private static final VoxelShape SIDE_N = Shapes.box(1 / 16.0, 1 / 16.0, 15 / 16.0, 15 / 16.0, 15 / 16.0, 1.0);
    private static final VoxelShape SIDE_S = Shapes.box(1 / 16.0, 1 / 16.0, 0.0, 15 / 16.0, 15 / 16.0, 1 / 16.0);
    private static final VoxelShape SIDE_E = Shapes.box(0.0, 1 / 16.0, 1 / 16.0, 1 / 16.0, 15 / 16.0, 15 / 16.0);
    private static final VoxelShape SIDE_W = Shapes.box(15 / 16.0, 1 / 16.0, 1 / 16.0, 1.0, 15 / 16.0, 15 / 16.0);

    // 无缝版：板体占满整格，没有任何内缩，因此不需要按连接状态算形状

    /** 平放满格：16×16×1 */
    private static final VoxelShape FLAT_FULL = Shapes.box(0.0, 0.0, 0.0, 1.0, 1 / 16.0, 1.0);
    /** 贴北墙满格（板体在 z=15/16..1） */
    private static final VoxelShape SIDE_N_FULL = Shapes.box(0.0, 0.0, 15 / 16.0, 1.0, 1.0, 1.0);
    /** 贴南墙满格（板体在 z=0..1/16） */
    private static final VoxelShape SIDE_S_FULL = Shapes.box(0.0, 0.0, 0.0, 1.0, 1.0, 1 / 16.0);
    /** 贴东墙满格（板体在 x=0..1/16） */
    private static final VoxelShape SIDE_E_FULL = Shapes.box(0.0, 0.0, 0.0, 1 / 16.0, 1.0, 1.0);
    /** 贴西墙满格（板体在 x=15/16..1） */
    private static final VoxelShape SIDE_W_FULL = Shapes.box(15 / 16.0, 0.0, 0.0, 1.0, 1.0, 1.0);

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        // 玻璃幕墙：满格 16x16x16 碰撞与选取（用户要求）
        if (type == SolarPanelType.GLASS_CURTAIN) {
            return Shapes.block();
        }
        if (type.seamless) {
            // 无缝版不看 north/south/east/west —— 板体本身就是满格，与邻居是否相邻无关。
            // 这也保证「相邻状态没被刷新到」时不会突然出现视觉/碰撞不一致。
            return switch (state.getValue(FACING)) {
                case NORTH -> SIDE_N_FULL;
                case SOUTH -> SIDE_S_FULL;
                case EAST -> SIDE_E_FULL;
                case WEST -> SIDE_W_FULL;
                default -> FLAT_FULL;
            };
        }
        return switch (state.getValue(FACING)) {
            case NORTH -> SIDE_N;
            case SOUTH -> SIDE_S;
            case EAST -> SIDE_E;
            case WEST -> SIDE_W;
            default -> SHAPES[mask(state)];
        };
    }

    // ---------------------------------------------------------------- 玻璃语义（幕墙专用）

    /**
     * 玻璃透天光：室内天光不被幕墙吃掉。
     *
     * <p>窒息 / 挡视线 / 红石导体 / 生物生成 这四项在 1.21 里是 **Properties 谓词**
     * （{@code isSuffocating/isViewBlocking/isRedstoneConductor/isValidSpawn}），
     * 不是可覆写方法，统一写在 {@code ModBlocks.curtainProps()} 里。
     */
    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return type == SolarPanelType.GLASS_CURTAIN || super.propagatesSkylightDown(state, level, pos);
    }

    // ---------------------------------------------------------------- 连接状态

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide()) {
            markDirty(level, pos);
        }
    }

    /**
     * 邻居方块变化时只做一件事：让本块的「相邻储能能力缓存」失效。
     *
     * 为什么必须失效：输出侧不再每 4 tick 轮询 6 个方向，而是缓存 capability 结果；
     * 玩家在板子旁边放/拆蓄电池时不会有其它信号通知到我们，只能靠这个回调。
     * 这里只做内存标记，没有任何查询 —— 批量 setBlock 时它会被高频调用。
     */
    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block source,
                                   BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, source, fromPos, isMoving);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof SolarPanelBlockEntity be) {
            be.invalidateNeighborCaches();
        }
    }

    /**
     * 放置时强制清空能量池。
     *
     * 漏洞成因：物品若携带 BLOCK_ENTITY_DATA（创造模式取方块、蓝图/结构、带 NBT 的物品等），
     * 放置后方块实体会先按 NBT 恢复出一个"满池"，随后相邻输出逻辑立刻把这份
     * 从未在本世界产生过的能量灌进下方的蓄电池 → 可反复放置刷电。
     * 正常放置一块新板子本就应该从 0 开始，这里在放置完成后清零即可，不影响发电与传输。
     */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof SolarPanelBlockEntity be) {
            int stale = be.getStoredEnergy();
            if (stale != 0) {
                LOGGER.debug("[放置] 物品携带了 {} FE 的残留能量，已清零 @ {}", stale, pos);
            }
            be.setEnergy(0);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        // 注意顺序：BlockBehaviour#onRemove 会走 level.removeBlockEntity(pos)，
        // 一旦先调用 super，后面的 getBlockEntity(pos) 就恒为 null（原来的清零逻辑是死代码）。
        // 所以业务清理必须在 super 之前完成。
        if (!level.isClientSide() && !state.is(newState.getBlock())) {
            // 破坏一块 → 自身与相邻子阵列的能量池一起清零（只在正常破坏时做，区块一定是加载的）
            if (level.getBlockEntity(pos) instanceof SolarPanelBlockEntity be) {
                // 用 clearEnergy 而不是 setEnergy(0)：方块正在消失，没必要再发一次同步包
                be.clearEnergy();
            }
            clearNeighbourPools(level, pos);
            // 自身已经是空气，不能作为刷新种子；登记六个邻位，由 tick 末尾的合并刷新处理
            markNeighbours(level, pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /**
     * 拆掉一块面板后，把相邻子阵列的能量池清零（不转移电量）。
     *
     * <p>必须遍历六向而不是只遍历水平四向：平放板阵列在 XZ 平面扩展，水平四向够用；
     * 但侧放板的板面垂直于水平轴，阵列是在 XY 或 YZ 平面里扩展的 ——
     * 竖直相邻的两块板同属一个子阵列，拆掉非原点那块时，
     * 只查水平方向会漏掉真正的原点，导致整片阵列的电量留在已被拆除的池子里。
     *
     * <p>这里能安全地查六向，是因为每个方向都先过 {@code isLoaded}：
     * 未加载区块的 {@code getBlockEntity} 会同步拉取区块，是「卡在 Saving worlds」的死锁源。
     */
    private static void clearNeighbourPools(Level level, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (level.isLoaded(n) && level.getBlockEntity(n) instanceof SolarPanelBlockEntity be) {
                be.master().clearEnergy();
            }
        }
    }

    // ---------------------------------------------------------------- 外部直写区块的补登记（Axiom 兼容）

    /**
     * 供 mixin 调用的兼容入口：<b>绕过 {@code Level#setBlock} 的直接区块写入</b>
     * （典型：Axiom 的 {@code AxiomServerboundSetBlock#setWithoutUpdates}）不会触发 {@code onPlace} /
     * {@code neighborChanged}，这里补登记一次刷新。
     *
     * <p>本方法不查世界（只入队），在高频批量写入里也安全；真正的重算由 tick 末尾的
     * {@link #onLevelTick} 合并完成。
     */
    public static void onExternalPanelWrite(Level level, BlockPos pos) {
        markDirty(level, pos);
    }

    /**
     * 供 mixin 调用的兼容入口：外部直接删掉 / 替换掉幕墙（{@code onRemove} 没走），
     * 补做 {@code onRemove} 的两件事 —— 清能量池（自身 + 相邻子阵列）与以邻位为刷新种子。
     *
     * <p>正常破坏路径里 {@code onRemove} 已经做过一遍，这里再跑一次是幂等的。
     */
    public static void onExternalPanelRemoval(Level level, BlockPos pos) {
        if (level.isClientSide()) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof SolarPanelBlockEntity be) {
            be.clearEnergy();
        }
        clearNeighbourPools(level, pos);
        markNeighbours(level, pos);
    }

    // ---------------------------------------------------------------- 延迟合并刷新

    /**
     * 待刷新坐标，按 Level 分组。
     *
     * <p>为什么用 {@link WeakHashMap} 而不是按维度 key 索引：装了 Sable 这类会创建大量子世界的模组时，
     * 以维度 key 索引会让这个静态容器无界增长（每个子世界一个 key，永不回收）。
     * Level 实例被回收后条目自动失效，泄漏面为零。
     *
     * <p>只由服务端主线程访问（{@link #markDirty} 与 {@link #flushDirty} 都被
     * {@code !isClientSide()} 守着），因此不需要额外同步。
     */
    private static final Map<Level, Set<BlockPos>> PENDING = new WeakHashMap<>();

    // ---------------------------------------------------------------- 到期队列（0.6.4）

    /**
     * 原点到期队列：0.6.4 起发电结算的<b>唯一</b>定时来源。
     *
     * <p>不是 ticker、也不是每 tick 轮询：每个阵列只在原点身上排一个"到期 tick"，
     * {@link #onLevelTick} 每次只做一次 {@code peek} 比较（队列空时 Map 查找返回）；
     * 到期才调用 {@code SolarPanelBlockEntity#onArrayDue} 做一趟结算。
     * 与旧的 PENDING 刷新同一套的"登记 + tick 末尾合并"思路，只是多了 due 时间。
     *
     * <p>WeakHashMap 同 PENDING：Sable 子世界多也不会泄漏；ServerStopped 时 {@link #clearPending} 清空。
     */
    private static final Map<Level, Map<BlockPos, Long>> ARRAY_DUE = new WeakHashMap<>();
    private static final Map<Level, PriorityQueue<ArrayDue>> ARRAY_DUE_QUEUE = new WeakHashMap<>();

    /** 队列项（pos + 到期 tick）。同 pos 可能有多条（改期），以 ARRAY_DUE 里的当前值为准做校验。 */
    private record ArrayDue(BlockPos pos, long due) {
    }

    /**
     * 给某个原点位置排一次到期结算。
     *
     * <p>去重：同一位置已有"不晚于新时间"的到期项时保持原项不动（不重复排、也不推迟）；
     * 只有新时间更早才会替换。由事件/加载/settle 后调用，失败无副作用。
     */
    public static void scheduleArrayTick(Level level, BlockPos masterPos, int delay) {
        if (level == null || level.isClientSide()) {
            return;
        }
        long due = level.getGameTime() + Math.max(1, delay);
        Map<BlockPos, Long> dueMap = ARRAY_DUE.computeIfAbsent(level, k -> new HashMap<>());
        BlockPos key = masterPos.immutable();
        Long existing = dueMap.get(key);
        if (existing != null && existing.longValue() <= due) {
            return;   // 已有更早（或相同）的到期项
        }
        dueMap.put(key, due);
        ARRAY_DUE_QUEUE.computeIfAbsent(level, k -> new PriorityQueue<>(Comparator.comparingLong(ArrayDue::due)))
                .add(new ArrayDue(key, due));
    }

    /**
     * 消费到期项。空队列 / 未到期时 O(1) 返回（只做 peek 比较），不查世界。
     */
    private static void runDueArrayTicks(ServerLevel level, long now) {
        PriorityQueue<ArrayDue> queue = ARRAY_DUE_QUEUE.get(level);
        if (queue == null || queue.isEmpty()) {
            return;
        }
        ArrayDue head = queue.peek();
        if (head == null || head.due > now) {
            return;
        }
        Map<BlockPos, Long> dueMap = ARRAY_DUE.get(level);
        while (true) {
            ArrayDue item = queue.peek();
            if (item == null || item.due > now) {
                break;
            }
            queue.poll();
            Long current = dueMap == null ? null : dueMap.get(item.pos);
            if (current == null || current.longValue() != item.due) {
                continue;   // 过期/被改期的旧队列项
            }
            dueMap.remove(item.pos);
            if (!level.isLoaded(item.pos)) {
                continue;   // 未加载：丢弃；区块加载时 setLevel→markDirty→applyMask 会重新排
            }
            if (level.getBlockEntity(item.pos) instanceof SolarPanelBlockEntity be) {
                be.onArrayDue(level, now);
            }
        }
        if (queue.isEmpty()) {
            ARRAY_DUE_QUEUE.remove(level);
            if (dueMap != null && dueMap.isEmpty()) {
                ARRAY_DUE.remove(level);
            }
        }
    }

    /** 每次 flush 最多处理多少个种子；单个种子的 BFS 覆盖整片连通区域，超出的顺延到下一 tick */
    private static final int MAX_SEEDS_PER_TICK = 32;

    /** flush 期间抑制重复登记：applyMask 里的 setBlock 会再次触发 onPlace */
    private static boolean duringFlush;

    /**
     * 登记一个待刷新坐标。不做任何方块查询，因此可安全地在批量 setBlock 中被高频调用。
     *
     * <p>为什么要延迟到 tick 末尾：{@code LevelChunk#setBlockState} 会调用新状态的
     * {@code onPlace}（与 flags 无关，已从 1.21.1 源码确认），而刷新本身又要 {@code setBlock}，
     * 于是 {@code onPlace → refreshComponent → setBlock → onPlace} 构成同步递归回路。
     * 改动前靠一个进程级 static 开关硬断，能防爆栈但有两个代价：
     * 批量放置时第一个方块进入后，同 tick 后续所有 {@code onPlace} 全部被吞掉（边框不刷新）；
     * 开关是 non-volatile 静态字段，线程化模组下可见性无保证。
     * 改为「登记 + tick 末尾合并处理」后，递归在结构上不再发生，批量放置也只跑一次 BFS。
     */
    static void markDirty(Level level, BlockPos pos) {
        if (duringFlush || level.isClientSide()) {
            return;
        }
        PENDING.computeIfAbsent(level, k -> new LinkedHashSet<>()).add(pos.immutable());
    }

    /** 破坏方块后自身已是空气，只能以邻位作为刷新种子 */
    private static void markNeighbours(Level level, BlockPos pos) {
        for (Direction d : Direction.values()) {
            markDirty(level, pos.relative(d));
        }
    }

    /**
     * tick 末尾合并刷新。
     *
     * <p>这是「不许逐 tick 轮询」的落地点：没有待处理坐标时只做一次 Map 查找就返回，
     * 不遍历方块、不查询世界；真正的 BFS 只由放置/破坏事件登记触发。
     */
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Set<BlockPos> pending = PENDING.get(level);
        if (pending != null && !pending.isEmpty()) {
            flushDirty(level, pending);
        }
        // 到期队列：空队列时只做一次 peek；到期才做结算（不逐 tick 查世界/扫成员）
        runDueArrayTicks(level, level.getGameTime());
    }

    private static void flushDirty(ServerLevel level, Set<BlockPos> pending) {
        Set<BlockPos> seeds = new HashSet<>(pending);
        pending.clear();
        duringFlush = true;
        try {
            Set<BlockPos> visited = new HashSet<>();
            int budget = MAX_SEEDS_PER_TICK;
            for (BlockPos seed : seeds) {
                if (visited.contains(seed)) {
                    continue;   // 已被前一个种子的 BFS 覆盖
                }
                if (budget-- <= 0) {
                    pending.add(seed);   // 超出本 tick 预算，顺延
                    continue;
                }
                refreshComponent(level, seed, visited);
            }
        } finally {
            duringFlush = false;
        }
    }

    /** 服务端停止时清空，避免静态容器跨存档残留 */
    public static void clearPending() {
        PENDING.clear();
        ARRAY_DUE.clear();
        ARRAY_DUE_QUEUE.clear();
        duringFlush = false;
    }

    /**
     * 重算 seed 所在连通区域的外观。
     * 先按上限把整片切成若干子阵列，然后"只有同一个子阵列里的相邻板子才互相连接（不画边框）"。
     * 于是每个子阵列自己看起来是一整块，超限被分出去的部分与主体之间、以及各子阵列之间都会画出边框。
     */
    private static void refreshComponent(Level level, BlockPos seed, Set<BlockPos> visited) {
        if (visited.contains(seed)) {
            return;
        }
        // 这里不能先把 seed 塞进 visited：下面用「本组是否有新成员」来决定是否 applyMask，
        // 如果 seed 预先在里面，那么「整片只剩自己」的区域（拆掉 1×2 阵列的一块、或新放的单块）
        // 会算出 anyNew = false 而被跳过 —— 结果是残留上一轮的连接位，边框不消失，
        // 并且 invalidateArray() 也不会执行，方块实体会继续拿旧阵列算发电。
        // 延迟到 tick 末尾后，种子的区块可能已经卸载；Level#getBlockState 在未加载区块上会
        // 同步拉取区块，这与 scan 里那处守卫是同一个死锁源，不能省。
        if (!level.isLoaded(seed)) {
            visited.add(seed);
            return;
        }
        if (!(level.getBlockState(seed).getBlock() instanceof SolarPanelBlock)) {
            visited.add(seed);
            return;
        }
        for (SolarPanelBlockEntity.SubArray sub : SolarPanelBlockEntity.partition(level, seed)) {
            boolean anyNew = false;
            for (BlockPos p : sub.members()) {
                anyNew |= visited.add(p);
            }
            if (!anyNew) {
                continue;   // 这片已经由前一个种子处理过了
            }
            applyMask(level, sub);
        }
    }

    private static void applyMask(Level level, SolarPanelBlockEntity.SubArray sub) {
        Set<BlockPos> members = new HashSet<>(sub.members());
        for (BlockPos p : sub.members()) {
            BlockState state = level.getBlockState(p);
            if (!(state.getBlock() instanceof SolarPanelBlock panel)) {
                continue;
            }
            // 阵列形状变了 → 该块的阵列缓存（成员表 / 原点 / 宽深）已经过期。
            // 这一步对两种模式都必须做：能量池归属与发电量都依赖它。
            if (level.getBlockEntity(p) instanceof SolarPanelBlockEntity be) {
                be.invalidateArray();
            }
            // 无缝版以前在这里直接 continue（理由是"外观与邻居无关，省掉上百次 setBlock"）。
            // 0.5.4 起**不再跳过** —— 那个理由只对**形状**成立（{@code getShape} 确实不看邻居），
            // 对**外观**不成立：资产里的无缝版 blockstate 本来就是按连接状态写的
            // （固定边框 frame_*，以及边框延伸 ext_lo / ext_hi / ext_both），
            // 状态恒为 false 的结果是每块都画"孤块外观"，4 个边框 + 4 个角全是白画的。
            // 打开后阵列内部块只剩 base（9 → 1 个 element，54 → 6 个四边形）。见 修改记录 §50。
            Direction facing = state.getValue(FACING);
            // 玻璃幕墙：满格立方体，6 向都要写（否则 UP/DOWN 恒为 false → 垂直方向不剔面）
            if (panel.type() == SolarPanelType.GLASS_CURTAIN) {
                BlockState cubeUpdated = state
                        .setValue(NORTH, members.contains(p.north()))
                        .setValue(SOUTH, members.contains(p.south()))
                        .setValue(EAST, members.contains(p.east()))
                        .setValue(WEST, members.contains(p.west()))
                        .setValue(UP, members.contains(p.above()))
                        .setValue(DOWN, members.contains(p.below()));
                if (cubeUpdated != state) {
                    level.setBlock(p, cubeUpdated, Block.UPDATE_CLIENTS);
                }
                continue;
            }
            boolean flat = facing == Direction.UP;
            // 贴南北墙 → 面内是 X/Y；贴东西墙 → 面内是 Y/Z
            boolean nsPlane = facing.getAxis() == Direction.Axis.Z;
            boolean ewPlane = facing.getAxis() == Direction.Axis.X;
            BlockState updated = state
                    .setValue(NORTH, (flat || ewPlane) && members.contains(p.north()))
                    .setValue(SOUTH, (flat || ewPlane) && members.contains(p.south()))
                    .setValue(EAST, (flat || nsPlane) && members.contains(p.east()))
                    .setValue(WEST, (flat || nsPlane) && members.contains(p.west()))
                    .setValue(UP, !flat && members.contains(p.above()))
                    .setValue(DOWN, !flat && members.contains(p.below()));
            if (updated != state) {
                // 只同步外观，不做邻居更新：面板 1/16 厚、noOcclusion，不支撑红石元件，
                // 也没有原版/本模组的形状依赖它。用 UPDATE_ALL 会让每块面板触发 6 次
                // neighborChanged + 形状更新，在大阵列上纯属浪费。
                // 若日后发现有方块依赖面板形状，退回 UPDATE_ALL 即可，不影响其它逻辑。
                level.setBlock(p, updated, Block.UPDATE_CLIENTS);
            }
        }
        // 阵列形状/归属变了 → 给（新的）原点排期；超限阵列每个成员各自排（与旧的每块各自 tick 一致）
        if (!level.isClientSide()) {
            if (sub.oversized()) {
                for (BlockPos p : sub.members()) {
                    scheduleArrayTick(level, p, SolarPanelBlockEntity.UPDATE_INTERVAL);
                }
            } else {
                scheduleArrayTick(level, sub.master(), SolarPanelBlockEntity.UPDATE_INTERVAL);
            }
        }
    }
}

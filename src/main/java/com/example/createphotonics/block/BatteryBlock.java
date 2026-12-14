package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.item.BlockItem;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 5 号电池：单节 2 M FE，可同轴相连成最多 5 节的电池组。
 *
 * <h2>两个状态属性</h2>
 * <ul>
 *   <li>{@link #AXIS}：整串的轴向（X/Y/Z）。放置时取<b>点击面的轴</b>，
 *       所以点地板是竖着站、点墙是横着指向外面。整串用同一个 axis，
 *       "朝向一致"是结构上保证的，不存在逐块单独转向。</li>
 *   <li>{@link #TAIL}：本节<b>不是链首</b>，用 {@code 后组.png} 那套外观（尾端模型）。
 *       整组只有<b>链首那一节</b>用本体贴图 {@code 5号.png}（正极端面 + 金黑环带 + 北孚），
 *       后面每一节都是 {@code 后组.png}（纯深色 + 负极金属盖）。单节自成一组 → 它是链首 → 用本体贴图。</li>
 * </ul>
 *
 * <h2>为什么要延迟刷新</h2>
 * 放置/破坏会改变分组，而分组决定了每节的 {@code TAIL}。若在 {@code onPlace} 里同步
 * {@code setBlock} 改邻块状态，就会构成 {@code setBlock → onPlace → setBlock} 的回环
 * （{@code LevelChunk#setBlockState} 对任何状态变化都会调 {@code onPlace}）。
 * 所以照搬光伏板那套：<b>登记坐标 + tick 末尾合并刷新</b>，并加一个重入开关兜底。
 */
public class BatteryBlock extends BaseEntityBlock {

    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.AXIS;
    /** 本节是否用尾端外观（{@code 后组.png}）；false = 链首，用 {@code 5号.png} 本体贴图 */
    public static final BooleanProperty TAIL = BooleanProperty.create("tail");

    public BatteryBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any()
                .setValue(AXIS, Direction.Axis.Z)
                .setValue(TAIL, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, TAIL);
    }

    @Override
    protected com.mojang.serialization.MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(BatteryBlock::new);
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BatteryBlockEntity(pos, state);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    /** 电池没有每 tick 的逻辑：电量被动存取，分组在邻居变化时失效 */
    @Override
    public <T extends BlockEntity> @Nullable net.minecraft.world.level.block.entity.BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        return null;
    }

    // ---------------------------------------------------------------- 放置

    /**
     * 轴向 = 点击面的轴：点地板 → 竖直站（正极朝上）；点墙 → 沿墙面法线横放。
     */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        if (!context.canPlace()) {
            return null;
        }
        return defaultBlockState().setValue(AXIS, context.getClickedFace().getAxis());
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide()) {
            markDirty(level, pos);
            // 新放下的这一节可能带着物品里的电量（BLOCK_ENTITY_DATA），并入整体后均分
            if (level.getBlockEntity(pos) instanceof BatteryBlockEntity be) {
                be.invalidateBank();
                be.balance();
            }
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!level.isClientSide() && !state.is(newState.getBlock())) {
            // 自身已不在，用六个邻位当种子：同轴的相邻节要重算分组与尾端
            for (Direction d : Direction.values()) {
                markDirty(level, pos.relative(d));
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block source,
                                   BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, source, fromPos, isMoving);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof BatteryBlockEntity be) {
            // 只在内存里丢缓存，不做任何查询 —— 批量放置时它会被高频调用
            be.invalidateBank();
        }
    }

    // ---------------------------------------------------------------- 掉落保留电量

    /**
     * 玩家挖掉时把<b>本节自己的电量</b>写进掉落物。
     *
     * <p>为什么是"本节自己的"而不是整组：掉落物是单节电池（容量 2 M），
     * 整组电量塞进去会被 {@link BatteryBlockEntity.CELL_CAPACITY} 截断，反而丢电。
     * 而组内电量是均分的（每节恰好是总量的 1/n），所以挖任意一节带走的份额都一样、
     * 放回去也能原样还原 —— 满足"避免能量丢失"。
     *
     * <p>为什么不用 {@code Block#getDrops}：1.21.1 里它只有 <b>static</b> 版本，
     * 没有可覆写的实例方法；而默认的 {@code playerDestroy} 走战利品表，电量会丢。
     * 所以这里自己发掉落物，并把默认实现里的两行副作用（统计、饥饿）补回来。
     */
    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (!level.isClientSide) {
            Block.popResource(level, pos, createDrop(blockEntity));
        }
    }

    /**
     * 爆炸也不丢电：默认实现同样是走战利品表。
     *
     * <p>{@code /setblock ... destroy} 等路径仍会用战利品表（拿到的是空电池），
     * 这属于命令的调试用途，不在"挖掘"语义内。
     */
    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                  java.util.function.BiConsumer<ItemStack, BlockPos> dropConsumer) {
        if (level.getBlockEntity(pos) instanceof BatteryBlockEntity battery) {
            dropConsumer.accept(createDrop(battery), pos);
            return;
        }
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }

    /** 掉落物模板：电量写进 BLOCK_ENTITY_DATA，放置时由方块实体读取 */
    private ItemStack createDrop(@Nullable BlockEntity blockEntity) {
        ItemStack stack = new ItemStack(this);
        if (blockEntity instanceof BatteryBlockEntity battery) {
            int stored = battery.getOwnEnergy();
            if (stored > 0) {
                CompoundTag tag = new CompoundTag();
                tag.putInt("Energy", stored);
                BlockItem.setBlockEntityData(stack, ModBlocks.AA_BATTERY_BE.get(), tag);
            }
        }
        return stack;
    }

    // ---------------------------------------------------------------- 延迟合并刷新

    /** 待刷新坐标，按 Level 分组（WeakHashMap：Sable 这类会创建大量子世界的模组不会造成泄漏） */
    private static final Map<Level, Set<BlockPos>> PENDING = new WeakHashMap<>();
    /** 每次 flush 最多处理多少个种子 */
    private static final int MAX_SEEDS_PER_TICK = 32;
    /** 刷新期间抑制重复登记 */
    private static boolean duringFlush;

    static void markDirty(Level level, BlockPos pos) {
        if (duringFlush || level.isClientSide()) {
            return;
        }
        PENDING.computeIfAbsent(level, k -> new LinkedHashSet<>()).add(pos.immutable());
    }

    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Set<BlockPos> pending = PENDING.get(level);
        if (pending == null || pending.isEmpty()) {
            return;
        }
        Set<BlockPos> seeds = new HashSet<>(pending);
        pending.clear();
        duringFlush = true;
        try {
            int budget = MAX_SEEDS_PER_TICK;
            for (BlockPos seed : seeds) {
                if (budget-- <= 0) {
                    pending.add(seed);
                    continue;
                }
                refreshRun(level, seed);
            }
        } finally {
            duringFlush = false;
        }
    }

    /** 服务端停止时清空，避免静态容器跨存档残留 */
    public static void clearPending() {
        PENDING.clear();
        duringFlush = false;
    }

    /**
     * 重算 {@code seed} 所在整串的分组与尾端标记。
     *
     * <p>整串（不是单个电池组）一起遍历：一次放置可能把两段接起来、也可能把一段切成两组，
     * 只有从头扫一遍才能保证每节的 TAIL 与它实际所属的组一致。
     */
    private static void refreshRun(Level level, BlockPos seed) {
        if (!level.isLoaded(seed)) {
            return;
        }
        BlockState state = level.getBlockState(seed);
        if (!(state.getBlock() instanceof BatteryBlock)) {
            return;
        }
        Direction.Axis axis = state.getValue(AXIS);
        Direction back = Direction.get(Direction.AxisDirection.NEGATIVE, axis);
        Direction forward = back.getOpposite();

        BlockPos start = seed;
        for (int i = 0; i < 64 && isSameCell(level, start.relative(back), axis); i++) {
            start = start.relative(back);
        }

        int index = 0;
        BlockPos p = start;
        while (index < 64 && isSameCell(level, p, axis)) {
            // 整组只有**链首那一节**用本体贴图（`5号.png`：正极端面 + 金黑环带 + 北孚），
            // 其余各节一律用尾端模型（`后组.png`：纯深色 + 负极金属盖）。
            // 判据只看"在组内的序号"，与其他节是否已放置无关 —— 所以从 -axis 端补一节，
            // 新的一节会顶掉旧链首成为唯一一节的 5号 外观，链条其余部分自动变成 后组。
            boolean head = index % BatteryBlockEntity.MAX_LENGTH == 0;
            boolean tail = !head;

            BlockState current = level.getBlockState(p);
            if (current.getValue(TAIL) != tail) {
                // 只同步外观：UPDATE_CLIENTS 足够，且不会触发连锁邻居更新
                level.setBlock(p, current.setValue(TAIL, tail), Block.UPDATE_CLIENTS);
            }
            if (level.getBlockEntity(p) instanceof BatteryBlockEntity be) {
                be.invalidateBank();
            }
            p = p.relative(forward);
            index++;
        }
    }

    private static boolean isSameCell(Level level, BlockPos pos, Direction.Axis axis) {
        if (!level.isLoaded(pos)) {
            return false;   // 与 scan 同一守卫：未加载区块上 getBlockState 会同步拉区块
        }
        BlockState s = level.getBlockState(pos);
        return s.getBlock() instanceof BatteryBlock && s.getValue(AXIS) == axis;
    }
}

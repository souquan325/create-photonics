package com.example.createphotonics.block;

import com.simibubi.create.content.equipment.wrench.IWrenchable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

/**
 * 电瓶：一个方块里可以放 1 节或 2 节（{@link #BATTERIES}），相邻同种方块连成最多 16 块的阵列。
 *
 * <h2>三种交互 + 扳手</h2>
 * <ul>
 *   <li><b>放下</b>：普通放置 → 1 节；拿着电瓶对已有电瓶再右键一次 → 变 2 节（{@link #useItemOn}）</li>
 *   <li><b>取出一节</b>：<b>潜行 + 右键</b> → 空手取一节进背包，再取一次就空了（{@link #useWithoutItem}）</li>
 *   <li><b>整块挖掉</b>：掉落<b>对应节数</b>的电瓶，每节带走自己那份电量（{@link #playerDestroy}）</li>
 *   <li><b>扳手右键</b>：绕 <b>Y 轴</b>每次转 90°（{@link #onWrenched}）。块体是 7×10×14，
 *       x/z 方向差一倍，所以旋转看得见；电量<b>不清空</b> —— 与光伏板不同，转完仍是同一片阵列，
 *       没有"拆掉重放"的语义</li>
 * </ul>
 *
 * <h2>不依赖邻居的状态</h2>
 * 与 5 号电池不同，这个方块的外观只取决于<b>自己这一块里有几节</b>与<b>朝向</b>，与相邻方块无关。
 * 所以没有"尾端"之类的连接态，也就不需要"登记坐标 + tick 末尾刷新"那套机制 ——
 * 邻居变化时只需要让方块实体的阵列缓存失效。
 */
public class AccumulatorBlock extends BaseEntityBlock implements IWrenchable {

    /** 本块里有几节电瓶：1 或 2 */
    public static final IntegerProperty BATTERIES = IntegerProperty.create("batteries", 1, 2);
    /** 水平朝向；决定块体长边沿哪个轴 */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /**
     * 碰撞箱 = 模型外轮廓（单位 1/16）。
     * 长边本来沿 Z（z 1..15），绕 Y 转 90° 后 x/z 互换 —— 两个长方体都已经对 8 对称，
     * 所以转 90° 只是把两个方向的范围对调。
     */
    private static final VoxelShape SHAPE_SINGLE_NS =
            Shapes.box(4.5 / 16, 0, 1.0 / 16, 11.5 / 16, 10.0 / 16, 15.0 / 16);
    private static final VoxelShape SHAPE_SINGLE_EW =
            Shapes.box(1.0 / 16, 0, 4.5 / 16, 15.0 / 16, 10.0 / 16, 11.5 / 16);
    private static final VoxelShape SHAPE_TWO_NS =
            Shapes.box(0.5 / 16, 0, 1.0 / 16, 15.5 / 16, 10.0 / 16, 15.0 / 16);
    private static final VoxelShape SHAPE_TWO_EW =
            Shapes.box(1.0 / 16, 0, 0.5 / 16, 15.0 / 16, 10.0 / 16, 15.5 / 16);

    public AccumulatorBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any()
                .setValue(BATTERIES, 1)
                .setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BATTERIES, FACING);
    }

    @Override
    protected com.mojang.serialization.MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(AccumulatorBlock::new);
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AccumulatorBlockEntity(pos, state);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    /**
     * 服务端每 tick：红石信号控制向相邻储能方块的主动输出（客户端不需要）。
     *
     * <p>为什么这个方块从此带 ticker：{@code outputMax} 的语义是"每 tick 的量"，
     * 输出速率必须按 tick 结算。它不是状态轮询 —— 信号 0 时
     * {@link AccumulatorBlockEntity#serverTick} 第一行就返回。
     */
    @Override
    public <T extends BlockEntity> @Nullable net.minecraft.world.level.block.entity.BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof AccumulatorBlockEntity accumulator) {
                AccumulatorBlockEntity.serverTick(lvl, pos, st, accumulator);
            }
        };
    }

    /** 长边是否沿 X（东西朝向） */
    private static boolean alongX(BlockState state) {
        Direction.Axis axis = state.getValue(FACING).getAxis();
        return axis == Direction.Axis.X;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        boolean two = state.getValue(BATTERIES) >= 2;
        boolean x = alongX(state);
        if (two) {
            return x ? SHAPE_TWO_EW : SHAPE_TWO_NS;
        }
        return x ? SHAPE_SINGLE_EW : SHAPE_SINGLE_NS;
    }

    // ---------------------------------------------------------------- 扳手

    /**
     * 绕 Y 轴顺时针转 90°。
     *
     * <p>没有"点同轴面不转"的分支：电瓶只有水平朝向，垂直面（上下）点了也应转 ——
     * 否则和光伏板的规则不一致，玩家会以为扳手失灵。
     */
    @Override
    public BlockState getRotatedBlockState(BlockState state, Direction clickedFace) {
        return state.setValue(FACING, state.getValue(FACING).getClockWise(Direction.Axis.Y));
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockState rotated = getRotatedBlockState(state, context.getClickedFace());
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        // 电量在方块实体里，setBlock 同一方块时实例不变 → 电量、节数都原样保留
        level.setBlock(pos, rotated, Block.UPDATE_ALL);
        IWrenchable.playRotateSound(level, pos);
        return InteractionResult.SUCCESS;
    }

    // ---------------------------------------------------------------- 放置

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        if (!context.canPlace()) {
            return null;
        }
        // 长边顺着玩家视线：正面朝人，与熔炉一致的习惯
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof AccumulatorBlockEntity be) {
            be.invalidateBank();
            // 物品可能自带电量（BLOCK_ENTITY_DATA），并入整片后均分
            be.balance();
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block source,
                                   BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, source, fromPos, isMoving);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof AccumulatorBlockEntity be) {
            be.invalidateBank();     // 只丢缓存，不做查询
            // 红石信号也是"邻居变了才重算"的缓存值，与阵列缓存同一处失效点
            be.refreshRedstone();
        }
    }

    // ---------------------------------------------------------------- 交互

    /**
     * 拿着电瓶右键已有电瓶：把这一节塞进去（最多 2 节）。
     *
     * <p>为什么拦截 {@code useItemOn} 而不是让 {@code BlockItem} 自己放：
     * 默认行为会在旁边再生成一个方块，而需求是"一个方块体积内堆叠两个"。
     * 满了（2 节）就返回 PASS，交回默认逻辑去旁边放新方块。
     */
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof AccumulatorItem)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        int batteries = state.getValue(BATTERIES);
        if (batteries >= 2) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide()) {
            return ItemInteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof AccumulatorBlockEntity be)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        int carried = AccumulatorItem.readEnergy(stack);
        // 先改状态再写入电量：容量由节数决定，顺序反了会被旧容量截断
        level.setBlock(pos, state.setValue(BATTERIES, batteries + 1), Block.UPDATE_ALL);
        be.invalidateBank();
        be.addEnergy(carried);
        be.balance();
        if (!player.isCreative()) {
            stack.shrink(1);
        }
        player.awardStat(Stats.ITEM_USED.get(stack.getItem()));
        return ItemInteractionResult.SUCCESS;
    }

    /**
     * 潜行 + 右键：取出一节进背包；方块里只剩一节时再取一次，方块消失。
     *
     * <p>不带潜行则什么都不做 —— 否则玩家想"对着电瓶再看一眼"就会误取。
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof AccumulatorBlockEntity be)) {
            return InteractionResult.PASS;
        }
        int batteries = be.batteries();
        int share = be.energyPerBattery();

        // 先算好电量再改结构：拆最后一节时方块会被移除，实体随之消失
        be.removeOneBatteryShare();
        ItemStack taken = createItemWithEnergy(share);
        if (batteries <= 1) {
            level.removeBlock(pos, false);
        } else {
            level.setBlock(pos, state.setValue(BATTERIES, batteries - 1), Block.UPDATE_ALL);
            be.invalidateBank();
            be.balance();
        }
        player.getInventory().placeItemBackInInventory(taken);
        player.awardStat(Stats.ITEM_USED.get(taken.getItem()));
        return InteractionResult.SUCCESS;
    }

    // ---------------------------------------------------------------- 掉落

    /**
     * 挖掉整块 → 按节数掉出对应数量的电瓶，每节带走自己那份电量（无损）。
     *
     * <p>与 5 号电池一样：1.21.1 的 {@code Block#getDrops} 只有 static 版本，
     * 默认 {@code playerDestroy} 走战利品表会把电量丢掉，所以自己发掉落物。
     */
    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (!level.isClientSide) {
            int count = state.getValue(BATTERIES);
            int stored = blockEntity instanceof AccumulatorBlockEntity be ? be.getOwnEnergy() : 0;
            int per = stored / Math.max(1, count);
            int remainder = stored - per * count;
            for (int i = 0; i < count; i++) {
                // 余数给第一个，保证 N 个掉落物加起来正好等于原有电量
                Block.popResource(level, pos, createItemWithEnergy(per + (i == 0 ? remainder : 0)));
            }
        }
    }

    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                  BiConsumer<ItemStack, BlockPos> dropConsumer) {
        if (level.getBlockEntity(pos) instanceof AccumulatorBlockEntity be) {
            int count = state.getValue(BATTERIES);
            int stored = be.getOwnEnergy();
            int per = stored / Math.max(1, count);
            int remainder = stored - per * count;
            for (int i = 0; i < count; i++) {
                dropConsumer.accept(createItemWithEnergy(per + (i == 0 ? remainder : 0)), pos);
            }
            return;
        }
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }

    /** 生成一节带指定电量的电瓶物品 */
    private ItemStack createItemWithEnergy(int energy) {
        ItemStack stack = new ItemStack(this);
        if (energy > 0) {
            CompoundTag tag = new CompoundTag();
            tag.putInt("Energy", energy);
            BlockItem.setBlockEntityData(stack, ModBlocks.ACCUMULATOR_BE.get(), tag);
        }
        return stack;
    }

    /** 供其它路径（数据包/命令）查询掉落用 */
    public static ItemStack itemWithEnergy(Block block, int energy) {
        ItemStack stack = new ItemStack(block);
        if (energy > 0) {
            CompoundTag tag = new CompoundTag();
            tag.putInt("Energy", energy);
            BlockItem.setBlockEntityData(stack, ModBlocks.ACCUMULATOR_BE.get(), tag);
        }
        return stack;
    }
}

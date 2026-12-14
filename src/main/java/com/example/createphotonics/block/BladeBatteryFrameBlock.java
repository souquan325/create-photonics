package com.example.createphotonics.block;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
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
 * 刀片电池簇框架：空的多槽机架，右键塞入刀片电池模组（最多 8 片），潜行右键取出一片。
 *
 * <h2>视觉与朝向</h2>
 * 六向朝向（{@link #FACING}）只影响渲染与扳手手感，<b>不参与任何物理或能量计算</b>。
 * 槽位顺序在**模型空间**里从 {@code -X} 端起算，整块模型随 {@code facing} 一起旋转，
 * 所以槽序与朝向无关。
 *
 * <h2>掉落</h2>
 * 框架本身 + 里面每一片模组各掉一个，**各带自己的电量**。走
 * {@link #playerDestroy} 自己发，不走战利品表 —— 1.21.1 的战利品表带不出每片不同的电量。
 */
public class BladeBatteryFrameBlock extends Block implements EntityBlock, IWrenchable {

    /** 已装片数 0..8 */
    public static final IntegerProperty MODULES = IntegerProperty.create("modules", 0, 8);
    /** 六向朝向（仅视觉） */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    /** 平均每片 ≤ 此值时允许取出（5% of 1 M） */
    public static final int TAKE_BELOW = 50_000;
    /** 物品自带电量 > 此值时允许放入（50% of 1 M） */
    public static final int DEPOSIT_ABOVE = 500_000;

    private static final VoxelShape SHAPE = Shapes.block();

    public BladeBatteryFrameBlock(Properties props) {
        super(props);
        registerDefaultState(defaultBlockState()
                .setValue(MODULES, 0)
                .setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(BladeBatteryFrameBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(MODULES, FACING);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return SHAPE;
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BladeBatteryFrameBlockEntity(pos, state);
    }

    /**
     * 服务端每 tick：红石信号控制向相邻储能方块的主动输出（客户端不需要）。
     *
     * <p>为什么这个方块可以带 ticker：{@code 9600 FE/t} 的输出上限本身就是"每 tick 的量"，
     * 速率必须按 tick 结算。它不是状态轮询 —— 信号 0 时
     * {@link BladeBatteryFrameBlockEntity#serverTick} 第一行就返回。
     */
    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof BladeBatteryFrameBlockEntity frame) {
                BladeBatteryFrameBlockEntity.serverTick(lvl, pos, st, frame);
            }
        };
    }

    // ---------------------------------------------------------------- 放置 / 朝向

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext ctx) {
        // 落地放置一律**保持竖直**：只有玩家朝上看/下时才给上下面向。
        // 若直接用 getClickedFace()，站地上点地面就是 facing=UP，blockstate 会套 x:90，
        // 整台机器被掀翻 —— 就是"放置时模型上下颠倒"。
        Direction face = ctx.getClickedFace();
        if (face.getAxis().isVertical()) {
            // 朝向**正对玩家**（需求：放置时朝向与之前相反）
            return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection());
        }
        return defaultBlockState().setValue(FACING, face);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }

    // ---------------------------------------------------------------- 装入 / 取出

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.isShiftKeyDown()) {
            return takeOne(level, pos, player);
        }
        if (!(stack.getItem() instanceof BlockItem bi) || !(bi.getBlock() instanceof BladeBatteryModuleBlock)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof BladeBatteryFrameBlockEntity be) || !be.canInsert()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;   // 满了就静默：模组会落到旁边去
        }
        // 玩家手动放入**不设电量门槛**：刚合成的模组是 0 电，也得能装进去。
        // 50% 那条规则只属于机械臂（见 BladeFrameArmPoint 的 isItemValid）——
        // 之前把它写在这里，导致 0 电的模组被拒、退回原版逻辑在框架旁边放了个方块。
        int incoming = BladeBatteryModuleBlock.energyOf(stack);
        if (!be.insertModule(incoming)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        return ItemInteractionResult.SUCCESS;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        return takeOne(level, pos, player).result();
    }

    /**
     * 潜行右键取出一片，带它自己那份电量。
     *
     * <p>玩家路径**不设电量门槛**：满电也能取（{@code canTakeByPlayer()}）。
     * 5% 那条滞回只属于机械臂（{@code armCanTake()} / {@code BladeFrameArmPoint}）——
     * 之前两者共用一个判定，表现就是"装满电池的框架怎么潜行右键都没反应"。
     */
    private ItemInteractionResult takeOne(Level level, BlockPos pos, Player player) {
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof BladeBatteryFrameBlockEntity be) || !be.canTakeByPlayer()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        int share = be.extractModuleShare();
        ItemStack out = BladeBatteryModuleBlock.createWithEnergy(share);
        // 背包满时自己掉在脚下（与电瓶同一套，见 AccumulatorBlock#useWithoutItem）
        player.getInventory().placeItemBackInInventory(out);
        return ItemInteractionResult.SUCCESS;
    }

    // ---------------------------------------------------------------- 掉落

    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(net.minecraft.stats.Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (level.isClientSide) {
            return;
        }
        int n = state.getValue(MODULES);
        int total = blockEntity instanceof BladeBatteryFrameBlockEntity be ? be.energy() : 0;
        if (total > 0 && n > 0) {
            int avg = total / n;
            int remainder = total - avg * n;
            for (int i = 0; i < n; i++) {
                Block.popResource(level, pos, BladeBatteryModuleBlock.createWithEnergy(avg + (i == 0 ? remainder : 0)));
            }
        } else {
            for (int i = 0; i < n; i++) {
                Block.popResource(level, pos, BladeBatteryModuleBlock.createEmpty());
            }
        }
        Block.popResource(level, pos, new ItemStack(this));
    }

    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                  BiConsumer<ItemStack, BlockPos> dropConsumer) {
        int n = state.getValue(MODULES);
        int total = level.getBlockEntity(pos) instanceof BladeBatteryFrameBlockEntity be ? be.energy() : 0;
        int avg = n > 0 ? total / n : 0;
        int remainder = n > 0 ? total - avg * n : 0;
        for (int i = 0; i < n; i++) {
            dropConsumer.accept(BladeBatteryModuleBlock.createWithEnergy(avg + (i == 0 ? remainder : 0)), pos);
        }
        dropConsumer.accept(new ItemStack(this), pos);
    }

    // ---------------------------------------------------------------- 阵列失效

    /**
     * 中键复制：连**已装片数与电量**一起带走。
     *
     * <h3>为什么必须两个重载都写</h3>
     * 创意模式 pick-block 的真实入口是 NeoForge 的
     * {@code IBlockStateExtension#getCloneItemStack(HitResult, LevelReader, BlockPos, Player)}，
     * 它的默认实现转调 **方块上的 5 参数版本**（带 {@code HitResult} 与 {@code Player}）：
     * <pre>getBlock().getCloneItemStack(state, target, level, pos, player)</pre>
     * 而原版的 3 参数 {@code getCloneItemStack(LevelReader, BlockPos, BlockState)} 只有
     * 部分方块（如旗帜）自己调用，**pick-block 不走它**。
     *
     * <p>之前只写了 3 参数版本，所以中键永远拿到空框架 —— 那是一次"以为在改实际没生效"。
     * 现在两个都实现，共用 {@link #pickedStack}。
     */
    @Override
    public ItemStack getCloneItemStack(BlockState state, net.minecraft.world.phys.HitResult target,
                                       net.minecraft.world.level.LevelReader level, BlockPos pos,
                                       Player player) {
        return pickedStack(level, pos);
    }

    @Override
    public ItemStack getCloneItemStack(net.minecraft.world.level.LevelReader level, BlockPos pos,
                                       BlockState state) {
        return pickedStack(level, pos);
    }

    /** 复制"这一格"：片数 + 电量一并写进物品的方块实体数据 */
    private static ItemStack pickedStack(net.minecraft.world.level.LevelReader level, BlockPos pos) {
        ItemStack stack = new ItemStack(ModBlocks.BLADE_BATTERY_FRAME_ITEM.get());
        if (level.getBlockEntity(pos) instanceof BladeBatteryFrameBlockEntity be && be.modules() > 0) {
            CompoundTag tag = new CompoundTag();
            tag.putInt("Modules", be.modules());
            tag.putInt("Energy", be.energy());
            BlockItem.setBlockEntityData(stack, ModBlocks.BLADE_BATTERY_FRAME_BE.get(), tag);
        }
        return stack;
    }

    /** 读回中键复制带的状态：片数与电量 */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.LivingEntity placer,
                            ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) {
            return;
        }
        var data = stack.get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) {
            return;
        }
        CompoundTag tag = data.copyTag();
        int want = Math.max(0, Math.min(BladeBatteryFrameBlockEntity.MAX_MODULES, tag.getInt("Modules")));
        int energy = Math.max(0, tag.getInt("Energy"));
        if (want <= 0) {
            return;
        }
        level.setBlockAndUpdate(pos, state.setValue(MODULES, want));
        if (level.getBlockEntity(pos) instanceof BladeBatteryFrameBlockEntity be) {
            be.setEnergy(energy);
            be.invalidateBank();
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block fromBlock,
                                   BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, fromBlock, fromPos, isMoving);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof BladeBatteryFrameBlockEntity be) {
            be.invalidateBank();
            // 红石信号也是"邻居变了才重算"的缓存值，与阵列缓存同一处失效点
            be.refreshRedstone();
        }
    }

    // ---------------------------------------------------------------- 扳手（六向）

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Direction facing = state.getValue(FACING);
        Direction clicked = context.getClickedFace();
        if (facing.getAxis() == clicked.getAxis()) {
            return InteractionResult.PASS;      // 同轴不动
        }
        if (context.getLevel().isClientSide) {
            return InteractionResult.SUCCESS;
        }
        context.getLevel().setBlockAndUpdate(context.getClickedPos(),
                state.setValue(FACING, facing.getClockWise(clicked.getAxis())));
        return InteractionResult.SUCCESS;
    }
}

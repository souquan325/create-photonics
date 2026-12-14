package com.example.createphotonics.block;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

/**
 * 刀片电池模组方块：单片 1 M FE，落地后可再叠到 4 片（每片一份电量）。
 *
 * <h2>它既是电池，也当小容器</h2>
 * 框架是 8 槽大容器；模组落地后自己也能叠 1..4 片（{@link #MODULES}），
 * 容量 = 片数 × 1 M。**下界是 1**：没有"0 片"这个状态，所以取走最后一片
 * 等于拆掉整个方块（见 {@link #takeOne}）。
 *
 * <h2>电量跟物品走</h2>
 * 物品上的 {@code BLOCK_ENTITY_DATA} 里的 {@code Energy} 是唯一真身。放置时由
 * {@link #setPlacedBy} 灌进方块实体，挖下来时再写回物品 ——
 * 与电瓶同一套（{@link BlockItem#setBlockEntityData}）。
 */
public class BladeBatteryModuleBlock extends Block implements EntityBlock, IWrenchable {

    /** 六向朝向（仅视觉） */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    /** 平放后叠了几片（1..4），与 BE 的容量一一对应 */
    public static final IntegerProperty MODULES = IntegerProperty.create("modules", 1, 4);

    /**
     * 碰撞：**平放**，厚度随片数增长。
     *
     * <p>模型平放后单片厚 1.5 px（0.09375 格），四片 6 px。碰撞盒与模型同形，
     * 不按整格 —— 否则站在空气上，也会挡住本该能放的相邻方块。
     */
    private static final double SLAB = 0.09375D;

    /**
     * 数值来自**模型实测**（`blade_battery_module_flat_1` 的 0..1 包围盒：
     * `x 0.0234..0.9766 / y 0..0.0938 / z 0.0308..0.9692`）。
     *
     * <p>之前是手估的 `0.047..0.953`，比模型窄 —— 表现是"模型比碰撞大一圈"。
     * 改模型后必须同步改这里，用例 {@code moduleShapeCoversModel} 会挡住漏改。
     */
    private static final double MIN_X = 0.0234D;
    private static final double MAX_X = 0.9766D;
    private static final double MIN_Z = 0.0308D;
    private static final double MAX_Z = 0.9692D;

    private static VoxelShape shapeFor(int modules) {
        return Shapes.box(MIN_X, 0.0D, MIN_Z, MAX_X, SLAB * modules, MAX_Z);
    }

    public BladeBatteryModuleBlock(Properties props) {
        super(props);
        registerDefaultState(defaultBlockState()
                .setValue(FACING, Direction.NORTH)
                .setValue(MODULES, 1));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(BladeBatteryModuleBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, MODULES);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return shapeFor(state.getValue(MODULES));
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BladeBatteryModuleBlockEntity(pos, state);
    }

    // ---------------------------------------------------------------- 电量 <-> 物品

    /** 读物品上的电量（没有则 0） */
    public static int energyOf(ItemStack stack) {
        CustomData data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) {
            return 0;
        }
        CompoundTag tag = data.copyTag();
        return Math.max(0, Math.min(BladeBatteryModuleBlockEntity.CAPACITY, tag.getInt("Energy")));
    }

    /** 生成一片带指定电量的模组物品 */
    public static ItemStack createWithEnergy(int energy) {
        ItemStack stack = new ItemStack(ModBlocks.BLADE_BATTERY_MODULE.get());
        int clamped = Math.max(0, Math.min(BladeBatteryModuleBlockEntity.CAPACITY, energy));
        if (clamped > 0) {
            CompoundTag tag = new CompoundTag();
            tag.putInt("Energy", clamped);
            BlockItem.setBlockEntityData(stack, ModBlocks.BLADE_BATTERY_MODULE_BE.get(), tag);
        }
        return stack;
    }

    public static ItemStack createEmpty() {
        return new ItemStack(ModBlocks.BLADE_BATTERY_MODULE.get());
    }

    /**
     * 手持模组右键 → 叠一片（≤4）。
     *
     * <p>玩家手动放入**不设电量门槛**（50% 那条属于机械臂，而本方块不接机械臂）。
     */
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
        if (!(level.getBlockEntity(pos) instanceof BladeBatteryModuleBlockEntity be) || !be.canInsert()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!be.insertModule(energyOf(stack))) {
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
     * 潜行右键取走一片。
     *
     * <p>只剩 1 片时**拆掉整个方块**并掉出这 1 片（带本方块全部电量），与电瓶
     * {@code AccumulatorBlock#useWithoutItem} 的 {@code batteries <= 1 → removeBlock(pos, false)}
     * 同一套：{@link #MODULES} 的下界是 **1**，减到 0 会抛
     * {@code IllegalArgumentException}，所以"最后一片"必须走移除分支，不能只改状态。
     *
     * <p>以前这里直接 {@code modules() <= 1 → PASS}：表现就是"1 片时怎么潜行右键都拿不出来"，
     * 而且 PASS 会放行原版物品逻辑 —— 手里拿着模组时还会在它旁边放一个新方块。
     */
    private ItemInteractionResult takeOne(Level level, BlockPos pos, Player player) {
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof BladeBatteryModuleBlockEntity be)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        ItemStack out;
        if (be.modules() <= 1) {
            // 先读电量再拆：removeBlock 之后方块实体就没了。
            // false = 不触发战利品表，避免与 playerDestroy 的"逐片掉落"重复掉
            out = createWithEnergy(be.energy());
            level.removeBlock(pos, false);
        } else {
            out = createWithEnergy(be.extractModuleShare());
        }
        // 背包满时自己掉在脚下（与电瓶同一套）
        player.getInventory().placeItemBackInInventory(out);
        player.awardStat(net.minecraft.stats.Stats.ITEM_USED.get(out.getItem()));
        return ItemInteractionResult.SUCCESS;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer,
                            ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) {
            return;
        }
        var data = stack.get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA);
        int want = 1;
        int energy = energyOf(stack);
        if (data != null) {
            var tag = data.copyTag();
            want = Math.max(1, Math.min(BladeBatteryModuleBlockEntity.MAX_MODULES, tag.getInt("Modules")));
            energy = Math.max(0, tag.getInt("Energy"));
        }
        if (want != state.getValue(MODULES)) {
            level.setBlockAndUpdate(pos, state.setValue(MODULES, want));
        }
        if (level.getBlockEntity(pos) instanceof BladeBatteryModuleBlockEntity be) {
            be.setEnergy(energy);
        }
    }

    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(net.minecraft.stats.Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (level.isClientSide) {
            return;
        }
        int n = state.getValue(MODULES);
        int total = blockEntity instanceof BladeBatteryModuleBlockEntity be ? be.energy() : 0;
        int avg = total / n;
        int remainder = total - avg * n;
        for (int i = 0; i < n; i++) {
            Block.popResource(level, pos, createWithEnergy(avg + (i == 0 ? remainder : 0)));
        }
    }

    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                  BiConsumer<ItemStack, BlockPos> dropConsumer) {
        int stored = level.getBlockEntity(pos) instanceof BladeBatteryModuleBlockEntity be ? be.energy() : 0;
        dropConsumer.accept(createWithEnergy(stored), pos);
    }

    // ---------------------------------------------------------------- 朝向 / 扳手

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext ctx) {
        // 平放：只用水平四向，不取点击面（否则会被掀起来）
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection())
                .setValue(MODULES, 1);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Direction facing = state.getValue(FACING);
        Direction clicked = context.getClickedFace();
        if (facing.getAxis() == clicked.getAxis()) {
            return InteractionResult.PASS;
        }
        if (context.getLevel().isClientSide) {
            return InteractionResult.SUCCESS;
        }
        context.getLevel().setBlockAndUpdate(context.getClickedPos(),
                state.setValue(FACING, facing.getClockWise(clicked.getAxis())));
        return InteractionResult.SUCCESS;
    }
}

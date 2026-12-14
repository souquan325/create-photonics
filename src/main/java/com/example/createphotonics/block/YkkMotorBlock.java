package com.example.createphotonics.block;

import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.content.kinetics.base.KineticBlock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * YKK 电机（主方块）：沿 {@link #FACING} 方向占两格，<b>出轴在 FACING 那一面</b>，
 * 机身与从方块在它的反方向。
 *
 * <h2>为什么是两格</h2>
 * 模型规格 1×1.625×2 —— 长 2 格，一个方块装不下。所以：
 * <ul>
 *   <li>本方块（{@code YKK_MOTOR}）在靠近出轴的一侧，带方块实体与传动轴</li>
 *   <li>{@link YkkMotorExtensionBlock} 在出轴的反方向，只负责碰撞与联动破坏，<b>不画任何东西</b></li>
 * </ul>
 * 几何整体由主方块的渲染器一次画完（那 15 个跨 z=16 的元素里有 6 个带旋转，
 * 按元素拆两半根本拆不了 —— 只能烘成网格后裁平面，不如不拆）。
 *
 * <h2>朝向与扳手旋转</h2>
 * 模型是按"出轴朝北"烘的，转向靠<b>渲染时绕 Y 转</b>（{@link #renderYawOf}）实现，
 * blockstate 的 {@code facing} 只记录朝向、不参与建模（方块模型是 {@code neoforge:empty}）。
 * 扳手右键把整台机器绕 Y 转 90°，<b>从方块跟着搬家</b>（见 {@link #rotateMachine}）：
 * <ul>
 *   <li>对着出轴面或背面扳 → 同轴不动（与 Create 的有向方块一致）</li>
 *   <li>新位置上从方块放不下 → 整台拒绝旋转，绝不"转一半"</li>
 * </ul>
 * 旋转走 {@link KineticBlockEntity#switchToBlockState}，方块实体实例保留 ——
 * 转速设定、自由/固定模式、缓冲电都不会丢。
 *
 * <h2>碰撞</h2>
 * 模型高 1.625（上机盖比整格高出 {@link #COVER_HEIGHT} = 0.625），碰撞箱跟着它走：
 * 一格 0…1.625 的盒子，而不是整格。绕 Y 旋转对它不变，所以两半共用一份。
 *
 * <p>为什么不是"上部只做视觉"（Create 机器常见做法）：本机是这个模组里唯一
 * 会挡路的动力源，玩家会站在它上面接线；视觉上凸出来一块却没有碰撞，
 * 会让人从"看得见的盖子"里穿过去。代价是它上方那 0.625 格不能走人 —— 这是设计意图。
 */
public class YkkMotorBlock extends KineticBlock implements IBE<YkkMotorBlockEntity>, IWrenchable {

    /** 上机盖超出一格的高度（模型 1.625 减去整格 1.0） */
    public static final double COVER_HEIGHT = 0.625;
    /** 两半共用的碰撞/选中箱：整格加 0.625 的机盖 */
    public static final VoxelShape SHAPE = Shapes.box(0.0, 0.0, 0.0, 1.0, 1.0 + COVER_HEIGHT, 1.0);

    /**
     * 出轴朝向（只有水平四向）。
     *
     * <p>从方块用的是<b>同一个</b> {@code Property} 实例（两半靠它互相找对方），
     * 各自 {@code createBlockStateDefinition} 里注册一次即可。
     */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public YkkMotorBlock(Properties props) {
        super(props);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public Class<YkkMotorBlockEntity> getBlockEntityClass() {
        return YkkMotorBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends YkkMotorBlockEntity> getBlockEntityType() {
        return ModBlocks.YKK_MOTOR_BE.get();
    }

    // ---------------------------------------------------------------- 动力学

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(FACING).getAxis();
    }

    /** 只有出轴那一面能传动 */
    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        return face == state.getValue(FACING);
    }

    /** 发电机不施加应力，护目镜里不显示 impact */
    @Override
    public boolean hideStressImpact() {
        return true;
    }

    // ---------------------------------------------------------------- 形状

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        return SHAPE;
    }

    // ---------------------------------------------------------------- 渲染朝向（纯函数，供渲染器与用例共用）

    /**
     * 整台机器绕 Y 轴的旋转角度（模型按"出轴朝北"烘制，所以朝北 = 0°）。
     *
     * <p>推导：MC 里 {@code Axis.YP.rotationDegrees(a)} 把 +X 转向 −Z，即
     * {@code a=+90} 时 south→east→north→west。模型朝北要转到 {@code facing}，
     * 需要 {@code a = 180 − facing.toYRot()}（north=180→0、east=270→−90、
     * south=0→180、west=90→90）。
     */
    public static float renderYawOf(Direction facing) {
        return 180.0F - facing.toYRot();
    }

    /**
     * 传动轴角度要乘的符号。
     *
     * <p>轴是在<b>旋转后的局部坐标系</b>里绕局部 +Z 转的。局部 +Z 转到世界上是
     * {@code +axis} 还是 {@code −axis}，决定世界里的转向反不反：
     * 朝北（+Z）、朝西（+X）是正向 ⇒ 乘 +1；朝南（−Z）、朝东（−X）⇒ 乘 −1。
     */
    public static float shaftAngleSignOf(Direction facing) {
        return facing == Direction.NORTH || facing == Direction.WEST ? 1.0F : -1.0F;
    }

    // ---------------------------------------------------------------- 放置：连带从方块

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        // 出轴朝玩家看的方向，机身（从方块）落在背后；背后放不下就别只放半个机器
        Direction facing = context.getHorizontalDirection();
        if (!level.getBlockState(pos.relative(facing.getOpposite())).canBeReplaced(context)) {
            return null;
        }
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer,
                            ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) {
            return;
        }
        placeExtension(level, pos, state.getValue(FACING));
    }

    static void placeExtension(Level level, BlockPos masterPos, Direction facing) {
        BlockPos ext = masterPos.relative(facing.getOpposite());
        if (level.getBlockState(ext).canBeReplaced()) {
            level.setBlock(ext, ModBlocks.YKK_MOTOR_EXTENSION.get()
                    .defaultBlockState()
                    .setValue(FACING, facing), Block.UPDATE_ALL);
        }
    }

    // ---------------------------------------------------------------- 扳手旋转

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        return rotateMachine(context.getLevel(), context.getClickedPos(), state, context.getClickedFace());
    }

    /**
     * 整台机器绕 Y 转 90°，从方块跟着搬到新的一侧。
     *
     * <p>三条硬约束：
     * <ol>
     *   <li><b>同轴不动</b>：对着出轴面（或背面）扳手不转 —— 与 Create 的
     *       {@code WrenchableDirectionalBlock} 一致；而且我们的朝向只有水平四向，
     *       照抄它的 {@code getClockWise(clickedFace.getAxis())} 会算出上/下，非法。</li>
     *   <li><b>不半转</b>：新位置上从方块放不下就整台拒绝（返回 PASS），
     *       否则会留下一个错位的机身碰撞块。</li>
     *   <li><b>方块实体不重建</b>：走 {@link KineticBlockEntity#switchToBlockState}，
     *       玩家设的转速/模式/缓冲电都保留。</li>
     * </ol>
     */
    public static InteractionResult rotateMachine(Level level, BlockPos masterPos,
                                                  BlockState masterState, Direction clickedFace) {
        Direction facing = masterState.getValue(FACING);
        if (facing.getAxis() == clickedFace.getAxis()) {
            return InteractionResult.PASS;
        }
        Direction next = facing.getClockWise(Direction.Axis.Y);
        BlockPos oldExt = masterPos.relative(facing.getOpposite());
        BlockPos newExt = masterPos.relative(next.getOpposite());
        if (!level.getBlockState(newExt).canBeReplaced()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;      // 改块交给服务端，客户端只放行手感
        }

        if (level.getBlockState(oldExt).is(ModBlocks.YKK_MOTOR_EXTENSION.get())) {
            level.removeBlock(oldExt, false);      // 先搬走旧的，免得它把新主方块当成"主块消失"
        }
        KineticBlockEntity.switchToBlockState(level, masterPos, masterState.setValue(FACING, next));
        placeExtension(level, masterPos, next);
        IWrenchable.playRotateSound(level, masterPos);
        return InteractionResult.SUCCESS;
    }

    // 结构方块/蓝图旋转时朝向要跟着转，否则贴图与碰撞对不上
    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }

    // ---------------------------------------------------------------- 破坏：连带从方块 + 只掉一个

    /**
     * 自己发掉落物：1.21.1 的 {@code Block#getDrops} 只有 static 版本，默认走战利品表
     * 拿不到"整台机器"的语义；这里手动掉 1 个电机，并把默认的统计/饥饿补回来。
     */
    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (level.isClientSide) {
            return;
        }
        // 创造模式不掉落（与原版一致）
        if (!player.isCreative()) {
            Block.popResource(level, pos, new ItemStack(ModBlocks.YKK_MOTOR_ITEM.get()));
        }
    }

    /**
     * 连带拆掉另一半。
     *
     * <p><b>必须挂在这里而不是 {@code playerDestroy}：</b>
     * {@code ServerPlayerGameMode#destroyBlock} 的创造分支是
     * {@code if (isCreative()) { removeBlock(pos, state, false); return true; }} ——
     * 直接把方块拿掉就返回，<b>根本不调 {@code playerDestroy}</b>。
     * 而 {@code playerWillDestroy} 在两条分支之前都会调，所以只有挂它能保证
     * "创造模式打后半也不会留下孤儿主方块"。
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        BlockState result = super.playerWillDestroy(level, pos, state, player);
        if (!level.isClientSide) {
            removePartner(level, pos.relative(state.getValue(FACING).getOpposite()));
        }
        return result;
    }

    /**
     * 潜行 + 扳手。
     *
     * <p>默认实现走 {@code Block.getDrops}（战利品表）—— 本模组没有给电机写战利品表
     * （掉落是自管的），所以默认行为会<b>拆掉整台却什么都不掉</b>。
     * 这里改成与手拆完全一致：连带拆另一半 + 生存掉 1 个。
     */
    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        removePartner(level, pos.relative(state.getValue(FACING).getOpposite()));
        if (player != null) {
            player.awardStat(Stats.BLOCK_MINED.get(this));
            player.causeFoodExhaustion(0.005F);
            if (!player.isCreative()) {
                Block.popResource(level, pos, new ItemStack(ModBlocks.YKK_MOTOR_ITEM.get()));
            }
        }
        level.removeBlock(pos, false);
        IWrenchable.playRemoveSound(level, pos);
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                  java.util.function.BiConsumer<ItemStack, BlockPos> dropConsumer) {
        if (!level.isClientSide) {
            removePartner(level, pos.relative(state.getValue(FACING).getOpposite()));
            dropConsumer.accept(new ItemStack(ModBlocks.YKK_MOTOR_ITEM.get()), pos);
            return;
        }
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }

    /** 把另一半拆掉（只拆"确实是从方块"的那格，别误删别人） */
    static void removePartner(Level level, BlockPos partner) {
        BlockState st = level.getBlockState(partner);
        if (st.is(ModBlocks.YKK_MOTOR_EXTENSION.get()) || st.is(ModBlocks.YKK_MOTOR.get())) {
            level.removeBlock(partner, false);
        }
    }

    @Override
    protected boolean isPathfindable(BlockState state,
                                     net.minecraft.world.level.pathfinder.PathComputationType type) {
        return false;
    }

    /**
     * 邻居变化 → 让 BE 重读相邻红石信号。
     *
     * <p><b>1.21.1 的 {@code BlockEntity} 没有 neighborChanged / onLoad</b>，
     * BE 收不到邻居事件；唯一可靠的挂点在**方块**上。这样红石调速既"相邻读取"
     * 又完全不违反"禁止逐 tick 轮询"。
     */
    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighbour,
                                   BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, neighbour, fromPos, isMoving);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof AbstractMotorBlockEntity be) {
            be.refreshRedstone();
        }
    }
}

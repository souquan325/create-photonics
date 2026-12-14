package com.example.createphotonics.block;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.content.kinetics.base.KineticBlock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import com.simibubi.create.foundation.block.IBE;
import java.util.List;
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
 * 小电机（主方块）：YKK 电机的六向、一格截面、输出减半版本。
 *
 * <h2>与 YKK 电机的差别（只有这四条）</h2>
 * <ol>
 *   <li><b>六向朝向</b>：{@link #FACING} 是完整的 {@code BlockStateProperties.FACING}（含上/下），
 *       不是 YKK 的 {@code HORIZONTAL_FACING}。扳手能把整台机器转到任意一面。</li>
 *   <li><b>体积 1×1×2</b>：截面整一格（<b>没有</b> YKK 那个 0.625 的上机盖），
 *       碰撞箱就是 {@link Shapes#block()}，两半各一份。</li>
 *   <li>应力/耗电参数减半（见 {@link SmallMotorBlockEntity}）。</li>
 *   <li>模型不同（{@code small_motor_body.obj}），几何仍由 BER 整体绘制。</li>
 * </ol>
 * 结构、破坏掉落、联动拆除、扳手语义与 YKK 完全一致。
 *
 * <h2>朝向与渲染</h2>
 * 模型按"出轴朝 −Z（北）"烘制，blockstate 的 {@code facing} 只记录朝向、不参与建模
 * （方块模型是 {@code neoforge:empty}）。六个朝向靠渲染时绕方块中心
 * {@code (0.5, 0.5, 0.5)} 旋转实现，见 {@link #applyFacing}。
 *
 * <p>为什么中心必须含 y=0.5：水平四向只绕 Y，y 取什么都等价；但 <b>UP/DOWN 要绕 X 转 ±90°</b>，
 * 若还按 YKK 那样只取 {@code (0.5, 0, 0.5)}，整台机器会被甩出一格。
 */
public class SmallMotorBlock extends KineticBlock implements IBE<SmallMotorBlockEntity>, IWrenchable {

    /** 出轴朝向（六向，含上/下） */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** 整格碰撞：小电机没有上机盖，两半各占一整格 */
    public static final VoxelShape SHAPE = Shapes.block();

    public SmallMotorBlock(Properties props) {
        super(props);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public Class<SmallMotorBlockEntity> getBlockEntityClass() {
        return SmallMotorBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends SmallMotorBlockEntity> getBlockEntityType() {
        return ModBlocks.SMALL_MOTOR_BE.get();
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

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        return SHAPE;
    }

    // ---------------------------------------------------------------- 渲染朝向（纯函数，供渲染器与用例共用）

    /**
     * 把"出轴朝 −Z"的模型转到 {@code facing}。
     *
     * <p>模型的原生朝向是 <b>−Z</b>（轴头在 z<0，与 YKK 同一套烘法），所以要解的是
     * "把 −Z 转到 facing"的旋转：
     * <pre>
     *   NORTH(−Z) 不动；SOUTH 绕 Y 180；EAST 绕 Y −90；WEST 绕 Y +90
     *   UP(+Y)   绕 X +90；DOWN(−Y) 绕 X −90
     * </pre>
     * 全部绕方块中心 {@code (0.5, 0.5, 0.5)} 旋转，这样主方块内那半模型留在原格、
     * 另一半（含轴头）伸到 {@code -facing} 的从方块里 —— 与两格占位一致。
     */
    public static void applyFacing(PoseStack ms, Direction facing) {
        ms.translate(0.5, 0.5, 0.5);
        switch (facing) {
            case NORTH -> {
            }
            case SOUTH -> ms.mulPose(Axis.YP.rotationDegrees(180));
            case EAST -> ms.mulPose(Axis.YP.rotationDegrees(-90));
            case WEST -> ms.mulPose(Axis.YP.rotationDegrees(90));
            case UP -> ms.mulPose(Axis.XP.rotationDegrees(90));
            case DOWN -> ms.mulPose(Axis.XP.rotationDegrees(-90));
        }
        ms.translate(-0.5, -0.5, -0.5);
    }

    /**
     * 传动轴角度要乘的符号。
     *
     * <p>轴是在<b>旋转后的局部坐标系</b>里绕局部 +Z 转的，而
     * {@link KineticBlockEntityRenderer#getAngleForBe} 给的是绕<b>世界正轴</b>的角度。
     * 局部 +Z 与世界上 {@code axis} 正向同向时不用翻，反向时要取负。
     *
     * <p>按 {@link #applyFacing} 的六种旋转推导：朝北/西/下（负向）⇒ +1，
     * 朝南/东/上（正向）⇒ −1。写反只表现为"这台机器的轴与相邻传动杆反向转"，不报错。
     */
    public static float shaftAngleSignOf(Direction facing) {
        return facing.getAxisDirection() == Direction.AxisDirection.POSITIVE ? -1.0F : 1.0F;
    }

    // ---------------------------------------------------------------- 放置：连带从方块

    /**
     * 放置朝向：**优先"出轴朝你点的那个面"**（贴着机器/墙接线时最直观，六向都支持），
     * 那一侧放不下从方块时退回 YKK 的老手感（出轴朝玩家看的方向，纯水平）。
     *
     * <p>这个顺序是必要的：站在地上点地面顶面时 {@code clickedFace = UP}，
     * 机身要落到地下 —— 放不下，必须能退回水平，否则"贴地摆一台"会直接失败。
     */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction clicked = context.getClickedFace();
        if (level.getBlockState(pos.relative(clicked.getOpposite())).canBeReplaced(context)) {
            return defaultBlockState().setValue(FACING, clicked);
        }
        Direction facing = context.getHorizontalDirection();
        if (level.getBlockState(pos.relative(facing.getOpposite())).canBeReplaced(context)) {
            return defaultBlockState().setValue(FACING, facing);
        }
        return null;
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
            level.setBlock(ext, ModBlocks.SMALL_MOTOR_EXTENSION.get()
                    .defaultBlockState()
                    .setValue(FACING, facing), Block.UPDATE_ALL);
        }
    }

    // ---------------------------------------------------------------- 扳手旋转（六向）

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        return rotateMachine(context.getLevel(), context.getClickedPos(), state, context.getClickedFace());
    }

    /**
     * 整台机器绕点击面的轴转 90°，从方块跟着搬家。
     *
     * <p>规则沿用 Create 的有向方块：
     * <ol>
     *   <li><b>同轴不动</b>：对着出轴面或背面扳不转；</li>
     *   <li>否则 {@code facing.getClockWise(clickedFace.getAxis())} —— 对六向都成立
     *       （YKK 只有水平四向，照抄这条会算出上/下，所以那边是硬写的绕 Y）；</li>
     *   <li><b>不半转</b>：新位置上从方块放不下就整台拒绝；</li>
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
        Direction next = facing.getClockWise(clickedFace.getAxis());
        BlockPos oldExt = masterPos.relative(facing.getOpposite());
        BlockPos newExt = masterPos.relative(next.getOpposite());
        if (!level.getBlockState(newExt).canBeReplaced()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;      // 改块交给服务端，客户端只放行手感
        }

        if (level.getBlockState(oldExt).is(ModBlocks.SMALL_MOTOR_EXTENSION.get())) {
            level.removeBlock(oldExt, false);      // 先搬走旧的，免得它把新主方块当成"主块消失"
        }
        KineticBlockEntity.switchToBlockState(level, masterPos, masterState.setValue(FACING, next));
        placeExtension(level, masterPos, next);
        IWrenchable.playRotateSound(level, masterPos);
        return InteractionResult.SUCCESS;
    }

    // 结构方块/蓝图旋转时朝向要跟着转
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
     * 拿不到"整台机器"的语义；这里手动掉 1 个，并把默认的统计/饥饿补回来。
     */
    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        player.awardStat(Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
        if (level.isClientSide) {
            return;
        }
        if (!player.isCreative()) {
            Block.popResource(level, pos, new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get()));
        }
    }

    /**
     * 连带拆掉另一半。
     *
     * <p><b>必须挂这里而不是 {@code playerDestroy}：</b>{@code destroyBlock} 的创造分支
     * 直接 {@code removeBlock(...); return true;}，根本不调 {@code playerDestroy}；
     * 而 {@code playerWillDestroy} 在两条分支之前都会调。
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
     * 潜行 + 扳手：默认实现走战利品表，本模组没给电机写战利品表 → 会"拆掉整台什么都不掉"。
     * 这里改成与手拆完全一致。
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
                Block.popResource(level, pos, new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get()));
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
            dropConsumer.accept(new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get()), pos);
            return;
        }
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }

    /** 把另一半拆掉（只拆"确实是自己家"的方块，别误删别人） */
    static void removePartner(Level level, BlockPos partner) {
        BlockState st = level.getBlockState(partner);
        if (st.is(ModBlocks.SMALL_MOTOR_EXTENSION.get()) || st.is(ModBlocks.SMALL_MOTOR.get())) {
            level.removeBlock(partner, false);
        }
    }

    @Override
    protected boolean isPathfindable(BlockState state,
                                     net.minecraft.world.level.pathfinder.PathComputationType type) {
        return false;
    }

    /** 供 GameTest 用：六向列表（避免用例里手写方向还能写错） */
    public static List<Direction> allFacings() {
        return List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST,
                Direction.UP, Direction.DOWN);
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

package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * YKK 电机的从方块：占<b>出轴反方向</b>那一格，**不渲染任何几何**（几何由主方块的渲染器整体绘制），
 * 只提供碰撞与联动破坏。
 *
 * <p>朝向用主方块同一个 {@link YkkMotorBlock#FACING} 属性（值相同 = 主方块的出轴方向），
 * 于是"主方块在哪"= {@code pos.relative(facing)}，不需要扫描四周。
 *
 * <p>没有对应物品 —— 它由 {@link YkkMotorBlock#placeExtension} 自动放下，也不该被玩家单独获取。
 * 因此<b>不</b>实现 {@code IWrenchable}：扳手的目标只有主方块，
 * 否则默认的"潜行扳手拆方块"会把它单独拆掉，留下一个孤儿主方块。
 */
public class YkkMotorExtensionBlock extends Block {

    public YkkMotorExtensionBlock(Properties props) {
        super(props);
        registerDefaultState(defaultBlockState().setValue(YkkMotorBlock.FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(YkkMotorBlock.FACING);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        // 与主方块同一份箱子：上机盖是整条 2 格长的，两半都要算上 0.625；绕 Y 转不变
        return YkkMotorBlock.SHAPE;
    }

    /** 主方块坐标（本格沿 facing 走一格）；找不到返回 null */
    @Nullable
    static BlockPos masterOf(BlockState state, BlockPos pos) {
        BlockPos master = pos.relative(state.getValue(YkkMotorBlock.FACING));
        return master;
    }

    /**
     * 拆从方块 = 整台消失 + 掉 1 个电机。
     *
     * <p><b>为什么掉落写在这里，而不是 {@code playerDestroy}：</b>两个原因叠在一起，
     * 任何一个单独看都不明显 ——
     * <ol>
     *   <li>创造模式走 {@code ServerPlayerGameMode#destroyBlock} 的短路分支
     *       （{@code removeBlock(pos, state, false); return true;}），<b>根本不会调
     *       {@code playerDestroy}</b>。{@code playerWillDestroy} 两条分支之前都会调。</li>
     *   <li>就算不是创造模式：这里拆主方块时，主方块那一格消失会给<b>本格</b>发一次
     *       {@code neighborChanged}，{@link #neighborChanged} 发现主方块没了会立刻把
     *       <b>自己</b>删掉；于是 {@code destroyBlock} 里紧随其后的
     *       {@code level.removeBlock(pos)} 返回 {@code false}，
     *       原版就<b>跳过 {@code playerDestroy} 了</b> —— 掉落写在那边等于永远发不出去
     *       （用户报的"打后半没掉东西"就是这个）。</li>
     * </ol>
     *
     * <p>把掉落放在这、并且<b>先发掉落再拆主方块</b>，两条路径都只掉一次：
     * 自删发生后 {@code playerDestroy} 不会再被调用（所以那边一个东西都不发，
     * 双重掉落无从发生），创造模式则整段跳过（与原版一致）。
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        BlockState result = super.playerWillDestroy(level, pos, state, player);
        if (level.isClientSide) {
            return result;
        }
        if (player != null) {
            player.awardStat(Stats.BLOCK_MINED.get(this));
            player.causeFoodExhaustion(0.005F);
        }
        // 创造模式不掉落（与原版一致）；player 为空的调用方（少数模组/命令路径）按"掉"处理
        if (player == null || !player.isCreative()) {
            Block.popResource(level, pos, new ItemStack(ModBlocks.YKK_MOTOR_ITEM.get()));
        }
        BlockPos master = masterOf(state, pos);
        if (level.getBlockState(master).is(ModBlocks.YKK_MOTOR.get())) {
            level.removeBlock(master, false);
        }
        return result;
    }

    /**
     * 爆炸拆掉从方块时：连带拆主方块，并掉 1 个。
     *
     * <p>不覆写的话走默认实现 —— 默认按战利品表掉，而本模组没给电机写战利品表，
     * 结果是"炸掉后半、整台消失但什么都不掉"。主方块那侧本来就有这个覆写，从方块漏了。
     */
    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos,
                                  net.minecraft.world.level.Explosion explosion,
                                  java.util.function.BiConsumer<ItemStack, BlockPos> dropConsumer) {
        if (!level.isClientSide) {
            BlockPos master = masterOf(state, pos);
            if (level.getBlockState(master).is(ModBlocks.YKK_MOTOR.get())) {
                level.removeBlock(master, false);
            }
            dropConsumer.accept(new ItemStack(ModBlocks.YKK_MOTOR_ITEM.get()), pos);
            return;
        }
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }

    /**
     * 主方块被别人拆掉（命令、活塞、其它模组、扳手旋转）时，从方块自己消失，
     * 避免留下看不见的碰撞块。
     *
     * <p>不产生掉落：主方块那一侧已经给过一份，这里再掉就是刷物品。
     */
    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                   BlockPos neighborPos, boolean movedByPiston) {
        super.neighborChanged(state, level, pos, neighborBlock, neighborPos, movedByPiston);
        if (level.isClientSide || level.getBlockState(pos).isAir()) {
            return;
        }
        BlockPos master = masterOf(state, pos);
        if (neighborPos.equals(master) && !level.getBlockState(master).is(ModBlocks.YKK_MOTOR.get())) {
            level.removeBlock(pos, false);
        }
    }

    // 结构方块/蓝图旋转时朝向要跟着转（与主方块保持同一套规则）
    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(YkkMotorBlock.FACING,
                rotation.rotate(state.getValue(YkkMotorBlock.FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(YkkMotorBlock.FACING,
                mirror.mirror(state.getValue(YkkMotorBlock.FACING)));
    }

    @Override
    protected boolean isPathfindable(BlockState state,
                                     net.minecraft.world.level.pathfinder.PathComputationType type) {
        return false;
    }
}

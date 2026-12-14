package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

/**
 * 小电机的物品形态：Shift 说明面板（父类）+ **竖向放置**（本类）。
 *
 * <h2>为什么竖向放置必须在物品这一层挪位置</h2>
 * 机器是"主方块 + 从方块（在 {@code -facing} 一侧）"的两格结构。竖着放（出轴朝上）时
 * 从方块必须落在<b>下面那一格</b>，而玩家点地面顶面时，下面那一格正是刚点中的实心方块：
 *
 * <pre>
 *   点地面顶面 → getClickedPos() = 地面上方一格（空气），点击面 = UP
 *   facing = UP ⇒ 从方块要放在 getClickedPos().down() = 地面   ← 实心，放不下
 *   ⇒ getStateForPlacement 只能退回水平，竖向放置永远失败
 * </pre>
 *
 * <p>{@code getStateForPlacement} 只能返回状态、<b>不能改坐标</b>，所以要在
 * {@code BlockItem#updatePlacementContext} 里把放置位置沿着点击面方向<b>往外挪一格</b>：
 * 主方块落在外面那格，从方块正好落在点击面上那一格（那里是空气）。
 *
 * <h2>两个退路</h2>
 * <ul>
 *   <li><b>潜行</b>不改坐标：想精确贴着某个面放东西时，"不挪"才是预期；</li>
 *   <li><b>外侧放不下</b>（例如头顶有方块）也不挪：交给 {@code getStateForPlacement}
 *       退回水平 —— 能横着放就横着放，两边都不行才失败。</li>
 * </ul>
 */
public class SmallMotorBlockItem extends MotorBlockItem {

    public SmallMotorBlockItem(Block block, Item.Properties properties) {
        // 4 条使用教学 + 2 条注意事项（键前缀规则见 MotorBlockItem）
        super(block, properties, "tooltip.create_photonics.small_motor.", 4, 2);
    }

    /**
     * 竖向放置：点顶面/底面时把放置位置外移一格；水平面照常（点侧面就是横着放，
     * 从方块落在反方向那一格，那里本来就是空气）。
     */
    @Override
    public @Nullable BlockPlaceContext updatePlacementContext(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        if (face.getAxis().isHorizontal()) {
            return context;
        }
        Player player = context.getPlayer();
        if (player != null && player.isShiftKeyDown()) {
            return context;
        }
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockPos shifted = pos.relative(face);
        // pos = 点击面外那一格，shifted = 再往外一格；两者都要能放，
        // 否则原样返回，让 getStateForPlacement 去尝试水平
        if (!level.getBlockState(pos).canBeReplaced(context)
                || !level.getBlockState(shifted).canBeReplaced(context)) {
            return context;
        }
        return BlockPlaceContext.at(context, shifted, face);
    }
}

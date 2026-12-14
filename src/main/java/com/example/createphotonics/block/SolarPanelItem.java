package com.example.createphotonics.block;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.fml.loading.FMLEnvironment;

import java.util.List;

/**
 * 光伏板的物品形态：物品栏里按住 Shift 才显示功率 / 阵列上限 / 能量池。
 *
 * <p>同时承担一个放置侧的职责：准星指向<b>同一种板</b>时把放置位置改到同平面的相邻格，
 * 使阵列能连续铺开而不是往上叠（见 {@link #updatePlacementContext}）。
 */
public class SolarPanelItem extends BlockItem {
    private final SolarPanelType type;

    public SolarPanelItem(net.minecraft.world.level.block.Block block, Item.Properties props, SolarPanelType type) {
        super(block, props);
        this.type = type;
    }

    /**
     * 同面延伸：把放置上下文平移到相邻格。
     *
     * <p>{@code BlockItem#place} 在算出最终状态之前会调用本方法，这是原版留给物品
     * 改写放置位置的钩子（{@code StandingAndWallBlockItem} 也用它）。
     * 在客户端与服务端都会被调用，两边跑的是同一段代码，所以预测结果与权威结果一致。
     *
     * <p>三种返回：
     * <ul>
     *   <li>返回<b>新的上下文</b> —— 准星指向同种板，且相邻格是空位 → 改到那里</li>
     *   <li>返回 {@code null} —— 准星指向同种板，但相邻格已被占用 / 没有权限 →
     *       <b>什么都不放</b>（与红色虚影一致）</li>
     *   <li>返回<b>原上下文</b> —— 不适用，完全保持原有放置逻辑</li>
     * </ul>
     */
    @Override
    public net.minecraft.world.item.context.BlockPlaceContext updatePlacementContext(
            net.minecraft.world.item.context.BlockPlaceContext context) {
        if (!(getBlock() instanceof SolarPanelBlock panel)) {
            return context;   // 理论上不会发生，防御性返回
        }
        PanelPlacement.Result result = PanelPlacement.resolve(panel, context);
        if (!result.redirected()) {
            return context;   // 不是同种板 → 原逻辑
        }
        if (!result.valid()) {
            return null;      // 同面延伸的目标不可用 → 放弃放置，不退回「叠在上面」
        }
        return PanelPlacement.redirectContext(context, panel,
                new PanelPlacement.Adjacent(result.pos(),
                        result.state().getValue(SolarPanelBlock.FACING), true));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);

        if (!isShiftDown()) {
            tooltip.add(Component.translatable("tooltip.create_photonics.hold_shift")
                    .withStyle(ChatFormatting.DARK_GRAY));
            return;
        }

        tooltip.add(Component.translatable("tooltip.create_photonics.item.output",
                        Component.literal(String.valueOf(Math.round(type.maxOutput)))
                                .withStyle(ChatFormatting.AQUA))
                .withStyle(ChatFormatting.GRAY));

        tooltip.add(Component.translatable("tooltip.create_photonics.item.array",
                        Component.literal(type.arrayLabel())
                                .withStyle(ChatFormatting.WHITE))
                .withStyle(ChatFormatting.GRAY));

        // 无缝版额外说明「整片不切分」这一关键差异 —— 它决定了玩家怎么摆阵列
        if (type.seamless) {
            tooltip.add(Component.translatable("tooltip.create_photonics.item.seamless",
                            Component.literal(String.valueOf(type.maxCells))
                                    .withStyle(ChatFormatting.WHITE))
                    .withStyle(ChatFormatting.DARK_GRAY));
        }

        tooltip.add(Component.translatable("tooltip.create_photonics.item.buffer",
                        Component.literal(String.valueOf(type.bufferCapacity()))
                                .withStyle(ChatFormatting.DARK_AQUA))
                .withStyle(ChatFormatting.GRAY));
    }

    /** 只在客户端判断 Shift，避免服务端加载 Screen 类 */
    private static boolean isShiftDown() {
        return FMLEnvironment.dist.isClient() && net.minecraft.client.gui.screens.Screen.hasShiftDown();
    }
}

package com.example.createphotonics.block;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * 玻璃幕墙的物品说明（0.6.0 §52）。
 *
 * <p>幕墙最容易误判的一点是"它到底怎么发电"：单块功率是 10 FE/t，但**实际输出**由整片幕墙的
 * 天空占比决定，而且整片共用一个 40,960 FE 缓存池。这些规则写在 {@link SolarPanelType} 与
 * {@code SolarPanelBlockEntity#skyRatio} 里，玩家在物品栏看不到，所以放进 tooltip，
 * 默认折叠、按住 Shift 展开 —— 与 {@link SolarPanelItem} 的手感一致。
 */
public class GlassCurtainItem extends BlockItem {

    public GlassCurtainItem(Block block, Item.Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);

        if (!isShiftDown()) {
            tooltip.add(Component.translatable("tooltip.create_photonics.hold_shift")
                    .withStyle(ChatFormatting.DARK_GRAY));
            return;
        }

        tooltip.add(Component.translatable("tooltip.create_photonics.glass_curtain.output")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_photonics.glass_curtain.sky")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_photonics.glass_curtain.array")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_photonics.glass_curtain.color")
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    /** 只在客户端读 Shift 状态，避免服务端过早加载 Screen 类 */
    private static boolean isShiftDown() {
        return FMLEnvironment.dist.isClient() && net.minecraft.client.gui.screens.Screen.hasShiftDown();
    }
}

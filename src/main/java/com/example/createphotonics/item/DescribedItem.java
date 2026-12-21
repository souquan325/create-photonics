package com.example.createphotonics.item;

import com.example.createphotonics.block.MotorBlockItem;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.loading.FMLEnvironment;

import java.util.List;

/**
 * 带机械动力风格悬停说明的物品。
 *
 * <h2>为什么单独做一个类</h2>
 * 项目里已有的 {@link MotorBlockItem} 把"小节标题 + 圆点 + 无配方提示"写死了，
 * 只适合电机。这里把同一套排版抽出来，词条全部走语言键，物品类只声明数量。
 *
 * <h2>排版约定（与 Create 一致）</h2>
 * <ul>
 *   <li>未按 Shift：只显示一行"按住 Shift 查看详情"；</li>
 *   <li>按住 Shift：<b>灰色</b>小节标题 → <b>白色</b>圆点正文；</li>
 *   <li>不写死任何中文/英文，全部走 {@code tooltip.<mod>.<id>.*}。</li>
 * </ul>
 *
 * <p>键名规则（{@code prefix} = {@code tooltip.create_photonics.<id>.}）：
 * {@code desc.1..n} / {@code stat.1..n} / {@code usage.1..n} / {@code note.1..n}。
 */
public final class DescribedItem {

    private DescribedItem() {
    }

    /** 排版主体：小节依次输出，空小节自动跳过 */
    public static void append(String prefix, int[] counts, List<Component> tooltip, boolean shiftDown) {
        if (!shiftDown) {
            tooltip.add(com.simibubi.create.foundation.item.TooltipHelper
                    .holdShift(net.createmod.catnip.lang.FontHelper.Palette.GRAY_AND_WHITE, false));
            return;
        }
        section(prefix, "desc", counts[0], tooltip);
        section(prefix, "stat", counts[1], tooltip);
        section(prefix, "usage", counts[2], tooltip);
        section(prefix, "note", counts[3], tooltip);
    }

    private static void section(String prefix, String kind, int lines, List<Component> tooltip) {
        if (lines <= 0) {
            return;
        }
        tooltip.add(Component.translatable(prefix + kind + ".title").withStyle(ChatFormatting.GRAY));
        for (int i = 1; i <= lines; i++) {
            tooltip.add(Component.literal(" ")
                    .append(Component.literal("• ").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.translatable(prefix + kind + "." + i).withStyle(ChatFormatting.WHITE)));
        }
    }

    /**
     * 只在客户端读 Shift 状态，避免服务端（如果服务端调用到这个方法）加载 Screen 类。
     * 与 GlassCurtainItem / SolarPanelItem 的写法一致。
     */
    private static boolean isShiftDown() {
        return FMLEnvironment.dist.isClient() && net.minecraft.client.gui.screens.Screen.hasShiftDown();
    }

    /** 纯物品版 */
    public static class Item0 extends Item {
        private final String prefix;
        private final int[] counts;

        public Item0(Properties props, String prefix, int desc, int stat, int usage, int note) {
            super(props);
            this.prefix = prefix;
            this.counts = new int[]{desc, stat, usage, note};
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            super.appendHoverText(stack, context, tooltip, flag);
            append(prefix, counts, tooltip, isShiftDown());
        }
    }

    /** 方块物品版 */
    public static class Block0 extends BlockItem {
        private final String prefix;
        private final int[] counts;

        public Block0(Block block, Properties props, String prefix, int desc, int stat, int usage, int note) {
            super(block, props);
            this.prefix = prefix;
            this.counts = new int[]{desc, stat, usage, note};
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            super.appendHoverText(stack, context, tooltip, flag);
            append(prefix, counts, tooltip, isShiftDown());
        }
    }
}

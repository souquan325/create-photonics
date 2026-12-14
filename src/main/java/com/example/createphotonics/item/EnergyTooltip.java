package com.example.createphotonics.item;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.List;
import java.util.Locale;

/**
 * 物品栏里"这个物品带着多少电"的统一显示：<b>能量条 + 数字</b>。
 *
 * <h2>为什么用方块字符而不是自绘</h2>
 * 自绘需要注册 {@code TooltipComponent} + 客户端渲染器，还要把渲染类隔离在 {@code Dist.CLIENT}
 * 一侧；而这里要的信息量很小，用 {@code █ / ░} 两段彩色文本就能表达，且
 * <b>零客户端类、零注册、服务端不加载任何东西</b> —— 与项目"common 代码不碰客户端类"的约定一致。
 *
 * <p>{@code █}(U+2588) 与 {@code ░}(U+2591) 由原版 unifont 提供，与中文 tooltip 同一条字体链，
 * 不会出现缺字方块。
 *
 * <h2>数值口径</h2>
 * 电量与容量都从<b>调用方</b>传入 —— 不同物品的容量来源不同（单节 1 M、5 号电池 2 M、
 * 刀片框架按片数累加），这里不做任何猜测。
 */
public final class EnergyTooltip {

    /** 能量条格数。10 格在 2~3 位有效数字下已经够用，再多就挤占文字宽度 */
    private static final int SEGMENTS = 10;

    /** 满格颜色 / 空格颜色 */
    private static final ChatFormatting FILLED = ChatFormatting.GREEN;
    private static final ChatFormatting EMPTY = ChatFormatting.DARK_GRAY;

    private EnergyTooltip() {
    }

    /**
     * 读物品 {@code BLOCK_ENTITY_DATA} 里的一个整型字段（没有则 0，负数按 0）。
     *
     * <p>只用于"跟着物品走的电量 / 片数"，与 {@code BlockItem#setBlockEntityData} 写入的键一致。
     */
    public static int readTagInt(ItemStack stack, String key) {
        CustomData data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) {
            return 0;
        }
        CompoundTag tag = data.copyTag();
        return Math.max(0, tag.getInt(key));
    }

    /** 2,000,000 这种可读格式；不引入本地化数字，免得同一串在不同语言下长度乱跳 */
    public static String format(int value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    /**
     * 追加一行「能量条 + 当前/容量 FE」。
     *
     * @param energy   当前电量（会被夹到 {@code [0, capacity]}）
     * @param capacity 容量；{@code <= 0} 时显示全空条与 {@code 0 / 0 FE}
     */
    public static void append(List<Component> tooltip, int energy, int capacity) {
        int cap = Math.max(0, capacity);
        int cur = Math.max(0, Math.min(cap, energy));
        int filled = cap <= 0 ? 0 : (int) Math.round((double) SEGMENTS * cur / cap);
        filled = Math.max(0, Math.min(SEGMENTS, filled));
        // 有电但不足半格时也点亮一格：否则"明明有电、条却全空"会被当成 bug
        if (cur > 0 && filled == 0) {
            filled = 1;
        }

        MutableComponent line = Component.empty();
        if (filled > 0) {
            line.append(Component.literal("█".repeat(filled)).withStyle(FILLED));
        }
        if (SEGMENTS - filled > 0) {
            line.append(Component.literal("░".repeat(SEGMENTS - filled)).withStyle(EMPTY));
        }
        line.append(Component.literal(" " + format(cur) + " / " + format(cap) + " FE")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(line);
    }
}

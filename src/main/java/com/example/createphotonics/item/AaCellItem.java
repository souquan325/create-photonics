package com.example.createphotonics.item;

import com.example.createphotonics.PhotonicsConfig;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * 5 号电池单体（{@code aa_cell}）。
 *
 * <h2>它平时是材料，但从帽子里拆出来时可能"半电"</h2>
 * 本文件只加一件东西：**可选的电量组件** {@link ModDataComponents#AA_CELL_ENERGY}。
 *
 * <ul>
 *   <li><b>没有组件 = 满电</b>（刚合成出来的电池就是这样）。这样老存档、现有配方全都不用改。</li>
 *   <li>从风扇鸭舌帽里拆出来的电池会带上组件，值 = 帽子当时的余电。</li>
 *   <li>电量不同的电池自然**不会并堆**（{@code ItemStack#isSameItemSameComponents} 会比对组件），
 *       所以"堆叠丢电"不成立。</li>
 * </ul>
 *
 * <h2>已知副作用（不修）</h2>
 * 半电电池仍然可以进 {@code aa_cell_pack}（9 颗 → 1 组），余电随之作废。
 * 这条链本来就不守恒（0.9 M 名义值换 2 M 容量），见 {@code 修改记录 §39.4}。
 *
 * <p>真正的充放电（充电器 / 万能充）还没做：这里只提供"读/写一个值"，
 * 不注册 {@code IEnergyStorage} 能力 —— 电池仍不是可充放电的储能物品。
 */
public class AaCellItem extends DescribedItem.Item0 {

    public AaCellItem(Properties props, String prefix, int a, int b, int c, int d) {
        super(props, prefix, a, b, c, d);
    }

    /** 一颗电池的当量 = 帽子内部池的容量 */
    public static int capacity() {
        return PhotonicsConfig.FAN_HAT_CAPACITY.get();
    }

    /** 读电量：没有组件视为满电（刚合成的那颗） */
    public static int energyOf(ItemStack stack) {
        Integer raw = stack.get(ModDataComponents.AA_CELL_ENERGY);
        if (raw == null) {
            return capacity();
        }
        return Math.max(0, Math.min(capacity(), raw));
    }

    /** 写电量：满电时**移除组件**，这样它还能和刚合成的电池并堆 */
    public static void setEnergy(ItemStack stack, int energy) {
        int clamped = Math.max(0, Math.min(capacity(), energy));
        if (clamped >= capacity()) {
            stack.remove(ModDataComponents.AA_CELL_ENERGY);
        } else {
            stack.set(ModDataComponents.AA_CELL_ENERGY, clamped);
        }
    }

    /** 造一颗指定电量的电池（用于从帽子里拆出） */
    public static ItemStack createWithEnergy(int energy) {
        ItemStack stack = new ItemStack(com.example.createphotonics.item.ModItems.AA_CELL.get());
        int clamped = Math.max(0, Math.min(capacity(), energy));
        if (clamped < capacity()) {
            stack.set(ModDataComponents.AA_CELL_ENERGY, clamped);
        }
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        Integer raw = stack.get(ModDataComponents.AA_CELL_ENERGY);
        if (raw == null) {
            return;                       // 满电：不用额外说话，别把 tooltip 撑长
        }
        EnergyTooltip.append(tooltip, energyOf(stack), capacity());
        tooltip.add(Component.translatable("tooltip.create_photonics.aa_cell.partial")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}

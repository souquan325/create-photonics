package com.example.createphotonics.block;

import com.example.createphotonics.item.DescribedItem;
import com.example.createphotonics.item.EnergyTooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * 刀片电池模组的物品形态：在 {@link DescribedItem.Block0} 的说明之上，
 * 额外加一行<b>能量条 + 电量/容量</b>。
 *
 * <p>与框架同一套理由（见 {@link BladeBatteryFrameItem}）：电量是"一眼信息"，不该藏在 Shift 后面。
 *
 * <p>容量 = 片数 × 1 M。物品上的 {@code Modules} 可能不存在（{@code createWithEnergy} 只写
 * {@code Energy}），此时按 1 片算 —— 那正是这个物品的真实含义。
 */
public class BladeBatteryModuleItem extends DescribedItem.Block0 {

    public BladeBatteryModuleItem(Block block, Properties props, String prefix,
                                  int desc, int stat, int usage, int note) {
        super(block, props, prefix, desc, stat, usage, note);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        int modules = Math.max(1, Math.min(BladeBatteryModuleBlockEntity.MAX_MODULES,
                EnergyTooltip.readTagInt(stack, "Modules")));
        int capacity = modules * BladeBatteryModuleBlockEntity.CAPACITY;
        EnergyTooltip.append(tooltip, BladeBatteryModuleBlock.energyOf(stack), capacity);
        super.appendHoverText(stack, context, tooltip, flag);
    }
}

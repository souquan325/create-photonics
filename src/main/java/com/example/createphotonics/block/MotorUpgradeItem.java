package com.example.createphotonics.block;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * 模块化电机的升级模块物品：{@link ModularMotorUpgrade#POWER} / {@link ModularMotorUpgrade#CAPACITY}。
 *
 * <p>手持右键电机 = 装入一个槽（交互在 {@link MotorInteract} 里，与开面板/拆模块错开）。
 */
public class MotorUpgradeItem extends Item {

    private final ModularMotorUpgrade upgrade;

    public MotorUpgradeItem(ModularMotorUpgrade upgrade, Properties properties) {
        super(properties);
        this.upgrade = upgrade;
    }

    public ModularMotorUpgrade upgrade() {
        return upgrade;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        String key = upgrade == ModularMotorUpgrade.POWER ? "power" : "capacity";
        tooltip.add(Component.translatable("tooltip.create_photonics.motor_upgrade." + key)
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_photonics.motor_upgrade.usage")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}

package com.example.createphotonics.block;

import com.example.createphotonics.item.EnergyTooltip;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;

/**
 * 模块化电机的物品形态。
 *
 * <p>物品栏里要能看出**两个槽位的安装状态**（用户 2026-12-16 要求）：
 * 槽位数据来自掉落物上的 {@code BLOCK_ENTITY_DATA}（Upgrades / Energy）。
 * 有容量升级时附一行 {@link EnergyTooltip} 的电量条。
 * Shift 说明面板沿用 {@link MotorBlockItem}（4 条使用 + 2 条注意）。
 */
public class ModularMotorBlockItem extends MotorBlockItem {

    private static final String UI_PREFIX = "create_photonics.modular_motor.";

    public ModularMotorBlockItem(Block block, Item.Properties properties) {
        super(block, properties, "tooltip.create_photonics.modular_motor.", 4, 2);
    }

    /** 0.6.5 起有了配方（动力锯切黄铜块 → 黄铜框架；序列装配做电机），不再显示"暂未添加配方" */
    @Override
    protected boolean showNoRecipeHint() {
        return false;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        CustomData data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        CompoundTag tag = data == null ? null : data.copyTag();
        List<String> ids = new ArrayList<>();
        if (tag != null && tag.contains("Upgrades", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Upgrades", Tag.TAG_STRING);
            for (int i = 0; i < list.size() && i < ModularMotorBlockEntity.MAX_SLOTS; i++) {
                ids.add(list.getString(i));
            }
        }
        for (int i = 0; i < ModularMotorBlockEntity.MAX_SLOTS; i++) {
            ModularMotorUpgrade upgrade = i < ids.size() ? ModularMotorUpgrade.byId(ids.get(i)) : null;
            Component name;
            if (upgrade == null) {
                name = Component.translatable(UI_PREFIX + "slot.empty");
            } else {
                name = Component.translatable(upgrade == ModularMotorUpgrade.POWER
                        ? UI_PREFIX + "slot.power" : UI_PREFIX + "slot.capacity");
            }
            tooltip.add(Component.translatable("tooltip.create_photonics.modular_motor.slot_line", i + 1, name)
                    .withStyle(ChatFormatting.GRAY));
        }

        int capacityModules = 0;
        for (String id : ids) {
            if (ModularMotorUpgrade.byId(id) == ModularMotorUpgrade.CAPACITY) {
                capacityModules++;
            }
        }
        if (capacityModules > 0) {
            int buffer = ModularMotorBlockEntity.BASE_BUFFER
                    + ModularMotorBlockEntity.CAPACITY_MODULE_BUFFER * capacityModules;
            int energy = tag == null ? 0 : Math.max(0, tag.getInt("Energy"));
            EnergyTooltip.append(tooltip, energy, buffer);
        }

        super.appendHoverText(stack, context, tooltip, flag);
    }
}

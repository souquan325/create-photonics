package com.example.createphotonics.block;

import com.example.createphotonics.item.EnergyTooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * 5 号电池的物品形态：悬停时用<b>能量条 + 数字</b>显示随身携带的电量。
 *
 * <p>为什么需要这个：电池被挖下来时电量是写进 {@code BLOCK_ENTITY_DATA} 跟着物品走的
 * （见 {@link BatteryBlock#getDrops}）。如果界面上看不到，玩家无法判断"这颗拆下来的电池
 * 到底还有没有电"，也没法验证"挖掉不丢电"这条规则是否生效。
 *
 * <p>显示样式统一由 {@link EnergyTooltip} 负责 —— 全模组的储能物品共用同一套条与口径，
 * 免得五个物品五种写法。
 */
public class BatteryItem extends BlockItem {

    public BatteryItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        EnergyTooltip.append(tooltip, EnergyTooltip.readTagInt(stack, "Energy"),
                BatteryBlockEntity.CELL_CAPACITY);
    }
}

package com.example.createphotonics.block;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.item.EnergyTooltip;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * 电瓶的物品形态：一节电瓶，最多带 1 M FE。
 *
 * <p>电量存在 {@code BLOCK_ENTITY_DATA} 里跟着物品走 —— 挖下来、从方块里取出来都靠它。
 * 悬停时用<b>能量条 + 数字</b>显示（{@link EnergyTooltip}），
 * 再补两行：红石受控输出的上限、以及"怎么取出另一节"的操作提示。
 */
public class AccumulatorItem extends BlockItem {

    public AccumulatorItem(Block block, Properties props) {
        super(block, props);
    }

    /** 读物品里携带的电量（没有则 0） */
    public static int readEnergy(ItemStack stack) {
        CustomData data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) {
            return 0;
        }
        return Math.max(0, Math.min(AccumulatorBlockEntity.CELL_CAPACITY,
                data.copyTag().getInt("Energy")));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        EnergyTooltip.append(tooltip, readEnergy(stack), AccumulatorBlockEntity.CELL_CAPACITY);
        // 红石受控输出：这是它除了"储能"之外唯一的行为，必须写进物品描述，
        // 否则玩家不会知道"接红石可以自动往外送电"。
        tooltip.add(Component.translatable("tooltip.create_photonics.redstone_output",
                        Component.literal(EnergyTooltip.format(PhotonicsConfig.ACCUMULATOR_OUTPUT_MAX.get()))
                                .withStyle(ChatFormatting.AQUA))
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_photonics.accumulator.stack")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}

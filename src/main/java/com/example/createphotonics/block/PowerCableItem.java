package com.example.createphotonics.block;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * 动力线的物品形态：在名称下方常驻一行"试验品"备注。
 *
 * <h2>为什么不做成 Shift 展开</h2>
 * 这是一条"尚未完成、仅供测试"的警告，折叠在 Shift 里容易被当成正式内容，
 * 所以不依赖按键，悬停即显示。文案全部走语言键，类里不写死任何文本。
 */
public class PowerCableItem extends BlockItem {

    public PowerCableItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.create_photonics.power_cable.wip").withStyle(ChatFormatting.GOLD));
    }
}

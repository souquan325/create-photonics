package com.example.createphotonics.block;

import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/**
 * YKK 电机的物品形态：<b>5 条使用教学 + 2 条注意事项</b>的 Shift 说明面板。
 *
 * <p>排版与"为什么不用 Registrate 的 TooltipModifier"全在父类 {@link MotorBlockItem}，
 * 这里只钉住自己的键前缀与行数 —— 小电机用同一个父类、换前缀与行数即可。
 */
public class YkkMotorBlockItem extends MotorBlockItem {

    public YkkMotorBlockItem(Block block, Item.Properties properties) {
        super(block, properties, "tooltip.create_photonics.ykk_motor.", 5, 2);
    }
}

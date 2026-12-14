package com.example.createphotonics.block;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.item.DescribedItem;
import com.example.createphotonics.item.EnergyTooltip;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * 刀片电池簇框架的物品形态：在 {@link DescribedItem.Block0} 的四段式说明之上，
 * 额外加一行<b>能量条 + 电量/容量</b>。
 *
 * <h2>为什么单独一个类</h2>
 * {@code DescribedItem.Block0} 是通用的"按住 Shift 才展开"排版，它不关心物品带多少电。
 * 而"电量"属于<b>一眼就该看到</b>的信息（挖下来再放回去会不会丢电，全靠它），
 * 所以这里覆盖 {@code appendHoverText}，先塞能量条，再让父类追加说明 ——
 * 顺序上电量在上、说明在下，且不依赖 Shift。
 *
 * <h2>容量从哪来</h2>
 * 框架的容量 = <b>片数 × 1 M</b>，片数存在物品自己的 {@code BLOCK_ENTITY_DATA.Modules} 里
 * （中键复制时写入，见 {@link BladeBatteryFrameBlock#pickedStack} 一类路径）。
 * 空框架没有片数 → 容量 0，条全空，这是符合事实的显示。
 */
public class BladeBatteryFrameItem extends DescribedItem.Block0 {

    public BladeBatteryFrameItem(Block block, Properties props, String prefix,
                                 int desc, int stat, int usage, int note) {
        super(block, props, prefix, desc, stat, usage, note);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        int modules = Math.min(BladeBatteryFrameBlockEntity.MAX_MODULES,
                EnergyTooltip.readTagInt(stack, "Modules"));
        int capacity = modules * BladeBatteryFrameBlockEntity.MODULE_CAPACITY;
        EnergyTooltip.append(tooltip, EnergyTooltip.readTagInt(stack, "Energy"), capacity);
        // 红石受控输出：这是框架除了"储能"之外唯一的行为，必须写进物品描述。
        // 与电瓶共用同一条文案（键名不带方块名），数值取各自配置，改配置后描述自动跟着变。
        tooltip.add(Component.translatable("tooltip.create_photonics.redstone_output",
                        Component.literal(EnergyTooltip.format(PhotonicsConfig.BLADE_OUTPUT_MAX.get()))
                                .withStyle(ChatFormatting.AQUA))
                .withStyle(ChatFormatting.GRAY));
        // 父类负责"按住 Shift 查看详情"与四段式说明
        super.appendHoverText(stack, context, tooltip, flag);
    }
}

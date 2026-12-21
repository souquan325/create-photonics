package com.example.createphotonics.block;

import com.simibubi.create.foundation.item.TooltipHelper;
import java.util.List;
import net.createmod.catnip.lang.FontHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * 电机类物品的说明面板：按住 Shift 展开使用教学。
 *
 * <h2>为什么不走 Registrate 的 TooltipModifier</h2>
 * Create 自己用 {@code .transform(TooltipModifier.mapNull(...))}，那是 Registrate 的钩子；
 * 本模组是裸 {@code DeferredRegister}，所以直接覆写 {@link BlockItem#appendHoverText}，
 * 并用 Create 的 {@link TooltipHelper} 保持同款排版（"按住 Shift"那行的按键图标、
 * 长行按 {@code MAX_WIDTH_PER_LINE} 折行）。
 *
 * <h2>键名规则</h2>
 * 由子类给一个以 {@code .} 结尾的前缀（如 {@code tooltip.create_photonics.small_motor.}），正文按
 * {@code <前缀>usage}、{@code <前缀>usage.1…N}、{@code <前缀>notes}、
 * {@code <前缀>notes.1…M}、{@code <前缀>no_recipe} 取。
 *
 * <p>文本全部走原版 {@code Component.translatable}，<b>不要</b>用
 * {@code CreateLang.translate} —— 它会无条件拼命名空间前缀，把 {@code create_photonics.*}
 * 变成 {@code create.create_photonics.*}，客户端不报错、直接显示原始键名。
 *
 * <p>本方法只在客户端被调用（工具提示是客户端渲染的）；即使如此，读 Shift 状态前
 * 仍用 {@code FMLEnvironment.dist.isClient()} 守卫，避免服务端意外走到这里时加载 {@link Screen}。
 */
public class MotorBlockItem extends BlockItem {

    private final String langPrefix;
    private final int usageLines;
    private final int noteLines;

    public MotorBlockItem(Block block, Item.Properties properties, String langPrefix,
                          int usageLines, int noteLines) {
        super(block, properties);
        this.langPrefix = langPrefix;
        this.usageLines = usageLines;
        this.noteLines = noteLines;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);

        if (!(FMLEnvironment.dist.isClient() && Screen.hasShiftDown())) {
            tooltip.add(TooltipHelper.holdShift(FontHelper.Palette.GRAY_AND_WHITE, false));
            return;
        }

        addSection(tooltip, langPrefix + "usage");
        for (int i = 1; i <= usageLines; i++) {
            addBullet(tooltip, langPrefix + "usage." + i);
        }

        addSection(tooltip, langPrefix + "notes");
        for (int i = 1; i <= noteLines; i++) {
            addBullet(tooltip, langPrefix + "notes." + i);
        }

        if (showNoRecipeHint()) {
            addBullet(tooltip, langPrefix + "no_recipe", ChatFormatting.DARK_GRAY);
        }
    }

    /** 是否在说明末行显示"暂未添加配方"；已有配方的形态覆写为 false（0.6.5 起模块化电机有配方了）。 */
    protected boolean showNoRecipeHint() {
        return true;
    }

    /** 小节标题：灰色，和 Create 自己的 tooltip 小节一致 */
    private static void addSection(List<Component> tooltip, String key) {
        tooltip.add(Component.translatable(key).withStyle(ChatFormatting.GRAY));
    }

    private static void addBullet(List<Component> tooltip, String key) {
        addBullet(tooltip, key, ChatFormatting.WHITE);
    }

    /**
     * 正文条目：用 Create 的 {@code cutTextComponent} 折行（中文短句基本不折，
     * 英文长句会按 {@code MAX_WIDTH_PER_LINE} 断开），高亮色决定重点部分。
     */
    private static void addBullet(List<Component> tooltip, String key, ChatFormatting highlight) {
        tooltip.addAll(TooltipHelper.cutTextComponent(
                Component.translatable(key),
                TooltipHelper.styleFromColor(ChatFormatting.GRAY),
                TooltipHelper.styleFromColor(highlight)));
    }
}

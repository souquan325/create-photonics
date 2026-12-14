package com.example.createphotonics.block;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * 群系系数探测器：右键采样一个位置，把「发电倍率是怎么算出来的」逐项报出来。
 *
 * <h2>它解决什么问题</h2>
 * 光伏板的输出是七个系数连乘（群系 / 海拔 / 天空光 / 日照 / 天气 / 遮挡 / 安装方式），
 * 玩家看到「发电量怎么这么低」时无从判断是哪一项拖后腿 —— 尤其群系系数，
 * 它只取决于出生群系的温度，看不见也摸不着。
 *
 * <h2>采样位置</h2>
 * <ul>
 *   <li>右键方块 → 采<b>点击面外侧那一格</b>，也就是板子将来会占据的位置</li>
 *   <li>右键空气 → 采<b>自己眼睛所在格</b></li>
 * </ul>
 * 两种都以「平放」为假设估算遮挡与安装系数；若想评估贴墙效果，把准星指向墙面即可。
 *
 * <h2>为什么发聊天栏而不是飘字</h2>
 * 报告有六七行，{@code displayClientMessage} 的 action bar 只显示一行且转瞬即逝。
 * 进聊天栏可以回看、可以复制给他人，也便于排查时留证。
 */
public class BiomeProbeItem extends Item {

    public BiomeProbeItem(Properties props) {
        super(props);
    }

    /** 右键方块：采点击面外侧那一格（板子的落点） */
    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos sample = ctx.getClickedPos().relative(ctx.getClickedFace());
        if (level.isClientSide()) {
            // 客户端只负责挥手/音效的即时反馈，报告由服务端发
            return InteractionResult.SUCCESS;
        }
        report(ctx.getPlayer(), level, sample, ctx.getClickedFace());
        return InteractionResult.SUCCESS;
    }

    /** 右键空气：采自己眼睛所在格 */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            return InteractionResultHolder.success(stack);
        }
        BlockPos sample = BlockPos.containing(player.getEyePosition());
        report(player, level, sample, Direction.UP);
        return InteractionResultHolder.success(stack);
    }

    // ---------------------------------------------------------------- 报告

    private static void report(Player player, Level level, BlockPos sample, Direction facing) {
        if (player == null) {
            return;
        }
        if (!level.isLoaded(sample)) {
            player.sendSystemMessage(line("chunk_unloaded", ChatFormatting.RED));
            return;
        }

        BiomeProbeReport r = BiomeProbeReport.measure(level, sample, facing);

        player.sendSystemMessage(header(sample));

        if (r.sunlessDimension()) {
            // 下界/末地：群系系数恒 0，后面那些系数算了也没意义，直接说明原因后返回
            player.sendSystemMessage(line("sunless", ChatFormatting.RED));
            return;
        }

        player.sendSystemMessage(biomeLine(r));
        player.sendSystemMessage(altitudeLine(r));
        player.sendSystemMessage(environmentLine(r));
        player.sendSystemMessage(combinedLine(r));
        for (SolarPanelType type : SolarPanelType.values()) {
            player.sendSystemMessage(outputLine(r, type));
        }
    }

    private static Component header(BlockPos pos) {
        return Component.translatable("item.create_photonics.biome_probe.report.header",
                        pos.getX(), pos.getY(), pos.getZ())
                .withStyle(ChatFormatting.GOLD);
    }

    /** 群系：id + 温度 + 系数 + 被什么参数夹住 */
    private static Component biomeLine(BiomeProbeReport r) {
        Component value = pct(r.biomeFactor());
        if (r.biomeCapped()) {
            value = value.copy().withStyle(ChatFormatting.AQUA)
                    .append(Component.translatable("item.create_photonics.biome_probe.capped")
                            .withStyle(ChatFormatting.DARK_GRAY));
        } else if (r.biomeZero()) {
            value = value.copy().withStyle(ChatFormatting.RED);
        } else {
            value = value.copy().withStyle(ChatFormatting.WHITE);
        }
        return Component.translatable("item.create_photonics.biome_probe.biome",
                        Component.literal(r.biomeId().toString()).withStyle(ChatFormatting.GRAY),
                        Component.literal(String.format("%.2f", r.baseTemperature()))
                                .withStyle(ChatFormatting.WHITE))
                .withStyle(ChatFormatting.YELLOW)
                .append(value);
    }

    /** 海拔：Y / 海平面 / 满值点，三项都给，玩家才能判断「该往高还是往低搬」 */
    private static Component altitudeLine(BiomeProbeReport r) {
        ChatFormatting color = r.y() >= r.fullPowerY() ? ChatFormatting.AQUA
                : (r.y() <= r.seaLevel() ? ChatFormatting.DARK_GRAY : ChatFormatting.WHITE);
        return Component.translatable("item.create_photonics.biome_probe.altitude",
                        Component.literal(String.valueOf(r.y())).withStyle(ChatFormatting.WHITE),
                        Component.literal(String.valueOf(r.seaLevel())).withStyle(ChatFormatting.GRAY),
                        Component.literal(String.valueOf(r.fullPowerY())).withStyle(ChatFormatting.GRAY))
                .withStyle(ChatFormatting.YELLOW)
                .append(pct(r.altitudeFactor()).copy().withStyle(color));
    }

    /** 环境四项：天空光 / 日照 / 天气 / 遮挡 */
    private static Component environmentLine(BiomeProbeReport r) {
        return Component.translatable("item.create_photonics.biome_probe.env",
                        pct(r.skyLight(), pick(r.skyLight(), 0.99F, 0.5F)),
                        pct(r.sunFactor(), pick(r.sunFactor(), 0.99F, 0.01F)),
                        pct(r.weatherFactor(), pick(r.weatherFactor(), 0.99F, 0.29F)),
                        pct(r.occlusionFactor(), pick(r.occlusionFactor(), 0.99F, 0.1F)))
                .withStyle(ChatFormatting.YELLOW);
    }

    private static Component combinedLine(BiomeProbeReport r) {
        ChatFormatting color = r.combined() >= 1.0F ? ChatFormatting.GREEN : ChatFormatting.GOLD;
        return Component.translatable("item.create_photonics.biome_probe.combined",
                        Component.literal(String.format("%.3f", r.combined())).withStyle(color))
                .withStyle(ChatFormatting.YELLOW);
    }

    private static Component outputLine(BiomeProbeReport r, SolarPanelType type) {
        int fe = r.outputFor(type);
        return Component.translatable("item.create_photonics.biome_probe.output",
                        Component.translatable(type.titleKey()).withStyle(ChatFormatting.GRAY),
                        Component.literal(String.valueOf(fe))
                                .withStyle(fe > 0 ? ChatFormatting.AQUA : ChatFormatting.DARK_GRAY))
                .withStyle(ChatFormatting.DARK_GRAY);
    }

    // ---------------------------------------------------------------- 工具

    /** 带颜色的「0.00」：Component 只能 withStyle(Style)，所以用 ChatFormatting 先转成 Style */
    private static Component pct(float v, ChatFormatting color) {
        return Component.literal(String.format("%.2f", v))
                .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(color));
    }

    /** 无指定颜色版本 */
    private static Component pct(float v) {
        return Component.literal(String.format("%.2f", v));
    }

    /** 满值显示青色、低值显示警示色，中间正常白色 —— 让玩家一眼看出哪项拖后腿 */
    private static ChatFormatting pick(float v, float good, float bad) {
        if (v >= good) {
            return ChatFormatting.AQUA;
        }
        return v <= bad ? ChatFormatting.RED : ChatFormatting.WHITE;
    }

    private static Component line(String key, ChatFormatting style) {
        return Component.translatable("item.create_photonics.biome_probe." + key).withStyle(style);
    }

    // ---------------------------------------------------------------- 物品提示

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("item.create_photonics.biome_probe.tip1")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.create_photonics.biome_probe.tip2")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}

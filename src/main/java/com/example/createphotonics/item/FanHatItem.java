package com.example.createphotonics.item;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.effect.ModEffects;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * 风扇鸭舌帽（普通款）：戴在头上，靠 5 号电池驱动风扇。
 *
 * <h2>状态机（全部在 {@link #inventoryTick} 里，服务端算）</h2>
 * <table border="1">
 *   <tr><th>条件</th><th>结果</th></tr>
 *   <tr><td>没戴在头上</td><td>撤掉本模组给的两个效果，冷气计数清零</td></tr>
 *   <tr><td>戴着 + 有电</td><td>每 5 tick 扣 {@code draw × 5} FE</td></tr>
 *   <tr><td>戴着 + 有电 + 热群系</td><td>续 {@code liangshuang}（40 tick，每 20 tick 刷新）</td></tr>
 *   <tr><td>戴着 + 冷群系</td><td>累计 {@code coldTicks}，够了给 {@code zhaoliang}；**不需要电**</td></tr>
 * </table>
 *
 * <h2>三个刻意的取舍</h2>
 * <ol>
 *   <li><b>冷却不给电就不给</b>（用户口径）。风扇不转就没有冷风。</li>
 *   <li><b>着凉不需要电</b>：冷是环境 + 这顶薄帽子造成的，不是风扇吹出来的。
 *       否则一顶没装电池的帽子在雪原上完全无害，反而更奇怪。</li>
 *   <li><b>不写任何 {@code Map<UUID, …>}</b>：冷气进度存在物品组件里
 *       （{@link FanHatState#coldTicks()}），玩家退出/死亡/换维度都不会有残留。</li>
 * </ol>
 *
 * <h2>为什么是 {@code inventoryTick} 而不是全局 tick 事件</h2>
 * 这是原版 {@code Item} 自带的钩子：只对"在玩家物品栏/装备槽里的物品"触发，
 * 不需要每 tick 遍历所有玩家或所有物品。里面再做 5 / 20 tick 分频，
 * 稳态开销 = 每 20 tick 一次群系基温读取。
 */
public class FanHatItem extends ArmorItem {

    /**
     * 凉爽的**单次持续时间：12 000 tick（10 分钟）**。
     *
     * <p>原来写 40 tick，结果 HUD 上的效果图标**一直闪** —— 原版在 duration ≤ 200 时会
     * 做"即将过期"的闪烁动画，而我们是每 20 tick 把剩余时间压回 40，所以永远处于闪烁区。
     * 拉长到 400 就离开闪烁阈值；条件一断（离开热群系/摘帽/没电）我们**主动 removeEffect**，
     * 所以"20 秒残留"不会发生。
     */
    private static final int COOL_LINGER_TICKS = 1_200;

    /** 光伏款：多了帽檐上两块光伏板，能在日照下给电池充电 */
    private final boolean solar;

    public FanHatItem(Holder<ArmorMaterial> material, Properties props, boolean solar) {
        super(material, ArmorItem.Type.HELMET, props);
        this.solar = solar;
    }

    // ---------------------------------------------------------------- 染色（只染帽体，扇叶不染）

    /** 未染色的顶点色（全白 = 原色） */
    public static final int NO_TINT = 0xFFFFFF;

    /** 读染色；返回 0xRRGGBB，未染色时为 {@link #NO_TINT} */
    public static int tintOf(ItemStack stack) {
        Integer rgb = stack.get(ModDataComponents.FAN_HAT_COLOR);
        if (rgb == null || rgb <= 0) {
            return NO_TINT;
        }
        return rgb & 0xFFFFFF;
    }

    /** 写染色；传 {@link #NO_TINT} 表示洗掉 */
    public static void setTint(ItemStack stack, int rgb) {
        int clamped = rgb & 0xFFFFFF;
        if (clamped == NO_TINT) {
            stack.remove(ModDataComponents.FAN_HAT_COLOR);
        } else {
            stack.set(ModDataComponents.FAN_HAT_COLOR, clamped);
        }
    }

    public boolean isSolar() {
        return this.solar;
    }

    // ---------------------------------------------------------------- tick

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        super.inventoryTick(stack, level, entity, slot, selected);
        if (level.isClientSide() || !(entity instanceof Player player)) {
            return;
        }

        boolean equipped = player.getItemBySlot(EquipmentSlot.HEAD) == stack;
        if (!equipped) {
            // ⚠ 背包里再放一顶帽子时**它也会 tick**。以前这里无条件 onUnequipped()，
            // 于是背包那顶每 tick 把 buff 撤掉、头上那顶每 20 tick 再加回来 ——
            // 效果反复触发、FOV 跟着抽搐（用户实测触发条件：头上一顶 + 背包里还有一顶）。
            // 只有"头上根本没有帽子"时才该收尾；背包里的帽子**什么都不做**。
            if (!(player.getItemBySlot(EquipmentSlot.HEAD).getItem() instanceof FanHatItem)
                    // 同理：帽子也可能戴在 Curios 头饰栏里，那比头盔槽更"没戴"
                    && !com.example.createphotonics.compat.CuriosCompat.isWornInCurios(player)) {
                onUnequipped(stack, player);
            }
            return;
        }

        tickWorn(stack, player, level);
    }

    /**
     * <b>已佩戴状态</b>下每 tick 的结算：耗电（每 5 tick）+ 冷热（每 20 tick）。
     *
     * <p>头盔槽（{@link #inventoryTick}）与 Curios 头饰栏（{@code compat.CuriosCompat}
     * 的 {@code curioTick}）共用这一份 —— 否则两条佩戴路径会出现两套耗电/冷热口径。
     * 调用方必须自己保证"确实戴着"，本方法不做佩戴判定。
     */
    public void tickWorn(ItemStack stack, Player player, Level level) {
        long time = level.getGameTime();
        if (time % 20L == 0L) {
            // 耗电按 20 tick 结算一次（速率完全不变：draw×20 与 draw×5 走四次等价）。
            // 为什么不是每 5 tick 写：fan_hat_state 是 networkSynchronized 的，
            // 每次 stack.set 都会让容器比对出差异 → 该槽位重发。4 次/秒 × 人数 是白送的带宽。
            // ⚠ 这条是 0.5.1 线修过的红线（43.2 R2）；0.5.3 重建时曾丢失，已回补（§49）。
            drain(stack, 20);
            temperatureTick(stack, player, level);
        }
    }

    /** 摘下来：立刻撤效果 + 冷气清零（不靠"等它自己过期"，玩家摘了就该马上不凉快） */
    public static void onUnequipped(ItemStack stack, Player player) {
        FanHatState st = FanHatState.of(stack);
        // 早退（0.6.4）：物品栏里没戴的帽子每 tick 都会被 inventoryTick 走到这里；
        // 既没有效果、也没有冷气进度时已经收尾过了，直接返回，不再做两次 removeEffect
        if (st.coldTicks() == 0 && !player.hasEffect(ModEffects.COOL) && !player.hasEffect(ModEffects.CHILL)) {
            return;
        }
        player.removeEffect(ModEffects.COOL);
        player.removeEffect(ModEffects.CHILL);
        if (st.coldTicks() != 0) {
            FanHatState.set(stack, st.withColdTicks(0));
        }
    }

    /**
     * 扣电：从物品里扣 {@code ticks} 个 tick 的电，返回**实际扣掉**的 FE。
     *
     * <p>tick 与 GameTest 共用这一份实现 —— 避免"测试里算一遍、游戏里又算一遍"。
     * 没电池 / 已空 / 配置耗电为 0 时返回 0，且不动组件。
     */
    public static int drain(ItemStack stack, int ticks) {
        FanHatState st = FanHatState.of(stack);
        if (!st.hasBattery() || st.energy() <= 0 || ticks <= 0) {
            return 0;
        }
        int want = PhotonicsConfig.FAN_HAT_DRAW.get() * ticks;
        int taken = Math.min(st.energy(), Math.max(0, want));
        if (taken > 0) {
            FanHatState.set(stack, st.withEnergy(st.energy() - taken));
        }
        return taken;
    }

    /** 每 20 tick：判冷热、给/撤效果 */
    private void temperatureTick(ItemStack stack, Player player, Level level) {
        FanHatState st = FanHatState.of(stack);

        boolean nether = level.dimension() == Level.NETHER;
        boolean end = level.dimension() == Level.END;
        float baseTemp = level.getBiome(player.blockPosition()).value().getBaseTemperature();

        // 冷热判定与探测器**同一口径**：热用 `biomeFactor`（0.8 = 平原），冷仍用基温。
        // 探测器一次采样把系数全算好了，充电也用同一份，不重复跑。
        com.example.createphotonics.block.BiomeProbeReport report =
                com.example.createphotonics.block.BiomeProbeReport.measure(level,
                        net.minecraft.core.BlockPos.containing(player.getEyePosition()),
                        net.minecraft.core.Direction.UP);
        boolean hot = nether || (!end
                && report.biomeFactor() >= PhotonicsConfig.FAN_HAT_COOL_FACTOR.get().floatValue());
        boolean cold = !nether && !end
                && baseTemp <= PhotonicsConfig.FAN_HAT_COLD_TEMP.get().floatValue();

        boolean powered = st.hasBattery() && st.energy() > 0;

        // 凉爽：必须有电。
        //
        // <b>只在"没有这个效果"时加一次</b>：以前每 20 tick 无条件 addEffect，
        // 结果 HUD 图标**每秒闪一下**（正是 20 tick 一次的重加在刷新的视觉）。
        // 现在给一个很长的时长，条件一断就主动 removeEffect —— 没有周期性重加，就不会闪。
        // **着凉优先**：已经着凉就不再叠凉爽（两者同时存在会让属性来回加减）
        boolean chilled = player.hasEffect(ModEffects.CHILL);
        if (hot && powered && !chilled) {
            // 只在"没有"或"快到期"时续一次：每 20 tick 无条件重加会让效果反复重建（表现为闪烁）
            MobEffectInstance cur = player.getEffect(ModEffects.COOL);
            if (cur == null || cur.getDuration() < 200) {
                // (效果, 时长, 等级, ambient, visible=粒子, showIcon=图标) —— 后两个都关
                player.addEffect(new MobEffectInstance(ModEffects.COOL, COOL_LINGER_TICKS, 0,
                        false, false, false));
            }
        }
        // **注意：这里不再主动 removeEffect(COOL)**。用户要求"离开热群系后再持续 1 分钟"，
        // 所以离开时什么都不做，让它按 COOL_LINGER_TICKS 自然到期。


        // 光伏款：日照充电（每 20 tick 结算一次）
        if (this.solar) {
            chargeFromSun(stack, player, level, report);
        }

        // 着凉：冷群系累计，不需要电。
        //
        // 注意 `st` 是方法开头读的：上面 `chargeFromSun` 可能刚写过组件（能量变了），
        // 这里必须**重新读**，否则会把刚充进去的电用旧值覆盖掉（真 bug，已修）。
        if (cold) {
            FanHatState cur = FanHatState.of(stack);
            int ticks = cur.coldTicks() + 20;
            FanHatState.set(stack, cur.withColdTicks(ticks));
            // 同样只在"没有"时加，避免每秒重加导致闪烁；时长用配置值，条件解除后自己到期
            if (ticks >= PhotonicsConfig.FAN_HAT_COLD_TICKS.get() && !player.hasEffect(ModEffects.CHILL)) {
                // 着凉优先：先撤凉爽，再上着凉
                player.removeEffect(ModEffects.COOL);
                player.addEffect(new MobEffectInstance(ModEffects.CHILL,
                        PhotonicsConfig.FAN_HAT_CHILL_DURATION.get(), 0, false, false, false));
            }
        } else {
            // **缓降而不是清零**：原来一离开冷群系就归零，玩家踩出雪原一步、走条河就白攒了 ——
            // 这是"着凉永远不触发"最可能的原因。现在按同样的速率往回退。
            FanHatState cur = FanHatState.of(stack);
            if (cur.coldTicks() > 0) {
                FanHatState.set(stack, cur.withColdTicks(cur.coldTicks() - 20));
            }
        }
    }

    /**
     * 光伏款日照充电：每 20 tick 结算一次。
     *
     * <p>系数直接复用 {@code BiomeProbeReport.measure(..., Direction.UP)} —— 它把
     * 群系 / 海拔 / 天空光 / 日照 / 天气 / 遮挡全部算好了。采样用 UP（"平放"），
     * 所以 `mountFactor` 恒为 1.0：帽子不是贴墙安装，不该吃那个 0.55 的惩罚。
     *
     * <p><b>必须先有电池</b>：光伏板给电池充电，而不是让帽子凭空放出电来 ——
     * 否则 tooltip 会同时显示"电池：空"和"风扇在转"，自相矛盾。
     */
    private static void chargeFromSun(ItemStack stack, Player player, Level level,
                                   com.example.createphotonics.block.BiomeProbeReport report) {
        int max = PhotonicsConfig.FAN_HAT_SOLAR_MAX.get();
        if (max <= 0) {
            return;
        }
        FanHatState st = FanHatState.of(stack);
        if (!st.hasBattery()) {
            return;
        }
        int cap = PhotonicsConfig.FAN_HAT_CAPACITY.get();
        if (st.energy() >= cap) {
            return;
        }
        if (report.sunlessDimension()) {
            return;                                  // 下界/末地不发电
        }
        int gain = Math.round(max * report.combined() * 20.0F);
        if (gain <= 0) {
            return;
        }
        FanHatState.set(stack, st.withEnergy(Math.min(cap, st.energy() + gain)));
    }
    // ---------------------------------------------------------------- tooltip

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        FanHatState st = FanHatState.of(stack);

        if (!st.hasBattery()) {
            tooltip.add(Component.translatable("tooltip.create_photonics.fan_hat.battery_empty")
                    .withStyle(ChatFormatting.GRAY));
        } else {
            EnergyTooltip.append(tooltip, st.energy(), PhotonicsConfig.FAN_HAT_CAPACITY.get());
            int draw = Math.max(1, PhotonicsConfig.FAN_HAT_DRAW.get());
            int seconds = (int) Math.ceil(st.energy() / (double) draw / 20.0);
            tooltip.add(Component.translatable("tooltip.create_photonics.fan_hat.runtime", seconds)
                    .withStyle(ChatFormatting.DARK_GRAY));
        }

        // 着凉进度：让玩家（和排查的人）能看见"到底攒了多少"
        if (st.coldTicks() > 0) {
            int need = Math.max(1, PhotonicsConfig.FAN_HAT_COLD_TICKS.get());
            tooltip.add(Component.translatable("tooltip.create_photonics.fan_hat.chill_progress",
                            st.coldTicks() / 20, need / 20)
                    .withStyle(ChatFormatting.AQUA));
        }

        tooltip.add(Component.translatable("tooltip.create_photonics.fan_hat.tip1")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_photonics.fan_hat.tip2")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}

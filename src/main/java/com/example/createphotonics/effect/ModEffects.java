package com.example.createphotonics.effect;

import com.example.createphotonics.PhotonicsMod;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * 风扇鸭舌帽的两个 BUFF。
 *
 * <h2>id 用拼音，是为了贴图</h2>
 * 效果图标按**注册名**去 {@code textures/mob_effect/<id>.png} 找，所以 id 直接叫
 * {@code liangshuang} / {@code zhaoliang}，素材文件名天然对得上，不用再维护一份映射。
 *
 * <h2>移速走属性、挖掘走事件，为什么不一样</h2>
 * <ul>
 *   <li><b>移速</b>：{@code MOVEMENT_SPEED} 是标准属性，用 {@link MobEffect#addAttributeModifier}
 *       最稳（原版的 speed/slowness 就是这么写的：{@code ADD_MULTIPLIED_TOTAL}）。</li>
 *   <li><b>挖掘</b>：{@code MINING_EFFICIENCY} 是**加绝对值**，而且
 *       {@code Player#getDigSpeed} 里只在 {@code 基础速度 > 1.0} 时才加它 ——
 *       空手挖时百分比加成会完全失效。所以挖掘速度走
 *       {@code PlayerEvent.BreakSpeed}（见 {@link #onBreakSpeed}），按倍率改。</li>
 * </ul>
 *
 * <h2>为什么属性加成写成字面量</h2>
 * {@code MobEffect} 的实例在**注册期**构造，那时 {@code ModConfigSpec} 还没加载完，
 * 读 {@code ConfigValue#get()} 会抛 "Cannot get config value before config is loaded"。
 * 所以移速这一档写死（+8% / −10%），能配的只有挖掘那一档（事件里读配置，运行时安全）。
 */
public final class ModEffects {

    /** 凉爽：略微提升移速与挖掘速度 */
    public static final float COOL_MOVE = 0.08F;
    /** 着凉：略微降低移速与挖掘速度（挖掘那半在 {@link #onBreakSpeed} 里读配置） */
    public static final float CHILL_MOVE = -0.10F;

    /**
     * 凉爽。{@code MobEffectCategory.BENEFICIAL} + 淡蓝底色（图标素材自己有颜色，
     * 这里的颜色只用于粒子/文字着色）。
     */
    public static final DeferredHolder<MobEffect, CoolEffect> COOL =
            PhotonicsMod.MOB_EFFECTS.register("liangshuang",
                    () -> new CoolEffect(MobEffectCategory.BENEFICIAL, 0x7FD8E8));

    /**
     * 着凉。
     *
     * <p>这个效果自己**每 20 tick 掷一次骰子**决定要不要放"吸鼻涕"——
     * 用原版 {@link MobEffect#applyEffectTick} 的调度，不是我们自己的 tick 轮询。
     */
    public static final DeferredHolder<MobEffect, ChillEffect> CHILL =
            PhotonicsMod.MOB_EFFECTS.register("zhaoliang",
                    () -> new ChillEffect(MobEffectCategory.HARMFUL, 0x9AA0A6));

    private ModEffects() {
    }

    /** 只为了让类初始化（= 上面的 register 执行）—— 必须在 MOB_EFFECTS.register(modBus) 之前调用 */
    public static void touch() {
        // 空方法体：调用本身就会触发静态初始化
    }

    // ---------------------------------------------------------------- 凉爽

    public static final class CoolEffect extends MobEffect {
        CoolEffect(MobEffectCategory category, int color) {
            super(category, color);
            this.addAttributeModifier(Attributes.MOVEMENT_SPEED,
                    ResourceLocation.fromNamespaceAndPath(PhotonicsMod.MOD_ID, "effect.liangshuang"),
                    COOL_MOVE, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        }
    }

    // ---------------------------------------------------------------- 着凉

    public static final class ChillEffect extends MobEffect {
        ChillEffect(MobEffectCategory category, int color) {
            super(category, color);
            this.addAttributeModifier(Attributes.MOVEMENT_SPEED,
                    ResourceLocation.fromNamespaceAndPath(PhotonicsMod.MOD_ID, "effect.zhaoliang"),
                    CHILL_MOVE, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        }

        /**
         * 每 20 tick 才跑一次（原版效果 tick 的节流接口），在里面掷一次概率。
         *
         * <p>只在服务端放音效：{@code playSound} 由服务端广播，客户端再放一次会双响。
         */
        @Override
        public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) {
            return duration % 20 == 0;
        }

        @Override
        public boolean applyEffectTick(LivingEntity entity, int amplifier) {
            if (entity.level().isClientSide()) {
                return true;
            }
            if (!(entity instanceof Player)) {
                return true;
            }
            float chance = com.example.createphotonics.PhotonicsConfig.FAN_HAT_SNIFFLE_CHANCE.get().floatValue();
            if (entity.getRandom().nextFloat() < chance) {
                entity.level().playSound(null, entity.blockPosition(),
                        PhotonicsMod.HAT_SNIFFLE.get(), net.minecraft.sounds.SoundSource.PLAYERS,
                        0.8F, 0.9F + entity.getRandom().nextFloat() * 0.2F);
            }
            return true;
        }
    }

    // ---------------------------------------------------------------- 挖掘速度

    /**
     * 挖掘速度：按倍率改 {@code PlayerEvent.BreakSpeed}。
     *
     * <p>凉爽/着凉都走这里；两个效果同时存在时相乘（实际不会，帽子一次只给一个）。
     */
    public static void onBreakSpeed(net.neoforged.neoforge.event.entity.player.PlayerEvent.BreakSpeed event) {
        Player player = event.getEntity();
        float mul = 1.0F;
        boolean changed = false;
        if (player.hasEffect(COOL)) {
            mul *= 1.0F + com.example.createphotonics.PhotonicsConfig.FAN_HAT_COOL_MINE.get().floatValue();
            changed = true;
        }
        if (player.hasEffect(CHILL)) {
            mul *= 1.0F + com.example.createphotonics.PhotonicsConfig.FAN_HAT_CHILL_MINE.get().floatValue();
            changed = true;
        }
        if (changed) {
            event.setNewSpeed(event.getNewSpeed() * mul);
        }
    }

    /** 供别处判断"这个声音事件是否已注册"用的占位（避免 unused import 警告） */
    static Holder<SoundEvent> sniffle() {
        return PhotonicsMod.HAT_SNIFFLE;
    }
}

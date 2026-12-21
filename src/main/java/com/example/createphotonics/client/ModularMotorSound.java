package com.example.createphotonics.client;

import com.example.createphotonics.PhotonicsMod;
import com.example.createphotonics.block.ModularMotorBlockEntity;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * 模块化电机的机器音编排：**启动音放完后接循环音**，停转/拆除即停。
 *
 * <p>与 {@link SmallMotorSound} 同一套时序、**套用小电机的音频素材**
 * （{@code small_motor_start.ogg} 10.75 s / {@code small_motor_loop.ogg}）。
 * （2026-12-16 用户确认：模块化电机用不单独做素材，套用小电机的音效。）
 *
 * <p>**只在控制器那一段播音**：串联是一整台机器，逐段播会变成 N 倍音量；
 * 控制器换了（断开/合并）时，旧的实例在 tick 里听到"自己不是控制器"会自动停掉并摘表。
 */
public final class ModularMotorSound {

    /** 启动音时长（秒）—— 与小电机同一素材（{@link SmallMotorSound} 的 10.75 s） */
    private static final float START_SECONDS = 10.75F;
    private static final int START_TICKS = Math.round(START_SECONDS * 20.0F);
    /** 交接淡入长度（tick） */
    private static final int CROSSFADE_TICKS = 6;

    private static final Map<Level, Map<BlockPos, Active>> ACTIVE = new HashMap<>();

    private ModularMotorSound() {
    }

    private static final class Active {
        ModularMotorSoundInstance start;
        ModularMotorSoundInstance loop;
        int ticks;
    }

    /** 每个客户端 tick 由方块实体调用 */
    public static void tick(ModularMotorBlockEntity motor) {
        Level level = motor.getLevel();
        if (level == null) {
            return;
        }
        BlockPos pos = motor.getBlockPos();
        Map<BlockPos, Active> map = ACTIVE.computeIfAbsent(level, l -> new HashMap<>());
        Active active = map.get(pos);

        if (!motor.isController() || motor.displaySpeed() <= 0 || motor.isRemoved()) {
            if (active != null) {
                stopAll(active);
                map.remove(pos);
                if (map.isEmpty()) {
                    ACTIVE.remove(level);
                }
            }
            return;
        }

        if (active == null) {
            active = new Active();
            active.start = new ModularMotorSoundInstance(level, pos, motor,
                    PhotonicsMod.SMALL_MOTOR_START.get(), false);
            Minecraft.getInstance().getSoundManager().play(active.start);
            map.put(pos, active);
        }
        active.ticks++;

        int loopAt = Math.max(0, START_TICKS - CROSSFADE_TICKS);
        if (active.loop == null && active.ticks >= loopAt) {
            active.loop = new ModularMotorSoundInstance(level, pos, motor,
                    PhotonicsMod.SMALL_MOTOR_LOOP.get(), true);
            active.loop.setGain(0.0F);
            Minecraft.getInstance().getSoundManager().play(active.loop);
        }
        if (active.loop != null) {
            float u = Math.min(1.0F, (active.ticks - loopAt) / (float) CROSSFADE_TICKS);
            active.loop.setGain(u);
            if (active.start != null) {
                active.start.setGain(1.0F - u);
                if (u >= 1.0F && !active.start.isStopped()) {
                    active.start.halt();
                }
            }
        }
    }

    /** 单个方块被移除时由音效实例回调：只摘自己 */
    public static void forget(Level level, BlockPos pos) {
        Map<BlockPos, Active> map = ACTIVE.get(level);
        if (map == null) {
            return;
        }
        Active active = map.remove(pos);
        if (active != null) {
            stopAll(active);
        }
        if (map.isEmpty()) {
            ACTIVE.remove(level);
        }
    }

    /** 退出世界 / Level 卸载：全清并停掉所有音效（可重复调用） */
    public static void clear() {
        for (Map<BlockPos, Active> map : ACTIVE.values()) {
            for (Active active : map.values()) {
                stopAll(active);
            }
        }
        ACTIVE.clear();
    }

    private static void stopAll(Active active) {
        if (active.start != null && !active.start.isStopped()) {
            active.start.halt();
        }
        if (active.loop != null && !active.loop.isStopped()) {
            active.loop.halt();
        }
    }
}

package com.example.createphotonics.client;

import com.example.createphotonics.PhotonicsMod;
import com.example.createphotonics.block.YkkMotorBlockEntity;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * YKK 电机的机器音编排：**启动音放完后接循环音**，停转/拆除即停。
 *
 * <h2>时序</h2>
 * <pre>
 *   转速 0→&gt;0 ：播 start（约 23.9 s，一次性）
 *   结束前 300 ms：开始淡入 loop（loop 立刻以 volume 0 起播，再爬满）
 *   start 结束  ：停掉 start，只留 loop（looping=true）
 *   转速回到 0 ：两个都停，清状态
 * </pre>
 *
 * <h2>为什么交接要做 300 ms 的软件淡入，而不是靠"正好接上"</h2>
 * 客户端 tick 是 50 ms 粒度，流式音频的播放进度也不可能和 tick 严格对齐 ——
 * 直接"到点换一个实例"会留下几十毫秒的空洞或重叠。而两个文件在切点处
 * 本来就是**同一信号的相邻样本**，所以哪怕重叠一小段也是同相位叠加（不会打架），
 * 用 300 ms 淡入把这个不确定量吸收掉，听感上就完全没有缝。
 *
 * <h2>状态放在哪</h2>
 * 按 {@code Level → BlockPos} 记在静态表里（客户端单例，服务端不加载本类）。
 * <p><b>不能</b>用 {@code WeakHashMap<Level, …>}：value 经
 * {@code Active → SoundInstance → motor → level} 反向强引用 key，条目永远不会被
 * 弱引用回收。所以用普通 {@code HashMap}，由 {@link #forget}（方块被移除 / 区块卸载）
 * 与 {@link #clear}（退出世界 / Level 卸载）显式清理。
 */
public final class YkkMotorSound {

    /** 启动音时长（秒）—— 由 tools/split_ykk_sfx.py 生成时确定，改素材要同步改这里 */
    private static final float START_SECONDS = 23.912F;
    private static final int START_TICKS = Math.round(START_SECONDS * 20.0F);
    /** 交接淡入长度（tick） */
    private static final int CROSSFADE_TICKS = 6;

    /** 按 Level 分组：裸 BlockPos 会让 Sable 子世界 / 异维度同坐标串音 */
    private static final Map<Level, Map<BlockPos, Active>> ACTIVE = new HashMap<>();

    private YkkMotorSound() {
    }

    private static final class Active {
        YkkMotorSoundInstance start;
        YkkMotorSoundInstance loop;
        int ticks;
    }

    /** 每个客户端 tick 由方块实体调用 */
    public static void tick(YkkMotorBlockEntity motor) {
        Level level = motor.getLevel();
        if (level == null) {
            return;   // 卸载中的 BE：本 tick 不再建档
        }
        BlockPos pos = motor.getBlockPos();
        Map<BlockPos, Active> map = ACTIVE.computeIfAbsent(level, l -> new HashMap<>());
        Active active = map.get(pos);

        if (motor.displaySpeed() <= 0 || motor.isRemoved()) {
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
            active.start = new YkkMotorSoundInstance(level, pos, motor,
                    PhotonicsMod.YKK_MOTOR_START.get(), false);
            Minecraft.getInstance().getSoundManager().play(active.start);
            map.put(pos, active);
        }
        active.ticks++;

        int loopAt = START_TICKS - CROSSFADE_TICKS;
        if (active.loop == null && active.ticks >= loopAt) {
            active.loop = new YkkMotorSoundInstance(level, pos, motor,
                    PhotonicsMod.YKK_MOTOR_LOOP.get(), true);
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

    /**
     * 单个方块被移除时由音效实例回调：只摘自己，不动同 Level 其它电机。
     *
     * <p>区块卸载后 BE 不再 tick，{@link #tick} 永远走不到清理分支；
     * 而 {@code AbstractTickableSoundInstance} 仍由 SoundManager 驱动，
     * 所以由实例的 {@code tick()} 调到这里是唯一可靠的回收点。
     */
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

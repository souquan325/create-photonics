package com.example.createphotonics.client;

import com.example.createphotonics.block.SmallMotorBlockEntity;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;

/**
 * 小电机的机器音（启动 / 循环两个实例）。
 *
 * <h2>为什么跟着方块实体走，而不是"放下时播一次"</h2>
 * 机器音必须<b>随机器状态停止</b>：转速归零、方块被拆、区块卸载都要立刻静音。
 * 所以每个客户端 tick 由方块实体驱动（{@link SmallMotorSound#tick}），
 * 而这里只负责"活着的时候跟住位置与音量、该停就停"。
 *
 * <h2>音高随转速</h2>
 * 只做小幅映射（0.95→1.05）：这是<b>录音素材</b>，大范围变调会听成另一台机器；
 * 小幅跟随能让"刚起步/满载"有可闻但自然的区别。
 */
public class SmallMotorSoundInstance extends AbstractTickableSoundInstance {

    /** 满速时相对基准音高的上限，空载下限 */
    private static final float PITCH_MIN = 0.95F;
    private static final float PITCH_MAX = 1.05F;
    /** 基准音量（还会再乘玩家的音效音量设置，并被距离衰减） */
    public static final float BASE_VOLUME = 0.55F;

    private final SmallMotorBlockEntity motor;
    /** 缓存坐标与 Level：BE 被移除后 getLevel() 会变 null，清理时需要它们 */
    private final Level level;
    private final BlockPos pos;
    /** 期望音量（交叠期由外部按 0→1 爬升；最终再乘 {@link #BASE_VOLUME}） */
    private float gain = 1.0F;

    public SmallMotorSoundInstance(Level level, BlockPos pos, SmallMotorBlockEntity motor,
                                 SoundEvent event, boolean looping) {
        super(event, SoundSource.BLOCKS, RandomSource.create());
        this.level = level;
        this.pos = pos;
        this.motor = motor;
        this.looping = looping;
        this.attenuation = SoundInstance.Attenuation.LINEAR;
        this.volume = BASE_VOLUME;
        this.pitch = 1.0F;
        follow();
    }

    /** 外部停止入口：父类的 {@code stop()} 是 protected，跨类只能通过这个方法 */
    public void halt() {
        stop();
    }

    /** 交叠淡入用：0 = 静音，1 = 正常 */
    public void setGain(float value) {
        this.gain = Math.max(0.0F, Math.min(1.0F, value));
    }

    private void follow() {
        this.x = pos.getX() + 0.5;
        this.y = pos.getY() + 0.8;
        this.z = pos.getZ() + 0.5;
    }

    @Override
    public void tick() {
        if (motor.isRemoved() || motor.getLevel() == null) {
            stop();
            SmallMotorSound.forget(level, pos);   // 区块卸载时静态表里这一条要摘掉
            return;
        }
        // 停转就静音：启动音与循环音都受这条管
        if (motor.displaySpeed() <= 0) {
            stop();
            return;
        }
        follow();
        float t = Math.min(1.0F, Math.abs(motor.getGeneratedSpeed()) / SmallMotorBlockEntity.MAX_SPEED);
        this.pitch = PITCH_MIN + (PITCH_MAX - PITCH_MIN) * t;
        // 音量随转速线性：慢转就轻，满转才到基准音量（需求：与转速成正比）
        this.volume = BASE_VOLUME * gain * t;
    }
}

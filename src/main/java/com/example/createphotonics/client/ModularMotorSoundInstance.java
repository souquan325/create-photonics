package com.example.createphotonics.client;

import com.example.createphotonics.block.ModularMotorBlockEntity;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;

/**
 * 模块化电机的机器音（启动 / 循环两个实例）。
 * 结构与 {@link YkkMotorSoundInstance} 相同：跟着方块实体走、停转/拆除即停、
 * 音高与音量随转速小幅变化（录音素材，不做大范围变调）。
 */
public class ModularMotorSoundInstance extends AbstractTickableSoundInstance {

    private static final float PITCH_MIN = 0.95F;
    private static final float PITCH_MAX = 1.05F;
    public static final float BASE_VOLUME = 0.55F;

    private final ModularMotorBlockEntity motor;
    private final Level level;
    private final BlockPos pos;
    private float gain = 1.0F;

    public ModularMotorSoundInstance(Level level, BlockPos pos, ModularMotorBlockEntity motor,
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
        if (motor.isRemoved() || motor.getLevel() == null || !motor.isController()) {
            stop();
            ModularMotorSound.forget(level, pos);
            return;
        }
        if (motor.displaySpeed() <= 0) {
            stop();
            return;
        }
        follow();
        float t = Math.min(1.0F, Math.abs(motor.getGeneratedSpeed()) / ModularMotorBlockEntity.MAX_SPEED);
        this.pitch = PITCH_MIN + (PITCH_MAX - PITCH_MIN) * t;
        this.volume = BASE_VOLUME * gain * t;
    }
}

package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * YKK 电机的方块实体：一台用 FE 换旋转动力的发电机。
 *
 * <p>行为全部在 {@link AbstractMotorBlockEntity} 里（转速面板、自由/固定模式、护目镜、存档、
 * 能量接口），这里只给三个参数和音效 —— 第二台机器（{@link SmallMotorBlockEntity}）用的是
 * 同一份逻辑，只是数值减半。
 *
 * <h2>三个参数（需求给定）</h2>
 * <ul>
 *   <li><b>输出应力 = 转速 × 256</b>：{@link #STRESS_PER_RPM}。1 RPM → 256 SU、
 *       256 RPM → 65536 SU（{@link #MAX_STRESS_OUTPUT}）。</li>
 *   <li><b>转速上限 256 RPM</b>：{@link #MAX_SPEED}，与 Create 创意马达一致。</li>
 *   <li><b>耗电</b>：{@code max(32, ⌈转速 × 7.5⌉)}，即 256 RPM 恰好 1920 FE/t、
 *       1 RPM 恰好 32 FE/t。</li>
 * </ul>
 *
 * <p>应力容量为什么是"每 RPM 的速率"、为什么覆写 {@code calculateAddedStressCapacity()}
 * 必须补 {@code lastCapacityProvided}，见基类文档（都是踩过的坑）。
 */
public class YkkMotorBlockEntity extends AbstractMotorBlockEntity {

    /** 每 1 RPM 提供的应力（SU/RPM）。Create 会再乘当前转速。 */
    public static final float STRESS_PER_RPM = 256.0F;
    /** 满速时的实际输出应力（SU）= 256 × 256；只作文档与校验用，不参与计算 */
    public static final float MAX_STRESS_OUTPUT = MAX_SPEED * STRESS_PER_RPM;
    /** 每 RPM 每 tick 的耗电：1920 / 256 = 7.5 FE */
    public static final float FE_PER_RPM_TICK = 7.5F;
    /** 只要在转，至少耗这么多（需求：转速 1 时耗电不小于 32 FE/t） */
    public static final int MIN_FE_PER_TICK = 32;
    /** 内部缓冲：满速 10 秒的量。够吸收一两次供能抖动，又不至于变成"大电池" */
    public static final int ENERGY_BUFFER = 19_200;
    /** 单 tick 计入的输入功率上限（FE/t）= 满速耗电 × 2 */
    public static final int INFLOW_CAP = (int) (MAX_SPEED * FE_PER_RPM_TICK * 2);

    public YkkMotorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.YKK_MOTOR_BE.get(), pos, state);
    }

    @Override
    public float stressPerRpm() {
        return STRESS_PER_RPM;
    }

    @Override
    public float fePerRpmTick() {
        return FE_PER_RPM_TICK;
    }

    @Override
    public int minFePerTick() {
        return MIN_FE_PER_TICK;
    }

    @Override
    public int energyBuffer() {
        return ENERGY_BUFFER;
    }

    @Override
    public String langPrefix() {
        return "create_photonics.ykk_motor.";
    }

    @Override
    protected void onClientTick() {
        // 机器音（启动 + 循环）只在客户端编排；服务端不加载那个类
        com.example.createphotonics.client.YkkMotorSound.tick(this);
    }

    /** 转速 → 每 tick 耗电（{@code cost(1) = 32}、{@code cost(256) = 1920}） */
    public static int costFor(int rpm) {
        return costFor(rpm, FE_PER_RPM_TICK, MIN_FE_PER_TICK);
    }
}

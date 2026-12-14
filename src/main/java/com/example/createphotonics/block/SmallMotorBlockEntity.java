package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 小电机的方块实体：YKK 电机的<b>一半大小、一半输出</b>版本。
 *
 * <p>行为（转速面板、自由/固定模式、护目镜、存档、能量接口）与 YKK 完全一致，
 * 全部来自 {@link AbstractMotorBlockEntity}。这里只有"参数减半"这一件事 ——
 * 也正是需求里"UI 渲染属性与 YKK 电机相同，只有最大应力与耗电量是 1/2"的落点：
 * <b>不复制任何逻辑，只改三个常量</b>。
 *
 * <table>
 *   <caption>与 YKK 的对照</caption>
 *   <tr><th></th><th>YKK</th><th>小电机</th></tr>
 *   <tr><td>每 RPM 应力</td><td>256 SU/RPM</td><td>128 SU/RPM</td></tr>
 *   <tr><td>满速输出（256 RPM）</td><td>65536 SU</td><td>32768 SU</td></tr>
 *   <tr><td>耗电（1 RPM / 256 RPM）</td><td>32 / 1920 FE/t</td><td>16 / 960 FE/t</td></tr>
 *   <tr><td>缓冲</td><td>19200 FE</td><td>9600 FE</td></tr>
 * </table>
 *
 * <p>耗电速率取 {@code 3.75 FE/RPM/t}（= 7.5 / 2），下限取 16（= 32 / 2），
 * 于是两个端点都精确是 YKK 的一半：{@code cost(1) = 16}、{@code cost(256) = 960}。
 */
public class SmallMotorBlockEntity extends AbstractMotorBlockEntity {

    /** 每 1 RPM 提供的应力（SU/RPM）= YKK 的一半 */
    public static final float STRESS_PER_RPM = 128.0F;
    /** 满速时的实际输出应力（SU）= 256 × 128 = 32768 */
    public static final float MAX_STRESS_OUTPUT = MAX_SPEED * STRESS_PER_RPM;
    /** 每 RPM 每 tick 的耗电 = 7.5 / 2 */
    public static final float FE_PER_RPM_TICK = 3.75F;
    /** 在转时的耗电下限 = 32 / 2 */
    public static final int MIN_FE_PER_TICK = 16;
    /** 内部缓冲 = 19200 / 2（同样是满速 10 秒） */
    public static final int ENERGY_BUFFER = 9_600;
    /** 单 tick 计入的输入功率上限（FE/t）= 满速耗电 × 2 */
    public static final int INFLOW_CAP = (int) (MAX_SPEED * FE_PER_RPM_TICK * 2);

    public SmallMotorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.SMALL_MOTOR_BE.get(), pos, state);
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
        return "create_photonics.small_motor.";
    }

    /** 转速 → 每 tick 耗电（{@code cost(1) = 16}、{@code cost(256) = 960}，正好是 YKK 的一半） */
    public static int costFor(int rpm) {
        return costFor(rpm, FE_PER_RPM_TICK, MIN_FE_PER_TICK);
    }

    @Override
    protected void onClientTick() {
        // 机器音（启动 + 循环）只在客户端编排；服务端不加载那个类
        com.example.createphotonics.client.SmallMotorSound.tick(this);
    }
}

package com.example.createphotonics.block;

import com.simibubi.create.api.stress.BlockStressValues;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

/**
 * 把两台电机的<b>应力容量速率</b>注册进 Create 的官方表。
 *
 * <h2>这里登记的是"每 RPM"的数，不是满速的数</h2>
 * Create 6 的容量是速率语义：表里（以及方块实体交出的）是 SU/RPM，
 * {@code KineticNetwork#getActualCapacityOf} 与护目镜都会再乘一次当前转速。
 * 所以这里登记 {@link YkkMotorBlockEntity#STRESS_PER_RPM}（256）与
 * {@link SmallMotorBlockEntity#STRESS_PER_RPM}（128），
 * 满速实际输出分别是 65536 与 32768。
 *
 * <p>登记成满速值会让实际输出变成 1677 万 / 838 万 —— 0.3.6 第一版踩的就是这个。
 *
 * <h2>为什么 BE 还覆写了一份</h2>
 * {@code KineticBlockEntity#calculateAddedStressCapacity()} 的默认实现就是查这张表，
 * 结果等价；覆写只是让"速率语义"在 BE 里显式可见，且与表引用同一个常量、不会漂。
 *
 * <p>时序：必须在方块注册完成之后（{@code DeferredHolder#get()} 才有效），
 * 所以放在 {@code FMLCommonSetupEvent} 的 {@code enqueueWork} 里。
 */
@EventBusSubscriber(modid = "create_photonics")
public final class MotorSetup {

    private MotorSetup() {
    }

    @SubscribeEvent
    static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            BlockStressValues.CAPACITIES.register(
                    ModBlocks.YKK_MOTOR.get(),
                    () -> (double) YkkMotorBlockEntity.STRESS_PER_RPM);
            BlockStressValues.CAPACITIES.register(
                    ModBlocks.SMALL_MOTOR.get(),
                    () -> (double) SmallMotorBlockEntity.STRESS_PER_RPM);
            // 模块化电机：表里登记基础速率（24 SU/RPM）；实际容量由 BE 按串联段数/动力模块动态覆写
            BlockStressValues.CAPACITIES.register(
                    ModBlocks.MODULAR_MOTOR.get(),
                    () -> (double) ModularMotorBlockEntity.BASE_STRESS_PER_RPM);
        });
    }
}

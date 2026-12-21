package com.example.createphotonics.client;

import com.example.createphotonics.block.ModBlocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;

/**
 * 模块化电机的客户端装配：渲染器 + 4 块独立模型登记 + 重载后复位缓存。
 */
@EventBusSubscriber(modid = "create_photonics", value = Dist.CLIENT)
public final class ModularMotorClient {

    private ModularMotorClient() {
    }

    @SubscribeEvent
    static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlocks.MODULAR_MOTOR_BE.get(), ModularMotorRenderer::new);
    }

    @SubscribeEvent
    static void registerAdditionalModels(ModelEvent.RegisterAdditional event) {
        event.register(ModularMotorModels.SHAFT);
        event.register(ModularMotorModels.POWER);
        event.register(ModularMotorModels.CAPACITY_1);
        event.register(ModularMotorModels.CAPACITY_2);
        event.register(ModularMotorModels.END_NORTH);
        event.register(ModularMotorModels.END_SOUTH);
    }

    @SubscribeEvent
    static void onBakingCompleted(ModelEvent.BakingCompleted event) {
        ModularMotorModels.invalidate();
    }
}

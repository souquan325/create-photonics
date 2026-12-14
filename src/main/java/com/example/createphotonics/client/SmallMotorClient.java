package com.example.createphotonics.client;

import com.example.createphotonics.block.ModBlocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;

/**
 * 小电机的客户端装配：渲染器 + 独立模型登记 + 重载后复位缓存。
 *
 * <p>与 {@code YkkMotorClient} 分开而不是合到一个类里：两个方块的客户端资源各自独立，
 * 将来只换其中一台的模型/渲染器时不需要动另一台的注册。
 */
@EventBusSubscriber(modid = "create_photonics", value = Dist.CLIENT)
public final class SmallMotorClient {

    private SmallMotorClient() {
    }

    @SubscribeEvent
    static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlocks.SMALL_MOTOR_BE.get(), SmallMotorRenderer::new);
    }

    /** 独立 OBJ 不挂 blockstate，必须显式登记才会被烘焙 */
    @SubscribeEvent
    static void registerAdditionalModels(ModelEvent.RegisterAdditional event) {
        event.register(SmallMotorModels.BODY);
        event.register(SmallMotorModels.SHAFT);
    }

    /** 资源重载后烘焙产物换对象，缓存必须复位 */
    @SubscribeEvent
    static void onBakingCompleted(ModelEvent.BakingCompleted event) {
        SmallMotorModels.invalidate();
    }
}

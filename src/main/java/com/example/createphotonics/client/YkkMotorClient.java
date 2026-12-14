package com.example.createphotonics.client;

import com.example.createphotonics.block.ModBlocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;

/**
 * YKK 电机的客户端装配：渲染器 + 独立模型登记 + 重载后复位缓存。
 *
 * <p>全部集中在这里，主类保持"只做通用逻辑"，也避免专用服务器加载到客户端类。
 */
@EventBusSubscriber(modid = "create_photonics", value = Dist.CLIENT)
public final class YkkMotorClient {

    private YkkMotorClient() {
    }

    @SubscribeEvent
    static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlocks.YKK_MOTOR_BE.get(), YkkMotorRenderer::new);
    }

    /**
     * 把两块独立 OBJ 登记为"额外烘焙模型"。
     *
     * <p>不加这一步，{@code ModelManager#getModel} 永远拿不到它们 ——
     * 它们没有挂在任何 blockstate 上，不会被自动烘焙。
     */
    @SubscribeEvent
    static void registerAdditionalModels(ModelEvent.RegisterAdditional event) {
        event.register(YkkMotorModels.BODY);
        event.register(YkkMotorModels.SHAFT);
    }

    /** 资源重载后烘焙产物换对象，缓存必须复位 */
    @SubscribeEvent
    static void onBakingCompleted(ModelEvent.BakingCompleted event) {
        YkkMotorModels.invalidate();
    }
}

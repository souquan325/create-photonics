package com.example.createphotonics.client;

import com.example.createphotonics.PhotonicsMod;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * 客户端专用入口。
 *
 * <h2>为什么单独一个 {@code @Mod(dist = CLIENT)}</h2>
 * 光伏板的放置预览只在客户端存在意义，它的实现直接 {@code import} 了
 * {@code Minecraft} / {@code RenderType} 这类专用服务器上没有的类。
 * 把这个入口声明成 {@code dist = Dist.CLIENT}，NeoForge 在专用服务器上就根本不会加载它，
 * 从结构上避免「服务端误加载客户端类」的 {@code NoClassDefFoundError}。
 *
 * <h2>为什么显式 {@code NeoForge.EVENT_BUS.addListener}</h2>
 * {@code RenderLevelStageEvent} 属于游戏总线。这里直接注册而不是用
 * {@code @EventBusSubscriber(bus = ...)} —— 那个注解的 {@code bus()} 成员在 1.21.1
 * 已被标记为待删除，继续使用会持续产生过时警告；显式注册语义也更明确。
 */
@Mod(value = PhotonicsMod.MOD_ID, dist = Dist.CLIENT)
public final class PhotonicsClient {

    public PhotonicsClient(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(PanelPlacementPreview::onRenderLevelStage);
        // 退出世界 / 维度卸载时清掉 YKK 电机音效的静态状态，
        // 否则 ACTIVE → SoundInstance → motor → Level 会钉住旧 ClientLevel。
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> YkkMotorSound.clear());
        NeoForge.EVENT_BUS.addListener(
                (ClientPlayerNetworkEvent.LoggingOut event) -> YkkMotorSound.clear());
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> SmallMotorSound.clear());
        NeoForge.EVENT_BUS.addListener(
                (ClientPlayerNetworkEvent.LoggingOut event) -> SmallMotorSound.clear());
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> ModularMotorSound.clear());
        NeoForge.EVENT_BUS.addListener(
                (ClientPlayerNetworkEvent.LoggingOut event) -> ModularMotorSound.clear());
    }
}

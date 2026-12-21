package com.example.createphotonics.client;

import com.example.createphotonics.block.ModularMotorBehaviour;
import com.example.createphotonics.block.ModularMotorBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsScreen;
import net.createmod.catnip.gui.ScreenOpener;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 打开模块化电机的 3 行面板（模式 / 转速 / 转向）—— 与 {@link MotorSpeedScreen} 同一套时序：
 * 右键按下时只登记，等 use 键松开再开屏（理由见 MotorSpeedScreen 的类注释）。
 */
@EventBusSubscriber(modid = "create_photonics", value = Dist.CLIENT)
public final class ModularMotorSpeedScreen {

    private static final int ARM_TIMEOUT = 200;

    private static BlockPos armedPos;
    private static BlockHitResult armedHit;
    private static int armedTicks;

    private ModularMotorSpeedScreen() {
    }

    /** 右键按下时登记（此时 use 键还按着），真正开屏等松手 */
    public static void arm(BlockPos pos, BlockHitResult hit) {
        armedPos = pos;
        armedHit = hit;
        armedTicks = 0;
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        if (armedPos == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || ++armedTicks > ARM_TIMEOUT) {
            disarm();
            return;
        }
        if (mc.options.keyUse.isDown()) {
            return;
        }
        BlockPos pos = armedPos;
        BlockHitResult hit = armedHit;
        disarm();
        if (mc.level.getBlockEntity(pos) instanceof ModularMotorBlockEntity motor) {
            open(motor, pos, hit);
        }
    }

    private static void disarm() {
        armedPos = null;
        armedHit = null;
        armedTicks = 0;
    }

    public static void open(ModularMotorBlockEntity motor, BlockPos pos, BlockHitResult hit) {
        ModularMotorBehaviour behaviour = motor.getBehaviour(ModularMotorBehaviour.TYPE);
        if (behaviour == null) {
            return;
        }
        Player player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        ScreenOpener.open(new ValueSettingsScreen(
                pos,
                behaviour.createBoard(player, hit),
                behaviour.getValueSettings(),
                behaviour::newSettingHovered,
                behaviour.netId()));
    }
}

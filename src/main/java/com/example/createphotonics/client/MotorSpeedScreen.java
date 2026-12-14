package com.example.createphotonics.client;

import com.example.createphotonics.block.AbstractMotorBlockEntity;
import com.example.createphotonics.block.MotorSpeedBehaviour;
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
 * 打开 YKK 电机的转速面板 —— 直接复用机械动力的
 * {@link ValueSettingsScreen}（就是转速控制器那个界面），
 * 只把面板内容换成 {@link MotorSpeedBehaviour#createBoard} 给的两行板子。
 *
 * <h2>为什么"按下只登记、松手才开屏"</h2>
 * Create 的面板是<b>按住右键拖动、松手确认</b>：{@code ValueSettingsScreen} 的
 * {@code keyReleased}/{@code mouseReleased} 一旦收到 use 键松手就
 * {@code saveAndClose}（发 {@code ValueSettingsPacket} 并关屏）。
 *
 * <p>如果"按下"就直接开屏，会有两个后果：
 * <ol>
 *   <li>开屏那一刻右键还按着，紧接着的松手被当成"确认" → 面板一闪就关；</li>
 *   <li>而 {@code ScreenOpener.open} 内部是 {@code Minecraft.tell(...)}，<b>延迟一帧</b>才
 *       {@code setScreen} —— 于是开屏那次松手其实被<b>游戏</b>吃掉了，屏幕根本没收到。
 *       任何"吞掉第一次松手"的补丁这时都会把玩家<b>真正的确认点击</b>吞掉：
 *       面板不关、不保存、状态停在原样（这就是"概率性切换无效"的来源）。</li>
 * </ol>
 *
 * <p>正确做法：按下时只<b>登记</b>（并取消这次点击，避免顺手放方块），
 * 在客户端 tick 里等到 use 键<b>松开</b>再开屏。这样屏幕出现时按钮一定已经抬起，
 * 弹幕式的时序竞争彻底消失，后面的"拖 / 点一下确认"完全走 Create 自己的逻辑。
 */
@EventBusSubscriber(modid = "create_photonics", value = Dist.CLIENT)
public final class MotorSpeedScreen {

    /** 登记的点击最多保留这么多 tick（扣着不放/切维度时自动作废） */
    private static final int ARM_TIMEOUT = 200;

    private static BlockPos armedPos;
    private static BlockHitResult armedHit;
    private static int armedTicks;

    private MotorSpeedScreen() {
    }

    /** 右键按下时登记（此时 use 键还按着），真正开屏等松手 */
    public static void arm(BlockPos masterPos, BlockHitResult hit) {
        armedPos = masterPos;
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
            disarm();                       // 场景变了，作废（不要留在场上等下次误开）
            return;
        }
        if (mc.options.keyUse.isDown()) {
            return;                         // 还按着：继续等松手
        }

        BlockPos pos = armedPos;
        BlockHitResult hit = armedHit;
        disarm();                           // 先清状态再开屏，避免自己开的屏幕把自己作废
        if (mc.level.getBlockEntity(pos) instanceof AbstractMotorBlockEntity motor) {
            open(motor, pos, hit);
        }
    }

    private static void disarm() {
        armedPos = null;
        armedHit = null;
        armedTicks = 0;
    }

    public static void open(AbstractMotorBlockEntity motor, BlockPos pos, BlockHitResult hit) {
        MotorSpeedBehaviour behaviour = motor.getBehaviour(MotorSpeedBehaviour.TYPE);
        if (behaviour == null) {
            // 行为是首个 tick 懒加载的，理论上已经建好；真没有就别开空面板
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

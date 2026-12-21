package com.example.createphotonics.block;

import com.simibubi.create.content.equipment.wrench.WrenchItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 右键电机（YKK 电机 / 小电机，点一下、不用按住）→ 打开转速面板。
 *
 * <p>两类电机的面板行为是同一个 {@code MotorSpeedBehaviour}，所以入口也只写一份：
 * 点到主方块用它自己的坐标，点到从方块换算成主方块坐标（六向、水平四向都靠这一点）。
 *
 * <h2>为什么普通右键是空出来的</h2>
 * Create 的 {@code ValueSettingsInputHandler} 自己的开屏条件是<b>按住</b>右键 5 tick，
 * 而且前置判断 {@code canInteract(player)} 里写明 {@code isShiftKeyDown()} 直接返回 false。
 * 本机另外还绕开了它：面板贴片在 y=1.0、点击点在 1.625，{@code testHit} 恒 false，
 * 所以 Create 那条"按住 5 tick"的路根本不会触发。
 *
 * <p>结论：普通右键没人用，直接拿来做面板入口，玩家点一下就开。
 *
 * <h2>潜行留给原版</h2>
 * <b>潜行右键不拦</b>：原版规则是"潜行时右键绕过方块的 use，直接放置/使用物品"，
 * 本机也遵守它 —— 手里拿着方块、想贴着电机放东西时，潜行就能正常放。
 * 代价是普通右键（不潜行）拿着方块时不会放置而是开面板，
 * 这正是"方块有一个主交互"的标准取舍（与大多数机器的 GUI 一致）。
 *
 * <h2>为什么两边都要取消事件</h2>
 * 不取消的话，右键会被原版继续当成"对着方块点了一下"：手里拿着方块就会在机器上
 * 放一个方块。所以：
 * <ul>
 *   <li>客户端取消 → 不再把这次交互当作普通点击发往服务端</li>
 *   <li>服务端取消 → 真的不放方块（客户端和服务端都会收到这个事件）</li>
 * </ul>
 *
 * <p>面板本身只在客户端开：服务端分支里那行 {@code MotorSpeedScreen} 永远不会执行，
 * 所以专用服务器不会去加载任何客户端类。
 */
@EventBusSubscriber(modid = "create_photonics")
public final class MotorInteract {

    /**
     * 扳手（Create 的，或其它模组按 {@code c:tools/wrench} 约定登记的）。
     *
     * <p><b>必须排除</b>：右键事件一旦被取消，Create 的 {@code WrenchItem#useOn} 就再也收不到这次点击，
     * 扳手旋转会失效（用户报的"扳手右键直接开 UI、转不动"就是这个）。
     */
    private static final TagKey<Item> WRENCH_TAG =
            TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "tools/wrench"));

    private MotorInteract() {
    }

    /**
     * 手里这东西算不算扳手。
     *
     * <p>包可见而不是 private：{@link MotorSpeedBehaviour#bypassesInput} 要用同一套判断
     * —— Create 的 {@code ValueSettingsInputHandler} 会在它自己那一层先问
     * "这个行为是否绕开输入"，那边一旦返回 true 就连 {@code testHit} 都不问，
     * 直接从根上不抢右键。
     */
    static boolean isWrench(ItemStack stack) {
        return stack.getItem() instanceof WrenchItem || stack.is(WRENCH_TAG);
    }

    @SubscribeEvent
    static void onRightClick(PlayerInteractEvent.RightClickBlock event) {
        // 副手也会发一次同一个事件，只认主手，否则会开两次
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        Player player = event.getEntity();
        if (player.isSpectator()) {
            return;
        }
        // 手里是扳手：让 Create 处理（旋转 / 拾取）。这里绝不能吞掉事件
        if (isWrench(player.getMainHandItem())) {
            return;
        }

        Level level = event.getLevel();
        BlockPos clickedPos = event.getPos();

        // 模块化电机：安装/拆模块/开面板（详见 handleModularMotor）
        if (level.getBlockState(clickedPos).is(ModBlocks.MODULAR_MOTOR.get())) {
            if (handleModularMotor(event, player, level, clickedPos, player.getMainHandItem())) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
            return;
        }

        // 旧电机：潜行 = 原版"绕过方块交互"，整条交给原版
        if (player.isShiftKeyDown()) {
            return;
        }
        BlockPos master = masterOf(level, event.getPos());
        if (master == null) {
            return;
        }

        if (level.isClientSide) {
            // 只登记，等松手再开屏（理由见 MotorSpeedScreen 的类注释：
            // 按下就开屏会被紧接着的松手当成"确认"，而吞松手的补丁又会吃掉玩家真正的确认点击）
            com.example.createphotonics.client.MotorSpeedScreen.arm(master, event.getHitVec());
        }

        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }

    /**
     * 模块化电机的右键（0.6.3）：
     * <ul>
     *   <li>手持升级模块（不潜行）→ 装一个槽（服务端执行；装不下也吞掉，避免误放）；</li>
     *   <li>潜行 + 空手 → 拆掉最后装上的那个模块（掉出物品）；</li>
     *   <li>潜行 + 别的物品 → 不拦（交给原版，贴着电机放方块照旧）；</li>
     *   <li>其余（空手/普通物品）→ 打开 3 行面板。</li>
     * </ul>
     * 返回 true 表示这次右键已被本模组处理（事件要取消）。
     */
    private static boolean handleModularMotor(PlayerInteractEvent.RightClickBlock event, Player player,
                                              Level level, BlockPos pos, ItemStack mainHand) {
        if (mainHand.getItem() instanceof MotorUpgradeItem upgradeItem) {
            if (player.isShiftKeyDown()) {
                return false;
            }
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof ModularMotorBlockEntity be) {
                if (be.tryInstall(upgradeItem.upgrade())) {
                    level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.7F, 1.2F);
                    if (!player.isCreative()) {
                        mainHand.shrink(1);
                    }
                }
            }
            return true;
        }

        if (player.isShiftKeyDown()) {
            if (!mainHand.isEmpty()) {
                return false;           // 潜行 + 其它物品：交给原版（贴着电机放方块）
            }
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof ModularMotorBlockEntity be) {
                ModularMotorUpgrade removed = be.removeLastUpgrade();
                if (removed != null) {
                    Item item = removed == ModularMotorUpgrade.POWER
                            ? ModBlocks.MOTOR_POWER_UPGRADE_ITEM.get()
                            : ModBlocks.MOTOR_CAPACITY_UPGRADE_ITEM.get();
                    net.minecraft.world.level.block.Block.popResource(level, pos, new ItemStack(item));
                    level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.6F, 0.7F);
                }
            }
            return true;
        }

        // 面板只在**空手**时打开；手里拿着方块/工具/食物 → 交给原版（手持方块右键就是放方块）。
        // （用户 2026-12-16："当时手持方块，右键放置会直接打开面板，但我想要的是放置方块"；
        //   交互定稿里写的也是"空手右键 = 开面板"。）
        if (!shouldOpenPanel(player, mainHand)) {
            return false;
        }

        if (level.isClientSide) {
            com.example.createphotonics.client.ModularMotorSpeedScreen.arm(pos, event.getHitVec());
        }
        return true;
    }

    /**
     * 模块化电机开面板的条件：**空手、未潜行、非旁观**。
     * 手持任何物品（方块 / 工具 / 食物…）都交给原版（方块就是放置）；
     * 升级模块 / 潜行拆模块 / 扳手在调用方的前面几条分支里先处理掉。
     */
    public static boolean shouldOpenPanel(Player player, ItemStack mainHand) {
        return !player.isSpectator() && !player.isShiftKeyDown() && mainHand.isEmpty();
    }

    /**
     * 点到的是主方块还是从方块 → 换算成主方块坐标。
     *
     * <p>面板里的 {@code ValueSettingsPacket} 是按坐标找方块实体的，必须给主方块那个坐标，
     * 否则点南侧半格时服务端会找不到 BE、设置静默丢失。
     */
    private static BlockPos masterOf(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.is(ModBlocks.YKK_MOTOR.get()) || state.is(ModBlocks.SMALL_MOTOR.get())) {
            return pos;
        }
        if (state.is(ModBlocks.YKK_MOTOR_EXTENSION.get())) {
            // 从方块在出轴反方向，主方块沿它的 facing 走一格
            return parentOf(level, pos, state.getValue(YkkMotorBlock.FACING),
                    ModBlocks.YKK_MOTOR.get());
        }
        if (state.is(ModBlocks.SMALL_MOTOR_EXTENSION.get())) {
            return parentOf(level, pos, state.getValue(SmallMotorBlock.FACING),
                    ModBlocks.SMALL_MOTOR.get());
        }
        return null;
    }

    /** 沿 facing 走一格找主方块；那一格不是预期的方块就返回 null（别把别人的机器当自己的） */
    private static BlockPos parentOf(Level level, BlockPos pos, Direction facing, Block expected) {
        BlockPos master = pos.relative(facing);
        return level.getBlockState(master).is(expected) ? master : null;
    }
}

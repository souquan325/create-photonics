package com.example.createphotonics.gametest;

import com.example.createphotonics.block.AbstractMotorBlockEntity;
import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.ModularMotorBehaviour;
import com.example.createphotonics.block.ModularMotorBlock;
import com.example.createphotonics.block.ModularMotorBlockEntity;
import com.example.createphotonics.block.ModularMotorUpgrade;
import com.example.createphotonics.block.MotorInteract;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBehaviour.ValueSettings;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 模块化电机 0.6.3：数值、升级槽规则、3 行面板、红石、串联（多方块）能量池与掉落规则。
 *
 * <p>断言全部走公开接口（数值常量 / {@code tryInstall} / {@code getGeneratedSpeed} /
 * {@code IEnergyStorage} / {@code ValueSettingsBehaviour#setValueSettings}）。
 * 面板走真正入口 {@code setValueSettings}（ValueSettingsPacket 在服务端调的那个方法）。
 *
 * <p>时序：Create 的行为在首个 tick 懒加载、多方块在 tick 里 formMulti，
 * 所以凡是碰面板/串联的断言都先推进 ≥3 tick。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class ModularMotorTest {

    private static final float EPS = 1.0E-4F;

    private static BlockState motorState(Direction facing) {
        return ModBlocks.MODULAR_MOTOR.get().defaultBlockState().setValue(ModularMotorBlock.FACING, facing);
    }

    private static ServerPlayer fakePlayer(ServerLevel level, String name) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes(("modular/" + name).getBytes()), "modular_" + name));
    }

    private static ModularMotorBlockEntity be(GameTestHelper helper, BlockPos rel) {
        return helper.getBlockEntity(rel);
    }

    private static ModularMotorBehaviour panel(ModularMotorBlockEntity motor) {
        return motor.getBehaviour(ModularMotorBehaviour.TYPE);
    }

    // ---------------------------------------------------------------- 数值

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 40)
    public void numbersMatchConfirmedSpec(GameTestHelper helper) {
        // 0.6.4 用户调整：初始 8,192 → 6,144；动力加成 8,192 → +2,048（满速 8,192）
        helper.assertTrue(Math.abs(ModularMotorBlockEntity.BASE_STRESS_PER_RPM - 24.0F) < EPS,
                "基础应力速率应为 24 SU/RPM（满速 6,144）");
        helper.assertTrue(Math.abs(ModularMotorBlockEntity.POWER_STRESS_PER_RPM - 32.0F) < EPS,
                "动力升级后应为 32 SU/RPM（满速 8,192）");
        helper.assertTrue(Math.abs(ModularMotorBlockEntity.POWER_STRESS_BONUS_PER_RPM - 8.0F) < EPS,
                "动力模块的应力加成应为 8 SU/RPM（满速 +2,048）");
        helper.assertTrue(Math.abs(ModularMotorBlockEntity.BASE_STRESS_PER_RPM * 256 - 6144.0F) < EPS,
                "满速 256 RPM 应给 6,144 SU");
        helper.assertTrue(Math.abs(ModularMotorBlockEntity.POWER_STRESS_PER_RPM * 256 - 8192.0F) < EPS,
                "动力升级后满速应给 8,192 SU");
        helper.assertTrue(Math.abs((ModularMotorBlockEntity.POWER_STRESS_PER_RPM
                - ModularMotorBlockEntity.BASE_STRESS_PER_RPM) * 256 - 2048.0F) < EPS,
                "动力升级的满速加成应为 +2,048 SU");
        helper.assertTrue(AbstractMotorBlockEntity.costFor(256,
                        ModularMotorBlockEntity.BASE_FE_PER_RPM_TICK,
                        ModularMotorBlockEntity.BASE_MIN_FE_PER_TICK) == 180,
                "基础满速应耗 180 FE/t（0.6.4 随应力同步：0.703125 FE/RPM/t）");
        helper.assertTrue(AbstractMotorBlockEntity.costFor(256,
                        ModularMotorBlockEntity.POWER_FE_PER_RPM_TICK,
                        ModularMotorBlockEntity.POWER_MIN_FE_PER_TICK) == 240,
                "动力满速应耗 240 FE/t（0.6.4 随应力同步：0.9375 FE/RPM/t）");
        helper.assertTrue(ModularMotorBlockEntity.BASE_MIN_FE_PER_TICK == 3
                        && ModularMotorBlockEntity.POWER_MIN_FE_PER_TICK == 4,
                "耗电下限应随应力同比例缩放为 3 / 4（原 4 / 8）");
        helper.assertTrue(ModularMotorBlockEntity.BASE_BUFFER == 5_000, "基础缓冲应为 5,000 FE");
        helper.assertTrue(ModularMotorBlockEntity.CAPACITY_MODULE_BUFFER == 1_000_000,
                "每个容量模块应 +1,000,000 FE");
        helper.assertTrue(ModularMotorBlockEntity.MAX_LENGTH == 21, "串联上限应为 21");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 升级槽

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 80)
    public void upgradeSlotRules(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, 5, 6);
        helper.setBlock(rel, motorState(Direction.NORTH));
        helper.runAfterDelay(3, () -> {
            ModularMotorBlockEntity motor = be(helper, rel);
            helper.assertTrue(motor != null, "方块实体缺失");
            helper.assertTrue(motor.bufferCapacity() == 5_000, "初始缓冲应为 5,000");
            helper.assertTrue(motor.stressPerRpm() == 24.0F, "初始速率应为 24");

            helper.assertTrue(motor.tryInstall(ModularMotorUpgrade.POWER), "应能装动力模块");
            helper.assertTrue(!motor.tryInstall(ModularMotorUpgrade.POWER), "动力模块每台最多 1 个");
            helper.assertTrue(motor.tryInstall(ModularMotorUpgrade.CAPACITY), "应能装容量模块（占第 2 槽）");
            helper.assertTrue(!motor.tryInstall(ModularMotorUpgrade.CAPACITY), "两槽已满，不能再装");
            helper.assertTrue(motor.capacityModules() == 1, "容量应为 1 级");
            helper.assertTrue(motor.stressPerRpm() == 32.0F, "动力后速率应为 32");
            helper.assertTrue(motor.minFePerTick() == 4, "动力后下限应为 4（0.6.4 随耗电同步；原 8）");
            helper.assertTrue(motor.bufferCapacity() == 1_005_000, "容量 1 级缓冲应为 1,005,000");

            helper.assertTrue(motor.removeLastUpgrade() == ModularMotorUpgrade.CAPACITY, "拆卸应返回最后装入的模块");
            helper.assertTrue(motor.capacityModules() == 0, "拆掉容量后应为 0 级");
            helper.assertTrue(motor.bufferCapacity() == 5_000, "缓冲应回退到 5,000");

            helper.assertTrue(motor.removeLastUpgrade() == ModularMotorUpgrade.POWER, "再拆应拿回动力模块");
            helper.assertTrue(motor.tryInstall(ModularMotorUpgrade.CAPACITY), "容量可再装");
            helper.assertTrue(motor.tryInstall(ModularMotorUpgrade.CAPACITY), "容量可叠到 2 级");
            helper.assertTrue(motor.capacityModules() == 2, "容量应为 2 级（占满两槽）");
            helper.assertTrue(!motor.tryInstall(ModularMotorUpgrade.POWER), "2 级容量占满两槽后不能再装动力");
            helper.assertTrue(motor.bufferCapacity() == 2_005_000, "容量 2 级缓冲应为 2,005,000");
            helper.assertTrue(motor.stressPerRpm() == 24.0F, "没动力时速率应为 24");
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 面板 / 转速 / 转向 / 模式

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 120)
    public void panelSetsSpeedDirectionAndFreeMode(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, 5, 6);
        helper.setBlock(rel, motorState(Direction.NORTH));
        helper.runAfterDelay(3, () -> {
            ModularMotorBlockEntity motor = be(helper, rel);
            ModularMotorBehaviour board = panel(motor);
            helper.assertTrue(board != null, "3 行面板行为缺失");
            board.setValueSettings(fakePlayer(helper.getLevel(), "panel"),
                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 8), false);
            helper.runAfterDelay(2, () -> {
                ModularMotorBlockEntity m2 = be(helper, rel);
                helper.assertTrue(m2.speedSetting() == 8, "面板写入应生效，实际 " + m2.speedSetting());
                m2.getEnergyStorage().receiveEnergy(480, false);
                helper.runAfterDelay(2, () -> {
                    ModularMotorBlockEntity m3 = be(helper, rel);
                    helper.assertTrue(m3.getGeneratedSpeed() == 8.0F,
                            "8 RPM 正转，实际 " + m3.getGeneratedSpeed());
                    panel(m3).setValueSettings(fakePlayer(helper.getLevel(), "panel"),
                            new ValueSettings(ModularMotorBehaviour.ROW_DIRECTION, 200), false);
                    helper.runAfterDelay(2, () -> {
                        ModularMotorBlockEntity m4 = be(helper, rel);
                        helper.assertTrue(m4.direction() == -1, "转向应为 -1");
                        helper.assertTrue(m4.getGeneratedSpeed() == -8.0F,
                                "反转应为负转速，实际 " + m4.getGeneratedSpeed());
                        // 切换到自由模式（模式行 <128 = 自由）
                        panel(m4).setValueSettings(fakePlayer(helper.getLevel(), "panel"),
                                new ValueSettings(ModularMotorBehaviour.ROW_MODE, 0), false);
                        helper.runAfterDelay(2, () -> {
                            ModularMotorBlockEntity m5 = be(helper, rel);
                            helper.assertTrue(m5.freeMode(), "应切到自由模式");
                            panel(m5).setValueSettings(fakePlayer(helper.getLevel(), "panel"),
                                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 200), false);
                            helper.assertTrue(m5.speedSetting() == 8,
                                    "自由模式下转速行只读，实际设定值 " + m5.speedSetting());
                            helper.succeed();
                        });
                    });
                });
            });
        });
    }

    // ---------------------------------------------------------------- 红石（0=满速，15=停转）

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 120)
    public void redstoneStopsAndReleases(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, 5, 6);
        BlockPos wire = new BlockPos(6, 5, 7);
        helper.setBlock(rel, motorState(Direction.NORTH));
        helper.runAfterDelay(3, () -> {
            ModularMotorBlockEntity motor = be(helper, rel);
            panel(motor).setValueSettings(fakePlayer(helper.getLevel(), "redstone"),
                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 8), false);
            motor.getEnergyStorage().receiveEnergy(480, false);   // 480 FE 只够 8 RPM 跑一会儿
            helper.runAfterDelay(2, () -> {
                ModularMotorBlockEntity m2 = be(helper, rel);
                helper.assertTrue(m2.getGeneratedSpeed() == 8.0F, "无信号应 8 RPM");
                helper.setBlock(wire, net.minecraft.world.level.block.Blocks.REDSTONE_BLOCK.defaultBlockState());
                helper.runAfterDelay(2, () -> {
                    ModularMotorBlockEntity m3 = be(helper, rel);
                    helper.assertTrue(m3.getGeneratedSpeed() == 0.0F,
                            "信号 15 应停转，实际 " + m3.getGeneratedSpeed());
                    helper.setBlock(wire, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                    helper.runAfterDelay(2, () -> {
                        ModularMotorBlockEntity m4 = be(helper, rel);
                        helper.assertTrue(m4.getGeneratedSpeed() == 8.0F,
                                "撤掉红石应恢复，实际 " + m4.getGeneratedSpeed());
                        helper.succeed();
                    });
                });
            });
        });
    }

    // ---------------------------------------------------------------- 串联：成型 / 共享设置 / 独立升级

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 120)
    public void seriesSharesSettingsAndSumsCapacity(GameTestHelper helper) {
        BlockPos a = new BlockPos(8, 5, 5);
        BlockPos b = new BlockPos(8, 5, 6);
        BlockPos c = new BlockPos(8, 5, 7);
        helper.setBlock(a, motorState(Direction.NORTH));
        helper.setBlock(b, motorState(Direction.NORTH));
        helper.setBlock(c, motorState(Direction.NORTH));
        helper.runAfterDelay(4, () -> {
            ModularMotorBlockEntity ma = be(helper, a);
            ModularMotorBlockEntity mb = be(helper, b);
            ModularMotorBlockEntity mc = be(helper, c);
            ModularMotorBlockEntity ctrl = ma.controllerOrSelf();
            helper.assertTrue(ctrl == mb.controllerOrSelf() && ctrl == mc.controllerOrSelf(),
                    "三台应同属一串（同一个控制器）");
            helper.assertTrue(ctrl.getHeight() == 3, "串联长度应为 3，实际 " + ctrl.getHeight());
            helper.assertTrue(Math.abs(ctrl.calculateAddedStressCapacity() - 72.0F) < EPS,
                    "3×24 应为 72，实际 " + ctrl.calculateAddedStressCapacity());
            helper.assertTrue(ma.getGeneratedSpeed() == 0.0F || mb.getGeneratedSpeed() == 0.0F
                            || mc.getGeneratedSpeed() == 0.0F,
                    "只有控制器应报速度，非控制器应 0");

            // 每台独立升级：b 装动力、c 装容量 → 容量求和 32 + 24 + 24 = 80
            helper.assertTrue(mb.tryInstall(ModularMotorUpgrade.POWER), "b 应能装动力");
            helper.assertTrue(mc.tryInstall(ModularMotorUpgrade.CAPACITY), "c 应能装容量");
            helper.assertTrue(Math.abs(ctrl.calculateAddedStressCapacity() - 80.0F) < EPS,
                    "增压后总容量应 32+24+24=80，实际 " + ctrl.calculateAddedStressCapacity());
            helper.assertTrue(ctrl.poolCapacity() == 5_000 + 5_000 + 1_005_000,
                    "池容量应 = 各段缓冲之和，实际 " + ctrl.poolCapacity());

            // 改一台 = 改全体：从 b 的面板改转速
            panel(mb).setValueSettings(fakePlayer(helper.getLevel(), "series"),
                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 16), false);
            helper.runAfterDelay(3, () -> {
                ModularMotorBlockEntity ma2 = be(helper, a);
                ModularMotorBlockEntity mb2 = be(helper, b);
                ModularMotorBlockEntity mc2 = be(helper, c);
                helper.assertTrue(ma2.speedSetting() == 16 && mb2.speedSetting() == 16 && mc2.speedSetting() == 16,
                        "串联设置应同步到三台：" + ma2.speedSetting() + "/" + mb2.speedSetting() + "/" + mc2.speedSetting());
                // 能量池：给任意一段注电（c），控制器应看得到
                ModularMotorBlockEntity ctrl2 = ma2.controllerOrSelf();
                int accepted = mc2.getEnergyStorage().receiveEnergy(480, false);
                helper.assertTrue(accepted == 480, "任意一段都能注电，实际接受 " + accepted);
                helper.assertTrue(ctrl2.getEnergyStorage().getEnergyStored() == 480,
                        "池电量应 480，实际 " + ctrl2.getEnergyStorage().getEnergyStored());
                helper.succeed();
            });
        });
    }

    // ---------------------------------------------------------------- 串联：长链（模板 19 长，放 18 台验证长链成型）

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 140)
    public void longChainForms(GameTestHelper helper) {
        // 上限 21 由 numbersMatchConfirmedSpec 断言；panelarena_large 只有 19 长，这里放 18 台验证长链成型
        int n = 18;
        for (int i = 0; i < n; i++) {
            helper.setBlock(new BlockPos(1, 5, 1 + i), motorState(Direction.NORTH));
        }
        helper.runAfterDelay(5, () -> {
            ModularMotorBlockEntity first = be(helper, new BlockPos(1, 5, 1));
            helper.assertTrue(first != null, "第一台缺失");
            ModularMotorBlockEntity ctrl = first.controllerOrSelf();
            helper.assertTrue(ctrl.getHeight() == n,
                    n + " 台应能成串，实际长度 " + ctrl.getHeight());
            helper.assertTrue(Math.abs(ctrl.calculateAddedStressCapacity() - 24.0F * n) < EPS,
                    "总容量应为 24×" + n + "，实际 " + ctrl.calculateAddedStressCapacity());
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 串联：断开 / 分池

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 140)
    public void breakingMiddleSplitsAndSharesPool(GameTestHelper helper) {
        BlockPos a = new BlockPos(8, 5, 5);
        BlockPos b = new BlockPos(8, 5, 6);
        BlockPos c = new BlockPos(8, 5, 7);
        helper.setBlock(a, motorState(Direction.NORTH));
        helper.setBlock(b, motorState(Direction.NORTH));
        helper.setBlock(c, motorState(Direction.NORTH));
        helper.runAfterDelay(4, () -> {
            ModularMotorBlockEntity ctrl = be(helper, a).controllerOrSelf();
            helper.assertTrue(ctrl.getHeight() == 3, "应先成 3 台一串，实际 " + ctrl.getHeight());
            // 先把整串转速设成 0：否则拆开后的两台会按默认 256 RPM 耗电，断言"分到的电量"就不准了
            panel(be(helper, a)).setValueSettings(fakePlayer(helper.getLevel(), "split"),
                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 0), false);
            for (int i = 0; i < 40; i++) {
                ctrl.getEnergyStorage().receiveEnergy(1000, false);   // 每次上限 480
            }
            helper.assertTrue(ctrl.getEnergyStorage().getEnergyStored() == 15_000,
                    "池应满 3×5,000=15,000，实际 " + ctrl.getEnergyStorage().getEnergyStored());
            helper.destroyBlock(b);
            helper.runAfterDelay(3, () -> {
                ModularMotorBlockEntity a2 = be(helper, a);
                ModularMotorBlockEntity c2 = be(helper, c);
                helper.assertTrue(a2.controllerOrSelf().getHeight() == 1, "拆中间后 a 应自成 1 台");
                helper.assertTrue(c2.controllerOrSelf().getHeight() == 1, "拆中间后 c 应自成 1 台");
                int ea = a2.getEnergyStorage().getEnergyStored();
                int ec = c2.getEnergyStorage().getEnergyStored();
                helper.assertTrue(ea == 5_000 && ec == 5_000,
                        "池应按缓冲比例分：a=" + ea + "，c=" + ec + "（各应 5,000）");
                helper.succeed();
            });
        });
    }

    // ---------------------------------------------------------------- 掉落：模块保留在物品里 / 电量规则

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 140)
    public void dropKeepsModulesAndOnlyCapacityKeepsEnergy(GameTestHelper helper) {
        BlockPos withCap = new BlockPos(5, 5, 6);
        BlockPos noCap = new BlockPos(9, 5, 6);
        helper.setBlock(withCap, motorState(Direction.NORTH));
        helper.setBlock(noCap, motorState(Direction.NORTH));
        helper.runAfterDelay(4, () -> {
            ModularMotorBlockEntity capMotor = be(helper, withCap);
            ModularMotorBlockEntity powerMotor = be(helper, noCap);
            helper.assertTrue(capMotor.tryInstall(ModularMotorUpgrade.CAPACITY), "应能装容量");
            helper.assertTrue(powerMotor.tryInstall(ModularMotorUpgrade.POWER), "应能装动力");
            // 把两台转速调低（8 RPM，耗 8 FE/t），再给电，保证破坏时电量还没被耗光
            panel(capMotor).setValueSettings(fakePlayer(helper.getLevel(), "drop"),
                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 8), false);
            panel(powerMotor).setValueSettings(fakePlayer(helper.getLevel(), "drop"),
                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 8), false);
            capMotor.getEnergyStorage().receiveEnergy(480, false);
            powerMotor.getEnergyStorage().receiveEnergy(480, false);
            helper.runAfterDelay(2, () -> {
                ServerPlayer player = fakePlayer(helper.getLevel(), "drop2");
                helper.assertTrue(player.gameMode.destroyBlock(helper.absolutePos(withCap)), "破坏（容量）应成功");
                helper.assertTrue(player.gameMode.destroyBlock(helper.absolutePos(noCap)), "破坏（动力）应成功");
                ServerLevel level = helper.getLevel();
                ItemStack capStack = null;
                ItemStack powerStack = null;
                for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class,
                        new AABB(helper.absolutePos(withCap)).inflate(4))) {
                    if (e.getItem().is(ModBlocks.MODULAR_MOTOR_ITEM.get())) {
                        if (capStack == null) {
                            capStack = e.getItem();
                        } else {
                            powerStack = e.getItem();
                        }
                    }
                }
                helper.assertTrue(capStack != null && powerStack != null, "应掉落 2 个电机物品");
                // 找带容量的那一个（先按数据结构判断）
                for (ItemStack s : new ItemStack[]{capStack, powerStack}) {
                    var data = s.get(DataComponents.BLOCK_ENTITY_DATA);
                    helper.assertTrue(data != null, "掉落物应带 BLOCK_ENTITY_DATA（槽位/电量）");
                }
                boolean sawCap = false;
                boolean sawPower = false;
                for (ItemStack s : new ItemStack[]{capStack, powerStack}) {
                    var tag = s.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();
                    var upgrades = tag.getList("Upgrades", 8);
                    boolean hasCap = false;
                    boolean hasPower = false;
                    for (int i = 0; i < upgrades.size(); i++) {
                        if ("capacity".equals(upgrades.getString(i))) {
                            hasCap = true;
                        }
                        if ("power".equals(upgrades.getString(i))) {
                            hasPower = true;
                        }
                    }
                    if (hasCap) {
                        sawCap = true;
                        helper.assertTrue(tag.getInt("Energy") > 0, "有容量升级的掉落物应保留电量");
                    }
                    if (hasPower) {
                        sawPower = true;
                        helper.assertTrue(tag.getInt("Energy") == 0, "无容量升级的掉落物不应带电量");
                    }
                }
                helper.assertTrue(sawCap && sawPower, "应分别看到容量 / 动力的掉落物：" + sawCap + "/" + sawPower);
                // 只掉 1 个 / 台（槽内模块不单独掉落）：没有升级模块物品掉出来
                for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class,
                        new AABB(helper.absolutePos(withCap)).inflate(6))) {
                    helper.assertTrue(!e.getItem().is(ModBlocks.MOTOR_POWER_UPGRADE_ITEM.get())
                                    && !e.getItem().is(ModBlocks.MOTOR_CAPACITY_UPGRADE_ITEM.get()),
                            "槽内模块不应单独掉落，实际掉出 " + e.getItem());
                }
                helper.succeed();
            });
        });
    }

    // ---------------------------------------------------------------- 六向朝放：上下也要能成串

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 120)
    public void verticalFacingChainsAlongY(GameTestHelper helper) {
        helper.assertTrue(ModularMotorBlock.FACING.getPossibleValues().size() == 6,
                "模块化电机应支持 6 个朝向（含上/下）");
        BlockPos low = new BlockPos(12, 4, 6);
        BlockPos high = new BlockPos(12, 5, 6);
        helper.setBlock(low, motorState(Direction.UP));
        helper.setBlock(high, motorState(Direction.UP));
        helper.runAfterDelay(4, () -> {
            ModularMotorBlockEntity ml = be(helper, low);
            ModularMotorBlockEntity mh = be(helper, high);
            helper.assertTrue(ml != null && mh != null, "BE 缺失");
            helper.assertTrue(ml.controllerOrSelf() == mh.controllerOrSelf(),
                    "上下相邻（沿 Y 轴）应成同一串");
            helper.assertTrue(ml.controllerOrSelf().getHeight() == 2,
                    "竖直串联长度应为 2，实际 " + ml.controllerOrSelf().getHeight());
            helper.assertTrue(Math.abs(ml.controllerOrSelf().calculateAddedStressCapacity() - 48.0F) < EPS,
                    "2×24 应为 48，实际 " + ml.controllerOrSelf().calculateAddedStressCapacity());
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 串联：耗电 / 没电不转 / 端面只在两端显示

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 200)
    public void seriesConsumesPoolEnergyAndStopsWhenDrained(GameTestHelper helper) {
        BlockPos a = new BlockPos(8, 5, 5);
        BlockPos b = new BlockPos(8, 5, 6);
        helper.setBlock(a, motorState(Direction.NORTH));
        helper.setBlock(b, motorState(Direction.NORTH));
        helper.runAfterDelay(4, () -> {
            ModularMotorBlockEntity ctrl = be(helper, a).controllerOrSelf();
            helper.assertTrue(ctrl.getHeight() == 2, "应先成 2 台一串，实际 " + ctrl.getHeight());
            // 8 RPM：每台 6 FE/t（max(3, ceil(8×0.703125))）→ 整串 12 FE/t
            panel(be(helper, a)).setValueSettings(fakePlayer(helper.getLevel(), "drain"),
                    new ValueSettings(ModularMotorBehaviour.ROW_SPEED, 8), false);
            ctrl.getEnergyStorage().receiveEnergy(480, false);   // 单次上限 480
            helper.runAfterDelay(2, () -> {
                ModularMotorBlockEntity c2 = be(helper, a).controllerOrSelf();
                int stored = c2.getEnergyStorage().getEnergyStored();
                helper.assertTrue(stored < 480, "串联应扣电（应少于 480），实际 " + stored);
                helper.assertTrue(c2.getGeneratedSpeed() == 8.0F, "应 8 RPM，实际 " + c2.getGeneratedSpeed());
                helper.runAfterDelay(60, () -> {
                    ModularMotorBlockEntity c3 = be(helper, a).controllerOrSelf();
                    helper.assertTrue(c3.getGeneratedSpeed() == 0.0F,
                            "电耗尽应停转，实际 " + c3.getGeneratedSpeed());
                    helper.assertTrue(c3.getEnergyStorage().getEnergyStored() < 12,
                            "残余电量应小于一次耗电(12)，实际 " + c3.getEnergyStorage().getEnergyStored());
                    helper.succeed();
                });
            });
        });
    }

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 100)
    public void seriesWithoutEnergyDoesNotSpin(GameTestHelper helper) {
        BlockPos a = new BlockPos(8, 5, 5);
        BlockPos b = new BlockPos(8, 5, 6);
        helper.setBlock(a, motorState(Direction.NORTH));
        helper.setBlock(b, motorState(Direction.NORTH));
        helper.runAfterDelay(6, () -> {
            ModularMotorBlockEntity ctrl = be(helper, a).controllerOrSelf();
            helper.assertTrue(ctrl.getHeight() == 2, "应先成 2 台一串");
            helper.assertTrue(ctrl.getGeneratedSpeed() == 0.0F,
                    "没有电不应转，实际 " + ctrl.getGeneratedSpeed());
            helper.assertTrue(be(helper, a).getGeneratedSpeed() == 0.0F
                            && be(helper, b).getGeneratedSpeed() == 0.0F,
                    "各段的 getGeneratedSpeed 都应为 0");
            helper.succeed();
        });
    }

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 100)
    public void seriesShowsEndCapsOnlyAtEnds(GameTestHelper helper) {
        BlockPos north = new BlockPos(8, 5, 5);
        BlockPos south = new BlockPos(8, 5, 6);
        helper.setBlock(north, motorState(Direction.NORTH));
        helper.setBlock(south, motorState(Direction.NORTH));
        helper.runAfterDelay(5, () -> {
            ModularMotorBlockEntity mn = be(helper, north);
            ModularMotorBlockEntity ms = be(helper, south);
            helper.assertTrue(mn != null && ms != null, "BE 缺失");
            // 朝北的电机：模型北端（z≈0）= FACING 侧
            helper.assertTrue(mn.showEndFacing(), "最北那台的 FACING 端应显示");
            helper.assertTrue(!mn.showEndOpposite(), "最北那台朝南的一侧挨着另一台，应隐藏");
            helper.assertTrue(!ms.showEndFacing(), "最南那台的 FACING 侧挨着另一台，应隐藏");
            helper.assertTrue(ms.showEndOpposite(), "最南那台的 FACING 反侧应显示");
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 右键：六个面都要能接管（含两个出轴端面）

    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 100)
    public void rightClickAnyFaceIsHandled(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, 5, 6);
        helper.setBlock(rel, motorState(Direction.NORTH));
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        helper.runAfterDelay(3, () -> {
            ServerPlayer player = fakePlayer(level, "anyface");
            player.setShiftKeyDown(false);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            for (Direction face : Direction.values()) {
                Vec3 outside = Vec3.atCenterOf(abs).add(
                        face.getStepX() * 2.0, face.getStepY() * 2.0, face.getStepZ() * 2.0);
                ClipContext ctx = new ClipContext(outside, Vec3.atCenterOf(abs),
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player);
                BlockHitResult clip = level.clip(ctx);
                helper.assertTrue(clip.getType() == HitResult.Type.BLOCK && clip.getBlockPos().equals(abs),
                        face + " 面射线应命中电机，实际 " + clip.getType() + " @" + clip.getBlockPos());
                BlockHitResult hit = new BlockHitResult(clip.getLocation(), face, abs, false);
                var event = new PlayerInteractEvent.RightClickBlock(
                        player, InteractionHand.MAIN_HAND, abs, hit);
                NeoForge.EVENT_BUS.post(event);
                helper.assertTrue(event.isCanceled(), face + " 面空手右键应被面板入口接管");
            }
            // 开面板条件：只有空手；手持方块/其它物品都放行给原版（手持方块右键 = 放方块）。
            // 注：不能用 FakePlayer post 事件来断言"不取消"——Create 的 ValueSettingsInputHandler
            // 对 FakePlayer 是短路放行（一律当作命中），会由它取消；所以这里直接断言判定函数。
            player.setShiftKeyDown(false);
            helper.assertTrue(MotorInteract.shouldOpenPanel(player, ItemStack.EMPTY),
                    "空手应开面板");
            helper.assertTrue(!MotorInteract.shouldOpenPanel(player,
                            new ItemStack(net.minecraft.world.level.block.Blocks.STONE)),
                    "手持方块应放行给原版放方块，不能开面板");
            helper.assertTrue(!MotorInteract.shouldOpenPanel(player,
                            new ItemStack(ModBlocks.MODULAR_MOTOR_ITEM.get())),
                    "手持模块化电机（方块）应放行给原版放方块");
            player.setShiftKeyDown(true);
            helper.assertTrue(!MotorInteract.shouldOpenPanel(player, ItemStack.EMPTY),
                    "潜行空手是拆模块，不走开面板");
            player.setShiftKeyDown(false);
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 串联输入上限（0.6.4 追加修复）

    /**
     * 旧实现：每段 receiveEnergy 都被 `inflowCap()`（只按控制器单台速率：当时基础 480 / 动力 960）截断，
     * 串联 3 台基础电机满速要 720 FE/t 就供不上。修复后：接收只受缓冲剩余空间限制；
     * 自由模式统计上限按整串 Σ 速率 × 2 折算（3 台基础按 0.6.4 新耗电 0.703125 FE/RPM/t = 3×360 = 1080；
     * 当时旧耗电下是 3×480=1440），从任意一段注电都能一次接下整串所需。
     */
    @GameTest(template = "panelarena_large", batch = "modularMotor", timeoutTicks = 120)
    public void seriesInflowAcceptsWholeChainSupply(GameTestHelper helper) {
        BlockPos a = new BlockPos(8, 5, 5);
        BlockPos b = new BlockPos(8, 5, 6);
        BlockPos c = new BlockPos(8, 5, 7);
        helper.setBlock(a, motorState(Direction.NORTH));
        helper.setBlock(b, motorState(Direction.NORTH));
        helper.setBlock(c, motorState(Direction.NORTH));
        helper.runAfterDelay(4, () -> {
            ModularMotorBlockEntity ctrl = be(helper, a).controllerOrSelf();
            helper.assertTrue(ctrl.getHeight() == 3, "应先成 3 台一串，实际 " + ctrl.getHeight());
            helper.assertTrue(ctrl.inflowCap() == 3 * 360,
                    "3 台基础串联的输入统计上限应为 3×360=1080（整串满速 540 × 2），实际 " + ctrl.inflowCap());
            // 从串尾注电：旧实现每次最多只收 480
            ModularMotorBlockEntity tail = be(helper, c);
            int accepted = tail.getEnergyStorage().receiveEnergy(2000, false);
            helper.assertTrue(accepted == 2000,
                    "整串缓冲 3×5000，从任意一段一次注 2000 FE 都应接满（旧实现被 480 截断），实际 " + accepted);
            helper.assertTrue(ctrl.getEnergyStorage().getEnergyStored() == 2000,
                    "全部注入应进同一个池，实际 " + ctrl.getEnergyStorage().getEnergyStored());
            helper.succeed();
        });
    }
}

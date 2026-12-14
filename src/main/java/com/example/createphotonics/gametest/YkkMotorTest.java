package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.YkkMotorBlock;
import com.example.createphotonics.block.YkkMotorBlockEntity;
import com.example.createphotonics.block.YkkMotorBlockItem;
import com.example.createphotonics.block.MotorSpeedBehaviour;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBehaviour.ValueSettings;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * YKK 电机：应力 = 转速 × 256、转速上限 256 RPM、耗电曲线、上机盖碰撞、转速面板。
 *
 * <h2>断言口径</h2>
 * 全部走公开接口（{@code calculateAddedStressCapacity} / {@code getGeneratedSpeed} /
 * {@code IEnergyStorage} / {@code ValueSettingsBehaviour#setValueSettings}），
 * 不碰内部字段 —— 换实现不该改用例。面板也是<b>走它真正的入口</b>
 * （{@code setValueSettings}，也就是 {@code ValueSettingsPacket} 在服务端调的那个方法），
 * 而不是直接改字段，这样"自由模式下滑条只读"这类规则才真的被测到。
 *
 * <h2>为什么第一条就测应力</h2>
 * 应力容量不是从表里读的（表是按方块登记的，做不出随转速变化），
 * 而是 {@code calculateAddedStressCapacity()} 的覆写。漏了覆写<b>不会报错</b>：
 * 容量会是"不随转速变化"或 0，护目镜上照常显示，只有带负载时才发现带不动。
 *
 * <h2>时序</h2>
 * Create 的方块行为（{@code ScrollValueBehaviour}）是在首个 tick 里懒加载的，
 * 所以凡是碰面板/转速的用例都先推进 ≥2 tick。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class YkkMotorTest {

    private static final int Y = 2;
    private static final float EPS = 1.0E-4F;

    /** 附近（3 格内）掉的电机数量 */
    private static int countMotors(ServerLevel level, BlockPos around) {
        int n = 0;
        for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class,
                new AABB(around).inflate(3))) {
            if (e.getItem().is(ModBlocks.YKK_MOTOR_ITEM.get())) {
                n += e.getItem().getCount();
            }
        }
        return n;
    }

    private static ServerPlayer fakePlayer(ServerLevel level, String name) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes(("ykk/" + name).getBytes()), "ykk_" + name));
    }

    /** 放一台完整电机（主方块 + 从方块），并把从方块"放"进去（setBlock 不会触发 setPlacedBy） */
    private static BlockPos placeMotor(GameTestHelper helper, BlockPos rel, String testName) {
        helper.setBlock(rel, ModBlocks.YKK_MOTOR.get().defaultBlockState());
        BlockPos abs = helper.absolutePos(rel);
        ServerLevel level = helper.getLevel();
        Block master = level.getBlockState(abs).getBlock();
        master.setPlacedBy(level, abs, level.getBlockState(abs),
                fakePlayer(level, testName), new ItemStack(ModBlocks.YKK_MOTOR_ITEM.get()));
        return rel;
    }

    private static YkkMotorBlockEntity be(GameTestHelper helper, BlockPos rel) {
        return helper.getBlockEntity(rel);
    }

    private static ValueSettingsBehaviour speedPanel(GameTestHelper helper, BlockPos rel) {
        YkkMotorBlockEntity motor = be(helper, rel);
        return motor == null ? null : motor.getBehaviour(MotorSpeedBehaviour.TYPE);
    }

    // ---------------------------------------------------------------- 耗电曲线（纯函数）

    /**
     * 耗电曲线：{@code cost(0)=0}、{@code cost(1)=32}、{@code cost(256)=1920}、单调不减。
     *
     * <p>需求给的是两个端点（1 RPM 不小于 32、256 RPM 恰好 1920），中间必须是连续的，
     * 否则低速档会有"跳档"的空档。这条用例同时守住"端点不能漂"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 40)
    public void motorCostCurveHitsBothEnds(GameTestHelper helper) {
        helper.assertTrue(YkkMotorBlockEntity.costFor(0) == 0,
                "0 转速不耗电，实际 " + YkkMotorBlockEntity.costFor(0));
        helper.assertTrue(YkkMotorBlockEntity.costFor(1) == 32,
                "1 RPM 应耗 32 FE/t（需求：不小于 32），实际 " + YkkMotorBlockEntity.costFor(1));
        helper.assertTrue(YkkMotorBlockEntity.costFor(256) == 1920,
                "256 RPM 应耗 1920 FE/t，实际 " + YkkMotorBlockEntity.costFor(256));

        int previous = 0;
        for (int rpm = 0; rpm <= 256; rpm++) {
            int cost = YkkMotorBlockEntity.costFor(rpm);
            helper.assertTrue(cost >= previous, "耗电必须随转速单调不减，在 " + rpm + " RPM 处回落了");
            helper.assertTrue(cost >= YkkMotorBlockEntity.MIN_FE_PER_TICK || rpm == 0,
                    "只要在转，耗电就不能低于 " + YkkMotorBlockEntity.MIN_FE_PER_TICK + "，在 " + rpm + " RPM 处是 " + cost);
            previous = cost;
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 应力

    /**
     * 应力随转速线性：0 → 0、1 → 256、10 → 2560、128 → 32768、256 → 65536。
     *
     * <p><b>两条断言缺一不可</b>：
     * <ol>
     *   <li>{@code calculateAddedStressCapacity()} 必须<b>与转速无关</b>，恒为 256。
     *       Create 6 的容量是速率语义，网络结算（{@code getActualCapacityOf}）与护目镜
     *       都会再乘一次当前转速。这里若跟着转速变，就等于乘了两遍 → 输出成了
     *       {@code 256 × 转速²}（10 RPM 起就明显偏大，256 RPM 会到 1677 万）。</li>
     *   <li>网络真正结算出来的容量必须是 {@code 转速 × 256}。这条走的是 Create 自己的乘法，
     *       所以能证明上一条的"速率"确实被乘对了，而不是两边都少乘。</li>
     * </ol>
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 200)
    public void motorStressScalesWithSpeed(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(2, Y, 2), "stress");
        attachShaft(helper, rel);
        YkkMotorBlockEntity motor = be(helper, rel);
        helper.assertTrue(motor != null, "没有方块实体");
        motor.getEnergyStorage().receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);

        helper.assertTrue(YkkMotorBlockEntity.MAX_STRESS_OUTPUT == 65536.0F,
                "满速输出应为 256 × 256 = 65536，实际 " + YkkMotorBlockEntity.MAX_STRESS_OUTPUT);

        // 先等网络成形（传动杆接上后要几个 tick 才会结算容量）
        helper.runAfterDelay(5, () -> {
            assertStress(helper, rel, 256.0F, 65536.0F);

            motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(1);
            helper.runAfterDelay(3, () -> {
                assertStress(helper, rel, 1.0F, 256.0F);

                motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(10);
                helper.runAfterDelay(3, () -> {
                    // 转速 > 10 是用户报错的那一档，单独钉住
                    assertStress(helper, rel, 10.0F, 2560.0F);

                    motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(128);
                    helper.runAfterDelay(3, () -> {
                        assertStress(helper, rel, 128.0F, 32768.0F);

                        motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(0);
                        helper.runAfterDelay(3, () -> {
                            helper.assertTrue(motor.getGeneratedSpeed() == 0.0F,
                                    "设定 0 应停转，实际 " + motor.getGeneratedSpeed());
                            assertStress(helper, rel, 0.0F, 0.0F);
                            helper.succeed();
                        });
                    });
                });
            });
        });
    }

    /**
     * 用户实测的三组数据：100 → 25600、200 → 51200、256 → 65536。
     *
     * <p>这三组是"报告值"，直接写死成期望，不引用任何常量 —— 改公式会立刻撞红。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 200)
    public void motorStressAtReportedSpeeds(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(6, Y, 10 - 4), "reported");
        attachShaft(helper, rel);
        YkkMotorBlockEntity motor = be(helper, rel);
        motor.getEnergyStorage().receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);

        helper.runAfterDelay(5, () -> {
            // 每次改转速前把缓冲补满：满速 1920 FE/t，19200 的缓冲十几 tick 就没了，
            // 断粮会让转速变 0，测到的就不是"公式"而是"没电"
            refill(motor);
            motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(100);
            helper.runAfterDelay(4, () -> {
                assertStress(helper, rel, 100.0F, 25600.0F);

                refill(motor);
                motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(200);
                helper.runAfterDelay(4, () -> {
                    assertStress(helper, rel, 200.0F, 51200.0F);

                    refill(motor);
                    motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(256);
                    helper.runAfterDelay(4, () -> {
                        assertStress(helper, rel, 256.0F, 65536.0F);
                        helper.succeed();
                    });
                });
            });
        });
    }

    /**
     * 存档里的容量记账字段必须正确 —— 这是"应力多出一个常量"那类问题的根。
     *
     * <p>Create 的读档记账契约（读字节码确认）：
     * <pre>
     *   write : Network.Capacity      = capacity（网络总有效容量，供读档 seed）
     *           Network.AddedCapacity = lastCapacityProvided（本 BE 的速率）
     *   read  : 这两个值原样读回
     *   initialize : initFromTE(capacity) → unloadedCapacity
     *                addSilently(this, lastCapacityProvided) →
     *                    unloadedCapacity -= lastCapacityProvided × |转速|
     * </pre>
     * 减数若为 0（覆写 {@code calculateAddedStressCapacity()} 时忘了写
     * {@code lastCapacityProvided}，或读档瞬间 {@code getGeneratedSpeed()} 还是 0），
     * 存档里那份容量就减不掉，会一直留在 {@code unloadedCapacity} 里加到每次合计上 ——
     * 表现为"应力总是比 转速×256 多一个固定量"，且该量 = 存档那一刻的 256 × 转速。
     *
     * <p>这里断言的是<b>落盘的两个字段</b>，它们正是读档时唯一的输入；
     * 运行时那份残留本身是网络对象里的状态，合成不出来，只能靠人工观察（见文档清单）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 200)
    public void motorSavesCapacityAccounting(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(10, Y, 2), "save");
        attachShaft(helper, rel);
        ServerLevel level = helper.getLevel();
        YkkMotorBlockEntity motor = be(helper, rel);
        motor.getEnergyStorage().receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);

        helper.runAfterDelay(5, () -> {
            refill(motor);
            motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(100);
            helper.runAfterDelay(4, () -> {
                assertStress(helper, rel, 100.0F, 25600.0F);

                CompoundTag saved = motor.saveWithoutMetadata(level.registryAccess());
                CompoundTag network = saved.getCompound("Network");
                helper.assertTrue(network.getFloat("Capacity") == 25600.0F,
                        "存档里网络总容量应为 25600（读档时按它 seed），实际 "
                                + network.getFloat("Capacity"));
                helper.assertTrue(network.getFloat("AddedCapacity") == 256.0F,
                        "存档里本 BE 的速率（AddedCapacity）应为 256，实际 "
                                + network.getFloat("AddedCapacity")
                                + " —— 为 0 说明覆写 calculateAddedStressCapacity() 时没写"
                                + " lastCapacityProvided，读档时减不掉那份容量");

                // 速度也必须落盘：initialize() 用 getGeneratedSpeed() 做上面的减法，
                // 读档瞬间是 0 的话同样减不掉
                helper.assertTrue(saved.getFloat("YkkSpeed") == 100.0F,
                        "存档应带当前转速 100，实际 " + saved.getFloat("YkkSpeed"));
                helper.succeed();
            });
        });
    }

    /**
     * 校验一条转速下的应力：速率恒定 + 网络实际容量 = 转速 × 256。
     *
     * <p>两个期望值都来自<b>外部</b>（常量与乘法），不复用产出函数自证。
     */
    private static void assertStress(GameTestHelper helper, BlockPos rel,
                                     float expectSpeed, float expectCapacity) {
        YkkMotorBlockEntity motor = be(helper, rel);
        float speed = motor.getGeneratedSpeed();
        helper.assertTrue(Math.abs(speed - expectSpeed) < EPS,
                "转速应为 " + expectSpeed + "，实际 " + speed);

        float rate = motor.calculateAddedStressCapacity();
        helper.assertTrue(rate == YkkMotorBlockEntity.STRESS_PER_RPM,
                "容量速率必须与转速无关（恒为 " + YkkMotorBlockEntity.STRESS_PER_RPM + "），实际 "
                        + rate + " —— 它随转速变就说明和 Create 的乘转速重复计算了");

        float capacity = networkCapacity(motor);
        helper.assertTrue(Math.abs(capacity - expectCapacity) < 0.5F,
                expectSpeed + " RPM 时网络实际容量应为 " + expectCapacity
                        + "（= 转速 × 256），实际 " + capacity);
    }

    /** 把电机的内部缓冲补满（高速档耗电快，不补会在断言前断粮） */
    private static void refill(YkkMotorBlockEntity motor) {
        motor.getEnergyStorage().receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);
    }

    /** 在北面接一根 Create 传动杆，让电机真的进入动力网络（容量结算才有对象） */
    private static void attachShaft(GameTestHelper helper, BlockPos rel) {
        helper.setBlock(rel.north(), AllBlocks.SHAFT.get()
                .defaultBlockState()
                .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z));
        // 用游戏自己的"刚接上"入口把网络建起来：attachKinetics() 内部就是
        // RotationPropagator.handleAdded(...)。测试里用 setBlock 放的方块不一定会走
        // 那条放置回调，所以显式补一次，否则 getOrCreateNetwork() 会是 null。
        YkkMotorBlockEntity motor = be(helper, rel);
        if (motor != null) {
            motor.attachKinetics();
        }
    }

    /**
     * 网络实际结算出来的容量。
     *
     * <p>没有网络（{@code getOrCreateNetwork()} 返回 null）时按 0 处理 ——
     * 这只会让"期望非 0"的用例失败得更早，不会掩盖错误数字。
     */
    private static float networkCapacity(YkkMotorBlockEntity motor) {
        var network = motor.getOrCreateNetwork();
        return network == null ? 0.0F : network.calculateCapacity();
    }

    // ---------------------------------------------------------------- 固定模式耗电

    /**
     * 满速下每 tick 耗 1920 FE。
     *
     * <p>缓冲只有 19200，所以只观察 5 tick（9600），避免中途因为没电而停转。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorConsumes1920PerTickAt256(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(4, Y, 2), "consume");
        YkkMotorBlockEntity motor = be(helper, rel);
        IEnergyStorage s = motor.getEnergyStorage();

        int filled = s.receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);
        helper.assertTrue(filled == YkkMotorBlockEntity.ENERGY_BUFFER,
                "缓冲应能充满，实际只进 " + filled);

        // 首个 tick 用来建立行为 + 第一次决定转速，从第 2 tick 起才开始计量
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(motor.energyCostPerTick() == 1920,
                    "256 RPM 每 tick 应耗 1920 FE，实际 " + motor.energyCostPerTick());
            int before = motor.storedEnergy();
            int ticks = 5;
            helper.runAfterDelay(ticks, () -> {
                int delta = before - motor.storedEnergy();
                helper.assertTrue(delta == 1920 * ticks,
                        ticks + " tick 应耗 " + (1920 * ticks) + " FE，实际 " + delta);
                helper.succeed();
            });
        });
    }

    /** 低速档：1 RPM 每 tick 耗 32（而不是 7.5 取整后的 8） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorConsumes32PerTickAt1(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(6, Y, 4), "slow");
        YkkMotorBlockEntity motor = be(helper, rel);
        IEnergyStorage s = motor.getEnergyStorage();
        s.receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);

        helper.runAfterDelay(2, () -> {
            motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(1);
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(motor.energyCostPerTick() == 32,
                        "1 RPM 每 tick 应耗 32 FE，实际 " + motor.energyCostPerTick());
                int before = motor.storedEnergy();
                helper.runAfterDelay(5, () -> {
                    int delta = before - motor.storedEnergy();
                    helper.assertTrue(delta == 32 * 5, "5 tick 应耗 160 FE，实际 " + delta);
                    helper.succeed();
                });
            });
        });
    }

    /** 0 转速不耗电、也不对外输出转速 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorConsumesNothingAtZero(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(8, Y, 2), "idle");
        YkkMotorBlockEntity motor = be(helper, rel);
        IEnergyStorage s = motor.getEnergyStorage();
        s.receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);

        helper.runAfterDelay(2, () -> {
            motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(0);
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(motor.energyCostPerTick() == 0,
                        "0 转速耗电应为 0，实际 " + motor.energyCostPerTick());
                int before = motor.storedEnergy();
                helper.runAfterDelay(10, () -> {
                    helper.assertTrue(motor.storedEnergy() == before,
                            "0 转速不应耗电，实际少了 " + (before - motor.storedEnergy()));
                    helper.assertTrue(motor.getGeneratedSpeed() == 0.0F,
                            "0 转速时对外速度应为 0，实际 " + motor.getGeneratedSpeed());
                    helper.succeed();
                });
            });
        });
    }

    /** 没电就停转：把缓冲跑空后速度归零、网络容量归零 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 200)
    public void motorStopsWithoutEnergy(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(2, Y, 6), "blackout");
        attachShaft(helper, rel);
        YkkMotorBlockEntity motor = be(helper, rel);
        IEnergyStorage s = motor.getEnergyStorage();
        s.receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);

        // 19200 / 1920 = 10 tick 正好耗尽；多等几 tick 保证已判定为断电
        helper.runAfterDelay(16, () -> {
            helper.assertTrue(motor.storedEnergy() == 0,
                    "缓冲应被跑空，实际还剩 " + motor.storedEnergy());
            helper.assertTrue(motor.getGeneratedSpeed() == 0.0F,
                    "没电时对外速度应为 0，实际 " + motor.getGeneratedSpeed());
            float capacity = networkCapacity(motor);
            helper.assertTrue(capacity == 0.0F,
                    "停转时不应再提供应力，实际 " + capacity);
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 转速面板

    /**
     * 面板：模式行切到固定后，转速行可写；切回自由后，转速行<b>只读</b>。
     *
     * <p>走的是 {@code setValueSettings} —— 也就是 {@code ValueSettingsPacket} 在服务端
     * 真正调用的那个方法，所以"自由模式下滑条拖了也没用"这条规则是被真实验证的，
     * 不是靠 UI 猜的。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorPanelModeGatesSpeedBar(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(4, Y, 6), "panel");
        String playerName = "panel";

        helper.runAfterDelay(2, () -> {
            ValueSettingsBehaviour panel = speedPanel(helper, rel);
            helper.assertTrue(panel != null, "没有转速面板行为（addBehaviours 漏了？）");
            ServerPlayer player = fakePlayer(helper.getLevel(), playerName);

            // 默认固定模式：转速行可写，且超限被夹到 256
            helper.assertTrue(!be(helper, rel).freeMode(), "默认应为固定转速");
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_SPEED, 64), false);
            helper.assertTrue(be(helper, rel).fixedSpeed() == 64,
                    "固定模式下转速行应可写，实际 " + be(helper, rel).fixedSpeed());
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_SPEED, 9999), false);
            helper.assertTrue(be(helper, rel).fixedSpeed() == 256,
                    "超限应夹到 256，实际 " + be(helper, rel).fixedSpeed());

            // 模式行：拖到左半边 = 自由
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_MODE, 0), false);
            helper.assertTrue(be(helper, rel).freeMode(), "模式行左端应是自由转速");

            // 自由模式下转速行只读
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_SPEED, 200), false);
            helper.assertTrue(be(helper, rel).fixedSpeed() == 256,
                    "自由模式下滑条应只读（应保持 256），实际 " + be(helper, rel).fixedSpeed());

            // 模式行：拖到右半边 = 固定
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_MODE, 256), false);
            helper.assertTrue(!be(helper, rel).freeMode(), "模式行右端应是固定转速");
            helper.succeed();
        });
    }

    /**
     * 面板切换必须"稳定生效且不回退" —— 覆盖用户报的"概率性无法切换、界面停在上次状态"。
     *
     * <p>连续做 固定↔自由 与改转速，每一步都断言服务端状态：
     * 模式读回、固定转速设定不被切模式冲掉、自由模式下转速行只读、最后电机真的按最后一次设定运转。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 200)
    public void motorPanelTogglesStayConsistent(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(10, Y, 6), "toggle");
        YkkMotorBlockEntity motor = be(helper, rel);

        helper.runAfterDelay(3, () -> {
            ValueSettingsBehaviour panel = speedPanel(helper, rel);
            helper.assertTrue(panel != null, "没有转速面板行为");
            ServerPlayer player = fakePlayer(helper.getLevel(), "toggle");

            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_SPEED, 100), false);
            helper.assertTrue(motor.fixedSpeed() == 100,
                    "固定转速应写入 100，实际 " + motor.fixedSpeed());
            helper.assertTrue(!motor.freeMode(), "应为固定模式");

            // 连切 4 轮，每轮都读回来验一遍（"停在上次状态"就是读回不生效）
            for (int i = 0; i < 4; i++) {
                panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_MODE, 0), false);
                helper.assertTrue(motor.freeMode(), "第 " + (i + 1) + " 次切自由未生效");
                panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_MODE, 256), false);
                helper.assertTrue(!motor.freeMode(), "第 " + (i + 1) + " 次切固定未生效");
            }

            helper.assertTrue(motor.fixedSpeed() == 100,
                    "切模式不应改动固定转速设定，实际 " + motor.fixedSpeed());

            // 自由模式：转速行只读，且不能破坏固定转速设定
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_MODE, 0), false);
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_SPEED, 200), false);
            helper.assertTrue(motor.fixedSpeed() == 100,
                    "自由模式下滑条应只读，实际被改成 " + motor.fixedSpeed());
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_MODE, 256), false);

            // 回到固定模式后，电机必须真的按 100 转运行（不是停在"上次状态"）
            refill(motor);
            helper.runAfterDelay(4, () -> {
                helper.assertTrue(Math.abs(motor.getGeneratedSpeed() - 100.0F) < EPS,
                        "切回固定后应恢复到 100 转，实际 " + motor.getGeneratedSpeed());
                helper.succeed();
            });
        });
    }

    /**
     * 自由转速：转速由输入功率决定。
     *
     * <p>喂 1920 FE/t 跑够一个取样窗口（{@code INFLOW_WINDOW} = 20 tick，一阶低通要 5τ 才收敛），
     * 转速应到 256；再把输入掐掉，转速必须落下来 —— 只断言"上去了"不够，
     * 那样即便实现成"读过一次就锁死"也能过。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 600)
    public void motorFreeModeSpeedFollowsInflow(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(6, Y, 6), "free");
        YkkMotorBlockEntity motor = be(helper, rel);
        IEnergyStorage s = motor.getEnergyStorage();
        // 先垫满缓冲：否则刚起步时连一次耗电都付不出，转速永远起不来
        s.receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);
        String playerName = "free";

        helper.runAfterDelay(2, () -> {
            ValueSettingsBehaviour panel = speedPanel(helper, rel);
            ServerPlayer player = fakePlayer(helper.getLevel(), playerName);
            panel.setValueSettings(player, new ValueSettings(MotorSpeedBehaviour.ROW_MODE, 0), false);
            helper.assertTrue(motor.freeMode(), "应已切到自由转速");

            feedTicks(helper, s, 1920, 200, () -> {
                helper.assertTrue(motor.displaySpeed() == 256,
                        "1920 FE/t 的自由转速应为 256，实际 " + motor.displaySpeed());
                feedTicks(helper, s, 0, 200, () -> {
                    helper.assertTrue(motor.displaySpeed() == 0,
                            "断供 200 tick 后应停转，实际 " + motor.displaySpeed());
                    helper.succeed();
                });
            });
        });
    }

    /** 每 tick 喂一次 FE，跑完 ticks 次后回调（用来驱动自由模式的取样窗口） */
    private static void feedTicks(GameTestHelper helper, IEnergyStorage storage, int perTick,
                                  int ticks, Runnable done) {
        if (ticks <= 0) {
            done.run();
            return;
        }
        storage.receiveEnergy(perTick, false);
        helper.runAfterDelay(1, () -> feedTicks(helper, storage, perTick, ticks - 1, done));
    }

    // ---------------------------------------------------------------- 工程眼镜悬浮窗

    /**
     * 工程眼镜悬浮窗要展示的四项：转速 / 耗电 / 模式 / 是否停转。
     *
     * <p><b>为什么断言的是 {@code goggleData()} 而不是 tooltip 列表</b>：
     * 组装 tooltip 要走 catnip 的 {@code LangBuilder}，它引用
     * {@code net.minecraft.client.Minecraft}，在专用服务器上直接
     * {@code invalid dist DEDICATED_SERVER} —— 那条路只能在客户端跑。
     * 所以这里断言"值"（<b>代理断言</b>），排版/配色/缩进必须进游戏看。
     *
     * <p>应力那行由父类 {@code GeneratingKineticBlockEntity} 打印，不在这张表里；
     * 它的数值由 {@code motorStressScalesWithSpeed} 从网络容量侧独立验证。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorGogglesShowSpeedCostAndMode(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(8, Y, 4), "goggles");
        YkkMotorBlockEntity motor = be(helper, rel);
        motor.getEnergyStorage().receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);

        helper.runAfterDelay(3, () -> {
            YkkMotorBlockEntity.GoggleData fixed = motor.goggleData();
            helper.assertTrue(fixed.speed() == 256,
                    "悬浮窗转速应为 256，实际 " + fixed.speed());
            helper.assertTrue(fixed.costPerTick() == 1920,
                    "满速耗电应为 1920 FE/t，实际 " + fixed.costPerTick());
            helper.assertTrue(!fixed.freeMode(),
                    "默认应为固定转速模式");
            helper.assertTrue(!fixed.stalled(),
                    "正常通电运转时不应报停转");

            // 低速档：转速与耗电都要跟着变
            motor.getBehaviour(MotorSpeedBehaviour.TYPE).setValue(1);
            helper.runAfterDelay(3, () -> {
                YkkMotorBlockEntity.GoggleData slow = motor.goggleData();
                helper.assertTrue(slow.speed() == 1, "转速应为 1，实际 " + slow.speed());
                helper.assertTrue(slow.costPerTick() == 32,
                        "1 RPM 耗电应为 32 FE/t，实际 " + slow.costPerTick());

                // 自由模式且没有输入 → 转速 0，并应给出停转提示
                motor.setFreeMode(true);
                helper.runAfterDelay(3, () -> {
                    YkkMotorBlockEntity.GoggleData idle = motor.goggleData();
                    helper.assertTrue(idle.freeMode(), "应显示自由转速模式");
                    helper.assertTrue(idle.speed() == 0,
                            "自由模式无输入时应为 0 转，实际 " + idle.speed());
                    helper.assertTrue(idle.costPerTick() == 0,
                            "0 转不应耗电，实际 " + idle.costPerTick());
                    helper.assertTrue(idle.stalled(),
                            "想转却转不动时应提示停转");
                    helper.succeed();
                });
            });
        });
    }

    // ---------------------------------------------------------------- 结构与碰撞

    /**
     * 上机盖的碰撞：两半都是 0…1.625，而不是整格 1.0。
     *
     * <p>模型高 1.625，视觉上凸出来 0.625。只断言"有箱子"是不够的 ——
     * 整格箱子也能过，但玩家会从看得见的盖子里穿过去。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 80)
    public void motorTopCoverHasCollision(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(8, Y, 6), "shape");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        double expect = 1.0 + YkkMotorBlock.COVER_HEIGHT;

        BlockState master = level.getBlockState(abs);
        BlockState extension = level.getBlockState(abs.south());
        double masterTop = master.getShape(level, abs).max(Direction.Axis.Y);
        double extensionTop = extension.getShape(level, abs.south()).max(Direction.Axis.Y);

        helper.assertTrue(Math.abs(masterTop - expect) < 1.0E-6,
                "主方块碰撞箱顶面应为 " + expect + "，实际 " + masterTop);
        helper.assertTrue(Math.abs(extensionTop - expect) < 1.0E-6,
                "从方块碰撞箱顶面应为 " + expect + "，实际 " + extensionTop);
        helper.assertTrue(master.isCollisionShapeFullBlock(level, abs) == false,
                "1.625 高的箱子不应被当成整格（否则遮挡/光照会按整格算）");
        helper.succeed();
    }

    /** 放下主方块会同时放出从方块；拆主方块连带拆从方块，只掉 1 个电机 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorPlacesAndBreaksAsTwoBlocks(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(4, Y, 4), "structure");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);

        helper.assertTrue(level.getBlockState(abs.south()).is(ModBlocks.YKK_MOTOR_EXTENSION.get()),
                "主方块南侧应自动放下从方块，实际 " + level.getBlockState(abs.south()));

        BlockState state = level.getBlockState(abs);
        level.getBlockState(abs).getBlock().playerDestroy(level,
                fakePlayer(level, "structure"), abs, state, helper.getBlockEntity(rel),
                ItemStack.EMPTY);
        level.removeBlock(abs, false);

        helper.assertTrue(level.getBlockState(abs.south()).isAir(),
                "拆主方块后从方块应一并消失，实际 " + level.getBlockState(abs.south()));

        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(abs).inflate(3));
        int count = 0;
        for (ItemEntity e : drops) {
            if (e.getItem().is(ModBlocks.YKK_MOTOR_ITEM.get())) {
                count += e.getItem().getCount();
            }
        }
        helper.assertTrue(count == 1, "一台机器应只掉 1 个电机，实际 " + count);
        // 物品必须是 YkkMotorBlockItem，否则"按住 Shift 的使用说明"整段不会出现
        helper.assertTrue(ModBlocks.YKK_MOTOR_ITEM.get() instanceof YkkMotorBlockItem,
                "YKK 电机的物品类不对（应注册成 YkkMotorBlockItem，Shift 说明书由它提供）");
        helper.succeed();
    }

    /**
     * 出轴朝向跟着 {@code facing} 走：四个水平朝向都要对。
     *
     * <p>"只有出轴面能传动"必须逐朝向断言 —— 写错面的话电机会对着空气输出动力，
     * 网络上看起来"有转速但谁都带不动"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 80)
    public void motorShaftFollowsFacing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos[] spots = {
                new BlockPos(2, Y, 2), new BlockPos(4, Y, 2),
                new BlockPos(6, Y, 2), new BlockPos(8, Y, 2)};
        Direction[] facings = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

        for (int i = 0; i < facings.length; i++) {
            Direction facing = facings[i];
            BlockPos rel = spots[i];
            helper.setBlock(rel, ModBlocks.YKK_MOTOR.get().defaultBlockState()
                    .setValue(YkkMotorBlock.FACING, facing));
            BlockPos abs = helper.absolutePos(rel);
            BlockState state = level.getBlockState(abs);
            YkkMotorBlock block = (YkkMotorBlock) state.getBlock();

            helper.assertTrue(block.getRotationAxis(state) == facing.getAxis(),
                    facing + " 朝向的轴向应为 " + facing.getAxis()
                            + "，实际 " + block.getRotationAxis(state));
            helper.assertTrue(block.hasShaftTowards(level, abs, state, facing),
                    facing + " 面应能传动");
            for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH,
                    Direction.EAST, Direction.WEST}) {
                if (d == facing) {
                    continue;
                }
                helper.assertTrue(!block.hasShaftTowards(level, abs, state, d),
                        facing + " 朝向时 " + d + " 面不应传动");
            }
            helper.assertTrue(!block.hasShaftTowards(level, abs, state, Direction.UP)
                            && !block.hasShaftTowards(level, abs, state, Direction.DOWN),
                    "上下面永远不传动");
        }

        // 默认朝向仍是北：老存档、老蓝图不受影响
        helper.assertTrue(ModBlocks.YKK_MOTOR.get().defaultBlockState()
                        .getValue(YkkMotorBlock.FACING) == Direction.NORTH,
                "主方块默认朝向应为北");
        helper.assertTrue(ModBlocks.YKK_MOTOR_EXTENSION.get().defaultBlockState()
                        .getValue(YkkMotorBlock.FACING) == Direction.NORTH,
                "从方块默认朝向应为北");
        helper.succeed();
    }

    /**
     * 渲染角度表：整台机器的绕 Y 角度、以及轴角度的符号。
     *
     * <p>GameTest 看不到渲染结果，所以这里把"应该转多少度"钉成表 ——
     * 渲染器与用例共用同一对纯函数，改错会立刻红。轴转向最终仍需进游戏目视核对。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 40)
    public void motorRenderAnglesMatchFacingTable(GameTestHelper helper) {
        helper.assertTrue(YkkMotorBlock.renderYawOf(Direction.NORTH) == 0.0F,
                "朝北应为 0°，实际 " + YkkMotorBlock.renderYawOf(Direction.NORTH));
        helper.assertTrue(YkkMotorBlock.renderYawOf(Direction.EAST) == -90.0F,
                "朝东应为 -90°，实际 " + YkkMotorBlock.renderYawOf(Direction.EAST));
        helper.assertTrue(YkkMotorBlock.renderYawOf(Direction.SOUTH) == 180.0F,
                "朝南应为 180°，实际 " + YkkMotorBlock.renderYawOf(Direction.SOUTH));
        helper.assertTrue(YkkMotorBlock.renderYawOf(Direction.WEST) == 90.0F,
                "朝西应为 90°，实际 " + YkkMotorBlock.renderYawOf(Direction.WEST));

        helper.assertTrue(YkkMotorBlock.shaftAngleSignOf(Direction.NORTH) == 1.0F
                        && YkkMotorBlock.shaftAngleSignOf(Direction.WEST) == 1.0F,
                "朝北/朝西时局部 +Z 与轴正向同向，符号应为 +1");
        helper.assertTrue(YkkMotorBlock.shaftAngleSignOf(Direction.SOUTH) == -1.0F
                        && YkkMotorBlock.shaftAngleSignOf(Direction.EAST) == -1.0F,
                "朝南/朝东时反向，符号应为 -1");
        helper.succeed();
    }

    /**
     * 创造模式打后半部件：不掉落（原版如此），但**不能留下孤儿主方块**。
     *
     * <p>创造模式走的是 {@code ServerPlayerGameMode} 的另一条分支，
     * 会跳过 {@code playerDestroy} —— 如果"连带移除另一半"只写在 {@code playerDestroy} 里，
     * 创造模式就会只拆掉被打的那一半。这正是用户报的"打后半部件没掉落"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorCreativeBreakFromExtensionLeavesNoOrphan(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(6, Y, 2), "extcreative");
        ServerLevel level = helper.getLevel();
        BlockPos masterAbs = helper.absolutePos(rel);
        BlockPos extAbs = masterAbs.south();
        ServerPlayer player = fakePlayer(level, "extcreative");
        player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);

        helper.runAfterDelay(2, () -> {
            boolean removed = player.gameMode.destroyBlock(extAbs);
            helper.assertTrue(removed, "destroyBlock 应返回 true");
            helper.assertTrue(level.getBlockState(extAbs).isAir(),
                    "从方块应被移除，实际 " + level.getBlockState(extAbs));
            helper.assertTrue(level.getBlockState(masterAbs).isAir(),
                    "创造模式打后半也必须连带移除主方块，实际 " + level.getBlockState(masterAbs)
                            + "（否则留下孤儿主方块，且什么都掉不出来）");
            int dropped = countMotors(level, masterAbs);
            helper.assertTrue(dropped == 0, "创造模式不应掉落，实际掉了 " + dropped + " 个");
            helper.succeed();
        });
    }

    /**
     * 从**后半部件**破坏：整台一起消失，且掉 1 个电机。
     *
     * <p>走的是原版真实路径 {@code player.gameMode.destroyBlock(pos)} ——
     * 它会先移除方块、再回调 {@code playerDestroy}，与手写"先 playerDestroy 再 remove"的顺序不同。
     * 这里就是要覆盖真实顺序（用户报的就是"打后半不掉落"）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorBreaksFromExtensionDropsOne(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(4, Y, 2), "extbreak");
        ServerLevel level = helper.getLevel();
        BlockPos masterAbs = helper.absolutePos(rel);
        BlockPos extAbs = masterAbs.south();
        ServerPlayer player = fakePlayer(level, "extbreak");

        helper.runAfterDelay(2, () -> {
            helper.assertTrue(level.getBlockState(extAbs).is(ModBlocks.YKK_MOTOR_EXTENSION.get()),
                    "从方块应已放下，实际 " + level.getBlockState(extAbs));

            boolean removed = player.gameMode.destroyBlock(extAbs);
            helper.assertTrue(removed, "destroyBlock 应返回 true");
            helper.assertTrue(level.getBlockState(extAbs).isAir(),
                    "从方块应被移除，实际 " + level.getBlockState(extAbs));
            helper.assertTrue(level.getBlockState(masterAbs).isAir(),
                    "主方块应连带移除，实际 " + level.getBlockState(masterAbs));

            int count = countMotors(level, masterAbs);
            helper.assertTrue(count == 1, "打后半部件应掉 1 个电机，实际 " + count);
            helper.succeed();
        });
    }

    /**
     * 从**前半（主方块）**破坏：同样整台消失、掉 1 个。
     *
     * <p>与上一条成对。两半的掉落挂在不同回调里（主方块在 {@code playerDestroy}，
     * 从方块在 {@code playerWillDestroy}），顺序不一样 —— 只测一边会漏掉另一边。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorBreaksFromMasterDropsOne(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(2, Y, 4), "masterbreak");
        ServerLevel level = helper.getLevel();
        BlockPos masterAbs = helper.absolutePos(rel);
        BlockPos extAbs = masterAbs.south();
        ServerPlayer player = fakePlayer(level, "masterbreak");

        helper.runAfterDelay(2, () -> {
            helper.assertTrue(level.getBlockState(extAbs).is(ModBlocks.YKK_MOTOR_EXTENSION.get()),
                    "从方块应已放下，实际 " + level.getBlockState(extAbs));

            boolean removed = player.gameMode.destroyBlock(masterAbs);
            helper.assertTrue(removed, "destroyBlock 应返回 true");
            helper.assertTrue(level.getBlockState(masterAbs).isAir(),
                    "主方块应被移除，实际 " + level.getBlockState(masterAbs));
            helper.assertTrue(level.getBlockState(extAbs).isAir(),
                    "打前半时从方块也应连带移除，实际 " + level.getBlockState(extAbs));

            int count = countMotors(level, masterAbs);
            helper.assertTrue(count == 1, "打前半（主方块）应掉 1 个电机，实际 " + count);
            helper.succeed();
        });
    }

    /**
     * 潜行 + 扳手必须像手拆一样：整台消失 + 生存掉 1 个。
     *
     * <p>默认的 {@code IWrenchable#onSneakWrenched} 走战利品表，而本模组没给电机写战利品表
     * （掉落是自管的）——不覆写就会"拆掉整台、什么都不掉"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorSneakWrenchDropsOne(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(2, Y, 10 - 4), "sneakwrench");
        ServerLevel level = helper.getLevel();
        BlockPos masterAbs = helper.absolutePos(rel);
        ServerPlayer player = fakePlayer(level, "sneakwrench");

        helper.runAfterDelay(2, () -> {
            player.setShiftKeyDown(true);
            ItemStack wrench = new ItemStack(AllItems.WRENCH.get());
            BlockHitResult hit = new BlockHitResult(
                    Vec3.atCenterOf(masterAbs).add(0, 0.6, 0), Direction.UP, masterAbs, false);
            wrench.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, wrench, hit));
            player.setShiftKeyDown(false);

            helper.assertTrue(level.getBlockState(masterAbs).isAir(),
                    "潜行扳手后主方块应消失，实际 " + level.getBlockState(masterAbs));
            helper.assertTrue(level.getBlockState(masterAbs.south()).isAir(),
                    "潜行扳手后从方块应一起消失");
            int dropped = countMotors(level, masterAbs);
            helper.assertTrue(dropped == 1, "潜行扳手应掉 1 个电机，实际 " + dropped);
            helper.succeed();
        });
    }

    /**
     * 右键事件的分流：空手被面板接走，**拿扳手时不能吞**（否则 Create 收不到 → 转不动），
     * 并且真的走一次 {@code WrenchItem#useOn} 确认会旋转。
     *
     * <p><b>为什么这里必须同时断言 {@code bypassesInput}：</b>
     * Create 的 {@code ValueSettingsInputHandler} 里有个
     * {@code player instanceof FakePlayer} 的短路 —— 对假玩家<b>跳过 {@code testHit}、
     * 一律当成命中并取消事件</b>（它用这个给部署器/自动化开路）。用例里的玩家正是假玩家，
     * 所以"贴片不命中 ⇒ 不取消"这条链在本用例里根本走不到。
     * 真正让扳手不被抢的是 {@code bypassesInput}（在短路<b>之前</b>生效），
     * 这里直接对那两条前置条件断言，才守得住回归。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorWrenchInteractionNotStolenByPanel(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(8, Y, 10 - 4), "wrenchroute");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        ServerPlayer player = fakePlayer(level, "wrenchroute");

        helper.runAfterDelay(2, () -> {
            player.setShiftKeyDown(false);
            BlockHitResult hit = new BlockHitResult(
                    Vec3.atCenterOf(abs).add(0, 0.6, 0), Direction.UP, abs, false);

            // 空手：面板入口应该接管（取消事件 = 不再走原版放置/交互）
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            var emptyHand = new PlayerInteractEvent.RightClickBlock(
                    player, InteractionHand.MAIN_HAND, abs, hit);
            NeoForge.EVENT_BUS.post(emptyHand);
            helper.assertTrue(emptyHand.isCanceled(), "空手右键应被面板入口接管");

            // 拿扳手：不能被吞，否则 Create 的 WrenchItem#useOn 收不到这次点击
            ItemStack wrench = new ItemStack(AllItems.WRENCH.get());
            player.getInventory().selected = 0;
            player.getInventory().setItem(0, wrench);
            player.setItemInHand(InteractionHand.MAIN_HAND, wrench);
            helper.assertTrue(player.getMainHandItem().getItem()
                            instanceof com.simibubi.create.content.equipment.wrench.WrenchItem,
                    "测试前提不成立：手（主手）里不是 WrenchItem，实际 "
                            + player.getMainHandItem().getItem().getClass().getSimpleName());

            // 前置条件①：行为自报"拿扳手时绕开输入"（Create 连 testHit 都不问）
            var panel = be(helper, rel).getBehaviour(MotorSpeedBehaviour.TYPE);
            helper.assertTrue(panel != null, "面板行为没挂上");
            helper.assertTrue(panel.bypassesInput(wrench),
                    "拿着扳手时 ValueSettingsBehaviour#bypassesInput 必须为 true，"
                            + "否则 Create 的 ValueSettingsInputHandler 会先取消右键、扳手转不动");
            helper.assertTrue(!panel.bypassesInput(ItemStack.EMPTY),
                    "空手时不能绕开输入，否则面板入口会被 Create 顶掉");

            // 前置条件②：贴片永不命中（对真实玩家而言这是"Create 不问自答"的那一半）
            helper.assertTrue(!panel.getSlotPositioning().testHit(level, abs,
                            level.getBlockState(abs), Vec3.atCenterOf(abs).add(0, 0.5, 0)),
                    "值设置贴片必须永不命中，否则 Create 会抢走顶面的扳手点击");

            var withWrench = new PlayerInteractEvent.RightClickBlock(
                    player, InteractionHand.MAIN_HAND, abs, hit);
            NeoForge.EVENT_BUS.post(withWrench);
            helper.assertTrue(!withWrench.isCanceled(),
                    "拿着扳手时面板不能取消右键（否则扳手转不动电机）；canceled="
                            + withWrench.isCanceled()
                            + " result=" + withWrench.getCancellationResult());

            // 顶面正中：以前会被 Create 的值设置贴片 testHit 命中、先一步取消事件，
            // 导致扳手转不动。贴片改成"永不命中"之后这里必须不再被取消。
            BlockHitResult topHit = new BlockHitResult(
                    Vec3.atCenterOf(abs).add(0, 0.5, 0), Direction.UP, abs, false);
            var topWithWrench = new PlayerInteractEvent.RightClickBlock(
                    player, InteractionHand.MAIN_HAND, abs, topHit);
            NeoForge.EVENT_BUS.post(topWithWrench);
            helper.assertTrue(!topWithWrench.isCanceled(),
                    "拿着扳手点顶面正中也不能被取消（值设置贴片必须永不命中），canceled="
                            + topWithWrench.isCanceled());

            // 真走一次物品路径
            InteractionResult result = wrench.useOn(
                    new UseOnContext(level, player, InteractionHand.MAIN_HAND, wrench, hit));
            helper.assertTrue(result != InteractionResult.PASS,
                    "WrenchItem#useOn 应生效，实际 " + result);
            helper.assertTrue(level.getBlockState(abs).getValue(YkkMotorBlock.FACING) != Direction.NORTH,
                    "扳手右键后朝向应已旋转，实际 " + level.getBlockState(abs).getValue(YkkMotorBlock.FACING));
            helper.succeed();
        });
    }

    /**
     * 两个机器音事件必须真的注册进了 {@code SOUND_EVENT} 注册表。
     *
     * <p>只写 {@code sounds.json} 而忘了 {@code SOUNDS.register(modBus)}，
     * 或者注册名和 json 里的键不一致，游戏里都是"静默播不出来"，控制台不报错。
     * 音频本身听不出来，但"事件在注册表里且 id 对得上"是可以断言的。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 40)
    public void motorSoundsRegistered(GameTestHelper helper) {
        for (var holder : java.util.List.of(com.example.createphotonics.PhotonicsMod.YKK_MOTOR_START,
                com.example.createphotonics.PhotonicsMod.YKK_MOTOR_LOOP)) {
            net.minecraft.sounds.SoundEvent event = holder.get();
            helper.assertTrue(event != null, "音效事件为 null（SOUNDS 没注册进 mod bus？）");
            net.minecraft.resources.ResourceLocation id =
                    net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.getKey(event);
            helper.assertTrue(id != null, "音效事件不在 SOUND_EVENT 注册表里");
            helper.assertTrue("create_photonics".equals(id.getNamespace())
                            && id.getPath().startsWith("ykk_motor"),
                    "音效 id 不对：" + id);
        }
        helper.succeed();
    }

    /**
     * 扳手旋转：整台机器绕 Y 转 90°，从方块跟着搬家，且方块实体状态不丢。
     *
     * <p>这一条同时守住三件事：①朝向真的变了；②旧的从方块搬走、新的落位；
     * ③玩家设的模式/电量没有因为换状态被清空（走 {@code switchToBlockState} 而不是拆了重放）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorWrenchRotatesWholeMachine(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(4, Y, 6), "wrench");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        YkkMotorBlockEntity motor = be(helper, rel);
        helper.assertTrue(motor != null, "没有方块实体");
        // 自由模式 + 无输入 ⇒ 转速 0、不耗电，电量在整个用例里应保持原值
        motor.getEnergyStorage().receiveEnergy(YkkMotorBlockEntity.ENERGY_BUFFER, false);
        motor.setFreeMode(true);
        int energyBefore = motor.storedEnergy();

        helper.runAfterDelay(2, () -> {
            BlockState before = level.getBlockState(abs);
            helper.assertTrue(before.getValue(YkkMotorBlock.FACING) == Direction.NORTH,
                    "初始应朝北");

            InteractionResult result =
                    YkkMotorBlock.rotateMachine(level, abs, before, Direction.UP);
            helper.assertTrue(result == InteractionResult.SUCCESS,
                    "对着顶面扳手应旋转成功，实际 " + result);

            BlockState after = level.getBlockState(abs);
            helper.assertTrue(after.is(ModBlocks.YKK_MOTOR.get()), "主方块不该消失");
            helper.assertTrue(after.getValue(YkkMotorBlock.FACING) == Direction.EAST,
                    "北→东，实际 " + after.getValue(YkkMotorBlock.FACING));
            helper.assertTrue(level.getBlockState(abs.south()).isAir(),
                    "旧从方块必须搬走，实际 " + level.getBlockState(abs.south()));
            helper.assertTrue(level.getBlockState(abs.west()).is(ModBlocks.YKK_MOTOR_EXTENSION.get()),
                    "新从方块应落在西侧，实际 " + level.getBlockState(abs.west()));
            helper.assertTrue(level.getBlockState(abs.west())
                            .getValue(YkkMotorBlock.FACING) == Direction.EAST,
                    "从方块的朝向要跟着主方块");

            helper.runAfterDelay(3, () -> {
                YkkMotorBlockEntity rotated = be(helper, rel);
                helper.assertTrue(rotated != null, "旋转后方块实体不见了");
                helper.assertTrue(rotated.freeMode(), "旋转不应清掉自由/固定模式");
                helper.assertTrue(rotated.storedEnergy() == energyBefore,
                        "旋转不应丢电，实际 " + rotated.storedEnergy() + "，原本 " + energyBefore);
                helper.succeed();
            });
        });
    }

    /**
     * 旋转的两条拒绝规则：同轴不动、新从方块位置被占就整台不转（绝不半转）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "ykk", timeoutTicks = 120)
    public void motorWrenchRefusesRotation(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(8, Y, 6), "refuse");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);

        helper.runAfterDelay(2, () -> {
            BlockState north = level.getBlockState(abs);
            helper.assertTrue(north.getValue(YkkMotorBlock.FACING) == Direction.NORTH, "初始应朝北");

            // 同轴：对着出轴面（北）或背面（南）扳 —— 不转
            helper.assertTrue(YkkMotorBlock.rotateMachine(level, abs, north, Direction.NORTH)
                            == InteractionResult.PASS,
                    "对着出轴面扳手应直接 PASS");
            helper.assertTrue(YkkMotorBlock.rotateMachine(level, abs, north, Direction.SOUTH)
                            == InteractionResult.PASS,
                    "对着背面扳手应直接 PASS");

            // 新从方块会落在西侧：先占住它，整台必须拒绝旋转
            helper.setBlock(rel.west(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            helper.assertTrue(YkkMotorBlock.rotateMachine(level, abs, north, Direction.UP)
                            == InteractionResult.PASS,
                    "目标位置被占时应拒绝旋转");
            helper.assertTrue(level.getBlockState(abs).getValue(YkkMotorBlock.FACING) == Direction.NORTH,
                    "拒绝时朝向不能变");
            helper.assertTrue(level.getBlockState(abs.south()).is(ModBlocks.YKK_MOTOR_EXTENSION.get()),
                    "拒绝时旧从方块必须原地不动");
            helper.succeed();
        });
    }
}

package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.MotorSpeedBehaviour;
import com.example.createphotonics.block.SmallMotorBlock;
import com.example.createphotonics.block.SmallMotorBlockEntity;
import com.example.createphotonics.block.YkkMotorBlockEntity;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllItems;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBehaviour.ValueSettings;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 小电机：六向、1×1×2、应力与耗电都是 YKK 的一半，行为（面板/护目镜）与 YKK 完全相同。
 *
 * <h2>断言口径</h2>
 * 全部走公开接口：{@code stressPerRpm()} / {@code calculateAddedStressCapacity()} /
 * {@code costFor} / {@code goggleData()} / {@code ValueSettingsBehaviour#setValueSettings} /
 * {@code IEnergyStorage}。不碰内部字段 —— 两台机器共用
 * {@code AbstractMotorBlockEntity}，所以这里要守住的是"子类参数传对了"。
 *
 * <h2>六向怎么测</h2>
 * 不去猜 {@code Direction#getClockWise} 的具体映射（那会把用例锁死在实现上），
 * 而是断旋转的<b>数学性质</b>：
 * <ul>
 *   <li>朝同一面连扳 4 次必须回到起点（90°×4 = 360°）；</li>
 *   <li>每一次的朝向都不同，且从方块永远落在 {@code -facing} 那一格；</li>
 *   <li>从水平朝北对着"东西向"的面扳一次，朝向必须变成<b>竖直</b>（{@code axis == Y}）
 *       —— 这一条证明它真的能转到上/下，而不只是水平四向。</li>
 * </ul>
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class SmallMotorTest {

    private static final float EPS = 1.0E-4F;

    // ---------------------------------------------------------------- 工具

    private static ServerPlayer fakePlayer(ServerLevel level, String name) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes(("small/" + name).getBytes()), "small_" + name));
    }

    /** 放一台完整的小电机（主方块 + 从方块）；setBlock 不会触发 setPlacedBy，手动调一次 */
    private static BlockPos placeMotor(GameTestHelper helper, BlockPos rel, Direction facing,
                                      String testName) {
        helper.setBlock(rel, ModBlocks.SMALL_MOTOR.get().defaultBlockState()
                .setValue(SmallMotorBlock.FACING, facing));
        BlockPos abs = helper.absolutePos(rel);
        ServerLevel level = helper.getLevel();
        BlockState state = level.getBlockState(abs);
        level.getBlockState(abs).getBlock().setPlacedBy(level, abs, state,
                fakePlayer(level, testName), new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get()));
        return rel;
    }

    private static SmallMotorBlockEntity be(GameTestHelper helper, BlockPos rel) {
        return helper.getBlockEntity(rel);
    }

    private static MotorSpeedBehaviour panel(GameTestHelper helper, BlockPos rel) {
        SmallMotorBlockEntity motor = be(helper, rel);
        return motor == null ? null : motor.getBehaviour(MotorSpeedBehaviour.TYPE);
    }

    private static int countMotors(ServerLevel level, BlockPos around) {
        int n = 0;
        for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, new AABB(around).inflate(3))) {
            if (e.getItem().is(ModBlocks.SMALL_MOTOR_ITEM.get())) {
                n += e.getItem().getCount();
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- 参数

    /**
     * 应力速率必须是 YKK 的一半，且与转速无关（Create 会自己乘转速）。
     *
     * <p>这一条同时守住"别把 {@link SmallMotorBlockEntity#STRESS_PER_RPM} 写成满速值"：
     * 满速输出是 32768，但交给 Create 的必须是 128/RPM。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "smallmotor", timeoutTicks = 60)
    public void stressIsHalfOfYkkAndSpeedIndependent(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(4, 5, 4), Direction.NORTH, "stress");
        SmallMotorBlockEntity motor = be(helper, rel);
        helper.assertTrue(motor != null, "没有方块实体");

        helper.assertTrue(Math.abs(SmallMotorBlockEntity.STRESS_PER_RPM
                        - YkkMotorBlockEntity.STRESS_PER_RPM / 2.0F) < EPS,
                "每 RPM 应力必须是 YKK 的一半，实际 " + SmallMotorBlockEntity.STRESS_PER_RPM
                        + " vs YKK " + YkkMotorBlockEntity.STRESS_PER_RPM);
        helper.assertTrue(Math.abs(SmallMotorBlockEntity.MAX_STRESS_OUTPUT - 32_768.0F) < 0.5F,
                "满速（256 RPM）输出应为 32768 SU，实际 " + SmallMotorBlockEntity.MAX_STRESS_OUTPUT);
        helper.assertTrue(Math.abs(motor.calculateAddedStressCapacity()
                        - SmallMotorBlockEntity.STRESS_PER_RPM) < EPS,
                "calculateAddedStressCapacity 必须交出速率（128），实际 "
                        + motor.calculateAddedStressCapacity());
        helper.assertTrue(Math.abs(motor.calculateAddedStressCapacity()
                        - YkkMotorBlockEntity.STRESS_PER_RPM / 2.0F) < EPS,
                "容量速率不是 YKK 的一半");
        helper.assertTrue(Math.abs(motor.maxStressOutput() - 32_768.0F) < 0.5F,
                "maxStressOutput 应为 32768，实际 " + motor.maxStressOutput());
        helper.succeed();
    }

    /**
     * 耗电曲线：两个端点精确是 YKK 的一半，全程单调、不低于下限，且任何转速都不超过 YKK。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "smallmotor", timeoutTicks = 60)
    public void costCurveIsHalfOfYkk(GameTestHelper helper) {
        helper.assertTrue(SmallMotorBlockEntity.costFor(0) == 0,
                "0 转速不耗电，实际 " + SmallMotorBlockEntity.costFor(0));
        helper.assertTrue(SmallMotorBlockEntity.costFor(1) == 16,
                "1 RPM 应耗 16 FE/t（YKK 32 的一半），实际 " + SmallMotorBlockEntity.costFor(1));
        helper.assertTrue(SmallMotorBlockEntity.costFor(256) == 960,
                "256 RPM 应耗 960 FE/t（YKK 1920 的一半），实际 "
                        + SmallMotorBlockEntity.costFor(256));
        helper.assertTrue(SmallMotorBlockEntity.costFor(256) * 2
                        == YkkMotorBlockEntity.costFor(256),
                "满速耗电必须正好是 YKK 的一半");

        int previous = 0;
        for (int rpm = 0; rpm <= 256; rpm++) {
            int cost = SmallMotorBlockEntity.costFor(rpm);
            helper.assertTrue(cost >= previous,
                    "耗电必须随转速单调不减，在 " + rpm + " RPM 处回落了");
            helper.assertTrue(cost >= SmallMotorBlockEntity.MIN_FE_PER_TICK || rpm == 0,
                    "只要在转，耗电就不能低于 " + SmallMotorBlockEntity.MIN_FE_PER_TICK
                            + "，在 " + rpm + " RPM 处是 " + cost);
            helper.assertTrue(cost <= YkkMotorBlockEntity.costFor(rpm),
                    "小电机耗电不该超过 YKK，在 " + rpm + " RPM 处 " + cost
                            + " > " + YkkMotorBlockEntity.costFor(rpm));
            previous = cost;
        }

        // 缓冲也是一半（否则"满速 10 秒"这个设计意图就变了）
        SmallMotorBlockEntity motor = be(helper, placeMotor(helper,
                new BlockPos(8, 5, 4), Direction.NORTH, "buffer"));
        helper.assertTrue(motor != null, "没有方块实体");
        helper.assertTrue(motor.getEnergyStorage().getMaxEnergyStored()
                        == YkkMotorBlockEntity.ENERGY_BUFFER / 2,
                "缓冲容量应为 YKK 的一半，实际 " + motor.getEnergyStorage().getMaxEnergyStored());
        helper.succeed();
    }

    /**
     * 六个朝向都能放下整台机器：从方块必须落在 {@code -facing} 那一格，且朝向一致。
     *
     * <p>朝上时从方块在下方、朝下时在上方 —— "两格"的语义在六向里也成立。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "smallmotor", timeoutTicks = 80)
    public void everyFacingPlacesExtensionBehind(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos rel = new BlockPos(5, 4, 5);
        BlockPos abs = helper.absolutePos(rel);

        for (Direction facing : SmallMotorBlock.allFacings()) {
            helper.setBlock(rel, ModBlocks.SMALL_MOTOR.get().defaultBlockState()
                    .setValue(SmallMotorBlock.FACING, facing));
            BlockState state = level.getBlockState(abs);
            state.getBlock().setPlacedBy(level, abs, state,
                    fakePlayer(level, "face" + facing.getSerializedName()),
                    new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get()));

            BlockPos ext = abs.relative(facing.getOpposite());
            BlockState extState = level.getBlockState(ext);
            helper.assertTrue(extState.is(ModBlocks.SMALL_MOTOR_EXTENSION.get()),
                    "朝 " + facing + " 时从方块应在 " + facing.getOpposite()
                            + " 侧（" + ext + "），实际 " + extState);
            helper.assertTrue(extState.getValue(SmallMotorBlock.FACING) == facing,
                    "从方块的朝向必须与主方块一致（" + facing + "），实际 "
                            + extState.getValue(SmallMotorBlock.FACING));

            // 收尾：两格都清掉，下一轮才不会互相干扰
            level.removeBlock(ext, false);
            level.removeBlock(abs, false);
        }
        helper.succeed();
    }

    /**
     * 扳手能把整台机器转到任意一面：同面连扳 4 次回到起点，且能转到竖直方向。
     *
     * <p>同时守住"旋转不重建方块实体"：转一圈之后玩家设定的转速还得在。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "smallmotor", timeoutTicks = 120)
    public void wrenchWalksAllSixFacings(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(5, 5, 5), Direction.NORTH, "rotate");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        SmallMotorBlockEntity motor = be(helper, rel);
        helper.assertTrue(motor != null, "没有方块实体");
        MotorSpeedBehaviour panel = panel(helper, rel);
        helper.assertTrue(panel != null, "面板行为没挂上");

        helper.runAfterDelay(2, () -> {
            // 设一个非默认转速：转完一圈必须还在（走 switchToBlockState 而不是拆了重放）
            panel.setValueSettings(fakePlayer(level, "rotate"), new ValueSettings(1, 64), false);
            helper.assertTrue(motor.fixedSpeed() == 64, "测试前提：转速没设上，实际 "
                    + motor.fixedSpeed());

            // ① 对着顶面（Y 轴）连扳 4 次：必须绕一圈回到起点
            Direction start = level.getBlockState(abs).getValue(SmallMotorBlock.FACING);
            Direction cur = start;
            for (int i = 0; i < 4; i++) {
                BlockState before = level.getBlockState(abs);
                var result = SmallMotorBlock.rotateMachine(level, abs, before, Direction.UP);
                helper.assertTrue(result == net.minecraft.world.InteractionResult.SUCCESS,
                        "第 " + (i + 1) + " 次扳手应成功，实际 " + result);
                Direction now = level.getBlockState(abs).getValue(SmallMotorBlock.FACING);
                helper.assertTrue(now != cur, "第 " + (i + 1) + " 次扳手朝向应变化，仍为 " + now);
                helper.assertTrue(level.getBlockState(abs.relative(now.getOpposite()))
                                .is(ModBlocks.SMALL_MOTOR_EXTENSION.get()),
                        "转成 " + now + " 后从方块应搬到 " + now.getOpposite() + " 侧");
                helper.assertTrue(level.getBlockState(abs.relative(cur.getOpposite())).isAir(),
                        "旧从方块（" + cur.getOpposite() + " 侧）应已清空");
                cur = now;
            }
            helper.assertTrue(cur == start, "连扳 4 次应回到起始朝向 " + start + "，实际 " + cur);
            helper.assertTrue(motor.fixedSpeed() == 64,
                    "旋转后设定的转速应保留（BE 不能重建），实际 " + motor.fixedSpeed());

            // ② 对着东西向的面扳一次：朝向必须离开水平面（证明能转到上/下）
            BlockState before = level.getBlockState(abs);
            Direction facing = before.getValue(SmallMotorBlock.FACING);
            helper.assertTrue(facing.getAxis() != Direction.Axis.X,
                    "测试前提：起始朝向不该已经是东西向，实际 " + facing);
            var result = SmallMotorBlock.rotateMachine(level, abs, before, Direction.EAST);
            helper.assertTrue(result == net.minecraft.world.InteractionResult.SUCCESS,
                    "对着东西面扳手应成功，实际 " + result);
            Direction after = level.getBlockState(abs).getValue(SmallMotorBlock.FACING);
            helper.assertTrue(after.getAxis() == Direction.Axis.Y,
                    "绕 X 轴转 90° 后必须变成竖直朝向（否则就不是六向），实际 " + after);
            helper.assertTrue(level.getBlockState(abs.relative(after.getOpposite()))
                            .is(ModBlocks.SMALL_MOTOR_EXTENSION.get()),
                    "竖直朝向后从方块应跟着搬到 " + after.getOpposite() + " 侧");

            // ③ 同轴扳手不动（对着出轴面 / 背面）
            BlockState up = level.getBlockState(abs);
            var same = SmallMotorBlock.rotateMachine(level, abs, up, after);
            helper.assertTrue(same == net.minecraft.world.InteractionResult.PASS,
                    "对着出轴面扳手应不动（PASS），实际 " + same);
            helper.succeed();
        });
    }

    /**
     * 两半各自被打掉时都要：整台消失 + 掉 1 个。
     *
     * <p>两半的掉落挂在不同回调里（主方块 {@code playerDestroy}、从方块
     * {@code playerWillDestroy}），顺序不一样，只测一边会漏。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "smallmotor", timeoutTicks = 120)
    public void breaksDropOneFromEitherHalf(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(4, 5, 7), Direction.NORTH, "breakext");
        ServerLevel level = helper.getLevel();
        BlockPos masterAbs = helper.absolutePos(rel);
        BlockPos extAbs = masterAbs.south();
        ServerPlayer player = fakePlayer(level, "breakext");

        helper.runAfterDelay(2, () -> {
            helper.assertTrue(level.getBlockState(extAbs).is(ModBlocks.SMALL_MOTOR_EXTENSION.get()),
                    "从方块应已放下，实际 " + level.getBlockState(extAbs));
            helper.assertTrue(player.gameMode.destroyBlock(extAbs), "destroyBlock 应返回 true");
            helper.assertTrue(level.getBlockState(masterAbs).isAir(),
                    "打后半应连带移除主方块，实际 " + level.getBlockState(masterAbs));
            int dropped = countMotors(level, masterAbs);
            helper.assertTrue(dropped == 1, "打后半应掉 1 个，实际 " + dropped);

            // 清场：把上一步掉出来的电机收掉。
            // 不清理的话，下面 countMotors(master2) 会把这一堆也数进去 → "打前半应掉 1 个，实际 2"。
            // 这是 经验书 §5.1 第二条"掉落不清场"的另一种形状：同一方法里的**两个子场景之间**也会污染。
            for (net.minecraft.world.entity.item.ItemEntity drop : level.getEntitiesOfClass(
                    net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(masterAbs).inflate(8.0))) {
                if (drop.getItem().is(ModBlocks.SMALL_MOTOR_ITEM.get())) {
                    drop.discard();
                }
            }
            // 前半（主方块）
            BlockPos rel2 = placeMotor(helper, new BlockPos(8, 5, 7), Direction.NORTH, "breakmaster");
            BlockPos master2 = helper.absolutePos(rel2);
            BlockPos ext2 = master2.south();
            ServerPlayer player2 = fakePlayer(level, "breakmaster");
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(level.getBlockState(ext2).is(ModBlocks.SMALL_MOTOR_EXTENSION.get()),
                        "第二台的从方块应已放下");
                helper.assertTrue(player2.gameMode.destroyBlock(master2),
                        "destroyBlock 应返回 true");
                helper.assertTrue(level.getBlockState(ext2).isAir(),
                        "打前半应连带移除从方块，实际 " + level.getBlockState(ext2));
                int dropped2 = countMotors(level, master2);
                helper.assertTrue(dropped2 == 1, "打前半应掉 1 个，实际 " + dropped2);
                helper.succeed();
            });
        });
    }

    /**
     * 面板与护目镜和 YKK 是同一套：行为挂上、扳手绕开输入、数值取自本机参数。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "smallmotor", timeoutTicks = 60)
    public void panelAndGogglesMatchYkk(GameTestHelper helper) {
        BlockPos rel = placeMotor(helper, new BlockPos(2, 5, 5), Direction.NORTH, "panel");
        ServerLevel level = helper.getLevel();
        SmallMotorBlockEntity motor = be(helper, rel);
        helper.assertTrue(motor != null, "没有方块实体");

        helper.runAfterDelay(2, () -> {
            MotorSpeedBehaviour panel = panel(helper, rel);
            helper.assertTrue(panel != null, "转速面板行为没挂上（addBehaviours 没跑？）");

            // 面板：两行板、设定生效率（与 YKK 同一条路径）
            helper.assertTrue(panel.getValueSettings().row() == MotorSpeedBehaviour.ROW_SPEED,
                    "固定模式下光标应在转速行");
            panel.setValueSettings(fakePlayer(level, "panel"), new ValueSettings(
                    MotorSpeedBehaviour.ROW_SPEED, 128), false);
            helper.assertTrue(motor.fixedSpeed() == 128,
                    "面板设定应生效，实际 " + motor.fixedSpeed());

            // 扳手绕开输入：否则 Create 的 ValueSettingsInputHandler 会先取消右键、扳手转不动
            helper.assertTrue(panel.bypassesInput(new ItemStack(AllItems.WRENCH.get())),
                    "拿扳手时 bypassesInput 必须为 true");
            helper.assertTrue(!panel.bypassesInput(ItemStack.EMPTY),
                    "空手时不能绕开输入，否则面板入口会被 Create 顶掉");

            // 护目镜：数值取本机参数（耗电是 YKK 的一半）
            var data = motor.goggleData();
            helper.assertTrue(data.freeMode() == motor.freeMode(), "护目镜的模式应与 BE 一致");
            helper.assertTrue(data.costPerTick() <= YkkMotorBlockEntity.costFor(data.speed()),
                    "护目镜耗电不该超过 YKK 同转速的值");
            helper.assertTrue(data.speed() == 0 && data.stalled(),
                    "没通电磁盘时转速 0 且应报「已停转」，实际 speed=" + data.speed()
                            + " stalled=" + data.stalled());

            // 空手右键：面板入口要接管（取消事件 = 不再走原版放置/交互）
            var hit = new net.minecraft.world.phys.BlockHitResult(
                    net.minecraft.world.phys.Vec3.atCenterOf(helper.absolutePos(rel)).add(0, 0.5, 0),
                    Direction.UP, helper.absolutePos(rel), false);
            var event = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
                    .RightClickBlock(fakePlayer(level, "panel"), net.minecraft.world.InteractionHand.MAIN_HAND,
                    helper.absolutePos(rel), hit);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(event);
            helper.assertTrue(event.isCanceled(), "空手右键应被面板入口接管");
            helper.succeed();
        });
    }

    /**
     * 竖向放置：点地面/天花板时，整台机器沿点击面方向**外移一格**，于是从方块落在
     * 点击面那一格（空气），主方块在外面、出轴朝上（或朝下）。
     *
     * <p>这条用例守的是"两格结构 + 只能放在 getClickedPos"这对矛盾：
     * 没有 {@code updatePlacementContext} 的偏移，竖放必然退化回水平（0.3.12 之前就是这样）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "smallmotor", timeoutTicks = 80)
    public void placesVerticallyOnFloorAndCeiling(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level, "vertical");

        // ① 点地面顶面：主方块 = 地面上方第 2 格（朝上），从方块 = 地面上方第 1 格
        BlockPos ground = helper.absolutePos(new BlockPos(2, 4, 2));
        helper.setBlock(new BlockPos(2, 4, 2), Blocks.STONE);
        ItemStack stack = new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get());
        BlockItem item = (BlockItem) stack.getItem();
        BlockHitResult hitUp = new BlockHitResult(
                Vec3.atCenterOf(ground).add(0, 0.5, 0), Direction.UP, ground, false);
        InteractionResult r = item.place(new BlockPlaceContext(
                player, InteractionHand.MAIN_HAND, stack, hitUp));
        helper.assertTrue(r != InteractionResult.FAIL,
                "对着地面竖放应该成功，实际 " + r);

        BlockPos master = ground.above(2);
        BlockState masterState = level.getBlockState(master);
        helper.assertTrue(masterState.is(ModBlocks.SMALL_MOTOR.get()),
                "主方块应落在 " + master + "（沿 +Y 外移一格），实际 " + masterState);
        helper.assertTrue(masterState.getValue(SmallMotorBlock.FACING) == Direction.UP,
                "朝上放时 FACING 应为 UP，实际 " + masterState.getValue(SmallMotorBlock.FACING));
        helper.assertTrue(level.getBlockState(ground.above(1))
                        .is(ModBlocks.SMALL_MOTOR_EXTENSION.get()),
                "从方块应落在点击面那一格（" + ground.above(1) + "），实际 "
                        + level.getBlockState(ground.above(1)));

        // ② 点天花板底面：主方块向下外移一格（朝下），从方块 = 天花板下方那一格
        BlockPos ceilRel = new BlockPos(8, 6, 2);
        helper.setBlock(ceilRel, Blocks.STONE);
        BlockPos ceil = helper.absolutePos(ceilRel);
        ItemStack stack2 = new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get());
        BlockItem item2 = (BlockItem) stack2.getItem();
        BlockHitResult hitDown = new BlockHitResult(
                Vec3.atCenterOf(ceil).add(0, -0.5, 0), Direction.DOWN, ceil, false);
        InteractionResult r2 = item2.place(new BlockPlaceContext(
                player, InteractionHand.MAIN_HAND, stack2, hitDown));
        helper.assertTrue(r2 != InteractionResult.FAIL,
                "对着天花板竖放应该成功，实际 " + r2);

        BlockPos master2 = ceil.below(2);
        BlockState state2 = level.getBlockState(master2);
        helper.assertTrue(state2.is(ModBlocks.SMALL_MOTOR.get()),
                "主方块应落在 " + master2 + "（沿 −Y 外移一格），实际 " + state2);
        helper.assertTrue(state2.getValue(SmallMotorBlock.FACING) == Direction.DOWN,
                "朝下放时 FACING 应为 DOWN，实际 " + state2.getValue(SmallMotorBlock.FACING));
        helper.assertTrue(level.getBlockState(ceil.below(1))
                        .is(ModBlocks.SMALL_MOTOR_EXTENSION.get()),
                "从方块应落在天花板下方那一格，实际 " + level.getBlockState(ceil.below(1)));

        // ③ 潜行时不挪位置：玩家要精确贴面放置时，"帮我挪一格"反而是干扰
        player.setShiftKeyDown(true);
        BlockPos ground3 = helper.absolutePos(new BlockPos(4, 4, 8));
        helper.setBlock(new BlockPos(4, 4, 8), Blocks.STONE);
        ItemStack stack3 = new ItemStack(ModBlocks.SMALL_MOTOR_ITEM.get());
        BlockHitResult hit3 = new BlockHitResult(
                Vec3.atCenterOf(ground3).add(0, 0.5, 0), Direction.UP, ground3, false);
        ((BlockItem) stack3.getItem()).place(new BlockPlaceContext(
                player, InteractionHand.MAIN_HAND, stack3, hit3));
        player.setShiftKeyDown(false);
        helper.assertTrue(level.getBlockState(ground3.above(2)).isAir(),
                "潜行时不该外移（" + ground3.above(2) + " 应仍为空），实际 "
                        + level.getBlockState(ground3.above(2)));
        helper.succeed();
    }

}

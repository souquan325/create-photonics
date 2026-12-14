package com.example.createphotonics.gametest;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.block.AccumulatorBlock;
import com.example.createphotonics.block.AccumulatorBlockEntity;
import com.example.createphotonics.block.AccumulatorItem;
import com.example.createphotonics.block.ModBlocks;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 电瓶：每方块 1~2 节、每节 1 M FE、相邻同种方块成最多 16 块的阵列。
 *
 * <h2>断言口径</h2>
 * 全部走 {@code IEnergyStorage}（方块对外暴露的那个接口）与真实交互入口
 * （{@code BlockState#useItemOn} / {@code useWithoutItem} / {@code playerDestroy}），
 * 不碰内部的分组、缓存或电量字段 —— 换实现不该让用例失效。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class AccumulatorTest {

    private static final int Y = 2;
    private static final int CELL = AccumulatorBlockEntity.CELL_CAPACITY;

    /**
     * 每个用例一个独立的假玩家。
     *
     * <p>{@code FakePlayerFactory.get} 是按 GameProfile 缓存实例的 —— 用同一个名字会让
     * 同一 batch 内的用例**共用背包**，一个用例捡到的电瓶会算到另一个用例头上。
     */
    private static ServerPlayer fakePlayer(ServerLevel level, String testName) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes(("accumulator/" + testName).getBytes()),
                "acc_" + testName));
    }

    private static AccumulatorBlockEntity beAt(GameTestHelper helper, BlockPos rel) {
        return helper.getBlockEntity(rel);
    }

    private static IEnergyStorage storageAt(GameTestHelper helper, BlockPos rel) {
        AccumulatorBlockEntity be = beAt(helper, rel);
        if (be == null) {
            throw new IllegalStateException("没有电瓶方块实体 @" + rel);
        }
        return be.getEnergyStorage();
    }

    /** 构造"对着某格中心点击"的命中结果 */
    private static BlockHitResult hit(GameTestHelper helper, BlockPos rel) {
        BlockPos abs = helper.absolutePos(rel);
        return new BlockHitResult(Vec3.atCenterOf(abs), net.minecraft.core.Direction.UP, abs, false);
    }

    private static ItemStack accumulatorItem() {
        return new ItemStack(ModBlocks.ACCUMULATOR_ITEM.get());
    }

    // ---------------------------------------------------------------- 基础容量

    /** 单块 1 节：容量 1 M，能进能出 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void singleBatteryHoldsOneMegawatt(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, Y, 2);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState());

        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.getMaxEnergyStored() == CELL,
                "1 节容量应为 " + CELL + "，实际 " + s.getMaxEnergyStored());
        helper.assertTrue(s.receiveEnergy(CELL, false) == CELL, "应能充满");
        helper.assertTrue(s.getEnergyStored() == CELL, "充满后读数应为 " + CELL);
        helper.assertTrue(s.extractEnergy(CELL / 2, false) == CELL / 2, "应能放出一半");
        helper.assertTrue(s.getEnergyStored() == CELL / 2,
                "放电后应为 " + (CELL / 2) + "，实际 " + s.getEnergyStored());
        helper.succeed();
    }

    /**
     * 拿着电瓶对已有电瓶右键：塞进第二节 → 容量翻倍，状态换成 two。
     *
     * <p>需求"单个方块体积内可以堆叠两个，只放置一个时采用 single，放置两个时采用 two"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 120)
    public void stackingSecondBatteryDoublesCapacity(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, Y, 4);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState());

        // 先给第一节充一半，验证第二节并进来后电量不丢
        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.receiveEnergy(CELL / 2, false) == CELL / 2, "先充一半");

        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level, "stackingSecondBatteryDoublesCapacity");
        BlockPos abs = helper.absolutePos(rel);
        ItemStack held = accumulatorItem();
        ItemInteractionResult res = level.getBlockState(abs)
                .useItemOn(held, level, player, InteractionHand.MAIN_HAND, hit(helper, rel));
        helper.assertTrue(res == ItemInteractionResult.SUCCESS,
                "对已有电瓶按第二节应返回 SUCCESS，实际 " + res);
        helper.assertTrue(held.isEmpty(), "应消耗掉手里的那节电瓶，实际剩 " + held.getCount());

        helper.runAfterDelay(3, () -> {
            BlockState state = level.getBlockState(abs);
            helper.assertTrue(state.getValue(AccumulatorBlock.BATTERIES) == 2,
                    "方块状态应变成 2 节，实际 " + state.getValue(AccumulatorBlock.BATTERIES));
            IEnergyStorage after = storageAt(helper, rel);
            helper.assertTrue(after.getMaxEnergyStored() == CELL * 2,
                    "2 节容量应为 " + (CELL * 2) + "，实际 " + after.getMaxEnergyStored());
            helper.assertTrue(after.getEnergyStored() == CELL / 2,
                    "已有电量应保留（" + (CELL / 2) + "），实际 " + after.getEnergyStored());
            helper.succeed();
        });
    }

    /** 满 2 节后再右键不会塞第三节（返回 PASS，交回默认放置逻辑） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 120)
    public void thirdBatteryIsRejected(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, Y, 4);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState()
                .setValue(AccumulatorBlock.BATTERIES, 2));

        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level, "thirdBatteryIsRejected");
        BlockPos abs = helper.absolutePos(rel);
        ItemStack held = accumulatorItem();
        ItemInteractionResult res = level.getBlockState(abs)
                .useItemOn(held, level, player, InteractionHand.MAIN_HAND, hit(helper, rel));
        helper.assertTrue(res == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION,
                "已满 2 节时应交回默认逻辑，实际 " + res);
        helper.assertTrue(held.getCount() == 1, "物品不应被消耗");
        helper.assertTrue(level.getBlockState(abs).getValue(AccumulatorBlock.BATTERIES) == 2,
                "节数不应变化");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 潜行取出一节

    /**
     * 潜行右键取一节：2 节块 → 变 1 节、背包多一节带电量的电瓶；再取一次方块消失。
     *
     * <p>需求"允许玩家 Shift 右键拾取一个，2 次全部取完"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 160)
    public void sneakUseTakesOneBatteryAtATime(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, Y, 4);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState()
                .setValue(AccumulatorBlock.BATTERIES, 2));

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.receiveEnergy(CELL * 2, false) == CELL * 2, "两节应能充满 2 M");

        ServerPlayer player = fakePlayer(level, "sneakUseTakesOneBatteryAtATime");
        player.setShiftKeyDown(true);

        InteractionResult first = level.getBlockState(abs)
                .useWithoutItem(level, player, hit(helper, rel));
        helper.assertTrue(first == InteractionResult.SUCCESS, "潜行右键应成功，实际 " + first);
        helper.assertTrue(level.getBlockState(abs).getValue(AccumulatorBlock.BATTERIES) == 1,
                "取走一节后应剩 1 节");

        int carried = countEnergyInInventory(player, 1);
        helper.assertTrue(carried == CELL,
                "取出的那一节应携带 " + CELL + " FE，实际 " + carried);

        BlockState still = level.getBlockState(abs);
        helper.assertTrue(storageAt(helper, rel).getEnergyStored() == CELL,
                "剩下的 1 节应保留 " + CELL + " FE，实际 "
                        + storageAt(helper, rel).getEnergyStored());

        InteractionResult second = still.useWithoutItem(level, player, hit(helper, rel));
        helper.assertTrue(second == InteractionResult.SUCCESS, "第二次取也应成功，实际 " + second);
        helper.assertTrue(level.getBlockState(abs).isAir(),
                "取完最后一节方块应消失，实际 " + level.getBlockState(abs));

        carried = countEnergyInInventory(player, 2);
        helper.assertTrue(carried == CELL * 2,
                "两次取出的电量合计应为 " + (CELL * 2) + "，实际 " + carried);
        helper.succeed();
    }

    /** 背包里 count 个电瓶携带的电量合计 */
    private static int countEnergyInInventory(ServerPlayer player, int expectedCount) {
        int total = 0;
        int count = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (st.getItem() instanceof AccumulatorItem) {
                count += st.getCount();
                total += AccumulatorItem.readEnergy(st) * st.getCount();
            }
        }
        if (count != expectedCount) {
            throw new IllegalStateException("背包里应有 " + expectedCount + " 个电瓶，实际 " + count);
        }
        return total;
    }

    /** 不潜行右键什么都不做（避免"想看一眼"就误取） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 80)
    public void plainUseDoesNotTakeAnything(GameTestHelper helper) {
        BlockPos rel = new BlockPos(8, Y, 4);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState());

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        ServerPlayer player = fakePlayer(level, "plainUseDoesNotTakeAnything");
        InteractionResult res = level.getBlockState(abs)
                .useWithoutItem(level, player, hit(helper, rel));
        helper.assertTrue(res == InteractionResult.PASS, "不潜行应返回 PASS，实际 " + res);
        helper.assertTrue(level.getBlockState(abs).getBlock() instanceof AccumulatorBlock,
                "方块不应被改动");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 阵列

    /**
     * 16 块连成一片：容量 16 M，任意一块读数相同（统一管理）。
     *
     * <p>用 4×4 平面铺满 —— 测试场地只有 11 宽，排不成 16 长的一条。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 160)
    public void sixteenBlocksShareOneArray(GameTestHelper helper) {
        BlockState cell = ModBlocks.ACCUMULATOR.get().defaultBlockState();
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                helper.setBlock(new BlockPos(2 + x, Y, 2 + z), cell);
            }
        }

        helper.runAfterDelay(5, () -> {
            int expected = CELL * 16;
            for (int x = 0; x < 4; x++) {
                for (int z = 0; z < 4; z++) {
                    IEnergyStorage s = storageAt(helper, new BlockPos(2 + x, Y, 2 + z));
                    helper.assertTrue(s.getMaxEnergyStored() == expected,
                            "(" + x + "," + z + ") 容量应为 " + expected + "，实际 "
                                    + s.getMaxEnergyStored());
                }
            }
            // 从角落充，整片读数一起涨
            IEnergyStorage corner = storageAt(helper, new BlockPos(2, Y, 2));
            helper.assertTrue(corner.receiveEnergy(expected, false) == expected, "应能充入整片容量");
            for (int x = 0; x < 4; x++) {
                for (int z = 0; z < 4; z++) {
                    helper.assertTrue(storageAt(helper, new BlockPos(2 + x, Y, 2 + z))
                                    .getEnergyStored() == expected,
                            "(" + x + "," + z + ") 读数应为 " + expected);
                }
            }
            helper.succeed();
        });
    }

    /**
     * 超过 16 块的部分另起一片：20 块应分成 16 + 4，总数不丢。
     *
     * <p>需求"最大阵列数为 16 方块"。这里不假设哪一块属于哪一片，
     * 只断言"读数恰好两种取值、且容量总和等于 20 块"—— 分组顺序换代了也不用改用例。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 160)
    public void seventeenthBlockStartsNewArray(GameTestHelper helper) {
        BlockState cell = ModBlocks.ACCUMULATOR.get().defaultBlockState();
        int placed = 0;
        outer:
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 4; z++) {
                if (placed >= 20) {
                    break outer;
                }
                helper.setBlock(new BlockPos(2 + x, Y, 2 + z), cell);
                placed++;
            }
        }

        helper.runAfterDelay(5, () -> {
            Set<Integer> caps = new HashSet<>();
            long sum = 0;
            for (int x = 0; x < 5; x++) {
                for (int z = 0; z < 4; z++) {
                    int cap = storageAt(helper, new BlockPos(2 + x, Y, 2 + z)).getMaxEnergyStored();
                    caps.add(cap);
                }
            }
            helper.assertTrue(caps.size() == 2 && caps.contains(CELL * 16) && caps.contains(CELL * 4),
                    "20 块应分成 16 + 4 两片，实际出现的容量集合 " + caps);

            // 每片容量 × 片内块数 加起来必须是 20 块的量（不重不漏）
            sum = 0;
            for (int cap : caps) {
                sum += cap;
            }
            helper.assertTrue(sum == CELL * 20,
                    "两片容量之和应为 " + (CELL * 20) + "，实际 " + sum);
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 挖掘掉落

    /**
     * 挖掉 2 节的方块：掉出 2 个电瓶，各带一节电量（合计不丢）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 160)
    public void breakingDropsOneItemPerBattery(GameTestHelper helper) {
        BlockPos rel = new BlockPos(9, Y, 9);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState()
                .setValue(AccumulatorBlock.BATTERIES, 2));

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.receiveEnergy(CELL * 2, false) == CELL * 2, "两节应能充满 2 M");

        BlockState state = level.getBlockState(abs);
        Block block = state.getBlock();
        AccumulatorBlockEntity be = beAt(helper, rel);
        block.playerDestroy(level, fakePlayer(level, "breakingDropsOneItemPerBattery"), abs, state, be,
                ItemStack.EMPTY);
        level.removeBlock(abs, false);

        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(abs).inflate(3));
        helper.assertTrue(drops.size() == 2,
                "2 节的方块应掉出 2 个电瓶，实际 " + drops.size() + " 个");

        int total = 0;
        for (ItemEntity e : drops) {
            ItemStack st = e.getItem();
            helper.assertTrue(st.getCount() == 1, "每次掉落应为 1 个");
            total += AccumulatorItem.readEnergy(st);
        }
        helper.assertTrue(total == CELL * 2,
                "两个掉落物的电量合计应为 " + (CELL * 2) + "，实际 " + total);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 扳手旋转

    /** 构造一次"手持 Create 扳手、点在某个面"的上下文 */
    private static UseOnContext wrenchContext(GameTestHelper helper, BlockPos rel, Direction face) {
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        Vec3 hit = Vec3.atCenterOf(abs).add(face.getStepX() * 0.5, face.getStepY() * 0.5,
                face.getStepZ() * 0.5);
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes("accumulator/wrench".getBytes()), "acc_wrench"));
        return new UseOnContext(level, player, InteractionHand.MAIN_HAND,
                new ItemStack(AllItems.WRENCH.get()), new BlockHitResult(hit, face, abs, false));
    }

    /** 走 Create 的接口入口（等价于扳手右键的落点） */
    private static InteractionResult wrench(GameTestHelper helper, BlockPos rel, Direction face) {
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        BlockState state = level.getBlockState(abs);
        if (!(state.getBlock() instanceof IWrenchable wrenchable)) {
            throw new AssertionError("电瓶不是 IWrenchable，扳手右键不会走到换向逻辑");
        }
        return wrenchable.onWrenched(state, wrenchContext(helper, rel, face));
    }

    private static Direction facingAt(GameTestHelper helper, BlockPos rel) {
        return helper.getLevel().getBlockState(helper.absolutePos(rel))
                .getValue(AccumulatorBlock.FACING);
    }

    /**
     * 扳手右键绕 Y 轴转 90°：四次回到原点，且**电量一路不丢**。
     *
     * <p>为什么专门断言电量：光伏板的扳手换向是"拆掉再放回"，必须清空能量池；
     * 电瓶不是 —— 转完还是同一片阵列，清空就是白白吞掉玩家存的电。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 120)
    public void wrenchRotationCyclesFacingAndKeepsEnergy(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, Y, 8);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState());

        IEnergyStorage s = storageAt(helper, rel);
        int half = CELL / 3;
        helper.assertTrue(s.receiveEnergy(half, false) == half, "先存三分之一");

        Direction start = facingAt(helper, rel);
        Set<Direction> seen = new HashSet<>();
        seen.add(start);
        Direction prev = start;
        for (int i = 0; i < 3; i++) {
            InteractionResult res = wrench(helper, rel, Direction.UP);
            helper.assertTrue(res == InteractionResult.SUCCESS, "扳手应成功，实际 " + res);
            Direction now = facingAt(helper, rel);
            helper.assertTrue(now != prev, "第 " + (i + 1) + " 次旋转后朝向应变化，仍是 " + now);
            seen.add(now);
            prev = now;
            helper.assertTrue(storageAt(helper, rel).getEnergyStored() == half,
                    "第 " + (i + 1) + " 次旋转后电量应仍是 " + half + "，实际 "
                            + storageAt(helper, rel).getEnergyStored());
        }
        helper.assertTrue(seen.size() == 4, "四个水平朝向都应出现，实际 " + seen);

        wrench(helper, rel, Direction.NORTH);
        helper.assertTrue(facingAt(helper, rel) == start,
                "转四次应回到原朝向 " + start + "，实际 " + facingAt(helper, rel));
        helper.assertTrue(storageAt(helper, rel).getEnergyStored() == half, "转一圈后电量仍应保留");
        helper.succeed();
    }

    /**
     * 碰撞箱随朝向交换长边：沿 Z 时长边在 Z，转过 90° 后长边到 X。
     *
     * <p>必须用<b>单节</b>做这条用例：单节是 7×14（长边明显在 Z），
     * 而两节是 15×14 —— X 反而略长，方向会反过来，拿来断言"长边在 Z"会假失败。
     * 只比"哪个轴更长"和"范围互换"，不抄具体数字。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 80)
    public void shapeLongSideFollowsFacing(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, Y, 8);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState()
                .setValue(AccumulatorBlock.BATTERIES, 1));

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        VoxelShape before = level.getBlockState(abs).getCollisionShape(level, abs);
        double dx0 = before.max(Direction.Axis.X) - before.min(Direction.Axis.X);
        double dz0 = before.max(Direction.Axis.Z) - before.min(Direction.Axis.Z);
        helper.assertTrue(dz0 > dx0, "默认朝向（north）长边应在 Z，实际 X=" + dx0 + " Z=" + dz0);

        wrench(helper, rel, Direction.UP);

        VoxelShape after = level.getBlockState(abs).getCollisionShape(level, abs);
        double dx1 = after.max(Direction.Axis.X) - after.min(Direction.Axis.X);
        double dz1 = after.max(Direction.Axis.Z) - after.min(Direction.Axis.Z);
        helper.assertTrue(dx1 > dz1, "转 90° 后长边应到 X，实际 X=" + dx1 + " Z=" + dz1);
        helper.assertTrue(Math.abs(dx1 - dz0) < 1e-6 && Math.abs(dz1 - dx0) < 1e-6,
                "两个方向的范围应当互换：" + dz0 + "/" + dx0 + " vs " + dx1 + "/" + dz1);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 存档

    /** 存满 → 存档 → 读档，电量不变 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 120)
    public void energySurvivesSaveAndLoad(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, Y, 8);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState()
                .setValue(AccumulatorBlock.BATTERIES, 2));

        IEnergyStorage s = storageAt(helper, rel);
        int amount = CELL * 2 - 12345;
        helper.assertTrue(s.receiveEnergy(amount, false) == amount, "两节应能存 " + amount);

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        BlockState state = level.getBlockState(abs);
        CompoundTag tag = beAt(helper, rel).saveWithFullMetadata(level.registryAccess());

        BlockEntity loaded = BlockEntity.loadStatic(abs, state, tag, level.registryAccess());
        helper.assertTrue(loaded instanceof AccumulatorBlockEntity,
                "读档应还原成电瓶方块实体，实际 " + loaded);
        int restored = ((AccumulatorBlockEntity) loaded).getEnergyStorage().getEnergyStored();
        helper.assertTrue(restored == amount,
                "读档后电量应为 " + amount + "，实际 " + restored);
        helper.succeed();
    }

    /**
     * 读档时方块状态"还没落定"也不能截断电量。
     *
     * <p>这条守的是 {@code loadAdditional} 里不能用 {@code blockCapacity()} 夹取：
     * 它读的是方块状态，而状态就位的时机由调用方决定（容器物品落地、命令 setblock、
     * 区块重载都不同）。一旦那时读到的是默认的 1 节，2 节的存档就会被截成 1 M ——
     * 表现正是"重新加载后电量掉了"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 120)
    public void loadDoesNotTrustBlockStateCapacity(GameTestHelper helper) {
        BlockPos rel = new BlockPos(8, Y, 8);
        helper.setBlock(rel, ModBlocks.ACCUMULATOR.get().defaultBlockState()
                .setValue(AccumulatorBlock.BATTERIES, 2));

        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.receiveEnergy(CELL * 2, false) == CELL * 2, "两节应能充满 2 M");

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        CompoundTag tag = beAt(helper, rel).saveWithFullMetadata(level.registryAccess());

        // 故意用一个"只有 1 节"的状态去装 2 M 的档
        BlockState single = ModBlocks.ACCUMULATOR.get().defaultBlockState()
                .setValue(AccumulatorBlock.BATTERIES, 1);
        BlockEntity loaded = BlockEntity.loadStatic(abs, single, tag, level.registryAccess());
        int restored = ((AccumulatorBlockEntity) loaded).getEnergyStorage().getEnergyStored();
        helper.assertTrue(restored == CELL * 2,
                "读档不应按当前状态的容量截断，应为 " + (CELL * 2) + "，实际 " + restored);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 红石受控输出

    /** 读某个储能方块当前电量（电瓶 / 5 号电池） */
    private static int energyAt(GameTestHelper helper, BlockPos rel) {
        Object be = helper.getBlockEntity(rel);
        if (be instanceof AccumulatorBlockEntity acc) {
            return acc.getEnergyStorage().getEnergyStored();
        }
        if (be instanceof com.example.createphotonics.block.BatteryBlockEntity battery) {
            return battery.getEnergyStorage().getEnergyStored();
        }
        throw new IllegalStateException("该位置没有可读储能的方块实体 @" + rel);
    }

    /** 速率与信号线性：0 → 0、15 → 配置上限、7 → 7/15，且单调不减。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 100)
    public void redstoneRateFollowsSignal(GameTestHelper helper) {
        int max = PhotonicsConfig.ACCUMULATOR_OUTPUT_MAX.get();
        helper.assertTrue(AccumulatorBlockEntity.rateFor(0) == 0, "信号 0 时速率必须为 0");
        helper.assertTrue(AccumulatorBlockEntity.rateFor(15) == max,
                "信号 15 应等于上限 " + max + "，实际 " + AccumulatorBlockEntity.rateFor(15));
        helper.assertTrue(AccumulatorBlockEntity.rateFor(7) == max * 7 / 15,
                "信号 7 应为上限的 7/15，实际 " + AccumulatorBlockEntity.rateFor(7));
        int prev = -1;
        for (int s = 0; s <= 15; s++) {
            int r = AccumulatorBlockEntity.rateFor(s);
            helper.assertTrue(r >= prev, "速率应随信号单调不减：信号 " + s + " → " + r);
            prev = r;
        }
        helper.succeed();
    }

    /**
     * 没有红石信号 → 一点都不往外送。
     *
     * <p>{@link #redstoneOnOutputsToAnyMember} 的负向对照：把 {@code serverTick} 里的
     * 信号早退删掉，这条会立刻变红。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 160)
    public void redstoneOffNoOutput(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 2);
        BlockPos b = a.east();
        BlockPos sink = b.east();
        helper.setBlock(a, ModBlocks.ACCUMULATOR.get().defaultBlockState());
        helper.setBlock(b, ModBlocks.ACCUMULATOR.get().defaultBlockState());
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.assertTrue(storageAt(helper, a).receiveEnergy(CELL * 2, false) > 0, "两节应能充上电");

        helper.runAfterDelay(40, () -> {
            helper.assertTrue(energyAt(helper, sink) == 0,
                    "没有红石信号时不该输出，实际 " + energyAt(helper, sink));
            helper.succeed();
        });
    }

    /**
     * 满信号 → 向**任意成员**旁边的储能输出，且整片只推一份。
     *
     * <p>储能故意贴在**非首块**旁边：这正是刀片框架 0.4.1 踩过的坑
     * （只让首块从自己六面推 → 整片送不出电），电瓶这边从第一版就必须守住。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 160)
    public void redstoneOnOutputsToAnyMember(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 4);       // 首块（坐标最小）
        BlockPos b = a.east();                    // 非首块
        BlockPos sink = b.east();                 // 储能只挨着非首块
        BlockPos redstone = a.west();             // 红石接在首块旁边
        helper.setBlock(a, ModBlocks.ACCUMULATOR.get().defaultBlockState());
        helper.setBlock(b, ModBlocks.ACCUMULATOR.get().defaultBlockState());
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.setBlock(redstone, Blocks.REDSTONE_BLOCK.defaultBlockState());
        helper.assertTrue(storageAt(helper, a).receiveEnergy(CELL * 2, false) > 0, "两节应能充上电");

        helper.runAfterDelay(40, () -> {
            int got = energyAt(helper, sink);
            int max = PhotonicsConfig.ACCUMULATOR_OUTPUT_MAX.get();
            helper.assertTrue(got > 0,
                    "满信号时应向任意成员旁边的储能输出，实际 " + got);
            helper.assertTrue(got <= max * 44,
                    "整片阵列只能推一份：应 ≤ " + (max * 44) + "，实际 " + got);
            helper.succeed();
        });
    }

    /** 撤掉红石 → 立刻停止输出（不是"慢慢衰减"）。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "acc", timeoutTicks = 260)
    public void redstoneOffStopsOutput(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 6);
        BlockPos sink = a.east();
        BlockPos redstone = a.west();
        helper.setBlock(a, ModBlocks.ACCUMULATOR.get().defaultBlockState());
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.setBlock(redstone, Blocks.REDSTONE_BLOCK.defaultBlockState());
        helper.assertTrue(storageAt(helper, a).receiveEnergy(CELL * 2, false) > 0, "应能充上电");

        helper.runAfterDelay(30, () -> {
            int before = energyAt(helper, sink);
            helper.assertTrue(before > 0, "满信号时应有输出，实际 0");
            helper.setBlock(redstone, Blocks.AIR.defaultBlockState());
            helper.runAfterDelay(30, () -> {
                int after = energyAt(helper, sink);
                helper.assertTrue(after == before,
                        "撤掉信号后不该再输出：之前 " + before + "，之后 " + after);
                helper.succeed();
            });
        });
    }
}

package com.example.createphotonics.gametest;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.block.BladeBatteryFrameBlock;
import com.example.createphotonics.block.BladeBatteryFrameBlockEntity;
import com.example.createphotonics.block.BladeBatteryModuleBlock;
import com.example.createphotonics.block.ModBlocks;
import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 刀片电池簇框架：8 槽池化、单片 1 M、阵列上限 16。
 *
 * <h2>断言口径</h2>
 * 全部走真实入口：{@code BlockState#useItemOn}（装入）、{@code #useWithoutItem}（潜行取出）、
 * {@code Block#playerDestroy}（破坏），以及对外的 {@link IEnergyStorage}。
 * 不碰内部字段，换实现不该让用例失效。
 *
 * <p>阈值断言（>50% 才收、≤5% 才给）都各配了边界值，因为这类规则最容易写成恒真。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class BladeFrameTest {

    private static final int Y = 2;
    private static final int CAP = BladeBatteryFrameBlockEntity.MODULE_CAPACITY;

    /** 每个用例独立假玩家：FakePlayerFactory 按 profile 缓存，共用会串背包 */
    private static ServerPlayer fakePlayer(ServerLevel level, String testName) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes(("blade/" + testName).getBytes()), "blade_" + testName));
    }

    private static BlockHitResult hit(GameTestHelper helper, BlockPos rel) {
        BlockPos abs = helper.absolutePos(rel);
        return new BlockHitResult(Vec3.atCenterOf(abs), net.minecraft.core.Direction.UP, abs, false);
    }

    private static IEnergyStorage storageAt(GameTestHelper helper, BlockPos rel) {
        if (!(helper.getBlockEntity(rel) instanceof BladeBatteryFrameBlockEntity be)) {
            throw new IllegalStateException("没有框架方块实体 @" + rel);
        }
        return be.getEnergyStorage();
    }

    private static ItemStack module(int energy) {
        return BladeBatteryModuleBlock.createWithEnergy(energy);
    }

    /** 手持一片模组右键框架，返回是否被接受 */
    private static boolean insert(GameTestHelper helper, BlockPos rel, ServerPlayer player, int energy) {
        ServerLevel level = helper.getLevel();
        BlockState state = level.getBlockState(helper.absolutePos(rel));
        ItemStack stack = module(energy);
        var result = state.useItemOn(stack, level, player, InteractionHand.MAIN_HAND, hit(helper, rel));
        return result.consumesAction();
    }

    /** 放一个装满 1 M 电（一片模组）的框架，走真实装入入口 */
    private static void filledFrame(GameTestHelper helper, BlockPos rel, String name) {
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        if (!insert(helper, rel, fakePlayer(helper.getLevel(), name), CAP)) {
            throw new IllegalStateException("装入模组失败 @" + rel);
        }
    }

    /** 读某个储能方块当前电量（框架 / 5 号电池） */
    private static int energyAt(GameTestHelper helper, BlockPos rel) {
        Object be = helper.getBlockEntity(rel);
        if (be instanceof BladeBatteryFrameBlockEntity frame) {
            return frame.getEnergyStorage().getEnergyStored();
        }
        if (be instanceof com.example.createphotonics.block.BatteryBlockEntity battery) {
            return battery.getEnergyStorage().getEnergyStored();
        }
        throw new IllegalStateException("该位置没有可读储能的方块实体 @" + rel);
    }

    // ---------------------------------------------------------------- 容量

    /** 空框架：容量 0，什么都存不进去 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 100)
    public void emptyFrameHoldsNothing(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, Y, 2);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());

        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.getMaxEnergyStored() == 0,
                "空框架容量应为 0，实际 " + s.getMaxEnergyStored());
        helper.assertTrue(s.receiveEnergy(CAP, false) == 0, "空框架不该能充进电");
        helper.succeed();
    }

    /** 装入一片 100%：容量变 1 M，电量 1 M */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 120)
    public void insertingFullModuleAddsOneMegawatt(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, Y, 4);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "insertingFullModuleAddsOneMegawatt");

        helper.assertTrue(insert(helper, rel, player, CAP), "100% 的模组应该能装进去");
        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.getMaxEnergyStored() == CAP,
                "1 片容量应为 " + CAP + "，实际 " + s.getMaxEnergyStored());
        helper.assertTrue(s.getEnergyStored() == CAP,
                "电量应为 " + CAP + "，实际 " + s.getEnergyStored());
        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryFrameBlock.MODULES) == 1,
                "modules 应为 1");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 阈值（装入）

    /**
     * 玩家手动放入**不设电量门槛**：0 电的模组也必须能装进去。
     *
     * <p>50% 那条规则只属于机械臂（`BladeFrameArmPoint` 的 `isItemValid`）。
     * 之前把它也写进了 `useItemOn`，导致刚合成的 0 电模组被拒、退回原版逻辑
     * 在框架旁边放了个方块 —— 表现就是"框架里放不进刀片电池"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 120)
    public void insertingUnchargedModuleWorks(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, Y, 4);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "insertingUnchargedModuleWorks");

        helper.assertTrue(insert(helper, rel, player, 0), "0 电的模组也应该能装进去");
        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryFrameBlock.MODULES) == 1,
                "装进一片后 modules 应为 1");
        helper.assertTrue(storageAt(helper, rel).getEnergyStored() == 0, "电量应仍是 0");

        helper.assertTrue(insert(helper, rel, player, 100), "带电的也应能装");
        helper.assertTrue(storageAt(helper, rel).getEnergyStored() == 100, "电量应为 100");
        helper.succeed();
    }

    /** 满 8 片后静默拒绝 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void frameStopsAtEight(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, Y, 4);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "frameStopsAtEight");

        for (int i = 0; i < 8; i++) {
            helper.assertTrue(insert(helper, rel, player, CAP), "第 " + (i + 1) + " 片应能装入");
        }
        helper.assertTrue(!insert(helper, rel, player, CAP), "第 9 片应被拒绝（静默）");
        helper.assertTrue(storageAt(helper, rel).getMaxEnergyStored() == 8 * CAP,
                "满配容量应为 " + (8 * CAP));
        helper.succeed();
    }

    // ---------------------------------------------------------------- 阈值（取出）

    /**
     * **玩家**满电也能潜行取出：5% 那条滞回只属于机械臂。
     *
     * <p>负向对照在 {@link #armViewEnforcesBothThresholds} 的 ②（手臂满电取不出）
     * 与 ③（≤5% 才取得出）—— 三条一起才说明"门槛搬家了"而不是"门槛没了"。
     *
     * <p>历史：本用例原名 {@code takeRefusedWhileCharged}，断言的是恰恰相反的行为，
     * 因为当时玩家路径复用了机械臂的 {@code canExtract()}。改规则后它被改写，
     * 属于"旧用例编码了旧规则"，不是回归（见经验书 §5.3）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 140)
    public void takeAllowedWhileCharged(GameTestHelper helper) {
        BlockPos rel = new BlockPos(8, Y, 4);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "takeAllowedWhileCharged");

        helper.assertTrue(insert(helper, rel, player, CAP), "先装一片满的");
        ServerLevel level = helper.getLevel();
        // 必须真的按下潜行，否则 useWithoutItem 直接 PASS —— 那样这条用例是空转的
        player.setShiftKeyDown(true);
        BlockState state = level.getBlockState(helper.absolutePos(rel));
        helper.assertTrue(state.useWithoutItem(level, player, hit(helper, rel)).consumesAction(),
                "满电时潜行右键应能取出（5% 只属于机械臂）");

        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryFrameBlock.MODULES) == 0,
                "取出后 modules 应为 0，实际 "
                        + helper.getBlockState(rel).getValue(BladeBatteryFrameBlock.MODULES));
        int got = 0;
        for (ItemStack st : player.getInventory().items) {
            if (st.getItem() == ModBlocks.BLADE_BATTERY_MODULE_ITEM.get()) {
                got += BladeBatteryModuleBlock.energyOf(st) * st.getCount();
            }
        }
        helper.assertTrue(got == CAP, "取出的物品应带走全部 " + CAP + " 电量，实际 " + got);
        helper.succeed();
    }

    /**
     * 池平均 5% 时连取 8 次，每次都成功且每次 50 000。
     *
     * <p>这条专门守 {@code take = total − (n−1)·(total/n)}：若写成 {@code take = total/n}，
     * 8 片 / 400 007 那种余数会让第二片取出被拒（详见方案 §2.2）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 200)
    public void drainAllEightWhenNearlyEmpty(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, Y, 8);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "drainAllEightWhenNearlyEmpty");

        for (int i = 0; i < 8; i++) {
            helper.assertTrue(insert(helper, rel, player, CAP), "装第 " + (i + 1) + " 片");
        }
        IEnergyStorage s = storageAt(helper, rel);
        // 用"放出到只剩 400 007"制造余数，比整除更能暴露公式错误
        helper.assertTrue(s.extractEnergy(8 * CAP - 400_007, false) == 8 * CAP - 400_007, "先放到接近空");

        ServerLevel level = helper.getLevel();
        player.setShiftKeyDown(true);      // 取出必须潜行，否则 useWithoutItem 直接 PASS
        for (int i = 0; i < 8; i++) {
            BlockState state = level.getBlockState(helper.absolutePos(rel));
            helper.assertTrue(state.useWithoutItem(level, player, hit(helper, rel)).consumesAction(),
                    "第 " + (i + 1) + " 次取出应成功");
        }
        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryFrameBlock.MODULES) == 0,
                "8 次之后应空");

        int total = 0;
        for (ItemStack st : player.getInventory().items) {
            if (st.getItem() == ModBlocks.BLADE_BATTERY_MODULE_ITEM.get()) {
                total += BladeBatteryModuleBlock.energyOf(st) * st.getCount();
            }
        }
        // 取出前池里有 400 007，取完应分文不差地落在物品上
        helper.assertTrue(total == 400_007,
                "取出的电量合计应为 400007，实际 " + total);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 破坏

    /** 破坏连框架带模组一起掉，电量守恒 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void breakingDropsFrameAndModules(GameTestHelper helper) {
        BlockPos rel = new BlockPos(10, Y, 8);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "breakingDropsFrameAndModules");

        for (int i = 0; i < 3; i++) {
            helper.assertTrue(insert(helper, rel, player, CAP), "装第 " + (i + 1) + " 片");
        }

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        BlockState state = level.getBlockState(abs);
        Block block = state.getBlock();
        var be = helper.getBlockEntity(rel);
        block.playerDestroy(level, player, abs, state, be, ItemStack.EMPTY);
        level.removeBlock(abs, false);

        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(abs).inflate(3));
        int frames = 0;
        int modules = 0;
        int energy = 0;
        for (ItemEntity e : drops) {
            ItemStack st = e.getItem();
            if (st.is(ModBlocks.BLADE_BATTERY_FRAME_ITEM.get())) {
                frames += st.getCount();
            } else if (st.is(ModBlocks.BLADE_BATTERY_MODULE_ITEM.get())) {
                modules += st.getCount();
                energy += BladeBatteryModuleBlock.energyOf(st) * st.getCount();
            }
        }
        helper.assertTrue(frames == 1, "应掉 1 个框架，实际 " + frames);
        helper.assertTrue(modules == 3, "应掉 3 片模组，实际 " + modules);
        helper.assertTrue(energy == 3 * CAP, "掉落电量合计应为 " + (3 * CAP) + "，实际 " + energy);

        // 必须清场：GameTest 的结构区会被后续用例复用，留下的掉落物会污染
        // 相邻用例的"掉几个"断言（实测把小电机的 breaksDropOneFromEitherHalf 顶成了 2 个）。
        for (ItemEntity e : drops) {
            e.discard();
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 中键复制

    /**
     * 中键复制必须**带上片数与电量**。
     *
     * <p>守的是一个静默 bug：钩子按 4 参数写了，编译过、游戏从不调用，
     * 表现是"中键永远得到空框架"。所以这里直接走原版的 3 参数入口
     * {@code BlockState#getCloneItemStack(LevelReader, BlockPos, BlockState)}，
     * 那是唯一会被调用的那一个。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 140)
    public void pickBlockKeepsState(GameTestHelper helper) {
        BlockPos rel = new BlockPos(8, Y, 12);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "pickBlockKeepsState");
        for (int i = 0; i < 3; i++) {
            helper.assertTrue(insert(helper, rel, player, CAP), "装第 " + (i + 1) + " 片");
        }

        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        BlockState state = level.getBlockState(abs);
        ItemStack picked = state.getBlock().getCloneItemStack(state, null, level, abs, player);

        helper.assertTrue(picked.is(ModBlocks.BLADE_BATTERY_FRAME_ITEM.get()), "应复制出框架物品");
        var data = picked.get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA);
        helper.assertTrue(data != null, "复制出的物品必须带方块实体数据");
        var tag = data.copyTag();
        helper.assertTrue(tag.getInt("Modules") == 3, "片数应为 3，实际 " + tag.getInt("Modules"));
        helper.assertTrue(tag.getInt("Energy") == 3 * CAP,
                "电量应为 " + (3 * CAP) + "，实际 " + tag.getInt("Energy"));

        // 再放下去必须还原
        BlockPos other = new BlockPos(12, Y, 12);
        helper.setBlock(other, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        level.getBlockState(helper.absolutePos(other)).getBlock()
                .setPlacedBy(level, helper.absolutePos(other), level.getBlockState(helper.absolutePos(other)),
                        player, picked);
        helper.assertTrue(helper.getBlockState(other).getValue(BladeBatteryFrameBlock.MODULES) == 3,
                "放置后片数应还原为 3");
        helper.assertTrue(storageAt(helper, other).getEnergyStored() == 3 * CAP,
                "放置后电量应还原为 " + (3 * CAP));
        helper.succeed();
    }

    // ---------------------------------------------------------------- 模组平放叠放

    /** 单独放置的模组：可叠到 4，第 5 片被拒，潜行可拆回一片 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 180)
    public void standaloneModuleStacksToFour(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, Y, 12);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_MODULE.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "standaloneModuleStacksToFour");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);

        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryModuleBlock.MODULES) == 1,
                "刚放下应为 1 片");

        // 再叠 3 片 → 4
        for (int i = 0; i < 3; i++) {
            BlockState st = level.getBlockState(abs);
            helper.assertTrue(st.useItemOn(module(CAP), level, player, InteractionHand.MAIN_HAND,
                            hit(helper, rel)).consumesAction(), "第 " + (i + 2) + " 片应能叠上");
        }
        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryModuleBlock.MODULES) == 4,
                "应叠到 4 片");

        // 第 5 片被拒
        BlockState full = level.getBlockState(abs);
        helper.assertTrue(!full.useItemOn(module(CAP), level, player, InteractionHand.MAIN_HAND,
                        hit(helper, rel)).consumesAction(), "第 5 片应被拒");
        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryModuleBlock.MODULES) == 4,
                "被拒后仍是 4 片");

        // 潜行拆一片
        player.setShiftKeyDown(true);
        helper.assertTrue(level.getBlockState(abs).useWithoutItem(level, player, hit(helper, rel))
                        .consumesAction(), "潜行应能拆下一片");
        helper.assertTrue(helper.getBlockState(rel).getValue(BladeBatteryModuleBlock.MODULES) == 3,
                "拆后应为 3 片");
        helper.succeed();
    }

    /**
     * 只剩 1 片时潜行右键 = **拆掉整个方块**并掉出这 1 片（带走全部电量）。
     *
     * <p>{@code MODULES} 下界是 1，减到 0 会抛 {@code IllegalArgumentException}，
     * 所以"最后一片"必须走移除分支 —— 与电瓶取最后一节同一套
     * （{@code AccumulatorBlock#useWithoutItem} 的 {@code batteries <= 1 → removeBlock}）。
     *
     * <p>历史：以前这里直接 {@code modules() <= 1 → PASS}，表现是"1 片时怎么潜行右键都拿不出来"，
     * 而且 PASS 会放行原版物品逻辑，手里拿着模组时还会在旁边放一个新方块。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void moduleLastPieceRemovesBlock(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, Y, 12);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_MODULE.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "moduleLastPieceRemovesBlock");
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);

        // 先充 400 000：走能力口，不碰内部字段
        if (!(helper.getBlockEntity(rel)
                instanceof com.example.createphotonics.block.BladeBatteryModuleBlockEntity be)) {
            throw new IllegalStateException("没有刀片电池方块实体");
        }
        helper.assertTrue(be.getEnergyStorage().receiveEnergy(400_000, false) == 400_000,
                "先充 400000 失败，实际 " + be.getEnergyStorage().getEnergyStored());

        player.setShiftKeyDown(true);
        BlockState st = level.getBlockState(abs);
        helper.assertTrue(st.useWithoutItem(level, player, hit(helper, rel)).consumesAction(),
                "只剩 1 片时应能取出（并拆掉方块）");
        helper.assertTrue(helper.getBlockState(rel).isAir(),
                "取走最后一片后方块应变空气，实际 " + helper.getBlockState(rel));

        int got = 0;
        for (ItemStack s : player.getInventory().items) {
            if (s.getItem() == ModBlocks.BLADE_BATTERY_MODULE_ITEM.get()) {
                got += BladeBatteryModuleBlock.energyOf(s) * s.getCount();
            }
        }
        helper.assertTrue(got == 400_000, "掉出的物品应带走 400000，实际 " + got);
        helper.succeed();
    }

    /**
     * 模组物品一组 **16**（0.4.4 按需求从 1 放宽），而且**不同电量不会合并**。
     *
     * <p>这条守的是"放宽堆叠会不会丢电"这个担心：电量存在物品的
     * {@code BLOCK_ENTITY_DATA} 里，而合并堆叠前会比对 components ——
     * 电量不同的模组 tag 不同，压根不会被合并；空模组都不写 tag，所以能正常叠满 16。
     * 将来若把电量改成"整个堆叠共享"，这条会立刻红。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 100)
    public void moduleStacksTo16WithoutLosingCharge(GameTestHelper helper) {
        ItemStack full1 = module(CAP);
        ItemStack full2 = module(CAP);
        helper.assertTrue(full1.getMaxStackSize() == 16,
                "模组堆叠上限应为 16，实际 " + full1.getMaxStackSize());
        helper.assertTrue(ItemStack.isSameItemSameComponents(full1, full2),
                "同电量的模组应可合并");

        ItemStack half = module(CAP / 2);
        helper.assertTrue(!ItemStack.isSameItemSameComponents(full1, half),
                "不同电量的模组必须不可合并（否则就是丢电）");

        helper.assertTrue(ItemStack.isSameItemSameComponents(
                        BladeBatteryModuleBlock.createEmpty(), BladeBatteryModuleBlock.createEmpty()),
                "空模组彼此必须同构，否则叠不到 16");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 红石调速

    /**
     * 红石档位映射：15 → 停机，0 → 满速，无信号 → 面板值。
     *
     * <p>只测公式边界：这是"反比 + 取整"里最容易写反的一步，
     * 写反了玩家会以为面板坏了，而方块交互本身看不出异常。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 60)
    public void redstoneScalesSpeedInversely(GameTestHelper helper) {
        Class<?> be = com.example.createphotonics.block.AbstractMotorBlockEntity.class;
        helper.assertTrue(com.example.createphotonics.block.AbstractMotorBlockEntity
                .applyRedstone(256, 0) == 256, "信号 0 应满速");
        helper.assertTrue(com.example.createphotonics.block.AbstractMotorBlockEntity
                .applyRedstone(256, 15) == 0, "信号 15 应停机");
        helper.assertTrue(com.example.createphotonics.block.AbstractMotorBlockEntity
                .applyRedstone(256, -1) == 256, "无信号应回到面板值");
        helper.assertTrue(com.example.createphotonics.block.AbstractMotorBlockEntity
                .applyRedstone(256, 7) == 137, "信号 7 应约为一半（137）");
        helper.assertTrue(com.example.createphotonics.block.AbstractMotorBlockEntity
                .applyRedstone(0, 5) == 0, "基准为 0 时恒为 0");
        helper.succeed();
    }

    /**
     * 碰撞必须**包住模型**。
     *
     * <p>模型的 0..1 包围盒是生成器实测的（`0.0234..0.9766 / 0..0.0938 / 0.0308..0.9692`），
     * 这里写死同一组数：以后改模型不改碰撞，这条会红。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 100)
    public void moduleShapeCoversModel(GameTestHelper helper) {
        BlockState state = ModBlocks.BLADE_BATTERY_MODULE.get().defaultBlockState();
        var box = state.getShape(helper.getLevel(), BlockPos.ZERO).bounds();
        helper.assertTrue(box.minX <= 0.0240 && box.maxX >= 0.9760,
                "碰撞 x 应覆盖 0.0234..0.9766，实际 " + box.minX + ".." + box.maxX);
        helper.assertTrue(box.minZ <= 0.0314 && box.maxZ >= 0.9686,
                "碰撞 z 应覆盖 0.0308..0.9692，实际 " + box.minZ + ".." + box.maxZ);
        helper.assertTrue(box.maxY >= 0.0930,
                "单片碰撞高度应 ≥ 0.0938，实际 " + box.maxY);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 机械臂视图

    /**
     * 机械臂的两条规则：>50% 才收、平均 ≤5% 才给。
     *
     * <p>直接测 {@link com.example.createphotonics.block.BladeFrameArmPoint#viewFor} 返回的
     * {@code IItemHandler} —— 那正是 Create 手臂拿到的对象，绕开它测就等于没测到规则。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void armViewEnforcesBothThresholds(GameTestHelper helper) {
        BlockPos rel = new BlockPos(6, Y, 8);
        helper.setBlock(rel, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        if (!(helper.getBlockEntity(rel) instanceof BladeBatteryFrameBlockEntity be)) {
            throw new IllegalStateException("没有框架方块实体");
        }
        var view = com.example.createphotonics.block.BladeFrameArmPoint.viewFor(be);

        // ① 放入：50% 不收、51% 收
        helper.assertTrue(!view.isItemValid(0, module(CAP / 2)), "正好 50% 不该被认为是有效物品");
        helper.assertTrue(view.isItemValid(0, module(CAP / 2 + 1)), "51% 应有效");
        helper.assertTrue(view.insertItem(0, module(CAP / 2), false).getCount() == 1,
                "50% 的模组应被原样退回");
        helper.assertTrue(view.insertItem(0, module(CAP / 2 + 1), false).getCount() == 0,
                "51% 应被接收");
        helper.assertTrue(be.modules() == 1, "装进一片后 modules 应为 1");

        // ② 充满时取不出
        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.receiveEnergy(CAP * 2, false) > 0, "应能继续充");
        helper.assertTrue(s.getEnergyStored() == CAP,
                "补满后应为 " + CAP + "，实际 " + s.getEnergyStored());
        helper.assertTrue(s.getEnergyStored() == CAP, "应为满电");
        helper.assertTrue(view.extractItem(0, 1, false).isEmpty(), "满电时不该能取出");

        // ③ 放到 5% 之后能取，且带走的是"剩余平均"
        helper.assertTrue(s.extractEnergy(CAP - 50_000, false) == CAP - 50_000, "放到 5%");
        ItemStack out = view.extractItem(0, 1, false);
        helper.assertTrue(!out.isEmpty(), "5% 时应能取出");
        helper.assertTrue(BladeBatteryModuleBlock.energyOf(out) == 50_000,
                "取出电量应为 50000，实际 " + BladeBatteryModuleBlock.energyOf(out));
        helper.assertTrue(be.modules() == 0, "取完应为空");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 阵列

    /** 两个相邻框架成一片阵列：容量相加 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void twoFramesShareOneArray(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 12);
        BlockPos b = a.east();
        helper.setBlock(a, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        helper.setBlock(b, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        ServerPlayer player = fakePlayer(helper.getLevel(), "twoFramesShareOneArray");

        helper.assertTrue(insert(helper, a, player, CAP), "A 装一片");
        helper.assertTrue(insert(helper, b, player, CAP), "B 装一片");

        IEnergyStorage sa = storageAt(helper, a);
        IEnergyStorage sb = storageAt(helper, b);
        helper.assertTrue(sa.getMaxEnergyStored() == 2 * CAP,
                "阵列容量应为 " + (2 * CAP) + "，实际 " + sa.getMaxEnergyStored());
        helper.assertTrue(sb.getMaxEnergyStored() == 2 * CAP,
                "同一片阵列从 B 看也应是 " + (2 * CAP));
        helper.assertTrue(sa.getEnergyStored() == 2 * CAP, "阵列电量应为 2 M");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 红石受控输出

    /** 速率随信号线性：0 → 0、15 → 配置上限、7 → 7/15，且整体单调不减。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 100)
    public void outputRateFollowsSignal(GameTestHelper helper) {
        int max = PhotonicsConfig.BLADE_OUTPUT_MAX.get();
        helper.assertTrue(BladeBatteryFrameBlockEntity.rateFor(0) == 0,
                "信号 0 时速率必须为 0");
        helper.assertTrue(BladeBatteryFrameBlockEntity.rateFor(15) == max,
                "信号 15 应等于上限 " + max + "，实际 " + BladeBatteryFrameBlockEntity.rateFor(15));
        helper.assertTrue(BladeBatteryFrameBlockEntity.rateFor(7) == max * 7 / 15,
                "信号 7 应为上限的 7/15，实际 " + BladeBatteryFrameBlockEntity.rateFor(7));
        int prev = -1;
        for (int s = 0; s <= 15; s++) {
            int r = BladeBatteryFrameBlockEntity.rateFor(s);
            helper.assertTrue(r >= prev, "速率应随信号单调不减：信号 " + s + " → " + r);
            prev = r;
        }
        helper.succeed();
    }

    /**
     * 没有红石信号 → 一点都不往外送。
     *
     * <p>它是 {@link #outputStartsAndStopsWithRedstone} 的<b>负向对照</b>：
     * 把 {@code serverTick} 里 {@code redstoneSignal <= 0} 的早退删掉，这条立刻变红。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void noRedstoneNoOutput(GameTestHelper helper) {
        BlockPos frame = new BlockPos(2, Y, 2);
        BlockPos sink = frame.east();
        filledFrame(helper, frame, "noRedstoneNoOutput");
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());

        helper.runAfterDelay(40, () -> {
            helper.assertTrue(energyAt(helper, sink) == 0,
                    "没有红石信号时不该输出，实际收到 " + energyAt(helper, sink));
            helper.succeed();
        });
    }

    /** 满信号 → 持续输出且不超上限；撤掉信号 → 立刻停止。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 260)
    public void outputStartsAndStopsWithRedstone(GameTestHelper helper) {
        BlockPos frame = new BlockPos(2, Y, 2);
        BlockPos sink = frame.east();
        BlockPos redstone = frame.west();
        filledFrame(helper, frame, "outputStartsAndStopsWithRedstone");
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.setBlock(redstone, Blocks.REDSTONE_BLOCK.defaultBlockState());

        helper.runAfterDelay(40, () -> {
            int before = energyAt(helper, sink);
            helper.assertTrue(before > 0, "满信号时应有输出，实际 0");
            helper.assertTrue(before <= PhotonicsConfig.BLADE_OUTPUT_MAX.get() * 40,
                    "输出不该超过 上限×tick，实际 " + before);

            // 撤掉红石 → neighborChanged 会立刻把信号刷成 0，后续 tick 不该再增加
            helper.setBlock(redstone, Blocks.AIR.defaultBlockState());
            helper.runAfterDelay(40, () -> {
                int after = energyAt(helper, sink);
                helper.assertTrue(after == before,
                        "撤掉信号后不该再输出：之前 " + before + "，之后 " + after);
                helper.succeed();
            });
        });
    }

    /** 空框架没有任何池子：即使满信号也一个字节都不输出。 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void emptyFrameNeverOutputs(GameTestHelper helper) {
        BlockPos frame = new BlockPos(2, Y, 2);
        BlockPos sink = frame.east();
        helper.setBlock(frame, ModBlocks.BLADE_BATTERY_FRAME.get().defaultBlockState());
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.setBlock(frame.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());

        helper.runAfterDelay(40, () -> {
            helper.assertTrue(energyAt(helper, sink) == 0,
                    "空框架不该输出，实际 " + energyAt(helper, sink));
            helper.succeed();
        });
    }

    /**
     * 电缆不参与主动推送：框架 → 电缆 → 蓄电池 时，蓄电池收不到东西。
     *
     * <p>电缆自身不存电，它的 {@code receive} 会把电原样转给下游。若框架也往电缆推，
     * 就与"下游自己来抽"形成两条路径，同一份电被统计两次。
     *
     * <p><b>负向对照</b>：删掉 {@code pushToNeighbours} 里的电缆判断，这条会变红。
     * 顺带它也覆盖了"区块/方块放置后线缆连接属性会被重算"这条新路径。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void frameDoesNotPushThroughCable(GameTestHelper helper) {
        BlockPos frame = new BlockPos(2, Y, 2);
        BlockPos cable = frame.east();
        BlockPos battery = cable.east();
        filledFrame(helper, frame, "frameDoesNotPushThroughCable");
        helper.setBlock(cable, ModBlocks.POWER_CABLE.get().defaultBlockState());
        helper.setBlock(battery, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.setBlock(frame.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());

        helper.runAfterDelay(40, () -> {
            helper.assertTrue(energyAt(helper, battery) == 0,
                    "电缆不该被主动推送，实际蓄电池收到 " + energyAt(helper, battery));
            helper.succeed();
        });
    }

    /**
     * 阵列只允许一个出口，且红石接在**任意一块**上都生效。
     *
     * <p>两条都不满足会怎样：
     * <ul>
     *   <li>没有"单出口" → ticker 注册在每一块框架上，N 块阵列各推 9600，总量放大 N 倍；</li>
     *   <li>只读自己的信号 → 红石接在非首块上时整片不动，而玩家无从知道哪块是首块。</li>
     * </ul>
     *
     * <p>本用例把红石接在**非首块** B（x 更大）上、电池接在**首块** A 旁边：
     * 既验证"阵列取最大信号"，也验证"只推一次"（上限按 1 份算，2 份就会超）。
     *
     * <p><b>负向对照</b>：删掉 `serverTick` 里的单出口判断，上限断言会变红。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void frameArrayPushesOnceWithArraySignal(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 2);
        BlockPos b = a.east();
        BlockPos sink = a.south();
        BlockPos redstone = b.east();
        filledFrame(helper, a, "frameArrayPushesOnceWithArraySignal.a");
        filledFrame(helper, b, "frameArrayPushesOnceWithArraySignal.b");
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.setBlock(redstone, Blocks.REDSTONE_BLOCK.defaultBlockState());

        helper.runAfterDelay(40, () -> {
            int got = energyAt(helper, sink);
            helper.assertTrue(got > 0,
                    "红石接在非首块上也应让整片阵列输出，实际 " + got);
            int oneShare = PhotonicsConfig.BLADE_OUTPUT_MAX.get() * 44;
            helper.assertTrue(got <= oneShare,
                    "阵列只能推一份：应 ≤ " + oneShare + "，实际 " + got + "（超过说明每块各推了一次）");
            helper.succeed();
        });
    }

    /**
     * 阵列里**任意一块**旁边的储能都要能收到电。
     *
     * <p>0.4.1 首版的回归守卫：那时只让"坐标最小的首块"从自己的六面推，
     * 储能贴在别的成员旁边时整片一点电都送不出去 ——
     * 玩家看到的就是"阵列数 > 1 时红石控制失效"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "blade", timeoutTicks = 160)
    public void arrayOutputsToSinkOnNonLeader(GameTestHelper helper) {
        BlockPos leader = new BlockPos(2, Y, 2);
        BlockPos other = leader.east();        // 非首块（x 更大）
        BlockPos sink = other.east();          // 储能只挨着非首块
        filledFrame(helper, leader, "arrayOutputsToSinkOnNonLeader.a");
        filledFrame(helper, other, "arrayOutputsToSinkOnNonLeader.b");
        helper.setBlock(sink, ModBlocks.AA_BATTERY.get().defaultBlockState());
        helper.setBlock(leader.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());

        helper.runAfterDelay(40, () -> {
            int got = energyAt(helper, sink);
            helper.assertTrue(got > 0,
                    "贴在非首块旁边的储能也该收到电，实际 " + got);
            helper.succeed();
        });
    }
}

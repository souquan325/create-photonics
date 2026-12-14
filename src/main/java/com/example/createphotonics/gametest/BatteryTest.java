package com.example.createphotonics.gametest;

import com.example.createphotonics.block.BatteryBlock;
import com.example.createphotonics.block.BatteryBlockEntity;
import com.example.createphotonics.block.ModBlocks;
import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 5 号电池：单节 2 M FE、同轴最多 5 节成组、容量与电量按组累加、破坏保留电量。
 *
 * <h2>测的是"对外看到的行为"，不是内部分组函数</h2>
 * 所有断言都走 {@code IEnergyStorage}（方块暴露给管道/发电机的那个接口），
 * 以及 {@code playerDestroy} 产生的掉落物。这样即使以后换了分组实现，
 * 只要"组内读数一致、挖下来不丢电"还成立，用例就不用改。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class BatteryTest {

    /** 模板地板在 y=1，测试方块统一摆在 y=2 的空中 */
    private static final int Y = 2;

    private static final int CELL = BatteryBlockEntity.CELL_CAPACITY;

    private static ServerPlayer fakePlayer(ServerLevel level) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes("battery_test".getBytes()), "battery_test"));
    }

    private static BlockState cell(Direction.Axis axis) {
        return ModBlocks.AA_BATTERY.get().defaultBlockState().setValue(BatteryBlock.AXIS, axis);
    }

    private static BatteryBlockEntity beAt(GameTestHelper helper, BlockPos rel) {
        return helper.getBlockEntity(rel);
    }

    private static IEnergyStorage storageAt(GameTestHelper helper, BlockPos rel) {
        BatteryBlockEntity be = beAt(helper, rel);
        if (be == null) {
            throw new IllegalStateException("没有电池方块实体 @" + rel);
        }
        return be.getEnergyStorage();
    }

    // ---------------------------------------------------------------- 容量

    /** 单节：容量 2 M，能进能出 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void singleCellHoldsTwoMegawatt(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, Y, 2);
        helper.setBlock(rel, cell(Direction.Axis.X));

        IEnergyStorage s = storageAt(helper, rel);
        helper.assertTrue(s.getMaxEnergyStored() == CELL,
                "单节容量应为 " + CELL + "，实际 " + s.getMaxEnergyStored());

        helper.assertTrue(s.receiveEnergy(CELL / 2, false) == CELL / 2,
                "应能充入一半容量");
        helper.assertTrue(s.getEnergyStored() == CELL / 2,
                "充入后读数应为 " + (CELL / 2) + "，实际 " + s.getEnergyStored());

        helper.assertTrue(s.receiveEnergy(CELL * 2, false) == CELL / 2,
                "超出容量的部分不应被接受（只该再进 " + (CELL / 2) + "）");
        helper.assertTrue(s.getEnergyStored() == CELL, "应已充满");

        helper.assertTrue(s.extractEnergy(CELL / 4, false) == CELL / 4, "应能放出四分之一");
        helper.assertTrue(s.getEnergyStored() == CELL - CELL / 4,
                "放电后读数应为 " + (CELL - CELL / 4) + "，实际 " + s.getEnergyStored());
        helper.succeed();
    }

    /**
     * 3 节同轴相连：容量 6 M，任意一节看到的读数都一样（统一管理）。
     *
     * <p>这是"连成整体后容量与已存储能量按整体累加"的直接断言。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "battery", timeoutTicks = 120)
    public void chainSharesCapacityAndEnergy(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 2);
        BlockPos b = new BlockPos(3, Y, 2);
        BlockPos c = new BlockPos(4, Y, 2);
        for (BlockPos p : new BlockPos[]{a, b, c}) {
            helper.setBlock(p, cell(Direction.Axis.X));
        }

        helper.runAfterDelay(3, () -> {
            int expectedCap = CELL * 3;
            for (BlockPos p : new BlockPos[]{a, b, c}) {
                IEnergyStorage s = storageAt(helper, p);
                helper.assertTrue(s.getMaxEnergyStored() == expectedCap,
                        p + " 处容量应为 " + expectedCap + "，实际 " + s.getMaxEnergyStored());
            }

            // 从中间那一节充电，两端都应看到同样的读数
            IEnergyStorage mid = storageAt(helper, b);
            helper.assertTrue(mid.receiveEnergy(CELL * 3, false) == CELL * 3,
                    "应能充满整组（" + expectedCap + "）");
            for (BlockPos p : new BlockPos[]{a, b, c}) {
                helper.assertTrue(storageAt(helper, p).getEnergyStored() == expectedCap,
                        p + " 处读数应为 " + expectedCap + "，实际 "
                                + storageAt(helper, p).getEnergyStored());
            }

            // 从一端放电，三节同时下降
            helper.assertTrue(storageAt(helper, a).extractEnergy(CELL, false) == CELL,
                    "应能放出一节的量");
            for (BlockPos p : new BlockPos[]{a, b, c}) {
                helper.assertTrue(storageAt(helper, p).getEnergyStored() == CELL * 2,
                        p + " 处应剩 " + (CELL * 2) + "，实际 "
                                + storageAt(helper, p).getEnergyStored());
            }
            helper.succeed();
        });
    }

    /**
     * 第 6 节不得接入前 5 节：整串按 5 切段，最后多出来的一节自成一"组"。
     *
     * <p>需求原文"整体按 1×1×5 尺寸限制，长度超过 5 时不得继续连接"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "battery", timeoutTicks = 120)
    public void sixthCellStartsItsOwnGroup(GameTestHelper helper) {
        for (int i = 0; i < 6; i++) {
            helper.setBlock(new BlockPos(2 + i, Y, 6), cell(Direction.Axis.X));
        }

        helper.runAfterDelay(3, () -> {
            IEnergyStorage first = storageAt(helper, new BlockPos(2, Y, 6));
            helper.assertTrue(first.getMaxEnergyStored() == CELL * 5,
                    "前 5 节容量应为 " + (CELL * 5) + "，实际 " + first.getMaxEnergyStored());

            IEnergyStorage sixth = storageAt(helper, new BlockPos(7, Y, 6));
            helper.assertTrue(sixth.getMaxEnergyStored() == CELL,
                    "第 6 节应自成一节（容量 " + CELL + "），实际 " + sixth.getMaxEnergyStored());

            // 前 5 节充到满，第 6 节必须还是 0 —— 证明确实分成两组
            first.receiveEnergy(CELL * 5, false);
            helper.assertTrue(sixth.getEnergyStored() == 0,
                    "第 6 节不应被前 5 节的电量影响，实际 " + sixth.getEnergyStored());
            helper.succeed();
        });
    }

    /** 不同轴向的电池不连接（横竖混放各自成组） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "battery", timeoutTicks = 120)
    public void differentAxisDoesNotConnect(GameTestHelper helper) {
        BlockPos horizontal = new BlockPos(2, Y, 8);
        BlockPos vertical = new BlockPos(2, Y + 1, 8);
        helper.setBlock(horizontal, cell(Direction.Axis.X));
        helper.setBlock(vertical, cell(Direction.Axis.Y));

        helper.runAfterDelay(3, () -> {
            helper.assertTrue(storageAt(helper, horizontal).getMaxEnergyStored() == CELL,
                    "横向那节应自成一节，实际 " + storageAt(helper, horizontal).getMaxEnergyStored());
            helper.assertTrue(storageAt(helper, vertical).getMaxEnergyStored() == CELL,
                    "竖向那节应自成一节，实际 " + storageAt(helper, vertical).getMaxEnergyStored());
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 尾端贴图状态

    /**
     * 尾端标记：整组只有**链首那一节**用本体贴图（{@code 5号.png}），其余全部用
     * {@code 后组.png}（{@code TAIL = true}）。
     *
     * <p>单节自成一组，它就是链首 → 必须是 false（用本体贴图才像一颗完整的电池）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "battery", timeoutTicks = 120)
    public void tailMarksTheGroupEnd(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 4);
        BlockPos b = new BlockPos(3, Y, 4);
        BlockPos c = new BlockPos(4, Y, 4);
        BlockPos lone = new BlockPos(8, Y, 4);
        for (BlockPos p : new BlockPos[]{a, b, c, lone}) {
            helper.setBlock(p, cell(Direction.Axis.X));
        }

        helper.runAfterDelay(3, () -> {
            helper.assertTrue(tailAt(helper, a) == false,
                    "链首（-X 端）是唯一的本体贴图，不应是尾端外观");
            helper.assertTrue(tailAt(helper, b), "链首之后第一节应用 后组 贴图");
            helper.assertTrue(tailAt(helper, c), "链首之后第二节也应用 后组 贴图");
            helper.assertTrue(tailAt(helper, lone) == false,
                    "单独一节自成一组，它就是链首 → 用本体贴图");
            helper.succeed();
        });
    }

    private static boolean tailAt(GameTestHelper helper, BlockPos rel) {
        BlockState state = helper.getLevel().getBlockState(helper.absolutePos(rel));
        return state.getValue(BatteryBlock.TAIL);
    }

    // ---------------------------------------------------------------- 破坏保电

    /**
     * 拆掉带电量的一节：掉落物要带走<b>这一节</b>的电量，其余节不受影响。
     *
     * <p>2 节满电 = 4 M，均分后每节 2 M。挖掉一节 → 掉落物带 2 M，剩下那节仍 2 M。
     * 两块加起来还是 4 M，一点没丢。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "battery", timeoutTicks = 160)
    public void breakingCellKeepsItsEnergy(GameTestHelper helper) {
        BlockPos a = new BlockPos(2, Y, 9);
        BlockPos b = new BlockPos(3, Y, 9);
        helper.setBlock(a, cell(Direction.Axis.X));
        helper.setBlock(b, cell(Direction.Axis.X));

        helper.runAfterDelay(3, () -> {
            IEnergyStorage bank = storageAt(helper, a);
            helper.assertTrue(bank.receiveEnergy(CELL * 2, false) == CELL * 2, "两节应能充满 4 M");
            helper.assertTrue(beAt(helper, b).getOwnEnergy() == CELL,
                    "均分后每节应是 " + CELL + "，实际 " + beAt(helper, b).getOwnEnergy());

            // 走真实挖掘路径（playerDestroy → popResource）
            ServerLevel level = helper.getLevel();
            BlockPos abs = helper.absolutePos(b);
            BlockState state = level.getBlockState(abs);
            Block battery = state.getBlock();
            BatteryBlockEntity be = beAt(helper, b);
            battery.playerDestroy(level, fakePlayer(level), abs, state, be, ItemStack.EMPTY);
            level.removeBlock(abs, false);

            List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class,
                    new AABB(abs).inflate(3));
            helper.assertTrue(drops.size() == 1,
                    "应恰好掉落 1 个电池，实际 " + drops.size() + " 个");
            ItemStack stack = drops.get(0).getItem();
            CustomData data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
            helper.assertTrue(data != null, "掉落物必须带 BLOCK_ENTITY_DATA，否则电量丢了");
            int carried = data.copyTag().getInt("Energy");
            helper.assertTrue(carried == CELL,
                    "掉落物应携带 " + CELL + " FE，实际 " + carried);
            helper.assertTrue(stack.getCount() == 1, "应只掉 1 个物品");

            // 剩下那节仍在，电量不变
            helper.assertTrue(storageAt(helper, a).getMaxEnergyStored() == CELL,
                    "剩下那节应退回单节（容量 " + CELL + "）");
            helper.assertTrue(beAt(helper, a).getOwnEnergy() == CELL,
                    "剩下那节的电量应为 " + CELL + "，实际 " + beAt(helper, a).getOwnEnergy());
            helper.succeed();
        });
    }
}

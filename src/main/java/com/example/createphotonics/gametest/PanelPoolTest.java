package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 能量池归属与静置写盘行为。
 *
 * <p>两个用例都使用独立 batch：GameTest 同一 batch 内的用例是并行执行的，
 * 而写盘断言依赖"这一段时间内没有别人动过这个区块"，
 * 能量断言也依赖确定的结算节拍。串行化后结论才可复现。
 *
 * <p>能量数值预期（默认配置、超平坦平原、正午、晴天、天空可见）：
 * 基础板 {@code maxOutput=40}，群系系数 1.0，海拔系数 0.80（y < seaLevel），
 * 其余系数均为 1.0 → {@code rate = 32 FE/t}，每 4 tick 结算一次，即 128 FE/周期。
 * 双块子阵列容量 {@code round(40*2) * 8 = 640 FE}，40 tick 内必满。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelPoolTest {

    private static final int OX = 2;
    private static final int OZ = 2;

    // ---------------------------------------------------------------- 能量池归属

    @GameTest(template = "panelarena", skyAccess = true, batch = "pool", timeoutTicks = 160)
    public void energyAccumulatesOnMasterOnly(GameTestHelper helper) {
        helper.setDayTime(6000);

        // 两块沿 x 相邻 → 基础板上限 1×2，构成单一子阵列
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, 2, 1);
        helper.assertTrue(placed == 2, "应铺设 2 块，实际 " + placed);

        BlockPos leftRel = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        BlockPos rightRel = new BlockPos(OX + 1, PanelTestSupport.PANEL_Y, OZ);

        helper.runAfterDelay(60, () -> {
            SolarPanelBlockEntity left = helper.getBlockEntity(leftRel);
            SolarPanelBlockEntity right = helper.getBlockEntity(rightRel);

            helper.assertTrue(left != null && right != null, "方块实体缺失");
            helper.assertTrue(right.getStoredEnergy() == 0,
                    "非原点不应持有能量，实际 " + right.getStoredEnergy() + " FE");

            SolarPanelBlockEntity master = right.master();
            helper.assertTrue(master == left,
                    "原点应为 x 最小的那一块，实际 " + (master == null ? "null" : String.valueOf(master.getBlockPos())));

            int pooled = left.getStoredEnergy();
            net.minecraft.nbt.CompoundTag snapshot = left.getUpdateTag(helper.getLevel().registryAccess());
            helper.assertTrue(pooled > 0,
                    "60 tick 后原点应已积累电量，实际 " + pooled + " FE。诊断："
                            + "rate=" + snapshot.getInt("Rate")
                            + "，status=" + snapshot.getString("Status")
                            + "，skyLight=" + helper.getLevel().getBrightness(
                                    net.minecraft.world.level.LightLayer.SKY, left.getBlockPos().above())
                            + "，canSeeSky=" + helper.getLevel().canSeeSky(left.getBlockPos().above()));
            helper.assertTrue(pooled <= 640,
                    "电量不应超过容量 640 FE，实际 " + pooled + " FE");

            // 提取必须从原点扣
            int extracted = left.getEnergyStorage().extractEnergy(100, false);
            helper.assertTrue(extracted == 100,
                    "应从池中提取 100 FE，实际 " + extracted + " FE");
            helper.assertTrue(left.getStoredEnergy() == pooled - 100,
                    "提取后原点电量应为 " + (pooled - 100) + "，实际 " + left.getStoredEnergy());
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 侧放竖向拆除

    /**
     * 竖直堆叠的侧放板：拆掉非原点那块，整片能量池必须被清零。
     *
     * <p>回归目标：{@code clearNeighbourPools} 曾只遍历 {@code Direction.Plane.HORIZONTAL}。
     * 侧放板的板面垂直于水平轴、阵列沿 Y 扩展，竖直相邻的板落在 UP/DOWN 方向上，
     * 只查水平四向会漏掉真正的原点，把电量留在已残缺的阵列里。
     *
     * <p>基础板上限 1×2，两块竖直堆叠恰好构成一个合法子阵列，原点在下方那块。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "pool", timeoutTicks = 240)
    public void breakingSidePanelClearsVerticalMasterPool(GameTestHelper helper) {
        helper.setDayTime(6000);

        int placed = PanelTestSupport.laySideVertical(
                helper, ModBlocks.BASIC_PANEL.get(), Direction.EAST, 3, 3, PanelTestSupport.PANEL_Y, 2);
        helper.assertTrue(placed == 2, "应铺设 2 块侧放板，实际 " + placed);

        BlockPos lowerRel = new BlockPos(3, PanelTestSupport.PANEL_Y, 3);
        BlockPos upperRel = new BlockPos(3, PanelTestSupport.PANEL_Y + 1, 3);

        helper.runAfterDelay(60, () -> {
            SolarPanelBlockEntity lower = helper.getBlockEntity(lowerRel);
            SolarPanelBlockEntity upper = helper.getBlockEntity(upperRel);
            helper.assertTrue(lower != null && upper != null, "方块实体缺失");
            helper.assertTrue(upper.master() == lower,
                    "竖直堆叠时原点应为下方那块，实际 " + upper.master().getBlockPos());

            int pooled = lower.getStoredEnergy();
            helper.assertTrue(pooled > 0,
                    "60 tick 后原点应已积累电量，实际 " + pooled + " FE");

            // 拆掉上方那块（非原点）
            helper.destroyBlock(upperRel);

            helper.assertTrue(lower.getStoredEnergy() == 0,
                    "拆掉竖直相邻板后原点能量池应被清零，实际残留 " + lower.getStoredEnergy()
                            + " FE —— 说明 clearNeighbourPools 漏了 UP/DOWN");
            helper.succeed();
        });
    }

    /**
     * 满池静置 40 tick 后区块不应被标脏。
     *
     * <p>对应改动记录 A-17 / A-19：{@code updateGeneration} 原本无条件 {@code setChanged()}，
     * 使"每个有面板的区块永久 unsaved"，每次自动存档都会重写。
     *
     * <p>时序很关键：必须先等能量与 rate 稳定（第一次结算会标脏一次，属正常），
     * 再清零基线，然后观察。间隙 40 tick 内不能再 {@code setBlock}。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "writeback", timeoutTicks = 200)
    public void idleFullPoolDoesNotMarkChunkUnsaved(GameTestHelper helper) {
        helper.setDayTime(6000);

        int placed = PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, 2, 1);
        helper.assertTrue(placed == 2, "应铺设 2 块，实际 " + placed);

        BlockPos abs = helper.absolutePos(new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ));
        LevelChunk chunk = helper.getLevel().getChunkAt(abs);

        // 第 20 tick：能量已满、rate 已稳定，清掉铺板产生的脏标记
        helper.runAfterDelay(20, () -> chunk.setUnsaved(false));

        // 第 60 tick：观察窗口正好 40 tick（≥ 10 次结算）
        helper.runAfterDelay(60, () -> {
            helper.assertTrue(!chunk.isUnsaved(),
                    "满池静置 40 tick 后区块仍被标脏 —— 说明 setChanged 没有做成条件调用");
            helper.succeed();
        });
    }
}

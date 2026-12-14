package com.example.createphotonics.gametest;

import java.util.List;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 阵列切分与刷新的结构化验证。
 *
 * <p>模板：{@code data/create_photonics/structure/panelarena.nbt}（11×8×11，y=0 为石头地板）。
 * 测试类必须位于 main 源集，否则 {@code ModFileScanData} 扫不到（详见 build.gradle 注释）。
 *
 * <p><b>所有用例必须 {@code skyAccess = true}</b>：默认 false 时
 * {@code GameTestInfo#placeStructure} 会在结构顶面铺屏障，
 * {@code canSeeSky} 恒为 false，{@code occlusionFactor} 变成 0.10，
 * 所有涉及发电量的断言都会得到十分之一的值。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelArrayTest {

    /** 铺板起点：留出 2 格余量，避免贴到结构边界 */
    private static final int OX = 2;
    private static final int OZ = 2;

    // ---------------------------------------------------------------- 环境自检

    /** 验证模板能加载、用例能注册。它不测业务逻辑，只保证后续用例的前提成立。 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void smoke(GameTestHelper helper) {
        helper.assertTrue(
                helper.getLevel().getMaxBuildHeight() > 0,
                "GameTest 世界未就绪");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 切分

    /** 单块：必然构成 1 个 1×1 子阵列。 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void partitionSingleIsOneByOne(GameTestHelper helper) {
        helper.setDayTime(6000);
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.ADVANCED_PANEL.get(), OX, OZ, 1, 1);
        helper.assertTrue(placed == 1, "铺设块数应为 1，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> parts =
                PanelTestSupport.partitionAt(helper, new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ));

        helper.assertTrue(parts.size() == 1,
                "单块应只构成 1 个子阵列，实际 " + parts.size() + " 段：" + PanelTestSupport.describe(parts));
        helper.assertTrue("1@1x1".equals(PanelTestSupport.signature(parts.get(0))),
                "尺寸应为 1@1x1，实际 " + PanelTestSupport.signature(parts.get(0)));
        helper.succeed();
    }

    /** 高效板 2×3 = 6 块：正好等于单板上限，不允许被切开。 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void partitionAdvanced2x3IsSingleSubArray(GameTestHelper helper) {
        helper.setDayTime(6000);
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.ADVANCED_PANEL.get(), OX, OZ, 2, 3);
        helper.assertTrue(placed == 6, "铺设块数应为 6，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> parts =
                PanelTestSupport.partitionAt(helper, new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ));

        helper.assertTrue(parts.size() == 1,
                "2×3 应保持单一子阵列，实际被切成 " + parts.size() + " 段：" + PanelTestSupport.describe(parts));
        helper.assertTrue("6@2x3".equals(PanelTestSupport.signature(parts.get(0))),
                "尺寸应为 6@2x3，实际 " + PanelTestSupport.signature(parts.get(0)));
        helper.succeed();
    }

    /**
     * 高效板 2×4 = 8 块：超出 6 块上限，必须切分。
     *
     * <p>期望 6 + 2 而不是 4 + 4：{@code partition} 按 x 升序、其次 z 升序贪心归组，
     * 前 6 块把 2×3 填满后，第 7 块（z=3 那一列）另起一组，
     * 第 8 块外接成 2×4 超过上限，于是并入第二组成为 2×1。
     * 这个结果是确定的，不是"大概"。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void partitionAdvanced2x4SplitsInto6Plus2(GameTestHelper helper) {
        helper.setDayTime(6000);
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.ADVANCED_PANEL.get(), OX, OZ, 2, 4);
        helper.assertTrue(placed == 8, "铺设块数应为 8，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> parts =
                PanelTestSupport.partitionAt(helper, new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ));

        helper.assertTrue(parts.size() == 2,
                "2×4 应切成 2 段，实际 " + parts.size() + " 段：" + PanelTestSupport.describe(parts));
        helper.assertTrue(
                List.of("2@2x1", "6@2x3").equals(PanelTestSupport.sortedSignatures(parts)),
                "切分结果应为 {6@2x3, 2@2x1}，实际 " + PanelTestSupport.sortedSignatures(parts)
                        + " 现场：" + PanelTestSupport.describe(parts));
        helper.succeed();
    }

    /** 基础板 4 块直线：上限 1×2，应切成两段 2×1。 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void partitionBasic4InLineSplitsInto2Plus2(GameTestHelper helper) {
        helper.setDayTime(6000);
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, 4, 1);
        helper.assertTrue(placed == 4, "铺设块数应为 4，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> parts =
                PanelTestSupport.partitionAt(helper, new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ));

        helper.assertTrue(parts.size() == 2,
                "4 连基础板应切成 2 段，实际 " + parts.size() + " 段：" + PanelTestSupport.describe(parts));
        helper.assertTrue(
                List.of("2@2x1", "2@2x1").equals(PanelTestSupport.sortedSignatures(parts)),
                "切分结果应为 {2@2x1, 2@2x1}，实际 " + PanelTestSupport.sortedSignatures(parts)
                        + " 现场：" + PanelTestSupport.describe(parts));
        helper.succeed();
    }
}

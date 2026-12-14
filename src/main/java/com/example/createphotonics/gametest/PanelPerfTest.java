package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 光伏板的**性能基准**（不是功能测试）。
 *
 * <h2>为什么这么测</h2>
 * <ul>
 *   <li><b>同一次用例里跑对照</b>：先在同一模板上量一段"没有面板"的空墙钟时间，
 *       再铺满 128 块面板量同一长度的窗口，两者相减才是面板的净开销。
 *       分成两个用例会混入不同的机器负载与 GC 时点，减出来的数是假的。</li>
 *   <li><b>必须先预热</b>：采样缓存（天空光 20 / 群系 100 / 遮挡 20 tick）、阵列 BFS 心跳
 *       （40 + 抖动）、能量池都要进入稳态；直接量前 100 tick 会把一次性初始化算进去。</li>
 *   <li><b>用 128 块满阵列</b>：{@code ADVANCED_SEAMLESS.maxCells = 128} 是单阵列硬上限，
 *       也是所有优化最该看的上界场景。</li>
 * </ul>
 *
 * <h2>怎么用</h2>
 * 优化前后各跑一次，对比日志里的 {@code [基准]} 行：
 * <pre>
 * [基准] 128 块无缝阵列：对照 X µs/tick，含面板 Y µs/tick，净增量 Z µs/tick（P µs/块/tick）
 * </pre>
 * 断言只卡**灾难性回归**（净增量 < 2 ms/tick），不做精确门限 ——
 * 墙钟时间在 CI 上会漂，卡死会变成假红。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelPerfTest {

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("create_photonics/perf");

    private static final int OX = 2;
    private static final int OZ = 2;
    /** 16×8 = 128，正好是 ADVANCED_SEAMLESS 的 maxCells */
    private static final int W = 16;
    private static final int D = 8;
    /** 每个子窗口的长度（tick） */
    private static final int WINDOW = 20;
    /** 子窗口个数：10 × 20 = 200 tick 的测量窗口 */
    private static final int WINDOWS = 10;
    /** 铺板后的预热长度：覆盖阵列 BFS 心跳与采样缓存 TTL */
    private static final int WARMUP = 80;

    /**
     * 连续量 {@code WINDOWS} 个子窗口，逐个写入 {@code out}。
     *
     * <p>为什么要分子窗口：单个 200 tick 的平均值会把「阵列 BFS 心跳」这类周期性尖峰摊平，
     * 而卡顿恰恰由尖峰决定。这里同时给出均值与**最差子窗口**，后者才能暴露尖峰。
     */
    private static void measureWindows(GameTestHelper helper, double[] out, int index, Runnable done) {
        if (index >= out.length) {
            done.run();
            return;
        }
        long t0 = System.nanoTime();
        helper.runAfterDelay(WINDOW, () -> {
            long t1 = System.nanoTime();
            out[index] = (t1 - t0) / (double) WINDOW;
            measureWindows(helper, out, index + 1, done);
        });
    }

    @GameTest(template = "panelarena_large", skyAccess = true, batch = "perf", timeoutTicks = 800)
    public void tickCostOfFullSeamlessArray(GameTestHelper helper) {
        helper.setDayTime(6000);   // 正午：走满发电分支，pushToAdjacent 与原点聚合都活跃

        double[] control = new double[WINDOWS];
        double[] panel = new double[WINDOWS];

        helper.runAfterDelay(20, () -> measureWindows(helper, control, 0, () -> {
            int placed = PanelTestSupport.layFlat(
                    helper, ModBlocks.ADVANCED_SEAMLESS.get(), OX, OZ, W, D);
            helper.assertTrue(placed == W * D, "应铺设 " + (W * D) + " 块，实际 " + placed);

            helper.runAfterDelay(WARMUP, () -> {
                BlockPos sample = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
                SolarPanelBlockEntity be = helper.getBlockEntity(sample);
                helper.assertTrue(be != null, "方块实体缺失");
                // 先确认量的是"一整片 128 块"，否则测出来的数没有意义
                helper.assertTrue(be.subArray().size() == W * D,
                        "整片应为一个 " + (W * D) + " 块的子阵列，实际 "
                                + be.subArray().size()
                                + PanelTestSupport.describe(PanelTestSupport.partitionAt(helper, sample)));

                measureWindows(helper, panel, 0, () -> {
                    double controlMean = mean(control);
                    double controlMax = max(control);
                    double panelMean = mean(panel);
                    double panelMax = max(panel);
                    double deltaMean = panelMean - controlMean;
                    double deltaMax = panelMax - controlMax;

                    LOGGER.info(String.format(Locale.ROOT,
                            "[基准] %d 块无缝阵列：对照 均值 %.1f / 最差 %.1f µs/tick；"
                                    + "含面板 均值 %.1f / 最差 %.1f µs/tick；"
                                    + "净增量 均值 %.1f / 最差 %.1f µs/tick（均值 %.3f µs/块/tick）",
                            W * D,
                            controlMean / 1000.0, controlMax / 1000.0,
                            panelMean / 1000.0, panelMax / 1000.0,
                            deltaMean / 1000.0, deltaMax / 1000.0,
                            deltaMean / (W * D) / 1000.0));

                    helper.assertTrue(deltaMean < 2_000_000.0,
                            "净增量均值超过 2 ms/tick（灾难性回归），实际 " + (deltaMean / 1000.0) + " µs/tick");
                    helper.succeed();
                });
            });
        }));
    }

    /**
     * 没装 Sable 时，结构兼容那条路必须**整条静默**：`isInstalled()` 为假、
     * `subLevelOf()` 返回 null，且不能因为类加载去碰 Sable 的类型
     * （Sable 在本工程只有 {@code libs/sable-api} 编译桩，测试运行时根本不存在）。
     *
     * <p>这条用例的价值是把「MethodHandle 反射失败也要优雅退化」从口头约定变成会红的断言。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "sablegate", timeoutTicks = 60)
    public void sableCompatInertWithoutMod(GameTestHelper helper) {
        BlockPos rel = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, 1, 1);

        helper.runAfterDelay(2, () -> {
            SolarPanelBlockEntity be = helper.getBlockEntity(rel);
            helper.assertTrue(be != null, "方块实体缺失");
            helper.assertTrue(!com.example.createphotonics.compat.SableHeightCompat.isInstalled(),
                    "测试运行时不应装 Sable（它只有编译桩）");
            helper.assertTrue(com.example.createphotonics.compat.SableHeightCompat
                            .subLevelOf(helper.getLevel(), be) == null,
                    "没有 Sable 时子世界判定必须为 null");
            helper.assertTrue(com.example.createphotonics.compat.SableHeightCompat
                            .worldPosition(helper.getLevel(), null, be) == null,
                    "没有结构句柄时投影必须为 null（调用方才能退回原坐标）");
            helper.succeed();
        });
    }

    private static double mean(double[] values) {
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        return sum / values.length;
    }

    private static double max(double[] values) {
        double m = Double.NEGATIVE_INFINITY;
        for (double v : values) {
            m = Math.max(m, v);
        }
        return m;
    }
}

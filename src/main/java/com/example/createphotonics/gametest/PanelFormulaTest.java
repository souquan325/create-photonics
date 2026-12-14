package com.example.createphotonics.gametest;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 纯函数系数的边界验证。不放置任何方块，只校验数学契约。
 *
 * <p>这些用例<b>假设配置为默认值</b>（seaLevel=64、min=0.80、max=1.40）。
 * 玩家改过 config 后失败是预期行为，因此断言里先显式校验配置，
 * 失败信息会直接指向配置而非算法 —— 避免将来把配置问题误判成代码回归。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelFormulaTest {

    private static final float EPS = 1e-4F;

    // ---------------------------------------------------------------- 太阳高度

    /**
     * {@code sunFactor(dayTime)}：
     * <pre>
     * t = floorMod(dayTime, 24000)
     * t >= 12000        → 0
     * 否则              → max(0, sin(PI * t / 12000))
     * </pre>
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void sunFactorBoundaries(GameTestHelper helper) {
        assertNear(helper, SolarPanelBlockEntity.sunFactor(0L), 0.0F, "sunFactor(0)");
        assertNear(helper, SolarPanelBlockEntity.sunFactor(6000L), 1.0F, "sunFactor(6000) 正午");
        assertNear(helper, SolarPanelBlockEntity.sunFactor(12000L), 0.0F, "sunFactor(12000) 日落");
        assertNear(helper, SolarPanelBlockEntity.sunFactor(18000L), 0.0F, "sunFactor(18000) 午夜");
        assertNear(helper, SolarPanelBlockEntity.sunFactor(24000L), 0.0F, "sunFactor(24000) 回绕");

        // 3000 = 1/4 天，sin(PI/4) = 0.70710678
        assertNear(helper, SolarPanelBlockEntity.sunFactor(3000L), 0.70710678F, "sunFactor(3000)");

        // 负数与超周期应通过 floorMod 归一化：
        // -6000 → 18000（夜晚，0）；30000 → 6000（正午，1.0）；27000 → 3000（1/4 天，0.7071）
        assertNear(helper, SolarPanelBlockEntity.sunFactor(-6000L), 0.0F, "sunFactor(-6000)");
        assertNear(helper, SolarPanelBlockEntity.sunFactor(30000L), 1.0F, "sunFactor(30000) 回绕到正午");
        assertNear(helper, SolarPanelBlockEntity.sunFactor(27000L), 0.70710678F, "sunFactor(27000) 回绕到 1/4 天");

        // 白天单调不减
        float previous = -1.0F;
        for (long t = 0L; t <= 6000L; t += 500L) {
            float value = SolarPanelBlockEntity.sunFactor(t);
            helper.assertTrue(value >= previous,
                    "sunFactor 在 0..6000 应单调不减，t=" + t + " 时 " + value + " < " + previous);
            previous = value;
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 海拔

    /**
     * {@code altitudeFactor(top, y)}：
     * <pre>
     * maxY = top - (top - seaLevel) / 4     // 整数除法
     * y <= seaLevel → min
     * y >= maxY     → max
     * 其余          → min + (y-seaLevel)*(max-min)/(maxY-seaLevel)
     * </pre>
     * 默认 top=320、seaLevel=64 → maxY=256。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void altitudeFactorBoundaries(GameTestHelper helper) {
        int seaLevel = PhotonicsConfig.ALTITUDE_SEA_LEVEL.get();
        double min = PhotonicsConfig.ALTITUDE_MIN.get();
        double max = PhotonicsConfig.ALTITUDE_MAX.get();
        helper.assertTrue(seaLevel == 64,
                "本用例要求默认配置 seaLevel=64，实际为 " + seaLevel + "（请恢复配置或改用参数化断言）");
        helper.assertTrue(Math.abs(min - 0.80D) < 1e-6D,
                "本用例要求默认配置 min=0.80，实际为 " + min);
        helper.assertTrue(Math.abs(max - 1.40D) < 1e-6D,
                "本用例要求默认配置 max=1.40，实际为 " + max);

        // 原生世界限高 320 → maxY = 320 - (320-64)/4 = 256
        assertNear(helper, SolarPanelBlockEntity.altitudeFactor(320, 0), 0.80F, "y=0 低于海平面");
        assertNear(helper, SolarPanelBlockEntity.altitudeFactor(320, 64), 0.80F, "y=seaLevel 取 min");
        assertNear(helper, SolarPanelBlockEntity.altitudeFactor(320, 65), 0.803125F, "y=seaLevel+1");
        assertNear(helper, SolarPanelBlockEntity.altitudeFactor(320, 160), 1.10F, "y=插值中点");
        assertNear(helper, SolarPanelBlockEntity.altitudeFactor(320, 256), 1.40F, "y=maxY 取 max");
        assertNear(helper, SolarPanelBlockEntity.altitudeFactor(320, 319), 1.40F, "y 高于 maxY");

        // 非默认限高：top=68 → maxY = 68 - 1 = 67；y=66 处应插到 1.20
        assertNear(helper, SolarPanelBlockEntity.altitudeFactor(68, 66), 1.20F, "top=68, y=66");

        // 区间内单调不减
        float previous = -1.0F;
        for (int y = 64; y <= 256; y += 8) {
            float value = SolarPanelBlockEntity.altitudeFactor(320, y);
            helper.assertTrue(value >= previous,
                    "altitudeFactor 在 seaLevel..maxY 应单调不减，y=" + y + " 时 " + value + " < " + previous);
            previous = value;
        }
        helper.succeed();
    }

    private static void assertNear(GameTestHelper helper, float actual, float expected, String what) {
        helper.assertTrue(Math.abs(actual - expected) < EPS,
                what + " 应为 " + expected + "，实际 " + actual);
    }
}

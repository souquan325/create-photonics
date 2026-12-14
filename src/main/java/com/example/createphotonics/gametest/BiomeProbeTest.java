package com.example.createphotonics.gametest;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.block.BiomeProbeReport;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import com.example.createphotonics.block.SolarPanelType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 群系系数探测器的读数正确性。
 *
 * <h2>最核心的一条：与板子真实计算一致</h2>
 * 探测器的价值全在「它显示的数就是板子实际用的数」。它内部调的是
 * {@link SolarPanelBlockEntity} 的同一批 public static 方法，本类就把这件事钉死：
 * 逐项对比 {@link BiomeProbeReport} 的字段与直接调用那些静态方法的结果。
 *
 * <p>如果哪天有人把 {@code updateGeneration} 里的公式改成另一套（例如给某系数加个
 * 额外的修正项），而探测器没跟着改，这里会失败 —— 这正是要防的「读数与实际脱节」。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class BiomeProbeTest {

    /** y=3 才是真正的悬空环境（模板地板实际在相对 y=1） */
    private static final BlockPos SAMPLE = new BlockPos(4, 3, 4);

    // ---------------------------------------------------------------- 与板子计算一致性

    /**
     * 探测器报出的每一项，都必须等于直接调用对应的静态方法。
     *
     * <p>这是「读数 == 实际」的直接证明，而不是重算一遍公式（重算会跟着一起错）。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void reportMatchesPanelCalculations(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);

        BiomeProbeReport r = BiomeProbeReport.measure(level, pos, Direction.UP);

        helper.assertTrue(r.biomeFactor() == SolarPanelBlockEntity.biomeFactor(level, pos),
                "群系系数与板子计算不一致：探测器 " + r.biomeFactor()
                        + " vs 实际 " + SolarPanelBlockEntity.biomeFactor(level, pos));
        helper.assertTrue(r.altitudeFactor() == SolarPanelBlockEntity.altitudeFactor(level, pos),
                "海拔系数不一致");
        helper.assertTrue(r.occlusionFactor() == SolarPanelBlockEntity.occlusionFactor(level, pos, Direction.UP),
                "遮挡系数不一致");
        helper.assertTrue(r.sunFactor() == SolarPanelBlockEntity.sunFactor(level.getDayTime()),
                "日照系数不一致");
        helper.succeed();
    }

    /**
     * 平放时安装系数必须是 1.0，侧放时必须是配置值。
     *
     * <p>这一项只取决于装法，容易被写成常量 1.0 而漏掉侧放折扣 ——
     * 玩家看到「贴墙板发电少一半」时会怀疑群系，探测器必须能解释清楚。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void mountFactorDependsOnFacing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);

        float flat = BiomeProbeReport.measure(level, pos, Direction.UP).mountFactor();
        float wall = BiomeProbeReport.measure(level, pos, Direction.NORTH).mountFactor();

        helper.assertTrue(flat == 1.0F, "平放安装系数应为 1.0，实际 " + flat);
        float expected = PhotonicsConfig.MOUNT_FACTOR.get().floatValue();
        helper.assertTrue(Math.abs(wall - expected) < 1e-6,
                "侧放安装系数应为配置值 " + expected + "，实际 " + wall);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 综合倍率

    /**
     * 综合倍率必须等于七个系数的乘积。
     *
     * <p>注意这里<b>不是</b>同义反复：{@code combined()} 内部是手写的乘法序列，
     * 本断言用逐项相乘重新组织一遍。若日后某个系数从乘积里被移除或被加了额外项，
     * 两边就会分叉。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void combinedIsProductOfAllFactors(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);
        BiomeProbeReport r = BiomeProbeReport.measure(level, pos, Direction.UP);

        float product = r.biomeFactor() * r.altitudeFactor() * r.skyLight() * r.sunFactor()
                * r.weatherFactor() * r.occlusionFactor() * r.mountFactor();

        helper.assertTrue(Math.abs(r.combined() - product) < 1e-5,
                "综合倍率应为七项乘积 " + product + "，实际 " + r.combined()
                        + "（群系 " + r.biomeFactor() + " 海拔 " + r.altitudeFactor()
                        + " 天空光 " + r.skyLight() + " 日照 " + r.sunFactor()
                        + " 天气 " + r.weatherFactor() + " 遮挡 " + r.occlusionFactor()
                        + " 安装 " + r.mountFactor() + "）");
        helper.succeed();
    }

    /** 单块功率 = 满功率 × 综合倍率，四种板都要能算且非负 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void outputForAllTypesIsConsistent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);
        // 正午晴天，避免日照为 0 导致所有输出都是 0（那样断言就没区分力）
        helper.setDayTime(6000);
        BiomeProbeReport r = BiomeProbeReport.measure(level, pos, Direction.UP);

        for (SolarPanelType type : SolarPanelType.values()) {
            int expected = Math.round(type.maxOutput * r.combined());
            helper.assertTrue(r.outputFor(type) == expected,
                    type + " 输出应为 " + expected + "，实际 " + r.outputFor(type));
            helper.assertTrue(r.outputFor(type) >= 0, type + " 输出不应为负");
        }
        helper.succeed();
    }

    /** 高效板单块功率应是基础板的两倍（同一位置同一时刻，只有 maxOutput 不同） */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void advancedIsDoubleBasic(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);
        helper.setDayTime(6000);
        BiomeProbeReport r = BiomeProbeReport.measure(level, pos, Direction.UP);

        int basic = r.outputFor(SolarPanelType.BASIC);
        int advanced = r.outputFor(SolarPanelType.ADVANCED);
        helper.assertTrue(advanced == basic * 2,
                "高效板应为基础板 2 倍：基础 " + basic + "，高效 " + advanced);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 极端条件

    /**
     * 天空光为 0（被完全遮住）时，综合倍率必须为 0 —— 这是「屋顶下不发电」的体现。
     *
     * <p>构造：在采样点上方铺一块石头，天空光采样读的是 {@code pos.above()}，
     * 于是 skyLight 变 0；同时遮挡系数也会变 0。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void blockedSkyYieldsZero(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);

        // 先取一次露天读数做对照，确认它原本是正的
        helper.setDayTime(6000);
        BiomeProbeReport open = BiomeProbeReport.measure(level, pos, Direction.UP);
        helper.assertTrue(open.combined() > 0.0F,
                "露天时应能发电，实际综合倍率 " + open.combined());

        // 上方加实心方块
        helper.setBlock(SAMPLE.above(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        BiomeProbeReport blocked = BiomeProbeReport.measure(level, pos, Direction.UP);

        helper.assertTrue(blocked.occlusionFactor() == 0.0F,
                "上方被完整方块挡住时遮挡系数应为 0，实际 " + blocked.occlusionFactor());
        helper.assertTrue(blocked.combined() == 0.0F,
                "完全遮挡时综合倍率应为 0，实际 " + blocked.combined());
        helper.succeed();
    }

    /** 采样点位于世界限高附近时，海拔系数应达到配置上限 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void highAltitudeReachesMax(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        int top = level.getMaxBuildHeight();
        int sea = PhotonicsConfig.ALTITUDE_SEA_LEVEL.get();
        int fullY = top - (top - sea) / 4;

        float atTop = SolarPanelBlockEntity.altitudeFactor(top, fullY);
        float atSea = SolarPanelBlockEntity.altitudeFactor(top, sea);

        helper.assertTrue(Math.abs(atTop - PhotonicsConfig.ALTITUDE_MAX.get().floatValue()) < 1e-6,
                "满值点海拔系数应为上限，实际 " + atTop);
        helper.assertTrue(Math.abs(atSea - PhotonicsConfig.ALTITUDE_MIN.get().floatValue()) < 1e-6,
                "海平面海拔系数应为下限，实际 " + atSea);
        helper.succeed();
    }

    // ---------------------------------------------------------------- 维度判定

    /**
     * 主世界不应被标记为「无阳光维度」。
     *
     * <p>GameTest 跑在主世界，所以这条能直接验证。下界/末地分支无法在此构造
     * （不能在同一测试里切换维度），属于只能人工确认的部分 —— 在文档里写明。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void overworldIsNotSunless(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);
        BiomeProbeReport r = BiomeProbeReport.measure(level, pos, Direction.UP);
        helper.assertTrue(!r.sunlessDimension(),
                "主世界不应被判为无阳光维度");
        helper.assertTrue(r.dimension().equals(level.dimension().location()),
                "维度 id 应一致，实际 " + r.dimension());
        helper.succeed();
    }

    /** 天空光读数必须在 0..1 之间，且与光照引擎一致 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void skyLightMatchesLightEngine(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(SAMPLE);
        BiomeProbeReport r = BiomeProbeReport.measure(level, pos, Direction.UP);

        int raw = level.getBrightness(LightLayer.SKY, pos.above());
        helper.assertTrue(r.skyLight() >= 0.0F && r.skyLight() <= 1.0F,
                "天空光应在 0..1，实际 " + r.skyLight());
        helper.assertTrue(Math.abs(r.skyLight() - raw / 15.0F) < 1e-6,
                "天空光应为 " + (raw / 15.0F) + "，实际 " + r.skyLight());
        helper.succeed();
    }
}

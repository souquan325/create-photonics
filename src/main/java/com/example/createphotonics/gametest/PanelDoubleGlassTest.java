package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import com.example.createphotonics.block.SolarPanelType;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 双玻光伏组件（{@code double_glass_photovoltaic_panel}）的规格守卫。
 *
 * <h2>规格来源（用户给定）</h2>
 * <ol>
 *   <li>所有音效引用玻璃音效</li>
 *   <li>发电效率 = 高效板的 <b>130%</b>（80 → 104 FE/t）</li>
 *   <li>竖向（贴墙）效率 = 平放的 <b>80%</b></li>
 *   <li>阵列数量上限与无缝光伏板一致（高效无缝板 = 128 块）</li>
 * </ol>
 *
 * <h2>为什么既有枚举断言也有端到端断言</h2>
 * 枚举数值是"参数"，实际发电率还乘了群系/海拔/天空光/遮挡/朝向系数。
 * 只断言枚举数字，等于假设公式一定把它用对了；只断言比值，又会在参数写错但公式对称时蒙混过关。
 * 所以两条都测：
 * <ul>
 *   <li>参数层：{@code maxOutput == 80 × 1.3}、{@code verticalFactor() == 0.8}、{@code maxCells == 128}</li>
 *   <li>链路层：同一高度下与高效板实测输出之比 ≈ 1.3、同块板竖向/平放之比 ≈ 0.8</li>
 * </ul>
 * 比值带容差是必须的：{@code rate} 是 {@code Math.round} 后的整数，
 * 83 与 64 的比是 1.297 而不是 1.300。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelDoubleGlassTest {

    private static final int OX = 2;
    private static final int OZ = 2;

    private static SolarPanelType type() {
        return SolarPanelType.DOUBLE_GLASS;
    }

    private static Block block() {
        return ModBlocks.DOUBLE_GLASS_PANEL.get();
    }

    // ---------------------------------------------------------------- 参数层

    /**
     * 四个规格参数必须同时成立。
     *
     * <p>用 {@code ADVANCED.maxOutput * 1.3} 而不是写死 104 —— 需求是"高效板的 130%"，
     * 若哪天高效板改了，这里应该跟着变（并因为面板改名/配方需要重新评估），
     * 而不是留一个孤立常量。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void parametersMatchSpec(GameTestHelper helper) {
        SolarPanelType t = type();

        float expected = SolarPanelType.ADVANCED.maxOutput * 1.3F;
        helper.assertTrue(Math.abs(t.maxOutput - expected) < 1e-4,
                "发电效率应为高效板(" + SolarPanelType.ADVANCED.maxOutput + ")的 130% = "
                        + expected + "，实际 " + t.maxOutput);

        helper.assertTrue(Math.abs(t.verticalFactor() - 0.8F) < 1e-6,
                "竖向效率系数应为 0.80，实际 " + t.verticalFactor());

        helper.assertTrue(t.seamless, "双玻组件应为无缝模式（整片不切分）");
        helper.assertTrue(t.maxCells == SolarPanelType.ADVANCED_SEAMLESS.maxCells,
                "阵列上限应与高效无缝板一致（" + SolarPanelType.ADVANCED_SEAMLESS.maxCells
                        + "），实际 " + t.maxCells);
        helper.succeed();
    }

    /**
     * 五项音效必须全部是原版玻璃音效。
     *
     * <p>故意逐项比较而不是只比 {@code SoundType} 实例：块属性里传 {@link SoundType#GLASS}
     * 时实例相同，但若有人改成自拼的 SoundType（像其它板的 {@code PANEL_SOUND}
     * 那样"挖掘用金属、踩踏用玻璃"），只比实例相等就发现不了"其实五项里有四项是金属"。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void allSoundsAreGlass(GameTestHelper helper) {
        SoundType sound = block().defaultBlockState().getSoundType();
        helper.assertTrue(sound == SoundType.GLASS,
                "方块音效类型应直接是原版 SoundType.GLASS，实际 " + describe(sound));
        helper.assertTrue(sound.getBreakSound() == SoundType.GLASS.getBreakSound(),
                "破坏音效应为玻璃，实际 " + sound.getBreakSound().getLocation());
        helper.assertTrue(sound.getStepSound() == SoundType.GLASS.getStepSound(),
                "踩踏音效应为玻璃，实际 " + sound.getStepSound().getLocation());
        helper.assertTrue(sound.getPlaceSound() == SoundType.GLASS.getPlaceSound(),
                "放置音效应为玻璃，实际 " + sound.getPlaceSound().getLocation());
        helper.assertTrue(sound.getHitSound() == SoundType.GLASS.getHitSound(),
                "打击音效应为玻璃，实际 " + sound.getHitSound().getLocation());
        helper.assertTrue(sound.getFallSound() == SoundType.GLASS.getFallSound(),
                "摔落音效应为玻璃，实际 " + sound.getFallSound().getLocation());
        helper.succeed();
    }

    private static String describe(SoundType s) {
        return s == null ? "null" : s.toString();
    }

    // ---------------------------------------------------------------- 链路层

    /**
     * 同一高度、同一片天空下，双玻组件的输出应约为高效板的 1.3 倍。
     *
     * <p>两块板类型不同 → 不会连成同一个阵列，各自独立结算，互不干扰。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "dglass", timeoutTicks = 140)
    public void outputIsOneThirtyPercentOfAdvanced(GameTestHelper helper) {
        helper.setDayTime(6000);
        PanelTestSupport.layFlat(helper, block(), OX, OZ, 1, 1);
        PanelTestSupport.layFlat(helper, ModBlocks.ADVANCED_SEAMLESS.get(), OX + 4, OZ, 1, 1);

        BlockPos glassPos = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        BlockPos advPos = new BlockPos(OX + 4, PanelTestSupport.PANEL_Y, OZ);

        helper.runAfterDelay(60, () -> {
            SolarPanelBlockEntity glass = helper.getBlockEntity(glassPos);
            SolarPanelBlockEntity adv = helper.getBlockEntity(advPos);
            helper.assertTrue(glass != null && adv != null, "方块实体缺失");

            int g = glass.getCurrentRate();
            int a = adv.getCurrentRate();
            helper.assertTrue(g > 0 && a > 0,
                    "白天晴天两块板都应有输出，实际 双玻=" + g + "，高效=" + a);
            double ratio = (double) g / a;
            helper.assertTrue(Math.abs(ratio - 1.3) < 0.02,
                    "双玻/高效 输出比应约为 1.3，实际 " + String.format("%.4f", ratio)
                            + "（双玻 " + g + " FE/t，高效 " + a + " FE/t）");
            helper.succeed();
        });
    }

    /**
     * 同一块板，竖向（贴墙）输出应约为平放的 80%。
     *
     * <p>两块分别放在同一 y 的不同 x 上，朝向不同 → 连通判定要求同 FACING，不会并进一个阵列。
     * 遮挡都取"朝外那一格"，两块都是空气+见天，因此两侧遮挡系数都是 1.0，比值只剩竖向系数。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "dglass", timeoutTicks = 140)
    public void verticalOutputIsEightyPercentOfFlat(GameTestHelper helper) {
        helper.setDayTime(6000);
        // y=3 才是真正的悬空环境：模板地板在相对 y=1，
        // 贴墙板看的是"朝外那一格"（同层的 z-1），放在地板层会读到地板方块 → 遮挡 0 → 恒不发电。
        BlockPos flatRel = new BlockPos(OX, 3, OZ + 4);
        BlockPos wallRel = new BlockPos(OX + 4, 3, OZ + 4);
        helper.setBlock(flatRel, PanelTestSupport.flatState(block()));
        helper.setBlock(wallRel, PanelTestSupport.facingState(block(), Direction.NORTH));

        helper.runAfterDelay(60, () -> {
            SolarPanelBlockEntity flat = helper.getBlockEntity(flatRel);
            SolarPanelBlockEntity wall = helper.getBlockEntity(wallRel);
            helper.assertTrue(flat != null && wall != null, "方块实体缺失");

            int f = flat.getCurrentRate();
            int w = wall.getCurrentRate();
            helper.assertTrue(f > 0 && w > 0,
                    "平放与竖向都应有输出，实际 平放=" + f + "，竖向=" + w);
            double ratio = (double) w / f;
            helper.assertTrue(Math.abs(ratio - 0.8) < 0.02,
                    "竖向/平放 输出比应约为 0.8，实际 " + String.format("%.4f", ratio)
                            + "（平放 " + f + " FE/t，竖向 " + w + " FE/t）");
            helper.succeed();
        });
    }

    /**
     * 阵列语义：1×9 一排必须保持单一阵列（无缝模式按总块数限 128，不按矩形边长切分）。
     *
     * <p>若误用矩形模式（1×2 / 2×3），这一排会被切成多段，能量池也跟着分裂。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void longRowStaysSingleArray(GameTestHelper helper) {
        int placed = PanelTestSupport.layFlat(helper, block(), OX, OZ, 9, 1);
        helper.assertTrue(placed == 9, "应铺 9 块，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> parts =
                PanelTestSupport.partitionAt(helper, new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ));
        helper.assertTrue(parts.size() == 1,
                "1×9 双玻组件应保持 1 个阵列，实际 " + parts.size() + " 段："
                        + PanelTestSupport.describe(parts));
        helper.assertTrue("9@9x1".equals(PanelTestSupport.signature(parts.get(0))),
                "阵列应为 9@9x1，实际 " + PanelTestSupport.signature(parts.get(0)));
        helper.succeed();
    }

    // ---------------------------------------------------------------- 基底判定规则

    /**
     * 基底规则四连测：正下方是「完整且非玻璃」的方块时退回高效板水平，其余保留 130%。
     *
     * <table border="1">
     *   <tr><th>正下方</th><th>期望</th><th>为什么</th></tr>
     *   <tr><td>石头（完整、非玻璃）</td><td>= 高效板</td><td>规格：与高效板相同</td></tr>
     *   <tr><td>空气（没有方块）</td><td>≈ 1.3 × 高效板</td><td>悬空，保留加成</td></tr>
     *   <tr><td>玻璃（完整、玻璃材质）</td><td>≈ 1.3 × 高效板</td><td>玻璃不算"非玻璃材质"</td></tr>
     *   <tr><td>台阶（非完整）</td><td>≈ 1.3 × 高效板</td><td>非完整方块</td></tr>
     * </table>
     *
     * <p>对照物是**同高度的真实高效板**，不是硬编码数字：这样群系/海拔/日照全部抵消，
     * 只剩基底规则这一项差异，也不会因为改配置而误报。
     *
     * <p>四组都用 y=5、基底 y=4（模板地板在 y=1），因此海拔系数完全相同。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "dglass", timeoutTicks = 160)
    public void substrateRuleCoversFourCases(GameTestHelper helper) {
        helper.setDayTime(6000);

        // 先铺基底，再放板 —— 顺序与玩家一致，也给 neighborChanged 一次失效机会
        helper.setBlock(new BlockPos(2, 4, 6), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        helper.setBlock(new BlockPos(4, 4, 6), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        helper.setBlock(new BlockPos(2, 4, 9), net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState());
        helper.setBlock(new BlockPos(4, 4, 9), net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState());
        helper.setBlock(new BlockPos(6, 4, 9), net.minecraft.world.level.block.Blocks.STONE_SLAB.defaultBlockState());
        helper.setBlock(new BlockPos(8, 4, 9), net.minecraft.world.level.block.Blocks.STONE_SLAB.defaultBlockState());

        // (双玻 x, 高效 x, z, 名称)
        int[][] cases = {
                {2, 4, 6},   // 石头
                {6, 8, 6},   // 空气（y=4 什么都不放）
                {2, 4, 9},   // 玻璃
                {6, 8, 9},   // 台阶
        };
        String[] names = {"石头", "空气", "玻璃", "台阶"};
        boolean[] expectBonus = {false, true, true, true};

        for (int[] c : cases) {
            helper.setBlock(new BlockPos(c[0], 5, c[2]), PanelTestSupport.flatState(block()));
            helper.setBlock(new BlockPos(c[1], 5, c[2]),
                    PanelTestSupport.flatState(ModBlocks.ADVANCED_SEAMLESS.get()));
        }

        helper.runAfterDelay(70, () -> {
            for (int i = 0; i < cases.length; i++) {
                int[] c = cases[i];
                SolarPanelBlockEntity dg = helper.getBlockEntity(new BlockPos(c[0], 5, c[2]));
                SolarPanelBlockEntity adv = helper.getBlockEntity(new BlockPos(c[1], 5, c[2]));
                helper.assertTrue(dg != null && adv != null, names[i] + " 组的方块实体缺失");

                int g = dg.getCurrentRate();
                int a = adv.getCurrentRate();
                helper.assertTrue(a > 0, names[i] + " 组的对照高效板应发电，实际 " + a);

                if (expectBonus[i]) {
                    double ratio = (double) g / a;
                    helper.assertTrue(Math.abs(ratio - 1.3) < 0.02,
                            "正下方是" + names[i] + "时应保留 130%，实际比值 "
                                    + String.format("%.4f", ratio) + "（双玻 " + g + "，高效 " + a + "）");
                } else {
                    helper.assertTrue(g == a,
                            "正下方是" + names[i] + "时应与高效板相同，实际 双玻 " + g + "，高效 " + a);
                }
            }
            helper.succeed();
        });
    }

    /**
     * 先悬空、后垫石头：缓存必须跟着失效，不能一直按 130% 算。
     *
     * <p>这条守的是 {@code invalidateNeighborCaches()} 有没有把基底缓存清掉 ——
     * 漏了的话玩家在板子下面垫一块石头不会有任何反应，而且看不出原因。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "dglass", timeoutTicks = 200)
    public void addingSubstrateLaterTakesEffect(GameTestHelper helper) {
        helper.setDayTime(6000);
        BlockPos rel = new BlockPos(2, 5, 3);
        BlockPos advRel = new BlockPos(4, 5, 3);
        helper.setBlock(rel, PanelTestSupport.flatState(block()));
        helper.setBlock(advRel, PanelTestSupport.flatState(ModBlocks.ADVANCED_SEAMLESS.get()));

        helper.runAfterDelay(40, () -> {
            SolarPanelBlockEntity be = helper.getBlockEntity(rel);
            SolarPanelBlockEntity adv = helper.getBlockEntity(advRel);
            helper.assertTrue(be != null && adv != null, "方块实体缺失");
            int before = be.getCurrentRate();
            helper.assertTrue(adv.getCurrentRate() > 0, "对照高效板应发电");
            helper.assertTrue(Math.abs((double) before / adv.getCurrentRate() - 1.3) < 0.02,
                    "悬空时应是 130%，实际 " + before + " vs 高效 " + adv.getCurrentRate());

            // 垫上石头：下一次结算必须退回高效板水平
            helper.setBlock(rel.below(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());

            helper.runAfterDelay(30, () -> {
                helper.assertTrue(be.getCurrentRate() == adv.getCurrentRate(),
                        "垫上石头后应与高效板相同，实际 双玻 " + be.getCurrentRate()
                                + "，高效 " + adv.getCurrentRate()
                                + " —— 基底缓存没有随 neighborChanged 失效？");
                helper.succeed();
            });
        });
    }

    // ---------------------------------------------------------------- 形状与交互

    /**
     * 碰撞箱必须与无缝板一致：平放 16×16×1/16 贴地，贴北墙时厚度换到 z 轴。
     *
     * <p>这条同时守住"模型下移 7.5 之后仍是 y 0..1"——
     * 模型若不小心留在中部，形状与外观就会错位（而且都不报错）。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void shapeMatchesSeamlessPlate(GameTestHelper helper) {
        assertBounds(helper, new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ), Direction.UP,
                "双玻组件（平放）", 0.0, 0.0, 0.0, 1.0, 1 / 16.0, 1.0);
        assertBounds(helper, new BlockPos(OX, 3, OZ), Direction.NORTH,
                "双玻组件（贴北墙）", 0.0, 0.0, 15 / 16.0, 1.0, 1.0, 1.0);
        helper.succeed();
    }

    private static void assertBounds(GameTestHelper helper, BlockPos rel, Direction facing, String what,
                                     double x0, double y0, double z0, double x1, double y1, double z1) {
        helper.setBlock(rel, PanelTestSupport.facingState(block(), facing));
        BlockPos abs = helper.absolutePos(rel);
        VoxelShape shape = helper.getLevel().getBlockState(abs).getCollisionShape(helper.getLevel(), abs);
        helper.assertFalse(shape.isEmpty(), what + " 的碰撞箱为空");
        AABB b = shape.bounds();
        double eps = 1e-6;
        helper.assertTrue(Math.abs(b.minX - x0) < eps && Math.abs(b.minY - y0) < eps
                        && Math.abs(b.minZ - z0) < eps && Math.abs(b.maxX - x1) < eps
                        && Math.abs(b.maxY - y1) < eps && Math.abs(b.maxZ - z1) < eps,
                what + " 的形状不符：实际 "
                        + String.format("[%.4f,%.4f,%.4f]→[%.4f,%.4f,%.4f]",
                        b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
    }

    /**
     * 扳手右键在「平放 ⇄ 竖向」之间切换（与其它四块板同一套逻辑，此处单独守一遍）。
     *
     * <p>新方块继承 {@link SolarPanelBlock}，因此自动获得 {@link IWrenchable}；
     * 这条用例的价值在于：一旦有人让这个方块绕过父类（例如另写一个 Block），
     * 松脱会立刻暴露。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void wrenchTogglesFlatAndVertical(GameTestHelper helper) {
        helper.assertTrue(block() instanceof IWrenchable,
                "双玻组件必须实现 IWrenchable，否则 Create 的扳手不会调用 onWrenched");

        BlockPos rel = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(rel, PanelTestSupport.flatState(block()));
        helper.assertTrue(facingAt(helper, rel) == Direction.UP, "起始应为平放");

        wrench(helper, rel, Direction.EAST);
        Direction vertical = facingAt(helper, rel);
        helper.assertTrue(vertical != Direction.UP && vertical.getAxis() != Direction.Axis.Y,
                "扳手点侧面后应变成竖向，实际 " + vertical);

        wrench(helper, rel, Direction.EAST);
        helper.assertTrue(facingAt(helper, rel) == Direction.UP,
                "再点同一侧面应切回平放，实际 " + facingAt(helper, rel));
        helper.succeed();
    }

    private static Direction facingAt(GameTestHelper helper, BlockPos rel) {
        return helper.getLevel().getBlockState(helper.absolutePos(rel)).getValue(SolarPanelBlock.FACING);
    }

    /** 直接调到方块自己的 onWrenched：等价于 Create 扳手右键的落点 */
    private static void wrench(GameTestHelper helper, BlockPos rel, Direction face) {
        net.minecraft.server.level.ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        BlockState state = level.getBlockState(abs);
        net.minecraft.world.phys.Vec3 hit = net.minecraft.world.phys.Vec3.atCenterOf(abs)
                .add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        net.minecraft.world.item.context.UseOnContext ctx = new net.minecraft.world.item.context.UseOnContext(
                level, null, net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.item.ItemStack(com.simibubi.create.AllItems.WRENCH.get()),
                new net.minecraft.world.phys.BlockHitResult(hit, face, abs, false));
        ((IWrenchable) state.getBlock()).onWrenched(state, ctx);
    }
}

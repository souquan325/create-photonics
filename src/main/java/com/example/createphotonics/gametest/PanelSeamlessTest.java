package com.example.createphotonics.gametest;

import java.util.List;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import com.example.createphotonics.block.SolarPanelType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 无缝版面板的阵列语义（0.1.1 新增）。
 *
 * <h2>被验证的三条契约</h2>
 * <ol>
 *   <li><b>不切分</b>：整片连通区域永远返回 1 个子阵列，即使有 128 块。
 *       这与普通版「超限就切开」形成对照（普通版的切分行为见 {@link PanelArrayTest}）。</li>
 *   <li><b>按块数限</b>：超过 64 / 128 块时置 {@code oversized} 停发，而不是切分。</li>
 *   <li><b>模式隔离</b>：无缝版与普通版是不同方块，混放不会互相连成一片。</li>
 * </ol>
 *
 * <p>高效无缝版的 128 块需要 16×8 的地面，11×11 的 {@code panelarena} 放不下，
 * 因此这些用例使用 {@code panelarena_large}（19×8×19）。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelSeamlessTest {

    /** 大模板留 2 格余量 */
    private static final int OX = 2;
    private static final int OZ = 2;

    private static List<SolarPanelBlockEntity.SubArray> partsAt(GameTestHelper helper, int x, int z) {
        return PanelTestSupport.partitionAt(helper, new BlockPos(x, PanelTestSupport.PANEL_Y, z));
    }

    // ---------------------------------------------------------------- 不切分

    /**
     * 基础无缝版 8×8 = 64 块：必须保持**单一**阵列，不能像普通版那样被切成 32 个 1×2。
     *
     * <p>这是无缝版最核心的语义。普通基础板上限 1×2，同样的 8×8 会被切成 32 段
     * （见 {@code partitionBasic4InLineSplitsInto2Plus2} 的小规模版本）。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void basicSeamless8x8StaysSingleArray(GameTestHelper helper) {
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX, OZ, 8, 8);
        helper.assertTrue(placed == 64, "应铺 64 块，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> parts = partsAt(helper, OX, OZ);
        helper.assertTrue(parts.size() == 1,
                "8×8 无缝阵列必须保持 1 段，实际 " + parts.size() + " 段：" + PanelTestSupport.describe(parts));
        helper.assertTrue("64@8x8".equals(PanelTestSupport.signature(parts.get(0))),
                "尺寸应为 64@8x8，实际 " + PanelTestSupport.signature(parts.get(0)));
        helper.succeed();
    }

    /**
     * 无缝版必须**写连接状态**（0.5.4 起）—— 这是"无缝阵列面剔除"的开关。
     *
     * <h2>为什么这条用例是关键</h2>
     * 以前 {@code SolarPanelBlock#applyMask} 对无缝版直接 {@code continue}，理由写的是
     * "外观与邻居无关"。那只对**形状**成立（{@code getShape} 确实不看邻居），
     * 对**外观**不成立：无缝版的 blockstate 里固定边框（{@code frame_*}）与边框延伸
     * （{@code ext_lo/hi/both}）全是按 {@code north/south/east/west/up/down} 选模型的。
     * 状态恒为 false ⇒ 每块都画"孤块外观"（9 个 element、54 个四边形），
     * 阵列内部的固定边框永远不消失。
     *
     * <p>渲染结果测不了（GameTest 没有客户端），但**状态**就是剔除的前提：
     * 状态不写，blockstate 里那些能省掉边框的条目一条也不会生效。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void seamlessWritesConnectionState(GameTestHelper helper) {
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX, OZ, 2, 2);
        helper.assertTrue(placed == 4, "应铺 4 块，实际 " + placed);

        // 连接状态是"延迟合并刷新"写的，必须等一个 tick 末尾
        helper.runAfterDelay(2, () -> {
            BlockState sw = stateAt(helper, OX, OZ);
            BlockState nw = stateAt(helper, OX, OZ + 1);
            BlockState se = stateAt(helper, OX + 1, OZ);
            BlockState ne = stateAt(helper, OX + 1, OZ + 1);

            helper.assertTrue(sw.getValue(SolarPanelBlock.SOUTH) && sw.getValue(SolarPanelBlock.EAST),
                    "西南角应把南、东两个方向连上，实际 " + describeState(sw));
            helper.assertTrue(!sw.getValue(SolarPanelBlock.NORTH) && !sw.getValue(SolarPanelBlock.WEST),
                    "西南角的北、西没有邻居，必须保持 false，实际 " + describeState(sw));
            helper.assertTrue(nw.getValue(SolarPanelBlock.NORTH) && nw.getValue(SolarPanelBlock.EAST),
                    "西北角应连北、东，实际 " + describeState(nw));
            helper.assertTrue(se.getValue(SolarPanelBlock.SOUTH) && se.getValue(SolarPanelBlock.WEST),
                    "东南角应连南、西，实际 " + describeState(se));
            helper.assertTrue(ne.getValue(SolarPanelBlock.NORTH) && ne.getValue(SolarPanelBlock.WEST),
                    "东北角应连北、西，实际 " + describeState(ne));
            helper.assertTrue(!sw.getValue(SolarPanelBlock.UP) && !sw.getValue(SolarPanelBlock.DOWN),
                    "平放板不该有上/下连接位，实际 " + describeState(sw));
            helper.succeed();
        });
    }

    private static BlockState stateAt(GameTestHelper helper, int x, int z) {
        return helper.getLevel().getBlockState(
                helper.absolutePos(new BlockPos(x, PanelTestSupport.PANEL_Y, z)));
    }

    private static String describeState(BlockState s) {
        return "N=" + s.getValue(SolarPanelBlock.NORTH)
                + " S=" + s.getValue(SolarPanelBlock.SOUTH)
                + " E=" + s.getValue(SolarPanelBlock.EAST)
                + " W=" + s.getValue(SolarPanelBlock.WEST)
                + " U=" + s.getValue(SolarPanelBlock.UP)
                + " D=" + s.getValue(SolarPanelBlock.DOWN);
    }

    /**
     * 高效无缝版 16×8 = 128 块：仍是单一阵列。
     *
     * <p>用大模板。这一条同时验证了「128 的上限确实可用」——
     * 如果上限写小了这个断言会直接失败。
     */
    @GameTest(template = "panelarena_large", skyAccess = true, timeoutTicks = 120)
    public void advancedSeamless128StaysSingleArray(GameTestHelper helper) {
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.ADVANCED_SEAMLESS.get(), OX, OZ, 16, 8);
        helper.assertTrue(placed == 128, "应铺 128 块，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> parts = partsAt(helper, OX, OZ);
        helper.assertTrue(parts.size() == 1,
                "128 块无缝阵列必须保持 1 段，实际 " + parts.size() + " 段："
                        + PanelTestSupport.describe(parts));
        helper.assertTrue(parts.get(0).members().size() == 128,
                "应扫到 128 块，实际 " + parts.get(0).members().size());
        // 先断言 oversized：signature() 用 "!" 后缀表示超限，若先比签名，
        // 失败信息会变成「128@16x8 ≠ 128@16x8」这种看不出差别的字样
        helper.assertTrue(!parts.get(0).oversized(),
                "128 块恰在上限内，不应判为超限（实际上限 " + SolarPanelType.ADVANCED_SEAMLESS.maxCells + "）");
        helper.assertTrue("128@16x8".equals(PanelTestSupport.signature(parts.get(0))),
                "尺寸应为 128@16x8，实际 " + PanelTestSupport.signature(parts.get(0)));
        helper.succeed();
    }

    // ---------------------------------------------------------------- 超限

    /**
     * 基础无缝版 65 块（8×8 + 1）：必须判超限并停发，**不能**悄悄切成两段。
     *
     * <p>「切分」是无缝版明确要避免的行为：切开之后每个子阵列只有 64 块与 1 块，
     * 玩家会误以为 65 块都在工作，实际有一个子阵列被孤立出去了。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void basicSeamless65IsOversized(GameTestHelper helper) {
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX, OZ, 8, 8);
        // 紧贴第 9 行第 1 列，仍与主体连通
        helper.setBlock(new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ + 8),
                PanelTestSupport.flatState(ModBlocks.BASIC_SEAMLESS.get()));

        List<SolarPanelBlockEntity.SubArray> parts = partsAt(helper, OX, OZ);
        helper.assertTrue(parts.size() == 1,
                "超限时也必须返回 1 段（不切分），实际 " + parts.size() + " 段");
        helper.assertTrue(parts.get(0).members().size() == 65,
                "应扫到 65 块，实际 " + parts.get(0).members().size());
        helper.assertTrue(parts.get(0).oversized(),
                "65 块超过 64 上限，应判为 oversized");
        helper.succeed();
    }

    /** 高效无缝版 129 块：同样必须判超限而非切分 */
    @GameTest(template = "panelarena_large", skyAccess = true, timeoutTicks = 120)
    public void advancedSeamless129IsOversized(GameTestHelper helper) {
        PanelTestSupport.layFlat(helper, ModBlocks.ADVANCED_SEAMLESS.get(), OX, OZ, 16, 8);
        helper.setBlock(new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ + 8),
                PanelTestSupport.flatState(ModBlocks.ADVANCED_SEAMLESS.get()));

        List<SolarPanelBlockEntity.SubArray> parts = partsAt(helper, OX, OZ);
        helper.assertTrue(parts.size() == 1,
                "超限时也必须返回 1 段（不切分），实际 " + parts.size() + " 段");
        helper.assertTrue(parts.get(0).oversized(),
                "129 块超过 128 上限，应判为 oversized");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 模式隔离

    /**
     * 无缝版与普通版相邻放置：两者必须是**两个独立的阵列**，不能互相吞并。
     *
     * <p>成因：{@code scan} 用 {@code blockState.is(self)} 判连通，两种模式是不同方块，
     * 所以天然隔离。这条测试把这个隐含前提固定下来 ——
     * 若日后有人把「模式」改成方块属性、共用同一个 block，这里会立刻失败。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void seamlessAndNormalDoNotMerge(GameTestHelper helper) {
        // 左边 2×2 普通基础板
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, 2, 2);
        // 紧贴右边 2×2 无缝基础板（x = OX+2 起）
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX + 2, OZ, 2, 2);

        List<SolarPanelBlockEntity.SubArray> normalParts = partsAt(helper, OX, OZ);
        helper.assertTrue(normalParts.size() == 2,
                "普通版 2×2 应按 1×2 上限切成 2 段，实际 " + normalParts.size()
                        + "：" + PanelTestSupport.describe(normalParts));
        for (SolarPanelBlockEntity.SubArray p : normalParts) {
            helper.assertTrue(p.members().size() == 2,
                    "普通版每段应 2 块，实际 " + p.members().size());
        }

        List<SolarPanelBlockEntity.SubArray> seamlessParts = partsAt(helper, OX + 2, OZ);
        helper.assertTrue(seamlessParts.size() == 1,
                "无缝版 2×2 应保持 1 段，实际 " + seamlessParts.size()
                        + "：" + PanelTestSupport.describe(seamlessParts));
        helper.assertTrue(seamlessParts.get(0).members().size() == 4,
                "无缝版应只含自己的 4 块，实际 " + seamlessParts.get(0).members().size()
                        + "（若为 8 说明与普通版混连了）");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 能量池累加

    /**
     * 能量池容量必须随阵列规模线性累加：单块满功率 × 块数。
     *
     * <p>断言的是<b>设计约束</b>而不是重算实现公式：
     * 池子至少要装得下「满编阵列跑一个结算周期（{@link SolarPanelBlockEntity#UPDATE_INTERVAL} tick）」
     * 的产出，否则每个周期都会截断丢电。这条约束来自「不丢电」的要求，与
     * {@code bufferCapacity()} 内部怎么乘无关。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void bufferCapacityCoversFullArrayPerCycle(GameTestHelper helper) {
        for (SolarPanelType type : SolarPanelType.values()) {
            long oneCycleOutput = Math.round(type.maxOutput * type.maxCells)
                    * SolarPanelBlockEntity.UPDATE_INTERVAL;
            helper.assertTrue(type.bufferCapacity() >= oneCycleOutput,
                    type + " 的池容量 " + type.bufferCapacity()
                            + " 不足以容纳满编一周期产出 " + oneCycleOutput);
        }
        helper.succeed();
    }

    /** 上限与容量的相对关系：128 块的池子必须显著大于 64 块，体现累加 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void seamlessPoolScalesWithBlockCount(GameTestHelper helper) {
        helper.assertTrue(SolarPanelType.BASIC_SEAMLESS.maxCells == 64,
                "基础无缝版上限应为 64，实际 " + SolarPanelType.BASIC_SEAMLESS.maxCells);
        helper.assertTrue(SolarPanelType.ADVANCED_SEAMLESS.maxCells == 128,
                "高效无缝版上限应为 128，实际 " + SolarPanelType.ADVANCED_SEAMLESS.maxCells);

        // 同为 40 FE/t 基础板：64 块的池子应是 2 块（普通版）的 32 倍
        int normal = SolarPanelType.BASIC.bufferCapacity();
        int seamless = SolarPanelType.BASIC_SEAMLESS.bufferCapacity();
        helper.assertTrue(seamless == normal * 32,
                "基础无缝版池容量应为普通版的 32 倍（64/2），实际 " + seamless + " vs " + normal
                        + "（倍数 " + normal + "）");

        helper.assertTrue(SolarPanelType.ADVANCED_SEAMLESS.bufferCapacity()
                        > SolarPanelType.BASIC_SEAMLESS.bufferCapacity(),
                "高效无缝版容量应大于基础无缝版");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 满格几何

    /**
     * 无缝版平放：选取/碰撞箱必须是**满格 16×16**，四周没有 1/16 的内缩。
     *
     * <p>这是 0.1.1 这一版的核心外观要求：普通版的 base 是 14×14，
     * 只有与邻居相连时才用 strip 补缝，于是阵列最外圈总有一圈收边；
     * 无缝版整块就是满格，任意位置拼接都没有缝。
     *
     * <p>断言用 {@link net.minecraft.world.phys.AABB} 的四个水平边界，
     * 而不是比较 VoxelShape 对象 —— VoxelShape 不实现 equals，比对象没意义。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void seamlessFlatShapeIsFullBlock(GameTestHelper helper) {
        BlockPos pos = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(pos, PanelTestSupport.flatState(ModBlocks.BASIC_SEAMLESS.get()));

        var shape = helper.getBlockState(pos)
                .getShape(helper.getLevel(), helper.absolutePos(pos),
                        net.minecraft.world.phys.shapes.CollisionContext.empty());
        var box = shape.bounds();

        helper.assertTrue(Math.abs(box.minX) < 1e-6 && Math.abs(box.minZ) < 1e-6,
                "无缝版平放应从 (0,0) 开始，实际 minX=" + box.minX + " minZ=" + box.minZ);
        helper.assertTrue(Math.abs(box.maxX - 1.0) < 1e-6 && Math.abs(box.maxZ - 1.0) < 1e-6,
                "无缝版平放应铺满到 (1,1)，实际 maxX=" + box.maxX + " maxZ=" + box.maxZ);
        helper.assertTrue(Math.abs(box.maxY - 1 / 16.0) < 1e-6,
                "厚度应为 1/16，实际 " + box.maxY);
        helper.succeed();
    }

    /**
     * 普通版单块：必须**仍然保留** 1/16 的内缩（14×14）。
     *
     * <p>这条是反向保护：确保满格改动只作用于无缝版，没有把普通版的收边一起改掉。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void normalFlatShapeKeepsInset(GameTestHelper helper) {
        BlockPos pos = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(pos, PanelTestSupport.flatState(ModBlocks.BASIC_PANEL.get()));

        var shape = helper.getBlockState(pos)
                .getShape(helper.getLevel(), helper.absolutePos(pos),
                        net.minecraft.world.phys.shapes.CollisionContext.empty());
        var box = shape.bounds();

        helper.assertTrue(Math.abs(box.minX - 1 / 16.0) < 1e-6,
                "普通版平放应从 x=1/16 开始（保留收边），实际 " + box.minX);
        helper.assertTrue(Math.abs(box.maxX - 15 / 16.0) < 1e-6,
                "普通版平放应止于 x=15/16，实际 " + box.maxX);
        helper.succeed();
    }

    /**
     * 无缝版**无论相邻状态如何**都是满格 —— 这正是「不需要刷新外观」的前提。
     *
     * <p>手工把 north 置 true 再取形状：如果实现里仍然看 mask，
     * 结果会变成「带 strip 的 14×14」，这里就会失败。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void seamlessShapeIgnoresNeighbourState(GameTestHelper helper) {
        BlockPos pos = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(pos, PanelTestSupport.flatState(ModBlocks.BASIC_SEAMLESS.get())
                .setValue(com.example.createphotonics.block.SolarPanelBlock.NORTH, true)
                .setValue(com.example.createphotonics.block.SolarPanelBlock.EAST, true));

        var shape = helper.getBlockState(pos)
                .getShape(helper.getLevel(), helper.absolutePos(pos),
                        net.minecraft.world.phys.shapes.CollisionContext.empty());
        var box = shape.bounds();

        helper.assertTrue(Math.abs(box.minX) < 1e-6 && Math.abs(box.maxX - 1.0) < 1e-6,
                "相邻状态不应改变无缝版形状，实际 x∈[" + box.minX + ", " + box.maxX + "]");
        helper.succeed();
    }

    /** 无缝版侧放也必须是满格板面（16×16 的竖面，厚度 1/16） */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void seamlessSideShapeIsFullBlock(GameTestHelper helper) {
        BlockPos pos = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(pos, PanelTestSupport.facingState(
                ModBlocks.BASIC_SEAMLESS.get(), net.minecraft.core.Direction.NORTH));

        var shape = helper.getBlockState(pos)
                .getShape(helper.getLevel(), helper.absolutePos(pos),
                        net.minecraft.world.phys.shapes.CollisionContext.empty());
        var box = shape.bounds();

        helper.assertTrue(Math.abs(box.minX) < 1e-6 && Math.abs(box.maxX - 1.0) < 1e-6,
                "侧放板面横向应满格，实际 x∈[" + box.minX + ", " + box.maxX + "]");
        helper.assertTrue(Math.abs(box.minY) < 1e-6 && Math.abs(box.maxY - 1.0) < 1e-6,
                "侧放板面纵向应满格，实际 y∈[" + box.minY + ", " + box.maxY + "]");
        helper.assertTrue(Math.abs(box.minZ - 15 / 16.0) < 1e-6,
                "贴北墙应在 z=15/16 起，实际 " + box.minZ);
        helper.succeed();
    }
}

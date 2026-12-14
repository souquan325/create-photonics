package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import com.example.createphotonics.block.SolarPanelType;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 光伏风帆：**同时是光伏板、又是 Create 的帆**。
 *
 * <h2>要守住的东西</h2>
 * <ol>
 *   <li><b>发电参数与基础（无缝）板逐项相同</b> —— 风帆不该是"更强的板"，
 *       只是把帆的外观挂到了同样的发电逻辑上。</li>
 *   <li><b>无缝语义</b>：1×8 的一排必须成为 1 个阵列；同样一排基础板会被切成 4 段。
 *       这是"具备无缝光伏板属性"的可观测差别，也是"阵列按数量叠加"的前提
 *       （池子是整片共享的，不是一个块一个小池子）。</li>
 *   <li><b>进 {@code create:windmill_sails} 标签</b>：Create 的风力轴承靠
 *       {@code AllTags.AllBlockTags.WINDMILL_SAILS.matches(state)} 数帆，
 *       没进标签就只是个"长得像帆的板"。用原版 {@code state.is(TagKey)} 直接查，
 *       顺带用基础板做负向对照，避免"标签写错但结论照过"。</li>
 *   <li><b>碰撞箱与模型一致</b>：数值由 {@code tools/gen_sail_shapes.py} 从
 *       模型顶点算出并写进 {@link com.example.createphotonics.block.PhotovoltaicSailShapes}；
 *       这里断言的是**手写期望**（对着模型量出来的外轮廓），与生成器不同源。</li>
 *   <li><b>朝向各面都能取到 FE 能力</b>：这是"向贴合方块直接传输电能"的必要条件。</li>
 * </ol>
 *
 * <h2>测不出来的部分</h2>
 * <p>{@code pushToAdjacent} 的实际推送量没有断言：FE 世界里的"贴合方块"绝大多数是
 * 会反推的电池类方块，GameTest 里没有"只收不放"的 sink，测出来的净值取决于两块 BE
 * 的 tick 相位，必然是 flaky 的假测试。这里只守"六面能力通道存在 + 邻居能拉走电量"。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelSailTest {

    private static final int OX = 2;
    private static final int OZ = 2;

    /** Create 的风帆标签（用原版 TagKey 查，不依赖 Create 的 Java API 名字） */
    private static final TagKey<Block> WINDMILL_SAILS =
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("create", "windmill_sails"));

    private static List<SolarPanelBlockEntity.SubArray> partsAt(GameTestHelper helper, int x, int z) {
        return PanelTestSupport.partitionAt(helper, new BlockPos(x, PanelTestSupport.PANEL_Y, z));
    }

    // ---------------------------------------------------------------- 参数与基板一致

    /**
     * 枚举数值必须与基础无缝板逐项相同。
     *
     * <p>{@code bufferCapacity()} 由 {@code maxOutput × maxCells × 预留倍数} 推导，
     * 所以这两项相同 ⇒ 容量相同。用"两边都调用同一个方法再比"是有意的：
     * 它证明的是**参数一致**，而不是"我记得它是 20480"。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void sailTypeNumbersMatchBasePanel(GameTestHelper helper) {
        SolarPanelType sail = SolarPanelType.BASIC_SAIL;
        SolarPanelType base = SolarPanelType.BASIC_SEAMLESS;
        SolarPanelType plain = SolarPanelType.BASIC;

        helper.assertTrue(sail.maxOutput == plain.maxOutput,
                "风帆单块满功率应与基础板一致（40 FE/t），实际 " + sail.maxOutput
                        + " vs " + plain.maxOutput);
        helper.assertTrue(sail.maxOutput == base.maxOutput,
                "风帆单块满功率应与基础无缝板一致，实际 " + sail.maxOutput + " vs " + base.maxOutput);
        helper.assertTrue(sail.seamless, "风帆必须是无缝模式（整片不切分）");
        helper.assertTrue(sail.maxCells == base.maxCells,
                "风帆阵列上限应与基础无缝板一致，实际 " + sail.maxCells + " vs " + base.maxCells);
        helper.assertTrue(sail.bufferCapacity() == base.bufferCapacity(),
                "风帆能量池容量应与基础无缝板一致，实际 " + sail.bufferCapacity()
                        + " vs " + base.bufferCapacity());
        // 负向对照：容量不能退化成 1×2 普通板那种小池子
        helper.assertTrue(sail.bufferCapacity() > plain.bufferCapacity(),
                "风帆池容量应比 1×2 普通板大（" + plain.bufferCapacity() + "），实际 "
                        + sail.bufferCapacity());
        helper.succeed();
    }

    /**
     * 同样的一排 8 块：风帆是 1 个阵列，基础板会被切成 4 段。
     *
     * <p>"具备无缝光伏板属性"的可观测证据。阵列数直接决定有几个能量池、
     * 也决定"多块叠加"是不是真的叠在同一个池子里。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void sailRowStaysOneArrayWhileBasePanelSplits(GameTestHelper helper) {
        int placed = PanelTestSupport.layFlat(helper, ModBlocks.SOLAR_SAIL.get(), OX, OZ, 8, 1);
        helper.assertTrue(placed == 8, "应铺 8 块，实际 " + placed);

        List<SolarPanelBlockEntity.SubArray> sailParts = partsAt(helper, OX, OZ);
        helper.assertTrue(sailParts.size() == 1,
                "1×8 的风帆必须是 1 个阵列，实际 " + sailParts.size() + " 段："
                        + PanelTestSupport.describe(sailParts));
        helper.assertTrue("8@8x1".equals(PanelTestSupport.signature(sailParts.get(0))),
                "风帆阵列应为 8@8x1，实际 " + PanelTestSupport.signature(sailParts.get(0)));

        // 负向对照：同样的 1×8 换成基础板，上限 1×2 → 必须切成 4 段
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ + 3, 8, 1);
        List<SolarPanelBlockEntity.SubArray> baseParts = partsAt(helper, OX, OZ + 3);
        helper.assertTrue(baseParts.size() == 4,
                "对照：1×8 基础板应被切成 4 段（上限 1×2），实际 " + baseParts.size() + " 段："
                        + PanelTestSupport.describe(baseParts));
        helper.succeed();
    }

    /**
     * 风帆的池子是整片共享的，容量取基础无缝板的量。
     *
     * <p>同时验证方块实体确实注册进了 {@code SOLAR_PANEL_BE} ——
     * 漏注册时 {@code getBlockEntity} 返回 null，发电与能量池全部失效，而且没有任何报错。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "sail", timeoutTicks = 120)
    public void sailPoolIsSharedAndSizedLikeBasePanel(GameTestHelper helper) {
        helper.setDayTime(6000);
        PanelTestSupport.layFlat(helper, ModBlocks.SOLAR_SAIL.get(), OX, OZ, 3, 1);

        BlockPos first = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        BlockPos last = new BlockPos(OX + 2, PanelTestSupport.PANEL_Y, OZ);

        helper.runAfterDelay(40, () -> {
            SolarPanelBlockEntity be = helper.getBlockEntity(first);
            helper.assertTrue(be != null,
                    "风帆没有方块实体 —— 检查 ModBlocks.SOLAR_PANEL_BE 的 builder 列表是否漏了这个方块");
            SolarPanelBlockEntity tail = helper.getBlockEntity(last);
            helper.assertTrue(tail != null, "末端风帆没有方块实体");
            helper.assertTrue(tail.master() == be,
                    "3 块连成一排时原点应为 x 最小的那块，实际 "
                            + (tail.master() == null ? "null" : String.valueOf(tail.master().getBlockPos())));

            int cap = be.getEnergyStorage().getMaxEnergyStored();
            helper.assertTrue(cap == SolarPanelType.BASIC_SEAMLESS.bufferCapacity(),
                    "风帆池容量应与基础无缝板一致（" + SolarPanelType.BASIC_SEAMLESS.bufferCapacity()
                            + "），实际 " + cap);
            helper.assertTrue(be.getStoredEnergy() > 0,
                    "40 tick 后原点应已积累电量，实际 " + be.getStoredEnergy() + " FE");
            helper.succeed();
        });
    }

    /**
     * 风帆与基础无缝板在同一高度、同一片天空下的单块输出必须逐位相等。
     *
     * <p>这是"发电效率一致"的端到端证据：群系、海拔、天空光都取自同一个 level，
     * 两边唯一的差别是方块类型。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "sail", timeoutTicks = 120)
    public void sailRateEqualsBasePanelAtSameHeight(GameTestHelper helper) {
        helper.setDayTime(6000);
        PanelTestSupport.layFlat(helper, ModBlocks.SOLAR_SAIL.get(), 2, 2, 1, 1);
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), 6, 2, 1, 1);

        BlockPos sailPos = new BlockPos(2, PanelTestSupport.PANEL_Y, 2);
        BlockPos basePos = new BlockPos(6, PanelTestSupport.PANEL_Y, 2);

        helper.runAfterDelay(60, () -> {
            SolarPanelBlockEntity sail = helper.getBlockEntity(sailPos);
            SolarPanelBlockEntity base = helper.getBlockEntity(basePos);
            helper.assertTrue(sail != null && base != null, "方块实体缺失");
            helper.assertTrue(sail.getCurrentRate() > 0,
                    "白天晴天风帆应有输出，实际 " + sail.getCurrentRate() + " FE/t");
            helper.assertTrue(sail.getCurrentRate() == base.getCurrentRate(),
                    "风帆与基础无缝板同高度的输出必须相同：风帆 " + sail.getCurrentRate()
                            + "，基础板 " + base.getCurrentRate());
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- 帆属性

    /**
     * 风帆必须真的在 {@code create:windmill_sails} 里。
     *
     * <p>基础板作为负向对照：如果标签文件写成了 {@code replace: false} 之外的错法
     * （比如误把整个 {@code create} 标签覆盖掉），两条断言会同时失败。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void sailIsWindmillSailButBasePanelIsNot(GameTestHelper helper) {
        BlockState sail = ModBlocks.SOLAR_SAIL.get().defaultBlockState();
        BlockState base = ModBlocks.BASIC_SEAMLESS.get().defaultBlockState();

        helper.assertTrue(sail.is(WINDMILL_SAILS),
                "风帆不在 create:windmill_sails 标签里 —— Create 的风力轴承不会把它算作帆");
        helper.assertTrue(!base.is(WINDMILL_SAILS),
                "基础无缝板不应在 create:windmill_sails 标签里（负向对照失败：标签内容可疑）");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 形状

    /**
     * 碰撞箱外轮廓必须等于模型量出来的包围盒，且不能是一整格实心（否则柱子之间是空气墙）。
     *
     * <p>期望值是从 {@code models/block/photovoltaic_sail.json} 直接量出来的：
     * 帆面 y=11..12、角柱 y=7..11、边框 y=8..11，整体 x/z 满格。
     * 这里**不复用**生成器算出的表，手写数值才有对照意义。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void sailShapeFollowsModelForBothOrientations(GameTestHelper helper) {
        // 平放：外轮廓 x 0..16、y 5..10、z 0..16（相对 y=1 的模板地板）。
        // y 5..10 与 Create 的 create:block/white_sail 逐格等高（角柱 5..9 / 边框 6..9 / 帆面 9..10）
        assertBounds(helper, new BlockPos(2, PanelTestSupport.PANEL_Y, 2), Direction.UP,
                "风帆（平放）", 0.0, 5 / 16.0, 0.0, 1.0, 10 / 16.0, 1.0);
        // 贴北墙：厚度轴换到 z，模型里的 y 5..10 变成 z 6..11
        assertBounds(helper, new BlockPos(4, 3, 4), Direction.NORTH,
                "风帆（贴北墙）", 0.0, 0.0, 6 / 16.0, 1.0, 1.0, 11 / 16.0);

        VoxelShape flat = shapeAt(helper, new BlockPos(2, PanelTestSupport.PANEL_Y, 2), Direction.UP);
        helper.assertTrue(flat.toAabbs().size() >= 2,
                "平放风帆的碰撞箱不应合并成 1 个整格盒子（那样柱子之间会变成空气墙），实际 "
                        + flat.toAabbs().size() + " 个盒子");
        // 内部（边框围起来的空当）必须是真的空：y=8/16 处的正中心不该被任何盒子覆盖。
        // 帆面在 9..10，边框/角柱在 5..9，所以 y=8 这一层只有四周有东西。
        for (AABB box : flat.toAabbs()) {
            helper.assertTrue(!(box.minX < 0.5 && box.maxX > 0.5 && box.minY < 8 / 16.0
                            && box.maxY > 8 / 16.0 && box.minZ < 0.5 && box.maxZ > 0.5),
                    "风帆内部中心 (0.5, 8/16, 0.5) 被碰撞箱覆盖了，模型与形状不一致");
        }
        helper.succeed();
    }

    private static VoxelShape shapeAt(GameTestHelper helper, BlockPos rel, Direction facing) {
        helper.setBlock(rel, PanelTestSupport.facingState(ModBlocks.SOLAR_SAIL.get(), facing));
        BlockPos abs = helper.absolutePos(rel);
        return helper.getLevel().getBlockState(abs).getCollisionShape(helper.getLevel(), abs);
    }

    private static void assertBounds(GameTestHelper helper, BlockPos rel, Direction facing, String what,
                                     double x0, double y0, double z0, double x1, double y1, double z1) {
        VoxelShape shape = shapeAt(helper, rel, facing);
        helper.assertFalse(shape.isEmpty(),
                what + " 的碰撞箱为空 —— Sable 会判定 isSolid=false，sable:mass 将被忽略");
        AABB b = shape.bounds();
        double eps = 1e-6;
        helper.assertTrue(Math.abs(b.minX - x0) < eps && Math.abs(b.minY - y0) < eps
                        && Math.abs(b.minZ - z0) < eps && Math.abs(b.maxX - x1) < eps
                        && Math.abs(b.maxY - y1) < eps && Math.abs(b.maxZ - z1) < eps,
                what + " 的外轮廓与模型不符：实际 "
                        + String.format("[%.4f,%.4f,%.4f]→[%.4f,%.4f,%.4f]",
                        b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)
                        + "，期望 " + String.format("[%.4f,%.4f,%.4f]→[%.4f,%.4f,%.4f]",
                        x0, y0, z0, x1, y1, z1)
                        + "。改过模型就要重跑 tools/gen_sail_shapes.py");
    }

    // ---------------------------------------------------------------- 输电通道

    /**
     * 六个贴合面都必须能取到 FE 能力，且邻居能从任一面把电拉走。
     *
     * <p>"允许向与其贴合的方块直接传输电能"依赖两件事：本块对外暴露 {@code IEnergyStorage}
     * （邻居能来拉电），以及自己能查邻居的能力（{@code pushToAdjacent}）。
     * 这里断言的是**可拉取**这一侧：光伏板是纯电源，{@code canReceive()=false}、
     * {@code receiveEnergy} 恒返回 0（这是既有设计，不是缺陷），所以"能收电"反倒不该断言。
     * 推送量本身测不了（见类注释）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "sail", timeoutTicks = 120)
    public void sailExposesEnergyOnAllSides(GameTestHelper helper) {
        helper.setDayTime(6000);
        BlockPos rel = new BlockPos(8, PanelTestSupport.PANEL_Y, 8);
        helper.setBlock(rel, PanelTestSupport.flatState(ModBlocks.SOLAR_SAIL.get()));
        BlockPos abs = helper.absolutePos(rel);

        for (Direction side : Direction.values()) {
            helper.assertTrue(
                    helper.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, abs, side) != null,
                    "风帆在 " + side + " 面没有 FE 能力 —— 相邻方块无法与它交换电能");
        }

        helper.runAfterDelay(40, () -> {
            SolarPanelBlockEntity be = helper.getBlockEntity(rel);
            helper.assertTrue(be != null, "风帆没有方块实体");
            // 模拟提取：不真的扣电，只证明"邻居能从这个面拉走"
            int pullable = be.getEnergyStorage().extractEnergy(50, true);
            helper.assertTrue(pullable > 0,
                    "40 tick 后应能从风帆拉走电量，实际 " + pullable + " FE");
            helper.assertTrue(!be.getEnergyStorage().canReceive(),
                    "光伏板是纯电源，不应对外声明可输入 —— 若改成可输入，"
                            + "pushToAdjacent 会和邻居互相灌电");
            helper.succeed();
        });
    }
}

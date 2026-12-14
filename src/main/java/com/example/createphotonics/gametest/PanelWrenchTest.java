package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.PhotovoltaicSailBlock;
import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import com.example.createphotonics.compat.SableLiftCompat;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 扳手换向：五块光伏板都能用 Create 的扳手右键在「横向 ⇄ 竖向」之间切换。
 *
 * <h2>真正被验证的接线</h2>
 * 交互不是自己去判断"手上是不是扳手"，而是走 Create 的分发：
 * {@code WrenchItem#useOn} 里 {@code state.getBlock() instanceof IWrenchable} 才继续，
 * 潜行 + {@code create:wrench_pickup} 走拾取，其余走 {@code onWrenched}。
 * 所以第一条用例守的是 <b>instanceof</b> —— 少了它，扳手点在板子上什么都不会发生，
 * 而客户端与服务端都不会报任何错。
 *
 * <h2>换向规则（与「机械动力」原版风帆同源）</h2>
 * 原版风帆是 {@code WrenchableDirectionalBlock}：点击面与法线同轴 → 不动；
 * 否则把法线绕点击面的轴转 90°。本模组额外把「顺时针落到 DOWN」改成取逆时针
 * （四块板没有 {@code facing=down} 的 blockstate），于是竖放板点同一个侧面正好回到平放。
 *
 * <p>断言刻意只依赖<b>轴的属性</b>而不是硬编码 NORTH/EAST：
 * {@code getClockWise} 的具体方向由原版表决定，抄一遍等于把同一份逻辑写两遍。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelWrenchTest {

    private static final int OX = 2;
    private static final int OZ = 2;

    private static ServerPlayer fakePlayer(ServerLevel level) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes("wrench_test".getBytes()), "wrench_test"));
    }

    /** 构造一次"手持 Create 扳手、点在指定面"的上下文 */
    private static UseOnContext wrenchContext(GameTestHelper helper, BlockPos rel, Direction face) {
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        Vec3 hit = Vec3.atCenterOf(abs).add(face.getStepX() * 0.5, face.getStepY() * 0.5,
                face.getStepZ() * 0.5);
        return new UseOnContext(level, fakePlayer(level), InteractionHand.MAIN_HAND,
                new ItemStack(AllItems.WRENCH.get()), new BlockHitResult(hit, face, abs, false));
    }

    /** 直接走 Create 的接口入口（等价于扳手右键的落点），返回交互结果 */
    private static InteractionResult wrench(GameTestHelper helper, BlockPos rel, Direction face) {
        ServerLevel level = helper.getLevel();
        BlockPos abs = helper.absolutePos(rel);
        BlockState state = level.getBlockState(abs);
        Block block = state.getBlock();
        if (!(block instanceof IWrenchable wrenchable)) {
            throw new AssertionError("方块不是 IWrenchable，扳手右键永远不会走到换向逻辑");
        }
        return wrenchable.onWrenched(state, wrenchContext(helper, rel, face));
    }

    private static Direction facingAt(GameTestHelper helper, BlockPos rel) {
        return helper.getLevel().getBlockState(helper.absolutePos(rel)).getValue(SolarPanelBlock.FACING);
    }

    // ---------------------------------------------------------------- 接线

    /**
     * 五块板都必须是 {@link IWrenchable}。
     *
     * <p>这是整条交互链的开关：Create 的 {@code WrenchItem} 先做 {@code instanceof}，
     * 不是就直接 {@code super.useOn(...)}。漏了接口的表现是"扳手点了没反应"，
     * 日志里一个字都不会有。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void allPanelsAreWrenchable(GameTestHelper helper) {
        Block[] blocks = {
                ModBlocks.BASIC_PANEL.get(), ModBlocks.ADVANCED_PANEL.get(),
                ModBlocks.BASIC_SEAMLESS.get(), ModBlocks.ADVANCED_SEAMLESS.get(),
                ModBlocks.SOLAR_SAIL.get(), ModBlocks.DOUBLE_GLASS_PANEL.get()};
        for (Block b : blocks) {
            helper.assertTrue(b instanceof IWrenchable,
                    b.getDescriptionId() + " 没有实现 IWrenchable —— Create 的扳手不会调用 onWrenched");
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 互切

    /**
     * 横向 → 点侧面 → 竖向 → 再点同一个侧面 → 回到横向。
     *
     * <p>这就是需求描述的手感。第二段之所以必然回到 {@code UP}：
     * 竖放板的法线在水平轴上，绕垂直于它的水平轴转 90° 只能得到 UP 或 DOWN，
     * 而实现里把 DOWN 换成了逆时针方向。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void flatPanelTogglesVerticalAndBack(GameTestHelper helper) {
        BlockPos rel = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(rel, PanelTestSupport.flatState(ModBlocks.BASIC_SEAMLESS.get()));
        helper.assertTrue(facingAt(helper, rel) == Direction.UP, "起始应为平放");

        InteractionResult first = wrench(helper, rel, Direction.EAST);
        helper.assertTrue(first == InteractionResult.SUCCESS, "换向应返回 SUCCESS，实际 " + first);
        Direction vertical = facingAt(helper, rel);
        helper.assertTrue(vertical.getAxis() != Direction.Axis.Y,
                "点侧面后应变成竖向（法线离开 Y 轴），实际 " + vertical);
        helper.assertTrue(vertical.getAxis() != Direction.Axis.X,
                "绕 X 轴旋转后法线不应还在 X 轴上，实际 " + vertical);
        helper.assertTrue(vertical != Direction.DOWN, "不应转到 DOWN —— 本模组没有 facing=down 的模型");

        InteractionResult second = wrench(helper, rel, Direction.EAST);
        helper.assertTrue(second == InteractionResult.SUCCESS, "再点同一面应返回 SUCCESS，实际 " + second);
        helper.assertTrue(facingAt(helper, rel) == Direction.UP,
                "再点同一个侧面应切回横向（UP），实际 " + facingAt(helper, rel));
        helper.succeed();
    }

    /**
     * 点在"板子正朝的那个面"上（与法线同轴）不换向 —— 与原创 {@code WrenchableDirectionalBlock} 一致。
     *
     * <p>此时不能返回 SUCCESS：那会吞掉别的交互（例如以后要加的涂色），
     * 也会让玩家觉得"点了但没反应还占用了手"。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void wrenchingTheFrontFaceDoesNothing(GameTestHelper helper) {
        BlockPos rel = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(rel, PanelTestSupport.facingState(ModBlocks.BASIC_SEAMLESS.get(), Direction.NORTH));

        InteractionResult result = wrench(helper, rel, Direction.NORTH);
        helper.assertTrue(result == InteractionResult.PASS,
                "点在自己朝向的面上应返回 PASS，实际 " + result);
        helper.assertTrue(facingAt(helper, rel) == Direction.NORTH,
                "状态不应改变，实际 " + facingAt(helper, rel));
        helper.succeed();
    }

    /** 四个朝向都能作为"竖向"目标，且都能切回横向 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 80)
    public void everySideFaceCanBeReachedAndReverted(GameTestHelper helper) {
        Direction[] sides = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        int z = OZ;
        for (Direction side : sides) {
            BlockPos rel = new BlockPos(OX, PanelTestSupport.PANEL_Y, z);
            helper.setBlock(rel, PanelTestSupport.flatState(ModBlocks.BASIC_SEAMLESS.get()));

            wrench(helper, rel, side);
            Direction vertical = facingAt(helper, rel);
            helper.assertTrue(vertical.getAxis() != Direction.Axis.Y,
                    "点 " + side + " 面后应变成竖向，实际 " + vertical);
            // 竖向板再点同一个面必然回到 UP（DM 里已说明：绕垂直水平轴只能得 UP/DOWN，DOWN 被换掉）
            wrench(helper, rel, side);
            helper.assertTrue(facingAt(helper, rel) == Direction.UP,
                    side + " 面再点一次应回到 UP，实际 " + facingAt(helper, rel));
            z++;
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 与发电 / 阵列的一致性

    /**
     * 转向后碰撞箱必须跟着变（平放是"薄在 Y"，竖放是"薄在 Z 或 X"）。
     *
     * <p>换向只改了 {@code FACING} 一个属性，形状是 {@code getShape} 按 FACING 查表 ——
     * 这条用例防止哪天有人把形状缓存成"按方块而不是按状态"。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void rotationUpdatesCollisionShape(GameTestHelper helper) {
        BlockPos rel = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        helper.setBlock(rel, PanelTestSupport.flatState(ModBlocks.BASIC_PANEL.get()));
        BlockPos abs = helper.absolutePos(rel);

        VoxelShape flat = helper.getLevel().getBlockState(abs)
                .getCollisionShape(helper.getLevel(), abs);
        double flatHeight = flat.bounds().maxY - flat.bounds().minY;

        wrench(helper, rel, Direction.EAST);
        VoxelShape vertical = helper.getLevel().getBlockState(abs)
                .getCollisionShape(helper.getLevel(), abs);
        double verticalHeight = vertical.bounds().maxY - vertical.bounds().minY;

        helper.assertTrue(Math.abs(flatHeight - 1 / 16.0) < 1e-6,
                "平放板厚应是 1/16，实际 " + flatHeight);
        helper.assertTrue(verticalHeight > 0.5,
                "竖放后碰撞箱在 Y 方向应变成整格高（板面立起来），实际 " + verticalHeight);
        helper.succeed();
    }

    /**
     * 转向会退出原阵列：连通判定要求 {@code FACING} 相同
     * （{@code scan} 里 {@code ns.getValue(FACING) == facing}）。
     *
     * <p>所以转向必须按"拆掉再放回"处理 —— 阵列缓存作废、能量池清零，
     * 否则旧阵列的电会留在残骸里，或跟着转过去凭空多出来。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "wrench", timeoutTicks = 160)
    public void rotationSplitsArrayAndClearsPool(GameTestHelper helper) {
        helper.setDayTime(6000);
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, 2, 1);

        BlockPos left = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        BlockPos right = new BlockPos(OX + 1, PanelTestSupport.PANEL_Y, OZ);

        helper.runAfterDelay(60, () -> {
            List<SolarPanelBlockEntity.SubArray> before =
                    PanelTestSupport.partitionAt(helper, left);
            helper.assertTrue(before.size() == 1 && before.get(0).members().size() == 2,
                    "两块相邻平放板应构成 1 个阵列，实际 " + PanelTestSupport.describe(before));

            SolarPanelBlockEntity leftBe = helper.getBlockEntity(left);
            helper.assertTrue(leftBe != null && leftBe.getStoredEnergy() > 0,
                    "60 tick 后应已发电，实际 " + (leftBe == null ? "无方块实体" : leftBe.getStoredEnergy()));

            wrench(helper, right, Direction.EAST);
            helper.assertTrue(facingAt(helper, right).getAxis() != Direction.Axis.Y,
                    "右侧板应已竖起来，实际 " + facingAt(helper, right));

            // 朝向了不同的板不再连通
            List<SolarPanelBlockEntity.SubArray> after = PanelTestSupport.partitionAt(helper, left);
            helper.assertTrue(after.size() == 1 && after.get(0).members().size() == 1,
                    "从右侧板出发的连通区域应只剩它自己，实际 " + PanelTestSupport.describe(after));

            helper.assertTrue(leftBe.getStoredEnergy() == 0,
                    "转向后旧阵列的能量池应被清零（按拆掉再放回处理），实际残留 "
                            + leftBe.getStoredEnergy() + " FE");
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- Sable 分支

    /**
     * 注册的那个风帆类必须与 {@link SableLiftCompat#isAvailable()} 的判断一致。
     *
     * <p>装了 Sable 且接口匹配 → 必须是带升力的子类；否则必须是普通风帆。
     * 这条用例在两种环境（dev 无 Sable / 玩家有 Sable）下都成立，
     * 而且能抓到"工厂分支写反"这种致命但不会崩溃的错误。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void sailClassMatchesSableAvailability(GameTestHelper helper) {
        Block sail = ModBlocks.SOLAR_SAIL.get();
        helper.assertTrue(sail instanceof PhotovoltaicSailBlock,
                "风帆必须是 PhotovoltaicSailBlock（或其子类），实际 " + sail.getClass().getName());

        boolean sable = SableLiftCompat.isAvailable();
        String actual = sail.getClass().getSimpleName();
        if (sable) {
            helper.assertTrue("SableSailBlock".equals(actual),
                    "Sable 升力可用时应注册 SableSailBlock，实际 " + actual);
        } else {
            helper.assertTrue("PhotovoltaicSailBlock".equals(actual),
                    "Sable 不可用（未安装或接口不匹配）时应注册普通 PhotovoltaicSailBlock，实际 " + actual);
        }
        helper.succeed();
    }
}

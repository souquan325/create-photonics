package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.PanelPlacement;
import com.example.createphotonics.block.SolarPanelBlock;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 同面延伸放置（0.1.1 追加）。
 *
 * <h2>被验证的四条规则</h2>
 * <ol>
 *   <li><b>仅同种板才触发</b>：手持基础板指向高效板 → 不延伸，走原逻辑</li>
 *   <li><b>贴合相邻且网格对齐</b>：落点是目标格的相邻格，朝向与目标板一致</li>
 *   <li><b>方向按准星方位</b>：点在靠北边缘 → 往北延伸；点在靠东边缘 → 往东延伸</li>
 *   <li><b>被占则不可放置</b>：相邻格被占 → valid=false，且不回退成「叠在上面」</li>
 * </ol>
 *
 * <p>另外验证「不沿法线方向堆叠」这条最关键的约束：平放板不会向上摞，
 * 贴墙板不会往墙里长。这是「同一水平面/垂直面延伸」区别于「叠放」的根本。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelAdjacentTest {

    /** y=3 才是真正的悬空环境（模板地板实际在相对 y=1） */
    private static final BlockPos BASE = new BlockPos(4, 3, 4);

    private static ServerPlayer fakePlayer(ServerLevel level) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes("adjacent_test".getBytes()), "adjacent_test"));
    }

    /** 注册返回类型是 Block，这里统一转成 SolarPanelBlock 并顺带断言类型正确 */
    private static SolarPanelBlock panel(Block block) {
        if (!(block instanceof SolarPanelBlock solar)) {
            throw new IllegalStateException("不是 SolarPanelBlock：" + block);
        }
        return solar;
    }

    /** 在 BASE 放一块指定朝向的板 */
    private static BlockPos placePanel(GameTestHelper helper, Block panel, Direction facing) {
        helper.setBlock(BASE, Blocks.AIR.defaultBlockState());
        BlockState state = panel.defaultBlockState().setValue(SolarPanelBlock.FACING, facing);
        helper.setBlock(BASE, state);
        return helper.absolutePos(BASE);
    }

    /**
     * 构造「准星打在目标板的某个偏移位置」的上下文。
     *
     * @param offset 命中点相对目标格中心的位移（各分量 -0.5..0.5，模拟点在板面上的位置）
     */
    private static BlockPlaceContext aimAt(ServerLevel level, ServerPlayer player,
                                           BlockPos target, Direction clickFace,
                                           Vec3 offset, SolarPanelBlock held) {
        Vec3 hit = Vec3.atCenterOf(target).add(offset);
        BlockHitResult result = new BlockHitResult(hit, clickFace, target, false);
        return new BlockPlaceContext(level, player, InteractionHand.MAIN_HAND,
                new ItemStack(held), result);
    }

    // ---------------------------------------------------------------- 规则 1：仅同种板

    /**
     * 手持基础板、指向高效板 → 不延伸（按原逻辑往点击面上方叠）。
     *
     * <p>两种板是不同方块，必须互不延伸 —— 否则会拼出「基础+高效」混排阵列，
     * 而阵列判定按方块类型划分，结果与玩家预期不符。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void differentPanelTypeDoesNotExtend(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        BlockPos target = placePanel(helper, ModBlocks.ADVANCED_PANEL.get(), Direction.UP);
        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());

        PanelPlacement.Result result = PanelPlacement.resolve(held,
                aimAt(level, player, target, Direction.UP, new Vec3(0.35, 0, 0.35), held));

        helper.assertTrue(!result.redirected(),
                "手持基础板指向高效板不应延伸，实际 redirected=" + result.redirected()
                        + " 落点 " + result.pos());
        // 原逻辑：点顶面 → 放到上方一格
        helper.assertTrue(result.pos().equals(target.above()),
                "应按原逻辑放在上方 " + target.above() + "，实际 " + result.pos());
        helper.succeed();
    }

    /** 手持无缝版指向普通版（两者基础功率相同）也不延伸 —— 判定按方块而非按参数 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void seamlessAndNormalDoNotExtendIntoEachOther(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        BlockPos target = placePanel(helper, ModBlocks.BASIC_PANEL.get(), Direction.UP);
        SolarPanelBlock held = panel(ModBlocks.BASIC_SEAMLESS.get());

        PanelPlacement.Result result = PanelPlacement.resolve(held,
                aimAt(level, player, target, Direction.UP, new Vec3(0.35, 0, 0.35), held));
        helper.assertTrue(!result.redirected(),
                "普通版与无缝版之间不应延伸（它们是不同方块）");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 规则 2：相邻对齐

    /**
     * 平放板 + 点在靠**东**边缘 → 落点是东侧相邻格，朝向仍是 UP。
     *
     * <p>「朝向不变」是留在同一水平面的关键：若朝向跟着点击面走，
     * 平放板会变成竖板插在阵列边上。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void flatPanelExtendsEastWhenAimedEast(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        BlockPos target = placePanel(helper, held, Direction.UP);

        // 命中点偏向 +X（东），y 抬一点模拟打在板面上而不是地板
        PanelPlacement.Result result = PanelPlacement.resolve(held,
                aimAt(level, player, target, Direction.UP, new Vec3(0.35, 0.02, 0), held));

        helper.assertTrue(result.redirected(), "同种板应触发延伸");
        helper.assertTrue(result.pos().equals(target.east()),
                "应延伸到东侧 " + target.east() + "，实际 " + result.pos());
        helper.assertTrue(result.state().getValue(SolarPanelBlock.FACING) == Direction.UP,
                "平放板延伸后仍应平放（UP），实际 " + result.state().getValue(SolarPanelBlock.FACING));
        helper.assertTrue(result.valid(), "空着的相邻格应可放置");
        helper.succeed();
    }

    /**
     * 平放板 + 点在**同一水平高度**的北侧边缘 → 往北延伸，**不会往上叠**。
     *
     * <p>这条直接对准需求里的抱怨「不是只能叠放在方块顶部」：
     * 平放板的法线是 UP，若沿法线走就会落到 target.above()。
     * 排除法线轴后，候选只剩水平四向，永远落不到上方那一格。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void flatPanelNeverStacksOnTop(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.ADVANCED_SEAMLESS.get());
        BlockPos target = placePanel(helper, held, Direction.UP);

        // 遍历四个水平方向的偏移，落点必须在同一 y，且不是 target 本身
        Vec3[] offsets = {
                new Vec3(0, 0.02, -0.35),   // 北
                new Vec3(0, 0.02, 0.35),    // 南
                new Vec3(0.35, 0.02, 0),    // 东
                new Vec3(-0.35, 0.02, 0),   // 西
        };
        for (Vec3 off : offsets) {
            PanelPlacement.Result result = PanelPlacement.resolve(held,
                    aimAt(level, player, target, Direction.UP, off, held));

            helper.assertTrue(result.pos().getY() == target.getY(),
                    "落点必须在同一 y（不叠放），偏移 " + off + " 得到 " + result.pos());
            helper.assertTrue(!result.pos().equals(target),
                    "落点不能是目标格自身");
            helper.assertTrue(result.pos().distManhattan(target) == 1,
                    "落点必须是与目标相邻的一格（网格对齐），实际距离 "
                            + result.pos().distManhattan(target) + "，落点 " + result.pos());
        }
        helper.succeed();
    }

    /**
     * 贴墙的竖板 + 点在靠**上**边缘 → 往上延伸，仍在同一竖直平面内。
     *
     * <p>需求里说的「垂直面同理」。贴北墙的板法线是 NORTH（Z 轴），
     * 排除 Z 轴后候选是 UP/DOWN/EAST/WEST —— 正好构成那片竖直墙面。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void wallPanelExtendsVertically(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        BlockPos target = placePanel(helper, held, Direction.NORTH);

        PanelPlacement.Result result = PanelPlacement.resolve(held,
                aimAt(level, player, target, Direction.NORTH, new Vec3(0, 0.35, 0.02), held));

        helper.assertTrue(result.redirected(), "同种板应触发延伸");
        helper.assertTrue(result.pos().equals(target.above()),
                "点在上边缘应往上延伸 " + target.above() + "，实际 " + result.pos());
        helper.assertTrue(result.state().getValue(SolarPanelBlock.FACING) == Direction.NORTH,
                "延伸后仍应贴北墙（FACING=NORTH），实际 "
                        + result.state().getValue(SolarPanelBlock.FACING));
        helper.assertTrue(result.valid(), "上方空位应可放置");
        helper.succeed();
    }

    /** 贴墙竖板不会沿法线（往墙里/往外）延伸 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void wallPanelNeverExtendsAlongNormal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        BlockPos target = placePanel(helper, held, Direction.NORTH);

        for (Vec3 off : new Vec3[]{
                new Vec3(0, 0, 0.35), new Vec3(0, 0, -0.35),
                new Vec3(0.35, 0, 0), new Vec3(-0.35, 0, 0),
                new Vec3(0, 0.35, 0), new Vec3(0, -0.35, 0)}) {
            PanelPlacement.Result result = PanelPlacement.resolve(held,
                    aimAt(level, player, target, Direction.NORTH, off, held));
            helper.assertTrue(result.pos().getZ() == target.getZ(),
                    "贴北墙的板不应沿 Z 轴延伸，偏移 " + off + " 得到 " + result.pos());
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 规则 3：方向判定

    /**
     * 法线方向必须被<b>无条件排除</b> —— 与命中点在哪无关。
     *
     * <p>为什么要单独一条：光看实际游戏的命中点，平放板的命中点最多比板中心高 1/16，
     * 法线方向（向上）在几何上本来就抢不过水平邻居，于是「排除法线轴」这条规则
     * 在平放场景里是<b>测不出来</b>的（去掉它那些用例照样通过）。
     * 这里故意用一个远离板面法线方向的人造命中点，把这条规则单独逼出来：
     * 命中点在板中心正上方 0.9 格，若允许法线方向，UP 邻居必胜（距离 0.1），
     * 排除后只能落在水平四向之一。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void normalAxisIsAlwaysExcluded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();

        for (Direction facing : new Direction[]{Direction.UP, Direction.NORTH, Direction.EAST}) {
            SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
            BlockPos target = placePanel(helper, held, facing);

            // 命中点沿法线方向拉远：UP 板 → 正上方；NORTH 板 → 正北侧
            Vec3 normal = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
            Vec3 far = Vec3.atCenterOf(target).add(normal.scale(0.9));

            PanelPlacement.Adjacent adj = PanelPlacement.adjacentTarget(
                    level, target, level.getBlockState(target), held, far);

            helper.assertTrue(adj != null, facing + " 板应能算出延伸目标");
            helper.assertTrue(adj.pos().getX() != target.getX()
                            || adj.pos().getY() != target.getY()
                            || adj.pos().getZ() != target.getZ(),
                    facing + " 板落点不能是目标格自身");
            // 沿法线移动一格 = 与目标格在该轴上差 1；这种落点必须被排除
            int deltaAlongNormal = Math.abs(adj.pos().getX() - target.getX())
                    + Math.abs(adj.pos().getY() - target.getY())
                    + Math.abs(adj.pos().getZ() - target.getZ());
            helper.assertTrue(deltaAlongNormal == 1,
                    "落点必须是与目标相邻的一格，实际 " + adj.pos());
            helper.assertTrue(adj.pos().getX() == target.getX() || facing.getAxis() != Direction.Axis.X,
                    facing + " 板（法线 " + facing.getAxis() + "）落点不得沿 X 轴偏移，实际 " + adj.pos());
            helper.assertTrue(adj.pos().getY() == target.getY() || facing.getAxis() != Direction.Axis.Y,
                    facing + " 板（法线 " + facing.getAxis() + "）落点不得沿 Y 轴偏移，实际 " + adj.pos());
            helper.assertTrue(adj.pos().getZ() == target.getZ() || facing.getAxis() != Direction.Axis.Z,
                    facing + " 板（法线 " + facing.getAxis() + "）落点不得沿 Z 轴偏移，实际 " + adj.pos());
        }
        helper.succeed();
    }

    /** 四个水平方向各自对应正确的相邻格 —— 方向由准星方位决定 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void directionFollowsAimPosition(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        BlockPos target = placePanel(helper, held, Direction.UP);

        record Case(Vec3 offset, BlockPos expected, String name) {}
        Case[] cases = {
                new Case(new Vec3(0, 0.02, -0.36), target.north(), "北"),
                new Case(new Vec3(0, 0.02, 0.36), target.south(), "南"),
                new Case(new Vec3(0.36, 0.02, 0), target.east(), "东"),
                new Case(new Vec3(-0.36, 0.02, 0), target.west(), "西"),
        };
        for (Case c : cases) {
            PanelPlacement.Result result = PanelPlacement.resolve(held,
                    aimAt(level, player, target, Direction.UP, c.offset(), held));
            helper.assertTrue(result.pos().equals(c.expected()),
                    "瞄准" + c.name() + "侧应延伸到 " + c.expected()
                            + "，实际 " + result.pos());
        }
        helper.succeed();
    }

    /** 正对板面中心点下去（四向等距）也必须给出确定结果，不能随机 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void centerAimIsDeterministic(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        BlockPos target = placePanel(helper, held, Direction.UP);

        PanelPlacement.Result first = PanelPlacement.resolve(held,
                aimAt(level, player, target, Direction.UP, new Vec3(0, 0.02, 0), held));
        for (int i = 0; i < 5; i++) {
            PanelPlacement.Result again = PanelPlacement.resolve(held,
                    aimAt(level, player, target, Direction.UP, new Vec3(0, 0.02, 0), held));
            helper.assertTrue(again.pos().equals(first.pos()),
                    "正中心瞄准的结果必须稳定，第一次 " + first.pos() + "，第 "
                            + (i + 2) + " 次 " + again.pos());
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 规则 4：被占不可放

    /**
     * 相邻格被占 → {@code valid=false}，且落点仍是那格（不偷偷换成别的位置）。
     *
     * <p>不做「就近找空位」的顺延，是刻意的：需求要求「目标位置已被占用则虚影不可放置」。
     * 顺延会让玩家无法预测落点，也会把阵列铺歪。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void occupiedNeighbourIsNotPlaceable(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        BlockPos target = placePanel(helper, held, Direction.UP);

        // 东侧放石头占位
        helper.setBlock(BASE.east(), Blocks.STONE.defaultBlockState());

        PanelPlacement.Result result = PanelPlacement.resolve(held,
                aimAt(level, player, target, Direction.UP, new Vec3(0.35, 0.02, 0), held));

        helper.assertTrue(result.redirected(), "仍是同种板，应走延伸路径");
        helper.assertTrue(result.pos().equals(target.east()),
                "落点应仍是东侧那格（不顺延），实际 " + result.pos());
        helper.assertTrue(!result.valid(), "被占的相邻格必须判为不可放置");
        helper.succeed();
    }

    /**
     * 四个方向都被占 → 无论往哪瞄都不可放置。
     *
     * <p>这是「围死」的情形：确认不会因为找不到空位而退回「叠在上面」。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void fullySurroundedIsNeverPlaceable(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        BlockPos target = placePanel(helper, held, Direction.UP);

        for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH,
                Direction.EAST, Direction.WEST}) {
            helper.setBlock(BASE.relative(d), Blocks.STONE.defaultBlockState());
        }

        for (Vec3 off : new Vec3[]{
                new Vec3(0, 0.02, -0.36), new Vec3(0, 0.02, 0.36),
                new Vec3(0.36, 0.02, 0), new Vec3(-0.36, 0.02, 0)}) {
            PanelPlacement.Result result = PanelPlacement.resolve(held,
                    aimAt(level, player, target, Direction.UP, off, held));
            helper.assertTrue(!result.valid(),
                    "四周被占时不可放置，但偏移 " + off + " 得到 valid=true 落点 " + result.pos());
            helper.assertTrue(result.pos().getY() == target.getY(),
                    "更不允许退回叠放，实际落点 " + result.pos());
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 原有逻辑不受影响

    /**
     * 准星指向**非光伏板**（石头）时完全走原逻辑：点在顶面就放到上方一格。
     *
     * <p>这条是「保持原有放置逻辑不变」的守卫。若哪天重定向条件写宽了
     * （例如只看「目标可放置」而没有校验方块类型），这里会失败。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void nonPanelTargetKeepsOriginalLogic(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);

        helper.setBlock(BASE, Blocks.STONE.defaultBlockState());
        BlockPos stone = helper.absolutePos(BASE);

        SolarPanelBlock held = panel(ModBlocks.BASIC_PANEL.get());
        PanelPlacement.Result result = PanelPlacement.resolve(held,
                aimAt(level, player, stone, Direction.UP, new Vec3(0.35, 0, 0.35), held));

        helper.assertTrue(!result.redirected(), "石头不是光伏板，不应延伸");
        helper.assertTrue(result.pos().equals(stone.above()),
                "应按原逻辑放在石头上方 " + stone.above() + "，实际 " + result.pos());
        helper.assertTrue(result.state().getValue(SolarPanelBlock.FACING) == Direction.UP,
                "点顶面应平放");
        helper.assertTrue(result.valid(), "石头上方空位应可放置");
        helper.succeed();
    }
}

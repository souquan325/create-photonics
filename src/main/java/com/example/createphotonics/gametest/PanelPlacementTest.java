package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.PanelPlacement;
import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelType;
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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 放置预览的判定逻辑（{@link PanelPlacement}）。
 *
 * <h2>为什么这些能自动化</h2>
 * 判定逻辑刻意放在 {@code block} 包里、不碰任何客户端类，因此可以用假玩家 + 真实的
 * {@link BlockPlaceContext} 驱动，覆盖「瞄准不同面 / 换朝向 / 目标被占 / 放不下」全部分支。
 *
 * <p>渲染本身（半透明、颜色、描边）无法在无头环境验证，只能进游戏看；
 * 但「虚影长什么样」的前提是「判定算得对」，这一层完全可以测。
 *
 * <h2>四种板都要覆盖</h2>
 * 预览按 {@code BlockItem + SolarPanelBlock} 类型识别，四种板共用同一实现。
 * 用例逐个跑四种，是为了在「日后有人给某一种板换掉方块类」时立刻失败。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelPlacementTest {

    /**
     * 测试用地面格。
     *
     * <p><b>y 取 3 而不是 1</b>：{@code panelarena} 模板里那层石头地板经 GameTest
     * 放置后落在相对 y=1（不是 NBT 里写的 y=0 —— framework 会整体上移一格）。
     * 之前取 y=1 时，目标方块实际埋在地板里，四周全是石头，
     * 「贴东面放置」自然被判成不可放置。改到 y=3 才是真正的悬空环境。
     */
    private static final BlockPos GROUND = new BlockPos(3, 3, 3);

    private static ServerPlayer fakePlayer(ServerLevel level) {
        return FakePlayerFactory.get(level, new GameProfile(
                UUID.nameUUIDFromBytes("preview_test".getBytes()), "preview_test"));
    }

    /** 构造「瞄准某方块某面」的放置上下文 */
    private static BlockPlaceContext context(ServerLevel level, ServerPlayer player,
                                             BlockPos target, Direction face,
                                             SolarPanelBlock panel) {
        Vec3 hitVec = Vec3.atCenterOf(target).add(
                face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        BlockHitResult hit = new BlockHitResult(hitVec, face, target, false);
        return new BlockPlaceContext(level, player, InteractionHand.MAIN_HAND,
                new ItemStack(panel), hit);
    }

    // ---------------------------------------------------------------- 四种板全覆盖

    /**
     * 瞄准石头顶面 → 板子平放在石头**上方的空格**，朝向 UP，判定可放置。
     *
     * <p>四种板逐个跑：这是最常用的路径，任何一种出错都要立刻发现。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void allFourPanelsPreviewFlatOnTop(GameTestHelper helper) {
        helper.setBlock(GROUND, Blocks.STONE.defaultBlockState());
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);
        BlockPos expectedPos = helper.absolutePos(GROUND.above());

        for (SolarPanelBlock panel : allPanels(helper)) {
            PanelPlacement.Result result = PanelPlacement.resolve(panel,
                    context(level, player, helper.absolutePos(GROUND), Direction.UP, panel));

            helper.assertTrue(result.pos().equals(expectedPos),
                    name(panel) + " 应放在石头上方 " + expectedPos + "，实际 " + result.pos());
            helper.assertTrue(result.state().getValue(SolarPanelBlock.FACING) == Direction.UP,
                    name(panel) + " 顶面放置应平放（FACING=UP），实际 "
                            + result.state().getValue(SolarPanelBlock.FACING));
            helper.assertTrue(result.valid(), name(panel) + " 顶面应可放置");
        }
        helper.succeed();
    }

    /**
     * 瞄准侧面 → 板子贴在该面外侧，板面法线朝外（FACING = 点击面）。
     *
     * <p>覆盖两个轴（EAST / NORTH）：侧放时板面所在平面不同，
     * 朝向若算错，虚影会横过来或埋进墙里。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void allFourPanelsPreviewSideMount(GameTestHelper helper) {
        helper.setBlock(GROUND, Blocks.STONE.defaultBlockState());
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);
        BlockPos ground = helper.absolutePos(GROUND);

        for (Direction face : new Direction[]{Direction.EAST, Direction.NORTH}) {
            BlockPos expectedPos = ground.relative(face);
            for (SolarPanelBlock panel : allPanels(helper)) {
                PanelPlacement.Result result = PanelPlacement.resolve(panel,
                        context(level, player, ground, face, panel));

                helper.assertTrue(result.pos().equals(expectedPos),
                        name(panel) + " 贴 " + face + " 面应占 " + expectedPos
                                + "，实际 " + result.pos());
                helper.assertTrue(result.state().getValue(SolarPanelBlock.FACING) == face,
                        name(panel) + " 贴 " + face + " 面时 FACING 应为 " + face
                                + "，实际 " + result.state().getValue(SolarPanelBlock.FACING));
                helper.assertTrue(result.valid(),
                        name(panel) + " 贴 " + face + " 面应可放置；目标格 " + expectedPos
                                + " 的状态=" + level.getBlockState(expectedPos) + " 邻域="
                                + neighborhood(level, ground));
            }
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 不可放置

    /**
     * 瞄准方块**底面** → 必须判为不可放置。
     *
     * <p>本模组的板不能贴天花板（{@code getStateForPlacement} 里 {@code face == DOWN}
     * 返回 null）。预览要把这条规则如实反映成红色虚影，而不是默默不画 ——
     * 什么都不画的话，玩家会以为预览坏了。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void bottomFaceIsRejectedForAllFour(GameTestHelper helper) {
        helper.setBlock(GROUND, Blocks.STONE.defaultBlockState());
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);
        BlockPos ground = helper.absolutePos(GROUND);

        for (SolarPanelBlock panel : allPanels(helper)) {
            PanelPlacement.Result result = PanelPlacement.resolve(panel,
                    context(level, player, ground, Direction.DOWN, panel));

            helper.assertTrue(!result.valid(), name(panel) + " 瞄准底面必须判为不可放置");
            // 不可放置时仍要给出可画的形状，否则没有红色虚影可显示
            helper.assertTrue(result.state() != null,
                    name(panel) + " 不可放置时仍应返回可渲染的状态");
            helper.assertTrue(result.state().getValue(SolarPanelBlock.FACING) != Direction.DOWN,
                    name(panel) + " 回退朝向不能是 DOWN（blockstate 里没有该变体，画不出来）");
        }
        helper.succeed();
    }

    /**
     * 目标格被不可替换的方块占住 → 不可放置。
     *
     * <p>构造方式：石头上下叠两层，瞄准下面那块的顶面。
     * 推出的放置位置正是上面那块石头，它不可替换 → {@code canPlace()} 为 false
     * → {@code getStateForPlacement} 返回 null。
     *
     * <p>这正是玩家「贴着已有方块往空格里塞板子但塞不进去」的真实场景，
     * 也是这次要确认的「无法放置时给出区分性表现」所依赖的判定。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void occupiedPositionIsRejected(GameTestHelper helper) {
        helper.setBlock(GROUND, Blocks.STONE.defaultBlockState());
        helper.setBlock(GROUND.above(), Blocks.STONE.defaultBlockState());
        ServerLevel level = helper.getLevel();
        ServerPlayer player = fakePlayer(level);
        BlockPos ground = helper.absolutePos(GROUND);

        for (SolarPanelBlock panel : allPanels(helper)) {
            PanelPlacement.Result result = PanelPlacement.resolve(panel,
                    context(level, player, ground, Direction.UP, panel));

            helper.assertTrue(!result.valid(),
                    name(panel) + " 目标格被石头占据时应判为不可放置");
            helper.assertTrue(result.pos().equals(ground.above()),
                    name(panel) + " 预览位置应是那块石头所在格 " + ground.above()
                            + "，实际 " + result.pos());
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 残留抑制

    /**
     * 目标格已经是光伏板 → 抑制绘制。
     *
     * <p>这条同时管两件事：
     * <ol>
     *   <li>玩家瞄着已有的板子时不该叠一个虚影</li>
     *   <li><b>放下之后</b>那一格立刻变成板子，虚影必须在同一帧消失，
     *       否则会闪出一个红色（不可放置）虚影</li>
     * </ol>
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void existingPanelSuppressesPreview(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();

        // 四种板都要能触发抑制：它们共用 SolarPanelBlock 基类
        SolarPanelBlock[] panels = allPanels(helper);
        for (int i = 0; i < panels.length; i++) {
            BlockPos rel = new BlockPos(2 + i * 2, GROUND.getY(), 6);
            helper.setBlock(rel, PanelTestSupport.flatState(panels[i]));
            BlockPos abs = helper.absolutePos(rel);
            helper.assertTrue(PanelPlacement.shouldSuppress(level, abs),
                    name(panels[i]) + " 所在格应抑制虚影");
        }
        helper.succeed();
    }

    /** 空气格不应被抑制 —— 否则虚影永远不显示 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void airDoesNotSuppressPreview(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos empty = helper.absolutePos(GROUND.above());
        helper.assertTrue(!PanelPlacement.shouldSuppress(level, empty),
                "空气格不应抑制虚影");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 辅助

    /** 四种光伏板：普通/无缝 × 基础/高效 */
    private static SolarPanelBlock[] allPanels(GameTestHelper helper) {
        Block[] raw = {
                ModBlocks.BASIC_PANEL.get(),
                ModBlocks.ADVANCED_PANEL.get(),
                ModBlocks.BASIC_SEAMLESS.get(),
                ModBlocks.ADVANCED_SEAMLESS.get(),
        };
        SolarPanelBlock[] out = new SolarPanelBlock[raw.length];
        for (int i = 0; i < raw.length; i++) {
            // 注册返回类型是 Block，这里显式核对一次：预览依赖「四种板都是 SolarPanelBlock」
            helper.assertTrue(raw[i] instanceof SolarPanelBlock,
                    "第 " + i + " 种光伏板不是 SolarPanelBlock，预览将失效：" + raw[i]);
            out[i] = (SolarPanelBlock) raw[i];
        }
        return out;
    }

    private static String name(SolarPanelBlock panel) {
        SolarPanelType type = panel.type();
        return type.name();
    }

    /** 失败时输出中心格周围的方块，用于判断「目标格为什么不是空气」 */
    private static String neighborhood(ServerLevel level, BlockPos center) {
        StringBuilder sb = new StringBuilder("{");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos p = center.offset(dx, 0, dz);
                sb.append(dx).append(',').append(dz).append('=')
                        .append(level.getBlockState(p).getBlock().builtInRegistryHolder()
                                .unwrapKey().map(k -> k.location().getPath()).orElse("?"))
                        .append(' ');
            }
        }
        return sb.append('}').toString();
    }
}

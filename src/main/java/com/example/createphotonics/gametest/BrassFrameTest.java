package com.example.createphotonics.gametest;

import com.example.createphotonics.block.BrassFrameBlock;
import com.example.createphotonics.block.ModBlocks;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 0.6.5 黄铜框架（brass_frame）：允许放置的方块 + 对应物品。
 *
 * <p>模型的来源是 {@code 模块化电机.bbmodel} 里名为「机壳」的<b>外框 8 个元素</b>
 * （最中间的纯色块按用户 2026-12-22 要求去掉；{@code tools/export_modular_motor.py} 生成）；
 * 过渡物品「未完成的模块化电机」直接复用同一个模型。
 *
 * <p>用户 2026-12-22：允许垂直放置（六向 FACING）；中空部分没有碰撞体积，可以从中间掉下去。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class BrassFrameTest {

    private static String readAsset(String path) {
        try (InputStream in = BrassFrameTest.class.getResourceAsStream(path)) {
            if (in == null) {
                return null;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static boolean contains(List<AABB> boxes, double x, double y, double z) {
        for (AABB box : boxes) {
            if (box.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "brassFrame", timeoutTicks = 40)
    public void brassFrameIsPlaceable(GameTestHelper helper) {
        BlockPos rel = new BlockPos(2, PanelTestSupport.PANEL_Y, 2);
        helper.setBlock(rel, ModBlocks.BRASS_FRAME.get().defaultBlockState());
        helper.assertTrue(helper.getBlockState(rel).is(ModBlocks.BRASS_FRAME.get()),
                "黄铜框架应能作为方块放置（用户 2026-12-22 确认「允许放置」）");
        helper.assertTrue(ModBlocks.BRASS_FRAME_ITEM.get() instanceof BlockItem,
                "黄铜框架的物品形态应为 BlockItem，否则放不下去");
        // 六向朝向（含上下）：用户要求"允许垂直放置"
        BlockState base = ModBlocks.BRASS_FRAME.get().defaultBlockState();
        helper.assertTrue(base.hasProperty(DirectionalBlock.FACING), "黄铜框架应有六向 FACING 属性");
        for (Direction d : Direction.values()) {
            helper.assertTrue(base.setValue(DirectionalBlock.FACING, d)
                            .getValue(DirectionalBlock.FACING) == d,
                    "黄铜框架应能设为 " + d + " 朝向（含上下）");
        }
        helper.succeed();
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "brassFrame", timeoutTicks = 40)
    public void brassFrameModelUsesOnlyOuterShell(GameTestHelper helper) {
        String blockModel = readAsset("/assets/create_photonics/models/block/brass_frame.json");
        helper.assertTrue(blockModel != null, "缺少 block/brass_frame.json（模型没生成？）");
        // 外框 8 个「机壳」元素（中心纯色块去掉）= 8 个 from；贴图沿用模块化电机本体
        int elementCount = blockModel.split("\"from\"", -1).length - 1;
        helper.assertTrue(elementCount == 8,
                "黄铜框架模型应恰好是外框 8 个「机壳」元素（不要中间纯色块），实际 " + elementCount + " 个");
        helper.assertTrue(blockModel.contains("create_photonics:block/modular_motor_body"),
                "黄铜框架的贴图应沿用模块化电机本体（modular_motor_body）");

        String state = readAsset("/assets/create_photonics/blockstates/brass_frame.json");
        helper.assertTrue(state != null && state.contains("create_photonics:block/brass_frame"),
                "缺少 blockstates/brass_frame.json");
        helper.assertTrue(state.contains("\"facing=up\"") && state.contains("\"facing=down\""),
                "黄铜框架的 blockstate 必须有 facing=up / facing=down（允许垂直放置）");

        String itemModel = readAsset("/assets/create_photonics/models/item/brass_frame.json");
        helper.assertTrue(itemModel != null && itemModel.contains("create_photonics:block/brass_frame"),
                "缺少 item/brass_frame.json 或 parent 不是 block/brass_frame");
        String incompleteModel = readAsset("/assets/create_photonics/models/item/modular_motor_incomplete.json");
        helper.assertTrue(incompleteModel != null && incompleteModel.contains("create_photonics:block/brass_frame"),
                "过渡物品「未完成的模块化电机」的外观应直接用黄铜框架（block/brass_frame）");
        helper.succeed();
    }

    /**
     * 中空部分没有碰撞体积：竖放（facing=up/down）时中间竖直一列全空 → 可以从中间掉下去；
     * 横放（facing=north）沿管轴也是通的。同时确认框条本身有碰撞（不是整个方块空掉）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "brassFrame", timeoutTicks = 40)
    public void hollowMiddleHasNoCollision(GameTestHelper helper) {
        BlockPos rel = new BlockPos(4, PanelTestSupport.PANEL_Y, 4);
        Block brass = ModBlocks.BRASS_FRAME.get();

        // 竖放：洞是竖直的
        for (Direction facing : new Direction[]{Direction.UP, Direction.DOWN}) {
            helper.setBlock(rel, brass.defaultBlockState().setValue(DirectionalBlock.FACING, facing));
            BlockState state = helper.getBlockState(rel);
            helper.assertTrue(state.getBlock() instanceof BrassFrameBlock, "方块类型不对：" + state.getBlock());
            List<AABB> boxes = state.getCollisionShape(helper.getLevel(), helper.absolutePos(rel)).toAabbs();
            helper.assertTrue(!boxes.isEmpty(), "碰撞盒不能是空的（8 根框条应该有碰撞）");
            for (double y : new double[]{0.05, 0.25, 0.5, 0.75, 0.95}) {
                helper.assertTrue(!contains(boxes, 0.5, y, 0.5),
                        facing + " 朝向时中间竖直一列 (0.5," + y + ",0.5) 不应有碰撞（要能从中间掉下去）");
            }
            // 框条有碰撞：左右竖梁（x≈0.05 处）在竖放后仍沿竖直方向
            helper.assertTrue(contains(boxes, 0.05, 0.5, 0.5),
                    facing + " 朝向时竖梁（x≈0.05 处）应有碰撞，否则碰撞盒错了");
        }

        // 横放：沿 Z 轴是通的（中心点无碰撞）
        helper.setBlock(rel, brass.defaultBlockState().setValue(DirectionalBlock.FACING, Direction.NORTH));
        BlockState flat = helper.getBlockState(rel);
        List<AABB> flatBoxes = flat.getCollisionShape(helper.getLevel(), helper.absolutePos(rel)).toAabbs();
        helper.assertTrue(!flatBoxes.isEmpty(), "横放的碰撞盒也不能是空的");
        for (double z : new double[]{0.05, 0.25, 0.5, 0.75, 0.95}) {
            helper.assertTrue(!contains(flatBoxes, 0.5, 0.5, z),
                    "横放（facing=north）时管道中心 (0.5,0.5," + z + ") 不应有碰撞");
        }
        helper.assertTrue(contains(flatBoxes, 0.5, 0.03, 0.5),
                "横放时底板（y≈0 处）应有碰撞");
        // 选中框与碰撞盒同形（玩家看到的框就是能挡住东西的 8 根条）
        helper.assertTrue(flat.getShape(helper.getLevel(), helper.absolutePos(rel)).toAabbs().size()
                        == flatBoxes.size(),
                "选中框与碰撞盒应是同一组 8 根框条");
        helper.succeed();
    }
}

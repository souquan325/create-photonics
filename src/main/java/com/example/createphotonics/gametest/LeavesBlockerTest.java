package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 树叶口径（用户定）：**树叶算不完整方块**，且**整条扫描链只算一次 0.9**。
 *
 * <p>树叶碰撞箱满格（`isCollisionShapeFullBlock`=true）但不透光度为零：
 * <ul>
 *   <li>`occlusionFactor`：一块树叶就把面板打到 0 → 应为 0.9；叠 3 块也不连乘，仍是 0.9；</li>
 *   <li>`skyRatio`：树荫把整片算成"被挡" → 应为可见（采样走 NO_LEAVES 高度图）。</li>
 * </ul>
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class LeavesBlockerTest {

    private static final int Y = 5;

    @GameTest(template = "panelarena_large", skyAccess = true, batch = "leafOccl", timeoutTicks = 60)
    public void leavesArePartialBlocker(GameTestHelper helper) {
        BlockPos panel = new BlockPos(9, Y, 9);
        helper.setBlock(panel, PanelTestSupport.flatState(ModBlocks.BASIC_PANEL.get()));
        helper.setBlock(panel.above(), Blocks.OAK_LEAVES.defaultBlockState());
        helper.runAfterDelay(2, () -> {
            float f = SolarPanelBlockEntity.occlusionFactor(helper.getLevel(),
                    helper.absolutePos(panel), Direction.UP);
            helper.assertTrue(Math.abs(f - 0.9F) < 0.01F,
                    "树叶应算不完整方块(0.9)，实际 " + f);
            helper.succeed();
        });
    }

    @GameTest(template = "panelarena_large", skyAccess = true, batch = "leafStack", timeoutTicks = 60)
    public void stackedLeavesCountOnce(GameTestHelper helper) {
        BlockPos panel = new BlockPos(13, Y, 13);
        helper.setBlock(panel, PanelTestSupport.flatState(ModBlocks.BASIC_PANEL.get()));
        for (int i = 1; i <= 3; i++) {
            helper.setBlock(panel.above(i), Blocks.OAK_LEAVES.defaultBlockState());
        }
        helper.runAfterDelay(2, () -> {
            float f = SolarPanelBlockEntity.occlusionFactor(helper.getLevel(),
                    helper.absolutePos(panel), Direction.UP);
            helper.assertTrue(Math.abs(f - 0.9F) < 0.01F,
                    "3 块树叶也只能算一次 0.9，实际 " + f);
            helper.succeed();
        });
    }

    @GameTest(template = "panelarena_large", skyAccess = true, batch = "leafSky", timeoutTicks = 60)
    public void leavesDoNotBlockCurtainSky(GameTestHelper helper) {
        BlockPos curtain = new BlockPos(5, Y, 5);
        helper.setBlock(curtain, PanelTestSupport.flatState(ModBlocks.GLASS_CURTAIN_WALL.get()));
        helper.setBlock(curtain.above(), Blocks.OAK_LEAVES.defaultBlockState());
        helper.runAfterDelay(2, () -> {
            float r = SolarPanelBlockEntity.skyRatio(helper.getLevel(),
                    List.of(helper.absolutePos(curtain)));
            helper.assertTrue(r > 0.99F, "树荫下幕墙仍应满天空占比(1.0)，实际 " + r);
            helper.succeed();
        });
    }
}
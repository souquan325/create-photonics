package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 玻璃幕墙 sky ratio 三条基准（0.6.0 §51）。
 *
 * 规则：h = min(阵列 Y 块数, glassCurtain.skySampleH)；采样平面 y = maxY，
 * XZ 向两侧各扩 h 格；逐格用几何高度图判"该列最高挡光块是否在本格之上"；
 * 系数 = min(1, 可见/被挡)，被挡 0 -> 1.0，可见 0 -> 0。
 * 采样平面上的方块（含阵列自身）算被挡，所以全封闭 = 0。
 *
 * 用独立 batch + 拉开位置：同一 batch 内并行，采样面会扫到邻座结构（已被污染两次）。
 * 悬空放在相对 y=5：arena 平台顶层是 y=1，贴着平台放会整片被平台判为"被挡"。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class GlassCurtainSkyTest {

    private static final int Y = 5;

    private static BlockPos at(int x, int z) {
        return new BlockPos(x, Y, z);
    }

    private static float ratio(GameTestHelper helper, int x, int z) {
        return SolarPanelBlockEntity.skyRatio(helper.getLevel(),
                List.of(helper.absolutePos(at(x, z))));
    }

    /** 同步包必须带上遮挡系数（否则眼镜面板永远显示默认 1.0 —— 用户体验"数字不动"） */
    @GameTest(template = "panelarena_large", skyAccess = true, batch = "curtainNbt", timeoutTicks = 80)
    public void syncTagCarriesSkyRatio(GameTestHelper helper) {
        BlockPos pos = new BlockPos(9, 5, 9);
        helper.setBlock(pos, PanelTestSupport.flatState(ModBlocks.GLASS_CURTAIN_WALL.get()));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                helper.setBlock(new BlockPos(9 + dx, 5, 9 + dz), Blocks.STONE.defaultBlockState());
            }
        }
        helper.runAfterDelay(10, () -> {
            SolarPanelBlockEntity be = (SolarPanelBlockEntity) helper.getLevel()
                    .getBlockEntity(helper.absolutePos(pos));
            helper.assertTrue(be != null, "幕墙方块实体没创建");
            net.minecraft.nbt.CompoundTag tag = be.getUpdateTag(helper.getLevel().registryAccess());
            helper.assertTrue(tag.contains("SkyRatio"), "同步包缺少 SkyRatio 字段");
            helper.assertTrue(tag.getFloat("SkyRatio") == 0.0F,
                    "四周铺满时同步包里的遮挡系数应为 0，实际 " + tag.getFloat("SkyRatio"));
            helper.succeed();
        });
    }
    /** P2-4：小阵列 stride=1（与 0.6.0 一致）；201×201 这种大采样必须跳采回预算附近 */
    @GameTest(template = "panelarena_large", batch = "curtainStride", timeoutTicks = 40)
    public void samplingBudgetCapsWork(GameTestHelper helper) {
        helper.assertTrue(SolarPanelBlockEntity.skySampleStride(9, 9) == 1, "3x3 采样不应跳采");
        int stride = SolarPanelBlockEntity.skySampleStride(201, 201);
        helper.assertTrue(stride >= 2, "201x201 = 40,401 格应跳采，实际 stride=" + stride);
        long perAxis = (201 - 1) / stride + 1;
        long sampled = perAxis * perAxis;
        helper.assertTrue(sampled <= 4096L * 2,
                "跳采后应回到预算附近，实际采样格数 " + sampled + "（stride=" + stride + "）");
        helper.succeed();
    }
    /** 0.1 档量化：3/6=0.5、10/15=0.667→0.7、1/8=0.125→0.1、超限钳到 1.0 */
    @GameTest(template = "panelarena_large", batch = "curtainTier", timeoutTicks = 40)
    public void ratioIsQuantizedToOneDecimal(GameTestHelper helper) {
        helper.assertTrue(Math.abs(SolarPanelBlockEntity.quantizeSkyRatio(3.0F / 6.0F) - 0.5F) < 1.0e-6F,
                "3/6 应为 0.5");
        helper.assertTrue(Math.abs(SolarPanelBlockEntity.quantizeSkyRatio(10.0F / 15.0F) - 0.7F) < 1.0e-6F,
                "10/15 = 0.667 应四舍五入到 0.7");
        helper.assertTrue(Math.abs(SolarPanelBlockEntity.quantizeSkyRatio(1.0F / 8.0F) - 0.1F) < 1.0e-6F,
                "1/8 = 0.125 应四舍五入到 0.1");
        helper.assertTrue(Math.abs(SolarPanelBlockEntity.quantizeSkyRatio(8.0F) - 1.0F) < 1.0e-6F,
                "超过 1 的原始比值应钳到 1.0");
        helper.assertTrue(SolarPanelBlockEntity.quantizeSkyRatio(0.0F) == 0.0F, "0 仍是 0");
        helper.succeed();
    }
    @GameTest(template = "panelarena_large", skyAccess = true, batch = "curtainOpen", timeoutTicks = 60)
    public void openSkyIsFullPower(GameTestHelper helper) {
        // 放在测试平台中央附近，避免采样区扫到相邻测试结构
        helper.setBlock(at(6, 6), PanelTestSupport.flatState(ModBlocks.GLASS_CURTAIN_WALL.get()));
        helper.runAfterDelay(2, () -> {
            float r = ratio(helper, 6, 6);
            helper.assertTrue(r > 0.99F, "露天单块应为 1.0，实际 " + r);
            helper.succeed();
        });
    }

    @GameTest(template = "panelarena_large", skyAccess = true, batch = "curtainWindow", timeoutTicks = 60)
    public void windowIsHalfPower(GameTestHelper helper) {
        helper.setBlock(at(9, 9), PanelTestSupport.flatState(ModBlocks.GLASS_CURTAIN_WALL.get()));
        int[][] blocked = {{8, 9}, {10, 9}, {9, 8}, {9, 10}, {8, 8}};
        for (int[] b : blocked) {
            helper.setBlock(at(b[0], b[1]), Blocks.STONE.defaultBlockState());
        }
        helper.runAfterDelay(2, () -> {
            float r = ratio(helper, 9, 9);
            // 面积占比：8 格采样（自身列不计），3 可见 / 5 被挡 → 0.375 → 量化 0.4
            helper.assertTrue(Math.abs(r - 0.4F) < 1.0e-6F, "3 可见 / 5 被挡 应量化到 0.4，实际 " + r);
            helper.succeed();
        });
    }

    @GameTest(template = "panelarena_large", skyAccess = true, batch = "curtainClosed", timeoutTicks = 60)
    public void enclosedIsZero(GameTestHelper helper) {
        helper.setBlock(at(9, 9), PanelTestSupport.flatState(ModBlocks.GLASS_CURTAIN_WALL.get()));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                helper.setBlock(at(9 + dx, 9 + dz), Blocks.STONE.defaultBlockState());
            }
        }
        helper.runAfterDelay(2, () -> {
            float r = ratio(helper, 9, 9);
            helper.assertTrue(r == 0.0F, "全封闭应为 0，实际 " + r);
            helper.succeed();
        });
    }
}
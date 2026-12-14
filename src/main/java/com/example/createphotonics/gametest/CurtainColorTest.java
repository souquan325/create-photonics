package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 玻璃幕墙的跨颜色连通（0.6.0 §52）。
 *
 * <p>普通面板用 {@code state.is(self)} 判连通（不同类型必须隔离），幕墙则**只看类型**：
 * 16 色 + 无色相邻就连成同一片阵列（用户要求：颜色只是外观，换色不该把一整面墙切成碎片、
 * 更不该各自占一份 40,960 FE 缓存）。
 *
 * <p>这条钉住 3 块异色 = 1 个阵列，且从任意一块出发结果都一样。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class CurtainColorTest {

    private static final int Y = 5;

    @GameTest(template = "panelarena_large", skyAccess = true, batch = "curtainColor", timeoutTicks = 60)
    public void colorsShareOneArray(GameTestHelper helper) {
        Block white = ModBlocks.CURTAIN_COLOR_BLOCKS[0].get();
        Block red = ModBlocks.CURTAIN_COLOR_BLOCKS[14].get();
        Block plain = ModBlocks.GLASS_CURTAIN_WALL.get();
        BlockPos a = new BlockPos(5, Y, 5);
        BlockPos b = new BlockPos(6, Y, 5);
        BlockPos c = new BlockPos(7, Y, 5);
        helper.setBlock(a, PanelTestSupport.flatState(white));
        helper.setBlock(b, PanelTestSupport.flatState(plain));
        helper.setBlock(c, PanelTestSupport.flatState(red));
        helper.runAfterDelay(2, () -> {
            int fromWhite = SolarPanelBlockEntity.scan(helper.getLevel(), helper.absolutePos(a))
                    .members().size();
            int fromPlain = SolarPanelBlockEntity.scan(helper.getLevel(), helper.absolutePos(b))
                    .members().size();
            int fromRed = SolarPanelBlockEntity.scan(helper.getLevel(), helper.absolutePos(c))
                    .members().size();
            helper.assertTrue(fromWhite == 3, "白/无色/红 相邻应连成同一片 3 块（从白发起），实际 " + fromWhite);
            helper.assertTrue(fromPlain == 3, "白/无色/红 相邻应连成同一片 3 块（从无色发起），实际 " + fromPlain);
            helper.assertTrue(fromRed == 3, "白/无色/红 相邻应连成同一片 3 块（从红发起），实际 " + fromRed);
            helper.succeed();
        });
    }
}

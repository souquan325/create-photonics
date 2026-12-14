package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import com.example.createphotonics.block.SolarPanelType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 玻璃幕墙数值口径（0.6.0 §52，2026-12-12 调整）。
 *
 * <p>单块功率 10 → **2 FE/t**；整片缓存**不跟着缩**，仍是 40,960 FE
 * （=`SolarPanelType#bufferCapacity()` 的特判，故意与 {@code maxOutput × maxCells} 解耦）。
 * 这两个数字是配方面板/眼镜面板/电量统计共同的输入，改错一处会静默漂移，所以钉死。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class CurtainRateTest {

    /** 缓存必须真的涨：单块幕墙在正午 80 tick 内要攒出电（"显示发电但缓存不动"的回归用例） */
    @GameTest(template = "panelarena_large", skyAccess = true, batch = "curtainEnergy", timeoutTicks = 140)
    public void bufferActuallyFills(GameTestHelper helper) {
        BlockPos pos = new BlockPos(6, 5, 6);
        helper.setBlock(pos, PanelTestSupport.flatState(ModBlocks.GLASS_CURTAIN_WALL.get()));
        helper.getLevel().setDayTime(6000L);   // 正午：sunFactor = 1
        helper.runAfterDelay(80, () -> {
            SolarPanelBlockEntity be = (SolarPanelBlockEntity) helper.getLevel()
                    .getBlockEntity(helper.absolutePos(pos));
            helper.assertTrue(be != null, "幕墙方块实体没创建");
            helper.assertTrue(be.getStoredEnergy() > 0,
                    "80 tick 后缓存应 > 0，实际 " + be.getStoredEnergy());
            helper.succeed();
        });
    }
    @GameTest(template = "panelarena_large", batch = "curtainStats", timeoutTicks = 40)
    public void rateAndBufferMatchSpec(GameTestHelper helper) {
        SolarPanelType type = SolarPanelType.GLASS_CURTAIN;
        helper.assertTrue(Math.abs(type.maxOutput - 2.0F) < 1.0e-6F,
                "幕墙单块功率应为 2 FE/t，实际 " + type.maxOutput);
        helper.assertTrue(type.bufferCapacity() == 40960,
                "整片缓存应保持 40960 FE，实际 " + type.bufferCapacity());
        helper.assertTrue(type.maxCells() == 1024,
                "整片上限应为 1024 块，实际 " + type.maxCells());
        helper.succeed();
    }
}

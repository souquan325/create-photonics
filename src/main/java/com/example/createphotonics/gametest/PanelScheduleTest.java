package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 0.6.4（P1）：光伏板去掉 block entity ticker，发电改由"原点到期队列"驱动。
 *
 * <p>验证两件事：
 * <ul>
 *   <li>面板方块不再返回服务端 ticker（逐 tick 写法彻底消失）；</li>
 *   <li>原点被拆掉后，幸存者成为新原点并继续按 4 tick 结算（到期队列/排期在破坏路径上能接上）。</li>
 * </ul>
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelScheduleTest {

    private static final int OX = 2;
    private static final int OZ = 2;
    private static final int Y = PanelTestSupport.PANEL_Y;

    @GameTest(template = "panelarena", skyAccess = true, batch = "schedule", timeoutTicks = 100)
    public void solarPanelHasNoTicker(GameTestHelper helper) {
        BlockState basic = ModBlocks.BASIC_PANEL.get().defaultBlockState();
        BlockState curtain = ModBlocks.GLASS_CURTAIN_WALL.get().defaultBlockState();
        BlockEntityTicker<SolarPanelBlockEntity> t1 = ((EntityBlock) ModBlocks.BASIC_PANEL.get())
                .getTicker(helper.getLevel(), basic, ModBlocks.SOLAR_PANEL_BE.get());
        BlockEntityTicker<SolarPanelBlockEntity> t2 = ((EntityBlock) ModBlocks.GLASS_CURTAIN_WALL.get())
                .getTicker(helper.getLevel(), curtain, ModBlocks.SOLAR_PANEL_BE.get());
        helper.assertTrue(t1 == null, "0.6.4 起光伏板不应再注册 block entity ticker（基础板）");
        helper.assertTrue(t2 == null, "0.6.4 起光伏板不应再注册 block entity ticker（幕墙）");
        helper.succeed();
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "schedule", timeoutTicks = 160)
    public void generationContinuesAfterMasterRemoved(GameTestHelper helper) {
        helper.setDayTime(6000);
        helper.setBlock(new BlockPos(OX, Y, OZ), PanelTestSupport.flatState(ModBlocks.BASIC_SEAMLESS.get()));
        helper.setBlock(new BlockPos(OX + 1, Y, OZ), PanelTestSupport.flatState(ModBlocks.BASIC_SEAMLESS.get()));
        helper.runAfterDelay(10, () -> {
            SolarPanelBlockEntity first = helper.getBlockEntity(new BlockPos(OX, Y, OZ));
            helper.assertTrue(first != null && first.subArray().size() == 2,
                    "前提：两块应成 2 块阵列");
            helper.assertTrue(first.getCurrentRate() > 0, "前提：白天应有发电");
            // 拆掉原点（最小坐标那块）：幸存者应成为新原点，由到期队列继续结算
            helper.setBlock(new BlockPos(OX, Y, OZ), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            helper.runAfterDelay(12, () -> {
                SolarPanelBlockEntity survivor = helper.getBlockEntity(new BlockPos(OX + 1, Y, OZ));
                helper.assertTrue(survivor != null, "幸存面板实体缺失");
                helper.assertTrue(survivor.subArray().size() == 1,
                        "拆掉原点后幸存者应为 1 块阵列，实际 " + survivor.subArray().size());
                helper.assertTrue(survivor.getCurrentRate() > 0,
                        "新原点（幸存者）应继续发电，实际 rate=" + survivor.getCurrentRate());
                helper.succeed();
            });
        });
    }

    /**
     * 0.6.4 小改：`refreshRate` 先算太阳（纯 gameTime）；夜里直接 NIGHT/0，
     * 不再采遮挡/天空光/天气/群系/海拔（夜里也不再有每 20 tick 的遮挡重采）。
     *
     * <p>已确认的副作用：夜里被整块挡住的板子显示 NIGHT（不再 BLOCKED）；白天仍应为 BLOCKED。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "scheduleNight", timeoutTicks = 120)
    public void nightSkipsOcclusionSamplingAndShowsNight(GameTestHelper helper) {
        helper.setDayTime(18000);   // 午夜
        BlockPos rel = new BlockPos(OX, Y, OZ);
        helper.setBlock(rel, PanelTestSupport.flatState(ModBlocks.BASIC_PANEL.get()));
        helper.setBlock(new BlockPos(OX, Y + 1, OZ),
                net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        helper.runAfterDelay(8, () -> {
            SolarPanelBlockEntity be = helper.getBlockEntity(rel);
            helper.assertTrue(be != null, "面板实体缺失");
            helper.assertTrue(be.getCurrentRate() == 0, "夜里 rate 应为 0，实际 " + be.getCurrentRate());
            helper.assertTrue(be.getStatus() == SolarPanelBlockEntity.Status.NIGHT,
                    "小改后夜里被完整方块挡住也应显示 NIGHT（跳过遮挡采样），实际 " + be.getStatus());
            helper.setDayTime(6000);
            helper.runAfterDelay(8, () -> {
                SolarPanelBlockEntity day = helper.getBlockEntity(rel);
                helper.assertTrue(day != null, "白天面板实体缺失");
                helper.assertTrue(day.getStatus() == SolarPanelBlockEntity.Status.BLOCKED,
                        "白天被完整方块挡死应为 BLOCKED，实际 " + day.getStatus());
                helper.succeed();
            });
        });
    }
}

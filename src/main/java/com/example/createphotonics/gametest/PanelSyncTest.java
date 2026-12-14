package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 「服务端权威」同步字段的回归测试。
 *
 * <p>背景：眼镜 tooltip 是客户端每帧回调。早期实现让客户端调 {@code subArray()} 自己推，
 * 在服务器上会因为本地区块未加载而算错成员数。现在成员数 / 总发电 / 池量 / 原点身份
 * 全部由服务端写入 {@code sync*} 字段并随 BE 同步 —— 这里验证这些字段确实被正确填充。
 *
 * <p>断言读的是 {@code getUpdateTag()}：它就是客户端 {@code loadAdditional} 收到的内容，
 * 所以"tag 里对"等价于"客户端能拿到对的值"，不需要真的开客户端。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelSyncTest {

    private static final int PANEL_Y = PanelTestSupport.PANEL_Y;
    private static final int OX = 2;
    private static final int OZ = 2;

    private static CompoundTag tagOf(GameTestHelper helper, BlockPos rel) {
        SolarPanelBlockEntity be = helper.getBlockEntity(rel);
        if (be == null) {
            throw new IllegalStateException("方块实体缺失 @" + rel);
        }
        return be.getUpdateTag(helper.getLevel().registryAccess());
    }

    /**
     * 同步字段必须描述**整片阵列**，而不是当前这一块。
     *
     * <p>3 块一排的无缝板：每个成员都应报告 ArraySize=3、同一个 PoolCap / PoolEnergy /
     * TotalRate，且 IsMaster 恰好一个 true。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 140)
    public void syncFieldsDescribeWholeArray(GameTestHelper helper) {
        helper.setDayTime(6000);   // 正午，保证有发电
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX, OZ, 3, 1);

        helper.runAfterDelay(40, () -> {
            int masters = 0;
            Integer totalRate = null;
            Integer poolCap = null;
            Integer poolEnergy = null;

            for (int dx = 0; dx < 3; dx++) {
                BlockPos rel = new BlockPos(OX + dx, PANEL_Y, OZ);
                CompoundTag tag = tagOf(helper, rel);

                helper.assertTrue(tag.getInt("ArraySize") == 3,
                        "ArraySize 应为 3（整片），实际 " + tag.getInt("ArraySize") + " @" + rel);
                helper.assertTrue(tag.getInt("ArrayW") >= 1 && tag.getInt("ArrayD") >= 1,
                        "阵列宽深必须为正 @" + rel);
                helper.assertTrue(tag.getInt("PoolCap") > 0,
                        "PoolCap 应由服务端填充，实际 " + tag.getInt("PoolCap") + " @" + rel);

                if (tag.getBoolean("IsMaster")) {
                    masters++;
                }

                int rate = tag.getInt("TotalRate");
                int cap = tag.getInt("PoolCap");
                int pool = tag.getInt("PoolEnergy");
                if (totalRate == null) {
                    totalRate = rate;
                    poolCap = cap;
                    poolEnergy = pool;
                } else {
                    helper.assertTrue(rate == totalRate,
                            "各成员 TotalRate 必须一致：@" + rel + "=" + rate + " vs " + totalRate);
                    helper.assertTrue(cap == poolCap,
                            "各成员 PoolCap 必须一致：@" + rel + "=" + cap + " vs " + poolCap);
                    helper.assertTrue(pool == poolEnergy,
                            "各成员 PoolEnergy 必须一致：@" + rel + "=" + pool + " vs " + poolEnergy);
                }
            }

            helper.assertTrue(masters == 1,
                    "IsMaster 必须恰好一个 true，实际 " + masters + " 个");
            helper.assertTrue(totalRate != null && totalRate > 0,
                    "正午 3 块阵列的总发电应大于 0，实际 " + totalRate);
            helper.succeed();
        });
    }

    /**
     * 阵列规模变化后，同步字段必须跟着变 —— 守「差分同步把规模纳入判定」这条。
     *
     * <p>拆掉一块后若不更新 ArraySize，客户端 tooltip 会一直显示 4 块。
     * 这里在 20 tick 内（远小于 40~55 tick 的自愈周期）断言已变成 3：
     * 说明走的是 {@code invalidateArray()} → 重算 → 写字段这条主动路径，
     * 而不是等心跳。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 140)
    public void arraySizeFollowsBreakImmediately(GameTestHelper helper) {
        helper.setDayTime(6000);
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX, OZ, 2, 2);

        helper.runAfterDelay(20, () -> {
            CompoundTag before = tagOf(helper, new BlockPos(OX, PANEL_Y, OZ));
            helper.assertTrue(before.getInt("ArraySize") == 4,
                    "拆之前应为 4 块，实际 " + before.getInt("ArraySize"));

            helper.setBlock(new BlockPos(OX + 1, PANEL_Y, OZ + 1), Blocks.AIR.defaultBlockState());

            helper.runAfterDelay(20, () -> {
                CompoundTag after = tagOf(helper, new BlockPos(OX, PANEL_Y, OZ));
                helper.assertTrue(after.getInt("ArraySize") == 3,
                        "拆掉 1 块后 ArraySize 应变为 3，实际 " + after.getInt("ArraySize")
                                + "；若仍为 4 说明规模没参与重算或差分判定");
                helper.succeed();
            });
        });
    }
}

package com.example.createphotonics.gametest;

import java.util.ArrayList;
import java.util.List;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 采样/阵列缓存的回归测试。
 *
 * <p>这三条缓存在稳态下是「看不见的」——它们不改变任何对外契约，
 * 只会让某些变化晚一点生效。所以这里测的不是「缓存命中率」，而是**失效时机**：
 * 失效漏了会表现为发电量/阵列归属滞后，而这种滞后不会报错，只会让玩家觉得「怎么不灵」。
 *
 * <p>每条用例都刻意把「推进的 tick 数」卡在缓存 TTL 之下：
 * 如果失效路径坏了，缓存还没到自然过期时间，断言必然读到旧值而失败。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelCacheTest {

    private static final int PANEL_Y = PanelTestSupport.PANEL_Y;
    private static final int OX = 2;
    private static final int OZ = 2;

    // 不能声明为 final 类、也不能用私有构造器：
    // GameTestRegistry 通过反射实例化测试类，私有构造器会报
    // "cannot access a member ... with modifiers private" 而让用例直接失败。
    // 同 batch 串行：这些用例都观察缓存终态，并行会互相干扰。

    /**
     * 遮挡缓存必须能被「正上方放方块」立即失效。
     *
     * <p>做法：先确认正常发电，再在板子正上方压一块石头，然后在**遮挡 TTL（20 tick）之内**
     * 断言发电已归零。若 {@code invalidateNeighborCaches()} 漏掉遮挡缓存，
     * 这里读到的还是缓存的 1.0 系数，rate 仍大于 0 → 失败。
     *
     * <p>为什么是 6 tick 而不是 2：{@code UPDATE_INTERVAL}=4，
     * 结算要等 tickCounter 累计到 4，留 2 tick 余量。6 远小于 20，判别力足够。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 120)
    public void blockAboveInvalidatesOcclusionWithinTtl(GameTestHelper helper) {
        helper.setBlock(new BlockPos(OX, PANEL_Y, OZ),
                PanelTestSupport.flatState(ModBlocks.BASIC_PANEL.get()));

        helper.runAfterDelay(8, () -> {
            SolarPanelBlockEntity be = panelAt(helper, OX, OZ);
            helper.assertTrue(be != null, "面板实体缺失，测试环境异常");
            helper.assertTrue(be.getCurrentRate() > 0,
                    "露天平放板应当发电，实际 rate=" + be.getCurrentRate()
                            + " status=" + be.getStatus());

            // 正上方压完整方块 → occlusionFactor 返回 0 → 状态 BLOCKED、rate 0
            helper.setBlock(new BlockPos(OX, PANEL_Y + 1, OZ),
                    Blocks.STONE.defaultBlockState());

            helper.runAfterDelay(6, () -> {
                SolarPanelBlockEntity blocked = panelAt(helper, OX, OZ);
                helper.assertTrue(blocked != null, "面板实体在遮挡测试中消失");
                helper.assertTrue(blocked.getCurrentRate() == 0,
                        "压上方块后 6 tick 内应停发（遮挡缓存已被邻居变化失效），"
                                + "实际 rate=" + blocked.getCurrentRate()
                                + " status=" + blocked.getStatus()
                                + "；若如为旧值，说明遮挡缓存没失效，只是等 TTL 过期");
                helper.assertTrue(blocked.getStatus() == SolarPanelBlockEntity.Status.BLOCKED,
                        "状态应为 BLOCKED，实际 " + blocked.getStatus());

                // 拆掉遮挡后同样要在 TTL 内恢复
                helper.setBlock(new BlockPos(OX, PANEL_Y + 1, OZ), Blocks.AIR.defaultBlockState());
                helper.runAfterDelay(6, () -> {
                    SolarPanelBlockEntity restored = panelAt(helper, OX, OZ);
                    helper.assertTrue(restored != null, "面板实体在恢复测试中消失");
                    helper.assertTrue(restored.getCurrentRate() > 0,
                            "移除遮挡后 6 tick 内应恢复发电，实际 rate="
                                    + restored.getCurrentRate()
                                    + " status=" + restored.getStatus());
                    helper.succeed();
                });
            });
        });
    }

    /**
     * 阵列结果共享（消除 O(N²)）不得让任何成员拿到**不包含自己**的成员表。
     *
     * <p>这是本轮改动最需要守住的不变量：一次 BFS 的结果会被推给同区域的所有块，
     * 一旦推送条件写宽（例如把被 MAX_REGION 截断的结果也推出去），
     * 成员表就取决于谁的 BFS 先跑，可能出现「我不在自己的阵列里」——
     * 表现为主池归属漂移、Tooltip 数字错乱。
     *
     * <p>断言方式：从**最晚的一块**开始逐个调用 {@code subArray()}（逼它先做 BFS 并推送），
     * 然后逐个校验「成员表包含自己」且「master/size 与第一块完全一致」。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 120)
    public void sharedSubArrayStillContainsEveryMember(GameTestHelper helper) {
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX, OZ, 4, 4);

        // 反序取：让「最后一块」先触发 BFS 并推送给其余 15 块，最大化走到 adopt 路径
        List<BlockPos> cells = new ArrayList<>();
        for (int dx = 3; dx >= 0; dx--) {
            for (int dz = 3; dz >= 0; dz--) {
                cells.add(new BlockPos(OX + dx, PANEL_Y, OZ + dz));
            }
        }

        helper.runAfterDelay(2, () -> {
            SolarPanelBlockEntity.SubArray ref = null;
            BlockPos refPos = null;
            for (BlockPos rel : cells) {
                SolarPanelBlockEntity be = panelAt(helper, rel.getX(), rel.getZ());
                helper.assertTrue(be != null, "面板实体缺失 @" + rel);
                SolarPanelBlockEntity.SubArray sub = be.subArray();
                BlockPos self = helper.absolutePos(rel);

                helper.assertTrue(sub.members().contains(self),
                        "子阵列成员表必须包含自己 @" + rel
                                + "，实际 size=" + sub.size()
                                + " master=" + sub.master().toShortString()
                                + " oversized=" + sub.oversized());

                if (ref == null) {
                    ref = sub;
                    refPos = rel;
                } else {
                    helper.assertTrue(sub.size() == ref.size(),
                            "同区域各块看到的阵列大小必须一致：@" + rel + " size=" + sub.size()
                                    + " 而 @" + refPos + " size=" + ref.size());
                    helper.assertTrue(sub.master().equals(ref.master()),
                            "同区域各块看到的阵列原点必须一致：@" + rel + " master="
                                    + sub.master().toShortString() + " 而 @" + refPos + " master="
                                    + ref.master().toShortString());
                    helper.assertTrue(sub.oversized() == ref.oversized(),
                            "同区域各块的 oversized 标记必须一致 @" + rel);
                }
            }

            helper.assertTrue(ref != null && ref.size() == 16,
                    "4×4 无缝板应为 16 块一段，实际 " + (ref == null ? "null" : ref.size()));
            helper.assertTrue(!ref.oversized(), "16 块未超 64 上限，不应判 oversized");
            helper.succeed();
        });
    }

    /**
     * 破坏一块后，幸存者必须在下一次取用时看到**新的**阵列。
     *
     * <p>这条守的是 {@code invalidateArray()} 与「共享结果」的交互：
     * 破坏方块的路径会 {@code invalidateArray()} 幸存者，但如果共享逻辑把旧结果又推回去，
     * 幸存者就会继续以为自己是 16 块阵列的一部分。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 120)
    public void breakOneShrinksNeighbourViewImmediately(GameTestHelper helper) {
        PanelTestSupport.layFlat(helper, ModBlocks.BASIC_SEAMLESS.get(), OX, OZ, 2, 2);

        helper.runAfterDelay(2, () -> {
            SolarPanelBlockEntity.SubArray before = panelAt(helper, OX, OZ).subArray();
            helper.assertTrue(before.size() == 4, "破坏前应为 4 块，实际 " + before.size());

            // 拆掉对角那块，幸存者仍是连通的 3 块
            helper.setBlock(new BlockPos(OX + 1, PANEL_Y, OZ + 1), Blocks.AIR.defaultBlockState());

            helper.runAfterDelay(2, () -> {
                SolarPanelBlockEntity survivor = panelAt(helper, OX, OZ);
                helper.assertTrue(survivor != null, "幸存面板实体缺失");
                SolarPanelBlockEntity.SubArray after = survivor.subArray();
                helper.assertTrue(after.size() == 3,
                        "拆掉 1 块后幸存者应看到 3 块，实际 " + after.size()
                                + "；若仍为 4 说明共享的旧结果把失效覆盖回去了");
                helper.assertTrue(after.members().contains(helper.absolutePos(new BlockPos(OX, PANEL_Y, OZ))),
                        "幸存者的成员表必须包含自己");
                helper.succeed();
            });
        });
    }

    private static SolarPanelBlockEntity panelAt(GameTestHelper helper, int x, int z) {
        var be = helper.getLevel().getBlockEntity(
                helper.absolutePos(new BlockPos(x, PANEL_Y, z)));
        return be instanceof SolarPanelBlockEntity panel ? panel : null;
    }
}

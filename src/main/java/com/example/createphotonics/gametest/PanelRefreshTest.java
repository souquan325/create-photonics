package com.example.createphotonics.gametest;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 延迟合并刷新与外观掩码的一致性。
 *
 * <p>被测机制：{@code onPlace} 只登记坐标，由 {@code LevelTickEvent.Post} 在 tick 末尾合并刷新。
 * 这样 {@code onPlace → refreshComponent → setBlock → onPlace} 的<b>同步递归在结构上不再发生</b>，
 * 批量放置也只跑一次 BFS。本用例验证：
 * <ul>
 *   <li>36 块逐块放置不会栈溢出、不会丢方块；</li>
 *   <li>刷新落盘后，每块面板的四个水平连接位与「它所属子阵列的成员集合」完全一致 ——
 *       这是 {@code applyMask} 的不动点。若登记被吞掉或预算截断后没有续做，掩码会落后于真实切分。</li>
 * </ul>
 *
 * <p><b>断言必须延迟执行</b>：刷新被推迟到 tick 末尾，放置当刻读到的仍是未刷新的掩码。
 * 延迟 3 tick 是为了不依赖「测试方法相对 LevelTickEvent.Post 的执行次序」这一实现细节。
 *
 * <p><b>单独 batch</b>：本用例会观察整片阵列的最终掩码，与其它用例并行时共用同一世界会让断言失去意义。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class PanelRefreshTest {

    private static final int OX = 2;
    private static final int OZ = 2;
    private static final int SIZE = 6;

    @GameTest(template = "panelarena", skyAccess = true, batch = "refresh", timeoutTicks = 160)
    public void sixBySixMaskMatchesOwnSubArray(GameTestHelper helper) {
        helper.setDayTime(6000);

        int placed = PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, SIZE, SIZE);
        helper.assertTrue(placed == SIZE * SIZE,
                "应铺设 " + (SIZE * SIZE) + " 块，实际 " + placed);

        BlockPos origin = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);

        helper.runAfterDelay(3, () -> {
            // 以整片连通区域为起点做一次切分，得到"权威"的成员归属
            List<SolarPanelBlockEntity.SubArray> parts =
                    PanelTestSupport.partitionAt(helper, origin);

            Map<BlockPos, Set<BlockPos>> peersOf = new HashMap<>();
            for (SolarPanelBlockEntity.SubArray sub : parts) {
                Set<BlockPos> peers = new HashSet<>(sub.members());
                for (BlockPos member : sub.members()) {
                    peersOf.put(member, peers);
                }
            }

            int checked = 0;
            for (int dx = 0; dx < SIZE; dx++) {
                for (int dz = 0; dz < SIZE; dz++) {
                    BlockPos rel = new BlockPos(OX + dx, PanelTestSupport.PANEL_Y, OZ + dz);
                    BlockPos abs = helper.absolutePos(rel);

                    BlockState state = helper.getLevel().getBlockState(abs);
                    helper.assertTrue(state.getBlock() instanceof SolarPanelBlock,
                            "面板丢失 @ " + rel + "，实际为 " + state);

                    Set<BlockPos> peers = peersOf.get(abs);
                    helper.assertTrue(peers != null,
                            "该块未被任何子阵列覆盖，切分结果不完整 @ " + rel);

                    assertLink(helper, rel, state, SolarPanelBlock.NORTH, abs.north(), peers);
                    assertLink(helper, rel, state, SolarPanelBlock.SOUTH, abs.south(), peers);
                    assertLink(helper, rel, state, SolarPanelBlock.EAST, abs.east(), peers);
                    assertLink(helper, rel, state, SolarPanelBlock.WEST, abs.west(), peers);
                    checked++;
                }
            }

            helper.assertTrue(checked == SIZE * SIZE,
                    "应检查 " + (SIZE * SIZE) + " 块，实际 " + checked);
            helper.succeed();
        });
    }

    /**
     * 平放板的水平连接位应当等价于「同方向邻居在同一子阵列内」。
     * 这里不复制 applyMask 的实现，只按它声明的契约断言。
     */
    private static void assertLink(GameTestHelper helper, BlockPos rel, BlockState state,
                                   net.minecraft.world.level.block.state.properties.BooleanProperty prop,
                                   BlockPos neighbourAbs, Set<BlockPos> peers) {
        boolean expected = peers.contains(neighbourAbs);
        boolean actual = state.getValue(prop);
        if (actual != expected) {
            helper.fail("连接位 " + prop.getName() + " 与切分结果不一致 @ " + rel
                    + "：掩码=" + actual + "，同子阵列相邻=" + expected);
        }
    }

    /**
     * 阵列「缩水成单块」后，幸存者的连接位必须被清掉。
     *
     * <p>回归目标：{@code refreshComponent} 曾把种子自身预先塞进 {@code visited}，
     * 于是「本组的成员全都在 visited 里」判据恒成立，{@code applyMask} 被整个跳过。
     * 表现为拆掉 1×2 阵列的一块后，幸存者仍保留朝被拆方向的连接位（那一侧不画边框），
     * 而且 {@code invalidateArray()} 也没执行 —— 方块实体会继续拿旧阵列（含已拆坐标）算发电。
     *
     * <p>单独 batch：需要独占整片阵列的掩码状态，避免与其它用例的刷新互相干扰。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "mask", timeoutTicks = 120)
    public void breakingOneOfPairClearsSurvivorMask(GameTestHelper helper) {
        helper.setDayTime(6000);

        int placed = PanelTestSupport.layFlat(helper, ModBlocks.BASIC_PANEL.get(), OX, OZ, 2, 1);
        helper.assertTrue(placed == 2, "应铺设 2 块，实际 " + placed);

        BlockPos leftRel = new BlockPos(OX, PanelTestSupport.PANEL_Y, OZ);
        BlockPos rightRel = new BlockPos(OX + 1, PanelTestSupport.PANEL_Y, OZ);

        // 刷新是延迟到 tick 末尾的，先等掩码落定
        helper.runAfterDelay(3, () -> {
            BlockState linked = helper.getLevel().getBlockState(helper.absolutePos(leftRel));
            helper.assertTrue(linked.getValue(SolarPanelBlock.EAST),
                    "两块相邻时左侧板应有 EAST 连接位");

            helper.destroyBlock(rightRel);

            helper.runAfterDelay(3, () -> {
                BlockState after = helper.getLevel().getBlockState(helper.absolutePos(leftRel));
                helper.assertTrue(!after.getValue(SolarPanelBlock.EAST),
                        "拆掉右侧板后，左侧板 EAST 连接位应被清除（否则边框不恢复）");

                SolarPanelBlockEntity survivor = helper.getBlockEntity(leftRel);
                helper.assertTrue(survivor != null, "幸存方块实体缺失");
                helper.assertTrue(survivor.master() == survivor,
                        "只剩一块时应以自身为原点，实际 " + survivor.master().getBlockPos());
                helper.succeed();
            });
        });
    }
}

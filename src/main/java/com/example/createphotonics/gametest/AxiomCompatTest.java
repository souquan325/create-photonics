package com.example.createphotonics.gametest;

import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Axiom 兼容：绕过 {@code Level#setBlock} 的<b>直接区块写入</b>。
 *
 * <p>Axiom 的 {@code AxiomServerboundSetBlock#setWithoutUpdates}（1.21.1 / 5.4.2，javap 已核对）不经过
 * {@code LevelChunk#setBlockState}，所以 {@code onPlace/onRemove/neighborChanged} 全部不触发；
 * 它自己改区块段后调：
 * <ul>
 *   <li>{@code chunk.addAndRegisterBlockEntity(be)} —— 新方块实体；</li>
 *   <li>{@code be.setBlockState(newState)} + {@code chunk.updateBlockEntityTicker(be)} —— 已有合法方块实体换状态；</li>
 *   <li>{@code chunk.removeBlockEntity(pos)} —— 删除/换成别的方块实体。</li>
 * </ul>
 * 本类按它 1:1 的动作序列直接写区块（<b>不调</b> {@code level.setBlock}），验证
 * {@code create_photonics.mixins.json} 里的补登记能让幕墙掩码 / 阵列恢复正确。
 *
 * <p>断言延迟 3 tick：刷新按设计推迟到 tick 末尾的 {@code LevelTickEvent.Post}。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class AxiomCompatTest {

    private static final int Y = PanelTestSupport.PANEL_Y;

    /** Axiom 的"新放置"：区块段直写 + newBlockEntity + addAndRegisterBlockEntity（无 onPlace）。 */
    private static void axiomPlace(ServerLevel level, BlockPos abs, BlockState state) {
        LevelChunk chunk = level.getChunkAt(abs);
        LevelChunkSection section = chunk.getSection(level.getSectionIndex(abs.getY()));
        section.setBlockState(abs.getX() & 15, abs.getY() & 15, abs.getZ() & 15, state, true);
        chunk.setUnsaved(true);
        BlockEntity be = ((EntityBlock) state.getBlock()).newBlockEntity(abs, state);
        if (be != null) {
            chunk.addAndRegisterBlockEntity(be);
        }
    }

    /** Axiom 的"删除/换成非方块实体方块"：区块段直写 + removeBlockEntity（无 onRemove）。 */
    private static void axiomRemove(ServerLevel level, BlockPos abs) {
        LevelChunk chunk = level.getChunkAt(abs);
        LevelChunkSection section = chunk.getSection(level.getSectionIndex(abs.getY()));
        section.setBlockState(abs.getX() & 15, abs.getY() & 15, abs.getZ() & 15,
                Blocks.AIR.defaultBlockState(), true);
        chunk.setUnsaved(true);
        chunk.removeBlockEntity(abs);
    }

    /** Axiom 的"已有合法方块实体、同类型换状态"：区块段直写 + be.setBlockState（无 onPlace）。 */
    private static void axiomReplacePanelState(ServerLevel level, BlockPos abs, BlockState state) {
        LevelChunk chunk = level.getChunkAt(abs);
        LevelChunkSection section = chunk.getSection(level.getSectionIndex(abs.getY()));
        section.setBlockState(abs.getX() & 15, abs.getY() & 15, abs.getZ() & 15, state, true);
        chunk.setUnsaved(true);
        BlockEntity be = chunk.getBlockEntity(abs);
        if (be != null) {
            be.setBlockState(state);
        }
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "axiom", timeoutTicks = 120)
    public void directPlacedCurtainsRefreshMask(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos a = helper.absolutePos(new BlockPos(2, Y, 2));
        BlockPos b = helper.absolutePos(new BlockPos(3, Y, 2));
        BlockState state = ModBlocks.GLASS_CURTAIN_WALL.get().defaultBlockState();
        axiomPlace(level, a, state);
        axiomPlace(level, b, state);
        // 前提：直写当刻没走 onPlace，掩码还是旧值（false）
        helper.assertTrue(!level.getBlockState(a).getValue(SolarPanelBlock.EAST),
                "前提不成立：直写当刻掩码就对了，说明不是直写路径");
        helper.runAfterDelay(3, () -> {
            BlockState nowA = level.getBlockState(a);
            BlockState nowB = level.getBlockState(b);
            helper.assertTrue(nowA.getValue(SolarPanelBlock.EAST) && nowB.getValue(SolarPanelBlock.WEST),
                    "Axiom 直写的两块相邻幕墙应被补登记刷新成互相连接；A=" + nowA + " B=" + nowB);
            helper.assertTrue(!nowA.getValue(SolarPanelBlock.WEST) && !nowB.getValue(SolarPanelBlock.EAST),
                    "外侧不应连接；A=" + nowA + " B=" + nowB);
            helper.succeed();
        });
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "axiom", timeoutTicks = 160)
    public void directRemovedCurtainRefreshesNeighbourMask(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos relA = new BlockPos(2, Y, 2);
        BlockPos relB = new BlockPos(3, Y, 2);
        BlockState state = ModBlocks.GLASS_CURTAIN_WALL.get().defaultBlockState();
        helper.setBlock(relA, state);
        helper.setBlock(relB, state);
        helper.runAfterDelay(3, () -> {
            BlockPos a = helper.absolutePos(relA);
            BlockPos b = helper.absolutePos(relB);
            helper.assertTrue(level.getBlockState(a).getValue(SolarPanelBlock.EAST)
                            && level.getBlockState(b).getValue(SolarPanelBlock.WEST),
                    "前提：正常放置后两块应互相连接");
            axiomRemove(level, b);
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(!level.getBlockState(a).getValue(SolarPanelBlock.EAST),
                        "Axiom 直写删掉邻居后，剩余幕墙应重新出现边框（EAST=false），实际 "
                                + level.getBlockState(a));
                helper.assertTrue(!(level.getBlockEntity(b) instanceof SolarPanelBlockEntity),
                        "被删位置的方块实体应已移除");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "panelarena", skyAccess = true, batch = "axiom", timeoutTicks = 160)
    public void directStateChangeRefreshesMask(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos relA = new BlockPos(2, Y, 2);
        BlockPos relB = new BlockPos(3, Y, 2);
        BlockState state = ModBlocks.GLASS_CURTAIN_WALL.get().defaultBlockState();
        helper.setBlock(relA, state);
        helper.setBlock(relB, state);
        helper.runAfterDelay(3, () -> {
            BlockPos a = helper.absolutePos(relA);
            BlockPos b = helper.absolutePos(relB);
            helper.assertTrue(level.getBlockState(a).getValue(SolarPanelBlock.EAST),
                    "前提：正常放置后两块应互相连接");
            // 模拟 Axiom 对"已有合法方块实体"的同类型换状态：把 B 的状态直写回默认（掩码全 false）
            axiomReplacePanelState(level, b, ModBlocks.GLASS_CURTAIN_WALL.get().defaultBlockState());
            helper.assertTrue(!level.getBlockState(b).getValue(SolarPanelBlock.WEST),
                    "前提：直写换状态当刻 B 的掩码是旧值（没有走 onPlace）");
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(level.getBlockState(b).getValue(SolarPanelBlock.WEST),
                        "Axiom 直写换状态后，补登记刷新应把 B 的 WEST 掩码补回 true，实际 "
                                + level.getBlockState(b));
                helper.succeed();
            });
        });
    }
}

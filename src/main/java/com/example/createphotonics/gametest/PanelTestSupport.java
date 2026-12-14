package com.example.createphotonics.gametest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.StringJoiner;

import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * GameTest 夹具。只做三件事：铺板、取子阵列、把结果转成可比较的字符串。
 *
 * <p>不修改任何生产代码 —— 依赖的全是已有 public API：
 * {@link SolarPanelBlockEntity#partition}、{@link SolarPanelBlock#FACING}、
 * {@link SolarPanelBlockEntity.SubArray} 的 record accessor。
 */
final class PanelTestSupport {

    /** 结构模板的地板在 y=0，板子统一铺在 y=1 */
    static final int PANEL_Y = 1;

    private PanelTestSupport() {}

    /** 指定朝向的板状态：{@code UP} = 平放，水平方向 = 贴墙侧放（板面垂直于该轴） */
    static BlockState facingState(Block block, Direction facing) {
        return block.defaultBlockState().setValue(SolarPanelBlock.FACING, facing);
    }

    static BlockState flatState(Block block) {
        return facingState(block, Direction.UP);
    }

    /**
     * 竖直堆叠 {@code count} 块侧放板（板面垂直于 {@code facing} 轴，沿 Y 扩展）。
     *
     * <p>不校验背后是否有实体方块 —— 面板本身不检查支撑条件，
     * 而 {@code occlusionFactor} 只影响发电量，不影响阵列切分与能量池归属。
     */
    static int laySideVertical(GameTestHelper helper, Block block, Direction facing,
                               int x, int z, int y0, int count) {
        BlockState state = facingState(block, facing);
        for (int i = 0; i < count; i++) {
            helper.setBlock(new BlockPos(x, y0 + i, z), state);
        }
        return count;
    }

    /**
     * 在相对坐标 (x0, PANEL_Y, z0) 起铺 w×d 的平放阵列。
     *
     * <p>每次 {@code setBlock} 走的是真实放置路径，但刷新**不是同步**的：
     * <pre>
     *   onPlace → SolarPanelBlock.markDirty(登记坐标)
     *           → LevelTickEvent.Post → flushDirty
     *           → refreshComponent → applyMask
     * </pre>
     * 也就是说边框/连接位在**下一个 tick 末尾**才写入。这里刻意不做批量写入，
     * 以保证测的是玩家实际会触发的流程；断言前必须推进至少 1 tick
     * （用 {@code helper.runAfterDelay(1, …)} 或先 {@code succeedWhen}），
     * 否则读到的还是放置前的状态。
     *
     * @return 实际铺设的块数
     */
    static int layFlat(GameTestHelper helper, Block block, int x0, int z0, int w, int d) {
        BlockState state = flatState(block);
        int placed = 0;
        for (int dx = 0; dx < w; dx++) {
            for (int dz = 0; dz < d; dz++) {
                helper.setBlock(new BlockPos(x0 + dx, PANEL_Y, z0 + dz), state);
                placed++;
            }
        }
        return placed;
    }

    /** 从相对坐标出发取整片连通区域的切分结果 */
    static List<SolarPanelBlockEntity.SubArray> partitionAt(GameTestHelper helper, BlockPos rel) {
        return SolarPanelBlockEntity.partition(helper.getLevel(), helper.absolutePos(rel));
    }

    /** {@code 成员数@宽x深}，超限追加 {@code !}。刻意不含 master，便于与顺序无关地比较。 */
    static String signature(SolarPanelBlockEntity.SubArray sub) {
        return sub.members().size() + "@" + sub.width() + "x" + sub.depth()
                + (sub.oversized() ? "!" : "");
    }

    /** partition 的返回顺序由贪心建组顺序决定，断言时统一排序以只校验集合语义 */
    static List<String> sortedSignatures(List<SolarPanelBlockEntity.SubArray> parts) {
        List<String> out = new ArrayList<>(parts.size());
        for (SolarPanelBlockEntity.SubArray p : parts) {
            out.add(signature(p));
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    /** 失败时输出完整现场：每段的签名与原点 */
    static String describe(List<SolarPanelBlockEntity.SubArray> parts) {
        StringJoiner joiner = new StringJoiner(", ", "[", "]");
        for (SolarPanelBlockEntity.SubArray p : parts) {
            joiner.add(signature(p) + "@" + p.master().toShortString());
        }
        return joiner.toString();
    }
}

package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 电池类方块的「阵列」分组扫描（通用版）。
 *
 * <h2>为什么不是照抄电瓶里的那份</h2>
 * {@code AccumulatorBlockEntity} 里的 {@code regionOrder} 是 {@code private static} 且写死了
 * 自己的方块类与上限，第三个方块要用就只能复制第二份。这里把它抽成「传入判定 + 上限」的形式，
 * 新方块直接用；电瓶那份**暂时不动**（改正在工作的代码收益小于风险），
 * 后续可以单独迁移过来。
 *
 * <h2>分组必须是确定的</h2>
 * 两遍：先用普通 BFS 求出整片连通区域并找到最小坐标，再从最小坐标出发用
 * **按坐标排序**的优先队列展开。起点与查询点无关，所以同一片区域里任意成员算出的组一致 ——
 * 否则容量读数会随你点哪一块而变。
 */
public final class BatteryArrayScan {

    private BatteryArrayScan() {
    }

    /**
     * 返回 {@code pos} 所属的那一组（最多 {@code maxArray} 块）。
     *
     * @param same 判定"是不是同一类方块"，调用方负责 {@code level.isLoaded} 守卫
     */
    public static List<BlockPos> bank(Level level, BlockPos pos, Predicate<BlockState> same,
                                      int maxArray, int maxScan) {
        List<BlockPos> order = regionOrder(level, pos, same, maxScan);
        int index = order.indexOf(pos);
        if (index < 0) {
            return List.of(pos.immutable());
        }
        int from = (index / maxArray) * maxArray;
        int to = Math.min(from + maxArray, order.size());
        return List.copyOf(order.subList(from, to));
    }

    private static List<BlockPos> regionOrder(Level level, BlockPos seed, Predicate<BlockState> same,
                                              int maxScan) {
        Set<BlockPos> region = new HashSet<>();
        List<BlockPos> frontier = new ArrayList<>();
        frontier.add(seed.immutable());
        BlockPos min = seed;
        while (!frontier.isEmpty() && region.size() < maxScan) {
            List<BlockPos> next = new ArrayList<>();
            for (BlockPos p : frontier) {
                if (!region.add(p)) {
                    continue;
                }
                if (comparePos(p, min) < 0) {
                    min = p;
                }
                for (Direction d : Direction.values()) {
                    BlockPos n = p.relative(d);
                    if (!region.contains(n) && loadedMatches(level, n, same)) {
                        next.add(n.immutable());
                    }
                }
            }
            frontier = next;
        }

        List<BlockPos> order = new ArrayList<>(region.size());
        PriorityQueue<BlockPos> queue = new PriorityQueue<>(BatteryArrayScan::comparePos);
        Set<BlockPos> seen = new HashSet<>();
        queue.add(min.immutable());
        while (!queue.isEmpty() && order.size() < maxScan) {
            BlockPos p = queue.poll();
            if (!seen.add(p)) {
                continue;
            }
            order.add(p);
            for (Direction d : Direction.values()) {
                BlockPos n = p.relative(d);
                if (region.contains(n) && !seen.contains(n)) {
                    queue.add(n);
                }
            }
        }
        return order;
    }

    private static boolean loadedMatches(Level level, BlockPos pos, Predicate<BlockState> same) {
        if (!level.isLoaded(pos)) {
            return false;   // 未加载区块上 getBlockState 会同步拉区块，是「卡在 Saving worlds」的成因
        }
        return same.test(level.getBlockState(pos));
    }

    private static int comparePos(BlockPos a, BlockPos b) {
        if (a.getX() != b.getX()) {
            return Integer.compare(a.getX(), b.getX());
        }
        if (a.getY() != b.getY()) {
            return Integer.compare(a.getY(), b.getY());
        }
        return Integer.compare(a.getZ(), b.getZ());
    }
}

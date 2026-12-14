package com.example.createphotonics.block;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * 一条连在一起的动力线：一次 BFS 收集成员和"两端的设备"，对外表现为一个直通的 FE 通道。
 *
 * <h2>为什么是"直通"而不是"储电"</h2>
 * 线缆的语义是输送，不是电池：进多少就往另一头送多少，中间不攒。所以
 * {@code receiveEnergy} 直接转给网络里所有"非线缆邻居"的 {@code IEnergyStorage}，
 * {@code extractEnergy} 反过来从它们那里抽。这样：
 * <ul>
 *   <li>没有缓冲，断电立刻断，不会出现"拔了线还能跑几秒"的怪象；</li>
 *   <li>不会因为缓存电而被当作电源（护目镜/电网看到的是真吞吐）；</li>
 *   <li>不需要任何 tick —— 传输完全由外部调用驱动（电机来抽、充电器来送）。</li>
 * </ul>
 *
 * <h2>不持有 {@code IEnergyStorage} 引用</h2>
 * 端点只记 {@code BlockPos + Direction}，每次用时现查能力。
 * 直接缓存 {@code IEnergyStorage} 看起来省一次查表，但会把**已卸载区块的 BE 钉在内存里**
 * （缓存按 Level 存活，区块卸载时不会通知这里），撞项目红线「禁止泄漏」。
 * 查表是 HashMap/能力系统命中，代价远小于泄漏风险。
 *
 * <h2>19200 FE/t 是"整条网络"的上限</h2>
 * 每 tick 记录已流入/已流出的量，超过 {@link #MAX_THROUGHPUT} 就拒绝。
 * 计数按 {@code level.getGameTime()} 判定换 tick —— 网络是多个 BE 共享的，
 * 让它自己看时间，比让每个成员各自 tick 更简单，也不怕某个成员没 tick 到。
 *
 * <h2>缓存与失效</h2>
 * 成员表按 {@code Level} 缓存在 {@link #CACHE}（{@code WeakHashMap}，Level 卸载自动释放）。
 * 线缆放置/破坏/连接状态变化都会 {@link #invalidate} 整个 Level 的缓存 ——
 * 线缆网络通常只有几十个方块，重建代价远小于"维护增量索引"的复杂度与出错风险。
 *
 * <p>另外每条网络带一个 {@link #REBUILD_TICKS} ± 抖动的过期时间：区块是陆续加载的，
 * 建表时可能有一个邻居还没加载完（能力查不到）就被当成"没有端点"，而这种遗漏
 * **不会**再触发任何邻居更新。定期重建让它自愈，抖动避免所有网络挤在同一 tick 重建。
 */
public final class PowerCableNetwork {

    /** 整条线每 tick 的输送上限（需求给定） */
    public static final int MAX_THROUGHPUT = 19_200;

    /** 线缆数量上限，防止异常情况（例如代码写错导致 BFS 跑飞）把服务器拖死 */
    private static final int MAX_MEMBERS = 4096;

    /** 重建周期（tick）与抖动上限 */
    private static final int REBUILD_TICKS = 40;
    private static final int REBUILD_JITTER = 16;

    /** 端点：只记位置与朝向，不记能力对象（见类注释「不持有引用」） */
    private record Endpoint(BlockPos pos, Direction side) {}

    private static final Map<Level, Map<BlockPos, PowerCableNetwork>> CACHE = new WeakHashMap<>();

    private final Set<BlockPos> members;
    /** 网络外部、能接收能量的方块（sink） */
    private final List<Endpoint> sinks;
    /** 网络外部、能提供能量的方块（source） */
    private final List<Endpoint> sources;
    /** 超过这个 gameTime 就重建（自愈用） */
    private final long expiresAt;

    private long counterTick = Long.MIN_VALUE;
    private int inThisTick;
    private int outThisTick;

    private PowerCableNetwork(Set<BlockPos> members, List<Endpoint> sinks, List<Endpoint> sources,
                              long expiresAt) {
        this.members = members;
        this.sinks = sinks;
        this.sources = sources;
        this.expiresAt = expiresAt;
    }

    public int size() {
        return members.size();
    }

    // ---------------------------------------------------------------- 查表

    /** 取 pos 所在的网络；没有或已过期就现建一个 */
    public static PowerCableNetwork of(ServerLevel level, BlockPos pos) {
        Map<BlockPos, PowerCableNetwork> map = CACHE.computeIfAbsent(level, l -> new HashMap<>());
        long now = level.getGameTime();
        PowerCableNetwork net = map.get(pos);
        if (net != null && now < net.expiresAt) {
            return net;
        }
        net = build(level, pos, now);
        for (BlockPos p : net.members) {
            map.put(p, net);
        }
        return net;
    }

    /** 结构变了：整层缓存作废（线缆规模小，全量重建更不容易出错） */
    public static void invalidate(Level level) {
        CACHE.remove(level);
    }

    private static PowerCableNetwork build(ServerLevel level, BlockPos start, long now) {
        Set<BlockPos> members = new LinkedHashSet<>();
        List<Endpoint> sinks = new ArrayList<>();
        List<Endpoint> sources = new ArrayList<>();
        Set<BlockPos> seenEndpoints = new HashSet<>();

        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(start);
        members.add(start);
        while (!queue.isEmpty() && members.size() <= MAX_MEMBERS) {
            BlockPos cur = queue.poll();
            BlockState curState = level.getBlockState(cur);
            for (Direction dir : Direction.values()) {
                BlockPos next = cur.relative(dir);
                // 未加载的邻居**不猜**：当成"不存在"会让端点永久缺失，而能力查询本身
                // 在未加载区块也返回 null，分不清"没设备"和"没加载"。
                if (!level.isLoaded(next)) {
                    continue;
                }
                // **以 blockstate 为准**：模型上没有臂的那一面就不导电。
                // 这样"看得见就通、看不见就不通"是硬不变量 —— 否则会出现
                // "模型明明断开、电还在流"这种玩家无法理解的状态（pipez 也这么做）。
                PowerCableBlock.Connection face = curState.getValue(PowerCableBlock.property(dir));
                if (face == PowerCableBlock.Connection.NONE) {
                    continue;
                }

                if (level.getBlockState(next).is(ModBlocks.POWER_CABLE.get())) {
                    if (face == PowerCableBlock.Connection.CABLE && members.add(next)) {
                        queue.add(next);
                    }
                    continue;
                }

                // 端点：非线缆邻居里能收/能发电的，按位置去重
                if (face != PowerCableBlock.Connection.DEVICE || !seenEndpoints.add(next)) {
                    continue;
                }
                IEnergyStorage cap = level.getCapability(
                        Capabilities.EnergyStorage.BLOCK, next, null, null, dir.getOpposite());
                if (cap == null) {
                    continue;
                }
                boolean receive = cap.canReceive();
                boolean extract = cap.canExtract();
                if (!receive && !extract) {
                    continue;
                }
                Endpoint endpoint = new Endpoint(next, dir.getOpposite());
                if (receive) {
                    sinks.add(endpoint);
                }
                if (extract) {
                    sources.add(endpoint);
                }
            }
        }

        long ttl = REBUILD_TICKS + Math.floorMod(start.hashCode(), REBUILD_JITTER);
        return new PowerCableNetwork(members, sinks, sources, now + ttl);
    }

    // ---------------------------------------------------------------- 吞吐

    private void syncTick(ServerLevel level) {
        long now = level.getGameTime();
        if (now != counterTick) {
            counterTick = now;
            inThisTick = 0;
            outThisTick = 0;
        }
    }

    /** 外部往线里送电：直接转给网络另一头的设备 */
    public int receive(ServerLevel level, int maxReceive, boolean simulate) {
        if (maxReceive <= 0) {
            return 0;
        }
        syncTick(level);
        int budget = MAX_THROUGHPUT - (simulate ? 0 : inThisTick);
        int limit = Math.min(maxReceive, Math.max(0, budget));
        int moved = 0;
        for (Endpoint endpoint : sinks) {
            if (moved >= limit) {
                break;
            }
            IEnergyStorage cap = handler(level, endpoint);
            if (cap == null || !cap.canReceive()) {
                continue;
            }
            moved += cap.receiveEnergy(limit - moved, simulate);
        }
        if (!simulate) {
            inThisTick += moved;
        }
        return moved;
    }

    /** 外部从线里取电：从网络另一头的设备抽 */
    public int extract(ServerLevel level, int maxExtract, boolean simulate) {
        if (maxExtract <= 0) {
            return 0;
        }
        syncTick(level);
        int budget = MAX_THROUGHPUT - (simulate ? 0 : outThisTick);
        int limit = Math.min(maxExtract, Math.max(0, budget));
        int moved = 0;
        for (Endpoint endpoint : sources) {
            if (moved >= limit) {
                break;
            }
            IEnergyStorage cap = handler(level, endpoint);
            if (cap == null || !cap.canExtract()) {
                continue;
            }
            moved += cap.extractEnergy(limit - moved, simulate);
        }
        if (!simulate) {
            outThisTick += moved;
        }
        return moved;
    }

    /** 现查能力；区块被卸载或设备被拆掉时返回 null（不是缓存失效问题，是事实变了） */
    private static IEnergyStorage handler(ServerLevel level, Endpoint endpoint) {
        if (!level.isLoaded(endpoint.pos())) {
            return null;
        }
        return level.getCapability(Capabilities.EnergyStorage.BLOCK, endpoint.pos(), null, null,
                endpoint.side());
    }

    public boolean canReceive() {
        return !sinks.isEmpty();
    }

    public boolean canExtract() {
        return !sources.isEmpty();
    }
}

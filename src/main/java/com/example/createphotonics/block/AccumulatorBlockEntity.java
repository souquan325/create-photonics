package com.example.createphotonics.block;

import com.example.createphotonics.PhotonicsConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 电瓶的方块实体：每个方块内可放 1 或 2 节电瓶（每节 1 M FE），相邻同种方块组成最多 16 块的阵列。
 *
 * <h2>两层"数量"</h2>
 * <ul>
 *   <li><b>节数</b>（{@code batteries} 方块状态，1 或 2）：决定这个方块自己的容量与质量</li>
 *   <li><b>阵列</b>：六个方向相邻的同种方块连成一片，最多 {@link #MAX_ARRAY} 块
 *       （= 32 节）。容量与电量按<b>整片</b>累加，任何一块看到的读数都一样</li>
 * </ul>
 *
 * <h2>电量为什么存在每一块自己身上</h2>
 * 与 5 号电池同一套理由：需求要求"拆掉一节带走它的电、不能丢电"。
 * 若把电量集中在某一"主控"块，拆非主控块就拿不到电，把整池塞给它又会被单节容量截断。
 *
 * <p>所以每块各存一份，对外仍是一整片：
 * 容量 = Σ(块节数 × 1 M)，电量 = Σ 各块电量，输入输出走同一个 {@link IEnergyStorage}，
 * 每次落地按<b>节数</b>比例重新分配（{@link #redistribute}）。于是每节的电量恒等，
 * 拆任意一节带走的份额都一样，且 ≤1 M 能原样放回。
 *
 * <h2>阵列分组</h2>
 * 从整片的最小坐标出发做"按坐标排序的 BFS"，得到确定的遍历序，再按 {@link #MAX_ARRAY} 切段。
 * 用优先队列而不是普通队列，是为了让分组序列稳定且空间上连贯 ——
 * 否则同一片区域从不同方块查询会得到不同的组，容量读数就会打架。
 */
public class AccumulatorBlockEntity extends BlockEntity {

    /** 单节容量：1 M FE */
    public static final int CELL_CAPACITY = 1_000_000;
    /** 一片阵列最多几块方块（= 32 节） */
    public static final int MAX_ARRAY = 16;
    /**
     * 扫描整片区域的上限（块）。
     *
     * <p>阵列上限是 16，理论上只需扫到第 16 块就够；但为了"第 17 块能算出自己属于下一组"，
     * 需要知道整片的遍历序，所以留 4 组（64 块）的预算。超过 64 块的连通区域，
     * 超出的部分会退回"自成一节"，只影响那种极端形状。
     */
    private static final int MAX_SCAN = 64;

    /** 本块的总电量（0 .. 节数 × 1 M） */
    private int energy;

    /** 阵列成员缓存；null = 需重算。失效点 {@link #invalidateBank()} */
    private List<BlockPos> cachedBank;

    /** 红石信号上限（原版固定 15） */
    public static final int MAX_SIGNAL = 15;
    /** 尚未读过信号；首次 tick 补读一次 */
    private static final int SIGNAL_UNKNOWN = -1;
    /** 低频兜底重读周期（tick） */
    private static final int REDSTONE_RECHECK_TICKS = 20;

    /**
     * 相邻最强红石信号（0..{@link #MAX_SIGNAL}；{@link #SIGNAL_UNKNOWN} = 还没读）。
     *
     * <p>只在 {@code neighborChanged} 与低频兜底时刷新，<b>不逐 tick 扫描</b>；
     * 与 {@code BladeBatteryFrameBlockEntity} / {@code AbstractMotorBlockEntity} 同一套约定。
     * 信号是外部输入，不落盘。
     */
    private int redstoneSignal = SIGNAL_UNKNOWN;
    private int redstoneTicker;

    // ---- 相邻储能能力缓存（0.6.4）：每 tick 只做 6 次缓存比对，不再每 tick 查能力
    private static final int SINK_RECHECK_TICKS = 200;
    private final IEnergyStorage[] sinkCache = new IEnergyStorage[6];
    private final BlockPos[] sinkPos = new BlockPos[6];
    private final long[] sinkTick = new long[6];
    private final boolean[] sinkKnown = new boolean[6];

    public AccumulatorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.ACCUMULATOR_BE.get(), pos, state);
    }

    // ---------------------------------------------------------------- 节数

    /** 本块里有几节电瓶（1 或 2） */
    public int batteries() {
        return getBlockState().getValue(AccumulatorBlock.BATTERIES);
    }

    public int blockCapacity() {
        return batteries() * CELL_CAPACITY;
    }

    /** 本块自己那份电量 —— 拆走一节时按节数均分 */
    public int getOwnEnergy() {
        return energy;
    }

    /** 一节分摊到的电量（向下取整）；拆一节带走它、剩下的留在块里 */
    public int energyPerBattery() {
        return energy / Math.max(1, batteries());
    }

    /** 并入一节电瓶带来的电量（放置 / 堆叠时用），按当前容量夹取 */
    public void addEnergy(int amount) {
        if (amount > 0) {
            setEnergy(energy + amount);
        }
    }

    /** 拆走一节后剩下的电量 */
    public void removeOneBatteryShare() {
        int share = energyPerBattery();
        setEnergy(energy - share);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        // 注意：这里**不能**用 blockCapacity() 夹取。
        // 读档时方块状态不一定已经就位（容器物品落地、命令 setblock、区块重载的时序都不同），
        // 一旦那时读到的是默认的 1 节，2 节的存档就会被截成 1 M —— 表现就是"重新加载后电量掉了"。
        // 所以这里只按全局上限（2 节）夹，等状态确定后再由 setBlockState() 收敛。
        energy = clamp(tag.getInt("Energy"), MAX_CAPACITY);
    }

    @Override
    public void setBlockState(BlockState state) {
        super.setBlockState(state);
        // 状态落定（节数从 2 变 1、或读档后状态就位）时才按真实容量收敛一次。
        if (energy > blockCapacity()) {
            energy = blockCapacity();
            setChanged();
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Energy", energy);
    }

    /** 全局上限：2 节（不考虑方块状态，读档时用） */
    public static final int MAX_CAPACITY = CELL_CAPACITY * 2;

    private static int clamp(int value, int max) {
        return value < 0 ? 0 : Math.min(value, max);
    }

    private void setEnergy(int value) {
        int clamped = clamp(value, blockCapacity());
        if (clamped != energy) {
            energy = clamped;
            setChanged();
        }
    }

    // ---------------------------------------------------------------- 阵列

    /** 清空阵列缓存（邻居变化 / 节数变化时调用） */
    public void invalidateBank() {
        cachedBank = null;
        // 邻居变了 → 六面储能能力缓存一并作废（与红石、阵列缓存同一个失效点）
        Arrays.fill(sinkKnown, false);
    }

    public List<BlockPos> bank() {
        if (cachedBank != null) {
            return cachedBank;
        }
        Level level = getLevel();
        if (level == null) {
            cachedBank = List.of(worldPosition.immutable());
            return cachedBank;
        }
        cachedBank = scanBank(level, worldPosition);
        return cachedBank;
    }

    public int bankCapacity() {
        Level level = getLevel();
        if (level == null) {
            return blockCapacity();
        }
        int total = 0;
        for (BlockPos p : bank()) {
            total += beAt(level, p) == null ? 0 : beAt(level, p).batteries() * CELL_CAPACITY;
        }
        return total;
    }

    public int bankEnergy() {
        Level level = getLevel();
        if (level == null) {
            return energy;
        }
        int total = 0;
        for (BlockPos p : bank()) {
            AccumulatorBlockEntity be = beAt(level, p);
            if (be != null) {
                total += be.energy;
            }
        }
        return total;
    }

    /** 加入阵列后把总量均分（放置 / 节数变化时调用） */
    public void balance() {
        Level level = getLevel();
        if (level == null || level.isClientSide()) {
            return;
        }
        List<BlockPos> bank = bank();
        if (bank.size() > 1) {
            redistribute(level, bank, bankEnergy());
        }
    }

    // ---------------------------------------------------------------- 分组

    private static List<BlockPos> scanBank(Level level, BlockPos pos) {
        List<BlockPos> order = regionOrder(level, pos);
        int index = order.indexOf(pos);
        if (index < 0) {
            return List.of(pos.immutable());
        }
        int from = (index / MAX_ARRAY) * MAX_ARRAY;
        int to = Math.min(from + MAX_ARRAY, order.size());
        return List.copyOf(order.subList(from, to));
    }

    /**
     * 整片连通区域的确定遍历序：先找到最小坐标，再从这里做"按坐标排序"的 BFS。
     *
     * <p>两步都是必要的：起点必须与查询点无关（否则不同方块算出不同序），
     * 排序队列则让同组的 16 块在空间上连贯，而不是散落一片。
     */
    private static List<BlockPos> regionOrder(Level level, BlockPos seed) {
        // 第一遍：普通 BFS 求出整片（含最小坐标）
        Set<BlockPos> region = new HashSet<>();
        List<BlockPos> frontier = new ArrayList<>();
        frontier.add(seed.immutable());
        BlockPos min = seed;
        while (!frontier.isEmpty() && region.size() < MAX_SCAN) {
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
                    if (!region.contains(n) && isSameBlock(level, n)) {
                        next.add(n.immutable());
                    }
                }
            }
            frontier = next;
        }

        // 第二遍：从最小坐标出发，用优先队列按坐标序展开
        List<BlockPos> order = new ArrayList<>(region.size());
        PriorityQueue<BlockPos> queue = new PriorityQueue<>(AccumulatorBlockEntity::comparePos);
        Set<BlockPos> seen = new HashSet<>();
        queue.add(min.immutable());
        while (!queue.isEmpty() && order.size() < MAX_SCAN) {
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

    private static int comparePos(BlockPos a, BlockPos b) {
        if (a.getX() != b.getX()) {
            return Integer.compare(a.getX(), b.getX());
        }
        if (a.getY() != b.getY()) {
            return Integer.compare(a.getY(), b.getY());
        }
        return Integer.compare(a.getZ(), b.getZ());
    }

    private static boolean isSameBlock(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return false;   // 与 scan 同一守卫：未加载区块上 getBlockState 会同步拉区块
        }
        return level.getBlockState(pos).getBlock() instanceof AccumulatorBlock;
    }

    private static AccumulatorBlockEntity beAt(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return null;
        }
        return level.getBlockEntity(pos) instanceof AccumulatorBlockEntity be ? be : null;
    }

    /**
     * 按节数比例把总量重新分配（最大余数法，保证总量不丢）。
     *
     * <p>每块的目标 = 累计节数占比 × 总量，减去已分配量。
     * 这样"每节分到的电"在整片内恒等（相差不超过 1 FE），
     * 拆任意一节带走的份额也就一致。
     */
    private static void redistribute(Level level, List<BlockPos> bank, int total) {
        int totalCells = 0;
        for (BlockPos p : bank) {
            AccumulatorBlockEntity be = beAt(level, p);
            totalCells += be == null ? 0 : be.batteries();
        }
        if (totalCells <= 0) {
            return;
        }
        int cellsSoFar = 0;
        int assigned = 0;
        for (BlockPos p : bank) {
            AccumulatorBlockEntity be = beAt(level, p);
            if (be == null) {
                continue;
            }
            cellsSoFar += be.batteries();
            int target = (int) ((long) total * cellsSoFar / totalCells);
            int value = Math.max(0, Math.min(be.blockCapacity(), target - assigned));
            be.setEnergy(value);
            assigned += value;
        }
    }

    // ---------------------------------------------------------------- 红石受控输出

    /** 当前生效的信号强度（未读时按 0 对外）。 */
    public int redstoneSignal() {
        return Math.max(0, redstoneSignal);
    }

    /**
     * 重读相邻最强红石信号。
     *
     * <p>只在 {@code neighborChanged} 与首次 tick 调用 —— <b>绝不逐 tick 扫描</b>。
     * 信号是外部输入，不落盘。
     */
    public void refreshRedstone() {
        if (level == null || level.isClientSide) {
            return;
        }
        int best = level.getBestNeighborSignal(worldPosition);
        redstoneSignal = best <= 0 ? 0 : Math.min(MAX_SIGNAL, best);
    }

    /**
     * 信号强度 → 每 tick 输出上限（FE/t）。
     *
     * <p>线性：0 → 0（完全不主动输出），15 → {@link PhotonicsConfig#ACCUMULATOR_OUTPUT_MAX}。
     * 抽成公开静态是为了能直接断言三档边界（0 / 7 / 15），不必进游戏。
     */
    public static int rateFor(int signal) {
        int s = Math.max(0, Math.min(MAX_SIGNAL, signal));
        return PhotonicsConfig.ACCUMULATOR_OUTPUT_MAX.get() * s / MAX_SIGNAL;
    }

    /**
     * 服务端每 tick：按红石信号向相邻储能方块主动输出。
     *
     * <p>为什么可以每 tick：{@code outputMax} 的语义就是"每 tick 的量"，速率必须按 tick 结算。
     * 这不是轮询 —— 信号 0 时第一行就返回，不查方块、不查能力。
     *
     * <p>编排方式与刀片框架一致：ticker 注册在<b>每一块</b>上，所以只由首块
     * （{@code bank().get(0)}）算一次预算，再让<b>每个成员推自己的六面</b>、共享同一份预算。
     */
    public static void serverTick(Level level, BlockPos pos, BlockState state, AccumulatorBlockEntity be) {
        if (level.isClientSide()) {
            return;
        }
        // 0.6.4：ticker 仍挂在每一块上（getTicker 只能按方块整体挂/不挂），但非首块在**最前面**直接返回：
        // 不读红石、不查阵列、不碰能力。红石由首块统一刷新（20 tick 一次，包含所有成员）。
        List<BlockPos> bank = be.bank();
        if (bank.isEmpty() || !be.worldPosition.equals(bank.get(0))) {
            return;                     // 只由首块编排，避免 N 块各推一次
        }
        // 首块：一趟解析成员 BE（后续红石/能量/推送都复用这份引用，不再重复 getBlockEntity）
        List<AccumulatorBlockEntity> members = new ArrayList<>(bank.size());
        boolean unknownSignal = false;
        for (BlockPos p : bank) {
            AccumulatorBlockEntity member = p.equals(be.worldPosition) ? be : beAt(level, p);
            if (member == null) {
                continue;
            }
            members.add(member);
            if (member.redstoneSignal == SIGNAL_UNKNOWN) {
                unknownSignal = true;
            }
        }
        if (members.isEmpty()) {
            return;
        }
        // 红石：首次补读（dirty 时立即补齐）、之后 20 tick 由首块统一刷全体成员
        if (be.redstoneTicker >= REDSTONE_RECHECK_TICKS) {
            be.redstoneTicker = 0;
            unknownSignal = true;
        } else {
            be.redstoneTicker++;
        }
        if (unknownSignal) {
            for (AccumulatorBlockEntity member : members) {
                member.refreshRedstone();
            }
        }
        int signal = 0;
        int available = 0;
        for (AccumulatorBlockEntity member : members) {
            signal = Math.max(signal, Math.max(0, member.redstoneSignal));
            available += member.energy;
        }
        if (signal <= 0) {
            return;
        }
        int budget = rateFor(signal);
        if (budget <= 0) {
            return;
        }
        for (AccumulatorBlockEntity member : members) {
            if (budget <= 0 || available <= 0) {
                return;
            }
            int moved = member.pushFromOwnFaces(level, Math.min(budget, available));
            budget -= moved;
            available -= moved;
        }
    }

    /**
     * 取某个方向相邻方块的 FE 能力，带缓存（0.6.4，与光伏同款）：
     * 命中缓存时只比较 tick + 校验区块加载；查不到/不能收电的结果也缓存。
     * 邻居变化由方块 {@code neighborChanged} → {@link #invalidateBank()} 立即作废。
     */
    private IEnergyStorage cachedSink(Level level, Direction d) {
        int i = d.ordinal();
        long now = level.getGameTime();
        BlockPos cached = sinkPos[i];
        if (sinkKnown[i] && now - sinkTick[i] < SINK_RECHECK_TICKS) {
            IEnergyStorage storage = sinkCache[i];
            return storage != null && !level.isLoaded(cached) ? null : storage;
        }
        BlockPos n = worldPosition.relative(d);
        sinkPos[i] = n.immutable();
        sinkKnown[i] = true;
        sinkTick[i] = now;
        IEnergyStorage found = null;
        if (level.isLoaded(n)) {
            BlockState neighbour = level.getBlockState(n);
            if (!neighbour.is(ModBlocks.POWER_CABLE.get())
                    && !neighbour.is(ModBlocks.ACCUMULATOR.get())) {
                IEnergyStorage sink = level.getCapability(
                        Capabilities.EnergyStorage.BLOCK, n, d.getOpposite());
                if (sink != null && sink.canReceive()) {
                    found = sink;
                }
            }
        }
        sinkCache[i] = found;
        return found;
    }

    /** 整片阵列的最强红石信号（成员各自的缓存值取最大）。 */
    private int arrayRedstoneSignal(List<BlockPos> bank) {
        int max = Math.max(0, redstoneSignal);
        Level level = getLevel();
        if (level == null) {
            return max;
        }
        for (BlockPos p : bank) {
            if (p.equals(worldPosition)) {
                continue;
            }
            AccumulatorBlockEntity other = beAt(level, p);
            if (other != null) {
                max = Math.max(max, Math.max(0, other.redstoneSignal));
            }
        }
        return max;
    }

    /**
     * 从<b>本块自己的六个面</b>向外推，最多 {@code allowance} FE，返回实际搬走的量。
     *
     * <p>由首块在每个成员上各调一次并共享预算 —— 于是"贴在任何一块旁边的储能都能收到"
     * 与"整片总量不超过上限"同时成立。
     *
     * <p><b>跳过电缆</b>：电缆自身不存电，它的 {@code receive} 会原样转给下游；
     * 这里再推一遍就与"下游自己来抽"形成两条路径，同一份电会被统计两次。
     *
     * <p><b>跳过同类电瓶</b>：6 邻相邻的同种方块与本块同属一个阵列，推给它等于推给自己。
     */
    private int pushFromOwnFaces(Level level, int allowance) {
        int left = allowance;
        int movedTotal = 0;
        for (Direction d : Direction.values()) {
            if (left <= 0) {
                break;
            }
            IEnergyStorage sink = cachedSink(level, d);
            if (sink == null) {
                continue;
            }
            int room = sink.receiveEnergy(left, true);
            if (room <= 0) {
                continue;
            }
            int accepted = sink.receiveEnergy(room, false);
            if (accepted <= 0) {
                continue;
            }
            int moved = storage.extractEnergy(accepted, false);
            left -= moved;
            movedTotal += moved;
        }
        return movedTotal;
    }

    // ---------------------------------------------------------------- 对外能量接口

    private final IEnergyStorage storage = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            if (maxReceive <= 0) {
                return 0;
            }
            Level level = getLevel();
            if (level == null || level.isClientSide()) {
                return 0;
            }
            List<BlockPos> bank = bank();
            int capacity = bankCapacity();
            int total = bankEnergy();
            int accepted = Math.min(maxReceive, capacity - total);
            if (accepted > 0 && !simulate) {
                redistribute(level, bank, total + accepted);
            }
            return Math.max(0, accepted);
        }

        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            if (maxExtract <= 0) {
                return 0;
            }
            Level level = getLevel();
            if (level == null || level.isClientSide()) {
                return 0;
            }
            List<BlockPos> bank = bank();
            int total = bankEnergy();
            int taken = Math.min(maxExtract, total);
            if (taken > 0 && !simulate) {
                redistribute(level, bank, total - taken);
            }
            return Math.max(0, taken);
        }

        @Override
        public int getEnergyStored() {
            return bankEnergy();
        }

        @Override
        public int getMaxEnergyStored() {
            return bankCapacity();
        }

        @Override
        public boolean canExtract() {
            return true;
        }

        @Override
        public boolean canReceive() {
            return true;
        }
    };

    public IEnergyStorage getEnergyStorage() {
        return storage;
    }
}

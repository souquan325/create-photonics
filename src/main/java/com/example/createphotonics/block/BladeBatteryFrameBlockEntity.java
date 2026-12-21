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
import java.util.List;

/**
 * 刀片电池簇框架的方块实体：最多 8 片刀片电池模组，相邻同种框架组成最多 16 块的阵列。
 *
 * <h2>池化（与电瓶同一套语义）</h2>
 * 8 片不是 8 个独立电池，而是<b>一片池子</b>：容量 {@code modules × 1 M}，
 * 对外只有一个 {@link IEnergyStorage}。所以"某一片的电量"只能理解成
 * <b>平均值</b> {@code energy / modules} —— 机械臂的 5% 判据用的就是这个量，
 * 详见 {@code docs/刀片电池簇-机械臂交互方案.md} §2。
 *
 * <h2>取出时为什么要连余数一起拿</h2>
 * 取走 {@code avg} 之后剩余平均会变成 {@code avg + r/(n−1)}，{@code r = n−1} 时会高出 1，
 * 于是机械臂收一片就卡住。改成
 * <pre>take = total − (n−1)·(total/n)</pre>
 * 剩余恰好是 {@code (n−1)·avg}，平均保持不变，才能一口气把 8 片全部收走。
 */
public class BladeBatteryFrameBlockEntity extends BlockEntity {

    /** 单片容量：1 M FE */
    public static final int MODULE_CAPACITY = 1_000_000;
    /** 一个框架最多 8 片 */
    public static final int MAX_MODULES = 8;
    /** 一片阵列最多几块框架（用户指定 16） */
    public static final int MAX_ARRAY = 16;
    /** 扫描上限：留两组的余量，让第 17 块能算出自己属于下一组 */
    private static final int MAX_SCAN = 32;

    /** 红石信号上限（原版固定 15） */
    public static final int MAX_SIGNAL = 15;

    /** 尚未读过信号；首次 tick 时补读一次 */
    private static final int SIGNAL_UNKNOWN = -1;

    private int energy;
    private List<BlockPos> cachedBank;

    /**
     * 相邻最强红石信号（0..{@link #MAX_SIGNAL}；{@link #SIGNAL_UNKNOWN} = 还没读）。
     *
     * <p><b>只在 {@code neighborChanged} 与首次 tick 刷新，绝不逐 tick 扫描</b> ——
     * 与 {@code AbstractMotorBlockEntity} 同一套约定：信号是"邻居变了才重算"的缓存值。
     * 它是外部输入，不落盘。
     */
    private int redstoneSignal = SIGNAL_UNKNOWN;

    /** 低频兜底重读信号的计数（见 {@link #serverTick}） */
    private static final int REDSTONE_RECHECK_TICKS = 20;

    private int redstoneTicker;

    // ---- 相邻储能能力缓存（0.6.4）：每 tick 只做 6 次缓存比对，不再每 tick 查能力
    private static final int SINK_RECHECK_TICKS = 200;
    private final IEnergyStorage[] sinkCache = new IEnergyStorage[6];
    private final BlockPos[] sinkPos = new BlockPos[6];
    private final long[] sinkTick = new long[6];
    private final boolean[] sinkKnown = new boolean[6];

    public BladeBatteryFrameBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.BLADE_BATTERY_FRAME_BE.get(), pos, state);
    }

    // ---------------------------------------------------------------- 片数 / 容量

    public int modules() {
        return getBlockState().getValue(BladeBatteryFrameBlock.MODULES);
    }

    /** 本块容量（0 .. 8 M） */
    public int blockCapacity() {
        return modules() * MODULE_CAPACITY;
    }

    public int energy() {
        return energy;
    }

    public void setEnergy(int value) {
        int clamped = Math.max(0, Math.min(blockCapacity(), value));
        if (clamped != energy) {
            energy = clamped;
            setChanged();
        }
    }

    /** 平均每片电量（向下取整）；机械臂的 5% 判据用的就是它 */
    public int energyPerModule() {
        int n = modules();
        return n == 0 ? 0 : energy / n;
    }

    // ---------------------------------------------------------------- 装入 / 取出

    /**
     * 装一片进来。调用方负责先判 {@link #canInsert()}。
     *
     * @return 是否装上了
     */
    public boolean insertModule(int incomingEnergy) {
        if (!canInsert()) {
            return false;
        }
        BlockState state = getBlockState();
        int next = modules() + 1;
        int newTotal = Math.min((int) Math.min(Integer.MAX_VALUE - 1L,
                (long) energy + Math.max(0, incomingEnergy)), next * MODULE_CAPACITY);
        level.setBlockAndUpdate(worldPosition, state.setValue(BladeBatteryFrameBlock.MODULES, next));
        // setBlockAndUpdate 可能替换/重建 BE，重新取一次
        if (level.getBlockEntity(worldPosition) instanceof BladeBatteryFrameBlockEntity be) {
            be.energy = newTotal;
            be.setChanged();
            be.invalidateBank();
        }
        return true;
    }

    public boolean canInsert() {
        return modules() < MAX_MODULES;
    }

    /**
     * 取出一片，返回该片带走的电量（调用方负责判 {@link #canTakeByPlayer()} 或 {@link #armCanTake()}）。
     *
     * <pre>take = total − (n−1)·(total/n)</pre>
     */
    public int extractModuleShare() {
        int n = modules();
        if (n <= 0) {
            return 0;
        }
        int avg = energy / n;
        int take = energy - (n - 1) * avg;
        BlockState state = getBlockState();
        level.setBlockAndUpdate(worldPosition, state.setValue(BladeBatteryFrameBlock.MODULES, n - 1));
        if (level.getBlockEntity(worldPosition) instanceof BladeBatteryFrameBlockEntity be) {
            be.energy = Math.max(0, energy - take);
            be.setChanged();
            be.invalidateBank();
        }
        return take;
    }

    /**
     * 玩家潜行取出：**只看有没有片子，不看电量**。
     *
     * <p>5% 那条是机械臂的滞回（{@link #armCanTake()}），不属于玩家 —— 与装入侧
     * {@code BladeBatteryFrameBlock#useItemOn} 里"50% 只属于机械臂"是同一条口径。
     *
     * <p>之前玩家路径直接复用了 {@code canExtract()}（即 {@link #armCanTake()} 的判定），
     * 表现就是"装满电池的框架怎么潜行右键都没反应"，而且因为返回
     * {@code PASS_TO_DEFAULT_BLOCK_INTERACTION}，手里拿着模组时还会在框架旁边放一个方块。
     */
    public boolean canTakeByPlayer() {
        return modules() > 0;
    }

    /**
     * 机械臂取出：平均每片 ≤ 5% 才给（{@code take = total − (n−1)·(total/n)}）。
     *
     * <p>与 {@code BladeFrameArmPoint#isItemValid} 的 ">50% 才收" 组成滞回，
     * 否则手臂会把刚夹进去的模组原样夹出来，来回抖。**这条只管机械臂。**
     */
    public boolean armCanTake() {
        return modules() > 0 && energyPerModule() <= BladeBatteryFrameBlock.TAKE_BELOW;
    }

    // ---------------------------------------------------------------- 阵列

    public List<BlockPos> bank() {
        if (cachedBank == null) {
            cachedBank = BatteryArrayScan.bank(level, worldPosition,
                    s -> s.is(ModBlocks.BLADE_BATTERY_FRAME.get()), MAX_ARRAY, MAX_SCAN);
        }
        return cachedBank;
    }

    public void invalidateBank() {
        cachedBank = null;
        // 邻居变了 → 六面储能能力缓存一并作废
        Arrays.fill(sinkKnown, false);
    }

    /** 整片阵列视图：容量与电量累加，任何一块看到的都一样 */
    private final IEnergyStorage arrayStorage = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int max, boolean simulate) {
            Totals totals = arrayTotals();
            int room = Math.max(0, totals.capacity() - totals.energy());
            int got = Math.max(0, Math.min(room, max));
            if (got > 0 && !simulate) {
                distribute(got, false);
            }
            return got;
        }

        @Override
        public int extractEnergy(int max, boolean simulate) {
            int got = Math.max(0, Math.min(arrayTotals().energy(), max));
            if (got > 0 && !simulate) {
                distribute(got, true);
            }
            return got;
        }

        @Override
        public int getEnergyStored() {
            return arrayEnergy();
        }

        @Override
        public int getMaxEnergyStored() {
            return arrayCapacity();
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
        return arrayStorage;
    }

    /** 整片阵列的（容量, 电量）。 */
    private record Totals(int capacity, int energy) {
    }

    /**
     * 一次遍历同时拿到容量与电量。
     *
     * <p>原先 {@code arrayCapacity()} 与 {@code arrayEnergy()} 各扫一遍，而
     * {@code receiveEnergy} 又把两者都调一次 → 每次能量操作要跑 3 遍全成员。
     * 合并成一次之后是 1 遍（{@code distribute} 另算，它必须写回）。
     *
     * <p><b>未加载的成员按 0 计，不猜、也不拉区块。</b>
     * {@code Level#getBlockEntity} 在未加载区块上会同步加载区块 ——
     * 这是本仓「卡在 Saving worlds」的死锁成因（{@code BatteryBlockEntity#sum}
     * 与 {@code AccumulatorBlockEntity#beAt} 都守着这一条，这里原先漏了）。
     */
    private Totals arrayTotals() {
        long cap = 0L;
        long energySum = 0L;
        for (BlockPos p : bank()) {
            BladeBatteryFrameBlockEntity be = beAt(p);
            if (be == null) {
                continue;
            }
            cap += be.blockCapacity();
            energySum += be.energy;
        }
        return new Totals(
                (int) Math.min(Integer.MAX_VALUE, cap),
                (int) Math.min(Integer.MAX_VALUE, energySum));
    }

    /** 取成员方块实体；未加载即视为"不可访问"，返回 null。 */
    private BladeBatteryFrameBlockEntity beAt(BlockPos p) {
        if (level == null || !level.isLoaded(p)) {
            return null;
        }
        return level.getBlockEntity(p) instanceof BladeBatteryFrameBlockEntity be ? be : null;
    }

    public int arrayEnergy() {
        return arrayTotals().energy();
    }

    public int arrayCapacity() {
        return arrayTotals().capacity();
    }

    /**
     * 把 {@code amount} 摊到整片阵列上：充就按剩余空间贪心，放就按现有电量贪心。
     * 贪心而不是按比例，是因为按比例要处理除不尽的余数，而这里每块容量相同、
     * 摊得略不均匀对玩家完全不可见。
     */
    private void distribute(int amount, boolean draining) {
        int left = amount;
        for (BlockPos p : bank()) {
            if (left <= 0) {
                break;
            }
            BladeBatteryFrameBlockEntity be = beAt(p);
            if (be == null) {
                continue;
            }
            int room = draining ? be.energy : be.blockCapacity() - be.energy;
            int move = Math.min(room, left);
            if (move > 0) {
                be.setEnergy(draining ? be.energy - move : be.energy + move);
                left -= move;
            }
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
     * <p>只在 {@code neighborChanged} 与首次 tick 调用 —— <b>绝不逐 tick 扫描</b>，
     * 与 {@code AbstractMotorBlockEntity#refreshRedstone} 同一套约定。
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
     * <p>线性：0 → 0（完全不主动输出），15 → {@link PhotonicsConfig#BLADE_OUTPUT_MAX}。
     * 抽成公开静态方法是为了能直接断言三档边界（0 / 7 / 15），不必进游戏。
     */
    public static int rateFor(int signal) {
        int s = Math.max(0, Math.min(MAX_SIGNAL, signal));
        return PhotonicsConfig.BLADE_OUTPUT_MAX.get() * s / MAX_SIGNAL;
    }

    /**
     * 服务端每 tick：按红石信号向相邻储能方块主动输出。
     *
     * <p>为什么这里可以有每 tick 逻辑：{@code 9600 FE/t} 的语义就是"每 tick 的量"，
     * 输出速率本身必须按 tick 结算。这不是轮询 —— 信号 0 时第一行就返回，
     * 既不查方块也不查能力。
     */
    public static void serverTick(Level level, BlockPos pos, BlockState state, BladeBatteryFrameBlockEntity be) {
        if (level.isClientSide()) {
            return;
        }
        // 0.6.4：ticker 仍挂在每一块上（getTicker 只能按方块整体挂/不挂），但非首块在**最前面**直接返回：
        // 不读红石、不查阵列、不碰能力。红石由首块统一刷新（20 tick 一次，包含所有成员）。
        List<BlockPos> bank = be.bank();
        if (bank.isEmpty() || !be.worldPosition.equals(bank.get(0))) {
            return;
        }
        // 首块：一趟解析成员 BE（后续红石/能量/推送都复用这份引用，不再重复 getBlockEntity）
        List<BladeBatteryFrameBlockEntity> members = new ArrayList<>(bank.size());
        boolean unknownSignal = false;
        for (BlockPos p : bank) {
            BladeBatteryFrameBlockEntity member = p.equals(be.worldPosition) ? be : be.beAt(p);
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
        if (be.redstoneTicker >= REDSTONE_RECHECK_TICKS) {
            be.redstoneTicker = 0;
            unknownSignal = true;
        } else {
            be.redstoneTicker++;
        }
        if (unknownSignal) {
            for (BladeBatteryFrameBlockEntity member : members) {
                member.refreshRedstone();
            }
        }
        int signal = 0;
        int available = 0;
        for (BladeBatteryFrameBlockEntity member : members) {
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
        for (BladeBatteryFrameBlockEntity member : members) {
            if (budget <= 0 || available <= 0) {
                return;
            }
            int moved = member.pushFromOwnFaces(level, Math.min(budget, available));
            budget -= moved;
            available -= moved;
        }
    }

    /**
     * 取某个方向相邻方块的 FE 能力，带缓存（0.6.4，与光伏/电瓶同款）：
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
                    && !neighbour.is(ModBlocks.BLADE_BATTERY_FRAME.get())) {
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
        for (BlockPos p : bank) {
            if (p.equals(worldPosition)) {
                continue;
            }
            BladeBatteryFrameBlockEntity other = beAt(p);
            if (other != null) {
                max = Math.max(max, Math.max(0, other.redstoneSignal));
            }
        }
        return max;
    }

    /**
     * 把最多 {@code budget} FE 分摊给六个相邻储能方块，预算跨面递减（一圈总和不超过 budget）。
     *
     * <p>电从<b>整片阵列池</b>扣：{@code arrayStorage.extractEnergy} 会跨 16 块框架摊派，
     * 所以不必关心电量具体存在哪一块。
     *
     * <p><b>跳过电缆</b>：电缆自身不存电，它的 {@code receive} 会把电原样转给下游设备。
     * 这里再往电缆推，就与"下游自己来抽"形成两条路径，同一份电会被统计两次。
     *
     * <p><b>跳过同类框架</b>：6 邻相邻的框架与本块同属一个阵列，推给它等于推给自己。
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
            // 一次模拟拿上限：避免"先问 room 再传 amount"两次进入对方实现
            int room = sink.receiveEnergy(left, true);
            if (room <= 0) {
                continue;
            }
            int accepted = sink.receiveEnergy(room, false);
            if (accepted <= 0) {
                continue;
            }
            // allowance 已按 min(budget, available) 夹过，且本 tick 只有这里在扣池子，
            // 所以 accepted ≤ 池内可用量恒成立，取出量与接受量一致
            int moved = arrayStorage.extractEnergy(accepted, false);
            left -= moved;
            movedTotal += moved;
        }
        return movedTotal;
    }

    // ---------------------------------------------------------------- 存档

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Energy", energy);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        // 只按全局上限（8 M）夹，不按方块状态 —— 读档时状态未必就位（电瓶踩过这个坑）
        energy = Math.max(0, Math.min(MAX_MODULES * MODULE_CAPACITY, tag.getInt("Energy")));
    }

    @Override
    public void setBlockState(BlockState state) {
        super.setBlockState(state);
        int cap = state.getValue(BladeBatteryFrameBlock.MODULES) * MODULE_CAPACITY;
        if (energy > cap) {
            energy = cap;      // 片数变少时收敛一次
            setChanged();
        }
    }

    /** 供方块侧在邻居变化时调用 */
    public void onNeighborChanged() {
        invalidateBank();
    }

    public static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}

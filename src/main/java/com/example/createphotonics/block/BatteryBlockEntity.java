package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 5 号电池的方块实体：单节 2 M FE，同轴相连最多 {@link #MAX_LENGTH} 节构成一个电池组。
 *
 * <h2>为什么电量存在每一节自己身上，而不是放在"主控"里</h2>
 * 需求有两条：① 连成整体后容量与电量按整体累加、统一管理；② 挖掉任意一节，
 * 掉落物要保留<b>该方块内</b>存储的电能。
 *
 * <p>如果电量集中存在某一节（像光伏板的能量池那样），挖掉非主控那一节就拿不到电，
 * 只能把整池塞给掉落物 —— 而掉落物是单节电池、容量只有 2 M，塞进去会被截断，反而丢电。
 *
 * <p>所以这里反过来：<b>每节各存一份</b>，对外仍是一个整体 ——
 * <ul>
 *   <li>容量 = 2 M × 节数（整体累加）</li>
 *   <li>已存 = 各节之和（整体累加）</li>
 *   <li>输入/输出走<b>同一个</b> {@link IEnergyStorage}，落地时把总量按节数<b>均分</b>
 *       （{@link #redistribute}），所以任何一节看到的读数都一样、挖掉任何一节拿到的份额也一样
 *       —— 这就是需求里的"统一管理"</li>
 * </ul>
 * 均分让"挖任意一节"天然无损：每节都恰好是总量的 1/n，不需要在主控之间搬电。
 *
 * <h2>分组规则</h2>
 * 同一方块、同一 {@code axis}、连续相邻的一串最多 5 节算一组（{@link #MAX_LENGTH}）。
 * 第 6 节另起一组 —— 这满足"长度超过 5 时不得继续连接"，也让"1×1×5"的上限落在分组而不是连接判定上。
 * 分组从整串的 <b>-axis 端</b>开始按 5 切，所以同一串里无论从哪一节查询，得到的组都一致。
 */
public class BatteryBlockEntity extends BlockEntity {

    /** 单节容量：2 M FE */
    public static final int CELL_CAPACITY = 2_000_000;
    /** 一组最多几节（需求：整体 1×1×5） */
    public static final int MAX_LENGTH = 5;
    /**
     * 分组时最多沿串走多少步。
     *
     * <p>分组要从整串的 -axis 端起算，串越长走得越远。取 64 是因为
     * 超过 64 节的连续电池线已经不现实，而这里又必须有个硬上限防止无界循环。
     * 超限时退化为"以当前节为组起点"，只影响那种极端形状。
     */
    private static final int MAX_WALK = 64;

    /** 本节存储的电能；电池组内每节各存一份，均分后彼此相差不超过 1 FE */
    private int energy;

    /** 分组缓存；null = 需要重算。失效点是 {@link #invalidateBank()} */
    private List<BlockPos> cachedBank;

    public BatteryBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.AA_BATTERY_BE.get(), pos, state);
    }

    // ---------------------------------------------------------------- 电量

    /** 本节自己的电量 —— 就是挖掉时掉落物要带走的那份 */
    public int getOwnEnergy() {
        return energy;
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        // 物品放置时会带 BLOCK_ENTITY_DATA 进来（见 BatteryBlock#getDrops），
        // 所以这里必须读 Energy，否则"挖下来再放回去"会丢电
        energy = Math.max(0, Math.min(CELL_CAPACITY, tag.getInt("Energy")));
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Energy", energy);
    }

    private void setOwnEnergy(int value) {
        int clamped = Math.max(0, Math.min(CELL_CAPACITY, value));
        if (clamped != energy) {
            energy = clamped;
            setChanged();
        }
    }

    // ---------------------------------------------------------------- 分组

    /** 清空分组缓存。邻居变化时由方块调用。 */
    public void invalidateBank() {
        cachedBank = null;
    }

    /** 本节所属电池组的成员坐标（含自身，≤ {@link #MAX_LENGTH} 个） */
    public List<BlockPos> bank() {
        if (cachedBank != null) {
            return cachedBank;
        }
        Level level = getLevel();
        if (level == null) {
            cachedBank = Collections.singletonList(worldPosition.immutable());
            return cachedBank;
        }
        cachedBank = scanBank(level, worldPosition, getBlockState());
        return cachedBank;
    }

    /** 组内总容量 */
    public int bankCapacity() {
        return CELL_CAPACITY * bank().size();
    }

    /** 组内总电量（跨节求和；未加载的节按 0 计） */
    public int bankEnergy() {
        return sum(levelOf(), bank());
    }

    // ---------------------------------------------------------------- 分组算法

    /**
     * 求 {@code pos} 所在的电池组。
     *
     * <p>先走到整串的 -axis 端，再按 {@link #MAX_LENGTH} 从端部切段，
     * 这样"同一串里任意一节查出来的组都一样"，不会因为查询起点不同而漂移。
     */
    private static List<BlockPos> scanBank(Level level, BlockPos pos, BlockState state) {
        Direction.Axis axis = state.getValue(BatteryBlock.AXIS);
        Direction back = Direction.get(Direction.AxisDirection.NEGATIVE, axis);
        Direction forward = back.getOpposite();

        BlockPos start = pos;
        for (int i = 0; i < MAX_WALK && isSameCell(level, start.relative(back), axis); i++) {
            start = start.relative(back);
        }
        int index = start.distManhattan(pos);          // 同一轴上共线，曼哈顿距离即步数
        BlockPos groupStart = start.relative(forward, (index / MAX_LENGTH) * MAX_LENGTH);

        List<BlockPos> out = new ArrayList<>(MAX_LENGTH);
        BlockPos p = groupStart.immutable();
        for (int i = 0; i < MAX_LENGTH; i++) {
            out.add(p);
            if (i == MAX_LENGTH - 1) {
                break;
            }
            BlockPos next = p.relative(forward);
            if (!isSameCell(level, next, axis)) {
                break;
            }
            p = next;
        }
        return List.copyOf(out);
    }

    /** 该位置是否是"同一轴向的同种电池"（含加载守卫） */
    private static boolean isSameCell(Level level, BlockPos pos, Direction.Axis axis) {
        if (!level.isLoaded(pos)) {
            return false;   // 与 scan 同一守卫：未加载区块上 getBlockState 会同步拉区块
        }
        BlockState s = level.getBlockState(pos);
        return s.getBlock() instanceof BatteryBlock && s.getValue(BatteryBlock.AXIS) == axis;
    }

    private Level levelOf() {
        Level level = getLevel();
        if (level == null) {
            throw new IllegalStateException("电池方块实体没有 level");
        }
        return level;
    }

    private static int sum(Level level, List<BlockPos> bank) {
        int total = 0;
        for (BlockPos p : bank) {
            if (level.isLoaded(p) && level.getBlockEntity(p) instanceof BatteryBlockEntity be) {
                total += be.energy;
            }
        }
        return total;
    }

    /**
     * 把组内总电量按节数均分写回（余数从前往后各补 1）。
     *
     * <p>每次输入/输出后都重新均分，于是"任意一节看到的电量"始终是总量的 1/n，
     * 挖掉任意一节带走的份额也就一致 —— 不需要在节之间搬电，也不需要主控。
     */
    private static void redistribute(Level level, List<BlockPos> bank, int total) {
        int n = bank.size();
        if (n == 0) {
            return;
        }
        int per = total / n;
        int remainder = total % n;
        for (int i = 0; i < n; i++) {
            BlockPos p = bank.get(i);
            if (level.isLoaded(p) && level.getBlockEntity(p) instanceof BatteryBlockEntity be) {
                be.setOwnEnergy(per + (i < remainder ? 1 : 0));
            }
        }
    }

    /** 放置后调用：把新加入这一节带的电量并入整体并均分 */
    public void balance() {
        Level level = getLevel();
        if (level == null || level.isClientSide()) {
            return;
        }
        List<BlockPos> bank = bank();
        if (bank.size() > 1) {
            redistribute(level, bank, sum(level, bank));
        }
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
            int capacity = CELL_CAPACITY * bank.size();
            int total = sum(level, bank);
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
            int total = sum(level, bank);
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

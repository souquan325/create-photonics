package com.example.createphotonics.block;

import com.example.createphotonics.item.EnergyTooltip;
import com.simibubi.create.api.connectivity.ConnectivityHandler;
import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.IMultiBlockEntityContainer;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.utility.CreateLang;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * 模块化电机的方块实体（0.6.3）。
 *
 * <h2>数值（用户 2026-12-16 定稿）</h2>
 * <ul>
 *   <li>基础：满速 256 RPM 给 6,144 SU（=24 SU/RPM）；装 1 个动力模块 → +2,048 SU（=8 SU/RPM）→ 8,192 SU；</li>
 *   <li>耗电：0.703125 / 0.9375 FE/RPM/t，下限 3 / 4 FE/t（满速 180 / 240 FE/t；与应力同比例，0.6.4 随应力同步下调）；</li>
 *   <li>缓冲：5,000 FE + 每个容量模块 1,000,000 FE（1 个 = 1 级，2 个 = 2 级）；</li>
 *   <li>升级只影响所在那一台；串联时出力/耗电/缓冲各算各的（总出力 = Σ、总耗电 = Σ、池容量 = Σ）。</li>
 * </ul>
 *
 * <h2>串联（多方块，参考 Create: Diesel Generators 的模块化柴油引擎）</h2>
 * 实现 {@link IMultiBlockEntityContainer}：沿 FACING 轴、宽 1、最长 {@link #MAX_LENGTH} 段。
 * 只有控制器报速度与容量（非控制器 {@code getGeneratedSpeed() = 0}、容量 0），
 * 设置（转速/转向/自由模式）存控制器并广播到整串；红石取整串最强信号；
 * 能量是**整串一个池**（池电量存在控制器，任一段的 FE 接口都注入池）。
 *
 * <h2>为什么不继承 {@code AbstractMotorBlockEntity}</h2>
 * 那边的一堆字段/方法都是 private，且新机器多了转向、升级槽、动态倍率、串联池、掉落组件；
 * 硬继承就得大改基类，会碰 YKK/小电机。这里直接 extends {@code GeneratingKineticBlockEntity}，
 * 只复用 {@code AbstractMotorBlockEntity} 的 3 个 public static 工具（MAX_SPEED / applyRedstone / costFor）。
 */
public class ModularMotorBlockEntity extends GeneratingKineticBlockEntity
        implements IMultiBlockEntityContainer {

    // ---------------------------------------------------------------- 数值（定稿）

    public static final float MAX_SPEED = AbstractMotorBlockEntity.MAX_SPEED;
    /**
     * 每 1 RPM 提供的应力：基础 24 SU/RPM（满速 256 = 6,144 SU）；
     * 动力升级再加 8 SU/RPM（满速 +2,048 SU）→ 满速 8,192 SU。
     * （0.6.4 用户调整：原来基础 8,192、动力 +8,192；现改为 6,144、动力 +2,048）
     */
    public static final float BASE_STRESS_PER_RPM = 24.0F;
    public static final float POWER_STRESS_BONUS_PER_RPM = 8.0F;
    public static final float POWER_STRESS_PER_RPM = BASE_STRESS_PER_RPM + POWER_STRESS_BONUS_PER_RPM;
    /**
     * 每 RPM 每 tick 的耗电：基础 / 动力升级。
     *
     * <p>0.6.4 用户要求"耗电跟应力改变同步"：保持能效（SU/FE）不变 ——
     * 0.9375 / 32 = 0.029296875 FE per SU/RPM →
     * 基础 24 SU/RPM × 0.029296875 = 0.703125（满速 180 FE/t）；
     * 动力 32 SU/RPM × 0.029296875 = 0.9375（满速 240 FE/t）。
     */
    public static final float BASE_FE_PER_RPM_TICK = 0.703125F;
    public static final float POWER_FE_PER_RPM_TICK = 0.9375F;
    /** 在转时的耗电下限：基础 / 动力升级（同比例缩放：原来 4 / 8 ↔ 约 4.27 RPM 门槛，现在 3 / 4 同一门槛） */
    public static final int BASE_MIN_FE_PER_TICK = 3;
    public static final int POWER_MIN_FE_PER_TICK = 4;
    /** 基础缓冲与每个容量模块的加成 */
    public static final int BASE_BUFFER = 5_000;
    public static final int CAPACITY_MODULE_BUFFER = 1_000_000;
    /** 串联上限（与柴油模块化引擎一致） */
    public static final int MAX_LENGTH = 21;
    /** 升级槽：2 个；动力最多 1 个 */
    public static final int MAX_SLOTS = 2;
    /** 读档时用于夹池电量的理论上限：21 × (5,000 + 2×1,000,000) */
    public static final int MAX_POOL = MAX_LENGTH * (BASE_BUFFER + 2 * CAPACITY_MODULE_BUFFER);

    // ---------------------------------------------------------------- 状态（全部存档）

    /** 3 行面板：模式 / 转速 / 转向（转速值存在 ScrollValueBehaviour.value 里） */
    private ModularMotorBehaviour speedBehaviour;
    private boolean freeMode;
    /** +1 = 正转，-1 = 反转 */
    private int direction = 1;
    /** 对外转速（带符号，0 = 停；只有控制器有意义，非控制器为 0） */
    private float currentSpeed;
    /** 能量池（只有控制器有意义；非控制器在 tick 里把携带的电量并给控制器） */
    private int energy;
    /**
     * 上次同步给客户端的池电量 + 节流计数。
     * 池电量每 tick 都在变，但逐 tick sendData 太费；每 10 tick（0.5 s）最多同步一次，
     * 这样护目镜的"电量"行会动，不会让人误以为"不耗电"。
     */
    private int lastSyncedEnergy = Integer.MIN_VALUE;
    private int energySyncCooldown;
    /** 本 tick 通过 receiveEnergy 进来的 FE（自由模式用） */
    private int inflowThisTick;
    /** 输入功率的一阶低通（FE/tick） */
    private float inflowAvg;
    /** 本段自己缓存的最强红石信号：-2 = 未初始化，-1 = 无信号，0..15 */
    private int localSignal = -2;
    /** 整串最强信号（仅控制器算）：-2 = 未初始化 */
    private int chainSignal = -2;
    /** 已安装的升级（槽序：先装的在前；≤2） */
    private final List<ModularMotorUpgrade> upgrades = new ArrayList<>();
    /**
     * 端面（前框 + 斜网）是否显示：串联时只有整串两端的端面显示，内部接头不显示
     * （2026-12-16 用户要求）。由服务端按"沿 FACING 轴相邻的是不是同轴电机"算好后同步。
     */
    private boolean endFacingVisible = true;
    private boolean endOppositeVisible = true;
    /** 邻居变化/放置/旋转后置位，下一次服务端 tick 重算端面显示（不是每 tick 轮询） */
    private boolean endsDirty = true;

    // ---------------------------------------------------------------- 多方块状态

    private BlockPos controller;
    private BlockPos lastKnownPos;
    private int length = 1;
    private boolean updateConnectivity;
    /** 拆除时该段应得的那份电量（给掉落物用）；-1 = 还没算过 */
    private int removalShare = -1;
    /** 拆除分摊只做一次（onRemove / onExplosionHit 都可能调） */
    private boolean removalPrepared;

    // ---------------------------------------------------------------- 0.6.4：整串缓存（不再每 tick BFS）

    /** 控制器：各段耗电系数缓存（与 chainSegments 同序）；null = 需要重建 */
    private float[] chainFeRates;
    private int[] chainMins;
    private float chainFeRateSum;
    /** 控制器：整串池容量缓存；-1 = 需要重建 */
    private int cachedPoolCapacity = -1;
    /** 控制器：转速/信号等字段变了，下一次 tick 推给各段一次（事件触发，不是每 tick 比较） */
    private boolean chainFieldsDirty;
    /** 非控制器：刚成串/刚读档，下一次 tick 从控制器抄一次字段 */
    private boolean needsControllerSync;

    public ModularMotorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.MODULAR_MOTOR_BE.get(), pos, state);
    }

    // ---------------------------------------------------------------- 行为

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        super.addBehaviours(behaviours);
        behaviours.add(speedBehaviour = new ModularMotorBehaviour(
                Component.translatable(langPrefix() + "speed_title"), this));
    }

    @Override
    public void initialize() {
        super.initialize();
        updateGeneratedRotation();
    }

    public String langPrefix() {
        return "create_photonics.modular_motor.";
    }

    /** 客户端每 tick 的附加逻辑：机器音（启动 → 循环）由 {@code ModularMotorSound} 编排 */
    protected void onClientTick() {
        com.example.createphotonics.client.ModularMotorSound.tick(this);
    }

    @Override
    public float getGeneratedSpeed() {
        return isController() ? currentSpeed : 0.0F;
    }

    /**
     * 整串总应力速率 = Σ 各段自己的速率（每台升级独立）。
     * 非控制器返回 0；两种情况下都必须写 {@code lastCapacityProvided}（Create 读档记账用）。
     */
    @Override
    public float calculateAddedStressCapacity() {
        float capacity = 0.0F;
        if (isController()) {
            for (ModularMotorBlockEntity seg : chainSegments()) {
                capacity += seg.stressPerRpm();
            }
        }
        lastCapacityProvided = capacity;
        return capacity;
    }

    // ---------------------------------------------------------------- 单台数值

    public boolean hasPowerModule() {
        return upgrades.contains(ModularMotorUpgrade.POWER);
    }

    public int capacityModules() {
        return countUpgrade(ModularMotorUpgrade.CAPACITY);
    }

    private int countUpgrade(ModularMotorUpgrade upgrade) {
        int count = 0;
        for (ModularMotorUpgrade u : upgrades) {
            if (u == upgrade) {
                count++;
            }
        }
        return count;
    }

    public List<ModularMotorUpgrade> upgrades() {
        return List.copyOf(upgrades);
    }

    public float stressPerRpm() {
        return hasPowerModule() ? POWER_STRESS_PER_RPM : BASE_STRESS_PER_RPM;
    }

    public float fePerRpmTick() {
        return hasPowerModule() ? POWER_FE_PER_RPM_TICK : BASE_FE_PER_RPM_TICK;
    }

    public int minFePerTick() {
        return hasPowerModule() ? POWER_MIN_FE_PER_TICK : BASE_MIN_FE_PER_TICK;
    }

    public int bufferCapacity() {
        return BASE_BUFFER + CAPACITY_MODULE_BUFFER * capacityModules();
    }

    /**
     * 单 tick 计入的输入功率上限（FE/t）：**整串**满速耗电 × 2（照 YKK 的做法，按串累加）。
     *
     * <p>0.6.4 修复：旧值只按控制器的单台速率算（基础 480 / 动力 960），多台串联后
     * 整串满速耗电 = Σ 各段（基础 240 / 动力 480），供给端在一段注电会被这个上限卡死 →
     * 3 台基础（需 720 FE/t）就供不上。现在按整串 Σ 速率折算（3 台基础 = 1440）。
     * 与 YKK/小电机一致：这个值只用于自由模式的"被提供功率"统计，**接收量不再被它截断**
     *（接收只看缓冲剩余空间）。
     */
    public int inflowCap() {
        ensureChainCache();
        return (int) (MAX_SPEED * chainFeRateSum * 2);
    }

    public boolean freeMode() {
        return freeMode;
    }

    public int direction() {
        return direction;
    }

    /** 面板设定的转速（0..256；行为未建好时按满速） */
    public int speedSetting() {
        return speedBehaviour == null ? (int) MAX_SPEED : speedBehaviour.getValue();
    }

    /** 当前实际转速（四舍五入，给面板/护目镜显示） */
    public int displaySpeed() {
        return Math.round(Math.abs(currentSpeed));
    }

    /** 当前转速下本台每 tick 的耗电 */
    public int costPerTick() {
        return AbstractMotorBlockEntity.costFor(displaySpeed(), fePerRpmTick(), minFePerTick());
    }

    // ---------------------------------------------------------------- 升级槽

    public boolean canInstall(ModularMotorUpgrade upgrade) {
        if (upgrade == null) {
            return false;
        }
        if (upgrades.size() >= MAX_SLOTS) {
            return false;
        }
        // 每台最多 1 个动力模块；容量 1+1 = 2 级（占满两槽）
        return upgrade != ModularMotorUpgrade.POWER || !hasPowerModule();
    }

    /** 服务端：装一个升级（不在服务端或规则不允许时返回 false） */
    public boolean tryInstall(ModularMotorUpgrade upgrade) {
        if (level == null || level.isClientSide || !canInstall(upgrade)) {
            return false;
        }
        upgrades.add(upgrade);
        onUpgradesChanged();
        return true;
    }

    /** 服务端：拆掉最后装上的那个升级（没有则返回 null） */
    public ModularMotorUpgrade removeLastUpgrade() {
        if (level == null || level.isClientSide || upgrades.isEmpty()) {
            return null;
        }
        ModularMotorUpgrade removed = upgrades.remove(upgrades.size() - 1);
        onUpgradesChanged();
        return removed;
    }

    private void onUpgradesChanged() {
        ModularMotorBlockEntity ctrl = controllerOrSelf();
        if (ctrl != null) {
            ctrl.invalidateChainCache();   // 耗电系数/池容量缓存与升级有关
            ctrl.clampPool();
            // 容量/耗电变了 → 让动力网重新读容量与转速
            ctrl.reActivateSource = true;
            ctrl.setChanged();
            for (ModularMotorBlockEntity seg : ctrl.chainSegments()) {
                seg.setChanged();
                seg.sendData();
            }
        } else {
            setChanged();
            sendData();
        }
    }

    // ---------------------------------------------------------------- 面板写入（任一段 → 整串）

    /**
     * 写入设置：任一段被点都解析到控制器，然后广播到整串每一段（改一台 = 改全体）。
     * 只在服务端调用。
     */
    private void forEachChain(java.util.function.Consumer<ModularMotorBlockEntity> action) {
        if (level == null || level.isClientSide) {
            return;
        }
        ModularMotorBlockEntity ctrl = controllerOrSelf();
        if (ctrl == null) {
            return;
        }
        List<ModularMotorBlockEntity> segs = ctrl.chainSegments();
        if (segs.isEmpty()) {
            action.accept(ctrl);
            return;
        }
        for (ModularMotorBlockEntity seg : segs) {
            action.accept(seg);
        }
    }

    public void setSpeedValue(int rpm) {
        if (level == null || level.isClientSide) {
            return;
        }
        int clamped = Mth.clamp(rpm, 0, (int) MAX_SPEED);
        forEachChain(seg -> {
            if (seg.speedBehaviour != null) {
                seg.speedBehaviour.setValue(clamped);   // 内部 setChanged + sendData
            }
        });
    }

    public void setFreeMode(boolean free) {
        if (level == null || level.isClientSide) {
            return;
        }
        forEachChain(seg -> {
            if (seg.freeMode != free) {
                seg.freeMode = free;
                seg.inflowAvg = 0.0F;
                seg.inflowThisTick = 0;
                seg.setChanged();
                seg.sendData();
            }
        });
    }

    public void setDirection(int newDirection) {
        if (level == null || level.isClientSide) {
            return;
        }
        int d = newDirection < 0 ? -1 : 1;
        forEachChain(seg -> {
            if (seg.direction != d) {
                seg.direction = d;
                seg.setChanged();
                seg.sendData();
            }
        });
    }

    // ---------------------------------------------------------------- 红石

    /** 重新读取本段 6 面的最强模拟信号。只在邻居变化时（方块 neighborChanged）调用。 */
    public void refreshRedstone() {
        if (level == null || level.isClientSide) {
            return;
        }
        int best = 0;
        boolean any = false;
        for (Direction d : Direction.values()) {
            int s = level.getSignal(worldPosition.relative(d), d);
            if (s > 0) {
                any = true;
                if (s > best) {
                    best = s;
                }
            }
        }
        int now = any ? best : -1;
        if (now != localSignal) {
            localSignal = now;
            sendData();
            ModularMotorBlockEntity ctrl = getControllerBE();
            if (ctrl != null) {
                ctrl.recomputeChainSignal();
            }
        }
    }

    /** 控制器：整串最强红石信号（0=满速、15=停转的反比映射在 tickPower 里做）。 */
    public void recomputeChainSignal() {
        if (level == null || level.isClientSide || !isController()) {
            return;
        }
        int best = -1;
        for (ModularMotorBlockEntity seg : chainSegments()) {
            best = Math.max(best, seg.localSignal);
        }
        if (best != chainSignal) {
            chainSignal = best;
            sendData();
            chainFieldsDirty = true;
        }
    }

    // ---------------------------------------------------------------- tick

    @Override
    public void tick() {
        if (level != null && !level.isClientSide) {
            if (updateConnectivity) {
                updateConnectivity();
            }
            if (endsDirty) {
                endsDirty = false;
                refreshEnds();
            }
            if (localSignal == -2) {
                refreshRedstone();          // 首个 tick 读一次，之后只由方块 neighborChanged 触发
            }
            if (isController()) {
                tickPower();
                if (chainFieldsDirty) {
                    chainFieldsDirty = false;
                    pushControllerFields();     // 只在转速/信号变化时 BFS 一次，不再逐 tick 比较
                }
                syncEnergyToClient();
            } else {
                // 只在自己确实带着电量时才碰控制器（掉落物读回 / 拆串分摊的典型场景）
                if (energy > 0) {
                    pushHeldEnergyToController();
                }
                if (needsControllerSync) {
                    needsControllerSync = false;
                    syncFromController();
                }
            }
        }
        // 先决定转速再交给父类：父类的 updateGeneratedRotation() 会读 getGeneratedSpeed()
        super.tick();
        if (level != null && level.isClientSide) {
            onClientTick();
        }
    }

    /** 池电量变了就节流同步给客户端（每 10 tick 最多一次）；护目镜的"电量"行靠它更新 */
    private void syncEnergyToClient() {
        if (energy == lastSyncedEnergy) {
            energySyncCooldown = 0;
            return;
        }
        if (energySyncCooldown > 0) {
            energySyncCooldown--;
            return;
        }
        lastSyncedEnergy = energy;
        energySyncCooldown = 10;
        sendData();
    }

    // ---------------------------------------------------------------- 端面显示（串联时内部接头不画）

    /** 模型"北端"（z≈0）= FACING 那一侧；只有这一侧没有同轴相邻电机时才显示 */
    public boolean showEndFacing() {
        return endFacingVisible;
    }

    /** 模型"南端"（z≈16）= FACING 的反侧 */
    public boolean showEndOpposite() {
        return endOppositeVisible;
    }

    /** 邻居变化 / 放置 / 旋转后由方块调：下一次服务端 tick 重算端面（事件驱动，不逐 tick 查世界） */
    public void markEndsDirty() {
        endsDirty = true;
    }

    private void refreshEnds() {
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof ModularMotorBlock)) {
            return;
        }
        Direction facing = state.getValue(ModularMotorBlock.FACING);
        boolean n = !connectedAlong(facing);
        boolean s = !connectedAlong(facing.getOpposite());
        if (n != endFacingVisible || s != endOppositeVisible) {
            endFacingVisible = n;
            endOppositeVisible = s;
            sendData();
        }
    }

    /** 这个方向紧挨着的方块是不是"同轴电机"（同轴相邻即会被 Create 串成一串） */
    private boolean connectedAlong(Direction dir) {
        if (level == null) {
            return false;
        }
        BlockState other = level.getBlockState(worldPosition.relative(dir));
        return other.is(ModBlocks.MODULAR_MOTOR.get())
                && other.getValue(ModularMotorBlock.FACING).getAxis() == getMainConnectionAxis();
    }

    private int speedForInflow(float fePerTick) {
        ensureChainCache();
        // 整串总耗电(rpm) = Σ max(min_i, ceil(rpm × rate_i))；取"总耗电不超过输入"的最大 rpm
        if (chainCostAt(1) > fePerTick) {
            return 0;                       // 连最低耗电都不够，转不起来
        }
        int lo = 1;
        int hi = (int) MAX_SPEED;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (chainCostAt(mid) <= fePerTick) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }

    /** 整串在给定转速下的每 tick 总耗电（与 tickPower 同一算法，读缓存系数）。 */
    private int chainCostAt(int rpm) {
        int total = 0;
        for (int i = 0; i < chainFeRates.length; i++) {
            total += AbstractMotorBlockEntity.costFor(rpm, chainFeRates[i], chainMins[i]);
        }
        return total;
    }

    private void tickPower() {
        // 首个 tick 时行为还没建好（SmartBlockEntity 懒加载 initialize）——让过一 tick
        if (speedBehaviour == null) {
            return;
        }
        if (chainSignal == -2) {
            recomputeChainSignal();
        }

        int base;
        if (freeMode) {
            inflowAvg += (inflowThisTick - inflowAvg) / AbstractMotorBlockEntity.INFLOW_WINDOW;
            inflowThisTick = 0;
            base = speedForInflow(inflowAvg);
        } else {
            base = speedBehaviour.getValue();
        }
        // 红石优先（沿用旧电机）：信号越强转速越低，0 = 满速、15 = 停转
        int target = chainSignal >= 0 ? AbstractMotorBlockEntity.applyRedstone(base, chainSignal) : base;

        // 整串总耗电 = Σ 各段（每台自己的倍率/下限）
        // 0.6.4：系数列表缓存在控制器上（升级/拓扑变化时失效），不再每 tick 走 BFS 找段
        ensureChainCache();
        int totalCost = 0;
        for (int i = 0; i < chainFeRates.length; i++) {
            totalCost += AbstractMotorBlockEntity.costFor(target, chainFeRates[i], chainMins[i]);
        }

        float want = 0.0F;
        if (target > 0 && energy >= totalCost) {
            if (totalCost > 0) {
                energy -= totalCost;
            }
            want = target * direction;
        }
        if (want != currentSpeed) {
            currentSpeed = want;
            chainFieldsDirty = true;    // 下一次 tick 推给各段一次
            setChanged();
            updateGeneratedRotation();
        }
    }

    /**
     * 非控制器段自己把"携带"的电量（掉落物读回 / 拆串分摊留下的）并进控制器池。
     *
     * <p>0.6.4 起不再由控制器每 tick 遍历全串吸收（那是每段每 tick 一次 BFS）；
     * 谁带着电量谁在自己 tick 里推一次，平时 {@code energy == 0} 时连控制器都不查。
     */
    private void pushHeldEnergyToController() {
        if (energy <= 0 || level == null || level.isClientSide) {
            return;
        }
        ModularMotorBlockEntity ctrl = getControllerBE();
        if (ctrl == null || ctrl == this || !ctrl.isController()) {
            return;
        }
        int room = ctrl.poolCapacity() - ctrl.energy;
        if (room <= 0) {
            return;
        }
        int move = Math.min(room, energy);
        energy -= move;
        ctrl.energy += move;
        setChanged();
        ctrl.setChanged();
    }

    // ---------------------------------------------------------------- 整串缓存（0.6.4）

    /** 拓扑/升级变化时调用：让耗电系数与池容量缓存失效。 */
    public void invalidateChainCache() {
        chainFeRates = null;
        chainMins = null;
        chainFeRateSum = 0.0F;
        cachedPoolCapacity = -1;
    }

    /** 方块事件（邻居变了且变化源是电机）调用：从任意一段找到控制器并作废它的缓存。 */
    public void invalidateControllerChainCache() {
        ModularMotorBlockEntity ctrl = controllerOrSelf();
        if (ctrl != null) {
            ctrl.invalidateChainCache();
        }
    }

    /** 控制器：必要时重建耗电系数/池容量缓存（一次 BFS，之后 O(1) 取用）。 */
    private void ensureChainCache() {
        if (chainFeRates != null && cachedPoolCapacity >= 0) {
            return;
        }
        List<ModularMotorBlockEntity> segs = chainSegments();
        float[] rates = new float[segs.size()];
        int[] mins = new int[segs.size()];
        int cap = 0;
        for (int i = 0; i < segs.size(); i++) {
            ModularMotorBlockEntity seg = segs.get(i);
            rates[i] = seg.fePerRpmTick();
            mins[i] = seg.minFePerTick();
            cap += seg.bufferCapacity();
        }
        float rateSum = 0.0F;
        for (int i = 0; i < rates.length; i++) {
            rateSum += rates[i];
        }
        chainFeRates = rates;
        chainMins = mins;
        chainFeRateSum = rateSum;
        cachedPoolCapacity = cap;
    }

    /** 非控制器段：把控制器的显示/设置值抄过来（面板、护目镜、渲染用）。 */
    private void syncFromController() {
        if (level == null || level.isClientSide || isController()) {
            return;
        }
        ModularMotorBlockEntity ctrl = getControllerBE();
        if (ctrl == null) {
            return;
        }
        copyControllerFields(ctrl);
    }

    /** 控制器：把字段推给整串（只在设置/转速变化时调用，不是每 tick 比较）。 */
    private void pushControllerFields() {
        if (level == null || level.isClientSide || !isController()) {
            return;
        }
        for (ModularMotorBlockEntity seg : chainSegments()) {
            if (seg != this) {
                seg.copyControllerFields(this);
            }
        }
    }

    /** 把控制器的一份显示/设置值抄到本段；有变化才发包。 */
    private void copyControllerFields(ModularMotorBlockEntity ctrl) {
        boolean changed = false;
        if (currentSpeed != ctrl.currentSpeed) {
            currentSpeed = ctrl.currentSpeed;
            changed = true;
        }
        if (chainSignal != ctrl.chainSignal) {
            chainSignal = ctrl.chainSignal;
            changed = true;
        }
        if (freeMode != ctrl.freeMode) {
            freeMode = ctrl.freeMode;
            changed = true;
        }
        if (direction != ctrl.direction) {
            direction = ctrl.direction;
            changed = true;
        }
        if (speedBehaviour != null && ctrl.speedBehaviour != null
                && speedBehaviour.value != ctrl.speedBehaviour.value) {
            speedBehaviour.value = ctrl.speedBehaviour.value;   // 只抄显示值，不再触发 setChanged
            changed = true;
        }
        if (changed) {
            sendData();
        }
    }

    // ---------------------------------------------------------------- 多方块（IMultiBlockEntityContainer）

    public ModularMotorBlockEntity controllerOrSelf() {
        ModularMotorBlockEntity ctrl = getControllerBE();
        return ctrl != null ? ctrl : this;
    }

    @Override
    public BlockPos getController() {
        // Create 的 ConnectivityHandler 会直接 level.getBlockEntity(getController())，不能返回 null
        return isController() ? worldPosition : controller;
    }

    @Override
    public ModularMotorBlockEntity getControllerBE() {
        if (controller == null || level == null) {
            return this;
        }
        if (isController()) {
            return this;
        }
        if (level.getBlockEntity(controller) instanceof ModularMotorBlockEntity be) {
            return be;
        }
        return null;
    }

    @Override
    public boolean isController() {
        return controller == null || controller.equals(worldPosition);
    }

    @Override
    public void setController(BlockPos pos) {
        if (level == null || level.isClientSide) {
            return;
        }
        boolean changed = !pos.equals(controller);
        controller = pos;
        // 0.6.4：成员变化 → 缓存失效；新成员下一次 tick 从控制器抄一次字段
        invalidateChainCache();
        invalidateControllerChainCache();
        needsControllerSync = true;
        if (isController()) {
            chainFieldsDirty = true;
        }
        if (changed) {
            setChanged();
            sendData();
        }
    }

    @Override
    public void removeController(boolean keepContents) {
        if (level == null || level.isClientSide) {
            return;
        }
        updateConnectivity = true;
        controller = null;
        length = 1;
        reActivateSource = true;
        invalidateChainCache();
        needsControllerSync = true;
        chainFieldsDirty = true;
        setChanged();
        sendData();
    }

    @Override
    public BlockPos getLastKnownPos() {
        return lastKnownPos;
    }

    @Override
    public void preventConnectivityUpdate() {
        updateConnectivity = false;
    }

    @Override
    public void notifyMultiUpdated() {
        reActivateSource = true;
        invalidateChainCache();
        needsControllerSync = true;
        setChanged();
        if (isController()) {
            chainFieldsDirty = true;
            recomputeChainSignal();
        }
    }

    @Override
    public Direction.Axis getMainConnectionAxis() {
        return getBlockState().getValue(ModularMotorBlock.FACING).getAxis();
    }

    @Override
    public int getMaxLength(Direction.Axis axis, int limit) {
        return MAX_LENGTH;
    }

    @Override
    public int getMaxWidth() {
        return 1;
    }

    @Override
    public int getHeight() {
        return length;
    }

    @Override
    public void setHeight(int height) {
        length = height;
    }

    @Override
    public int getWidth() {
        return 1;
    }

    @Override
    public void setWidth(int width) {
        // 宽固定 1
    }

    /** 放置/状态切换时由方块调用：标记本段需要重新成型。 */
    public void resetConnectivity() {
        updateConnectivity = true;
        endsDirty = true;
        controller = null;
        length = 1;
        invalidateChainCache();
        needsControllerSync = true;
        chainFieldsDirty = true;
    }

    private void updateConnectivity() {
        updateConnectivity = false;
        if (level == null || level.isClientSide) {
            return;
        }
        if (!isController()) {
            return;
        }
        ConnectivityHandler.formMulti(this);
        invalidateChainCache();
        chainFieldsDirty = true;
    }

    /**
     * 本段所在的整串（沿主连接轴 BFS 两向，最多 MAX_LENGTH 段）。
     * 不依赖"控制器在端头"的假设：Create 选哪个控制器都成立。
     */
    public List<ModularMotorBlockEntity> chainSegments() {
        if (level == null) {
            return List.of(this);
        }
        ModularMotorBlockEntity ctrl = getControllerBE();
        if (ctrl == null) {
            return List.of(this);
        }
        Direction.Axis axis = ctrl.getMainConnectionAxis();
        BlockPos start = ctrl.worldPosition;
        BlockPos first = start;
        for (int i = 1; i < MAX_LENGTH; i++) {
            BlockPos q = start.relative(axis, -i);
            if (level.getBlockEntity(q) instanceof ModularMotorBlockEntity m
                    && m.getMainConnectionAxis() == axis) {
                first = q;
            } else {
                break;
            }
        }
        List<ModularMotorBlockEntity> list = new ArrayList<>();
        for (int i = 0; i < MAX_LENGTH; i++) {
            BlockPos q = first.relative(axis, i);
            if (level.getBlockEntity(q) instanceof ModularMotorBlockEntity m
                    && m.getMainConnectionAxis() == axis) {
                list.add(m);
            } else {
                break;
            }
        }
        if (list.isEmpty()) {
            list.add(ctrl);
        }
        return list;
    }

    /** 整串能量池容量 = Σ 各段缓冲上限（与耗电系数同缓存，拓扑/升级变化时失效） */
    public int poolCapacity() {
        ModularMotorBlockEntity ctrl = controllerOrSelf();
        if (ctrl != null && ctrl != this) {
            return ctrl.poolCapacity();
        }
        ensureChainCache();
        return cachedPoolCapacity;
    }

    private void clampPool() {
        if (level == null || level.isClientSide || !isController()) {
            return;
        }
        int cap = poolCapacity();
        if (energy > cap) {
            energy = cap;
            setChanged();
        }
    }

    // ---------------------------------------------------------------- 拆除：分摊池电量

    /**
     * 拆除前调用（幂等）：把池电量按各段缓冲上限比例分给整串每段（含本段），
     * 本段那份记在 {@link #removalShare} 里给掉落物。
     * 之后 ConnectivityHandler.splitMulti 会把剩下的段重新分组；各段 tick 时再把携带电量并给新控制器。
     */
    public void prepareRemoval() {
        if (level == null || level.isClientSide || removalPrepared) {
            return;
        }
        removalPrepared = true;
        invalidateChainCache();
        ModularMotorBlockEntity ctrl = controllerOrSelf();
        List<ModularMotorBlockEntity> segs = ctrl == null ? List.of(this) : new ArrayList<>(ctrl.chainSegments());
        if (!segs.contains(this)) {
            segs.add(this);
        }
        int totalBuffer = 0;
        long totalEnergy = 0L;
        for (ModularMotorBlockEntity seg : segs) {
            totalBuffer += seg.bufferCapacity();
            totalEnergy += seg.energy;
        }
        if (totalBuffer <= 0) {
            removalShare = (int) Math.min(Integer.MAX_VALUE, totalEnergy);
            return;
        }
        // 先算本段那份，剩下的按其余各段缓冲上限分（整数余数给最后一段，保证总量不丢）
        int pool = (int) Math.min(Integer.MAX_VALUE, totalEnergy);
        int ownBuffer = this.bufferCapacity();
        int ownShare = (int) ((long) pool * ownBuffer / totalBuffer);
        int remaining = pool - ownShare;
        int othersBuffer = totalBuffer - ownBuffer;
        int distributed = 0;
        ModularMotorBlockEntity last = null;
        for (ModularMotorBlockEntity seg : segs) {
            if (seg == this) {
                continue;
            }
            last = seg;
            int share = othersBuffer <= 0 ? 0 : (int) ((long) remaining * seg.bufferCapacity() / othersBuffer);
            seg.energy = share;
            distributed += share;
        }
        for (ModularMotorBlockEntity seg : segs) {
            if (seg == this) {
                continue;
            }
            if (seg == last) {
                seg.energy += remaining - distributed;
            }
        }
        this.energy = ownShare;
        this.removalShare = ownShare;
    }

    /** 掉落物里写多少电量：有容量升级才保留，否则 0 */
    public int dropEnergy() {
        if (capacityModules() <= 0) {
            return 0;
        }
        return Math.max(0, removalShare >= 0 ? removalShare : energy);
    }

    public boolean removalPrepared() {
        return removalPrepared;
    }

    // ---------------------------------------------------------------- 护目镜

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        super.addToGoggleTooltip(tooltip, isPlayerSneaking);
        ModularMotorBlockEntity ctrl = controllerOrSelf();
        if (ctrl == null) {
            ctrl = this;
        }
        String p = langPrefix();
        // Create 的父类只对"报容量"的那一段（控制器）打应力行；其余段 calculateAddedStressCapacity()=0
        // → 父类直接 return，护目镜上看不到应力。这里给非控制器段补上整串的应力行。
        if (!isController()) {
            addChainStressLine(tooltip, ctrl);
        }
        addGoggleLine(tooltip, ChatFormatting.AQUA, p + "goggles.speed",
                CreateLang.number(ctrl.displaySpeed()).component());
        addGoggleLine(tooltip, ChatFormatting.GRAY, p + "goggles.cost",
                CreateLang.number(chainCostPerTick(ctrl)).component());
        addGoggleLine(tooltip, ChatFormatting.GRAY, p + "goggles.mode",
                Component.translatable(freeMode ? p + "mode.free" : p + "mode.fixed"));
        addGoggleLine(tooltip, ChatFormatting.GRAY, p + "goggles.slots",
                slotName(0), slotName(1));
        addGoggleLine(tooltip, ChatFormatting.GRAY, p + "goggles.buffer",
                Component.literal(EnergyTooltip.format(ctrl.energy) + " / " + EnergyTooltip.format(ctrl.poolCapacity())));
        if (ctrl.chainSegments().size() > 1) {
            addGoggleLine(tooltip, ChatFormatting.GRAY, p + "goggles.chain",
                    CreateLang.number(ctrl.chainSegments().size()).component());
        }
        if (ctrl.currentSpeed == 0.0F && ctrl.speedSetting() > 0 && ctrl.chainSignal >= 0 && ctrl.chainSignal < 15) {
            addGoggleLine(tooltip, ChatFormatting.RED, p + "goggles.stalled");
        }
        return true;
    }

    /**
     * 非控制器段补打"整串应力容量"行（照 Create 的 GeneratingKineticBlockEntity 那三行：
     * generator_stats / capacityProvided / 数值+unit+at_current_speed）。
     */
    private void addChainStressLine(List<Component> tooltip, ModularMotorBlockEntity ctrl) {
        float capacity = ctrl.calculateAddedStressCapacity();
        if (Mth.equal(capacity, 0.0F)) {
            return;
        }
        float theoretical = ctrl.getTheoreticalSpeed();
        float generated = ctrl.getGeneratedSpeed();
        if (theoretical != generated && theoretical != 0.0F) {
            capacity *= generated / theoretical;
        }
        float value = Math.abs(capacity * theoretical);
        CreateLang.translate("gui.goggles.generator_stats").forGoggles(tooltip);
        CreateLang.translate("tooltip.capacityProvided").style(ChatFormatting.GRAY).forGoggles(tooltip);
        CreateLang.number(value)
                .translate("generic.unit.stress")
                .style(ChatFormatting.AQUA)
                .space()
                .translate("gui.goggles.at_current_speed")
                .style(ChatFormatting.DARK_GRAY)
                .forGoggles(tooltip, 1);
    }

    /** 整串每 tick 总耗电（各段按自己的倍率/下限求和，与 tickPower 的算法一致） */
    private int chainCostPerTick(ModularMotorBlockEntity ctrl) {
        int speed = ctrl.displaySpeed();
        int sum = 0;
        for (ModularMotorBlockEntity seg : ctrl.chainSegments()) {
            sum += AbstractMotorBlockEntity.costFor(speed, seg.fePerRpmTick(), seg.minFePerTick());
        }
        return sum;
    }

    private Component slotName(int index) {
        String p = langPrefix();
        if (index >= upgrades.size()) {
            return Component.translatable(p + "slot.empty");
        }
        ModularMotorUpgrade upgrade = upgrades.get(index);
        return Component.translatable(upgrade == ModularMotorUpgrade.POWER ? p + "slot.power" : p + "slot.capacity");
    }

    private static void addGoggleLine(List<Component> tooltip, ChatFormatting color,
                                      String langKey, Object... args) {
        CreateLang.builder()
                .add(Component.translatable(langKey, args))
                .style(color)
                .forGoggles(tooltip, 1);
    }

    // ---------------------------------------------------------------- 能量接口

    private final IEnergyStorage energyStorage = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            if (maxReceive <= 0) {
                return 0;
            }
            ModularMotorBlockEntity ctrl = controllerOrSelf();
            if (ctrl == null || ctrl.level == null || ctrl.level.isClientSide) {
                return 0;
            }
            // 自由转速统计的是"被提供"的功率（上限 = 整串满速耗电 × 2），不是"被接收"的功率；
            // 接收量只受缓冲剩余空间限制（与 YKK / 小电机同一套语义）。
            // 旧实现用 inflowCap 卡 accepted（每段最多 480/960 FE/t），串联后必然供不上。
            if (!simulate) {
                ctrl.inflowThisTick = Math.min(ctrl.inflowThisTick + maxReceive, ctrl.inflowCap());
            }
            int room = ctrl.poolCapacity() - ctrl.energy;
            int accepted = Math.min(maxReceive, Math.max(0, room));
            if (accepted > 0 && !simulate) {
                ctrl.energy += accepted;        // 不标脏：见 YKK 电机同样注释
            }
            return accepted;
        }

        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            return 0;                       // 电机只进不出
        }

        @Override
        public int getEnergyStored() {
            ModularMotorBlockEntity ctrl = controllerOrSelf();
            return ctrl == null ? 0 : ctrl.energy;
        }

        @Override
        public int getMaxEnergyStored() {
            ModularMotorBlockEntity ctrl = controllerOrSelf();
            return ctrl == null ? 0 : ctrl.poolCapacity();
        }

        @Override
        public boolean canExtract() {
            return false;
        }

        @Override
        public boolean canReceive() {
            return true;
        }
    };

    public IEnergyStorage getEnergyStorage() {
        return energyStorage;
    }

    // ---------------------------------------------------------------- 存档

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        if (updateConnectivity) {
            tag.putBoolean("Uninitialized", true);
        }
        if (lastKnownPos != null) {
            tag.putLong("LastKnownPos", lastKnownPos.asLong());
        }
        if (!isController() && controller != null) {
            tag.putLong("Controller", controller.asLong());
        }
        if (isController()) {
            tag.putInt("Length", length);
        }
        ListTag list = new ListTag();
        for (ModularMotorUpgrade upgrade : upgrades) {
            list.add(StringTag.valueOf(upgrade.id()));
        }
        if (!list.isEmpty()) {
            tag.put("Upgrades", list);
        }
        tag.putInt("Energy", energy);
        tag.putBoolean("FreeMode", freeMode);
        tag.putInt("Direction", direction);
        tag.putFloat("CurrentSpeed", currentSpeed);
        tag.putInt("LocalSignal", localSignal);
        tag.putInt("ChainSignal", chainSignal);
        tag.putBoolean("EndFacing", endFacingVisible);
        tag.putBoolean("EndOpposite", endOppositeVisible);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        updateConnectivity = tag.contains("Uninitialized");

        // 先读升级，再按"单个物品可能带的电量上界"夹（读档顺序不对会把容量升级后的电量截丢）
        upgrades.clear();
        if (tag.contains("Upgrades", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Upgrades", Tag.TAG_STRING);
            for (int i = 0; i < list.size() && upgrades.size() < MAX_SLOTS; i++) {
                ModularMotorUpgrade upgrade = ModularMotorUpgrade.byId(list.getString(i));
                if (upgrade != null) {
                    upgrades.add(upgrade);
                }
            }
        }

        controller = null;
        lastKnownPos = null;
        if (tag.contains("LastKnownPos")) {
            lastKnownPos = BlockPos.of(tag.getLong("LastKnownPos"));
        }
        if (tag.contains("Controller")) {
            controller = BlockPos.of(tag.getLong("Controller"));
        }
        if (isController()) {
            length = Math.max(1, tag.getInt("Length"));
        }
        energy = Mth.clamp(tag.getInt("Energy"), 0, MAX_POOL);
        freeMode = tag.getBoolean("FreeMode");
        direction = tag.getInt("Direction") < 0 ? -1 : 1;
        currentSpeed = tag.getFloat("CurrentSpeed");
        localSignal = tag.contains("LocalSignal") ? tag.getInt("LocalSignal") : -2;
        chainSignal = tag.contains("ChainSignal") ? tag.getInt("ChainSignal") : -2;
        endFacingVisible = !tag.contains("EndFacing") || tag.getBoolean("EndFacing");
        endOppositeVisible = !tag.contains("EndOpposite") || tag.getBoolean("EndOpposite");
        // 0.6.4：读档/读包后缓存一律重建；成串字段等下一次 tick 再对齐
        invalidateChainCache();
        needsControllerSync = true;
        chainFieldsDirty = true;
    }

    // ---------------------------------------------------------------- 供掉落/物品读取

    /** 给物品 tooltip 用的静态读法：从 BLOCK_ENTITY_DATA 里读升级与电量（无需 BE 实例）。 */
    public static int readStoredEnergy(ItemStack stack) {
        var data = stack.get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) {
            return 0;
        }
        return Math.max(0, data.copyTag().getInt("Energy"));
    }
}

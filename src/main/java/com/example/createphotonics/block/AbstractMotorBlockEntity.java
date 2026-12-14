package com.example.createphotonics.block;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.utility.CreateLang;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * 「用 FE 换旋转动力」的电机基类：YKK 电机与小电机共用这一份行为。
 *
 * <h2>为什么抽这一层</h2>
 * 两台机器除了<b>三个参数</b>（每 RPM 应力、每 RPM 耗电、缓冲容量）和模型以外，
 * 逻辑完全一样：转速面板、自由/固定模式、输入功率反推转速、护目镜、存档、能量接口。
 * 第二台机器出现时再复制 400 行，之后每改一处都要改两遍 —— 所以参数化。
 *
 * <h2>应力容量是"每 RPM"的速率，不要再乘转速</h2>
 * Create 6 里容量是<b>速率</b>，乘转速是 Create 自己做的：
 * <pre>
 *   KineticNetwork#getActualCapacityOf(be) = sources.get(be) * |getGeneratedSpeed()|
 *   GeneratingKineticBlockEntity#addToGoggleTooltip = calculateAddedStressCapacity() * 理论转速
 * </pre>
 * 所以 {@link #calculateAddedStressCapacity()} 只交出 {@link #stressPerRpm()}，
 * 自己再乘一次就是 {@code 速率 × 转速²}（0.3.6 第一版踩过）。
 *
 * <h2>覆写它必须补 {@code lastCapacityProvided}</h2>
 * 父类默认实现有这个副作用，它是<b>读档记账的凭据</b>：
 * {@code write} 存成 {@code Network.AddedCapacity}，{@code initialize()} 里
 * {@code addSilently} 用 {@code unloadedCapacity -= 该值 × |转速|} 减掉本 BE 的份额。
 * 漏了 → 那份容量永远留在 {@code unloadedCapacity}，表现为"应力恒多一个常量"。
 * 同理<b>转速必须落盘</b>。
 *
 * <h2>两种模式</h2>
 * <ul>
 *   <li><b>固定转速</b>（默认）：转速 = 面板设定值（0…{@link #MAX_SPEED}），电不够就整个停
 *       （不降速，避免应力震荡）。</li>
 *   <li><b>自由转速</b>：由<b>输入功率</b>反推，一阶低通（{@link #INFLOW_WINDOW} tick）。
 *       统计的是"被提供"的 {@code maxReceive} 而不是"被接收"的电量 —— 缓冲满后两者分道扬镳，
 *       用后者会退化到一个很低的平衡转速。</li>
 * </ul>
 *
 * <h2>为什么缓冲电不主动标脏</h2>
 * 每 tick {@code setChanged()} 会让区块永久 unsaved、存档反复重写。只有<b>状态性</b>变化
 * （转速 / 模式）才标脏；电量随区块其它脏标记一起落盘，掉一点不影响语义。
 */
public abstract class AbstractMotorBlockEntity extends GeneratingKineticBlockEntity {

    /** 转速上限（RPM），与 Create 创意马达一致 */
    public static final float MAX_SPEED = 256.0F;
    /** 自由转速的功率取样窗口（tick）：20 tick ≈ 1 秒 */
    public static final int INFLOW_WINDOW = 20;

    /** 转速面板（两行：模式 + 转速） */
    private MotorSpeedBehaviour speed;

    /** 对外转速（RPM，0 = 停）。<b>唯一</b>的对外速度来源，见 {@link #getGeneratedSpeed()} */
    private float currentSpeed;
    /** true = 自由转速（由输入功率决定），false = 固定转速（由面板设定） */
    private boolean freeMode;

    /**
     * 相邻最强红石信号（0..15），{@code -1} = 没有信号。
     *
     * <p><b>只在 {@link #neighborChanged} 与读档时刷新，绝不每 tick 扫描</b> ——
     * 这是"禁止逐 tick 轮询"红线的具体落实。参考机械动力航空学的模拟传动杆：
     * 信号是"邻居变了才重算"的缓存值，不是实时查询。
     */
    private int redstoneSignal = -2;   // -2 = 未初始化，-1 = 无信号
    /** 内部缓冲电量 */
    private int energy;
    /** 本 tick 通过 {@code receiveEnergy} 进来的 FE（自由模式用） */
    private int inflowThisTick;
    /** 输入功率的一阶低通（FE/tick） */
    private float inflowAvg;

    protected AbstractMotorBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    // ---------------------------------------------------------------- 子类给参数

    /** 每 1 RPM 提供的应力（SU/RPM）。<b>不要</b>在这里乘转速。 */
    public abstract float stressPerRpm();

    /** 每 RPM 每 tick 的耗电（FE） */
    public abstract float fePerRpmTick();

    /** 只要在转，至少耗这么多（FE/t） */
    public abstract int minFePerTick();

    /** 内部缓冲容量（FE） */
    public abstract int energyBuffer();

    /**
     * 语言键前缀，<b>以 {@code .} 结尾</b>（如 {@code create_photonics.ykk_motor.}），
     * 面板标题、悬浮窗、行名都用它拼。
     *
     * <p>带结尾点是刻意的：{@code tools/check_lang_keys.py} 把"以 . 结尾的字符串"识别为
     * 前缀拼接，只校验 lang 里有同前缀的键；不带点会被当成完整的键去查、然后报缺失。
     */
    public abstract String langPrefix();

    /** 客户端每 tick 的附加逻辑（音效等）。服务端不会调用，实现里不要引用客户端类以外的东西。 */
    protected void onClientTick() {
    }

    /** 单 tick 计入的输入功率上限：挡住"把 Integer.MAX_VALUE 当 maxReceive 传进来"这类异常值 */
    public int inflowCap() {
        return (int) (MAX_SPEED * fePerRpmTick() * 2);
    }

    /** 满速时的实际输出应力（SU）= 速率 × {@link #MAX_SPEED}；只作文档与校验用 */
    public float maxStressOutput() {
        return MAX_SPEED * stressPerRpm();
    }

    // ---------------------------------------------------------------- 行为与转速

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        super.addBehaviours(behaviours);
        behaviours.add(speed = new MotorSpeedBehaviour(
                Component.translatable(langPrefix() + "speed_title"), this));
    }

    /**
     * 读档后要把转速重新交给动力网络，否则要等到第一次转速变化才会接上。
     *
     * <p>时序：{@code initialize()} 在首个 tick 里懒加载（{@code SmartBlockEntity#tick}），
     * 而 {@link #tickPower()} 跑在父类 tick 之前 —— 所以那边必须先判空。
     */
    @Override
    public void initialize() {
        super.initialize();
        updateGeneratedRotation();
    }

    /**
     * 对外转速：由 {@link #tickPower()} 每 tick 决定（没电、自由模式下没输入都会是 0）。
     *
     * <p>客户端也会调到这里（护目镜、面板），所以这个值必须同步。
     */
    @Override
    public float getGeneratedSpeed() {
        return currentSpeed;
    }

    /**
     * 应力容量：返回<b>每 RPM 的速率</b>，<b>不要</b>在这里乘转速（见类文档）。
     *
     * <p><b>必须顺手写 {@code lastCapacityProvided}</b>，理由见类文档。
     */
    @Override
    public float calculateAddedStressCapacity() {
        lastCapacityProvided = stressPerRpm();
        return stressPerRpm();
    }

    /** 重新读取相邻 6 面的最强模拟信号。只在邻居变化时调用。 */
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
        if (now != redstoneSignal) {
            redstoneSignal = now;
            sendData();               // 客户端面板/护目镜要看到转速变化
        }
    }

    public int redstoneSignal() {
        return redstoneSignal;
    }

    public boolean freeMode() {
        return freeMode;
    }

    /** 面板设定值（固定模式的转速，0 = 停转）；行为还没建好时按满速算 */
    public int fixedSpeed() {
        return speed == null ? (int) MAX_SPEED : speed.getValue();
    }

    /** 当前实际转速（四舍五入，给面板/护目镜显示用，客户端可调） */
    public int displaySpeed() {
        return Math.round(Math.abs(currentSpeed));
    }

    /** 当前转速下每 tick 的耗电 */
    public int energyCostPerTick() {
        return costFor(displaySpeed(), fePerRpmTick(), minFePerTick());
    }

    public void setFreeMode(boolean free) {
        if (freeMode == free) {
            return;
        }
        freeMode = free;
        inflowAvg = 0.0F;          // 切换瞬间不要沿用上一个模式的读数
        inflowThisTick = 0;
        setChanged();
        sendData();                // 客户端面板要用它决定该行能不能拖
    }

    /**
     * 转速 → 每 tick 耗电：{@code max(下限, ⌈速率 × rpm⌉)}。
     *
     * <p>两个端点由子类的常量钉住（YKK：1→32、256→1920；小电机各减半）。
     */
    public static int costFor(int rpm, float fePerRpm, int minFe) {
        int r = Math.abs(rpm);
        if (r <= 0) {
            return 0;
        }
        return Math.max(minFe, Mth.ceil(r * fePerRpm));
    }

    /** 输入功率 → 转速（{@link #costFor} 的反解，自由模式用） */
    private int speedForInflow(float fePerTick) {
        if (fePerTick < minFePerTick()) {
            return 0;                                  // 连最低耗电都不够，转不起来
        }
        int rpm = Math.round(fePerTick / fePerRpmTick());
        return Mth.clamp(rpm, 1, (int) MAX_SPEED);
    }

    // ---------------------------------------------------------------- 工程眼镜悬浮窗

    /**
     * 戴上工程眼镜看向本机时的悬浮窗。
     *
     * <p><b>分工</b>：
     * <ul>
     *   <li><b>应力沿用父类那行</b> —— {@code GeneratingKineticBlockEntity} 打的是
     *       {@code calculateAddedStressCapacity() × 理论转速}；自己再算一遍就是乘两遍。</li>
     *   <li><b>转速必须自己加</b> —— 父类只在<b>有应力消耗</b>时才打转速，发电机没有消耗。</li>
     *   <li>耗电、模式是本模组独有。</li>
     * </ul>
     *
     * <p>所有数字都来自<b>已同步到客户端</b>的字段，不在 tooltip 里查世界、也不发包 ——
     * 护目镜是每帧渲染的。
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        super.addToGoggleTooltip(tooltip, isPlayerSneaking);

        GoggleData data = goggleData();
        String prefix = langPrefix();

        addGoggleLine(tooltip, ChatFormatting.AQUA, prefix + "goggles.speed",
                CreateLang.number(data.speed()).component());
        addGoggleLine(tooltip, ChatFormatting.GRAY, prefix + "goggles.cost",
                CreateLang.number(data.costPerTick()).component());
        addGoggleLine(tooltip, ChatFormatting.GRAY, prefix + "goggles.mode",
                Component.translatable(data.freeMode()
                        ? prefix + "mode.free"
                        : prefix + "mode.fixed"));
        if (data.stalled()) {
            addGoggleLine(tooltip, ChatFormatting.RED, prefix + "goggles.stalled");
        }
        return true;
    }

    /**
     * 悬浮窗要展示的四个值（不含 Create 自己那行应力）。
     *
     * <p>单独抽出来的原因：<b>组装 tooltip 那一步只能在客户端跑</b> —— catnip 的
     * {@code LangBuilder}（{@code forGoggles} 会用到字体度量）直接引用 {@code Minecraft}，
     * 在专用服务器上调用会抛 {@code invalid dist DEDICATED_SERVER}。
     * 所以 GameTest 只能断言"值对不对"，排版必须进游戏看。
     */
    public GoggleData goggleData() {
        int speed = displaySpeed();
        return new GoggleData(speed, costFor(speed, fePerRpmTick(), minFePerTick()), freeMode,
                speed == 0 && (freeMode || fixedSpeed() > 0));
    }

    /**
     * @param speed       当前转速（RPM）
     * @param costPerTick 当前耗电（FE/t）
     * @param freeMode    true = 自由转速
     * @param stalled     想转但转不动（没电）
     */
    public record GoggleData(int speed, int costPerTick, boolean freeMode, boolean stalled) {
    }

    /**
     * 往悬浮窗里加一行。
     *
     * <p><b>不能用 {@code CreateLang.translate(...)}</b>：catnip 的
     * {@code LangBuilder.translate} 会<b>无条件拼上自己的命名空间前缀</b>，
     * 全限定键 {@code create_photonics.*} 会变成 {@code create.create_photonics.*}，
     * 查不到 → 悬浮窗直接显示原始键名。这里用原版 {@code Component.translatable}，
     * 只用 {@code LangBuilder} 做缩进与配色。
     */
    private static void addGoggleLine(List<Component> tooltip, ChatFormatting color,
                                      String langKey, Object... args) {
        CreateLang.builder()
                .add(Component.translatable(langKey, args))
                .style(color)
                .forGoggles(tooltip, 1);
    }

    public int storedEnergy() {
        return energy;
    }

    // ---------------------------------------------------------------- tick

    @Override
    public void tick() {
        if (level != null && !level.isClientSide) {
            tickPower();
        }
        // 先决定转速再交给父类：父类的 updateGeneratedRotation() 会读 getGeneratedSpeed()
        super.tick();
        if (level != null && level.isClientSide) {
            onClientTick();
        }
    }

    /** 抽电，返回这一 tick 实际能达到的转速 */
    private float costAndRun(int rpm) {
        int cost = costFor(rpm, fePerRpmTick(), minFePerTick());
        if (cost <= 0) {
            return 0.0F;
        }
        if (energy >= cost) {
            energy -= cost;
            return rpm;
        }
        return 0.0F;                   // 抽不满就停转（不降速，避免应力震荡）
    }

    /** 红石信号满格（15 = 停机） */
    private static final int MAX_SIGNAL = 15;

    /**
     * 红石档位映射：**信号越强转速越低**，15 = 停机，0 = 满速。
     *
     * <p>抽成静态函数是为了能直接测边界 —— 这类"反比 + 取整"最容易写反，
     * 而反了之后游戏里的表现很容易被误认为"面板坏了"。
     *
     * @param signal 0..15；负数表示无信号，原样返回基准转速
     */
    public static int applyRedstone(int baseRpm, int signal) {
        if (signal < 0) {
            return baseRpm;
        }
        int s = Math.min(MAX_SIGNAL, signal);
        return Math.round(baseRpm * (MAX_SIGNAL - s) / (float) MAX_SIGNAL);
    }

    private void tickPower() {
        // 首个 tick 时行为还没建好：SmartBlockEntity 的 initialize() 是在父类 tick 里懒加载的，
        // 而本方法跑在它之前。这里直接让过一 tick（转速保持 0），下 tick 再算。
        if (speed == null) {
            return;
        }

        // 首次 tick 读一次（之后只由方块的 neighborChanged 触发，绝不逐 tick 扫描）
        if (redstoneSignal == -2) {
            refreshRedstone();
        }

        // 红石优先：有信号时无视自由/固定模式，转速与信号强度**成反比**
        //   0 → 满速，15 → 停转
        if (redstoneSignal >= 0) {
            if (freeMode) {
                inflowAvg += (inflowThisTick - inflowAvg) / INFLOW_WINDOW;
                inflowThisTick = 0;
            }
            int base = freeMode ? speedForInflow(inflowAvg) : speed.getValue();
            int scaled = applyRedstone(base, redstoneSignal);
            applySpeed(costAndRun(scaled));
            return;
        }

        int rpm;
        if (freeMode) {
            inflowAvg += (inflowThisTick - inflowAvg) / INFLOW_WINDOW;
            inflowThisTick = 0;
            rpm = speedForInflow(inflowAvg);
        } else {
            rpm = speed.getValue();
        }

        applySpeed(costAndRun(rpm));
    }

    /**
     * 转速的唯一写入口：变化时才标记脏 + 通知动力网络。
     *
     * <p>只在"真的变了"时调 {@code updateGeneratedRotation()} 很重要 ——
     * 自由模式转速是每 tick 算出来的，无条件调用会把整张网络的转速传播变成每 tick 一次。
     */
    private void applySpeed(float want) {
        if (want == currentSpeed) {
            return;
        }
        currentSpeed = want;
        setChanged();
        updateGeneratedRotation();
    }

    // ---------------------------------------------------------------- 存档

    /**
     * NBT 键名沿用 YKK 时期的 {@code Ykk*} 前缀：改名会让 0.3.6 存档里的转速/模式/电量静默清零
     * （{@code ScrollValue} 有兜底，但模式和电量没有）。两个电机是不同方块，键名相同不会串。
     */
    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putInt("YkkEnergy", energy);
        tag.putBoolean("YkkFree", freeMode);
        // 必须落盘（不只是客户端包）：KineticBlockEntity#initialize() 会用
        // getGeneratedSpeed() 去 offset 读档前的 unloadedCapacity，
        // 若读档瞬间速度还是 0，那一份容量就减不掉 → 永久残留（应力多一个常量）。
        tag.putFloat("YkkSpeed", currentSpeed);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        energy = Mth.clamp(tag.getInt("YkkEnergy"), 0, energyBuffer());
        freeMode = tag.getBoolean("YkkFree");
        // 存档与客户端包都读：前者供 initialize() 的容量记账，后者供悬浮窗/护目镜
        currentSpeed = tag.getFloat("YkkSpeed");
    }

    // ---------------------------------------------------------------- 对外能量接口

    private final IEnergyStorage energyStorage = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            if (maxReceive <= 0) {
                return 0;
            }
            // 自由转速统计的是"被提供"的功率，不是"被接收"的功率。
            // 缓冲满时两者分道扬镳：收进来的永远是 0，可外部明明在供电。
            // 用"被接收"做反馈会得到一个退化平衡点，实测转速停在几十转不动。
            if (!simulate) {
                inflowThisTick = Math.min(inflowThisTick + maxReceive, inflowCap());
            }
            int accepted = Math.min(maxReceive, energyBuffer() - energy);
            if (accepted > 0 && !simulate) {
                energy += accepted;        // 不标脏：见类文档
            }
            return Math.max(0, accepted);
        }

        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            return 0;                      // 电机只进不出
        }

        @Override
        public int getEnergyStored() {
            return energy;
        }

        @Override
        public int getMaxEnergyStored() {
            return energyBuffer();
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
}

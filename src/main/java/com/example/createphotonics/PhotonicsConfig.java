package com.example.createphotonics;

import com.example.createphotonics.block.SolarPanelBlockEntity;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 光伏学可调参数（COMMON 配置，服务端为准，客户端同值）。
 *
 * 所有会影响发电 / 能量池的数值集中在这里：改数值只动本类，不用碰方块实体和物品。
 * 分组按用途划分（weather / buffer），后续新增参数在对应分组里补一项即可。
 */
public final class PhotonicsConfig {

    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec SPEC;

    /** 天气系数：晴天固定 1.0，以下两项是下雨 / 雷暴（暴雨）时的发电倍率 */
    public static final ModConfigSpec.DoubleValue RAIN_FACTOR;
    public static final ModConfigSpec.DoubleValue THUNDER_FACTOR;

    /** 侧放（贴墙）安装方式的发电倍率；平放恒为 1.0 */
    public static final ModConfigSpec.DoubleValue MOUNT_FACTOR;
    /** 玻璃幕墙天空采样 h 上限（块） */
    public static final ModConfigSpec.IntValue GLASS_CURTAIN_SKY_H;
    /** 群系温度对发电的斜率：温度比平原基准(0.8)每高 1，系数 + slope */
    public static final ModConfigSpec.DoubleValue BIOME_SLOPE;
    /** 群系系数上限（沙漠等高温群系不会无限放大） */
    public static final ModConfigSpec.DoubleValue BIOME_MAX;

    /** 海拔系数：海平面高度坐标（参考系） */
    public static final ModConfigSpec.IntValue ALTITUDE_SEA_LEVEL;
    /** 海拔系数最小值（海平面及以下） */
    public static final ModConfigSpec.DoubleValue ALTITUDE_MIN;
    /** 海拔系数最大值（世界限高附近） */
    public static final ModConfigSpec.DoubleValue ALTITUDE_MAX;

    /** 相邻输出：贴合方块的 FE 能力可直接从光伏板取电 */
    public static final ModConfigSpec.BooleanValue ADJACENT_OUTPUT;

    /** Sable 兼容：结构内改用父世界坐标采样（高度 / 群系 / 光照） */
    public static final ModConfigSpec.BooleanValue SABLE_HEIGHT_ENABLED;

    /**
     * 刀片电池框架在红石满信号（15）时的输出上限，单位 FE/t，<b>整台框架六面共享</b>。
     *
     * <p>实际输出按信号强度线性缩放：{@code rate = max × signal / 15}；
     * 信号 0 时完全不主动输出（但被动抽电接口不受影响）。
     */
    public static final ModConfigSpec.IntValue BLADE_OUTPUT_MAX;

    /**
     * 电瓶在红石满信号（15）时的输出上限，单位 FE/t，<b>整片阵列六面共享</b>。
     *
     * <p>语义与 {@link #BLADE_OUTPUT_MAX} 完全一致：信号 0 = 不主动输出，
     * 15 = 满速，中间线性 {@code rate = max × signal / 15}。
     */
    public static final ModConfigSpec.IntValue ACCUMULATOR_OUTPUT_MAX;

    /**
     * 能量池预留量的下限，单位 = 「满发 tick 数」。
     * 一个计算周期（UPDATE_INTERVAL = 4 tick）内，满编阵列会写入 满配功率 × 4 FE，
     * 所以容量至少要是满配功率 × 4，否则每个周期都会截断丢电。
     */
    public static final ModConfigSpec.IntValue BUFFER_RESERVE_TICKS;

    /**
     * 备用余量倍数：在「天气推导基准」之上再整体放大，给后续更新留空间
     * （群系系数上浮最高 ×1.20、储能 / 电动机接入、更长的计算间隔）。
     * 默认 1.20 与群系系数上限对齐；调大只放大能量池，不影响发电链路。
     */
    public static final ModConfigSpec.DoubleValue BUFFER_HEADROOM;

    // ---------------------------------------------------------------- 风扇鸭舌帽

    /** 帽子内部池容量（FE）= 一颗 5 号电池（aa_cell）的当量，默认 50,000 */
    public static final ModConfigSpec.IntValue FAN_HAT_CAPACITY;
    /** 风扇耗电，FE/t，默认 2（满电 ≈ 25 000 tick ≈ 20.8 分钟） */
    public static final ModConfigSpec.IntValue FAN_HAT_DRAW;
    /**
     * 凉爽触发阈值：**群系系数** ≥ 此值就算"热"（默认 0.8）。
     *
     * <p>注意这是 {@code BiomeProbeReport.biomeFactor}，不是基温：按 {@code BIOME_SLOPE=0.25}
     * 与基准 0.8 换算，系数 0.8 ↔ 基温 0.8（平原）。所以 0.8 = **平原及以上**。
     * 下界是例外（系数恒 0，但维度判定优先，仍算热）。
     */
    public static final ModConfigSpec.DoubleValue FAN_HAT_COOL_FACTOR;
    /** 冷阈值：群系基温 ≤ 此值算"冷"（默认 0.2：雪原/冰刺/冻洋） */
    public static final ModConfigSpec.DoubleValue FAN_HAT_COLD_TEMP;
    /** 在冷群系累计多少 tick 会着凉（默认 600 = 30 s） */
    public static final ModConfigSpec.IntValue FAN_HAT_COLD_TICKS;
    /** 着凉持续时间（tick，默认 1200 = 60 s） */
    public static final ModConfigSpec.IntValue FAN_HAT_CHILL_DURATION;
    /** 凉爽的挖掘速度加成（倍率增量，默认 +0.10 = +10%） */
    public static final ModConfigSpec.DoubleValue FAN_HAT_COOL_MINE;
    /** 着凉的挖掘速度减益（默认 −0.15 = −15%） */
    public static final ModConfigSpec.DoubleValue FAN_HAT_CHILL_MINE;
    /** 光伏款满额日照充电，FE/t（默认 24；与风扇 4 FE/t 相比净盈余） */
    public static final ModConfigSpec.IntValue FAN_HAT_SOLAR_MAX;

    /** 着凉时每 20 tick 掷一次"吸鼻涕"的概率（默认 0.08 ≈ 平均 12 s 一声） */
    public static final ModConfigSpec.DoubleValue FAN_HAT_SNIFFLE_CHANCE;

    static {
        BUILDER.comment("天气系数：晴天固定 1.0；以下两项为下雨 / 雷暴时的发电倍率。")
                .push("weather");
        RAIN_FACTOR = BUILDER.comment("雨天发电系数（基准 0.30）")
                .defineInRange("rainFactor", 0.30, 0.0, 1.0);
        THUNDER_FACTOR = BUILDER.comment("暴雨（雷暴）发电系数（基准 0.15）")
                .defineInRange("thunderFactor", 0.15, 0.0, 1.0);
        BUILDER.pop();

        BUILDER.comment("输出系数：安装方式与群系温度对发电的影响。")
                .push("output");
        MOUNT_FACTOR = BUILDER.comment("侧放（贴墙）发电倍率，平放恒为 1.0（默认 0.55）")
                .defineInRange("mountFactor", 0.55, 0.0, 1.0);
        BIOME_SLOPE = BUILDER.comment("群系温度斜率：温度比平原基准(0.8)每高 1，系数 + slope（默认 0.25）")
                .defineInRange("biomeSlope", 0.25, 0.0, 2.0);
        BIOME_MAX = BUILDER.comment("群系系数上限（默认 1.20）")
                .defineInRange("biomeMax", 1.20, 1.0, 4.0);
        BUILDER.pop();

        BUILDER.comment("海拔系数：以海平面为参考，从海平面到「系数最高点」之间线性插值。")
                .push("altitude");
        ALTITUDE_SEA_LEVEL = BUILDER.comment("海平面高度坐标（默认 64），海平面及以下系数取最小值")
                .defineInRange("seaLevel", 64, -64, 320);
        ALTITUDE_MIN = BUILDER.comment("海拔系数最小值，作用于海平面及以下（默认 0.80）")
                .defineInRange("min", 0.80, 0.0, 2.0);
        ALTITUDE_MAX = BUILDER.comment("海拔系数最大值，作用于「系数最高点」及以上（默认 1.40）")
                .defineInRange("max", 1.40, 0.0, 2.0);
        BUILDER.pop();

        BUILDER.comment("相邻输出：光伏板可以直接向贴合（六面相邻）的储能方块输电。")
                .push("adjacent");
        ADJACENT_OUTPUT = BUILDER.comment("是否允许向相邻储能方块输出（默认 true）")
                .define("enableAdjacentOutput", true);
        BUILDER.pop();

        BUILDER.comment("Sable 兼容：面板位于物理结构（子世界）内时，把坐标投影回父世界后再采样\n"
                        + "高度 / 群系 / 光照，保证「同高度同群系 = 同发电量」。\n"
                        + "未安装 Sable 时本组配置完全无效。")
                .push("sable");
        SABLE_HEIGHT_ENABLED = BUILDER.comment("是否启用父世界坐标采样（默认 true）")
                .define("enableStructureSampling", true);
        BUILDER.pop();

        BUILDER.comment("能量池预留：容量 = 满配最大总功率 × 预留倍数；预留倍数由天气系数与下列参数共同决定。")
                .push("buffer");
        BUFFER_RESERVE_TICKS = BUILDER.comment("预留量下限（满发 tick 数），默认取 UPDATE_INTERVAL = 4")
                .defineInRange("reserveTicks", SolarPanelBlockEntity.UPDATE_INTERVAL, 1, 64);
        GLASS_CURTAIN_SKY_H = BUILDER.comment("玻璃幕墙天空采样 h 上限（块）")
                .defineInRange("skySampleH", 100, 1, 512);
        BUFFER_HEADROOM = BUILDER.comment("备用余量倍数，默认 1.20（对齐后续群系系数上浮上限）")
                .defineInRange("headroom", 1.20, 1.0, 8.0);
        BUILDER.pop();

        BUILDER.comment("刀片电池框架：红石信号控制向相邻储能方块的主动输出。\n"
                        + "信号 0 = 不主动输出；信号 15 = 满速输出（上限见 outputMax）。\n"
                        + "输出与信号强度线性正相关：rate = outputMax × signal / 15。")
                .push("blade_frame");
        BLADE_OUTPUT_MAX = BUILDER.comment("红石满信号时的输出上限（FE/t），整台框架六面共享（默认 9600）")
                .defineInRange("outputMax", 9600, 0, 19200);
        BUILDER.pop();

        BUILDER.comment("电瓶：红石信号控制向相邻储能方块的主动输出（语义与 blade_frame 相同）。\n"
                        + "信号 0 = 不主动输出；信号 15 = 满速输出；中间线性。")
                .push("accumulator");
        ACCUMULATOR_OUTPUT_MAX = BUILDER.comment("红石满信号时的输出上限（FE/t），整片阵列六面共享（默认 9600）")
                .defineInRange("outputMax", 9600, 0, 19200);
        BUILDER.pop();

        BUILDER.comment("风扇鸭舌帽：用 5 号电池（aa_cell）驱动的小风扇帽。\n"
                        + "热群系 + 有电 = 凉爽；冷群系待久 = 着凉。\n"
                        + "容量口径：一颗 aa_cell = capacity。")
                .push("fan_hat");
        FAN_HAT_CAPACITY = BUILDER.comment("帽子内部池容量（FE），默认 50000 = 一颗 5 号电池的当量")
                .defineInRange("capacity", 50_000, 0, 20_000_000);
        FAN_HAT_DRAW = BUILDER.comment("风扇耗电（FE/t），默认 4（满电约 10.4 分钟）")
                .defineInRange("draw", 2, 0, 1000);
        FAN_HAT_COOL_FACTOR = BUILDER.comment("凉爽触发：群系系数 ≥ 此值算热（默认 0.8 = 平原及以上；下界另算）")
                .defineInRange("coolBiomeFactor", 0.8, -2.0, 3.0);
        FAN_HAT_COLD_TEMP = BUILDER.comment("冷阈值：群系基温 ≤ 此值算冷（默认 0.2）")
                .defineInRange("coldTemp", 0.2, -2.0, 3.0);
        FAN_HAT_COLD_TICKS = BUILDER.comment("冷群系累计多少 tick 会着凉（默认 200 = 10 秒）")
                .defineInRange("coldTicksToChill", 200, 0, 24_000);
        FAN_HAT_CHILL_DURATION = BUILDER.comment("着凉持续时间（tick，默认 1200 = 60 秒）")
                .defineInRange("chillDuration", 1_200, 20, 24_000);
        FAN_HAT_COOL_MINE = BUILDER.comment("凉爽的挖掘速度加成，倍率增量（默认 0.10 = +10%）")
                .defineInRange("coolMine", 0.10, 0.0, 1.0);
        FAN_HAT_CHILL_MINE = BUILDER.comment("着凉的挖掘速度减益（默认 -0.15 = -15%）")
                .defineInRange("chillMine", -0.15, -1.0, 0.0);
        FAN_HAT_SOLAR_MAX = BUILDER.comment("光伏款满额日照充电（FE/t），默认 30（远大于风扇 2 FE/t 的耗电，保证富余）")
                .defineInRange("solarMax", 30, 0, 500);
        FAN_HAT_SNIFFLE_CHANCE = BUILDER.comment("着凉时每 20 tick 掷一次的吸鼻涕概率（默认 0.04 ≈ 平均 25 秒一声）")
                .defineInRange("sniffleChance", 0.04, 0.0, 1.0);
        BUILDER.pop();

        SPEC = BUILDER.build();
    }
    private PhotonicsConfig() {
    }

    /**
     * 以配置的【最差天气档】推导出的能量池预留 tick 数。
     *
     * 系数 w 表示每 tick 只产 w 个满发当量，攒够一个满发当量需要 1/w 个真实 tick，
     * 取上界就是「低产天气下攒满一份满发电量」所需的缓冲长度：
     * 暴雨 0.15 → ceil(6.67) = 7；雨 0.30 → ceil(3.33) = 4。
     * 取两者中更差的那一档（系数更小者）作为基准，两个系数都参与。
     */
    public static int weatherReserveTicks() {
        double worst = Math.min(RAIN_FACTOR.get(), THUNDER_FACTOR.get());
        // 系数可配到 0，夹一个下限避免 1/0 溢出；0.01 对应 100 tick，仍在合理范围
        return (int) Math.ceil(1.0 / Math.max(0.01, worst));
    }

    /**
     * {@link #bufferMultiplier()} 的缓存。
     *
     * <p>为什么需要缓存：它被 {@code updateGeneration}、{@code energyNeedsSync}、
     * {@code setEnergy}、Tooltip、NBT 读取多处调用，每次都要 4 次 {@code ConfigValue.get()}
     * 加一次 {@code Math.ceil}。缓存在配置加载/重载时失效，稳态下零开销。
     *
     * <p>用 {@code volatile int} + 哨兵值而不是 {@code Integer}：避免拆箱读 null。
     * 并发首次调用会重复计算，但结果幂等。
     */
    private static volatile int bufferMultiplierCache = Integer.MIN_VALUE;

    /**
     * 配置加载 / 重载后必须调用，否则派生值会永久停留在旧配置上。
     *
     * <p>由 {@code PhotonicsMod} 在 {@code ModConfigEvent.Loading} 与
     * {@code ModConfigEvent.Reloading} 两个事件里注册 —— **两个都要挂**，
     * 只挂 Loading 会导致玩家改配置后容量不更新（就地改配置走的是 Reloading）。
     */
    public static void invalidateDerived() {
        bufferMultiplierCache = Integer.MIN_VALUE;
    }

    /**
     * 当前生效的能量池预留倍数（单位：满发 tick 数），供 SolarPanelType 及提示层共用。
     *
     * = round( max(预留量下限, 天气推导基准) × 备用余量倍数 )
     * 默认：max(4, 7) × 1.20 = 8。
     *
     * 改天气系数时预留量会自动跟着走，系数 / 预留参数 / 配置不会脱节；
     * 后续新增天气档位也只需在 weather 分组里补一项。
     */
    public static int bufferMultiplier() {
        int cached = bufferMultiplierCache;
        if (cached != Integer.MIN_VALUE) {
            return cached;
        }
        double baseTicks = Math.max(BUFFER_RESERVE_TICKS.get().doubleValue(), weatherReserveTicks());
        int v = (int) Math.round(baseTicks * BUFFER_HEADROOM.get());
        bufferMultiplierCache = v;
        return v;
    }
}

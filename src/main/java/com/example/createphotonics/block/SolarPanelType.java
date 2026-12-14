package com.example.createphotonics.block;

import com.example.createphotonics.PhotonicsConfig;

/**
 * 四种光伏板的参数。
 *
 * <h2>两种阵列模式</h2>
 * <ul>
 *   <li><b>矩形模式</b>（{@link #BASIC} / {@link #ADVANCED}）：阵列上限是「外接矩形边长」，
 *       超过上限的连通区域会被<b>贪心切成多个子阵列</b>，每个子阵列各自成一个能量池，
 *       子阵列之间会画出边框。这是 0.1.0 的既有行为。</li>
 *   <li><b>无缝模式</b>（{@link #BASIC_SEAMLESS} / {@link #ADVANCED_SEAMLESS}）：
 *       整片连通区域<b>始终是一个阵列</b>，不切分；上限改为「总块数」。
 *       因此 8×8 的平面是一整块无缝板，只有一个能量池。</li>
 * </ul>
 *
 * <h2>为什么无缝模式不切分</h2>
 * 「64 块连成一个阵列」是这个方块唯一的卖点。如果超限时像矩形模式那样切成几片，
 * 就退化成了「一堆 2×3 子阵列」，与普通版没有区别。所以超限一律置
 * {@code OVERSIZED} 停发并提示，而不是悄悄拆开 —— 玩家能明确知道自己堆超了。
 *
 * <h2>能量池容量随块数累加</h2>
 * {@link #bufferCapacity()} = 单块满功率 × {@link #maxCells()} × 预留倍数。
 * 所以无缝版 64 块阵列的池子是单块的 64 倍，128 块是 128 倍 —— 容量随阵列规模线性增长，
 * 不会出现「大阵列产得快但池子装不下」的问题。
 */
public enum SolarPanelType {
    /** 基础板：40 FE/t，1×2 矩形上限，超出后切分 */
    BASIC(40.0F, 1, 2, false, 2),
    /** 高效板：80 FE/t，2×3 矩形上限，超出后切分 */
    ADVANCED(80.0F, 2, 3, false, 6),
    /** 基础板（无缝版）：40 FE/t，整片最多 64 块连成一个阵列 */
    BASIC_SEAMLESS(40.0F, 0, 0, true, 64),
    /** 高效板（无缝版）：80 FE/t，整片最多 128 块连成一个阵列 */
    ADVANCED_SEAMLESS(80.0F, 0, 0, true, 128),
    /**
     * 光伏风帆：**发电效率与基础板相同（40 FE/t）**，无缝模式整片不切分，上限 64 块。
     *
     * <p>与 {@link #BASIC_SEAMLESS} 数值完全一致 —— 容量按同一公式
     * {@code maxOutput × maxCells × bufferMultiplier} 推导，所以「每块贡献的容量与基础板相同、
     * 阵列时按块数线性叠加」。单独一个枚举值只是为了能挂不同的方块外观与语言键。
     *
     * <p>它同时是 Create 风力轴承认可的「帆」（见 {@code data/create/tags/block/windmill_sails.json}）。
     */
    BASIC_SAIL(40.0F, 0, 0, true, 64),
    /**
     * 双玻光伏组件：**高效板的 130%**（80 × 1.3 = 104 FE/t），无缝模式，上限同高效无缝板 128 块。
     *
     * <p>与其它板的唯一结构性差异是**竖向效率单独固定为 80%**（{@link #verticalFactor}）：
     * 其它板贴墙时用的是全局配置 {@link PhotonicsConfig#MOUNT_FACTOR}（默认 0.55），
     * 这个方块按规格固定 0.80，不随配置漂移。
     *
     * <p>外观是"玻璃—电池片—玻璃"的三明治（{@code Double-glass solar panels.bbmodel}），
     * 方块属性用原版玻璃音效；这些只影响表现，不参与发电公式。
     */
    // 2026-12-12：单块功率 10 → 2 FE/t（用户实测后调低；幕墙是大面积廉价构件，不按单块堆功率）
    GLASS_CURTAIN(2.0F, 0, 0, true, 1024),
    DOUBLE_GLASS(104.0F, 0, 0, true, 128, 0.80F);

    /** 平原基准的正午晴天单块满功率（FE/t）；实际输出还要乘群系系数（0.00~1.20） */
    public final float maxOutput;
    /** 矩形模式的边长 A（无缝模式为 0，表示不使用矩形限制） */
    public final int sizeA;
    /** 矩形模式的边长 B（无缝模式为 0） */
    public final int sizeB;
    /** true = 无缝模式：整片不切分，按总块数限；false = 矩形模式：按边长限，超限切分 */
    public final boolean seamless;
    /**
     * 一个阵列允许的最大块数。
     *
     * <p>两种模式的语义不同，但都收敛到这一个量，便于容量计算与提示文案共用：
     * 矩形模式下它就是 {@code sizeA * sizeB}；无缝模式下就是「最多能连多少块」。
     */
    public final int maxCells;
    /**
     * 固定的竖向（侧放）效率系数；{@code < 0} 表示"沿用全局配置"。
     *
     * <p>为什么要有这一层：{@link PhotonicsConfig#MOUNT_FACTOR} 是给玩家调的统一折扣，
     * 但个别方块有硬性规格（双玻组件固定 0.80）。用负数当哨兵而不是 0，
     * 是因为 0 在物理上也可能是个合法取值（完全不发电），不能兼作"未指定"。
     */
    public final float fixedVerticalFactor;

    SolarPanelType(float maxOutput, int sizeA, int sizeB, boolean seamless, int maxCells) {
        // 老的五参写法 = 竖向系数跟随配置，行为与 0.1.5 及以前完全一致
        this(maxOutput, sizeA, sizeB, seamless, maxCells, -1.0F);
    }

    SolarPanelType(float maxOutput, int sizeA, int sizeB, boolean seamless, int maxCells,
                   float fixedVerticalFactor) {
        this.maxOutput = maxOutput;
        this.sizeA = sizeA;
        this.sizeB = sizeB;
        this.seamless = seamless;
        this.maxCells = maxCells;
        this.fixedVerticalFactor = fixedVerticalFactor;
    }

    /**
     * 侧放（板面竖直）时的效率系数：平放恒为 1.0，其余朝向用本值。
     *
     * <p>{@link #fixedVerticalFactor} 有值时用它（规格固定），否则读全局配置。
     * 发电公式与<b>眼镜/生物群系探针</b>都必须走这里，不能各自读配置，
     * 否则「探针预测的功率」和「面板实际发的电」会对不上。
     */
    public float verticalFactor() {
        return fixedVerticalFactor >= 0.0F
                ? fixedVerticalFactor
                : PhotonicsConfig.MOUNT_FACTOR.get().floatValue();
    }

    /** 单个阵列的最大块数 */
    public int maxCells() {
        return maxCells;
    }

    /** 阵列能量池容量 = 满配最大总功率 × 预留倍数（倍数由 PhotonicsConfig 按天气系数推导） */
    public int bufferCapacity() {
        if (this == GLASS_CURTAIN) {
            // 40960 是 0.6.0 定下的固定池子（原推法：10 FE/t × 1024 × 4 = 一周期不丢电）。
            // 单块功率 2026-12-12 降到 2 FE/t 后，这个池子相当于 20 个周期的量 ——
            // 刻意**不跟着缩**：整片 1024 块的幕墙缓存仍是 40,960 FE，避免削功率时顺手砍容量。
            return 40960;
        }
        return Math.round(maxOutput * maxCells) * PhotonicsConfig.bufferMultiplier();
    }

    /**
     * 外接矩形「宽 × 深」是否在上限内。
     *
     * <p>矩形模式：宽深可互换（1×2 的板子横着排成 2×1 也算合法），任一边为 0 视为不合法。
     *
     * <p>无缝模式：这里退化为「外接矩形面积不超过块数上限」的保守判断。
     * 正常流程不会走到它（无缝模式在 {@code partition} 里按实际块数判定、且不切分），
     * 保留这个分支只是为了让接口在两种模式下都有定义，避免调用方拿到意外结果。
     */
    public boolean fits(int width, int depth) {
        if (width < 1 || depth < 1) {
            return false;
        }
        if (seamless) {
            return (long) width * depth <= maxCells;
        }
        return (width <= sizeA && depth <= sizeB) || (width <= sizeB && depth <= sizeA);
    }

    /**
     * 物品栏用的阵列上限描述：矩形模式 "1×2"，无缝模式 "64"。
     *
     * <p>无缝模式返回纯数字是因为文案模板已经写了「阵列上限：%s 块」，
     * 再加 "≤" 会变成「阵列上限：≤64 块」，与「上限」重复且读起来别扭。
     * 「整片不切分」这一关键差异由物品栏的下一行单独说明。
     */
    public String arrayLabel() {
        return seamless ? String.valueOf(maxCells) : sizeA + "×" + sizeB;
    }

    /** 眼镜面板标题的翻译键 */
    public String titleKey() {
        return switch (this) {
            case BASIC -> "tooltip.create_photonics.panel_title.basic";
            case ADVANCED -> "tooltip.create_photonics.panel_title.advanced";
            case BASIC_SEAMLESS -> "tooltip.create_photonics.panel_title.basic_seamless";
            case ADVANCED_SEAMLESS -> "tooltip.create_photonics.panel_title.advanced_seamless";
            case BASIC_SAIL -> "tooltip.create_photonics.panel_title.basic_sail";
            case DOUBLE_GLASS -> "tooltip.create_photonics.panel_title.double_glass";
            case GLASS_CURTAIN -> "tooltip.create_photonics.panel_title.glass_curtain";
        };
    }

    public String chunkKey() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}

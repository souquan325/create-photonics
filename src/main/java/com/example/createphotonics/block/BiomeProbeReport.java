package com.example.createphotonics.block;

import com.example.createphotonics.PhotonicsConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 某个位置的光伏发电系数实测快照。
 *
 * <h2>为什么独立成一个类</h2>
 * 「群系系数探测器」要显示的一整套系数，与 {@code SolarPanelBlockEntity} 里实际用来算发电量的
 * 是<b>同一批方法</b>（{@code biomeFactor} / {@code altitudeFactor} / {@code occlusionFactor} /
 * {@code sunFactor} 都是 public static）。把测量逻辑收在这里，物品只负责排版输出，
 * 好处是：
 * <ul>
 *   <li>探测器显示的数值与板子真实计算不可能脱节 —— 它调的就是同一份实现</li>
 *   <li>不依赖任何客户端类，可以在 GameTest 里直接验证</li>
 * </ul>
 *
 * <h2>为什么把「维度不发电」单独拆出来</h2>
 * {@code biomeFactor} 对下界/末地返回 0，与「群系温度极低导致系数被夹到 0」的结果相同。
 * 如果只显示最终系数，玩家无法区分「这里就是不发电」与「这里群系不好」。
 * 所以 {@link #sunlessDimension()} 单独给一项。
 */
public record BiomeProbeReport(
        ResourceLocation dimension,
        boolean sunlessDimension,
        ResourceLocation biomeId,
        float baseTemperature,
        float biomeFactor,
        float altitudeFactor,
        int y,
        int seaLevel,
        int fullPowerY,
        float skyLight,
        float sunFactor,
        float weatherFactor,
        float occlusionFactor,
        float mountFactor,
        /**
         * 采样点正下方是否为「完整且非玻璃」的方块。
         *
         * <p>这是**位置属性**（与方块类型无关）：双玻组件靠它决定走 80 还是 104 FE/t，
         * 其它板忽略。放在 record 里而不是塞进 {@link #combined()}，
         * 是因为它不参与"综合倍率"的乘法语义 —— 它替换的是基准功率，不是系数。
         */
        boolean solidOpaqueFloor
) {

    /**
     * 在指定位置采样一次。
     *
     * @param facing 采样时假设的板子朝向：{@code UP} 表示平放。
     *               它只影响 {@link #occlusionFactor()} 与 {@link #mountFactor()}
     *               这两项「取决于装法」的系数，不影响群系与海拔。
     */
    public static BiomeProbeReport measure(Level level, BlockPos pos, Direction facing) {
        boolean sunless = level.dimension() == Level.NETHER || level.dimension() == Level.END;
        ResourceLocation dim = level.dimension().location();

        ResourceLocation biomeId = level.getBiome(pos).unwrapKey()
                .map(k -> k.location())
                .orElse(ResourceLocation.fromNamespaceAndPath("minecraft", "unknown"));
        float temp = level.getBiome(pos).value().getBaseTemperature();

        int top = level.getMaxBuildHeight();
        int seaLevel = PhotonicsConfig.ALTITUDE_SEA_LEVEL.get();
        int fullPowerY = top - (top - seaLevel) / 4;

        // 天空光看上方一格：与 occlusionFactor 的判定对象一致（平放板对着自己上方）
        float sky = level.getBrightness(LightLayer.SKY, pos.above()) / 15.0F;

        float weather = 1.0F;
        if (level.isThundering()) {
            weather = PhotonicsConfig.THUNDER_FACTOR.get().floatValue();
        } else if (level.isRaining()) {
            weather = PhotonicsConfig.RAIN_FACTOR.get().floatValue();
        }

        return new BiomeProbeReport(
                dim,
                sunless,
                biomeId,
                temp,
                SolarPanelBlockEntity.biomeFactor(level, pos),
                SolarPanelBlockEntity.altitudeFactor(top, pos.getY()),
                pos.getY(),
                seaLevel,
                fullPowerY,
                sky,
                SolarPanelBlockEntity.sunFactor(level.getDayTime()),
                weather,
                SolarPanelBlockEntity.occlusionFactor(level, pos, facing),
                // 安装系数必须与面板自己算的一致：面板读的是"该类型的竖向系数"
                // （多数板跟随配置，双玻组件固定 0.80）。探针指着已有面板时就该用它的类型，
                // 指着空地才退回配置默认值 —— 否则报出来的功率会和实际发电对不上。
                facing == Direction.UP ? 1.0F : mountFactorAt(level, pos),
                isSolidOpaqueFloor(level, pos)
        );
    }

    /**
     * 正下方是否为「完整且非玻璃」的方块。
     *
     * <p>与 {@code SolarPanelBlockEntity#onSolidOpaqueFloor} 同一判据（完整 = 非空碰撞箱
     * 且占满整格；玻璃 = 原版 {@code minecraft:impermeable} 标签）。
     * 探针要能复述面板的真实发电量，这条判定就必须两边一致。
     */
    private static boolean isSolidOpaqueFloor(Level level, BlockPos pos) {
        BlockPos below = pos.below();
        if (!level.isLoaded(below)) {
            return false;
        }
        BlockState state = level.getBlockState(below);
        return state.isCollisionShapeFullBlock(level, below)
                && !state.is(net.minecraft.tags.BlockTags.IMPERMEABLE);
    }

    /** 采样点的面板类型决定竖向系数；该位置没有面板时用全局配置 */
    private static float mountFactorAt(Level level, BlockPos pos) {
        return level.getBlockState(pos).getBlock() instanceof SolarPanelBlock panel
                ? panel.type().verticalFactor()
                : PhotonicsConfig.MOUNT_FACTOR.get().floatValue();
    }

    /**
     * 综合倍率 = 群系 × 海拔 × 天空光 × 日照 × 天气 × 遮挡 × 安装方式。
     *
     * <p>与 {@code updateGeneration} 里的乘法顺序完全一致（乘法可交换，这里只是照抄以方便对照）。
     */
    public float combined() {
        return biomeFactor * altitudeFactor * skyLight * sunFactor
                * weatherFactor * occlusionFactor * mountFactor;
    }

    /**
     * 某种板在该位置的实际单块功率（正午晴天为基准，已乘当前时刻的日照与天气）。
     *
     * <p>双玻组件在「正下方是完整且非玻璃的方块」时退回高效板水平 —— 这是**替换基准功率**，
     * 不是乘一个系数，所以不走 {@link #combined()}。探针与面板用同一个判据，
     * 否则会出现"探针说 104、实际发 80"。
     */
    public int outputFor(SolarPanelType type) {
        float base = type == SolarPanelType.DOUBLE_GLASS && solidOpaqueFloor
                ? SolarPanelType.ADVANCED.maxOutput
                : type.maxOutput;
        return Math.round(base * combined());
    }

    /** 群系系数是否被上限夹住了 —— 用于判断「这里已经吃满」 */
    public boolean biomeCapped() {
        return Mth.equal(biomeFactor, PhotonicsConfig.BIOME_MAX.get().floatValue());
    }

    /** 群系系数是否为 0（下界/末地，或温度极低被夹到下限） */
    public boolean biomeZero() {
        return biomeFactor <= 0.0F;
    }
}

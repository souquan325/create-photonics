package com.example.createphotonics.item;

import com.example.createphotonics.PhotonicsMod;
import com.mojang.serialization.Codec;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * 本模组新增的物品组件。
 *
 * <h2>为什么全都集中在这一个类里</h2>
 * {@code DeferredRegister.register(...)} 只能发生在 **RegisterEvent 之前**。
 * 而它写在静态字段的初始化器里 —— 也就是说"这个类第一次被引用"的时刻必须在注册期之前。
 *
 * <p>0.5.0 第一次尝试时把组件放在 {@code AaCellItem} / {@code FanHatState} 自己的静态字段上，
 * 结果 {@code AaCellItem} 是在 **ITEMS 的 RegisterEvent 期间**（供应商构造物品实例时）才被初始化，
 * 那时 DATA_COMPONENT_TYPE 的 RegisterEvent 已经发过了，启动直接崩：
 * <pre>
 * IllegalStateException: Cannot register new entries to DeferredRegister after RegisterEvent has been fired
 * </pre>
 *
 * <p>所以集中到 {@code ModDataComponents}，并在 {@code PhotonicsMod} 的构造器里、
 * {@code DATA_COMPONENTS.register(modBus)} **之前**调用 {@link #touch()} 强制初始化。
 * {@code ModArmorMaterials} / {@code ModEffects} 同理（同一种失败模式）。
 */
public final class ModDataComponents {

    /**
     * 风扇鸭舌帽状态：{@code hasBattery / energy / coldTicks}。
     *
     * <p>必须 {@code networkSynchronized}：客户端要读 {@code energy} 决定风扇转不转、tooltip 显示多少。
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<FanHatState>> FAN_HAT_STATE =
            PhotonicsMod.DATA_COMPONENTS.register("fan_hat_state", () -> DataComponentType
                    .<FanHatState>builder()
                    .persistent(FanHatState.CODEC)
                    .networkSynchronized(FanHatState.STREAM_CODEC)
                    .build());

    /**
     * 5 号电池的可选余电。
     *
     * <p><b>没有这个组件 = 满电</b>，所以老存档和现有配方完全不受影响；
     * 只有"从帽子里拆出来的半电电池"才会带它，也因此不会和满电电池并堆。
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> AA_CELL_ENERGY =
            PhotonicsMod.DATA_COMPONENTS.register("aa_cell_energy", () -> DataComponentType
                    .<Integer>builder()
                    .persistent(Codec.INT)
                    .networkSynchronized(ByteBufCodecs.VAR_INT)
                    .build());

    /**
     * 帽子染色：存 **RGB 整数**（0xRRGGBB），0 = 未染色。
     *
     * <p>为什么不存 {@code DyeColor}：那样就得依赖它的 Codec/StreamCodec 名字，
     * 而染色真正需要的只是"三个通道的倍率"，存 int 最不容易因为版本改名而崩。
     * 染料 → RGB 的换算只在配方里做一次（{@code DyeColor#getTextureDiffuseColor()}）。
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> FAN_HAT_COLOR =
            PhotonicsMod.DATA_COMPONENTS.register("fan_hat_color", () -> DataComponentType
                    .<Integer>builder()
                    .persistent(Codec.INT)
                    .networkSynchronized(ByteBufCodecs.VAR_INT)
                    .build());

    private ModDataComponents() {
    }

    /** 只为了让类初始化（= 上面的 register 执行）—— 必须在 DATA_COMPONENTS.register(modBus) 之前调用 */
    public static void touch() {
        // 空方法体：调用本身就会触发静态初始化
    }
}

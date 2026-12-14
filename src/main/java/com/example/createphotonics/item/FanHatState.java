package com.example.createphotonics.item;

import com.example.createphotonics.PhotonicsMod;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

/**
 * 风扇鸭舌帽的随身状态：**有没有装电池 / 电池还剩多少 / 在冷群系里攒了多久**。
 *
 * <h2>为什么放在物品组件里，而不是 Map&lt;UUID, …&gt;</h2>
 * 用组件：状态跟着物品走（丢掉、换箱子、玩家退出、死亡掉落都不会丢，也不会泄漏），
 * 存档由 Minecraft 负责，代码里一行缓存都不用写。
 * 用 Map：一旦玩家死亡/换维度就有清不干净的残留 —— 这是本项目反复踩过的坑。
 *
 * <h2>三个字段</h2>
 * <ul>
 *   <li>{@code hasBattery}：合成栏装/拆电池时翻转。没有电池时 tooltip 显示"电池：空"。</li>
 *   <li>{@code energy}：剩余 FE，上限 = 一颗 5 号电池（{@code aa_cell}）的当量。</li>
 *   <li>{@code coldTicks}：在冷群系里累计的 tick 数，够了才给"着凉"。放在这里同样是为了
 *       不要每玩家一份缓存；离开冷群系会被清零。</li>
 * </ul>
 *
 * <p>{@code energy} 必须**同步到客户端**（风扇要不要转、tooltip 显示多少），
 * 所以 {@code networkSynchronized} 是必须的，不是可选项。
 */
public record FanHatState(boolean hasBattery, int energy, int coldTicks) {

    /** 没有电池、没有余电、没攒冷气 —— 也是"组件缺失"时的默认值 */
    public static final FanHatState EMPTY = new FanHatState(false, 0, 0);

    public static final Codec<FanHatState> CODEC = RecordCodecBuilder.create(inst -> inst.group(
            Codec.BOOL.fieldOf("has_battery").orElse(false).forGetter(FanHatState::hasBattery),
            Codec.INT.fieldOf("energy").orElse(0).forGetter(FanHatState::energy),
            Codec.INT.fieldOf("cold_ticks").orElse(0).forGetter(FanHatState::coldTicks)
    ).apply(inst, FanHatState::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, FanHatState> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, FanHatState::hasBattery,
                    ByteBufCodecs.VAR_INT, FanHatState::energy,
                    ByteBufCodecs.VAR_INT, FanHatState::coldTicks,
                    FanHatState::new);

    // ---------------------------------------------------------------- 读写

    /** 读状态；组件缺失时给 {@link #EMPTY}（老存档 / 刚合成的帽子都是这种） */
    public static FanHatState of(ItemStack stack) {
        FanHatState st = stack.get(ModDataComponents.FAN_HAT_STATE);
        return st == null ? EMPTY : st;
    }

    public static void set(ItemStack stack, FanHatState state) {
        if (state.equals(EMPTY)) {
            // 省一次同步：空状态等于"没装过电池"
            stack.remove(ModDataComponents.FAN_HAT_STATE);
        } else {
            stack.set(ModDataComponents.FAN_HAT_STATE, state);
        }
    }

    public static int energyOf(ItemStack stack) {
        return Math.max(0, of(stack).energy());
    }

    public static boolean hasBattery(ItemStack stack) {
        return of(stack).hasBattery();
    }

    // ---------------------------------------------------------------- 派生

    public FanHatState withEnergy(int newEnergy) {
        return new FanHatState(this.hasBattery, Math.max(0, newEnergy), this.coldTicks);
    }

    public FanHatState withColdTicks(int newColdTicks) {
        return new FanHatState(this.hasBattery, this.energy, Math.max(0, newColdTicks));
    }

    /** 装上一颗满电电池；{@code capacity} 是本次的容量（= aa_cell 的当量） */
    public FanHatState withBattery(int newEnergy) {
        return new FanHatState(true, Math.max(0, newEnergy), 0);
    }

    /** 拆掉电池（不管里面还剩多少电） */
    public FanHatState withoutBattery() {
        return new FanHatState(false, 0, this.coldTicks);
    }
}

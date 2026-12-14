package com.example.createphotonics.compat.sable;

import com.example.createphotonics.block.PhotovoltaicSailBlock;
import com.example.createphotonics.block.SolarPanelType;
import net.minecraft.world.level.block.Block;

/**
 * 一个只做一件事的工厂：把 {@link SableSailBlock} 的 {@code new} 关在这里。
 *
 * <p>为什么要单独一个类：{@code new SableSailBlock(...)} 会让所在方法的栈帧类型里
 * 出现 {@link SableSailBlock}，某些 JVM 会在<b>校验阶段</b>就去解析它 ——
 * 未装 Sable 时那就是 {@code NoClassDefFoundError}，哪怕这个分支根本不会执行。
 * 把这句搬进独立类后，调用方只引用 {@code SableSailFactory} 这个字符串常量，
 * 而本类只在确认 Sable 可用之后才会被加载。
 */
public final class SableSailFactory {

    private SableSailFactory() {
    }

    public static PhotovoltaicSailBlock create(Block.Properties props, SolarPanelType type) {
        return new SableSailBlock(props, type);
    }
}

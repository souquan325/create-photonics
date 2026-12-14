package dev.ryanhcode.sable.api.block;

import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3dc;

/**
 * <b>编译桩（compile-only stub），不会进包，也不属于本模组。</b>
 *
 * <p>理由同 {@link BlockSubLevelLiftProvider}：Sable 用接口判定，反射无法伪造。
 *
 * <p>Sable 给 {@code SailBlock} 的 mixin 同时实现了这个接口，返回
 * {@code JOMLConversion.HALF = (0.5, 0.5, 0.5)} —— 即"质心恒取方块几何中心"。
 * 本模组的实现保持一致，否则帆在载具上的受力点会偏（风帆外形不是均匀板）。
 */
public interface BlockSubLevelCustomCenterOfMass {

    /**
     * @return 相对方块最小角的质心坐标
     */
    Vector3dc getCenterOfMass(BlockGetter blockGetter, BlockState state);
}

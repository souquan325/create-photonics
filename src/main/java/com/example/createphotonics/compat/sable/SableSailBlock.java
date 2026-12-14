package com.example.createphotonics.compat.sable;

import com.example.createphotonics.block.PhotovoltaicSailBlock;
import com.example.createphotonics.block.SolarPanelType;
import dev.ryanhcode.sable.api.block.BlockSubLevelCustomCenterOfMass;
import dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * 光伏风帆的"带升力"版本：只有在 <b>Sable 已安装且接口签名匹配</b> 时才由
 * {@link com.example.createphotonics.compat.SableLiftCompat#createSail} 实例化。
 * 本类（以及本类实现的接口）在未装 Sable 时<B>永远不会被加载</b>。
 *
 * <h2>为什么这样就"与机械动力原版风帆完全一致"</h2>
 * Sable 给 Create 的 {@code SailBlock} 打了一个 mixin
 * （{@code sable/neoforge/.../sails_providing_lift/SailBlockMixin.java}），做的事只有两件：
 *
 * <pre>
 * public Direction sable$getNormal(BlockState state) {
 *     return state.getValue(FACING).getOpposite();
 * }
 * public Vector3dc getCenterOfMass(BlockGetter g, BlockState state) {
 *     return JOMLConversion.HALF;          // (0.5, 0.5, 0.5)
 * }
 * </pre>
 *
 * 气动系数它<b>一个都没覆盖</b>，全用 {@code BlockSubLevelLiftProvider} 的默认值：
 *
 * <table border="1">
 *   <tr><th>方法</th><th>默认值</th><th>含义</th></tr>
 *   <tr><td>{@code sable$getLiftScalar()}</td><td>0.475</td><td>升力系数</td></tr>
 *   <tr><td>{@code sable$getParallelDragScalar()}</td><td>0.75</td><td>沿法线的阻力</td></tr>
 *   <tr><td>{@code sable$getDirectionlessDragScalar()}</td><td>0.06888202261</td><td>无向阻力</td></tr>
 * </table>
 *
 * 所以"保持一致"的正确做法就是：<b>只实现这两个方法，绝不覆盖任何 scalar</b>。
 * 一旦有人在这里加上 {@code sable$getLiftScalar()} 的覆盖值，风帆就和原版风帆不一样了 ——
 * {@code tools/check_sable_lift.py} 会盯住这一点。
 *
 * <p>{@code JOMLConversion.HALF} 不在编译桩里（它属于 sable-companion），
 * 这里直接给等价的常量：{@code new Vector3d(0.5, 0.5, 0.5)}。
 * 必须是常量而不是新建对象：Sable 每 tick、每块都会调用它，
 * 原版风帆用的也是一个共享常量。
 */
public class SableSailBlock extends PhotovoltaicSailBlock
        implements BlockSubLevelLiftProvider, BlockSubLevelCustomCenterOfMass {

    /** 与 {@code JOMLConversion.HALF} 等值；共享常量，语义同原版风帆的 mixin */
    private static final Vector3dc CENTER_OF_MASS = new Vector3d(0.5, 0.5, 0.5);

    public SableSailBlock(Properties props, SolarPanelType type) {
        super(props, type);
    }

    /**
     * 升力面的法线 = 板面法线的反向。
     *
     * <p>与 Sable 给 Create 风帆的实现逐字相同。注意是 {@code getOpposite()}：
     * {@code FACING} 是"板面朝外"的方向，而升力法线取的是"风压作用面"的朝向。
     */
    @Override
    public Direction sable$getNormal(BlockState state) {
        return state.getValue(FACING).getOpposite();
    }

    /**
     * 质心固定在方块几何中心。
     *
     * <p>不实现这个接口时，Sable 会退回"碰撞箱包围盒中心"（{@code MassTracker.BLOCK_CENTER_OF_MASS}）。
     * 风帆的碰撞箱只占方块上半部分（模型 y 5..10），那样算出来的质心会偏下 1.5/16，
     * 载具上的受力点与力矩随之偏移。原版风帆同样用 0.5 覆盖掉了这个默认值。
     */
    @Override
    public Vector3dc getCenterOfMass(BlockGetter blockGetter, BlockState state) {
        return CENTER_OF_MASS;
    }
}

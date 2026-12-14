package dev.ryanhcode.sable.api.block;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * <b>编译桩（compile-only stub），不会进包，也不属于本模组。</b>
 *
 * <p>本文件只提供 Sable 真实接口的<b>抽象方法签名</b>，让本模组的方块类能在编译期
 * {@code implements} 它。运行期这个类根本不会出现在 classpath 上 —— 真实类型来自
 * Sable 自己的 jar，按同名解析（{@code dev.ryanhcode.sable.api.block.BlockSubLevelLiftProvider}）。
 *
 * <h2>为什么非要 implements，不能反射</h2>
 * Sable 判定"谁能提供升力"用的是 {@code instanceof}：
 * <pre>
 * // ServerLevelPlot#onBlockChange
 * if (state.getBlock() instanceof final BlockSubLevelLiftProvider prov) { ... }
 * </pre>
 * {@code instanceof} 无法用反射伪造，接口必须是<b>类声明的超接口</b>。
 *
 * <h2>为什么只写一个方法</h2>
 * 真实接口里除 {@code sable$getNormal} 外全是 {@code default} 方法
 * （{@code sable$getLiftScalar} / {@code sable$getParallelDragScalar} /
 * {@code sable$getDirectionlessDragScalar} / {@code sable$contributeLiftAndDrag}）。
 * 桩里不写它们，本模组就<b>不会覆盖</b>，运行期自动继承 Sable 的默认值 ——
 * 这正是"升力系数与机械动力原版风帆一致"的实现方式
 * （Sable 给 {@code SailBlock} 打的就是这套默认值，见
 * {@code sable/neoforge/.../sails_providing_lift/SailBlockMixin.java}）。
 *
 * <p>签名来源：sable-main {@code common/src/main/java/dev/ryanhcode/sable/api/block/}。
 * 取舍与漂移风险见 {@code docs/光伏风帆-升力与扳手.md}。
 */
public interface BlockSubLevelLiftProvider {

    /**
     * @param state 当前方块状态
     * @return 该升力面的法线（升力沿此方向产生）
     */
    Direction sable$getNormal(BlockState state);
}

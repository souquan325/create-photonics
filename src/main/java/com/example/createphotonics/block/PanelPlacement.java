package com.example.createphotonics.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 「如果现在松手，板子会放在哪、朝哪、放不放得下」的唯一判定。
 *
 * <h2>为什么单独抽出来</h2>
 * 放置预览与真正的放置必须给出<b>完全相同</b>的结论，否则玩家会看到
 * 「虚影说能放，松手却没放下去」。要做到这一点，只能让两边调用同一段代码，
 * 而不是在渲染器里重写一遍「能不能放」。
 *
 * <p>同时这段逻辑不依赖任何客户端类，所以可以在 {@code GameTest} 里用假玩家驱动 ——
 * 预览的判定分支因此是可自动验证的，而不是只能进游戏肉眼看。
 *
 * <h2>同面延伸（0.1.1 追加）</h2>
 * 手持与目标<b>同一方块</b>的光伏板、且准星指向一块已放置的光伏板时，放置位置不再是
 * 「往法线方向再叠一块」（点顶面就往上堆），而是沿<b>该板所在的平面</b>向相邻格延伸，
 * 朝向保持不变 —— 于是阵列能在同一水平面（或同一垂直面）里连续铺开。
 * 详见 {@link #adjacentTarget}。
 */
public final class PanelPlacement {

    private PanelPlacement() {}

    /**
     * 一次放置预览的结果。
     *
     * @param pos        板子会占据的位置
     * @param state      该位置的方块状态（朝向已算好）
     * @param valid      现在松手能否真的放下
     * @param redirected 是否走了「同面延伸」路径（而不是原本的「按点击面放置」）
     */
    public record Result(BlockPos pos, BlockState state, boolean valid, boolean redirected) {}

    /**
     * 计算预览结果。
     *
     * <p>优先级：能同面延伸就延伸，否则走原本的放置逻辑。
     *
     * <p>{@code getStateForPlacement} 返回 null 表示「这个位置/朝向放不了」
     * （例如点的是方块底面 —— 本模组的板不能贴天花板）。
     * 这种情况下仍然返回一个可用于显示的 {@code state}，让红色虚影有东西可画；
     * 否则玩家点天花板时会看不到任何反馈，误以为预览功能坏了。
     *
     * @param panel 手持物品对应的光伏板方块
     * @param ctx   由当前命中结果构造的放置上下文
     */
    public static Result resolve(SolarPanelBlock panel, BlockPlaceContext ctx) {
        Direction clickFace = ctx.getClickedFace();
        // 准星实际指向的方块坐标。
        // BlockPlaceContext#getClickedPos 给的是「放置位置」，被点方块可替换时会等于它，
        // 否则是它偏移一格；用 replacingClickedOnBlock 区分这两种情况即可还原。
        BlockPos clicked = ctx.replacingClickedOnBlock()
                ? ctx.getClickedPos()
                : ctx.getClickedPos().relative(clickFace.getOpposite());
        Vec3 hitLocation = ctx.getClickLocation();
        Level level = ctx.getLevel();
        BlockState clickedState = level.getBlockState(clicked);

        // 同面延伸优先：只有「手持物与目标板是同一方块」才触发
        Adjacent adjacent = adjacentTarget(level, clicked, clickedState, panel, hitLocation);
        if (adjacent != null) {
            BlockState state = panel.defaultBlockState()
                    .setValue(SolarPanelBlock.FACING, adjacent.facing());
            boolean allowed = adjacent.free() && mayPlace(ctx, panel, adjacent.pos(), adjacent.facing());
            return new Result(adjacent.pos(), state, allowed, true);
        }

        BlockPos pos = ctx.getClickedPos();
        BlockState placed = panel.getStateForPlacement(ctx);

        if (placed == null) {
            // 朝向回退：点击面本身如果是 DOWN，没有对应的模型变体（blockstate 只定义了
            // up/north/south/east/west），画出来会是空气，所以退成平放。
            BlockState fallback = panel.defaultBlockState()
                    .setValue(SolarPanelBlock.FACING, clickFace == Direction.DOWN
                            ? Direction.UP : clickFace);
            return new Result(pos, fallback, false, false);
        }

        boolean allowed = mayPlace(ctx, panel, pos, clickFace);
        return new Result(pos, placed, allowed, false);
    }

    /**
     * 权限判定：{@code mayUseItemAt} 覆盖出生点保护、冒险模式等
     * 「方块本身合法但玩家没权限」的情况 —— {@code getStateForPlacement} 管不到这些。
     */
    private static boolean mayPlace(BlockPlaceContext ctx, SolarPanelBlock panel,
                                    BlockPos pos, Direction face) {
        Player player = ctx.getPlayer();
        ItemStack stack = ctx.getItemInHand();
        return player == null || player.mayUseItemAt(pos, face, stack);
    }

    // ---------------------------------------------------------------- 同面延伸

    /**
     * 同面延伸的判定结果。
     *
     * @param pos    目标格（相邻格）
     * @param facing 新板的朝向，与目标板相同 → 保证留在同一个平面里
     * @param free   目标格是否可替换（空位）
     */
    public record Adjacent(BlockPos pos, Direction facing, boolean free) {}

    /**
     * 计算「同面延伸」的目标格；不适用时返回 {@code null}。
     *
     * <h2>触发条件（三条同时满足）</h2>
     * <ol>
     *   <li>准星指向的是一个方块（有命中结果）</li>
     *   <li>该方块<b>就是手持的那种板</b>（{@code getBlock() == panel}，不是「都是光伏板」）</li>
     * </ol>
     *
     * <h2>方向判定：排除法线轴 + 取最近邻</h2>
     * 候选方向只取<b>板面平面内</b>的 4 个方向，即排除 {@code FACING} 所在轴 ——
     * 这样永远不会沿法线方向堆叠（平放板不会往上摞，贴墙板不会往墙里长）。
     * 然后按「命中点到各方块中心的距离」取最近的那个：
     * 点在靠北的边缘就往北延伸，点在靠东的边缘就往东延伸，
     * 正是「准星指向相对目标板的方位」。
     *
     * <p>这一规则来自机械动力风帆的放置助手（{@code orderedByDistanceExceptAxis}），
     * 与它保持一致的手感。
     *
     * <h2>与风帆的一处有意差异</h2>
     * 风帆会「就近找一个空位」，最近的那个被占就顺延到次近的。
     * 本实现<b>不做顺延</b>：算出来是哪个方向就是哪个格，被占就判为不可放置（红色虚影）。
     * 依据是需求里明确要求「目标位置已被占用则虚影不可放置」，
     * 顺延会让玩家无法预测虚影落点。
     *
     * <p><b>并列时</b>（正对着板面中心点下去，四个方向距离相同）按 {@link Direction}
     * 的枚举顺序取第一个，结果是确定的、非随机的。
     */
    @Nullable
    public static Adjacent adjacentTarget(Level level, BlockPos clickedPos, BlockState clickedState,
                                          SolarPanelBlock panel, Vec3 hitLocation) {
        if (!(clickedState.getBlock() == panel)) {
            // 必须是同一个方块（基础/高效/无缝版之间互不延伸）
            return null;
        }
        Direction facing = clickedState.getValue(SolarPanelBlock.FACING);
        Direction.Axis normalAxis = facing.getAxis();

        Direction best = null;
        double bestDist = Double.MAX_VALUE;
        for (Direction d : Direction.values()) {
            if (d.getAxis() == normalAxis) {
                continue;   // 排除法线轴：绝不沿板面法线堆叠
            }
            double dist = Vec3.atCenterOf(clickedPos.relative(d)).distanceToSqr(hitLocation);
            if (dist < bestDist) {
                bestDist = dist;
                best = d;
            }
        }
        if (best == null) {
            return null;
        }
        BlockPos target = clickedPos.relative(best);
        if (!level.isLoaded(target)) {
            return null;
        }
        // 用无参 canBeReplaced：与预览层保持同一判据，不依赖上下文构造顺序
        boolean free = level.getBlockState(target).canBeReplaced();
        return new Adjacent(target, facing, free);
    }

    /**
     * 为「同面延伸」构造一个新的放置上下文，供 {@code BlockItem#updatePlacementContext} 使用。
     *
     * <p>做法是把命中结果整体平移到目标格，并把点击面改成<b>目标板的 FACING</b> ——
     * 于是 {@code SolarPanelBlock#getStateForPlacement} 会算出与目标板相同的朝向，
     * 而 {@code getClickedPos()} 正好是目标格。
     *
     * @return 不需要重定向时返回 null
     */
    @Nullable
    public static BlockPlaceContext redirectContext(BlockPlaceContext ctx, SolarPanelBlock panel,
                                                    Adjacent adjacent) {
        if (adjacent == null) {
            return null;
        }
        BlockHitResult moved = new BlockHitResult(
                ctx.getClickLocation(), adjacent.facing(), adjacent.pos(), false);
        return new BlockPlaceContext(ctx.getLevel(), ctx.getPlayer(), ctx.getHand(),
                ctx.getItemInHand(), moved);
    }

    /**
     * 该位置是否已经放了光伏板 —— 用于放置成功后的虚影抑制。
     *
     * <p>客户端在本地先于服务端落地，所以新放下的那一格会立刻满足这个条件。
     * 没有这条判断的话，放下的一瞬间会在同一格上再叠一个红色（不可放置）虚影，
     * 看起来像是「放上去又弹出一个坏的」。
     *
     * <p>注意它判断的是<b>最终落点</b>（同面延伸时是相邻格），
     * 不是准星指着的那一格 —— 否则指着已有板子时就永远看不到延伸虚影了。
     */
    public static boolean shouldSuppress(Level level, @Nullable BlockPos pos) {
        if (pos == null || !level.isLoaded(pos)) {
            return true;
        }
        return level.getBlockState(pos).getBlock() instanceof SolarPanelBlock;
    }
}

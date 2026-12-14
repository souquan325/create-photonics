package com.example.createphotonics.client;

import com.example.createphotonics.block.PanelPlacement;
import com.example.createphotonics.block.SolarPanelBlock;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;

/**
 * 手持光伏板时的放置虚影预览。
 *
 * <h2>为什么不做「每 tick 记录状态」</h2>
 * 虚影的位置与朝向完全由两帧之间已然存在的 {@link Minecraft#hitResult} 与手持物品推导出来，
 * 每帧重算一次即可。这样做的直接好处是：
 * <ul>
 *   <li><b>天然实时</b>：准星移动、扭头、切换手持物都会立刻反映，不存在上一帧的残留</li>
 *   <li><b>没有状态可泄漏</b>：没有缓存、没有监听、没有需要清理的集合，
 *       退出世界后什么都不会留下</li>
 *   <li>不违反「禁止逐 tick 轮询」：这里在渲染阶段读一次已算好的命中结果，
 *       不发起任何世界查询循环</li>
 * </ul>
 *
 * <h2>为什么四种光伏板只需一份实现</h2>
 * 判定用的是 {@code BlockItem} + {@link SolarPanelBlock} 两个类型，
 * 四种板（普通 / 无缝、基础 / 高效）共用同一个方块类与物品类，
 * 因此新增光伏板时这个预览会自动覆盖，不需要改这里。
 *
 * <h2>放置结果的判定与方块本体保持一致</h2>
 * 直接调用 {@code block.getStateForPlacement(ctx)} —— 而不是另写一套「能不能放」的判断。
 * 这样虚影展示的朝向、能不能放，与真正放手时的行为必然一致，
 * 不会出现「预览说能放，实际放不下去」。
 */
public final class PanelPlacementPreview {

    /** 合法：偏青的白色虚影，透明度较高，看得清形状 */
    private static final float VALID_R = 0.80F;
    private static final float VALID_G = 0.98F;
    private static final float VALID_B = 1.00F;
    private static final float VALID_ALPHA = 0.45F;

    /** 非法：红色虚影 + 红色描边框，两层信号保证「放不了」不会被误读成「只是暗」 */
    private static final float INVALID_R = 1.00F;
    private static final float INVALID_G = 0.22F;
    private static final float INVALID_B = 0.22F;
    private static final float INVALID_ALPHA = 0.30F;

    private PanelPlacementPreview() {}

    /**
     * 渲染入口。挂在 {@code AFTER_TRANSLUCENT_BLOCKS}：此时地形（含半透明水面）已画完，
     * 虚影盖在其上、粒子与云在其下，符合「预览属于世界内容」的层级直觉。
     */
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        // 界面打开时不画：此时准星与命中结果没有意义，虚影会浮在 GUI 之上显得很脏
        if (mc.screen != null || mc.getOverlay() != null || mc.options.hideGui) {
            return;
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || player.isSpectator()) {
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }

        Held held = findHeldPanel(player);
        if (held == null) {
            return;
        }

        BlockPlaceContext ctx = new BlockPlaceContext(level, player, held.hand(), held.stack(), hit);
        if (!level.isLoaded(ctx.getClickedPos())) {
            return;
        }

        // 玻璃幕墙是纯立方体，不需要放置虚影（用户要求：只有幕墙不画）
        if (held.block().type() == com.example.createphotonics.block.SolarPanelType.GLASS_CURTAIN) {
            return;
        }

        // 先算落点，再做抑制判断 —— 顺序不能反。
        // 准星指向同种板时落点是**相邻格**，若先按「准星所指那格」判断，
        // 那格本来就是板子，会直接抑制掉，同面延伸的虚影将永远不显示。
        PanelPlacement.Result result = PanelPlacement.resolve(held.block(), ctx);

        // 落点已是光伏板（含「刚放下的那一刻」）→ 不画
        if (PanelPlacement.shouldSuppress(level, result.pos())) {
            return;
        }

        render(mc, level, event, result.pos(), result.state(), result.valid());
    }

    // ---------------------------------------------------------------- 绘制

    private static void render(Minecraft mc, ClientLevel level, RenderLevelStageEvent event,
                               BlockPos pos, BlockState state, boolean valid) {
        PoseStack pose = event.getPoseStack();
        Camera camera = event.getCamera();
        Vec3 cam = camera.getPosition();

        pose.pushPose();
        try {
            pose.translate(pos.getX() - cam.x, pos.getY() - cam.y, pos.getZ() - cam.z);

            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            // 用 entityTranslucentCull 而不是 RenderType.translucent()：
            // 后者的顶点格式虽然含颜色，但经 renderSingleBlock 内部映射时会在
            // 「流畅/精致」与「极佳」之间切换成不同目标缓冲，虚影的显示层级会随画质设置变化。
            // 直接指定 block 图集的 entityTranslucentCull(MAIN_TARGET) 则三种画质下行为一致。
            RenderType type = RenderType.entityTranslucentCull(TextureAtlas.LOCATION_BLOCKS);

            float r = valid ? VALID_R : INVALID_R;
            float g = valid ? VALID_G : INVALID_G;
            float b = valid ? VALID_B : INVALID_B;
            float alpha = valid ? VALID_ALPHA : INVALID_ALPHA;

            BakedModel model = mc.getBlockRenderer().getBlockModel(state);
            ModelData data = model.getModelData(level, pos, state, ModelData.EMPTY);
            VertexConsumer consumer = new AlphaTintConsumer(buffers.getBuffer(type), r, g, b, alpha);
            // tint 传 1,1,1：颜色由上面那个 consumer 统一施加。
            // 若这里再传一次 r,g,b，两处相乘会让红色虚影变成近乎全黑（0.22² ≈ 0.05）。
            // 用 renderModel 而不是 tesselateBlock：后者从世界取光照，
            // 夜里放板子时虚影会跟地面一样黑，几乎看不见。
            // 这里显式传 FULL_BRIGHT，虚影在任何时刻都清晰可辨 —— 这正是「预览」该有的表现。
            // 顺带的好处：不做邻居遮挡剔除与 AO，四个侧面都会画，
            // 虚影不会因为贴着墙而缺一块（贴墙时缺块会被误读成「放置形状不对」）。
            mc.getBlockRenderer().getModelRenderer().renderModel(
                    pose.last(), consumer, state, model,
                    1.0F, 1.0F, 1.0F, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, data, type);
            buffers.endLastBatch();

            if (!valid) {
                // 描边：把「不能放」从「一个偏红的虚影」升级为一眼可辨的明确否定。
                // 用方块自身的形状包围盒，所以平放/侧放的框都是贴合的薄板，不是一个整格立方体。
                AABB box = state.getShape(level, pos).bounds();
                LevelRendererSupport.outline(pose, buffers, box, INVALID_R, INVALID_G, INVALID_B, 0.9F);
                buffers.endLastBatch();
            }
        } finally {
            pose.popPose();
        }
    }

    // ---------------------------------------------------------------- 手持物

    /** 主手优先，其次副手 —— 两种手都能放置，预览不应该只认主手 */
    @Nullable
    private static Held findHeldPanel(LocalPlayer player) {
        for (InteractionHand hand : new InteractionHand[]{InteractionHand.MAIN_HAND, InteractionHand.OFF_HAND}) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.isEmpty()) {
                continue;
            }
            if (!(stack.getItem() instanceof BlockItem blockItem)) {
                continue;
            }
            if (blockItem.getBlock() instanceof SolarPanelBlock panel) {
                return new Held(hand, stack, panel);
            }
        }
        return null;
    }

    private record Held(InteractionHand hand, ItemStack stack, SolarPanelBlock block) {}

    // ---------------------------------------------------------------- 顶点着色

    /**
     * 只改颜色通道的顶点消费者：把方块纹理的顶点色乘上一个 tint（含 alpha）。
     *
     * <p>为什么不直接 {@code RenderSystem.setShaderColor}：那是一个全局 uniform，
     * 会在本帧后续的渲染里残留，得靠调用方记得复位；出错时表现为「别的东西莫名变红」。
     * 逐顶点改色是局部的，作用域就是这一次模型绘制。
     *
     * <p>只需实现 6 个抽象方法：{@code putBulkData} 是接口默认方法，
     * 它内部会回调本类的 {@code setColor}，因此 alpha 一定会被应用。
     */
    private static final class AlphaTintConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final float tintR;
        private final float tintG;
        private final float tintB;
        private final float tintA;

        AlphaTintConsumer(VertexConsumer delegate, float r, float g, float b, float a) {
            this.delegate = delegate;
            this.tintR = r;
            this.tintG = g;
            this.tintB = b;
            this.tintA = a;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            delegate.setColor(clamp(r * tintR), clamp(g * tintG), clamp(b * tintB), clamp(a * tintA));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            delegate.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            delegate.setNormal(x, y, z);
            return this;
        }

        private static int clamp(float value) {
            int v = Math.round(value);
            return v < 0 ? 0 : Math.min(v, 255);
        }
    }

    /**
     * 描边的小工具。
     *
     * <p>单独抽出来是因为 {@code RenderType.lines()} 需要自行处理「取 buffer」这一步，
     * 混在渲染主流程里会让前面那段「拿模型、算 tint」的意图变模糊。
     */
    private static final class LevelRendererSupport {
        private LevelRendererSupport() {}

        static void outline(PoseStack pose, MultiBufferSource.BufferSource buffers,
                            AABB box, float r, float g, float b, float a) {
            VertexConsumer lines = buffers.getBuffer(RenderType.lines());
            net.minecraft.client.renderer.LevelRenderer.renderLineBox(
                    pose, lines, box.inflate(0.002), r, g, b, a);
        }
    }
}

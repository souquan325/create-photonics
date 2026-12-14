package com.example.createphotonics.client;

import com.example.createphotonics.item.FanHatItem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 戴在头上的风扇鸭舌帽：**自己发四边形**，不用 CubeListBuilder。
 *
 * <h2>为什么不走原版盔甲层</h2>
 * 模型是 Blockbench 的 {@code box_uv = false}（逐面 uv）+ 大量 0.125/0.25 的亚像素厚度，
 * 香草的盒展开在这两种情况下都会坏。原版盔甲层只认 CubeListBuilder，所以本层负责画真几何，
 * 原版盔甲层由 {@code FanHatClient} 的空模型顶掉。
 *
 * <h2>为什么"每小批重新取 buffer 并 flush"（两次闪退换来的教训）</h2>
 * 2026-12-07 两次 {@code IllegalStateException: Not building!}：
 * <ol>
 *   <li>第一次：用 {@code addVertex(PoseStack.Pose, ...)} 重载 —— 已改成自己乘矩阵 + 裸坐标
 *       （与 {@code ModelPart.Cube#compile} 同一写法）。</li>
 *   <li>第二次：**跨两次 draw 复用一个 VertexConsumer**。第一次 204 个面写完后，
 *       builder 被外部（整合包里 ImmediatelyFast 的 GUI batch 有上限）flush 并 end，
 *       第二次再写就 {@code ensureBuilding} 抛异常。</li>
 * </ol>
 * 结论：**不能假设 buffer 在整个方法里一直有效**。所以按 {@link #CHUNK_QUADS} 分批：
 * 每批 {@code getBuffer} → 写 → 主动 {@code endBatch}，与 Sable 自己的子世界渲染同一策略。
 *
 * <h2>已知代价：每帧 8~9 次 draw call</h2>
 * 分批（{@link #CHUNK_QUADS} = 32 面）是为了规避整合包里 ImmediatelyFast 的 batch 上限导致的
 * {@code Not building!}（修改记录 43.1）。代价是帽体 204 面要拆成 7 批、扇叶 1 批，光伏款再加 1 批。
 * <b>不要为了省 draw call 随手调大 CHUNK_QUADS</b>：上限没实测过，调大了可能把闪退招回来；
 * 真要优化就先在目标整合包里单独测一个安全值（43.2 R3：这一项**刻意保留**）。
 *
 * <h2>单位</h2>
 * {@code head.translateAndRotate(pose)} 之后 pose 的单位是**格**，所以四边形里的像素坐标要 /16。
 *
 * <h2>为什么画几何是 static 的</h2>
 * Curios 头饰栏里的帽子由 {@code compat.CuriosClientCompat} 的 {@code ICurioRenderer} 画，
 * 它拿不到本层实例。两边必须画出**同一顶帽子**，所以把"从 pose 出发画整顶帽子"抽成
 * {@link #renderFanHat}，两条路径都只负责把 head 变换提前压好。
 */
public class FanHatLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {

    /** 一个面 20 个 float = 4 顶点 × (x, y, z, u, v) */
    private static final int STRIDE = 20;
    /** 每批多少个面就强制 flush。32 面 = 128 顶点，远小于任何实现的 batch 上限 */
    private static final int CHUNK_QUADS = 32;

    private static final Vector3f TMP_POS = new Vector3f();
    private static final Vector3f TMP_NRM = new Vector3f();

    public FanHatLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffer, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick,
                       float ageInTicks, float netHeadYaw, float headPitch) {
        ItemStack stack = player.getItemBySlot(EquipmentSlot.HEAD);
        if (!(stack.getItem() instanceof FanHatItem)) {
            return;
        }

        pose.pushPose();
        this.getParentModel().head.translateAndRotate(pose);
        renderFanHat(pose, buffer, light, stack, ageInTicks);
        pose.popPose();
    }

    /**
     * 画整顶帽子（帽体 + 光伏板 + 扇叶），**调用方负责先压好 head 变换**。
     *
     * <p>头盔槽（本层）与 Curios 头饰栏（{@code ICurioRenderer}）共用这一份，
     * 所以两处的外观、染色、扇叶转速永远一致。
     *
     * @param pose       已经带上 head 变换的 pose
     * @param ageInTicks 实体存在时长，用来算扇叶连续转角
     */
    public static void renderFanHat(PoseStack pose, MultiBufferSource buffer, int light,
                                    ItemStack stack, float ageInTicks) {
        boolean solar = stack.getItem() == com.example.createphotonics.item.ModItems.SOLAR_FAN_HAT.get();

        int tint = FanHatItem.tintOf(stack);
        drawQuads(buffer, pose, solar ? SolarFanHatGeometry.HAT : FanHatGeometry.HAT,
                light, solar ? SolarFanHatGeometry.TEXTURE : FanHatGeometry.TEXTURE, tint);

        if (solar) {
            // 光伏板用第二张贴图：逐面分桶，单独一批
            drawQuads(buffer, pose, SolarFanHatGeometry.HAT_TEX1,
                    light, SolarFanHatGeometry.TEXTURE_TEX1, tint);
        }

        // 扇叶：绕 bbmodel 的 pivot 转；角度 = 起始倾角 + 连续角速度（不插值关键帧）
        float degPerTick = FanHatGeometry.FAN_DEG_PER_SEC / 20.0F;
        float yawDeg = FanHatGeometry.FAN_START_Z + ageInTicks * degPerTick;
        float px = FanHatGeometry.FAN_PIVOT_X / 16.0F;
        float py = FanHatGeometry.FAN_PIVOT_Y / 16.0F;
        float pz = FanHatGeometry.FAN_PIVOT_Z / 16.0F;

        pose.pushPose();
        pose.translate(px, py, pz);
        pose.mulPose(new Quaternionf().rotationZYX(
                (float) Math.toRadians(yawDeg),
                (float) Math.toRadians(FanHatGeometry.FAN_START_Y),
                (float) Math.toRadians(FanHatGeometry.FAN_START_X)));
        pose.translate(-px, -py, -pz);
        // 扇叶**不染色**：按用户口径保持金属灰
        drawQuads(buffer, pose, solar ? SolarFanHatGeometry.FAN : FanHatGeometry.FAN,
                light, solar ? SolarFanHatGeometry.TEXTURE : FanHatGeometry.TEXTURE, FanHatItem.NO_TINT);
        pose.popPose();
    }

    /**
     * 分批把四边形发出去：每批重新 {@code getBuffer} 并 {@code endBatch}。
     *
     * <p>法线由前三个顶点叉乘（生成器保证"从外看逆时针"），光照方向与原版一致。
     * 顶点/法线都自己乘矩阵后写裸坐标 —— 不用 {@code addVertex(Pose, ...)} 重载。
     */
    private static void drawQuads(MultiBufferSource buffer, PoseStack pose, float[] quads,
                                  int light, net.minecraft.resources.ResourceLocation texture, int rgb) {
        if (quads.length < STRIDE) {
            return;
        }
        RenderType renderType = RenderType.entityCutoutNoCull(texture);
        int cr = (rgb >> 16) & 0xFF;
        int cg = (rgb >> 8) & 0xFF;
        int cb = rgb & 0xFF;
        PoseStack.Pose last = pose.last();
        int total = quads.length / STRIDE;

        for (int start = 0; start < total; start += CHUNK_QUADS) {
            VertexConsumer vc = buffer.getBuffer(renderType);
            int end = Math.min(total, start + CHUNK_QUADS);
            for (int q = start; q < end; q++) {
                int i = q * STRIDE;
                float x0 = quads[i];
                float y0 = quads[i + 1];
                float z0 = quads[i + 2];
                float x1 = quads[i + 5];
                float y1 = quads[i + 6];
                float z1 = quads[i + 7];
                float x2 = quads[i + 10];
                float y2 = quads[i + 11];
                float z2 = quads[i + 12];

                // 法线用标量叉乘算，**不 new Vec3**：这是每帧 200+ 面的热路径，
                // 原来每面 3 个 Vec3 在 60 fps 下等于 ~37k 次分配/秒（修改记录 43.2 R1）。
                // ⚠ 这条是 0.5.1 线修过的红线；0.5.3 从 0.5.0 重建时曾丢失，已回补（§49）。
                float e1x = x1 - x0;
                float e1y = y1 - y0;
                float e1z = z1 - z0;
                float e2x = x2 - x0;
                float e2y = y2 - y0;
                float e2z = z2 - z0;
                float nx = e1y * e2z - e1z * e2y;
                float ny = e1z * e2x - e1x * e2z;
                float nz = e1x * e2y - e1y * e2x;
                float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (len > 1.0E-6F) {
                    nx /= len;
                    ny /= len;
                    nz /= len;
                } else {
                    nx = 0.0F;
                    ny = 0.0F;
                    nz = 0.0F;
                }
                last.normal().transform(nx, ny, nz, TMP_NRM);

                for (int v = 0; v < 4; v++) {
                    int o = i + v * 5;
                    last.pose().transformPosition(quads[o] / 16.0F, quads[o + 1] / 16.0F,
                            quads[o + 2] / 16.0F, TMP_POS);
                    vc.addVertex(TMP_POS.x(), TMP_POS.y(), TMP_POS.z())
                            .setColor(cr, cg, cb, 255)
                            .setUv(quads[o + 3], quads[o + 4])
                            .setOverlay(OverlayTexture.NO_OVERLAY)
                            .setLight(light)
                            .setNormal(TMP_NRM.x(), TMP_NRM.y(), TMP_NRM.z());
                }
            }
            // 主动收掉这一批：不把 builder 留给别人，也不依赖它的生命周期
            if (buffer instanceof MultiBufferSource.BufferSource bs) {
                bs.endBatch(renderType);
            }
        }
    }
}

package com.example.createphotonics.client;

import com.example.createphotonics.block.SmallMotorBlock;
import com.example.createphotonics.block.SmallMotorBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 小电机的渲染器：静态主体 + 会转的传动轴，六向。
 *
 * <h2>为什么整台机器都走渲染器</h2>
 * 模型 35 个元素全是<b>自由顶点 mesh</b>（带非 0/±45 的旋转），做不成 vanilla 块模型；
 * 而且它 1×1×2、必然跨格，走区块网格会与邻格穿插。所以方块本体是
 * {@code neoforge:empty}，几何全在这里画。
 *
 * <h2>六个朝向</h2>
 * 模型按"出轴朝 −Z"烘制。{@link SmallMotorBlock#applyFacing} 绕方块中心
 * {@code (0.5, 0.5, 0.5)} 把它转到 {@code facing} —— 中心必须含 y=0.5，
 * 否则 UP/DOWN 会被甩出一格（YKK 只用水平四向，取 {@code (0.5, 0, 0.5)} 才成立）。
 *
 * <h2>传动轴</h2>
 * 角度用 {@link KineticBlockEntityRenderer#getAngleForBe}（与同网络其它传动件同相位），
 * 绕轴心 {@code (0.5, 0.5, 0)} 的局部 Z 轴旋转；符号按
 * {@link SmallMotorBlock#shaftAngleSignOf} 取，写反只会"与相邻传动杆反向"，不报错。
 *
 * <p><b>它返回弧度，不是角度。</b>喂给 {@code rotationDegrees} 不会报错，
 * 只会让轴慢 180/π ≈ 57.3 倍 —— 与 YKK 那个是同一个坑，修的时候两边要一起改。
 */
@OnlyIn(Dist.CLIENT)
public class SmallMotorRenderer implements BlockEntityRenderer<SmallMotorBlockEntity> {

    private final RandomSource random = RandomSource.create();

    public SmallMotorRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(SmallMotorBlockEntity be, float partialTicks, PoseStack poseStack,
                       MultiBufferSource buffers, int light, int overlay) {
        BakedModel body = SmallMotorModels.body();
        if (body == null) {
            return;                       // 资源缺失：不画，也不刷屏日志（见 SmallMotorModels）
        }
        int packedLight = net.minecraft.client.renderer.LevelRenderer.getLightColor(
                be.getLevel(), be.getBlockPos());

        BlockState state = be.getBlockState();
        Direction facing = state.getValue(SmallMotorBlock.FACING);

        poseStack.pushPose();
        SmallMotorBlock.applyFacing(poseStack, facing);

        draw(body, poseStack, buffers, packedLight, overlay);

        BakedModel shaft = SmallMotorModels.shaft();
        if (shaft != null) {
            // getAngleForBe 返回**弧度**（不是角度），所以这里配 rotation(radians)。
            // 写成 rotationDegrees 不报错、不崩，只是轴慢 180/π ≈ 57.3 倍。
            float radians = KineticBlockEntityRenderer.getAngleForBe(be, be.getBlockPos(), facing.getAxis())
                    * SmallMotorBlock.shaftAngleSignOf(facing);
            poseStack.pushPose();
            // 轴在模型里沿 Z 穿过 (0.5, 0.5)，z ∈ [−0.5, 0.5]；绕 (0.5,0.5,0) 转即可
            poseStack.translate(0.5, 0.5, 0.0);
            poseStack.mulPose(Axis.ZP.rotation(radians));
            poseStack.translate(-0.5, -0.5, 0.0);
            draw(shaft, poseStack, buffers, packedLight, overlay);
            poseStack.popPose();
        }

        poseStack.popPose();
    }

    /** 把一个已烘焙模型的所有面塞进当前 buffer（带 pose） */
    private void draw(BakedModel model, PoseStack poseStack, MultiBufferSource buffers,
                      int light, int overlay) {
        var buffer = buffers.getBuffer(RenderType.cutout());
        var pose = poseStack.last();
        for (Direction d : Direction.values()) {
            for (var quad : model.getQuads(null, d, random)) {
                buffer.putBulkData(pose, quad, 1.0F, 1.0F, 1.0F, 1.0F, light, overlay);
            }
        }
        for (var quad : model.getQuads(null, null, random)) {
            buffer.putBulkData(pose, quad, 1.0F, 1.0F, 1.0F, 1.0F, light, overlay);
        }
    }

    @Override
    public boolean shouldRenderOffScreen(SmallMotorBlockEntity be) {
        return false;
    }

    @Override
    public int getViewDistance() {
        return 96;
    }
}

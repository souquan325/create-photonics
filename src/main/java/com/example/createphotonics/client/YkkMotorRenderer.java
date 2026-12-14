package com.example.createphotonics.client;

import com.example.createphotonics.block.YkkMotorBlock;
import com.example.createphotonics.block.YkkMotorBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * YKK 电机的渲染器：静态主体 + 会转的传动轴。
 *
 * <h2>为什么整台机器都走渲染器，而不是"块模型 + 渲染器"</h2>
 * <ul>
 *   <li>模型 21 个元素带旋转、且角度全在 JSON 白名单外，根本做不成 vanilla 块模型</li>
 *   <li>模型 1×1.625×2，必然在 y/z 两个方向溢出所在方块，走区块网格会与邻格穿插</li>
 *   <li>传动轴要跟着 Create 的转速转</li>
 * </ul>
 * 所以方块本体用 {@code neoforge:empty}（什么都不画），几何全部在这里画。
 *
 * <h2>传动轴的角度</h2>
 * 用 Create 的 {@link KineticBlockEntityRenderer#getAngleForBe}，而不是自己积分速度：
 * 这样与同一网络里的其它传动件<b>同相位</b>，不会出现"转速对、相位差半圈"。
 * 轴心按 Create 的约定取 (0.5, 0.5)。
 *
 * <p><b>它返回弧度，不是角度。</b>这是本渲染器历史上真踩过的坑：把返回值直接喂给
 * {@code rotationDegrees} 既不报错也不崩，只是轴慢 57.3 倍，看起来"在转但和传动杆对不上"。
 *
 * <h2>光照</h2>
 * 整块模型只取一次 {@code LevelRenderer.getLightColor}（模型跨两格，逐顶点采样收益不大）。
 * 这是本实现的已知妥协：远端那一格的光照会跟随主方块。
 */
@OnlyIn(Dist.CLIENT)
public class YkkMotorRenderer implements BlockEntityRenderer<YkkMotorBlockEntity> {

    private final RandomSource random = RandomSource.create();

    public YkkMotorRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(YkkMotorBlockEntity be, float partialTicks, PoseStack poseStack,
                       MultiBufferSource buffers, int light, int overlay) {
        BakedModel body = YkkMotorModels.body();
        if (body == null) {
            return;                       // 资源缺失：不画，也不刷屏日志（见 YkkMotorModels）
        }
        int packedLight = net.minecraft.client.renderer.LevelRenderer.getLightColor(
                be.getLevel(), be.getBlockPos());

        BlockState state = be.getBlockState();
        Direction facing = state.getValue(YkkMotorBlock.FACING);

        // 整台机器绕 Y 转到 facing（模型是按"出轴朝北"烘的；方块模型是 empty，朝向只在渲染里体现）
        poseStack.pushPose();
        poseStack.translate(0.5, 0.0, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(YkkMotorBlock.renderYawOf(facing)));
        poseStack.translate(-0.5, 0.0, -0.5);

        // 静态主体
        draw(body, poseStack, buffers, packedLight, overlay);

        // 传动轴：绕自身轴心 (0.5, 0.5) 按 Create 的角度旋转。
        // 角度要按"世界上的那个轴"取，再乘上局部 +Z 与世界轴同向与否的符号，
        // 否则朝东/朝南时轴会反转（与相邻传动杆相位相反）。
        //
        // **单位陷阱**：`getAngleForBe` 返回的是**弧度**（反汇编确认：
        // `(renderTime*speed*3/10 + offset) % 360` 之后又 `/180*PI`），
        // 而 `rotationDegrees` 收的是**角度**。写成 rotationDegrees(rad) 不会报错、
        // 也不会崩，只是轴慢 180/π ≈ 57.3 倍 —— 表现为"轴在转，但和旁边的传动杆明显对不上"。
        // 所以这里用 rotation(弧度)，不要用 rotationDegrees。
        BakedModel shaft = YkkMotorModels.shaft();
        if (shaft != null) {
            float radians = KineticBlockEntityRenderer.getAngleForBe(be, be.getBlockPos(), facing.getAxis())
                    * YkkMotorBlock.shaftAngleSignOf(facing);
            poseStack.pushPose();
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
    public boolean shouldRenderOffScreen(YkkMotorBlockEntity be) {
        return false;
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    /** 供 {@link YkkMotorModels} 复位时清理引用（两个类都在客户端，避免循环依赖） */
    static ModelResourceLocation bodyLocation() {
        return YkkMotorModels.BODY;
    }
}

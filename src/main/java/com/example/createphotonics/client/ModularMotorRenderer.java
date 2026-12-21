package com.example.createphotonics.client;

import com.example.createphotonics.block.ModularMotorBlock;
import com.example.createphotonics.block.ModularMotorBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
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
 * 模块化电机的渲染器：只画**会动/会变**的部分 —— 传动杆（跟转速转）与升级叠层
 * （动力线圈 / 容量 1 级 / 容量 2 级）。静态主体走 vanilla JSON（{@code modular_motor_base}），
 * 由区块网格烘焙，不在渲染器里重复画。
 *
 * <p>朝向：方块模型按"朝北"烘制，blockstate 用 {@code y=90/180/270} 旋转；
 * 这里的 BER 用同一个角度（{@code 180 - facing.toYRot()}，与 {@link YkkMotorRenderer} 一致），
 * 保证叠层与主体、传动杆与主体严丝合缝。
 *
 * <p>传动轴角度用 {@link KineticBlockEntityRenderer#getAngleForBe}（返回**弧度**），
 * 再用 {@code Axis.ZP.rotation(radians)}；轴心 (0.5, 0.5)；朝向符号同 YKK。
 */
@OnlyIn(Dist.CLIENT)
public class ModularMotorRenderer implements BlockEntityRenderer<ModularMotorBlockEntity> {

    private final RandomSource random = RandomSource.create();

    public ModularMotorRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(ModularMotorBlockEntity be, float partialTicks, PoseStack poseStack,
                       MultiBufferSource buffers, int light, int overlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.getValue(ModularMotorBlock.FACING);
        int packedLight = LevelRenderer.getLightColor(be.getLevel(), be.getBlockPos());

        poseStack.pushPose();
        // 与 blockstate 变体一致：水平 y=90/180/270；竖直 down: x=90、up: x=270。
        // （JSON 的 x/y 旋转在 PoseStack 里对应 Axis.XP/YP 的**负**角度）
        poseStack.translate(0.5, 0.5, 0.5);
        if (facing.getAxis().isVertical()) {
            poseStack.mulPose(Axis.XP.rotationDegrees(facing == Direction.UP ? 90.0F : -90.0F));
        } else {
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - facing.toYRot()));
        }
        poseStack.translate(-0.5, -0.5, -0.5);

        // 端面（前框 + 斜网）：串联时只有整串两端显示，内部接头由 BE 的 endFacingVisible/endOppositeVisible 关掉
        if (be.showEndFacing()) {
            BakedModel end = ModularMotorModels.endNorth();
            if (end != null) {
                draw(end, poseStack, buffers, packedLight, overlay);
            }
        }
        if (be.showEndOpposite()) {
            BakedModel end = ModularMotorModels.endSouth();
            if (end != null) {
                draw(end, poseStack, buffers, packedLight, overlay);
            }
        }

        // 升级叠层（每台自己的升级状态）
        BakedModel power = be.hasPowerModule() ? ModularMotorModels.power() : null;
        if (power != null) {
            draw(power, poseStack, buffers, packedLight, overlay);
        }
        int capacityModules = be.capacityModules();
        BakedModel capacity = capacityModules >= 2 ? ModularMotorModels.capacity2()
                : capacityModules == 1 ? ModularMotorModels.capacity1() : null;
        if (capacity != null) {
            draw(capacity, poseStack, buffers, packedLight, overlay);
        }

        // 传动杆：绕自身轴心 (0.5, 0.5) 按 Create 的角度旋转（弧度 → rotation）
        BakedModel shaft = ModularMotorModels.shaft();
        if (shaft != null) {
            float radians = KineticBlockEntityRenderer.getAngleForBe(be, be.getBlockPos(), facing.getAxis())
                    * shaftAngleSignOf(facing);
            poseStack.pushPose();
            poseStack.translate(0.5, 0.5, 0.0);
            poseStack.mulPose(Axis.ZP.rotation(radians));
            poseStack.translate(-0.5, -0.5, 0.0);
            draw(shaft, poseStack, buffers, packedLight, overlay);
            poseStack.popPose();
        }

        poseStack.popPose();
    }

    /**
     * 轴是在旋转后的局部坐标系里绕局部 +Z 转的；世界轴与局部 +Z 同向与否决定符号（同 YKK）。
     * 竖直时：down 的局部 +Z 转到世界 +Y（+1）、up 转到 −Y（−1）。
     */
    public static float shaftAngleSignOf(Direction facing) {
        return switch (facing) {
            case NORTH, WEST, DOWN -> 1.0F;
            case SOUTH, EAST, UP -> -1.0F;
        };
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
    public boolean shouldRenderOffScreen(ModularMotorBlockEntity be) {
        return false;
    }

    @Override
    public int getViewDistance() {
        return 96;
    }
}

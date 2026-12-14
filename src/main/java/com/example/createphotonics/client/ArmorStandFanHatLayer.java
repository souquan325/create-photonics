package com.example.createphotonics.client;

import com.example.createphotonics.item.FanHatItem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.ArmorStandArmorModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;

/**
 * 盔甲架头顶的鸭舌帽（0.6.1 §57）。
 *
 * <p>玩家头上的帽子由 {@link FanHatLayer} 画，但那条层只注册在 {@code PlayerRenderer} 上，
 * 盔甲架走的是 {@code ArmorStandRenderer}，所以放上去以后什么都没有。
 * 原版盔甲层对帽子又已经被 {@code FanHatClient#onRegisterClientExtensions} 换成了
 * "无方块的空模型"，也不会画出方盒子 —— 结果就是完全不可见。
 *
 * <p>处理方式与玩家一致：只在盔甲架自己的渲染器上加一条层，用
 * {@code getParentModel().head.translateAndRotate(pose)} 压好头部变换后调用
 * {@link FanHatLayer#renderFanHat}，几何、染色、扇叶转速全部复用同一份。
 *
 * <p>注意 {@code head} 的 pivot 在 {@code ArmorStandArmorModel} 里是 {@code (0,1,0)}
 * （玩家是 {@code (0,0,0)}），所以帽子会整体低 1/16 格 —— 这正好贴着盔甲架那根
 * 2x7x2 的小头柱，不需要额外补偿；如果以后实机看觉得偏高/偏低，只改这里的 translate。
 */
public class ArmorStandFanHatLayer
        extends RenderLayer<ArmorStand, ArmorStandArmorModel> {

    public ArmorStandFanHatLayer(RenderLayerParent<ArmorStand, ArmorStandArmorModel> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffer, int light, ArmorStand stand,
                       float limbSwing, float limbSwingAmount, float partialTick,
                       float ageInTicks, float netHeadYaw, float headPitch) {
        ItemStack stack = stand.getItemBySlot(EquipmentSlot.HEAD);
        if (!(stack.getItem() instanceof FanHatItem)) {
            return;
        }
        pose.pushPose();
        this.getParentModel().head.translateAndRotate(pose);
        FanHatLayer.renderFanHat(pose, buffer, light, stack, ageInTicks);
        pose.popPose();
    }
}

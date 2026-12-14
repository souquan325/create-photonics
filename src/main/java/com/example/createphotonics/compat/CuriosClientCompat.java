package com.example.createphotonics.compat;

import com.example.createphotonics.PhotonicsMod;
import com.example.createphotonics.client.FanHatLayer;
import com.example.createphotonics.item.FanHatItem;
import com.example.createphotonics.item.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * 客户端：帽子放在 Curios 头饰栏时**也画出来**（否则只有 buff，人头上没东西）。
 *
 * <p>几何与变换完全复用 {@link FanHatLayer#renderFanHat}，所以头饰栏里的帽子和头盔槽里的
 * 长得一模一样（同样染色、同样扇叶转速）。唯一多出来的一条判断是<b>去重</b>：
 * 头盔槽里已经有一顶时这里不画 —— 两顶帽子完全重合，画两遍只会 z-fighting。
 *
 * <p>Curios 的渲染注册必须在 {@code FMLClientSetupEvent} 之后由 Curios 自己取走，
 * 而 Curios 也在这一步收表，所以照官方写法用 {@code enqueueWork} 延到所有 setup 监听器之后。
 */
@EventBusSubscriber(modid = PhotonicsMod.MOD_ID, value = Dist.CLIENT)
public final class CuriosClientCompat {

    private CuriosClientCompat() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        if (!ModList.get().isLoaded("curios")) {
            return;
        }
        event.enqueueWork(Impl::register);
    }

    private static final class Impl {

        private static void register() {
            top.theillusivec4.curios.api.client.CuriosRendererRegistry.register(
                    ModItems.FAN_HAT.get(), HatRenderer::new);
            top.theillusivec4.curios.api.client.CuriosRendererRegistry.register(
                    ModItems.SOLAR_FAN_HAT.get(), HatRenderer::new);
        }
    }

    private static final class HatRenderer
            implements top.theillusivec4.curios.api.client.ICurioRenderer {

        @Override
        public <T extends LivingEntity, M extends EntityModel<T>> void render(
                ItemStack stack, top.theillusivec4.curios.api.SlotContext ctx, PoseStack pose,
                RenderLayerParent<T, M> parent, MultiBufferSource buffer, int light,
                float limbSwing, float limbSwingAmount, float partialTicks,
                float ageInTicks, float netHeadYaw, float headPitch) {
            EntityModel<T> model = parent.getModel();
            if (!(model instanceof HumanoidModel<?> humanoid)) {
                return;
            }
            if (!(stack.getItem() instanceof FanHatItem)) {
                return;
            }
            LivingEntity entity = ctx.entity();
            // 头盔槽那顶由 FanHatLayer 画；这里再画就是同一顶帽子叠两层
            if (entity instanceof Player player
                    && player.getItemBySlot(EquipmentSlot.HEAD).getItem() instanceof FanHatItem) {
                return;
            }

            // 只压 head 变换 —— 与 FanHatLayer 走的是**同一个**部位变换，
            // 所以头饰栏里的帽子位置/朝向和头盔槽里那顶一致。
            @SuppressWarnings("unchecked")
            HumanoidModel<T> typed = (HumanoidModel<T>) humanoid;
            pose.pushPose();
            typed.head.translateAndRotate(pose);
            FanHatLayer.renderFanHat(pose, buffer, light, stack, ageInTicks);
            pose.popPose();
        }
    }
}

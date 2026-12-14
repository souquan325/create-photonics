package com.example.createphotonics.client;

import com.example.createphotonics.PhotonicsMod;
import com.example.createphotonics.item.ModItems;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.ArmorStandRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

/**
 * 风扇鸭舌帽的客户端接线：**画真帽子 + 把原版盔甲层顶掉**。
 *
 * <h2>两件事必须成对出现</h2>
 * <ol>
 *   <li>{@link FanHatLayer} 负责画 bbmodel 的真实几何；</li>
 *   <li>{@link #getHumanoidArmorModel} 返回一个"六个骨头都在、一个方块都没有"的
 *       {@link HumanoidModel} —— 否则原版 {@code HumanoidArmorLayer} 还会再画一个
 *       贴着我们贴图的方盒子，和真帽子叠在一起。</li>
 * </ol>
 *
 * <h2>为什么空模型要六个骨头</h2>
 * {@link HumanoidModel#HumanoidModel(ModelPart)} 内部会 {@code root.getChild("head")} 之类地
 * 取七根骨头（head / hat / body / right_arm / left_arm / right_leg / left_leg），
 * 少一根直接抛 {@code IllegalStateException}。所以不是"给个空 mesh"，而是"给六根没有方块的空骨头"。
 *
 * <h2>给所有皮肤都加层</h2>
 * {@code PlayerRenderer} 按皮肤（经典 / 纤细）各有一个实例，只给其中一个加层会出现
 * "换个皮肤帽子就没了"。所以遍历 {@link EntityRenderersEvent.AddLayers#getSkins()}。
 */
@EventBusSubscriber(modid = PhotonicsMod.MOD_ID, value = Dist.CLIENT)
public final class FanHatClient {

    /** 懒加载并缓存：这个模型每帧都会被问一次，不能每次重建 */
    private static HumanoidModel<?> emptyArmorModel;

    private FanHatClient() {
    }

    @SubscribeEvent
    public static void onAddLayers(EntityRenderersEvent.AddLayers event) {
        for (PlayerSkin.Model skin : event.getSkins()) {
            PlayerRenderer renderer = event.getSkin(skin);
            if (renderer != null) {
                renderer.addLayer(new FanHatLayer(renderer));
            }
        }
        // 盔甲架：玩家那条层只挂在 PlayerRenderer 上，盔甲架需要单独一条（0.6.1）
        ArmorStandRenderer standRenderer = event.getRenderer(EntityType.ARMOR_STAND);
        if (standRenderer != null) {
            standRenderer.addLayer(new ArmorStandFanHatLayer(standRenderer));
        }
    }

    /**
     * **把"我们那份额外移速"从 FOV 里扣掉**。
     *
     * <p>原版 FOV 直接按 {@code MOVEMENT_SPEED} 属性算；而凉爽/着凉正是用属性修正实现
     * （物理上正确），所以效果一抖动，玩家视角 FOV 就跟着抽搐。
     *
     * <p>做法不是"关掉 FOV 变化"（那会把疾跑、拉弓的 FOV 一起废掉），而是**按比例修正**：
     * 原版系数是 {@code (speed / walkingSpeed + 1) / 2}，把 speed 换成"去掉我们那一份"的值
     * 算出 {@code F'}，再乘 {@code F'/F} —— 其它乘性因素全部保留。
     */
    /**
     * 帽子 tooltip 里加一行**静态**的 buff 状态。
     *
     * <p>为什么不用 HUD 图标：效果已经设成 `visible=false`（无粒子）+ `showIcon=false`
     * （无图标）—— 因为图标/粒子会随效果刷新而闪。tooltip 是玩家主动看才出现的静态文本，
     * 不会闪，还能告诉你"现在到底有没有生效"。
     *
     * <p>用 {@code ItemTooltipEvent}：普通 {@code appendHoverText} 拿不到 Player。
     */
    @SubscribeEvent
    public static void onItemTooltip(net.neoforged.neoforge.event.entity.player.ItemTooltipEvent event) {
        if (!(event.getItemStack().getItem() instanceof com.example.createphotonics.item.FanHatItem)) {
            return;
        }
        net.minecraft.world.entity.player.Player player = event.getEntity();
        if (player == null) {
            return;
        }
        if (player.hasEffect(com.example.createphotonics.effect.ModEffects.COOL)) {
            event.getToolTip().add(net.minecraft.network.chat.Component
                    .translatable("tooltip.create_photonics.fan_hat.buff_cool")
                    .withStyle(net.minecraft.ChatFormatting.AQUA));
        }
        if (player.hasEffect(com.example.createphotonics.effect.ModEffects.CHILL)) {
            event.getToolTip().add(net.minecraft.network.chat.Component
                    .translatable("tooltip.create_photonics.fan_hat.buff_chill")
                    .withStyle(net.minecraft.ChatFormatting.RED));
        }
    }
    @SubscribeEvent
    public static void onComputeFov(net.neoforged.neoforge.client.event.ComputeFovModifierEvent event) {
        net.minecraft.world.entity.player.Player player = event.getPlayer();
        float pct = 0.0F;
        boolean any = false;
        if (player.hasEffect(com.example.createphotonics.effect.ModEffects.COOL)) {
            pct += com.example.createphotonics.effect.ModEffects.COOL_MOVE;
            any = true;
        }
        if (player.hasEffect(com.example.createphotonics.effect.ModEffects.CHILL)) {
            pct += com.example.createphotonics.effect.ModEffects.CHILL_MOVE;
            any = true;
        }
        if (!any || pct <= -0.999F) {
            return;
        }
        double speed = player.getAttributeValue(
                net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        float base = player.getAbilities().getWalkingSpeed();
        double adjusted = speed / (1.0 + pct);
        if (speed <= 1.0E-4 || base <= 1.0E-4 || adjusted <= 0.0) {
            return;
        }
        float fActual = (float) (speed / base + 1.0) / 2.0F;
        float fAdjusted = (float) (adjusted / base + 1.0) / 2.0F;
        if (fActual <= 1.0E-4) {
            return;
        }
        event.setNewFovModifier(event.getFovModifier() * (fAdjusted / fActual));
    }
    /**
     * 物品栏图标按染色着色（tintindex 0）。
     *
     * <p><b>必须补 alpha</b>：`ItemColor` 的返回值按 0xAARRGGBB 解释，
     * 只给 0xRRGGBB（alpha=0）会让整个图标**变成全透明** —— 表现就是"物品栏里一片空白"，
     * 而且染色与不染色都一样（因为未染色时我原本返回 0xFFFFFF，同样 alpha=0）。
     * 未染色时 `0xFFFFFF | 0xFF000000 = -1`，正好是原版"不着色"的约定值。
     */
    @SubscribeEvent
    public static void onRegisterItemColors(net.neoforged.neoforge.client.event.RegisterColorHandlersEvent.Item event) {
        event.register((stack, tintIndex) -> tintIndex == 0
                        ? (com.example.createphotonics.item.FanHatItem.tintOf(stack) | 0xFF000000) : -1,
                ModItems.FAN_HAT.get(), ModItems.SOLAR_FAN_HAT.get());
    }

    @SubscribeEvent
    public static void onRegisterClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            @Override
            public HumanoidModel<?> getHumanoidArmorModel(LivingEntity entity, ItemStack stack,
                                                          EquipmentSlot slot, HumanoidModel<?> original) {
                return emptyArmorModel();
            }
        }, ModItems.FAN_HAT.get(), ModItems.SOLAR_FAN_HAT.get());
    }

    /**
     * 七根骨头齐全、但都不带方块的人形模型。
     *
     * <p>{@code CubeListBuilder.create()} 就是"零个方块"，所以这个模型渲染时
     * 一个顶点都不会发出 —— 正好用来顶掉原版盔甲层。
     */
    private static HumanoidModel<?> emptyArmorModel() {
        if (emptyArmorModel == null) {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            for (String bone : new String[]{
                    "head", "hat", "body", "right_arm", "left_arm", "right_leg", "left_leg"}) {
                root.addOrReplaceChild(bone, CubeListBuilder.create(), PartPose.ZERO);
            }
            LayerDefinition definition = LayerDefinition.create(mesh, 64, 64);
            emptyArmorModel = new HumanoidModel<>(definition.bakeRoot());
        }
        return emptyArmorModel;
    }

    /** 供调试/将来用：拿到玩家当前是否戴着帽子（客户端） */
    public static boolean isWearing(AbstractClientPlayer player) {
        return player.getItemBySlot(EquipmentSlot.HEAD).getItem() == ModItems.FAN_HAT.get();
    }

    /** 避免 unused 警告：模型类型在 layer 的泛型里用得到 */
    @SuppressWarnings("unused")
    private static Class<?> layerModelType() {
        return PlayerModel.class;
    }
}

package com.example.createphotonics.item;

import com.example.createphotonics.PhotonicsMod;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * 风扇鸭舌帽的盔甲材质：**零防御**，只借 {@link ArmorItem} 的"戴在头上"这套机制。
 *
 * <h2>1.21.1 的贴图路径是老的</h2>
 * {@code ArmorMaterial.Layer(assetName)} 会被解析成
 * {@code textures/models/armor/<assetName>_layer_1.png}（源码 {@code Layer#resolveTexture}）。
 * 所以这里的 assetName 必须和生成器导出的文件名对上：{@code fan_hat} →
 * {@code textures/models/armor/fan_hat_layer_1.png}。
 * 同目录下**没有** {@code _layer_2}：这一条只用于头盔槽，而 {@code _layer_2} 是护腿用的。
 *
 * <h2>为什么防御全 0</h2>
 * 它是帽子不是头盔。防御 0 时 {@code ArmorItem#getDefaultAttributeModifiers} 加的是空集合，
 * 不会偷偷给玩家 1 点护甲。
 */
public final class ModArmorMaterials {

    public static final DeferredHolder<ArmorMaterial, ArmorMaterial> FAN_HAT =
            PhotonicsMod.ARMOR_MATERIALS.register("fan_hat", () -> new ArmorMaterial(
                    // defense：全 0（帽子不是护甲）
                    Map.of(),
                    0,                                   // enchantmentValue：不可附魔
                    SoundEvents.ARMOR_EQUIP_LEATHER,     // 穿戴音
                    () -> Ingredient.EMPTY,              // 不可修理
                    List.of(new ArmorMaterial.Layer(
                            ResourceLocation.fromNamespaceAndPath(PhotonicsMod.MOD_ID, "fan_hat"))),
                    0.0F,                                // toughness
                    0.0F                                 // knockbackResistance
            ));

    private ModArmorMaterials() {
    }

    /** 光伏款：材质本身与普通款相同（真正的差别在物品行为与几何），单列一个便于将来改 */
    public static final DeferredHolder<ArmorMaterial, ArmorMaterial> SOLAR_FAN_HAT =
            PhotonicsMod.ARMOR_MATERIALS.register("solar_fan_hat", () -> new ArmorMaterial(
                    Map.of(), 0, SoundEvents.ARMOR_EQUIP_LEATHER, () -> Ingredient.EMPTY,
                    List.of(new ArmorMaterial.Layer(
                            ResourceLocation.fromNamespaceAndPath(PhotonicsMod.MOD_ID, "fan_hat"))),
                    0.0F, 0.0F));

    /** 只为了让类初始化（= 上面的 register 执行）—— 必须在 ARMOR_MATERIALS.register(modBus) 之前调用 */
    public static void touch() {
        // 空方法体：调用本身就会触发静态初始化
    }

    /** 方便别处拿到 {@code Holder<ArmorMaterial>} 而不用 import DeferredHolder */
    public static Holder<ArmorMaterial> fanHat() {
        return FAN_HAT;
    }
}

package com.example.createphotonics.recipe;

import com.example.createphotonics.item.FanHatItem;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.Level;

/**
 * 给风扇鸭舌帽染色 / 洗色。
 *
 * <h2>两条规则合在一个配方里</h2>
 * <ul>
 *   <li><b>染料 + 帽子</b> → 同款帽子，染成该染料色（已有颜色**被覆盖**，所以异色之间可以直接互染）；</li>
 *   <li><b>水桶 + 帽子</b> → 同款帽子，洗回原色，桶原样退回（{@link #getRemainingItems}）。</li>
 * </ul>
 *
 * <h2>颜色怎么存</h2>
 * 存 **RGB 整数**（{@link FanHatItem#setTint}），不存 {@code DyeColor}：
 * 染色真正需要的只是三个通道的倍率；染料 → RGB 用 {@code DyeColor#getTextureDiffuseColor()}
 * （与游戏里皮革盔甲染色同一套数值）。
 *
 * <h2>只染帽体</h2>
 * 渲染时只有帽体的四边形乘这个颜色；扇叶固定 {@link FanHatItem#NO_TINT}（金属灰）。
 */
public class FanHatDyeRecipe extends CustomRecipe {

    public static final SimpleCraftingRecipeSerializer<FanHatDyeRecipe> SERIALIZER =
            new SimpleCraftingRecipeSerializer<>(FanHatDyeRecipe::new);

    public FanHatDyeRecipe(CraftingBookCategory category) {
        super(category);
    }

    /** 输入解析结果 */
    private record Inputs(ItemStack hat, int rgb, boolean water) {
        static final Inputs NONE = new Inputs(ItemStack.EMPTY, FanHatItem.NO_TINT, false);

        boolean valid() {
            return !hat.isEmpty() && (water || rgb != FanHatItem.NO_TINT);
        }
    }

    private static Inputs parse(CraftingInput input) {
        ItemStack hat = ItemStack.EMPTY;
        int rgb = FanHatItem.NO_TINT;
        boolean water = false;
        boolean hasDye = false;
        for (int i = 0; i < input.size(); i++) {
            ItemStack s = input.getItem(i);
            if (s.isEmpty()) {
                continue;
            }
            if (s.getItem() instanceof FanHatItem) {
                if (!hat.isEmpty()) {
                    return Inputs.NONE;
                }
                hat = s;
            } else if (s.getItem() instanceof DyeItem dyeItem) {
                if (hasDye) {
                    return Inputs.NONE;
                }
                DyeColor color = dyeItem.getDyeColor();
                rgb = color.getTextureDiffuseColor() & 0xFFFFFF;
                hasDye = true;
            } else if (s.is(Items.WATER_BUCKET)) {
                if (water) {
                    return Inputs.NONE;
                }
                water = true;
            } else {
                return Inputs.NONE;
            }
        }
        if (hasDye && water) {
            return Inputs.NONE;                      // 同时给染料和水桶：意图不明
        }
        Inputs result = new Inputs(hat, rgb, water);
        return result.valid() ? result : Inputs.NONE;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return !parse(input).hat.isEmpty();
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        Inputs in = parse(input);
        if (in.hat.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack out = new ItemStack(in.hat.getItem());
        FanHatItem.setTint(out, in.water ? FanHatItem.NO_TINT : in.rgb);
        return out;
    }

    /** 水桶洗色时把空桶退回原来那一格 */
    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        NonNullList<ItemStack> remaining = NonNullList.withSize(input.size(), ItemStack.EMPTY);
        for (int i = 0; i < input.size(); i++) {
            if (input.getItem(i).is(Items.WATER_BUCKET)) {
                remaining.set(i, new ItemStack(Items.BUCKET));
            }
        }
        return remaining;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return SERIALIZER;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }
}
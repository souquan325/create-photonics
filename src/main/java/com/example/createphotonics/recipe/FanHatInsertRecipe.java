package com.example.createphotonics.recipe;

import com.example.createphotonics.PhotonicsConfig;
import com.example.createphotonics.item.AaCellItem;
import com.example.createphotonics.item.FanHatItem;
import com.example.createphotonics.item.FanHatState;
import com.example.createphotonics.item.ModItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.Level;

/**
 * 合成栏：<b>空帽子 + 5 号电池 → 装上电池的帽子</b>。
 *
 * <h2>为什么必须是 {@link CustomRecipe} 而不是普通无序合成</h2>
 * 普通配方只能吐出一个固定物品，而这里要把**电池里现有的电量**搬进帽子的组件。
 * {@code CustomRecipe} 能读 {@link CraftingInput}，在 {@link #assemble} 里按需构造结果。
 *
 * <h2>为什么帽子已有电池时拒绝</h2>
 * 否则就是"免费加电"：一顶快没电的帽子再塞一颗电池，直接变满。
 * 这条判断在 {@link #matches} 里，配方根本不会匹配上。
 *
 * <h2>电量口径</h2>
 * 帽子拿到的电量 = 电池当前电量（{@link AaCellItem#energyOf}）。电池"没有组件"时算满电，
 * 所以刚合成的电池塞进去就是 {@code capacity}。
 */
public class FanHatInsertRecipe extends CustomRecipe {

    public static final SimpleCraftingRecipeSerializer<FanHatInsertRecipe> SERIALIZER =
            new SimpleCraftingRecipeSerializer<>(FanHatInsertRecipe::new);

    public FanHatInsertRecipe(CraftingBookCategory category) {
        super(category);
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        ItemStack hat = ItemStack.EMPTY;
        ItemStack cell = ItemStack.EMPTY;
        for (int i = 0; i < input.size(); i++) {
            ItemStack s = input.getItem(i);
            if (s.isEmpty()) {
                continue;
            }
            if (s.getItem() instanceof FanHatItem) {
                if (!hat.isEmpty()) {
                    return false;                 // 两顶帽子：不匹配
                }
                hat = s;
            } else if (s.getItem() instanceof AaCellItem) {
                if (!cell.isEmpty()) {
                    return false;                 // 两颗电池：不匹配
                }
                cell = s;
            } else {
                return false;                     // 有无关物品
            }
        }
        if (hat.isEmpty() || cell.isEmpty()) {
            return false;
        }
        if (FanHatState.of(hat).hasBattery()) {
            return false;                         // 已经有电池：拒绝（防免费加电）
        }
        return AaCellItem.energyOf(cell) > 0;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        ItemStack hat = ItemStack.EMPTY;
        int energy = 0;
        for (int i = 0; i < input.size(); i++) {
            ItemStack s = input.getItem(i);
            if (s.getItem() instanceof FanHatItem) {
                hat = s;
            } else if (s.getItem() instanceof AaCellItem) {
                energy = AaCellItem.energyOf(s);
            }
        }
        if (hat.isEmpty()) {
            return ItemStack.EMPTY;
        }
        // 用输入帽子的**同一种**物品，别写死 FAN_HAT：否则光伏款一装电池就被降级成普通款
        ItemStack out = new ItemStack(hat.getItem());
        int cap = PhotonicsConfig.FAN_HAT_CAPACITY.get();
        FanHatState.set(out, FanHatState.EMPTY.withBattery(Math.min(cap, energy)));
        return out;
    }

    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        // 帽子与电池都被结果替换掉，不留剩余物
        return NonNullList.withSize(input.size(), ItemStack.EMPTY);
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return SERIALIZER;
    }

    /** 帽子 + 电池至少要两格；2×2 也够 */
    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }
}

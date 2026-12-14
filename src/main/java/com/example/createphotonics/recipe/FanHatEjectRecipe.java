package com.example.createphotonics.recipe;

import com.example.createphotonics.item.AaCellItem;
import com.example.createphotonics.item.FanHatItem;
import com.example.createphotonics.item.FanHatState;
import java.util.List;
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
 * 合成栏：<b>装了电池的帽子 → 输出一颗电池，帽子留在合成栏里（变"空"）</b>。
 *
 * <h2>怎么做到"帽子回合成栏"</h2>
 * 靠 {@link #getRemainingItems}：原版把结果取走后，会用这个列表**替换合成栏对应格子**。
 * 所以这里返回"把电池摘掉的帽子"，玩家看到的就是帽子还在原位、显示"电池：空"。
 * 这是原版"桶"那一套机制，不是 hack。
 *
 * <h2>余电去哪了</h2>
 * 输出的电池带**帽子当时的全部余电**（用户口径：随时可拆、余电回电池）。
 * 帽子自身清成 {@link FanHatState#withoutBattery()}。
 *
 * <h2>为什么随时可拆而不是"电耗尽才能拆"</h2>
 * 玩家口径是随时可拆。代价是"拆出一颗半电电池"，这正好和
 * {@link AaCellItem#energyOf} 的"没有组件 = 满电"配合：半电电池带组件，不会和满电的并堆。
 */
public class FanHatEjectRecipe extends CustomRecipe {

    public static final SimpleCraftingRecipeSerializer<FanHatEjectRecipe> SERIALIZER =
            new SimpleCraftingRecipeSerializer<>(FanHatEjectRecipe::new);

    public FanHatEjectRecipe(CraftingBookCategory category) {
        super(category);
    }

    /** 找到输入里唯一那顶"装着电池"的帽子；顺带确认没有别的物品 */
    private static ItemStack findChargedHat(CraftingInput input) {
        ItemStack hat = ItemStack.EMPTY;
        for (int i = 0; i < input.size(); i++) {
            ItemStack s = input.getItem(i);
            if (s.isEmpty()) {
                continue;
            }
            if (!(s.getItem() instanceof FanHatItem)) {
                return ItemStack.EMPTY;           // 有别的物品：不匹配
            }
            if (!hat.isEmpty()) {
                return ItemStack.EMPTY;           // 两顶帽子：不匹配
            }
            hat = s;
        }
        if (hat.isEmpty() || !FanHatState.of(hat).hasBattery()) {
            return ItemStack.EMPTY;
        }
        return hat;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return !findChargedHat(input).isEmpty();
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        ItemStack hat = findChargedHat(input);
        if (hat.isEmpty()) {
            return ItemStack.EMPTY;
        }
        return AaCellItem.createWithEnergy(FanHatState.of(hat).energy());
    }

    /**
     * 把电池摘掉的帽子放回它原来那一格 —— 其余格子留空。
     *
     * <p>注意必须**逐格**判断"哪一格是帽子"，不能假定第 0 格：玩家可能把它放在 3×3 的任意位置。
     */
    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        NonNullList<ItemStack> remaining = NonNullList.withSize(input.size(), ItemStack.EMPTY);
        for (int i = 0; i < input.size(); i++) {
            ItemStack s = input.getItem(i);
            if (s.getItem() instanceof FanHatItem) {
                ItemStack emptied = s.copyWithCount(1);
                FanHatState.set(emptied, FanHatState.of(emptied).withoutBattery());
                remaining.set(i, emptied);
            }
        }
        return remaining;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return SERIALIZER;
    }

    /** 供 JEI/配方书之类展示用的"假结果"（原版 CustomRecipe 返回 EMPTY，这里给个提示物） */
    @Override
    public ItemStack getResultItem(HolderLookup.Provider provider) {
        return new ItemStack(com.example.createphotonics.item.ModItems.AA_CELL.get());
    }

    /** 让 2×2 也能摆下（帽子 + 什么都不放） */
    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 1;
    }

    /** 只是为了让 {@code List} 的 import 有用（保持与其它配方的签名一致） */
    static List<ItemStack> debugEmpty() {
        return List.of();
    }
}

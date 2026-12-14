package com.example.createphotonics.recipe;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/**
 * 「金属锭 + 剪刀 → 金属线」的剪线配方，剪刀耐久 −1。
 *
 * <h2>为什么必须是自定义配方类型</h2>
 * 原版 {@code crafting_shaped} / {@code crafting_shapeless} 都无法对工具造成耐久损伤：
 * 它们只支持 {@code remainder}（返回一个固定物品），不能「把同一件工具扣 1 点耐久还回去」。
 * 所以只能实现 {@link CustomRecipe} 并覆写 {@link #getRemainingItems}。
 *
 * <h2>为什么 getType() 保持 CRAFTING</h2>
 * 不覆写 {@code getType()}，由 {@link CraftingRecipe} 的默认实现返回
 * {@code RecipeType.CRAFTING}。这一点是关键：工作台的
 * {@code ResultSlot#onTake} 用 {@code getRemainingItemsFor(RecipeType.CRAFTING, ...)}
 * 反查剩余物品，只有落在 CRAFTING 桶里的配方才能被取到。
 * 若在这里返回一个自定义 RecipeType，配方会「能合成但不退还任何东西」，
 * 剪刀会凭空消失。
 *
 * <h2>耐久语义</h2>
 * 每次合成剪刀 −1；只剩 1 点时合成后损毁（不返还），与原版工具损坏一致。
 * 创造模式背包里 {@code ResultSlot} 不结算剩余物品，因此剪刀不消耗 —— 与原版铲子/桶的行为一致。
 */
public class WireCuttingRecipe extends CustomRecipe {

    private final Ingredient ingot;
    private final ItemStack result;

    public WireCuttingRecipe(CraftingBookCategory category, Ingredient ingot, ItemStack result) {
        super(category);
        this.ingot = ingot;
        this.result = result;
    }

    public static final MapCodec<WireCuttingRecipe> CODEC = RecordCodecBuilder.mapCodec(inst -> inst.group(
            CraftingBookCategory.CODEC.fieldOf("category")
                    .orElse(CraftingBookCategory.MISC)
                    .forGetter(CraftingRecipe::category),
            Ingredient.CODEC_NONEMPTY.fieldOf("ingot").forGetter(r -> r.ingot),
            ItemStack.CODEC.fieldOf("result").forGetter(r -> r.result)
    ).apply(inst, WireCuttingRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, WireCuttingRecipe> STREAM_CODEC =
            StreamCodec.composite(
                    CraftingBookCategory.STREAM_CODEC, CraftingRecipe::category,
                    Ingredient.CONTENTS_STREAM_CODEC, r -> r.ingot,
                    ItemStack.STREAM_CODEC, r -> r.result,
                    WireCuttingRecipe::new);

    public static final RecipeSerializer<WireCuttingRecipe> SERIALIZER =
            new RecipeSerializer<>() {
                @Override
                public MapCodec<WireCuttingRecipe> codec() {
                    return CODEC;
                }

                @Override
                public StreamCodec<RegistryFriendlyByteBuf, WireCuttingRecipe> streamCodec() {
                    return STREAM_CODEC;
                }
            };

    /**
     * 必须返回 false。
     *
     * <p>{@link CustomRecipe} 默认 {@code isSpecial()} 为 {@code true}，
     * 而 {@code ServerRecipeBook} 与 {@code RecipeManager} 都会**跳过 special 配方**：
     * <pre>
     *   ServerRecipeBook:  if (!p_300937_.value().isSpecial())
     *   RecipeManager:     if (!p_300937_.value().isSpecial())
     * </pre>
     * 后果是配方书与 JEI/REI 里根本看不到这条配方，
     * 玩家观感就是「无 C&amp;A 时金属线没有配方」—— 即便手动摆格其实能合成。
     *
     * <p>原版把 special 用在「无法用网格表示」的配方上（地图扩展、火焰弹等）。
     * 这条配方就是「1 个锭 + 1 把剪刀」，可以用网格表示，所以不属于 special 语义。
     */
    @Override
    public boolean isSpecial() {
        return false;
    }

    /**
     * 配方书 / JEI 用来渲染「需要什么材料」。
     *
     * <p>{@code CustomRecipe} 的默认实现返回空列表，空列表的配方在配方书里无法渲染，
     * 所以必须显式给出。顺序不影响匹配（匹配走 {@link #matches}）。
     *
     * <p>剪刀这里用原版物品作提示 —— 配方书只需要一个可展示的代表；
     * 实际匹配用的是 {@code instanceof ShearsItem}，模组剪刀同样可用。
     */
    @Override
    public NonNullList<Ingredient> getIngredients() {
        NonNullList<Ingredient> list = NonNullList.create();
        list.add(this.ingot);
        list.add(Ingredient.of(net.minecraft.world.item.Items.SHEARS));
        return list;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return SERIALIZER;
    }

    /** 2×2 及以上即可（一个锭 + 一把剪刀） */
    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        boolean hasIngot = false;
        boolean hasShears = false;
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (isShears(stack)) {
                // 剪刀必须恰好一把、且每格 1 个：避免「一堆剪刀同时剪」这种不明确的输入
                if (hasShears || stack.getCount() != 1) {
                    return false;
                }
                hasShears = true;
            } else if (ingot.test(stack)) {
                if (hasIngot || stack.getCount() != 1) {
                    return false;
                }
                hasIngot = true;
            } else {
                // 出现任何第三种物品都不成立，保证配方唯一、不与其它配方抢输入
                return false;
            }
        }
        return hasIngot && hasShears;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        return this.result.copy();
    }

    /** 供配方书 / JEI 预览显示产物 */
    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return this.result;
    }

    /**
     * 结算剩余物品：把剪刀按 −1 耐久还回原格。
     *
     * <p>返回列表必须与输入等长且索引对齐，否则 {@code ResultSlot} 会把东西放进错误的格子。
     */
    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        NonNullList<ItemStack> remaining = NonNullList.withSize(input.size(), ItemStack.EMPTY);
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty() || !isShears(stack)) {
                continue;
            }
            ItemStack worn = stack.copy();
            worn.setCount(1);
            worn.setDamageValue(worn.getDamageValue() + 1);
            if (worn.getDamageValue() >= worn.getMaxDamage()) {
                // 耐久耗尽：不返还，等价于工具损坏
                continue;
            }
            remaining.set(i, worn);
        }
        return remaining;
    }

    /**
     * 判定是否为剪刀。
     *
     * <p>用 {@code instanceof ShearsItem} 而不是比对 {@code Items.SHEARS}：
     * 前者能覆盖所有继承原版剪刀类的模组剪刀。若日后接入只靠标签声明的剪刀，
     * 这里再加 {@code c:tools/shears} 判断即可。
     */
    private static boolean isShears(ItemStack stack) {
        return stack.getItem() instanceof ShearsItem;
    }
}

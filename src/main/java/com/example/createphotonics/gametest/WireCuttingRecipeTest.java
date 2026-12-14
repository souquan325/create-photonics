package com.example.createphotonics.gametest;

import com.example.createphotonics.recipe.WireCuttingRecipe;
import net.minecraft.core.NonNullList;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 剪线配方（锭 + 剪刀 → 线，剪刀 −1 耐久）。
 *
 * <h2>为什么这个必须测</h2>
 * 它是唯一一处「合成会改变输入物品」的逻辑。原版 shaped/shapeless 做不到，
 * 只能自己算 {@code getRemainingItems}。这里最容易出两类错：
 * <ol>
 *   <li>剩余列表长度/索引和输入不对齐 → 剪刀被放进错误的格子</li>
 *   <li>耐久语义写错 → 剪刀要么不损耗、要么一次扣好多、要么凭空消失</li>
 * </ol>
 * 两者在游戏里都要玩家手动试才能发现，所以用测试钉死。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class WireCuttingRecipeTest {

    private static WireCuttingRecipe recipe(ItemStack result) {
        return new WireCuttingRecipe(
                CraftingBookCategory.MISC,
                Ingredient.of(Items.COPPER_INGOT),
                result);
    }

    private static CraftingInput grid(ItemStack... stacks) {
        // 3×3 输入，未填的格为空
        ItemStack[] full = new ItemStack[9];
        for (int i = 0; i < 9; i++) {
            full[i] = i < stacks.length ? stacks[i] : ItemStack.EMPTY;
        }
        return CraftingInput.of(3, 3, java.util.List.of(full));
    }

    /**
     * 造一个 3×3 输入，锭放 0 号、剪刀放指定格。
     *
     * <p><b>注意</b>：{@code CraftingInput.of} 会把输入裁剪成「非空物品的最小包围盒」，
     * 与真实工作台完全一致（{@code ResultSlot} 再用 left/top 把索引映射回槽位）。
     * 所以拿到的 input 尺寸可能小于 3×3，断言里必须用 {@link #indexOf} 动态定位，
     * 不能写死索引。
     */
    private static CraftingInput ingotAndShears(ItemStack shears) {
        return CraftingInput.of(3, 3, java.util.List.of(
                new ItemStack(Items.COPPER_INGOT), ItemStack.EMPTY, ItemStack.EMPTY,
                ItemStack.EMPTY, shears, ItemStack.EMPTY,
                ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY));
    }

    /** 在（可能被裁剪过的）输入里找到指定物品的下标 */
    private static int indexOf(CraftingInput input, net.minecraft.world.item.Item item) {
        for (int i = 0; i < input.size(); i++) {
            if (input.getItem(i).getItem() == item) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- 匹配

    /** 锭 + 剪刀（任意两格）应匹配 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void ingotPlusShearsMatches(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WireCuttingRecipe r = recipe(new ItemStack(Items.COPPER_INGOT));

        helper.assertTrue(r.matches(grid(new ItemStack(Items.COPPER_INGOT), new ItemStack(Items.SHEARS)), level),
                "铜锭 + 剪刀应匹配");
        // 反过来放也应匹配（配方不依赖顺序）
        helper.assertTrue(r.matches(grid(new ItemStack(Items.SHEARS), new ItemStack(Items.COPPER_INGOT)), level),
                "剪刀 + 铜锭应匹配（顺序无关）");
        helper.succeed();
    }

    /** 缺剪刀或缺锭都不匹配 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void missingPartDoesNotMatch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WireCuttingRecipe r = recipe(new ItemStack(Items.COPPER_INGOT));

        helper.assertTrue(!r.matches(grid(new ItemStack(Items.COPPER_INGOT)), level),
                "只有锭、没有剪刀不应匹配");
        helper.assertTrue(!r.matches(grid(new ItemStack(Items.SHEARS)), level),
                "只有剪刀、没有锭不应匹配");
        helper.assertTrue(!r.matches(grid(), level), "空网格不应匹配");
        helper.succeed();
    }

    /** 出现第三种物品时不匹配 —— 防止与其它配方抢输入 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void thirdItemBreaksMatch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WireCuttingRecipe r = recipe(new ItemStack(Items.COPPER_INGOT));

        helper.assertTrue(!r.matches(grid(new ItemStack(Items.COPPER_INGOT),
                        new ItemStack(Items.SHEARS),
                        new ItemStack(Items.STONE)), level),
                "混入第三种物品不应匹配");
        helper.succeed();
    }

    /** 两把剪刀、两个锭都不成立（避免一次剪出两根线却只扣一把的歧义） */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void duplicateToolsOrIngotsDoNotMatch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WireCuttingRecipe r = recipe(new ItemStack(Items.COPPER_INGOT));

        helper.assertTrue(!r.matches(grid(new ItemStack(Items.COPPER_INGOT),
                        new ItemStack(Items.SHEARS), new ItemStack(Items.SHEARS)), level),
                "两把剪刀不应匹配");
        helper.assertTrue(!r.matches(grid(new ItemStack(Items.COPPER_INGOT),
                        new ItemStack(Items.COPPER_INGOT), new ItemStack(Items.SHEARS)), level),
                "两个锭不应匹配");
        helper.succeed();
    }

    /** 用金锭时不匹配铜线配方（证明 ingot 是真正的判据，不是任意锭） */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void wrongIngotDoesNotMatch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WireCuttingRecipe r = recipe(new ItemStack(Items.COPPER_INGOT));

        helper.assertTrue(!r.matches(grid(new ItemStack(Items.GOLD_INGOT),
                new ItemStack(Items.SHEARS)), level),
                "金锭不应匹配铜线配方");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 耐久结算

    /**
     * 剪刀耐久 −1，且放回**它原来所在的那个位置**。
     *
     * <p>索引对齐是关键：{@code ResultSlot} 按「裁剪后输入的下标」把剩余物放回原槽，
     * 所以剩余列表必须与 input 等长、且下标一一对应。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void shearsLoseOneDurabilityAtSameSlot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WireCuttingRecipe r = recipe(new ItemStack(Items.COPPER_INGOT));

        ItemStack shears = new ItemStack(Items.SHEARS);
        int before = shears.getDamageValue();

        CraftingInput input = ingotAndShears(shears);
        int slot = indexOf(input, Items.SHEARS);
        helper.assertTrue(slot >= 0, "输入里应能找到剪刀");

        NonNullList<ItemStack> remaining = r.getRemainingItems(input);

        helper.assertTrue(remaining.size() == input.size(),
                "剩余列表长度应与输入一致：输入 " + input.size()
                        + "，剩余 " + remaining.size());

        ItemStack out = remaining.get(slot);
        helper.assertTrue(!out.isEmpty(), "剪刀应在 index " + slot + " 被返还，实际为空");
        helper.assertTrue(out.getItem() == Items.SHEARS, "返还的应是剪刀");
        helper.assertTrue(out.getDamageValue() == before + 1,
                "耐久应 −1：期望 " + (before + 1) + "，实际 " + out.getDamageValue());
        helper.assertTrue(out.getCount() == 1, "返还数量应为 1，实际 " + out.getCount());

        // 锭不应返还（被消耗）
        int ingotSlot = indexOf(input, Items.COPPER_INGOT);
        helper.assertTrue(remaining.get(ingotSlot).isEmpty(), "锭应被消耗，不应返还");
        helper.succeed();
    }

    /**
     * 剪刀只剩 1 点耐久时，剪完即损毁（不返还）。
     *
     * <p>与原版工具损坏一致：{@code damage >= maxDamage} 时不留下物品。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void nearlyBrokenShearsAreConsumed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WireCuttingRecipe r = recipe(new ItemStack(Items.COPPER_INGOT));

        ItemStack shears = new ItemStack(Items.SHEARS);
        shears.setDamageValue(shears.getMaxDamage() - 1);   // 只剩 1 点

        CraftingInput input = ingotAndShears(shears);
        int slot = indexOf(input, Items.SHEARS);
        helper.assertTrue(slot >= 0, "输入里应能找到剪刀");

        NonNullList<ItemStack> remaining = r.getRemainingItems(input);
        helper.assertTrue(remaining.get(slot).isEmpty(),
                "耐久耗尽的剪刀不应返还（应损毁），实际 " + remaining.get(slot));
        helper.succeed();
    }

    /** 产物数量为 1，且类别可合成（2×2 以上） */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void resultAndDimensions(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack out = new ItemStack(Items.COPPER_INGOT);
        WireCuttingRecipe r = recipe(out);

        helper.assertTrue(r.getResultItem(level.registryAccess()).getCount() == 1,
                "产物数量应为 1");
        helper.assertTrue(r.canCraftInDimensions(2, 2), "应支持 2×2");
        helper.assertTrue(!r.canCraftInDimensions(1, 1), "1×1 放不下锭+剪刀");
        helper.succeed();
    }
}

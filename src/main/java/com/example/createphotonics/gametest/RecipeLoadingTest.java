package com.example.createphotonics.gametest;

import com.example.createphotonics.item.ModItems;
import net.minecraft.core.NonNullList;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 配方装载的集成校验 —— 直接向 {@link RecipeManager} 查询，而不是只看 JSON 文件。
 *
 * <h2>为什么需要这一层</h2>
 * JSON 文件写对了不等于游戏里能用：条件表达式拼错、pattern 与 key 不匹配、
 * 引用了不存在的物品/标签，都会让某条配方在加载时被静默丢弃（只在日志里留一行 warning）。
 * 本类从 {@code byKey} / {@code getRecipeIds} 取实际装载结果，能抓到这类问题。
 *
 * <h2>兼容分支的验证限制</h2>
 * 测试环境未安装 Create Crafts &amp; Additions，所以只能验证「无 C&amp;A」分支：
 * 兜底线材被注册、剪线配方存在。
 * 「装了 C&amp;A 时不注册兜底线材、剪线配方不加载」属于另一分支，
 * 需要在真正装了 C&amp;A 的实例里人工确认 —— 见文档说明。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class RecipeLoadingTest {

    private static final String[] EXPECTED = {
            "basic_photovoltaic_panel",
            "photovoltaic_panel",
            "biome_probe",
            "basic_photovoltaic_panel_seamless",
            "photovoltaic_panel_seamless",
            // 0.1.5 / 0.1.7 新增：之前漏登记，配方坏了也不会有人发现
            "photovoltaic_sail",
            "double_glass_photovoltaic_panel",
            "photovoltaic_cell",
            "copper_wire",
            "gold_wire",
            "refined_silicon_block",
            // 0.5.3 新增：两台电机的机械合成。之前漏登记过一次，
            // 结果 ykk_motor 里把线材写成了不存在的物品 id（gold_wires）也没人发现。
            "ykk_motor",
            "small_motor",
    };

    private static RecipeManager recipes(ServerLevel level) {
        return level.getRecipeManager();
    }

    /** 12 条本模组配方全部装载成功 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void allRecipesLoaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        StringBuilder missing = new StringBuilder();
        for (String name : EXPECTED) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("create_photonics", name);
            if (recipes(level).byKey(id).isEmpty()) {
                missing.append(name).append(' ');
            }
        }
        helper.assertTrue(missing.length() == 0,
                "以下配方未装载（可能条件/语法/引用有问题）: " + missing);
        helper.succeed();
    }

    /** 剪线配方在无 C&amp;A 时应存在，且类型是本模组的 wire_cutting */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void wireCuttingLoadedWithoutCreateAdditions(GameTestHelper helper) {
        if (ModItems.hasCreateAdditions()) {
            helper.succeed();   // 装了 C&A 的分支不在此断言
            return;
        }
        ServerLevel level = helper.getLevel();
        for (String name : new String[]{"copper_wire", "gold_wire"}) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("create_photonics", name);
            var holder = recipes(level).byKey(id);
            helper.assertTrue(holder.isPresent(), name + " 配方应存在（未装 C&A 时）");
            helper.assertTrue(holder.get().value() instanceof com.example.createphotonics.recipe.WireCuttingRecipe,
                    name + " 应是 WireCuttingRecipe，实际 " + holder.get().value().getClass().getSimpleName());
        }
        helper.succeed();
    }

    /** 兜底线材在无 C&amp;A 时应已注册 */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 40)
    public void fallbackWiresRegisteredWithoutCreateAdditions(GameTestHelper helper) {
        boolean expectedPresent = !ModItems.hasCreateAdditions();
        boolean copperPresent = ModItems.COPPER_WIRE != null;
        boolean goldPresent = ModItems.GOLD_WIRE != null;

        helper.assertTrue(copperPresent == expectedPresent,
                "铜线注册状态与 C&A 安装情况不符：C&A=" + ModItems.hasCreateAdditions()
                        + "，已注册=" + copperPresent);
        helper.assertTrue(goldPresent == expectedPresent,
                "金线注册状态与 C&A 安装情况不符：C&A=" + ModItems.hasCreateAdditions()
                        + "，已注册=" + goldPresent);

        if (expectedPresent) {
            // 注册了就必须真的能取到物品（不是只有字段非 null 而注册表里没有）
            helper.assertTrue(ModItems.COPPER_WIRE.get() != null, "铜线物品应可解析");
            helper.assertTrue(ModItems.GOLD_WIRE.get() != null, "金线物品应可解析");
        }
        helper.succeed();
    }

    /**
     * 用真实输入向 RecipeManager 查询，验证产出数量。
     *
     * <p>这比读 JSON 强：它走完整的「匹配 → 取产物」链路，
     * 能发现 pattern 与 key 错位、产出写错等只在运行时暴露的问题。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void seamlessRecipesProduceThree(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack basicPanel = new ItemStack(
                com.example.createphotonics.block.ModBlocks.BASIC_PANEL.get());
        ItemStack copperWire = wireStack(ModItems.COPPER_WIRE, "createaddition:copper_wire");
        helper.assertTrue(!copperWire.isEmpty(), "应能取得一根铜线（本模组或 C&A）");
        if (copperWire.isEmpty()) {
            helper.succeed();
            return;
        }

        // 无缝基础板：2/4/6/8 = 铜线，3/5/7 = 基础板，产出 3
        CraftingInput input = CraftingInput.of(3, 3, java.util.List.of(
                ItemStack.EMPTY, copperWire.copy(), basicPanel.copy(),
                copperWire.copy(), basicPanel.copy(), copperWire.copy(),
                basicPanel.copy(), copperWire.copy(), ItemStack.EMPTY));

        var found = recipes(level).getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(found.isPresent(), "无缝基础板配方应能匹配该输入");
        if (found.isPresent()) {
            CraftingRecipe recipe = found.get().value();
            ItemStack out = recipe.assemble(input, level.registryAccess());
            helper.assertTrue(out.is(com.example.createphotonics.block.ModBlocks.BASIC_SEAMLESS.get().asItem()),
                    "产物应为无缝基础板，实际 " + out);
            helper.assertTrue(out.getCount() == 3, "产出应为 3，实际 " + out.getCount());
        }
        helper.succeed();
    }

    /**
     * 基础光伏板：上排 3 个阳光探测器，产出 **1**。
     *
     * <p>这条断言是需求变更的直接体现 —— 原配方产出 2，需求改为 1。
     * 钉住它可以防止日后有人「恢复」成 2 而不自知。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void basicPanelRecipeProducesOne(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var detector = new ItemStack(Items.DAYLIGHT_DETECTOR);
        ItemStack wire = wireStack(ModItems.COPPER_WIRE, "createaddition:copper_wire");
        helper.assertTrue(!wire.isEmpty(), "应能取到一根铜线");
        if (wire.isEmpty()) {
            helper.succeed();
            return;
        }

        // 1/2/3 = 阳光探测器，4/6 = 铜线，5 = 电子管，7 = 干海带，8 = 铜粒
        CraftingInput input = CraftingInput.of(3, 3, java.util.List.of(
                detector.copy(), detector.copy(), detector.copy(),
                wire.copy(), new ItemStack(createItem("create:electron_tube")), wire.copy(),
                new ItemStack(Items.DRIED_KELP), new ItemStack(createItem("create:copper_nugget")),
                ItemStack.EMPTY));

        var found = recipes(level).getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(found.isPresent(), "基础光伏板配方应能匹配该输入");
        if (found.isPresent()) {
            ItemStack out = found.get().value().assemble(input, level.registryAccess());
            helper.assertTrue(out.is(com.example.createphotonics.block.ModBlocks.BASIC_PANEL.get().asItem()),
                    "产物应为基础光伏板，实际 " + out);
            helper.assertTrue(out.getCount() == 1,
                    "基础光伏板产出应为 1，实际 " + out.getCount());
        }
        helper.succeed();
    }

    /** 按注册名取物品（缺失时返回 AIR，让断言自然失败而不是 NPE） */
    private static net.minecraft.world.item.Item createItem(String id) {
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        return item == null ? Items.AIR : item;
    }

    /**
     * 剪线配方必须能被 RecipeManager 用真实输入匹配到 —— 这是「能合成」的直接证明。
     *
     * <p>之前的测试只检查 {@code byKey} 存在（配方装载了），没检查「输入能否匹配」。
     * 两者是不同的失败面：装载成功但 matches 写错，玩家依然合成不了。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void wireCuttingMatchesRealInput(GameTestHelper helper) {
        if (ModItems.hasCreateAdditions()) {
            helper.succeed();
            return;
        }
        ServerLevel level = helper.getLevel();

        CraftingInput input = CraftingInput.of(3, 3, java.util.List.of(
                new ItemStack(Items.COPPER_INGOT), new ItemStack(Items.SHEARS),
                ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY,
                ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY));

        var found = recipes(level).getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(found.isPresent(),
                "铜锭 + 剪刀 应能匹配到剪线配方，实际没有匹配（说明配方未装载或 matches 有误）");
        if (!found.isPresent()) {
            return;
        }
        var r = found.get().value();
        helper.assertTrue(r instanceof com.example.createphotonics.recipe.WireCuttingRecipe,
                "匹配到的应是 WireCuttingRecipe，实际 " + r.getClass().getSimpleName());

        ItemStack out = r.assemble(input, level.registryAccess());
        helper.assertTrue(out.is(ModItems.COPPER_WIRE.get()), "产物应是本模组铜线，实际 " + out);
        helper.assertTrue(out.getCount() == 1, "产出应为 1，实际 " + out.getCount());

        // 剩余物品：剪刀耐久 −1
        var remaining = recipes(level).getRemainingItemsFor(RecipeType.CRAFTING, input, level);
        ItemStack shearsBack = ItemStack.EMPTY;
        for (int i = 0; i < remaining.size(); i++) {
            if (remaining.get(i).is(Items.SHEARS)) {
                shearsBack = remaining.get(i);
            }
        }
        helper.assertTrue(!shearsBack.isEmpty(), "剪刀应被返还");
        if (!shearsBack.isEmpty()) {
            helper.assertTrue(shearsBack.getDamageValue() == 1,
                    "剪刀耐久应为 1（新建剪刀 −1），实际 " + shearsBack.getDamageValue());
        }
        helper.succeed();
    }

    /**
     * 剪线配方必须能在配方书 / JEI 里显示。
     *
     * <p><b>这是「无 C&amp;A 时金属线没有配方」的真正原因</b>：
     * {@code CustomRecipe} 默认 {@code isSpecial()} 返回 true，
     * 而 {@code ServerRecipeBook} 与 {@code RecipeManager} 都会跳过 special 配方 ——
     * 玩家在配方书里根本看不到它，观感上就是「没有配方」。
     *
     * <p>我们这条配方可以用网格表示（锭 + 剪刀），不属于原版 special 的语义
     * （地图扩展、火焰弹那种），所以应当返回 false 并给出 ingredients。
     */
    @GameTest(template = "panelarena", skyAccess = true, timeoutTicks = 60)
    public void wireCuttingIsVisibleInRecipeBook(GameTestHelper helper) {
        if (ModItems.hasCreateAdditions()) {
            helper.succeed();
            return;
        }
        ServerLevel level = helper.getLevel();
        var holder = recipes(level).byKey(
                ResourceLocation.fromNamespaceAndPath("create_photonics", "copper_wire"));
        helper.assertTrue(holder.isPresent(), "剪线配方应已装载");
        if (!holder.isPresent()) {
            return;
        }
        var r = holder.get().value();
        helper.assertTrue(!r.isSpecial(),
                "剪线配方不应标记为 special，否则配方书/JEI 不显示 → 玩家认为「没有配方」");
        helper.assertTrue(!r.getIngredients().isEmpty(),
                "getIngredients 不能为空，否则配方书无法渲染这一条");
        helper.assertTrue(r.getIngredients().size() == 2,
                "应有 2 个 Ingredient（锭 + 剪刀），实际 " + r.getIngredients().size());
        helper.succeed();
    }

    /** 取一根线：优先用本模组兜底物品，否则尝试 C&amp;A 的物品 */
    private static ItemStack wireStack(net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.Item> own,
                                       String caId) {
        if (own != null) {
            return new ItemStack(own.get());
        }
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM
                .get(ResourceLocation.parse(caId));
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }
}

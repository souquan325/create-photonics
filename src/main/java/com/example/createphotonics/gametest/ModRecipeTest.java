package com.example.createphotonics.gametest;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.item.ModItems;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 配方一致性：表格（用户给的 xls）里的六个配方必须真的被加载、且内容与表一致。
 *
 * <h2>为什么必须测"加载"</h2>
 * 配方 JSON 的语法或 {@code type} 写错时，游戏<b>不报错</b>：
 * {@code RecipeManager} 打一行日志就把这条配方丢掉。玩家看到的是"东西做不出来"，
 * 日志里一搜一大片。所以至少要断言 {@code byKey(...)} 拿得到。
 *
 * <h2>为什么连格子顺序也要断言</h2>
 * 用户是按"3×3 摆位"给的表（哪格放什么），不是只给材料清单。
 * 顺序错一位就是另一个配方，光断言"加载成功"完全抓不到。
 * 期望值全部按表格原样硬编码，<b>不</b>从 JSON 反读 —— 否则就是同源自证。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class ModRecipeTest {

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("create_photonics", path);
    }

    private static Recipe<?> recipe(GameTestHelper helper, ResourceLocation id) {
        RecipeManager manager = helper.getLevel().getServer().getRecipeManager();
        return manager.byKey(id).map(RecipeHolder::value).orElse(null);
    }

    /** 一条 3×3 有序列的九个格子（行优先），按物品 id 比较 */

    /**
     * 按行校验动力合成器的整格内容，支持任意宽高。
     *
     * <p>为什么不用固定 3 列：本项目的双玻组件已经用了 4×3，说明
     * Create 的机械合成器**不限于 3×3**（`MechanicalCraftingRecipe.matchesSpecific`
     * 按配方自身的宽高匹配）。这里把宽度也参数化，免得下次又因为"格子数不对"报错。
     *
     * @param cells 行优先展开，{@code null} 表示该格应为空
     */
    private static void assertGridShape(GameTestHelper helper, String path, int width, String... cells) {
        Recipe<?> recipe = recipe(helper, id(path));
        helper.assertTrue(recipe != null, "配方没被加载：" + path + "（JSON 语法或 type 写错会被静默丢弃）");
        helper.assertTrue(recipe instanceof ShapedRecipe,
                path + " 应为动力合成，实际 " + recipe.getClass().getSimpleName());

        var ingredients = ((ShapedRecipe) recipe).getIngredients();
        helper.assertTrue(ingredients.size() == cells.length,
                path + " 的格子数应为 " + cells.length + "，实际 " + ingredients.size());
        for (int i = 0; i < cells.length; i++) {
            String actual = firstItemId(ingredients.get(i));
            boolean emptyActual = actual == null || actual.equals("minecraft:air") || actual.equals("<空>");
            if (cells[i] == null) {
                helper.assertTrue(emptyActual,
                        path + " 第 " + (i / width) + " 行第 " + (i % width) + " 列应为空，实际 " + actual);
            } else {
                helper.assertTrue(cells[i].equals(actual),
                        path + " 第 " + (i / width) + " 行第 " + (i % width) + " 列应为 " + cells[i]
                                + "，实际 " + actual);
            }
        }
    }

    /**
     * 三条**序列组装**配方必须真的被 RecipeManager 取到。
     *
     * <p>序列组装最容易"静默不生效"：JSON 能解析、日志不报错，但配方因为
     * 缺 `transitional_item` 或步骤类型不对而永远匹配不上。这里至少守住
     * "配方存在且类型正确"，把"完全不生效"这档挡在测试里。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "recipe", timeoutTicks = 60)
    public void sequencedAssemblyRecipesLoad(GameTestHelper helper) {
        for (String id : new String[]{"blade_battery_frame", "thin_battery_laminate"}) {
            Recipe<?> r = recipe(helper, id(id));
            helper.assertTrue(r != null, "序列组装配方没被加载：" + id);
            helper.assertTrue(r instanceof com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe,
                    id + " 应为 sequenced_assembly，实际 " + r.getClass().getSimpleName());
            var seq = (com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe) r;
            helper.assertTrue(!seq.getSequence().isEmpty(), id + " 的步骤列表为空");
            helper.assertTrue(seq.getIngredient() != null, id + " 缺少 ingredient");
        }
        helper.succeed();
    }

    /**
     * 5 号电池组：**工作台无序合成 9 个 5 号电池**。
     *
     * <p>曾经试过动力搅拌（11 项材料）—— 搅拌盆装不下，配方能加载但永远做不出来。
     * 现在回归最朴素的合成，守卫重点变成"数量必须正好 9"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "recipe", timeoutTicks = 60)
    public void aaCellPackIsNineCells(GameTestHelper helper) {
        Recipe<?> r = recipe(helper, id("aa_cell_pack"));
        helper.assertTrue(r != null, "配方没被加载：aa_cell_pack");
        helper.assertTrue(r instanceof net.minecraft.world.item.crafting.ShapelessRecipe,
                "aa_cell_pack 应为无序合成，实际 " + r.getClass().getSimpleName());
        var ing = ((net.minecraft.world.item.crafting.ShapelessRecipe) r).getIngredients();
        helper.assertTrue(ing.size() == 9, "应正好 9 个材料，实际 " + ing.size());
        for (var i : ing) {
            helper.assertTrue("create_photonics:aa_cell".equals(firstItemId(i)),
                    "材料应全部是 5 号电池，实际 " + firstItemId(i));
        }
        helper.succeed();
    }

    private static void assertGrid(GameTestHelper helper, String path, String... expect) {
        Recipe<?> recipe = recipe(helper, id(path));
        helper.assertTrue(recipe != null, "配方没被加载：" + path + "（JSON 语法或 type 写错会被静默丢弃）");
        helper.assertTrue(recipe instanceof ShapedRecipe,
                path + " 应为有序合成，实际 " + recipe.getClass().getSimpleName());

        var ingredients = ((ShapedRecipe) recipe).getIngredients();
        helper.assertTrue(ingredients.size() == expect.length,
                path + " 的格子数应为 " + expect.length + "，实际 " + ingredients.size());
        for (int i = 0; i < expect.length; i++) {
            String actual = firstItemId(ingredients.get(i));
            helper.assertTrue(expect[i].equals(actual),
                    path + " 第 " + (i / 3) + " 行第 " + (i % 3) + " 列应为 " + expect[i]
                            + "，实际 " + actual);
        }
    }

    /**
     * 硅片组的环形摆位：4 个角放硅片、上中/左中/右中放金线、中心与第三行中间留空。
     *
     * <p>普通组与精制组共用同一套摆位，只有 4 角用的硅片不同 —— 抽成一个方法，
     * 免得两份断言各写一遍再各自漂移。
     */
    private static void assertCellRing(GameTestHelper helper, String path, String waferId) {
        Recipe<?> recipe = recipe(helper, id(path));
        helper.assertTrue(recipe != null, "配方没被加载：" + path);
        helper.assertTrue(recipe instanceof ShapedRecipe,
                path + " 应为有序合成，实际 " + recipe.getClass().getSimpleName());
        var ingredients = ((ShapedRecipe) recipe).getIngredients();
        helper.assertTrue(ingredients.size() == 9,
                path + " 应为 3×3，实际 " + ingredients.size());
        for (int slot : new int[]{0, 2, 6, 8}) {
            helper.assertTrue(firstItemId(ingredients.get(slot)).equals(waferId),
                    path + " 第 " + (slot / 3) + " 行第 " + (slot % 3) + " 列应为 " + waferId
                            + "，实际 " + firstItemId(ingredients.get(slot)));
        }
        // 第三行中间也是空格：金线只有 3 根（上中、左中、右中），不是 4 根
        for (int slot : new int[]{1, 3, 5}) {
            String wire = firstItemId(ingredients.get(slot));
            helper.assertTrue(wire.equals("createaddition:gold_wire")
                            || wire.equals("create_photonics:gold_wire"),
                    path + " 第 " + (slot / 3) + " 行第 " + (slot % 3) + " 列应为金线（标签 gold_wires），实际 "
                            + wire);
        }
        helper.assertTrue(ingredients.get(4).getItems().length == 0, path + " 中心格应为空");
        helper.assertTrue(ingredients.get(7).getItems().length == 0, path + " 第三行中间应为空");
    }

    private static String firstItemId(Ingredient ingredient) {
        ItemStack[] stacks = ingredient.getItems();
        if (stacks.length == 0) {
            return "<空>";
        }
        Item item = stacks[0].getItem();
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    /**
     * 电瓶与 -500号电池：表格原样的 3×3 摆位。
     *
     * <p>表格里的"锌板"在 Create 里<b>不存在</b>（Create 只有锌锭/锌粒/粉碎锌矿），
     * 按用户要求替换成 {@code create:zinc_ingot}；这条断言同时把"替换后别再改回不存在的东西"锁住。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "recipe", timeoutTicks = 60)
    public void tableGridRecipesMatch(GameTestHelper helper) {
        // 4×4 —— 表里 C、D 两列在 B..E 范围内是第 1、2 格（不是 2、3）
        assertGridShape(helper, "accumulator", 4,
                null, "minecraft:copper_ingot", "minecraft:copper_ingot", null,
                "minecraft:dried_kelp", "create_photonics:aa_cell_pack",
                "create_photonics:aa_cell_pack", "minecraft:dried_kelp",
                "minecraft:dried_kelp", "create:iron_sheet", "create:iron_sheet", "minecraft:dried_kelp",
                null, "minecraft:dried_kelp", "minecraft:dried_kelp", null);

        // 4×4 —— LP1000（原 -500 号电池）
        assertGridShape(helper, "aa_battery", 4,
                null, "minecraft:dried_kelp", "minecraft:dried_kelp", null,
                "minecraft:dried_kelp", "create_photonics:aa_cell_pack",
                "create_photonics:aa_cell_pack", "minecraft:yellow_dye",
                "minecraft:dried_kelp", "create_photonics:aa_cell_pack",
                "create_photonics:aa_cell_pack", "minecraft:dried_kelp",
                null, "minecraft:dried_kelp", "minecraft:dried_kelp", null);

        // 2×6 —— 刀片电池模组：**顶上那行干海带**（表第 14 行 I 列）
        assertGridShape(helper, "blade_battery_module", 2,
                "minecraft:dried_kelp", null,
                "create_photonics:thin_battery_laminate", "create:copper_sheet",
                "create_photonics:thin_battery_laminate", "minecraft:blue_dye",
                "create_photonics:thin_battery_laminate", "minecraft:dried_kelp",
                "create_photonics:thin_battery_laminate", "create:copper_sheet",
                "minecraft:dried_kelp", null);

        helper.succeed();
    }

    /**
     * 精制硅片 / 精制硅片组 / 光伏风帆 / 双玻组件。
     *
     * <p>精制硅片是"硅片经灵魂火鼓风机烧制"的产物（{@code create:haunting}），
     * 精制硅片组是它的环形 3×3，风帆是无序合成，双玻走动力合成器（4 行 3 列 = 12 格）。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "recipe", timeoutTicks = 60)
    public void tableChainRecipesMatch(GameTestHelper helper) {
        // 精制硅片：灵魂火烧制
        Recipe<?> refined = recipe(helper, id("refined_silicon_wafer"));
        helper.assertTrue(refined != null, "配方没被加载：refined_silicon_wafer");
        helper.assertTrue(refined.getResultItem(helper.getLevel().registryAccess())
                        .is(BuiltInRegistries.ITEM.get(id("refined_silicon_wafer"))),
                "精制硅片配方的产物应为 refined_silicon_wafer");

        // 光伏硅片组：4×**普通**硅片 + 3×金线（高效板的原料）
        assertCellRing(helper, "photovoltaic_cell", "create_photonics:silicon_wafer");
        // 精制光伏硅片组：摆位相同，4 角换成**精制**硅片（双玻组件的原料）
        assertCellRing(helper, "refined_photovoltaic_cell", "create_photonics:refined_silicon_wafer");

        // 高效板：用普通组（摆位 SWS / WEW / SJS，四角是硅片组，3 与 5 是金线）
        Recipe<?> advanced = recipe(helper, id("photovoltaic_panel"));
        helper.assertTrue(advanced != null, "配方没被加载：photovoltaic_panel");
        helper.assertTrue(advanced instanceof ShapedRecipe,
                "高效板应为有序合成，实际 " + advanced.getClass().getSimpleName());
        var advIngredients = ((ShapedRecipe) advanced).getIngredients();
        for (int slot : new int[]{0, 2, 6, 8}) {
            helper.assertTrue(firstItemId(advIngredients.get(slot))
                            .equals("create_photonics:photovoltaic_cell"),
                    "高效板的硅片组应为普通光伏硅片组，第 " + (slot / 3) + " 行第 " + (slot % 3)
                            + " 列实际 " + firstItemId(advIngredients.get(slot)));
        }

        // 光伏风帆：无序，基础光伏板（无缝版） + 风帆框架
        Recipe<?> sail = recipe(helper, id("photovoltaic_sail"));
        helper.assertTrue(sail != null, "配方没被加载：photovoltaic_sail");
        helper.assertTrue(sail instanceof ShapelessRecipe,
                "光伏风帆应为无序合成，实际 " + sail.getClass().getSimpleName());
        var sailIngredients = ((ShapelessRecipe) sail).getIngredients();
        helper.assertTrue(sailIngredients.size() == 2,
                "光伏风帆应为 2 个材料，实际 " + sailIngredients.size());
        String sailText = firstItemId(sailIngredients.get(0)) + "," + firstItemId(sailIngredients.get(1));
        helper.assertTrue(sailText.contains("create_photonics:basic_photovoltaic_panel_seamless")
                        && sailText.contains("create:sail_frame"),
                "光伏风帆的材料应为 基础光伏板（无缝版）+ 风帆框架，实际 " + sailText);

        // 双玻组件：动力合成器，4 行 3 列
        Recipe<?> dglass = recipe(helper, id("double_glass_photovoltaic_panel"));
        helper.assertTrue(dglass != null, "配方没被加载：double_glass_photovoltaic_panel");
        helper.assertTrue(dglass instanceof MechanicalCraftingRecipe,
                "双玻组件应为动力合成（create:mechanical_crafting），实际 "
                        + dglass.getClass().getSimpleName());
        var dgIngredients = ((MechanicalCraftingRecipe) dglass).getIngredients();
        helper.assertTrue(dgIngredients.size() == 12,
                "双玻组件应为 4 行 × 3 列 = 12 格，实际 " + dgIngredients.size());
        helper.assertTrue(firstItemId(dgIngredients.get(4)).equals("create:electron_tube"),
                "第二行中间应为电子管，实际 " + firstItemId(dgIngredients.get(4)));
        helper.assertTrue(firstItemId(dgIngredients.get(7)).equals("minecraft:gold_nugget"),
                "第三行中间应为金粒，实际 " + firstItemId(dgIngredients.get(7)));
        helper.assertTrue(firstItemId(dgIngredients.get(1)).equals("minecraft:glass_pane"),
                "顶行中间应为玻璃板，实际 " + firstItemId(dgIngredients.get(1)));
        // 双玻用的是**精制**组（高效板才是普通组）—— 这一条是需求原样，别改回普通组
        for (int slot : new int[]{3, 5, 6, 8}) {
            helper.assertTrue(firstItemId(dgIngredients.get(slot))
                            .equals("create_photonics:refined_photovoltaic_cell"),
                    "双玻组件的硅片组应为精制光伏硅片组，第 " + (slot / 3) + " 行第 " + (slot % 3)
                            + " 列实际 " + firstItemId(dgIngredients.get(slot)));
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- 0.6.5：电机 / 两个升级模块 / 黄铜框架

    /**
     * 0.6.5 配方（用户 2026-12-22 的 xls；已逐条确认）：
     * <ul>
     *   <li>黄铜框架：动力锯切黄铜块 → 1 黄铜框架 + 45 黄铜粒（两个固定产物，不是概率副产物）；</li>
     *   <li>模块化电机：序列装配，铜线×6 → 煤炭块 → 传动杆 → 铁栅栏×2（10 步、loops=1，
     *       过渡物品 = 未完成的模块化电机，结果池只要 1 个确定产物）；</li>
     *   <li>容量升级模块 / 动力升级模块：工作台 3×3，摆位按表。</li>
     * </ul>
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "recipe", timeoutTicks = 60)
    public void motorRecipesMatch(GameTestHelper helper) {
        // ① 黄铜框架（动力锯）
        Recipe<?> frame = recipe(helper, id("brass_frame"));
        helper.assertTrue(frame != null, "配方没被加载：brass_frame（JSON 语法或 type 写错会被静默丢弃）");
        helper.assertTrue(frame instanceof com.simibubi.create.content.kinetics.saw.CuttingRecipe,
                "黄铜框架应为动力锯（create:cutting）配方，实际 " + frame.getClass().getSimpleName());
        var cutting = (com.simibubi.create.content.kinetics.saw.CuttingRecipe) frame;
        helper.assertTrue(cutting.getIngredients().size() == 1
                        && "create:brass_block".equals(firstItemId(cutting.getIngredients().get(0))),
                "黄铜框架的原料应为黄铜块，实际 " + firstItemId(cutting.getIngredients().get(0)));
        var cutOut = cutting.getRollableResults();
        StringBuilder cutText = new StringBuilder();
        int frameCount = 0;
        int nuggetCount = 0;
        for (var out : cutOut) {
            String oid = BuiltInRegistries.ITEM.getKey(out.getStack().getItem()).toString();
            cutText.append(oid).append(" x").append(out.getStack().getCount()).append("; ");
            if (oid.equals("create_photonics:brass_frame") && out.getStack().getCount() == 1) {
                frameCount++;
            }
            if (oid.equals("create:brass_nugget") && out.getStack().getCount() == 45) {
                nuggetCount++;
            }
        }
        helper.assertTrue(cutOut.size() == 2 && frameCount == 1 && nuggetCount == 1,
                "黄铜框架应恰好产出 1 黄铜框架 + 45 黄铜粒（不要概率副产物），实际 " + cutText);

        // ② 模块化电机（序列装配）
        Recipe<?> motor = recipe(helper, id("modular_motor"));
        helper.assertTrue(motor != null, "配方没被加载：modular_motor（JSON 语法或 type 写错会被静默丢弃）");
        helper.assertTrue(motor instanceof com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe,
                "模块化电机应为序列装配（create:sequenced_assembly），实际 " + motor.getClass().getSimpleName());
        var asm = (com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe) motor;
        helper.assertTrue(asm.getLoops() == 1, "loops 应为 1，实际 " + asm.getLoops());
        helper.assertTrue(asm.resultPool.size() == 1,
                "结果池只要 1 个确定产物（不要概率副产物），实际 " + asm.resultPool.size());
        helper.assertTrue(asm.resultPool.get(0).getStack().is(ModBlocks.MODULAR_MOTOR_ITEM.get()),
                "结果应为模块化电机，实际 " + asm.resultPool.get(0).getStack());
        helper.assertTrue("create_photonics:brass_frame".equals(firstItemId(asm.getIngredient())),
                "起始原料应为黄铜框架（用户 2026-12-22 更正：不是黄铜块），实际 " + firstItemId(asm.getIngredient()));
        helper.assertTrue(asm.getTransitionalItem().is(ModItems.MODULAR_MOTOR_INCOMPLETE.get()),
                "过渡物品应为未完成的模块化电机，实际 " + asm.getTransitionalItem());
        var seq = asm.getSequence();
        helper.assertTrue(seq.size() == 10,
                "序列应为 10 步（铜线×6 + 煤炭块 + 传动杆 + 铁栅栏×2），实际 " + seq.size());
        String[] expectedApplied = {
                "<wire>", "<wire>", "<wire>", "<wire>", "<wire>", "<wire>",
                "minecraft:coal_block", "create:shaft", "minecraft:iron_bars", "minecraft:iron_bars"};
        for (int i = 0; i < seq.size(); i++) {
            var step = seq.get(i).getRecipe();
            var stepType = BuiltInRegistries.RECIPE_TYPE.getKey(step.getType());
            helper.assertTrue("create:deploying".equals(String.valueOf(stepType)),
                    "第 " + i + " 步应为机械手（create:deploying），实际 " + stepType);
            helper.assertTrue(step.getIngredients().size() == 2,
                    "第 " + i + " 步应为 2 个材料（过渡物品 + 施加物品），实际 " + step.getIngredients().size());
            String applied = firstItemId(step.getIngredients().get(1));
            if ("<wire>".equals(expectedApplied[i])) {
                helper.assertTrue(applied.equals("create_photonics:copper_wire")
                                || applied.equals("createaddition:copper_wire"),
                        "第 " + i + " 步应施加铜线（标签 copper_wires），实际 " + applied);
            } else {
                helper.assertTrue(expectedApplied[i].equals(applied),
                        "第 " + i + " 步应施加 " + expectedApplied[i] + "，实际 " + applied);
            }
        }

        // ③ 容量升级模块：3×3，按表格原样（铜粒按整合包里唯一存在的 create:copper_nugget）
        assertGrid(helper, "motor_capacity_upgrade",
                "create_photonics:thin_battery_laminate", "create:copper_nugget", "create_photonics:thin_battery_laminate",
                "minecraft:dried_kelp", "minecraft:blue_dye", "minecraft:dried_kelp",
                "create_photonics:thin_battery_laminate", "minecraft:dried_kelp", "create_photonics:thin_battery_laminate");
        Recipe<?> cap = recipe(helper, id("motor_capacity_upgrade"));
        helper.assertTrue(cap.getResultItem(helper.getLevel().registryAccess())
                        .is(ModBlocks.MOTOR_CAPACITY_UPGRADE_ITEM.get()),
                "容量升级模块的产物不对：" + cap.getResultItem(helper.getLevel().registryAccess()));

        // ④ 动力升级模块：3×3 十字（铜线四向 + 铁板居中）
        Recipe<?> power = recipe(helper, id("motor_power_upgrade"));
        helper.assertTrue(power != null, "配方没被加载：motor_power_upgrade");
        helper.assertTrue(power instanceof ShapedRecipe, "动力升级模块应为有序合成");
        var pIng = ((ShapedRecipe) power).getIngredients();
        helper.assertTrue(pIng.size() == 9, "动力升级模块应为 3×3，实际 " + pIng.size());
        for (int slot : new int[]{1, 3, 5, 7}) {
            String wire = firstItemId(pIng.get(slot));
            helper.assertTrue(wire.equals("create_photonics:copper_wire")
                            || wire.equals("createaddition:copper_wire"),
                    "动力升级模块第 " + (slot / 3) + " 行第 " + (slot % 3) + " 列应为铜线（标签 copper_wires），实际 " + wire);
        }
        for (int slot : new int[]{0, 2, 6, 8}) {
            helper.assertTrue(pIng.get(slot).getItems().length == 0,
                    "动力升级模块第 " + (slot / 3) + " 行第 " + (slot % 3) + " 列应为空格");
        }
        helper.assertTrue("create:iron_sheet".equals(firstItemId(pIng.get(4))),
                "动力升级模块中心应为铁板，实际 " + firstItemId(pIng.get(4)));
        helper.assertTrue(power.getResultItem(helper.getLevel().registryAccess())
                        .is(ModBlocks.MOTOR_POWER_UPGRADE_ITEM.get()),
                "动力升级模块的产物不对：" + power.getResultItem(helper.getLevel().registryAccess()));

        helper.succeed();
    }
}

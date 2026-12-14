package com.example.createphotonics.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 守卫：本模组<b>每一个已注册物品</b>都必须出现在自己的创造模式物品栏里。
 *
 * <h2>为什么需要这条</h2>
 * 方块、物品、方块实体三者注册齐了，{@code javac} 不会报错、服务端也不会打日志，
 * 但只要忘了在 {@code PhotonicsMod} 的 {@code displayItems} 里加一行，
 * 玩家在创造模式物品栏里就<b>根本找不到这件东西</b> —— 小电机就这么漏过一次。
 * 这类"静默缺失"只能靠遍历注册表来守。
 *
 * <h2>口径</h2>
 * 在服务端真的跑一次标签页的 {@code displayItems}（用空权限集合 + `hasPermissions=true`），
 * 把产出的物品收起来，再和 {@code BuiltInRegistries.ITEM} 里本模组的物品做差集。
 * 不硬编码清单：新增方块物品时忘了加进去，这条会直接红。
 *
 * <p>没有对应物品的方块（{@code ykk_motor_extension} / {@code small_motor_extension}）
 * 本来就不注册 {@code BlockItem}，所以不在遍历结果里，不需要白名单。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class ModCreativeTabTest {

    private static final String MOD_ID = "create_photonics";

    @GameTest(template = "panelarena", skyAccess = true, batch = "tab", timeoutTicks = 40)
    public void everyModItemIsInCreativeTab(GameTestHelper helper) {
        CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.get(
                ResourceLocation.fromNamespaceAndPath(MOD_ID, "main"));
        helper.assertTrue(tab != null, "找不到本模组的创造模式物品栏（TABS 没注册？）");

        // 真的跑一遍 displayItems：FeatureFlagSet 用原版默认、hasPermissions=true（否则部分物品不显示）。
        // {@code buildContents} 是原版/NeoForge 真正用的入口（内部还会发 BuildCreativeModeTabContents 事件），
        // 比直接调生成器更接近玩家实际看到的东西；`getDisplayItemsGenerator` 是私有的。
        CreativeModeTab.ItemDisplayParameters params = new CreativeModeTab.ItemDisplayParameters(
                FeatureFlags.VANILLA_SET, true, helper.getLevel().registryAccess());
        tab.buildContents(params);
        Set<Item> shown = new HashSet<>();
        for (ItemStack stack : tab.getDisplayItems()) {
            shown.add(stack.getItem());
        }

        // 空转保护：标签页至少要产出一些东西，否则后面的差集恒为空、用例永远绿
        helper.assertTrue(!shown.isEmpty(),
                "创造模式物品栏产出为空 —— 用例本身空转了（displayItems 没被执行？）");

        List<String> missing = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            if (!MOD_ID.equals(id.getNamespace())) {
                continue;
            }
            if (!shown.contains(item)) {
                missing.add(id.getPath());
            }
        }
        helper.assertTrue(missing.isEmpty(),
                "这些物品已注册但没加进创造模式物品栏（玩家在游戏里拿不到）：" + missing);
        helper.succeed();
    }
}

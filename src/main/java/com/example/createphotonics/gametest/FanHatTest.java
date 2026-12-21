package com.example.createphotonics.gametest;

import com.example.createphotonics.effect.ModEffects;
import com.example.createphotonics.item.AaCellItem;
import com.example.createphotonics.item.FanHatItem;
import com.example.createphotonics.item.FanHatState;
import com.example.createphotonics.item.ModItems;
import com.example.createphotonics.recipe.FanHatEjectRecipe;
import com.example.createphotonics.recipe.FanHatInsertRecipe;
import java.util.List;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import com.mojang.authlib.GameProfile;
import java.util.UUID;

/**
 * 风扇鸭舌帽：换电池的两条配方 + 状态组件 + 效果注册。
 *
 * <h2>为什么这批用例不跑"冷热判定"</h2>
 * 冷热判定读的是**玩家所在群系的基温**，而 GameTest 的结构模板固定在同一个群系里，
 * 硬造一个"热群系"要么改模板要么假造 Level —— 两条都比"直接调用被测逻辑"更容易骗自己。
 * 所以这里测的是**可判定的部分**：配方/组件/注册/扣电；冷热切换留进游戏手测（已写进任务清单）。
 *
 * <p>踩过的坑：{@code CraftingInput.of(w, h, items)} 要求 **items.size() == w*h**，
 * 之前给 (2,1) 只塞 1 个物品，结果 {@code getItem(1)} 越界、三条用例一起红（错误信息只有 "Index: 1 Size: 1"）。
 * 单物品一律用 (1,1)。
 *
 * <p>两条配方都走真实对象（{@code new FanHatInsertRecipe(...)}）与真实
 * {@link CraftingInput}，不碰私有字段。
 */
@GameTestHolder("create_photonics")
@PrefixGameTestTemplate(false)
public class FanHatTest {

    private static ItemStack emptyHat() {
        return new ItemStack(ModItems.FAN_HAT.get());
    }

    private static ItemStack hatWith(int energy) {
        ItemStack hat = emptyHat();
        FanHatState.set(hat, FanHatState.EMPTY.withBattery(energy));
        return hat;
    }

    private static ItemStack cell(int energy) {
        ItemStack cell = new ItemStack(ModItems.AA_CELL.get());
        AaCellItem.setEnergy(cell, energy);
        return cell;
    }

    // ---------------------------------------------------------------- 装电池

    /**
     * 装电池：帽子拿到的电量 = **电池当前电量**（不是无条件满电）。
     *
     * <p>这条同时是"没有赚差价路径"的根据：电池来多少，帽子就多少。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void insertMovesCellEnergyIntoHat(GameTestHelper helper) {
        FanHatInsertRecipe recipe = new FanHatInsertRecipe(CraftingBookCategory.MISC);
        ItemStack hat = emptyHat();
        ItemStack cell = cell(30_000);
        CraftingInput input = CraftingInput.of(2, 1, List.of(hat, cell));

        helper.assertTrue(recipe.matches(input, helper.getLevel()), "空帽子 + 有电电池应当匹配");
        ItemStack out = recipe.assemble(input, helper.getLevel().registryAccess());
        helper.assertTrue(out.getItem() == ModItems.FAN_HAT.get(), "结果应是帽子");
        helper.assertTrue(FanHatState.of(out).hasBattery(), "结果应带电池");
        helper.assertTrue(FanHatState.of(out).energy() == 30_000,
                "帽子电量应等于电池电量 30000，实际 " + FanHatState.of(out).energy());
        helper.succeed();
    }

    /** 负向对照：帽子已经有电池时**不能**再装（否则等于免费加电） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void insertRejectedWhenBatteryAlreadyPresent(GameTestHelper helper) {
        FanHatInsertRecipe recipe = new FanHatInsertRecipe(CraftingBookCategory.MISC);
        CraftingInput input = CraftingInput.of(2, 1, List.of(hatWith(1_000), cell(30_000)));
        helper.assertTrue(!recipe.matches(input, helper.getLevel()),
                "已有电池的帽子不该再匹配装电池配方");
        helper.succeed();
    }

    /** 负向对照：两颗电池/两顶帽子都不该匹配（避免"一次塞一堆"的歧义） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void insertRejectedOnAmbiguousInput(GameTestHelper helper) {
        FanHatInsertRecipe recipe = new FanHatInsertRecipe(CraftingBookCategory.MISC);
        helper.assertTrue(!recipe.matches(
                        CraftingInput.of(3, 1, List.of(emptyHat(), cell(30_000), cell(30_000))),
                        helper.getLevel()),
                "两颗电池不该匹配");
        helper.assertTrue(!recipe.matches(
                        CraftingInput.of(2, 1, List.of(emptyHat(), emptyHat())),
                        helper.getLevel()),
                "两顶帽子不该匹配");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 拆电池

    /**
     * 拆电池：输出带**全部余电**的电池，帽子回合成栏且变空。
     *
     * <p>这是用户口径"随时可拆、余电回电池"的判定点：三条断言缺一不可。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void ejectReturnsRemainingChargeAndEmptiesHat(GameTestHelper helper) {
        FanHatEjectRecipe recipe = new FanHatEjectRecipe(CraftingBookCategory.MISC);
        CraftingInput input = CraftingInput.of(1, 1, List.of(hatWith(21_000)));

        helper.assertTrue(recipe.matches(input, helper.getLevel()), "有电池的帽子应匹配拆电池配方");

        ItemStack cellOut = recipe.assemble(input, helper.getLevel().registryAccess());
        helper.assertTrue(cellOut.getItem() == ModItems.AA_CELL.get(), "结果应是 5 号电池");
        helper.assertTrue(AaCellItem.energyOf(cellOut) == 21_000,
                "电池应带走 21000 余电，实际 " + AaCellItem.energyOf(cellOut));

        NonNullList<ItemStack> remaining = recipe.getRemainingItems(input);
        helper.assertTrue(remaining.size() == input.size(), "剩余物列表尺寸应与输入一致");
        helper.assertTrue(remaining.get(0).getItem() == ModItems.FAN_HAT.get(), "合成栏里应留下帽子");
        helper.assertTrue(!FanHatState.of(remaining.get(0)).hasBattery(), "留下的帽子应变成空电池");
        helper.assertTrue(FanHatState.of(remaining.get(0)).energy() == 0, "留下的帽子电量应为 0");
        helper.succeed();
    }

    /** 负向对照：空帽子不该匹配拆电池（没有电池可拆） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void ejectRejectedOnEmptyHat(GameTestHelper helper) {
        FanHatEjectRecipe recipe = new FanHatEjectRecipe(CraftingBookCategory.MISC);
        helper.assertTrue(!recipe.matches(CraftingInput.of(1, 1, List.of(emptyHat())),
                helper.getLevel()), "空帽子不该匹配拆电池配方");
        helper.succeed();
    }

    /** 装/拆一次往返：电量一分不差（21 000 进 → 21 000 出） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void roundTripKeepsCharge(GameTestHelper helper) {
        FanHatInsertRecipe insert = new FanHatInsertRecipe(CraftingBookCategory.MISC);
        FanHatEjectRecipe eject = new FanHatEjectRecipe(CraftingBookCategory.MISC);

        CraftingInput in = CraftingInput.of(2, 1, List.of(emptyHat(), cell(21_000)));
        ItemStack charged = insert.assemble(in, helper.getLevel().registryAccess());

        CraftingInput ejectInput = CraftingInput.of(1, 1, List.of(charged));
        ItemStack back = eject.assemble(ejectInput, helper.getLevel().registryAccess());
        helper.assertTrue(AaCellItem.energyOf(back) == 21_000,
                "往返一次电量应仍是 21000，实际 " + AaCellItem.energyOf(back));
        helper.succeed();
    }

    // ---------------------------------------------------------------- 电池电量口径

    /** 没有组件的 5 号电池 = 满电；写了组件才可能半电（老存档/现有配方因此完全不受影响） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void aaCellWithoutComponentCountsAsFull(GameTestHelper helper) {
        ItemStack fresh = new ItemStack(ModItems.AA_CELL.get());
        helper.assertTrue(fresh.get(com.example.createphotonics.item.ModDataComponents.AA_CELL_ENERGY) == null, "刚合成的电池不该带电量组件");
        helper.assertTrue(AaCellItem.energyOf(fresh) == AaCellItem.capacity(),
                "没有组件应视为满电 " + AaCellItem.capacity() + "，实际 " + AaCellItem.energyOf(fresh));

        ItemStack half = cell(25_000);
        helper.assertTrue(half.get(com.example.createphotonics.item.ModDataComponents.AA_CELL_ENERGY) != null, "半电电池应带组件");
        helper.assertTrue(AaCellItem.energyOf(half) == 25_000, "半电电池电量应为 25000");

        // 写回满电时移除组件 → 还能和刚合成的电池并堆
        AaCellItem.setEnergy(half, AaCellItem.capacity());
        helper.assertTrue(half.get(com.example.createphotonics.item.ModDataComponents.AA_CELL_ENERGY) == null, "写回满电后应移除组件");
        helper.assertTrue(ItemStack.isSameItemSameComponents(fresh, half),
                "满电电池应与刚合成的电池同构（才能并堆）");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 扣电

    /** 扣电：按 draw×ticks 扣，扣不满则扣到 0 为止，空电池不再扣 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void drainStopsAtZero(GameTestHelper helper) {
        ItemStack hat = hatWith(100);
        int perTick = com.example.createphotonics.PhotonicsConfig.FAN_HAT_DRAW.get();
        helper.assertTrue(perTick > 0, "测试前提：配置里耗电应大于 0");

        int taken = FanHatItem.drain(hat, 1);
        helper.assertTrue(taken == perTick, "1 tick 应扣 " + perTick + "，实际 " + taken);

        // 一次扣 1000 tick，只应扣掉剩下的
        int rest = FanHatState.of(hat).energy();
        int taken2 = FanHatItem.drain(hat, 1_000);
        helper.assertTrue(taken2 == rest, "应只扣掉剩余 " + rest + "，实际 " + taken2);
        helper.assertTrue(FanHatState.of(hat).energy() == 0, "扣完后电量应为 0");

        helper.assertTrue(FanHatItem.drain(hat, 1) == 0, "空电池不该再扣出负数");
        helper.assertTrue(FanHatState.of(hat).energy() == 0, "空电池电量应保持 0");

        // 没有电池时扣电不该凭空造出电量/组件
        ItemStack noBattery = emptyHat();
        helper.assertTrue(FanHatItem.drain(noBattery, 100) == 0, "没电池不该扣电");
        helper.assertTrue(!FanHatState.of(noBattery).hasBattery(), "没电池不该变成有电池");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 注册面

    /** 效果 id 必须是拼音：图标按注册名去 textures/mob_effect/<id>.png 找，id 写错就是紫黑块 */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void effectIdsArePinyin(GameTestHelper helper) {
        var coolKey = BuiltInRegistries.MOB_EFFECT.getKey(ModEffects.COOL.get());
        var chillKey = BuiltInRegistries.MOB_EFFECT.getKey(ModEffects.CHILL.get());
        helper.assertTrue(coolKey != null && "create_photonics:liangshuang".equals(coolKey.toString()),
                "凉爽的注册名应为 create_photonics:liangshuang，实际 " + coolKey);
        helper.assertTrue(chillKey != null && "create_photonics:zhaoliang".equals(chillKey.toString()),
                "着凉的注册名应为 create_photonics:zhaoliang，实际 " + chillKey);
        helper.succeed();
    }

    /** 帽子必须能戴在头盔槽（1.21.1 靠 ArmorItem 实现 Equipable，不靠组件） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void hatIsHeadEquippable(GameTestHelper helper) {
        ItemStack hat = emptyHat();
        Equipable equipable = Equipable.get(hat);
        helper.assertTrue(equipable != null, "帽子应当是可装备物品（Equipable）");
        helper.assertTrue(equipable.getEquipmentSlot() == EquipmentSlot.HEAD,
                "帽子应戴在头盔槽，实际 " + equipable.getEquipmentSlot());
        helper.succeed();
    }

    /**
     * 没装 Curios 时，头饰栏兼容那条路必须**整条静默**：判据返回 false，且不能因为
     * 类加载去碰 Curios 的类（Curios 是 compileOnly，测试运行时根本不存在）。
     *
     * <p>这条用例的价值就是把「ModList 门禁 + 嵌套类隔离」从口头约定变成会红的断言。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void curiosCompatGateIsInert(GameTestHelper helper) {
        var player = helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        helper.assertTrue(!com.example.createphotonics.compat.CuriosCompat.isWornInCurios(player),
                "没装 Curios 时头饰栏判定必须是 false");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 光伏款

    /**
     * 两个变体的 {@code solar} 标志必须落在物品上。
     *
     * <p>这条挡的是"注册时忘了传 true/false"——那种错在游戏里表现为
     * "光伏款晒一天也不充电"，没有任何报错。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void solarFlagMatchesVariant(GameTestHelper helper) {
        helper.assertTrue(ModItems.FAN_HAT.get() instanceof FanHatItem normal && !normal.isSolar(),
                "普通款必须是 solar=false");
        helper.assertTrue(ModItems.SOLAR_FAN_HAT.get() instanceof FanHatItem solar && solar.isSolar(),
                "光伏款必须是 solar=true");
        helper.succeed();
    }

    /**
     * **装电池不能把光伏款降级成普通款**。
     *
     * <p>这是一个真实踩过的 bug：{@code assemble} 里原来写死 {@code new ItemStack(ModItems.FAN_HAT.get())}，
     * 只有一个变体时完全看不出来，加了第二个变体才暴露。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void insertPreservesHatVariant(GameTestHelper helper) {
        FanHatInsertRecipe recipe = new FanHatInsertRecipe(CraftingBookCategory.MISC);

        ItemStack solarHat = new ItemStack(ModItems.SOLAR_FAN_HAT.get());
        CraftingInput in = CraftingInput.of(2, 1, List.of(solarHat, cell(30_000)));
        helper.assertTrue(recipe.matches(in, helper.getLevel()), "光伏款空帽子应能装电池");
        ItemStack out = recipe.assemble(in, helper.getLevel().registryAccess());
        helper.assertTrue(out.getItem() == ModItems.SOLAR_FAN_HAT.get(),
                "装完电池后必须仍是光伏款，实际 " + out.getItem());
        helper.assertTrue(FanHatState.of(out).energy() == 30_000, "电量仍应搬过来");

        // 负向对照：普通款装完仍是普通款
        CraftingInput in2 = CraftingInput.of(2, 1, List.of(emptyHat(), cell(30_000)));
        ItemStack out2 = recipe.assemble(in2, helper.getLevel().registryAccess());
        helper.assertTrue(out2.getItem() == ModItems.FAN_HAT.get(), "普通款装完应仍是普通款");
        helper.succeed();
    }

    /** 拆电池时帽子种类也必须保留（{@code getRemainingItems} 用的是输入物品本身） */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void ejectPreservesHatVariant(GameTestHelper helper) {
        FanHatEjectRecipe recipe = new FanHatEjectRecipe(CraftingBookCategory.MISC);
        ItemStack solarHat = new ItemStack(ModItems.SOLAR_FAN_HAT.get());
        FanHatState.set(solarHat, FanHatState.EMPTY.withBattery(21_000));

        CraftingInput in = CraftingInput.of(1, 1, List.of(solarHat));
        helper.assertTrue(recipe.matches(in, helper.getLevel()), "光伏款有电池时应能拆");
        NonNullList<ItemStack> remaining = recipe.getRemainingItems(in);
        helper.assertTrue(remaining.get(0).getItem() == ModItems.SOLAR_FAN_HAT.get(),
                "拆完电池后必须仍是光伏款，实际 " + remaining.get(0).getItem());
        helper.succeed();
    }

    /**
     * 生成器必须把光伏板的面分到第二张贴图那一桶里。
     *
     * <p>2 个面板立方体只有部分面用 {@code photovoltaic.png}（实测 2 个面），
     * 扇叶完全不用第二张。这条守的是"生成器泛化后分桶没写坏"。
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void solarGeometryUsesSecondTextureLayer(GameTestHelper helper) {
        helper.assertTrue(com.example.createphotonics.client.SolarFanHatGeometry.HAT.length > 0,
                "光伏款第一层几何不能为空");
        helper.assertTrue(com.example.createphotonics.client.SolarFanHatGeometry.HAT_TEX1.length == 2 * 20,
                "光伏板应恰好 2 个面（2×20 float），实际 " + com.example.createphotonics.client.SolarFanHatGeometry.HAT_TEX1.length);
        helper.assertTrue(com.example.createphotonics.client.SolarFanHatGeometry.FAN_TEX1.length == 0,
                "扇叶不该用第二张贴图");
        helper.succeed();
    }

    // ---------------------------------------------------------------- 没戴时的收尾 / 早退（0.6.4）

    /**
     * 物品栏里没戴的帽子每 tick 都会走 inventoryTick 的"没戴 → onUnequipped"分支；
     * 0.6.4 给 onUnequipped 加了早退（无效果 + 无冷气进度时直接返回）。
     * 这里守住两件事：
     * <ul>
     *   <li>早退不能把该清的东西漏掉（冷气进度、COOL/CHILL 效果）；</li>
     *   <li>清过一次后再调多少次都幂等（无效果时早退，不再动状态；帽子的电池/电量保持不变）。</li>
     * </ul>
     */
    @GameTest(template = "panelarena", skyAccess = true, batch = "fanhat", timeoutTicks = 60)
    public void unequippedEarlyOutStillCleansAndIsIdempotent(GameTestHelper helper) {
        ServerPlayer player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(
                UUID.nameUUIDFromBytes("fanhat/unequip".getBytes()), "fanhat_unequip"));

        // ① 有冷气进度 + COOL/CHILL 效果 → 必须都清掉；带电池的电量保留
        ItemStack hat = new ItemStack(ModItems.FAN_HAT.get());
        FanHatState.set(hat, new FanHatState(true, 1234, 7));
        player.addEffect(new MobEffectInstance(ModEffects.COOL, 200));
        player.addEffect(new MobEffectInstance(ModEffects.CHILL, 200));
        FanHatItem.onUnequipped(hat, player);
        helper.assertTrue(!player.hasEffect(ModEffects.COOL) && !player.hasEffect(ModEffects.CHILL),
                "onUnequipped 应撤掉 COOL/CHILL 两个效果");
        helper.assertTrue(FanHatState.of(hat).coldTicks() == 0,
                "冷气进度应清零，实际 " + FanHatState.of(hat).coldTicks());
        helper.assertTrue(FanHatState.of(hat).energy() == 1234 && FanHatState.of(hat).hasBattery(),
                "收尾不应动电池/电量，实际 " + FanHatState.of(hat));

        // ② 再调两次（= 后续每 tick 的对物品栏帽子的调用）→ 幂等，早退不改状态
        FanHatItem.onUnequipped(hat, player);
        FanHatItem.onUnequipped(hat, player);
        helper.assertTrue(FanHatState.of(hat).coldTicks() == 0 && FanHatState.of(hat).energy() == 1234,
                "重复调用应保持幂等，实际 " + FanHatState.of(hat));

        // ③ 帽子本身没有状态（EMPTY），但玩家身上还有残留效果 → 早退不能跳过清除
        ItemStack bareHat = new ItemStack(ModItems.FAN_HAT.get());
        player.addEffect(new MobEffectInstance(ModEffects.COOL, 200));
        FanHatItem.onUnequipped(bareHat, player);
        helper.assertTrue(!player.hasEffect(ModEffects.COOL),
                "无状态帽子 + 残留 COOL 效果时也必须清除（早退只在'无效果且无冷气'时成立）");
        helper.succeed();
    }
}

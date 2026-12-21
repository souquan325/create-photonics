package com.example.createphotonics.item;

import com.example.createphotonics.PhotonicsMod;
import net.minecraft.world.item.Item;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * 金属线（铜线 / 金线）—— 仅在 Create Crafts &amp; Additions 缺席时注册。
 *
 * <h2>为什么做成条件注册</h2>
 * 本模组的配方用 <b>物品标签</b> {@code create_photonics:copper_wires} /
 * {@code gold_wires} 引用线材，而不是写死某个物品 id。标签内容按安装情况二选一：
 *
 * <pre>
 *   装了 C&amp;A   → createaddition:copper_wire     （我们的物品不注册，不会在物品栏出现）
 *   没装 C&amp;A   → create_photonics:copper_wire   （用本模组自带的）
 * </pre>
 *
 * 两者都在标签里以 {@code required: false} 声明，缺失的一方被静默跳过，
 * 所以任意安装组合下标签都不会报错，配方也始终能匹配到当前可用的那一种。
 *
 * <h2>为什么在注册阶段就判断，而不是运行时判断</h2>
 * 如果无条件注册，再在物品栏里隐藏，物品仍然存在于注册表：玩家能通过
 * {@code /give} 拿到，也会和 C&amp;A 的线材形成两个可互换但不统一的物品。
 * 条件注册从根上避免这种「同名异物」。
 *
 * @see com.example.createphotonics.recipe.WireCuttingRecipe 无 C&amp;A 时用剪刀从锭上取线
 */
public final class ModItems {

    /** Create Crafts &amp; Additions 的 modid */
    public static final String CREATE_ADDITIONS = "createaddition";

    /**
     * 延迟到调用时求值，而不是静态字段初始化。
     * 静态字段会在类加载瞬间求值，此时 {@code ModList} 是否就绪取决于类首次被引用的时机；
     * 做成方法可以保证每次都在「需要它的那一刻」读取，避免初始化顺序问题。
     */
    public static boolean hasCreateAdditions() {
        return ModList.get().isLoaded(CREATE_ADDITIONS);
    }

    /** 仅在无 C&amp;A 时非 null */
    public static DeferredItem<Item> COPPER_WIRE;
    /** 仅在无 C&amp;A 时非 null */
    public static DeferredItem<Item> GOLD_WIRE;

    /**
     * 5 号电池：纯物品，不放置；单片 0.05 M（方案 A：只作材料，不做充放电）。
     *
     * <p>0.5.0 起换成 {@link AaCellItem}：多了一个**可选**的电量组件，用来给
     * "从风扇鸭舌帽里拆出来的半电电池"带余电。没有组件 = 满电，所以老存档与现有配方都不受影响。
     */
    public static final DeferredItem<Item> AA_CELL = PhotonicsMod.ITEMS.register(
            "aa_cell", () -> new AaCellItem(new Item.Properties().stacksTo(64),
                    "tooltip.create_photonics.aa_cell.", 1, 2, 2, 1));

    /**
     * 风扇鸭舌帽（普通款）。
     *
     * <p>不是可放置方块，是戴在头盔槽的 {@link net.minecraft.world.item.ArmorItem}：
     * 1.21.1 里 {@code ArmorItem} 实现了 {@code Equipable}，所以"能戴"是白送的，
     * 不需要额外注册 {@code EQUIPPABLE} 组件（那是 1.21.2 以后才有的东西）。
     */
    public static final DeferredItem<Item> FAN_HAT = PhotonicsMod.ITEMS.register(
            "fan_hat", () -> new FanHatItem(ModArmorMaterials.FAN_HAT, new Item.Properties(), false));

    /** 风扇鸭舌帽（光伏款）：帽檐两侧各一块光伏板，日照下给电池充电 */
    public static final DeferredItem<Item> SOLAR_FAN_HAT = PhotonicsMod.ITEMS.register(
            "solar_fan_hat", () -> new FanHatItem(ModArmorMaterials.SOLAR_FAN_HAT, new Item.Properties(), true));

    /** 5 号电池组：9 片单体组合，0.45 M */
    public static final DeferredItem<Item> AA_CELL_PACK = PhotonicsMod.ITEMS.register(
            "aa_cell_pack", () -> new DescribedItem.Item0(new Item.Properties().stacksTo(16),
                    "tooltip.create_photonics.aa_cell_pack.", 1, 2, 2, 1));

    /** 电池叠片：工作台 锌锭+红石+铜板 的中间产物 */
    public static final DeferredItem<Item> BATTERY_LAMINATE = PhotonicsMod.ITEMS.register(
            "battery_laminate", () -> new Item(new Item.Properties()));

    /** 超薄电池叠片：电池叠片经动力冲压机压 5 次 */
    public static final DeferredItem<Item> THIN_BATTERY_LAMINATE = PhotonicsMod.ITEMS.register(
            "thin_battery_laminate", () -> new Item(new Item.Properties()));

    /** 冲压阶段的过渡物品 */
    public static final DeferredItem<Item> BATTERY_LAMINATE_INCOMPLETE = PhotonicsMod.ITEMS.register(
            "battery_laminate_incomplete", () -> new Item(new Item.Properties()));

    /** 刀片电池簇框架的序列组装过渡物品 */
    public static final DeferredItem<Item> BLADE_FRAME_INCOMPLETE = PhotonicsMod.ITEMS.register(
            "blade_battery_frame_incomplete", () -> new Item(new Item.Properties()));

    /** 模块化电机的序列组装过渡物品（0.6.5；外观与黄铜框架一致，直接用 block/brass_frame 模型） */
    public static final DeferredItem<Item> MODULAR_MOTOR_INCOMPLETE = PhotonicsMod.ITEMS.register(
            "modular_motor_incomplete", () -> new Item(new Item.Properties()));

    private ModItems() {}

    /**
     * 条件注册兜底线材。必须在 {@code ITEMS.register(modBus)} <b>之前</b>调用。
     *
     * @return 是否真的注册（false 表示检测到 C&amp;A，沿用它的线材）
     */
    public static boolean registerFallbackWires() {
        if (hasCreateAdditions()) {
            return false;
        }
        COPPER_WIRE = PhotonicsMod.ITEMS.register(
                "copper_wire", () -> new Item(new Item.Properties()));
        GOLD_WIRE = PhotonicsMod.ITEMS.register(
                "gold_wire", () -> new Item(new Item.Properties()));
        return true;
    }
}

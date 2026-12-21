package com.example.createphotonics;

import com.example.createphotonics.block.BatteryBlock;
import com.example.createphotonics.block.ModBlocks;
import com.example.createphotonics.block.PowerCableBlock;
import com.example.createphotonics.block.SolarPanelBlock;
import com.example.createphotonics.item.ModItems;
import com.example.createphotonics.recipe.WireCuttingRecipe;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 光伏学（Create: Photonics）
 * 第一版只做光伏板：暴露天空时按太阳高度、天气发电，能量以 FE 形式存在方块里。
 * 电动机（FE → 旋转动力）留到下一版。
 */
@Mod(PhotonicsMod.MOD_ID)
public class PhotonicsMod {
    public static final String MOD_ID = "create_photonics";

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD_ID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MOD_ID);

    /**
     * Create 的机械臂交互点类型（NeoForge 注册表，Create 6 才开放的扩展点）。
     *
     * <p>注册表键来自 {@code CreateRegistries.ARM_INTERACTION_POINT_TYPE} ——
     * {@code AllArmInteractionPointTypes.register} 是私有的，第三方只能走这里。
     */
    public static final DeferredRegister<com.simibubi.create.content.kinetics.mechanicalArm.ArmInteractionPointType> ARM_POINT_TYPES =
            DeferredRegister.create(com.simibubi.create.api.registry.CreateRegistries.ARM_INTERACTION_POINT_TYPE, MOD_ID);

    public static final net.neoforged.neoforge.registries.DeferredHolder<
            com.simibubi.create.content.kinetics.mechanicalArm.ArmInteractionPointType,
            com.example.createphotonics.block.BladeFrameArmPoint.Type> BLADE_FRAME_ARM =
            ARM_POINT_TYPES.register("blade_battery_frame",
                    com.example.createphotonics.block.BladeFrameArmPoint.Type::new);
    /**
     * 配方序列化器。
     *
     * <p>只注册序列化器、不注册 RecipeType：剪线配方通过
     * {@code CraftingRecipe} 的默认 {@code getType()} 落在 {@code RecipeType.CRAFTING} 桶里，
     * 这样工作台才能识别它并在 {@code ResultSlot} 里结算剩余物品。
     */
    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, MOD_ID);

    /**
     * 音效事件。
     *
     * <p>YKK 电机是"启动 + 循环"两段：启动放完一次，之后循环音无缝接上
     * （两个 ogg 由 {@code tools/split_ykk_sfx.py} 在同一个循环接缝处切分，
     * 所以交接处就是同一信号的相邻样本）。播放逻辑见 {@code client/YkkMotorSound}。
     */
    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(Registries.SOUND_EVENT, MOD_ID);

    /**
     * 盔甲材质（风扇鸭舌帽）。
     *
     * <p>1.21.1 的 {@code ArmorMaterial} 是**注册表对象**（{@code BuiltInRegistries.ARMOR_MATERIAL}），
     * 不是 1.20 那种 builder + 枚举。它的 {@code Layer#resolveTexture} 把材质名解析成
     * {@code textures/models/armor/<name>_layer_1.png} —— 见 {@code ModArmorMaterials} 的注释。
     */
    public static final DeferredRegister<net.minecraft.world.item.ArmorMaterial> ARMOR_MATERIALS =
            DeferredRegister.create(Registries.ARMOR_MATERIAL, MOD_ID);

    /**
     * 状态效果（凉爽 / 着凉）。
     *
     * <p>图标不是注册出来的：原版按**效果注册名**去 {@code textures/mob_effect/<id>.png} 找，
     * 所以 id 直接用拼音 {@code liangshuang} / {@code zhaoliang}。
     */
    public static final DeferredRegister<net.minecraft.world.effect.MobEffect> MOB_EFFECTS =
            DeferredRegister.create(Registries.MOB_EFFECT, MOD_ID);

    /**
     * 物品组件（帽子状态、5 号电池余电）。
     *
     * <p>用组件而不是 {@code Map<UUID, …>} 或 NBT 手写：存档、网络同步、合并堆叠比对
     * 都由 Minecraft 负责，代码里不留任何缓存。
     */
    public static final DeferredRegister<net.minecraft.core.component.DataComponentType<?>> DATA_COMPONENTS =
            DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, MOD_ID);

    public static final DeferredHolder<SoundEvent, SoundEvent> YKK_MOTOR_START =
            SOUNDS.register("ykk_motor_start", () -> variableRange("ykk_motor_start"));
    public static final DeferredHolder<SoundEvent, SoundEvent> YKK_MOTOR_LOOP =
            SOUNDS.register("ykk_motor_loop", () -> variableRange("ykk_motor_loop"));

    /** 小电机音效：与 YKK 同一套播放结构，独立事件，便于以后换素材不影响 YKK */
    public static final DeferredHolder<SoundEvent, SoundEvent> SMALL_MOTOR_START =
            SOUNDS.register("small_motor_start", () -> variableRange("small_motor_start"));
    public static final DeferredHolder<SoundEvent, SoundEvent> SMALL_MOTOR_LOOP =
            SOUNDS.register("small_motor_loop", () -> variableRange("small_motor_loop"));

    /**
     * 风扇鸭舌帽：着凉时不定时"吸鼻涕"。
     *
     * <p>三段素材挂在**同一个事件**下（{@code sounds.json} 里三条），原版每次播放按权重随机取一条 ——
     * 正好就是"三段随机触发"，不需要自己写随机。
     *
     * <p>用**可变距离**而不是电机那套 32 格定距：这是玩家自己身上的声音（原版 burp 一类同理），
     * 定距会把它按"机器"的量级传出去。
     *
     * <p>素材实测（不是 44.1k/mono，与电机那批不同）：全为 Ogg Vorbis、立体声、22050 Hz，
     * 时长 0.540 / 1.120 / 0.680 s。原版只要求 Ogg Vorbis，播放没有问题。
     */
    public static final DeferredHolder<SoundEvent, SoundEvent> HAT_SNIFFLE =
            SOUNDS.register("hat_sniffle", () -> playerSound("hat_sniffle"));

    /**
     * 机器音的固定传播范围：**16 格**。
     *
     * <p>Create Diesel Generators 的 {@code EngineSoundInstance} 不设 attenuation
     * （默认 LINEAR），音效事件走默认 16 格。本项目按需求取 **32 格** ——
     * 比 CDG 大一档，因为我们的电机是"固定安装、长时间运行"，玩家常在稍远处工作。
     *
     * <p>注意仍然要**固定范围**（{@code createFixedRangeEvent}）而不是可变距离：
     * 后者没有硬上限，会传得远超预期。
     */
    private static final float MOTOR_SOUND_RANGE = 32.0F;

    private static SoundEvent variableRange(String path) {
        return SoundEvent.createFixedRangeEvent(
                ResourceLocation.fromNamespaceAndPath(MOD_ID, path), MOTOR_SOUND_RANGE);
    }

    /** 玩家身上的声音：可变距离（沿用原版 burp / 打嗝那类的做法），不套机器的 32 格硬上限 */
    private static SoundEvent playerSound(String path) {
        return SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath(MOD_ID, path));
    }

    public PhotonicsMod(IEventBus modBus, ModContainer container) {
        // ⚠ 必须在任何 *.register(modBus) 之前触发这三个类的静态初始化：
        // 它们里面的 DeferredHolder 是在**类初始化**时注册的，晚于 RegisterEvent 就会抛
        // "Cannot register new entries to DeferredRegister after RegisterEvent has been fired"。
        // 0.5.0 第一版就踩了：AaCellItem 是在 ITEMS 的 RegisterEvent 期间（供应商构造实例时）才被初始化。
        com.example.createphotonics.item.ModDataComponents.touch();
        com.example.createphotonics.item.ModArmorMaterials.touch();
        com.example.createphotonics.effect.ModEffects.touch();
        // COMMON 两端都加载：客户端的物品栏提示 / 眼镜面板要读到和服务端一致的系数与能量池容量
        container.registerConfig(ModConfig.Type.COMMON, PhotonicsConfig.SPEC);

        ModBlocks.register(modBus);
        ARM_POINT_TYPES.register(modBus);

        RECIPE_SERIALIZERS.register("wire_cutting", () -> WireCuttingRecipe.SERIALIZER);
        // 风扇鸭舌帽的换电池两条：都是 CustomRecipe（要读/写物品组件，普通配方做不到）
        RECIPE_SERIALIZERS.register("fan_hat_insert",
                () -> com.example.createphotonics.recipe.FanHatInsertRecipe.SERIALIZER);
        RECIPE_SERIALIZERS.register("fan_hat_eject",
                () -> com.example.createphotonics.recipe.FanHatEjectRecipe.SERIALIZER);
        RECIPE_SERIALIZERS.register("fan_hat_dye",
                () -> com.example.createphotonics.recipe.FanHatDyeRecipe.SERIALIZER);
        RECIPE_SERIALIZERS.register(modBus);
        SOUNDS.register(modBus);
        ARMOR_MATERIALS.register(modBus);
        MOB_EFFECTS.register(modBus);
        DATA_COMPONENTS.register(modBus);

        TABS.register("main", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup." + MOD_ID))
                .icon(() -> new ItemStack(ModBlocks.ADVANCED_PANEL_ITEM.get()))
                .displayItems((params, output) -> {
                    output.accept(ModBlocks.BASIC_PANEL_ITEM.get());
                    output.accept(ModBlocks.ADVANCED_PANEL_ITEM.get());
                    output.accept(ModBlocks.BASIC_SEAMLESS_ITEM.get());
  output.accept(ModBlocks.GLASS_CURTAIN_WALL_ITEM.get());
                    for (var colored : ModBlocks.CURTAIN_COLOR_ITEMS) {
                        output.accept(colored.get());
                    }
                    output.accept(ModBlocks.ADVANCED_SEAMLESS_ITEM.get());
                    output.accept(ModBlocks.DOUBLE_GLASS_PANEL_ITEM.get());
                    output.accept(ModBlocks.AA_BATTERY_ITEM.get());
                    output.accept(ModBlocks.ACCUMULATOR_ITEM.get());
                    output.accept(ModBlocks.BLADE_BATTERY_FRAME_ITEM.get());
                    output.accept(ModBlocks.BLADE_BATTERY_MODULE_ITEM.get());
                    output.accept(com.example.createphotonics.item.ModItems.BATTERY_LAMINATE.get());
                    output.accept(com.example.createphotonics.item.ModItems.THIN_BATTERY_LAMINATE.get());
                    output.accept(com.example.createphotonics.item.ModItems.BATTERY_LAMINATE_INCOMPLETE.get());
                    output.accept(com.example.createphotonics.item.ModItems.BLADE_FRAME_INCOMPLETE.get());
                    output.accept(com.example.createphotonics.item.ModItems.AA_CELL.get());
                    output.accept(com.example.createphotonics.item.ModItems.AA_CELL_PACK.get());
                    output.accept(com.example.createphotonics.item.ModItems.FAN_HAT.get());
                    output.accept(com.example.createphotonics.item.ModItems.SOLAR_FAN_HAT.get());
                    output.accept(ModBlocks.YKK_MOTOR_ITEM.get());
                    // 漏加过一次：方块和物品都注册好了、javac 也不报错，但创造模式物品栏里
                    // 就是找不到。`ModCreativeTabTest` 现在会遍历本模组所有已注册物品来守这条。
                    output.accept(ModBlocks.SMALL_MOTOR_ITEM.get());
                    output.accept(ModBlocks.MODULAR_MOTOR_ITEM.get());
                    output.accept(ModBlocks.MOTOR_POWER_UPGRADE_ITEM.get());
                    output.accept(ModBlocks.MOTOR_CAPACITY_UPGRADE_ITEM.get());
                    output.accept(ModBlocks.BRASS_FRAME_ITEM.get());
                    output.accept(com.example.createphotonics.item.ModItems.MODULAR_MOTOR_INCOMPLETE.get());
                    output.accept(ModBlocks.POWER_CABLE_ITEM.get());
                    output.accept(ModBlocks.SOLAR_SAIL_ITEM.get());
                    output.accept(ModBlocks.SILICON_BLOCK_ITEM.get());
output.accept(ModBlocks.REFINED_SILICON_BLOCK_ITEM.get());
                    output.accept(ModBlocks.SILICON_WAFER.get());
                    output.accept(ModBlocks.REFINED_SILICON_WAFER.get());
                    output.accept(ModBlocks.PHOTOVOLTAIC_CELL.get());
                    output.accept(ModBlocks.REFINED_PHOTOVOLTAIC_CELL.get());
                    output.accept(ModBlocks.BIOME_PROBE.get());
                    // 兜底线材：装了 C&A 时这两个为 null，直接跳过，避免 NPE
                    // （此时玩家应当去 C&A 的分类里拿线）
                    if (ModItems.COPPER_WIRE != null) {
                        output.accept(ModItems.COPPER_WIRE.get());
                    }
                    if (ModItems.GOLD_WIRE != null) {
                        output.accept(ModItems.GOLD_WIRE.get());
                    }
                })
                .build());
        TABS.register(modBus);

        modBus.addListener(PhotonicsMod::registerCapabilities);

        // 配置派生值（能量池容量倍数）的缓存失效。
        // Loading 与 Reloading **必须都挂**：前者是启动/首次读取，后者是玩家在游戏内
        // 改配置后触发的重载。只挂 Loading 会让改配置不生效，且症状是「容量不变」这种
        // 静默错误，很难查到是缓存没失效。
        modBus.addListener((ModConfigEvent.Loading event) -> PhotonicsConfig.invalidateDerived());
        modBus.addListener((ModConfigEvent.Reloading event) -> PhotonicsConfig.invalidateDerived());

        // 阵列外观的延迟合并刷新：放置/破坏只登记坐标，tick 末尾统一处理一次。
        // 这三个监听随 mod 生命周期存在，无需注销（mod 不会热卸载）。
        NeoForge.EVENT_BUS.addListener(SolarPanelBlock::onLevelTick);
        // 电池的分组/尾端刷新同样合并到 tick 末尾（同一套"登记 + 合并"策略）
        NeoForge.EVENT_BUS.addListener(BatteryBlock::onLevelTick);
        // 线缆的连接状态：区块加载后补齐"当时对面未加载"的那一面（第三处同一套策略）
        NeoForge.EVENT_BUS.addListener(PowerCableBlock::onLevelTick);
        // 未决面：某个区块加载时，把它边上"当时判不出来"的线缆重新丢进 PENDING。
        // 只靠线缆自己的 onLoad 不够 —— 对面区块里可能一个线缆都没有（比如只放了电瓶）。
        NeoForge.EVENT_BUS.addListener(PowerCableBlock::onChunkLoaded);
        // 风扇鸭舌帽：挖掘速度按倍率改（不走 MINING_EFFICIENCY —— 那个是加绝对值，
        // 且只在基础速度 > 1.0 时生效，空手挖会完全失效；见 ModEffects 的注释）
        NeoForge.EVENT_BUS.addListener(com.example.createphotonics.effect.ModEffects::onBreakSpeed);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            SolarPanelBlock.clearPending();
            BatteryBlock.clearPending();
            PowerCableBlock.clearPending();
        });
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.SOLAR_PANEL_BE.get(),
                (be, side) -> be.getEnergyStorage());
        // 电池六面都能存取；对外暴露的是"整组"视图（容量与电量按组累加）
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.AA_BATTERY_BE.get(),
                (be, side) -> be.getEnergyStorage());
        // 电瓶同样六面可存取；对外是"整片阵列"的视图
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.ACCUMULATOR_BE.get(),
                (be, side) -> be.getEnergyStorage());
        // 刀片电池：框架是整片阵列视图，模组是单方块
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.BLADE_BATTERY_FRAME_BE.get(),
                (be, side) -> be.getEnergyStorage());
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.BLADE_BATTERY_MODULE_BE.get(),
                (be, side) -> be.getEnergyStorage());
        // 电机：只进不出（用 FE 换旋转动力）。
        // 漏注册过一次：BE 自己实现了 IEnergyStorage，但**没登记到这里，外部就永远拿不到**，
        // 表现为"接上电也不转、护目镜一直显示无电"。`MotorCapabilityTest` 现在会走
        // `level.getCapability(...)`（而不是直接问 BE）来守这条 —— 后者绕过了注册，测不出漏项。
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.YKK_MOTOR_BE.get(),
                (be, side) -> be.getEnergyStorage());
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.SMALL_MOTOR_BE.get(),
                (be, side) -> be.getEnergyStorage());
        // 模块化电机：只进不出；整串能量池视图（任一段都注入控制器池）
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.MODULAR_MOTOR_BE.get(),
                (be, side) -> be.getEnergyStorage());
        // 动力线：六面都暴露"整条网络"的直通视图（自身不存电，getEnergyStored 恒 0）。
        // 这条登记也是"线能不能被电机抽到电"的唯一开关 —— 漏了同样是静默失效。
        event.registerBlockEntity(
                Capabilities.EnergyStorage.BLOCK,
                ModBlocks.POWER_CABLE_BE.get(),
                (be, side) -> be.getEnergyStorage());
    }
}

package com.example.createphotonics.block;

import com.example.createphotonics.PhotonicsMod;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;

public final class ModBlocks {
    private ModBlocks() {}

    /** 挖掘/放置用铁块音效，踩踏用玻璃音效 */
    public static final SoundType PANEL_SOUND = new SoundType(
            1.0F, 1.0F,
            SoundEvents.METAL_BREAK,
            SoundEvents.GLASS_STEP,
            SoundEvents.METAL_PLACE,
            SoundEvents.METAL_HIT,
            SoundEvents.METAL_FALL);

    private static BlockBehaviour.Properties panelProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_BLUE)
                .strength(2.0F)
                .noOcclusion()          // 1/16 厚的薄板，不遮挡光线/不挡邻面渲染
                .sound(PANEL_SOUND);    // 不要求正确工具：空手也能挖掉并掉落
    }

    /**
     * 双玻组件的方块属性：**所有音效都用原版玻璃音效**。
     *
     * <p>直接用 {@link SoundType#GLASS} 而不是自己拼一个 —— 它已经把
     * 破坏 / 踩踏 / 放置 / 打击 / 摔落 五项全部指向玻璃音效，
     * 自拼容易漏掉一项（{@link #PANEL_SOUND} 就是"挖掘用金属、踩踏用玻璃"的混搭）。
     *
     * <p>强度沿用 2.0、不要求正确工具：这两项与其它光伏板一致，
     * 否则同一排板子里会有一块挖得特别快、或者必须带镐才能掉。
     */
    private static BlockBehaviour.Properties glassPanelProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_LIGHT_BLUE)
                .strength(2.0F)
                .noOcclusion()
                .sound(SoundType.GLASS);
    }

    /**
     * 玻璃幕墙的方块属性：**完整套用原版玻璃语义**（用户 2026-12-12 定）。
     *
     * <ul>
     *   <li>音效：{@link SoundType#GLASS}（破坏/踩踏/放置/打击/摔落 五项全玻璃）；</li>
     *   <li>地图颜色：{@link MapColor#NONE}（透明，地图上不着色）；</li>
     *   <li>强度：{@code 0.3}，与原版玻璃一致（破坏 0.3 秒、爆炸抗性 0.3）；</li>
     *   <li>不遮挡：{@code noOcclusion()}；</li>
     *   <li>音符盒乐器：{@link NoteBlockInstrument#HAT}（敲起来是玻璃声）。</li>
     * </ul>
     *
     * <p>窒息 / 挡视线 / 红石导体 / 天光传播 / 生物生成 这几项不是 Properties 能表达的，
     * 在 {@code SolarPanelBlock} 里按 {@code type == GLASS_CURTAIN} 覆写。
     */
    private static BlockBehaviour.Properties curtainProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.NONE)
                .strength(0.3F)
                .noOcclusion()
                .sound(SoundType.GLASS)
                .instrument(NoteBlockInstrument.HAT)
                // 下面四项在 1.21 是 Properties 谓词（不是可覆写方法），原版玻璃全部为 false
                .isRedstoneConductor((state, level, pos) -> false)
                .isSuffocating((state, level, pos) -> false)
                .isViewBlocking((state, level, pos) -> false)
                .isValidSpawn((state, level, pos, entityType) -> false);
    }

    /** 基础板：40 FE/t，1×2 */
    public static final DeferredBlock<Block> BASIC_PANEL = PhotonicsMod.BLOCKS.register(
            "basic_photovoltaic_panel",
            () -> new SolarPanelBlock(panelProps(), SolarPanelType.BASIC));

    /** 高效板：80 FE/t，2×3 */
    public static final DeferredBlock<Block> ADVANCED_PANEL = PhotonicsMod.BLOCKS.register(
            "photovoltaic_panel",
            () -> new SolarPanelBlock(panelProps(), SolarPanelType.ADVANCED));

    /**
     * 基础板（无缝版）：40 FE/t，整片最多 64 块连成一个阵列，不切分。
     *
     * <p>用独立注册名而不是给原方块加模式属性，原因有两层：
     * 一是 {@code scan} 用 {@code blockState.is(self)} 判定连通，独立方块天然把两种模式隔离，
     * 混放时不会互相吸进同一个阵列；二是阵列上限是方块类型的固有属性，
     * 做成属性会让同一方块的存档语义随属性漂移。
     */
    public static final DeferredBlock<Block> BASIC_SEAMLESS = PhotonicsMod.BLOCKS.register(
            "basic_photovoltaic_panel_seamless",
            () -> new SolarPanelBlock(panelProps(), SolarPanelType.BASIC_SEAMLESS));

    public static final DeferredBlock<Block> GLASS_CURTAIN_WALL = PhotonicsMod.BLOCKS.register(
            "glass_curtain_wall",
            () -> new SolarPanelBlock(curtainProps(), SolarPanelType.GLASS_CURTAIN));
    /**
     * 16 色玻璃幕墙颜色名（与原版染料同序）。
     *
     * <p>颜色做成独立方块而不是加状态属性：方块名/贴图/合成各不相同，
     * 而<b>阵列连通不走方块名</b> —— 见 {@code SolarPanelBlockEntity#sameArray}，
     * 幕墙只看 {@code type()}，所以 16 色 + 无色能并进同一片。
     */
    public static final String[] CURTAIN_COLOR_NAMES = {
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
    };



    /** 16 色幕墙方块，下标与 {@link #CURTAIN_COLOR_NAMES} 对齐 */
    public static final DeferredBlock<Block>[] CURTAIN_COLOR_BLOCKS = createCurtainColors();

    /** 16 色幕墙物品，下标与 {@link #CURTAIN_COLOR_NAMES} 对齐 */
    public static final DeferredItem<BlockItem>[] CURTAIN_COLOR_ITEMS = createCurtainColorItems();

    @SuppressWarnings("unchecked")
    private static DeferredBlock<Block>[] createCurtainColors() {
        DeferredBlock<Block>[] out = new DeferredBlock[CURTAIN_COLOR_NAMES.length];
        for (int i = 0; i < CURTAIN_COLOR_NAMES.length; i++) {
            out[i] = PhotonicsMod.BLOCKS.register(
                    "glass_curtain_wall_" + CURTAIN_COLOR_NAMES[i],
                    () -> new SolarPanelBlock(curtainProps(), SolarPanelType.GLASS_CURTAIN));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static DeferredItem<BlockItem>[] createCurtainColorItems() {
        DeferredItem<BlockItem>[] out = new DeferredItem[CURTAIN_COLOR_NAMES.length];
        for (int i = 0; i < CURTAIN_COLOR_NAMES.length; i++) {
            // lambda 里不能直接捕获可变 i
            final int index = i;
            out[i] = PhotonicsMod.ITEMS.register(
                    "glass_curtain_wall_" + CURTAIN_COLOR_NAMES[index],
                    () -> new GlassCurtainItem(CURTAIN_COLOR_BLOCKS[index].get(), new Item.Properties()));
        }
        return out;
    }



    /** 高效板（无缝版）：80 FE/t，整片最多 128 块连成一个阵列，不切分 */
    public static final DeferredBlock<Block> ADVANCED_SEAMLESS = PhotonicsMod.BLOCKS.register(
            "photovoltaic_panel_seamless",
            () -> new SolarPanelBlock(panelProps(), SolarPanelType.ADVANCED_SEAMLESS));

    /**
     * 光伏风帆：发电参数与基础板一致（40 FE/t、无缝、上限 64 块），另外被写进
     * {@code create:windmill_sails} 标签，所以也能被 Create 的风力轴承当作帆来数。
     *
     * <p>外观独立（帆面 + 四角柱 + 四边框），逻辑完全复用 {@link SolarPanelBlock}。
     *
     * <p><b>实例化的类是条件性的</b>：装了 Sable 且升力接口签名匹配时，注册的是
     * {@code SableSailBlock}（implements Sable 的两个接口 → 能产生升力，系数等于原版风帆）；
     * 没装则是普通的 {@link PhotovoltaicSailBlock}。判定与回退都在
     * {@link com.example.createphotonics.compat.SableLiftCompat} 里，见该类注释。
     */
    public static final DeferredBlock<Block> SOLAR_SAIL = PhotonicsMod.BLOCKS.register(
            "photovoltaic_sail",
            () -> com.example.createphotonics.compat.SableLiftCompat.createSail(
                    panelProps(), SolarPanelType.BASIC_SAIL));

    /**
     * 双玻光伏组件：高效板的 130%（104 FE/t），无缝模式上限 128 块，
     * 竖向效率固定 80%，所有音效用原版玻璃音效。
     *
     * <p>外观是"玻璃 / 电池片 / 玻璃"三明治，模型来自
     * {@code Double-glass solar panels.bbmodel}，由 {@code tools/build_double_glass_panel.py} 生成。
     * 几何仍是 16×16×1 的满格薄板，所以形状、阵列、Sable 物理属性全部与无缝版共用。
     */
    public static final DeferredBlock<Block> DOUBLE_GLASS_PANEL = PhotonicsMod.BLOCKS.register(
            "double_glass_photovoltaic_panel",
            () -> new SolarPanelBlock(glassPanelProps(), SolarPanelType.DOUBLE_GLASS));

    /**
     * 5 号电池：单节 2 M FE，同轴相连最多 5 节构成一个电池组。
     *
     * <p>立方体方块，不需要 {@code noOcclusion}；电量被动存取、没有每 tick 逻辑，
     * 所以方块实体也不挂 ticker。
     */
    public static final DeferredBlock<Block> AA_BATTERY = PhotonicsMod.BLOCKS.register(
            "aa_battery",
            () -> new BatteryBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_ORANGE)
                    .strength(3.0F)
                    // 故意不要求正确工具：没带镐也要能挖下来并保住电量
                    .sound(SoundType.METAL)));

    /**
     * 电瓶：一个方块里可放 1 或 2 节（每节 1 M FE），相邻同种方块组成最多 16 块的阵列。
     *
     * <p>外形是"电瓶组"而不是满方块（单节 7×10×14、两节 15×10×14），所以需要
     * {@code noOcclusion} 与按状态切换的碰撞箱；质量按节数 0.5 / 1.0（数据包覆盖）。
     */
    public static final DeferredBlock<Block> ACCUMULATOR = PhotonicsMod.BLOCKS.register(
            "accumulator",
            () -> new AccumulatorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK)
                    .strength(3.0F)
                    .noOcclusion()
                    // 不要求正确工具：没带镐也要能挖下来并保住电量
                    .sound(SoundType.METAL)));

    /**
     * YKK 电机（主方块）：用 FE 换旋转动力，应力容量 65536 SU，转速上限 256 RPM。
     *
     * <p>模型规格 1×1.625×2（`D:\模型\YKK\YKK电机.bbmodel`，由 `tools/export_ykk_obj.py`
     * 导成 OBJ）。因为 21 个元素带非法旋转角度、且几何跨两格，**方块本体不挂几何**：
     * 模型 {@code ykk_motor.json} 是 {@code neoforge:empty}，全部交给
     * {@code YkkMotorRenderer} 用 OBJ 绘制（详见 docs/YKK电机-OBJ渲染方案.md）。
     *
     * <p>所以这里要 {@code noOcclusion}：本体什么都不画，不能再让邻居把它当实心块剔除，
     * 否则模型边上会出现空洞。
     */
    public static final DeferredBlock<Block> YKK_MOTOR = PhotonicsMod.BLOCKS.register(
            "ykk_motor",
            () -> new YkkMotorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.5F)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    /**
     * YKK 电机的从方块（+Z 侧那一格）：不渲染、只提供碰撞与联动破坏，没有对应物品。
     */
    public static final DeferredBlock<Block> YKK_MOTOR_EXTENSION = PhotonicsMod.BLOCKS.register(
            "ykk_motor_extension",
            () -> new YkkMotorExtensionBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.5F)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    /**
     * 小电机（主方块）：YKK 电机的六向、一格截面、输出减半版本（1×1×2）。
     *
     * <p>模型规格 1×1×2（`D://模型//YKK//小电机.bbmodel`，由 `tools/export_small_motor_obj.py`
     * 导成 OBJ；那个模型全是自由顶点 mesh，box 导出器用不了）。与 YKK 一样：
     * 方块本体 {@code neoforge:empty}，几何全部交给 {@code SmallMotorRenderer}。
     */
    public static final DeferredBlock<Block> SMALL_MOTOR = PhotonicsMod.BLOCKS.register(
            "small_motor",
            () -> new SmallMotorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0F)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    /**
     * 小电机的从方块（−facing 侧那一格）：不渲染、只提供碰撞与联动破坏，没有对应物品。
     * 六向时它可能在下方（朝上放）或上方（朝下放）。
     */
    public static final DeferredBlock<Block> SMALL_MOTOR_EXTENSION = PhotonicsMod.BLOCKS.register(
            "small_motor_extension",
            () -> new SmallMotorExtensionBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0F)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    /**
     * 模块化电机（0.6.3）：单格、水平四向、两端出轴、2 个升级槽、可串联（最长 21 段）。
     *
     * <p>主体与升级叠层是 vanilla JSON（{@code tools/export_modular_motor.py}，
     * 素材 {@code D:\模型\模块化电机\模块化电机.bbmodel}）；传动杆与叠层由
     * {@code ModularMotorRenderer} 画。数值/规则见 {@code ModularMotorBlockEntity}。
     */
    public static final DeferredBlock<Block> MODULAR_MOTOR = PhotonicsMod.BLOCKS.register(
            "modular_motor",
            () -> new ModularMotorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.5F)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    /**
     * 动力线：1 格、六向自动连接、FE 直通（整条网上限 19200 FE/t）。
     *
     * <p>模型走**普通方块模型**：一个 5..11 的核心立方 + 最多六条 5,5,0→11,11,5 的臂，
     * blockstate 用 multipart 叠加、臂只做 90° 旋转。没有 OBJ、没有 BER、没有
     * corner/T/cross 模型 —— 拐角由"两条臂 + 核心"自动拼出来（见 PowerCableBlock 的注释）。
     *
     * <p>`noCollission`：电线不该挡路；`noOcclusion`：细线不能把邻居的面剔掉。
     * 选中框仍由 {@code getShape} 返回整格，否则细线根本点不到。
     */
    public static final DeferredBlock<Block> POWER_CABLE = PhotonicsMod.BLOCKS.register(
            "power_cable",
            () -> new PowerCableBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(0.4F)
                    .sound(SoundType.METAL)
                    .noCollission()
                    .noOcclusion()));

    public static final DeferredItem<BlockItem> BASIC_PANEL_ITEM = PhotonicsMod.ITEMS.register(
            "basic_photovoltaic_panel",
            () -> new SolarPanelItem(BASIC_PANEL.get(), new Item.Properties(), SolarPanelType.BASIC));

    public static final DeferredItem<BlockItem> ADVANCED_PANEL_ITEM = PhotonicsMod.ITEMS.register(
            "photovoltaic_panel",
            () -> new SolarPanelItem(ADVANCED_PANEL.get(), new Item.Properties(), SolarPanelType.ADVANCED));

    public static final DeferredItem<BlockItem> BASIC_SEAMLESS_ITEM = PhotonicsMod.ITEMS.register(
            "basic_photovoltaic_panel_seamless",
            () -> new SolarPanelItem(BASIC_SEAMLESS.get(), new Item.Properties(),
                    SolarPanelType.BASIC_SEAMLESS));

public static final DeferredItem<BlockItem> GLASS_CURTAIN_WALL_ITEM = PhotonicsMod.ITEMS.register(
            "glass_curtain_wall",
            // GlassCurtainItem：保留普通 BlockItem 的放置行为（无虚影、无放置前检查，用户要求），
            // 只额外加 Shift 展开的功能说明
            () -> new GlassCurtainItem(GLASS_CURTAIN_WALL.get(), new Item.Properties()));



    public static final DeferredItem<BlockItem> ADVANCED_SEAMLESS_ITEM = PhotonicsMod.ITEMS.register(
            "photovoltaic_panel_seamless",
            () -> new SolarPanelItem(ADVANCED_SEAMLESS.get(), new Item.Properties(),
                    SolarPanelType.ADVANCED_SEAMLESS));

    public static final DeferredItem<BlockItem> SOLAR_SAIL_ITEM = PhotonicsMod.ITEMS.register(
            "photovoltaic_sail",
            () -> new SolarPanelItem(SOLAR_SAIL.get(), new Item.Properties(),
                    SolarPanelType.BASIC_SAIL));

    public static final DeferredItem<BlockItem> DOUBLE_GLASS_PANEL_ITEM = PhotonicsMod.ITEMS.register(
            "double_glass_photovoltaic_panel",
            () -> new SolarPanelItem(DOUBLE_GLASS_PANEL.get(), new Item.Properties(),
                    SolarPanelType.DOUBLE_GLASS));

    /** 硅块：石英块经鼓风机+熔岩冶炼得到 */
    public static final DeferredBlock<Block> SILICON_BLOCK = PhotonicsMod.BLOCKS.register(
            "silicon_block",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .strength(3.0F)
                    .sound(SoundType.STONE)));

    /** 高纯度硅块：3 个硅块在动力搅拌器 + 超级加热下提纯（0.5.4） */
    public static final DeferredBlock<Block> REFINED_SILICON_BLOCK = PhotonicsMod.BLOCKS.register(
            "refined_silicon_block",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY)
                    .strength(3.0F)
                    .sound(SoundType.STONE)));

    public static final DeferredItem<BlockItem> SILICON_BLOCK_ITEM = PhotonicsMod.ITEMS.register(
            "silicon_block",
            () -> new BlockItem(SILICON_BLOCK.get(), new Item.Properties()));
    public static final DeferredItem<BlockItem> REFINED_SILICON_BLOCK_ITEM = PhotonicsMod.ITEMS.register(
            "refined_silicon_block",
            () -> new BlockItem(REFINED_SILICON_BLOCK.get(), new Item.Properties()));

    /**
     * 光伏硅片组：**普通硅片** + 金线装配出来的中间产物，用于高效板。
     *
     * <p>注意区分精制的那一支：{@link #REFINED_PHOTOVOLTAIC_CELL} 用精制硅片，
     * 只用于双玻组件。两条线在材料上差一道「灵魂火烧制」，不要合并。
     */
    public static final DeferredItem<Item> PHOTOVOLTAIC_CELL = PhotonicsMod.ITEMS.register(
            "photovoltaic_cell",
            () -> new Item(new Item.Properties()));

    /**
     * 精制光伏硅片组：**精制硅片** + 金线，是双玻组件的原料。
     *
     * <p>贴图由 {@code tools/make_refined_cell.py} 从 {@code photovoltaic_cell.png} 生成，
     * 参数与 {@code make_refined_wafer.py} 完全一致（gamma 1.75、饱和 0.88），
     * 让「硅片→精制硅片」和「光伏硅片组→精制光伏硅片组」呈现同一种视觉关系。
     */
    public static final DeferredItem<Item> REFINED_PHOTOVOLTAIC_CELL = PhotonicsMod.ITEMS.register(
            "refined_photovoltaic_cell",
            () -> new Item(new Item.Properties()));

    /** 硅片：硅块用动力锯切出来，一组 16 片 */
    public static final DeferredItem<Item> SILICON_WAFER = PhotonicsMod.ITEMS.register(
            "silicon_wafer",
            () -> new Item(new Item.Properties()));

    /**
     * 精制硅片：硅片经灵魂火鼓风机（{@code create:haunting}）烧制而成，
     * 是**精制**光伏硅片组的原料（普通光伏硅片组用的是普通硅片）。
     *
     * <p>贴图由 {@code tools/make_refined_wafer.py} 从 {@code silicon_wafer.png} 生成
     * （gamma 压暗，亮度比约 0.77），保证两者同族但一眼能区分。
     */
    public static final DeferredItem<Item> REFINED_SILICON_WAFER = PhotonicsMod.ITEMS.register(
            "refined_silicon_wafer",
            () -> new Item(new Item.Properties()));

    /**
     * 群系系数探测器：右键方块报告该位置的完整发电倍率分解。
     *
     * <p>堆叠 1 —— 它是一件读数工具，不是消耗品，堆叠没有意义；
     * 这样放在快捷栏里也更容易辨认。
     */
    public static final DeferredItem<Item> BIOME_PROBE = PhotonicsMod.ITEMS.register(
            "biome_probe",
            () -> new BiomeProbeItem(new Item.Properties().stacksTo(1)));

    public static final DeferredItem<BlockItem> AA_BATTERY_ITEM = PhotonicsMod.ITEMS.register(
            "aa_battery",
            () -> new BatteryItem(AA_BATTERY.get(), new Item.Properties()));

    public static final DeferredItem<BlockItem> ACCUMULATOR_ITEM = PhotonicsMod.ITEMS.register(
            "accumulator",
            () -> new AccumulatorItem(ACCUMULATOR.get(), new Item.Properties()));

    /** 刀片电池簇框架：空的多槽机架，最多装 8 片模组 */
    public static final DeferredBlock<Block> BLADE_BATTERY_FRAME = PhotonicsMod.BLOCKS.register(
            "blade_battery_frame",
            () -> new BladeBatteryFrameBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.5F)
                    .noOcclusion()
                    .sound(SoundType.METAL)));

    /** 刀片电池模组：单片 1 M FE，不可堆叠 */
    public static final DeferredBlock<Block> BLADE_BATTERY_MODULE = PhotonicsMod.BLOCKS.register(
            "blade_battery_module",
            () -> new BladeBatteryModuleBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK)
                    .strength(2.0F)
                    .noOcclusion()
                    .sound(SoundType.METAL)));

    public static final DeferredItem<BlockItem> BLADE_BATTERY_FRAME_ITEM = PhotonicsMod.ITEMS.register(
            "blade_battery_frame",
            // 自定义物品类：在四段式说明之外额外加"能量条 + 红石输出上限"两行
            () -> new BladeBatteryFrameItem(
                    BLADE_BATTERY_FRAME.get(), new Item.Properties(),
                    "tooltip.create_photonics.blade_battery_frame.", 1, 2, 3, 1));

    public static final DeferredItem<BlockItem> BLADE_BATTERY_MODULE_ITEM = PhotonicsMod.ITEMS.register(
            "blade_battery_module",
            // 一组 16（0.4.4 内按需求从 1 放宽）。
            //
            // 「叠起来会丢电量」是个**错误担心**，别照抄：电量存在物品的 BLOCK_ENTITY_DATA 里，
            // 而 Minecraft 合并堆叠前会比对 components（ItemStack#isSameItemSameComponents）——
            // 电量不同的模组 tag 不同，**压根不会合并**。反过来 createEmpty() / createWithEnergy(0)
            // 都不写 tag，所以空模组彼此同构、可以正常叠到 16，一分电也不会丢。
            // 唯一要守的是：以后若把电量改存到「整个堆叠共享」的地方，这条就不成立了。
            () -> new BladeBatteryModuleItem(
                    BLADE_BATTERY_MODULE.get(), new Item.Properties().stacksTo(16),
                    "tooltip.create_photonics.blade_battery_module.", 1, 2, 2, 1));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BladeBatteryFrameBlockEntity>> BLADE_BATTERY_FRAME_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("blade_battery_frame",
                    () -> BlockEntityType.Builder
                            .of(BladeBatteryFrameBlockEntity::new, BLADE_BATTERY_FRAME.get())
                            .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BladeBatteryModuleBlockEntity>> BLADE_BATTERY_MODULE_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("blade_battery_module",
                    () -> BlockEntityType.Builder
                            .of(BladeBatteryModuleBlockEntity::new, BLADE_BATTERY_MODULE.get())
                            .build(null));

    public static final DeferredItem<BlockItem> YKK_MOTOR_ITEM = PhotonicsMod.ITEMS.register(
            "ykk_motor",
            // 专用物品类：按住 Shift 展开使用说明（见 YkkMotorBlockItem 的注释）
            () -> new YkkMotorBlockItem(YKK_MOTOR.get(), new Item.Properties()));

    public static final DeferredItem<BlockItem> SMALL_MOTOR_ITEM = PhotonicsMod.ITEMS.register(
            "small_motor",
            // 按住 Shift 展开说明（与 YKK 同一套排版，见 MotorBlockItem）
            () -> new SmallMotorBlockItem(SMALL_MOTOR.get(), new Item.Properties()));

    public static final DeferredItem<BlockItem> MODULAR_MOTOR_ITEM = PhotonicsMod.ITEMS.register(
            "modular_motor",
            // 物品栏里显示两个槽位的安装状态 + 有容量升级时的电量（见 ModularMotorBlockItem）
            () -> new ModularMotorBlockItem(MODULAR_MOTOR.get(), new Item.Properties()));

    public static final DeferredItem<Item> MOTOR_POWER_UPGRADE_ITEM = PhotonicsMod.ITEMS.register(
            "motor_power_upgrade",
            () -> new MotorUpgradeItem(ModularMotorUpgrade.POWER, new Item.Properties()));

    public static final DeferredItem<Item> MOTOR_CAPACITY_UPGRADE_ITEM = PhotonicsMod.ITEMS.register(
            "motor_capacity_upgrade",
            () -> new MotorUpgradeItem(ModularMotorUpgrade.CAPACITY, new Item.Properties()));

    /**
     * 黄铜框架（0.6.5）：黄铜块经动力锯切出来的框架，允许放置（六向，含上下）。
     * 模型 = 模块化电机 bbmodel 里「机壳」的<b>外框 8 个元素</b>（中心纯色块去掉；tools/export_modular_motor.py 生成）；
     * 中空：碰撞盒 = 8 个框条本体，竖放可从中间掉下去（见 {@link BrassFrameBlock}）。
     */
    public static final DeferredBlock<Block> BRASS_FRAME = PhotonicsMod.BLOCKS.register(
            "brass_frame",
            () -> new BrassFrameBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.GOLD)
                    .strength(3.0F, 6.0F)
                    .sound(SoundType.METAL)
                    .noOcclusion()          // 中空框架，不是完整方块；不能让邻居以为它挡光/挡面
                    .requiresCorrectToolForDrops()));

    public static final DeferredItem<BlockItem> BRASS_FRAME_ITEM = PhotonicsMod.ITEMS.register(
            "brass_frame",
            () -> new BlockItem(BRASS_FRAME.get(), new Item.Properties()));

    public static final DeferredItem<BlockItem> POWER_CABLE_ITEM = PhotonicsMod.ITEMS.register(
            "power_cable",
            // 悬停常驻一行"试验品"备注（见 PowerCableItem）
            () -> new PowerCableItem(POWER_CABLE.get(), new Item.Properties()));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SolarPanelBlockEntity>> SOLAR_PANEL_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("solar_panel",
                    () -> BlockEntityType.Builder
                            .of(SolarPanelBlockEntity::new, solarPanelBlocks())
                            .build(null));

    /** 全部会生成 {@link SolarPanelBlockEntity} 的方块：7 种面板 + 16 色幕墙 */
    private static Block[] solarPanelBlocks() {
        List<Block> blocks = new ArrayList<>(List.of(
                BASIC_PANEL.get(),
                ADVANCED_PANEL.get(),
                BASIC_SEAMLESS.get(),
                ADVANCED_SEAMLESS.get(),
                SOLAR_SAIL.get(),
                DOUBLE_GLASS_PANEL.get(),
                GLASS_CURTAIN_WALL.get()));
        for (DeferredBlock<Block> colored : CURTAIN_COLOR_BLOCKS) {
            blocks.add(colored.get());
        }
        return blocks.toArray(new Block[0]);
    }

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BatteryBlockEntity>> AA_BATTERY_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("aa_battery",
                    () -> BlockEntityType.Builder
                            .of(BatteryBlockEntity::new, AA_BATTERY.get())
                            .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AccumulatorBlockEntity>> ACCUMULATOR_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("accumulator",
                    () -> BlockEntityType.Builder
                            .of(AccumulatorBlockEntity::new, ACCUMULATOR.get())
                            .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<YkkMotorBlockEntity>> YKK_MOTOR_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("ykk_motor",
                    () -> BlockEntityType.Builder
                            .of(YkkMotorBlockEntity::new, YKK_MOTOR.get())
                            .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SmallMotorBlockEntity>> SMALL_MOTOR_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("small_motor",
                    () -> BlockEntityType.Builder
                            .of(SmallMotorBlockEntity::new, SMALL_MOTOR.get())
                            .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ModularMotorBlockEntity>> MODULAR_MOTOR_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("modular_motor",
                    () -> BlockEntityType.Builder
                            .of(ModularMotorBlockEntity::new, MODULAR_MOTOR.get())
                            .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PowerCableBlockEntity>> POWER_CABLE_BE =
            PhotonicsMod.BLOCK_ENTITIES.register("power_cable",
                    () -> BlockEntityType.Builder
                            .of(PowerCableBlockEntity::new, POWER_CABLE.get())
                            .build(null));

    public static void register(IEventBus modBus) {
        // 必须在 ITEMS.register 之前：兜底线材是条件注册的，
        // 检测到 Create Crafts & Additions 时直接跳过（沿用它的线材）。
        com.example.createphotonics.item.ModItems.registerFallbackWires();
        PhotonicsMod.BLOCKS.register(modBus);
        PhotonicsMod.ITEMS.register(modBus);
        PhotonicsMod.BLOCK_ENTITIES.register(modBus);
    }
}

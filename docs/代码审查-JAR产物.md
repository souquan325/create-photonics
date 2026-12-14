# create_photonics-0.1.2.jar 代码质量审查（新版）

> 本报告对应 **重新打包后** 的 JAR。旧版报告（`173165 bytes` / `5c91f2e2…`）已作废，本文为唯一有效结论。

| 项 | 结果 |
|---|---|
| 对象 | `build/libs/create_photonics-0.1.2.jar` |
| 大小 | 292,978 bytes |
| SHA-256 | `ff692d97645f15d9e2fc9d9b5d857ce7d41c4883c9ca523f2f814677625997f5` |
| mtime | `2026-11-21T00:36:36`（文件系统时间，仅作参考） |
| 规模 | 430 条目 = 28 class + 368 资源（含目录项）；340 个 JSON |
| 方法 | ZIP/CRC、指纹、类与资源逐字节比对、Java major、JSON 解析、全类常量池红线扫描、`javap -c -p` 反汇编、`tools/verify_jar.py` 引用完整性、GameTest 复核 |
| 结论 | **无 P0；三条代码红线未发现违规；新增线材/配方质量达标；1 个 P1 发布元数据编码缺陷仍在；既有 P2/P3 性能债仍存在** |

---

## 1. 与上一版的变化（差异盘点）

| 指标 | 旧版 `5c91f2e2…` | 新版 `ff692d97…` |
|---|---|---|
| 大小 | 173,165 | 292,978 |
| 条目 | 214 | 430 |
| class | 25 | 28 |
| JSON | 132 | 340 |

新增 3 个 class：

```
com/example/createphotonics/item/ModItems.class
com/example/createphotonics/recipe/WireCuttingRecipe.class
com/example/createphotonics/recipe/WireCuttingRecipe$1.class
```

条目翻倍主要来自资源：普通版/无缝版边框各 100 个模型（`verify_jar` 计数）+ 对应 blockstate，另有新增配方与物品标签。核心运行逻辑类未删改。

---

## 2. 产物可信度

- 28 个 class 与 `build/classes/java/main` **逐字节一致**；368 个资源与 `build/resources/main` **逐字节一致**（唯一「仅在 jar 内」的是构建生成的 `META-INF/MANIFEST.MF`）。
- `src/` 下无修改时间晚于该 JAR 的文件 → 不存在「源码已改但发布包未更新」。
- ZIP CRC 全部通过（`testzip() = None`）。
- 28 个 class 全部 major version 65（Java 21），无异常。
- 340 个 JSON 全部可解析。
- **发布排除生效**：GameTest 类 0、`.nbt` 模板 0、`.bak` 0。
- `tools/verify_jar.py` 全通过：① 悬空模型引用 ② 缺失贴图 ③ 缺失 parent ④ 不该进包的文件 —— 均为「无」。此项专查历史上真实发生过的「`apply.model` 裸名 → 边框整体紫黑」。

---

## 3. 三条红线核对

### 3.1 IO 阻塞：通过

全 28 个 class 的字节流扫描，未发现任何 `java/io/`、`java/net/`、`java/nio/file/`、`java/lang/Thread`、`java/util/concurrent/`、`org/apache/http`、`okhttp`、`java/sql/` 引用。NBT 读写由 MC 存档/同步生命周期驱动，非自发文件 IO。新增配方路径不含 IO。

### 3.2 内存与生命周期：通过

- 唯一静态世界容器仍是 `SolarPanelBlock.PENDING`（`WeakHashMap<Level, Set<BlockPos>>`），value 只存 `BlockPos`，不反向强引用 Level。
- 字节码确认 `PhotonicsMod` 仍注册 `ServerStoppedEvent` 监听 → `SolarPanelBlock.clearPending()`（反汇编 `invokestatic …clearPending:()V`），随服务器停止清空容器。
- 新增 `ModItems.COPPER_WIRE / GOLD_WIRE` 是 `DeferredItem`（注册对象），不是世界容器；`RECIPE_SERIALIZERS` 是 `DeferredRegister`，生命周期随模组，无重复注册路径。
- 其余缓存挂在 `BlockEntity` 实例上，随实体消亡。

### 3.3 逐 Tick 轮询：通过

- `serverTick` 以 `UPDATE_INTERVAL=4` 结算；阵列为「BE 常驻缓存 + 事件失效 + 40~55 tick 抖动自愈」，非每 4 tick 全量 BFS。
- 相邻储能 capability 有缓存 + `neighborChanged` 失效；光照/群系/Tooltip 有采样缓存。
- 外观刷新为 `onPlace` 登记 + `LevelTickEvent.Post` 合并，单 tick 上限 32 seed，空队列仅一次 Map 查询。
- 新增配方逻辑（`matches/assemble/getRemainingItems`）全部在合成交互时调用，**不进 tick**。

---

## 4. 新增功能专项审查（0.1.2 线材与 C&A 兼容）

### 4.1 条件注册时序：正确

- `ModBlocks.register(modBus)` 反汇编首行即 `invokestatic ModItems.registerFallbackWires:()Z`，**先于** `ITEMS.register(modBus)` 决定是否注册兜底线材。
- `ModItems.registerFallbackWires()` 常量池含 `ModList` / `createaddition` / `isLoaded` / `COPPER_WIRE` / `GOLD_WIRE` → 装了 C&A 就跳过，避免「同名异物」与 `/give` 泄漏。
- 创造栏 `displayItems` 反汇编对 `COPPER_WIRE`、`GOLD_WIRE` 各有一条 `ifnull` 判空 → 未注册时不会 NPE。

### 4.2 配方与标签：正确

包内资源：

```
data/create_photonics/recipe/copper_wire.json   type=create_photonics:wire_cutting
data/create_photonics/recipe/gold_wire.json     type=create_photonics:wire_cutting
    neoforge:conditions = [{"type":"neoforge:not",
        "value":{"type":"neoforge:mod_loaded","modid":"createaddition"}}]
data/create_photonics/tags/item/copper_wires.json
data/create_photonics/tags/item/gold_wires.json
```

两条线材配方都挂 `not(mod_loaded createaddition)` 条件；装 C&A 时不加载，未装时用本模组兜底物品。自定义类型 `create_photonics:wire_cutting` 由 `PhotonicsMod.RECIPE_SERIALIZERS.register("wire_cutting", …)` 注册（字节码确认）。

### 4.3 `WireCuttingRecipe` 字节码：两个历史坑均已避开

`javap -c -p` 逐方法确认：

| 方法 | 字节码证据 | 判定 |
|---|---|---|
| `isSpecial()` | `iconst_0 / ireturn` | 返回 **false** → 配方书/JEI 可见 |
| `getIngredients()` | `NonNullList.create()` + `add(ingot)` + `add(Ingredient.of(SHEARS))` | 非空 → 可渲染 |
| `matches()` | 循环上界 `CraftingInput.size()` | 动态尺寸，不假设 9 格 |
| `getRemainingItems()` | `NonNullList.withSize(input.size(), EMPTY)`；剪刀 `setDamageValue(+1)`；`>= getMaxDamage()` 则不返还 | 正确扣耐久、工具不凭空消失 |
| `isShears()` | `instanceof ShearsItem` | 判定正确 |
| `getType()` | **未覆写**，继承 `CustomRecipe` 默认 `CRAFTING` | `ResultSlot#onTake` 反查不会失效 |
| `getSerializer()` | 返回 `SERIALIZER`（`WireCuttingRecipe$1` 实现 `RecipeSerializer`，含 `CODEC`/`STREAM_CODEC`） | 注册的是 Serializer 非 RecipeType |

### 4.4 GameTest：本轮复核通过

```
Enabled Gametest Namespaces: [create_photonics]
Loaded 2827 recipes
65 tests are now running
All 65 required tests passed :)
BUILD SUCCESSFUL in 42s
```

含新增 `RecipeLoadingTest`、`WireCuttingRecipeTest`。测试类不进发布 JAR，此为**源码级**验收；JAR 内 class 已逐字节比对一致，等价于对编译产物的验收。

---

## 5. P1：模组中文描述仍双重编码（未修复）

**位置**：JAR 内 `META-INF/neoforge.mods.toml` 第 10–14 行 `description`。

包内实际 UTF-8 文本（逐行 repr）：

```text
description='''
å
\x89ä¼\x8få\xad¦ï¼\x9aæ\x8a\x8aé\x98³å
\x89å\x8f\x98æ\x88\x90æ\x9cºæ¢°å\x8a¨å\x8a\x9bç\x9a\x84æ\x97\x8bè½¬è\x83½é\x87\x8fã\x80\x82
'''
```

检测结论：

- `has_normal_CJK = False`（包内无任何正常中文字符）
- `has_mojibake_signature = True`
- 按 `latin-1` 还原字节再按 UTF-8 解码 → `光伏学：把阳光变成机械动力的旋转能量。`（与 `gradle.properties:12` 源值一致）

即「UTF-8 字节被按单字节编码读取、再编码为 UTF-8」。这不是终端显示问题，游戏模组列表会读到乱码。

**源值**：`gradle.properties:12` `mod_description=光伏学：把阳光变成机械动力的旋转能量。`

**修复建议**：改用 Java Properties 的 `\uXXXX` 转义，或把描述直接写进 TOML 并确保 `processResources` 全程 UTF-8；**重新 `jar` 后必须直接读取包内 TOML 验收**（本轮已提供 `tools/audit_detail.py` 的编码检测逻辑可直接复用）。

**影响**：不影响发电、阵列、存档、配方；属明确发布质量缺陷。用户本轮仅要求审查、未要求改动，故**未擅自修改**。

---

## 6. 上一轮关键修复仍在（回归确认）

| 修复 | 状态 |
|---|---|
| `refreshComponent` 单块阵列不预置 `visited`（P0，边框不恢复） | 保留 |
| `partition` 用 `Map<BlockPos,Group> owner` 反查（P1，O(n×组数)） | 保留 |
| 差分同步 / 条件标脏 / `isLoaded` 跨区块守卫 | 保留 |
| `movedInWindow` 累加 → `flowRate` | 保留 |
| `PENDING` 延迟合并刷新（替代 `refreshing` 静态开关） | 保留 |

---

## 7. 仍存在的性能债（P2/P3，未改）

| 级别 | 项 | 说明 |
|---|---|---|
| P2 | `occlusionFactor` / `canSeeSky` 每 4 tick | 遮挡采样与天空光未共用缓存 |
| P2 | `bufferCapacity()` / `adjacentBudget()` 重复算 | 配置派生值未在 Loading/Reloading 缓存 |
| P2 | Sable 反射 `getContaining` | 装 Sable 后普通世界面板每 4 tick 走一次 `Method.invoke`，线性随面板数增长；属有界时间片，非 IO/轮询 |
| P2 | 自愈总扫描量 O(N²) | 每 BE 独立缓存 SubArray，N 块阵列在 40~55 tick 窗口做 N 次 O(N) 扫描；抖动只消峰不降总量 |
| P3 | `arraySize/arrayWidth/arrayDepth` | 纯写入死数据 |
| P3 | `setEnergy()` flags 风格 | 用 `3` 与其它处 `2` 不一致，行为中性 |
| P3 | `PanelTestSupport#layFlat` Javadoc 漂移 | 文档问题 |
| P3 | `SableHeightCompat` 静态字段非 `volatile` | 线程化模组下可见性理论隐患 |

均为**已知、已接受**的残余成本，非本轮新增。建议先 Spark 实测 MSPT，确认瓶颈后再动，勿为优化退回全局索引。

---

## 8. 验证边界与发布建议

- 本次是对 **JAR 实际内容**的静态审查 + 一次 GameTest 复核；未跑真实客户端渲染、未跑 Spark/MSPT。
- GameTest 跑专用服务端、不加载客户端模型 → 渲染/贴图/外观问题一律测不出；`verify_jar` 只能保证引用完整，不能保证观感。
- 网络异常（Mojang/Yggdrasil/NeoForge version checker）来自无外网运行环境，与模组质量无关，测试仍 `BUILD SUCCESSFUL`。
- **结论**：运行主逻辑未发现新的阻断性缺陷；三条红线全部通过；新增配方/条件注册实现质量达标。
- **正式发版前至少完成一项**：修复 §5 的 P1 中文描述乱码，重新执行 `jar`，重新核对 size/sha256/mtime/包内新类，并**直读包内 TOML** 确认无 mojibake。
- 若目标整合包含 Sable 或会建 64/128 块大阵列，补一次 Spark/MSPT 实测。

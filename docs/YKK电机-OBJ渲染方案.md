# YKK 电机 — OBJ 渲染实现方案

| 项 | 值 |
|---|---|
| 版本 | 方案稿（未实现） |
| 目标环境 | MC 1.21.1 / NeoForge 21.1.266 / Create 6.0.10-280 |
| 资产 | `D:\模型\YKK\YKK电机.bbmodel`（1.37 MB，64 元素、8 分组、9 张贴图） |
| 规格 | 1 × 1.625 × 2 格 |
| 关键参数 | 应力容量 65536 SU；256 RPM 时耗电 1920 FE/t |

---

## 1. 结论速览

**推荐：一个 OBJ（内含 `body` / `shaft` 两个对象）+ 块模型留空（`neoforge:empty`）+ 全部几何由一个 BlockEntityRenderer 绘制，其中 `shaft` 段绕自身轴心按 Create 的角度旋转。**

理由（都不是偏好，是这份模型逼出来的）：

| 事实 | 后果 |
|---|---|
| 21 个元素带旋转，**21 个里的角度全部不在 JSON 白名单**（只有 −45/−22.5/0/22.5/45 合法） | 原模型**一个旋转都表达不了**，vanilla `elements` 格式直接出局 |
| 其中 **10 个是多轴同时旋转**（如 `[-33.624, 0.03531, 0.1607]`） | 即使角度合法也不行 —— JSON 的 element 只能绕**单轴**转 |
| 模型 1×1.625×2，必然在 y、z 两个方向溢出所在方块 | 块模型会与邻格几何互相穿插，不适合走区块批渲染 |
| 传动轴要跟着 Create 的转速转 | 必须有渲染器，块模型本身不会动 |

所以：**OBJ 负责"任意角度"，BER 负责"溢出"和"转"**。块本身设成空模型，避免区块网格里再画一份。

---

## 2. 资产实况（实测，非估计）

### 2.1 尺寸与坐标

作者单位：16 px = 1 格；坐标系原点在**底部 / 后端**，主体沿 +Z 生长。

| 范围 | x | y | z | 换算 |
|---|---|---|---|---|
| 主体（box / lid / bottom plate / trapezoid） | −0.49 … 16.49 | 0 … 26.00 | −0.50 … 32 | 1.06 × 1.625 × 2.03 |
| 允许凸出件 | 接线盒 −4.5…0；铭牌螺丝 −1.5 / 17.5 | 0 … 26 | 轴头 −3…0 | 不计入规格 |
| **规格化目标** | **0 … 16** | **0 … 26** | **0 … 32** | **1 × 1.625 × 2** |

> 主体两侧的"提手/唇边"实际超到 −0.49 / 16.49（≈0.03 格）。属于装饰性溢出，**不参与尺度判定**，碰撞箱仍按整格裁。

### 2.2 传动轴（`rotating shaft`）

| 项 | 值 |
|---|---|
| 元素 | 下标 16，名字就是 `rotating shaft`，是 outliner 的**顶层散元素**（不在任何命名分组里） |
| 范围 | `[7, 7, −3] → [9, 9, 31]` |
| 截面 | **2 × 2 px**（0.125 × 0.125 格），中心 (8, 8) = **(0.5, 0.5)** |
| 轴向 | **Z**；长 34 px = 2.125 格；**−Z 端外露 3 px**（0.1875）为输出端 |
| 贴图 | 独占槽位 7 = `rotating shaft.png`（64×64），6 个面全用它 |
| 与 Create 传动杆的关系 | Create 杆截面 4 px、碰撞箱 6 px（5…11）；YKK 轴 7…9 落在其碰撞箱内部 ⇒ **同轴心、可对接**，但视觉上细一半 |

### 2.3 贴图（9 张，尺寸不一）

| 槽 | 文件 | 尺寸 | 用途 |
|---|---|---|---|
| 0 | `lid.png` | 256×256 | 上机盖（引用面最多，66） |
| 1 | `box.png` | 128×128 | 主体 |
| 2 | `bottom plate.png` | 128×128 | 底板 |
| 3 | `junction box.png` | 128×128 | 接线盒 |
| 4 | `little box.png` | 32×32 | 小盒 |
| 5 | `trapezoid.png` | 128×128 | 端面斜板 |
| 6 | `big promotion and get promoted.png` | 16×16 | 铭牌/螺丝（引用面 144） |
| 7 | `rotating shaft.png` | 64×64 | **传动轴** |

bbmodel 的 `resolution` 是 64，但贴图从 16 到 256 不等 —— BlockBench 的 uv 空间统一在 64 上，**导出脚本必须按每张贴图自己的尺寸换算 `vt`**，不能统一乘一个系数。

---

## 3. 渲染路线选型

| 路线 | 能否表达 21 个非法角度 | 能否处理 1×1.625×2 溢出 | 轴能否转 | 代价 |
|---|---|---|---|---|
| vanilla JSON `elements` | ✗（白名单 + 单轴） | — | ✗ | 不可行 |
| 自定义 `IGeometryLoader` | ✓ | ✓（块模型可溢出） | ✗ 需另加 BER | 要写 Java 几何代码 |
| **OBJ + `neoforge:obj` + BER** | ✓ | ✓ | ✓ | 见下 |
| OBJ 全部走 BER（**推荐**） | ✓ | ✓ | ✓ | 无区块批渲染、无 AO（单方块机器可接受） |

选 OBJ 而不是自写 geometry loader：模型来自 BlockBench，直接导 OBJ 比在 Java 里重算 64 个盒子的旋转可靠得多；而且 NeoForge **默认注册**了 `neoforge:obj`（`ClientNeoForgeMod` 里 `event.register("neoforge:obj", ObjLoader.INSTANCE)`），零 Java 即可加载。

---

## 4. 占地与方块划分

模型长 2 格、高 1.625，必然跨方块。三个选项：

| 方案 | 方块数 | 视觉 | 代价 | 结论 |
|---|---|---|---|---|
| A 单方块 + 全部溢出 | 1 | 2 格长的模型插在空气里，玩家可在其中放方块 → 穿模、光照错 | 最省事 | ✗ |
| **B 沿 Z 两方块 + 向上溢 0.625** | 2 | 正常；上方 0.625 与空气重叠（踩不上去） | 需 master/slave；几何由主方块整体绘制，无需裁面 | **✓ 推荐** |
| C 1×2×2 四方块 | 4 | 完全贴合 | master/slave 四格、上排只占 0.625，复杂度翻倍 | 在意"上方必须可放方块"时再升级 |

**方案 B 的关键设计：几何不拆、不裁。** 主方块（出轴那一端，z 较小）用 BER 一次画完整个 2 格模型；从方块只承担碰撞与破坏联动、不画任何东西。这样没有"在 z=16 处裁网格"的成本（全模型有 15 个元素跨 z=16，其中 6 个还是带旋转的，**按元素拆根本拆不了** —— 只能先烘成三角网格再裁平面）。

> 如果将来一定要让两个方块各自画自己那半格，正确顺序是：**先烘焙成三角网格，再按平面裁剪**，绝不能在方块层面拆元素。

碰撞箱（主方块）：`Shapes.box(0, 0, 0, 1, 1, 2)` 用 `Shapes.or` 或直接给一个跨格 box；从方块给 `Shapes.box(0,0,0,1,1,1)`。上方 0.625 不参与碰撞（与 Create 的"机器上部只做视觉"一致）。

---

## 5. 资产管线（bbmodel → OBJ / MTL / 模型 JSON）

### 5.1 脚本职责（建议 `tools/export_ykk_obj.py`）

1. 读 bbmodel；按**元素名**过滤：`rotating shaft` → 单独一个 OBJ 对象，其余 63 个 → `body`
   （不要按分组拆：`rotating shaft` 是顶层散元素，8 个命名分组里没有它）
2. 每个元素按 `from/to` 生成 8 顶点 + 6 面；若带 `rotation`，用 `origin/axis/angle` 构造旋转矩阵作用到顶点（任意角度、任意多轴都行）
3. 顶点归一化：`v = (px) / 16`，并**平移到目标原点**（x 减 0 使 0…16 → 0…1；z 同理）
4. UV：`vt = bb_uv / resolution(64)`，**按每个面的 uv 矩形映射到实际贴图像素**；注意 BlockBench 的 v 轴向下，OBJ 的 `vt` 原点在左下 → 需要 `1 - v` 翻转，并在模型 JSON 里用 `"flip_v": true` 统一处理（**只选一种，不要两边都翻**）
5. 法线：每面一个 `vn`（右手系，朝外）。**必须导出** —— `neoforge:obj` 的自动剔除与光照都依赖法线
6. 写 `.mtl`：每个贴图槽一个材质，`map_Kd #<槽名>`；OBJ 里对应的面用 `usemtl <槽名>`
7. 产物清单（全部进 `assets/create_photonics/`）：
   - `models/block/ykk_motor.obj`（含 `o body` / `o shaft` 两个对象）
   - `models/block/ykk_motor.mtl`
   - `models/block/ykk_motor.json`（`neoforge:obj` 描述 + textures 映射）
   - `textures/block/ykk_{lid,body,bottom_plate,junction_box,little_box,trapezoid,nameplate,shaft}.png`（9 张，重命名去空格/中文）

### 5.2 模型 JSON 骨架

```json
{
  "loader": "neoforge:obj",
  "model": "create_photonics:block/ykk_motor.obj",
  "automatic_culling": false,
  "shade_quads": true,
  "flip_v": false,
  "textures": {
    "particle": "create_photonics:block/ykk_lid",
    "lid": "create_photonics:block/ykk_lid",
    "body": "create_photonics:block/ykk_body",
    "shaft": "create_photonics:block/ykk_shaft"
  }
}
```

- `automatic_culling`：源模型的面大多不在 x/y/z = 0 或 1 平面上（模型本身就是 2 格长、1.625 高），自动剔除几乎不会生效；显式设 `false` 避免"看起来该剔却没剔"的误解。
- `flip_v`：与导出脚本二选一（见 5.1 第 4 条）。
- **不设 `parent`** —— 走 `neoforge:obj` 时 `parent: block/block` 只剩 display 变换，若需要物品栏姿态就显式加 `display` 或 `neoforge:separate_transforms`。

### 5.3 块模型（让方块本身不画）

```json
{ "loader": "neoforge:empty" }
```

`EmptyModel.LOADER` 是 NeoForge 默认注册的（`neoforge:empty`）。方块在区块网格里不产生任何面，全部交给 BER —— 这是避免"溢出部分被邻格重复绘制/穿模"的关键。

---

## 6. 渲染实现

### 6.1 分层

```
BlockEntityRenderer<YkkMotorBlockEntity>
├─ body   ：静态，BakedModelRenderable.of(<ykk_motor 的 ModelResourceLocation>) 一次画完
└─ shaft  ：同一 mesh 的 shaft 段，套 PoseStack 旋转后画
```

两种拿到分段几何的办法，任选：

1. **`BakedModelRenderable`（简单）**：`of(ModelResourceLocation)` → 一次渲染整模型；shaft 段另用一份只含 `o shaft` 的 OBJ（`ykk_motor_shaft.json` + `.obj`）。多一个小文件，逻辑最直白。
2. **`CompositeRenderable`（省一个文件）**：`ObjModel#bake(CompositeRenderable.PartBuilder, ...)` 把 `o body` / `o shaft` 变成具名 part；`CompositeRenderable.Transforms.of(Map<String, Matrix4f>)` 可以**只给 `shaft` 一个矩阵**，渲染代码不必区分部件。

v1 建议走 1（可读、易排错），把 2 作为后续优化。

### 6.2 传动轴的角度与旋转

角度**不要自己积分**，直接用 Create 的（保证与全网络同相位、同一套偏移）：

```java
float deg = KineticBlockEntityRenderer.getAngleForBe(be, be.getBlockPos(), Direction.Axis.Z);
```

（`public static float getAngleForBe(KineticBlockEntity, BlockPos, Axis)`，已从 Create 6.0.10 字节码确认。）

然后以轴心为枢轴旋转：

```java
poseStack.pushPose();
poseStack.translate(0.5, 0.5, 0.0);                    // 轴心 x=8,y=8 → 0.5,0.5；z 交给几何本身
poseStack.mulPose(Axis.ZP.rotationDegrees(deg));
poseStack.translate(-0.5, -0.5, 0.0);
renderShaft(poseStack, buffers, light, overlay);
poseStack.popPose();
```

- 轴心必须与 Create 的约定一致：**(0.5, 0.5)**（Create 传动杆也是 8,8）。用 `getAngleForBe` 而不是自制角度，天然同相。
- **BER 不受 blockstate 旋转影响**：如果以后给方块加 `axis`/`facing`，必须在 BER 里先套同一份 3×3 旋转矩阵，否则静态主体（若有块模型）与轴会差 90°。v1 固定朝向（出轴朝 −Z），不做朝向旋转。
- 转速为 0 时角度恒定 → 自然静止；不需要额外判断。

### 6.3 光照

BER 里取 `LevelRenderer.getLightColor(level, pos)`（或用 `be` 所在格），**不要**逐顶点采样（模型跨 2 格，逐顶点成本高且收益不明显）。这是本方案唯一的光照妥协：模型另一端会比同格的方块略暗/略亮。

---

## 7. 参数：应力 / 转速 / 耗电

### 7.1 应力容量 65536

**不要**直接写 `capacity` 字段。Create 6 的取值链是：

```
KineticBlockEntity#calculateAddedStressCapacity()
   → BlockStressValues.getCapacity(block)     // SimpleRegistry<Block, DoubleSupplier>
```

所以正确做法是**注册到 Create 的官方表**：

```java
BlockStressValues.CAPACITIES.register(ModBlocks.YKK_MOTOR.get(), () -> 65536.0);
```

好处：Create 的护目镜、应力表、仪表全部自动读到 65536，不需要自己写 tooltip；也天然支持以后改成配置项（`() -> (double) config.capacity`）。

- 发电机 **impact = 0**（不施加应力），不要注册 `IMPACTS`。
- 注册时机：`FMLCommonSetupEvent` 或静态初始化块（与 Create 自身一致）。

### 7.2 转速 256

- `getGeneratedSpeed()` 返回当前转速；上限 **256** 有出处：Create 创意马达 `MAX_SPEED = 256`、`between(-256, 256)`（已从字节码确认），本项目沿用同一档位，玩家心智一致。
- 转速用 `KineticScrollValueBehaviour`（`between(-256, 256)`）或配置项；`updateGeneratedRotation()` 在网络速度变化时由 Create 调用。
- 校验：`|speed| ≤ 256`，非 256 的整数倍也要允许（Create 的转速是 float）。

### 7.3 耗电 1920 FE/t @ 256 RPM

线性关系：`1920 / 256 = 7.5`，所以

```java
static final float FE_PER_RPM_PER_TICK = 7.5F;
int cost = (int) Math.ceil(Math.abs(speed) * FE_PER_RPM_PER_TICK);
```

- 256 RPM → 1920 FE/t ✓（**这条必须写成断言**：`assert 256 * 7.5 == 1920`）
- 0 RPM → 0 FE/t（不转不耗电）
- 取能方式：`IEnergyStorage`（NeoForge capability），从内部缓冲抽；每 tick 最多抽 `cost`
- **能量不足的策略必须显式定义**（v1 建议）：本 tick 抽不满 → 本 tick 不供能，`speed` 归零、通知网络重新起转。不做"按剩余电量降速"（会产生抖动与转速抖动导致的应力震荡），留作后续可选优化。
- 停机（如红石/扳手关闭）时不耗电、不产生应力。

---

## 8. 异常处理

| 场景 | 期望行为 |
|---|---|
| `.obj` 缺失 | 客户端日志一条明确 `ERROR`（含期望路径）；方块渲染为空（不崩）。`neoforge:obj` 自身会抛 `RuntimeException("Could not find OBJ model")`，我们在 BER 里 try/catch 并只打一次日志 |
| `.mtl` 缺失 / `map_Kd` 指向不存在的贴图 | 该材质退化成紫黑（MC 默认 missing texture）；日志列出缺失的贴图名。**导出脚本必须在构建期拦住**，不能等到运行期 |
| 贴图尺寸不是 16 的倍数 | 纹理图集里会被缩放/错位；导出脚本断言 `w % 16 == 0 && h % 16 == 0` |
| 顶点越界（x/y/z 超出 0…2） | 导出脚本断言主体 bbox；凸出件走白名单（接线盒/铭牌/轴头） |
| OBJ 无 `vn` | 光照发黑/剔除失效；导出脚本断言论数 == 面数 |
| `usemtl` 名字与 MTL 不符 | 该面紫黑；导出脚本做集合比对 |
| 轴角度为 NaN / 速度为异常值 | `getAngleForBe` 前把 `speed` 夹到 [−256, 256]；`Float.isFinite` 断言 |
| 从方块被单独破坏 | 主方块一并破坏（或反之），掉落一份电机；避免留下半个机器 |
| 服务器无客户端资源 | BER 只在客户端注册；服务端不触碰任何 OBJ 类（`Dist.CLIENT` 隔离，避免专用服务器 `NoClassDefFoundError`） |

---

## 9. 可执行验收要点

### 9.1 构建期（静态，可脚本化）

| # | 检查 | 判定 |
|---|---|---|
| 1 | OBJ/MTL/模型 JSON/9 张贴图都在 jar 里 | `verify_jar.py` 已有 ①② 项覆盖；新增 OBJ 条目检查 |
| 2 | OBJ 顶点 bbox == `x 0…1, y 0…26/16, z 0…2`（±1e-3），凸出件在允许范围内 | 导出脚本断言 |
| 3 | 每个 `usemtl` 都能在 MTL 找到，MTL 的每个 `map_Kd` 都能在 jar 里找到同名 png | 导出脚本集合比对 |
| 4 | `vn` 数量 == `f` 数量；无退化三角形 | 导出脚本断言 |
| 5 | 贴图尺寸均为 16 的倍数 | 导出脚本断言 |
| 6 | `o body` / `o shaft` 两个对象都存在，且 shaft 的顶点数 > 0 | 导出脚本断言 |

### 9.2 运行期（GameTest）

| # | 用例 | 断言 |
|---|---|---|
| 1 | `motorStressCapacityIs65536` | `be.calculateAddedStressCapacity() == 65536`（也顺带验证注册表生效） |
| 2 | `motorSpeedClampsTo256` | 滚动值设到上限 → `getGeneratedSpeed() == 256`；超限输入被夹住 |
| 3 | `motorConsumes1920At256` | 256 RPM 跑 20 tick，能量差 == `1920 * 20` |
| 4 | `motorConsumesNothingAtZero` | 0 RPM 跑 20 tick，能量差 == 0 |
| 5 | `motorStopsWithoutEnergy` | 能量清零 → 下一 tick `getSpeed() == 0` 且不再扣电 |
| 6 | `motorBreaksAsTwoBlocks` | 破坏主方块 → 从方块一并消失，只掉 1 个物品 |
| 7 | `motorShaftAxisMatchesCreate` | 相邻放置 Create `shaft`，两者的 `getRotationAxisOf` 均为 Z、轴心 x/y 均为 0.5 |

### 9.3 人工确认（GameTest 测不到渲染）

1. 轴在转、方向与相邻 Create 传动杆**同向**（不是反的 —— 反向是 `getAngleForBe` 的符号或轴心偏移写错的典型症状）
2. 模型与相邻方块**没有视觉穿插**（尤其上方 0.625 与 z 方向第 2 格）
3. 9 张贴图全部正确绑定，无紫黑、无错位、无 UV 上下颠倒
4. 破坏/放置时没有半截模型残留

---

## 10. 待你确认的三件事

1. **占地**：按方案 B（沿 Z 两方块 + 向上溢出 0.625）？还是直接上 1×2×2？
2. **朝向**：v1 固定"出轴朝 −Z"，不做扳手旋转 —— 够用吗？（若要做，必须同时处理 BER 的矩阵与 blockstate）
3. **断电策略**：v1 用"抽不满就停转"，还是需要"按剩余电量降速"？

确认后我可以直接落：导出脚本（含上述 6 条构建期断言）+ 方块/方块实体/渲染器 + 7 条 GameTest。

---

# 实现记录（0.3.4）

## 1. 落地了什么

| 层 | 文件 | 说明 |
|---|---|---|
| 资产管线 | `tools/export_ykk_obj.py` | bbmodel → 两个 OBJ + MTL + 模型 JSON + 8 张贴图；构建期断言（bbox/规格/贴图尺寸/尺寸映射） |
| 离线验证 | `tools/preview_obj.py` | 独立 OBJ 渲染器（法线、UV、深度缓冲），支持多 OBJ 合并，用来在进游戏前查旋转/UV |
| 方块 | `YkkMotorBlock` / `YkkMotorExtensionBlock` | 主方块（动力学 + 方块实体）与从方块（只碰撞、联动破坏、无物品） |
| 方块实体 | `YkkMotorBlockEntity` | 转速 / 耗电 / 断电策略 / FE 缓冲 |
| 应力注册 | `YkkMotorSetup` | `BlockStressValues.CAPACITIES` → 65536 |
| 渲染 | `client/YkkMotorRenderer`、`YkkMotorModels`、`YkkMotorClient` | OBJ 两块模型 + 传动轴按 Create 角度旋转 |
| 校验 | `tools/verify_jar.py` 新增 ④c | 模型 JSON → .obj → .mtl → 贴图 全链路集合比对 |

## 2. 与方案稿的两处偏离（都有原因）

1. **一个 OBJ 拆成两个文件**。方案里想用"一个 OBJ 两个 `o` 对象 + `CompositeRenderable` 具名分段"，
   实现时改为 `ykk_motor_body.obj` / `ykk_motor_shaft.obj` 两个独立文件：
   `BakedModelRenderable` 渲染的是**整个已烘焙模型**，无法按对象拆开画；两个文件 = 两个烘焙模型，
   渲染代码直白、排错容易。代价是多一个文件。
2. **传动轴用了生成的占位贴图**。实测 `转轴.png` 在轴的四条长边采样区里**不透明率只有 12~14%**
   （整张 64×64 只有几十个散点），照原样导出，游戏里轴就是"虚线/洞"。
   导出脚本现在会在不透明率 <60% 时生成占位贴图：深灰底 + 亮/暗双色边，
   **既保证看得见，也保证转起来看得出来**（纯色轴转起来是看不出转的）。
   用户把 `转轴.png` 画好后重跑 `export_ykk_obj.py` 会自动覆盖。

## 3. 关键实现细节

- **块模型是 `neoforge:empty`**：几何全由 BER 画。这样 1.625 高、2 格长的模型不会与邻格在区块网格里
  互相穿插；两个方块都设 `noOcclusion`，否则邻居会把我们当实心块剔除，模型边上出现空洞。
- **传动轴角度取 `KineticBlockEntityRenderer.getAngleForBe(be, pos, Axis.Z)`**，与同网络其它传动件同相位；
  轴心 `(0.5, 0.5)`。
- **应力容量不在方块实体里**：`calculateAddedStressCapacity()` 读的是
  `BlockStressValues.CAPACITIES`，所以注册漏了会"静默 0 SU"。GameTest 第一条就是断言这个数。
- **耗电** `ceil(|rpm| × 7.5)`，256 RPM → 1920 FE/t；缓冲 19200（满速 10 秒）；
  断电策略 v1 = "抽不满即停转"（速度归零、应力归零）。
- **缓冲电不主动标脏**：每 tick `setChanged()` 会让区块永久 unsaved（本项目明令避免）；
  只有 `powered` / `targetSpeed` 变化才标脏。缓冲会随其它脏标记落盘，但不保证精确保留。
- **两方块联动**：主方块 `setPlacedBy` 自动放从方块；任一被拆 → 另一侧一起消失、只掉 1 个电机；
  从方块在 `neighborChanged` 里发现主方块没了会自删（防止命令/活塞留下隐形碰撞块）。

## 4. 验证结果

| 项 | 结果 |
|---|---|
| GameTest | **120/120**（原 113 + 新增 7） |
| 新增用例 | 应力 65536 / 转速夹取 256 / 256 RPM 下 5 tick 恰好 9600 FE / 0 转速不耗电 / 跑空即停转 / 双方块放置与破坏只掉 1 个 / 只在北面传动 |
| `verify_jar` | 511 条目全绿，含新增 ④c（OBJ/MTL/贴图 链路） |
| 负向对照 ④c | 改坏 `newmtl` 与 `map_Kd` → 报 `usemtl ykk_lid 在 MTL 里没有定义`、`map_Kd 指向不存在的贴图` |
| 构建期断言 | 主体 bbox 反 1.06×1.625×2.03（凸出件白名单）、轴 0.4375…0.5625 / −0.1875…1.9375、8 张贴图尺寸均为 16 倍数 |
| 离线渲染 | 主体 378 面、轴 6 面；正/背/端面三角都检查过，轴连续且居中、外露 3px |

## 5. 需人工进游戏确认（GameTest 测不到渲染）

1. 电机**画出来了**（不是隐形方块）：方块本体是空模型，全靠 BER；若模型没烘焙成功，
   日志会有一条 `YKK 电机模型 … 未烘焙成功`，画面里只剩空气
2. **轴在转、方向与相邻 Create 传动杆一致**（反向 = `getAngleForBe` 符号或轴心偏移写错）
3. 模型与相邻方块**不穿插**；上方 0.625 与南侧那格的视觉占用符合预期
4. 物品栏/手持姿态：`display` 是按 2 格长反推的初值，很可能需要微调
5. 9 张原贴图里替换了 1 张（转轴占位），其余 7 张是原作

## 6. 已知限制

- v1 **固定朝向**（出轴朝北），不支持扳手旋转 —— 因为 BER 不受 blockstate 旋转影响，
  支持转向必须让静态主体与轴套同一份矩阵
- 上方 0.625 不参与碰撞：玩家可以"走进"模型上半部
- 从方块被命令/活塞单独移除时不掉落物品（主方块侧已掉过，避免刷物品）
- 光照按主方块单点采样，远端那一格亮度跟随主方块

---

# 修复：紫黑块（0.3.5）

## 现象

进游戏后**物品栏与放置都是紫黑块**（missing model）。

## 根因

`neoforge:obj` 的 `model` 字段写的是 **`create_photonics:block/ykk_motor_body.obj`**，
而 `ObjLoader` 是拿 `ResourceManager` **直接取这个路径**：

```java
Resource resource = manager.getResource(settings.modelLocation()).orElseThrow();
```

`create_photonics:block/xxx.obj` 会被解析成 `assets/create_photonics/block/xxx.obj` ——
文件其实在 `assets/create_photonics/models/block/`，**取不到 → orElseThrow → 烘焙抛异常
→ 模型被替换成 missing model → 紫黑**。

正确写法（与 Create 的 `assets/create/models/block/valve_handle.json` 一致）是把
`models/` 也写进去：

```json
"model": "create_photonics:models/block/ykk_motor_body.obj"
```

## 一并修掉的三处

1. **物品模型不能用 `parent` 继承**：`{"parent": "create_photonics:block/ykk_motor_body"}`
   拿不到几何 —— 父模型走的是 geometry loader，JSON 里**没有 `elements`**，
   vanilla 的子模型继承不到任何东西。现在物品模型由导出脚本直接写一份完整的 OBJ 描述。
2. **模型 JSON 补 `parent: "block/block"`**（与 Create 的 OBJ 模型一致，拿默认 AO/display 语义）。
3. **`particle` 是必需的**：`SimpleUnbakedGeometry#bake` 第一行就是
   `spriteGetter.apply(context.getMaterial("particle"))`，缺了同样会抛异常变紫黑。一直有写，保留。

## 防复发

`verify_jar.py` 的 ④c 增加一条硬检查：`model` 字段**必须以 `models/` 开头**，
否则直接报

```
model 路径 'create_photonics:block/xxx.obj' 缺 models/ 前缀（会被当成 assets/<ns>/block/xxx.obj 找不到）
```

并继续按新规则核对 `.obj` / `.mtl` / 贴图是否都在 jar 里（`mtllib` 相对 OBJ 所在**目录**解析，
见 `ObjModel#parse` 里 `modelPath` 的截断逻辑）。

## 验证

| 项 | 结果 |
|---|---|
| GameTest | 120/120（本次改动只碰资源与客户端查找，无行为回归） |
| `verify_jar` | 511 条目全绿，④c 无问题 |
| 包内逐项解析 | `model` → `assets/create_photonics/models/block/ykk_motor_body.obj` ✓；MTL ✓；7 个 `map_Kd` 全部能落到 `assets/.../textures/block/*.png` ✓ |
| 渲染器兜底 | `YkkMotorModels` 在 `standalone` 键取不到时，再按"空变体/inventory"两种写法各试一次，避免整块隐形 |

**0.625 的上溢部分按你的要求保留**（未改动模型与碰撞划分）。

---

# 追加：0.3.6 转速面板与应力曲线

| 项 | 值 |
|---|---|
| 日期 | 2026-11-24 |
| 版本 | `0.3.6` |
| 新增类 | `YkkSpeedBehaviour`、`YkkMotorInteract`、`client/YkkMotorScreen` |
| 改动类 | `YkkMotorBlockEntity`（重写转速/耗电模型）、`YkkMotorBlock`/`YkkMotorExtensionBlock`（碰撞）、`YkkMotorSetup`（注释） |
| 验证 | GameTest 124/124、`verify_jar` 515 条目 |

## 1. 复用的那一整条链（调研结论）

Create 的"值设置"UI 链路，全部可从 slim jar 反查，无需猜：

| 环节 | 类 / 方法 |
|---|---|
| 触发 | `ValueSettingsInputHandler#onBlockActivated`（`RightClickBlock` 事件） |
| 前置 | `canInteract(player)`：**`isShiftKeyDown()` 直接 false** |
| 累积 | `ValueSettingsClient#startInteractionWith` → `tick()` 里按住 ≥5 tick 才开屏 |
| 开屏 | `new ValueSettingsScreen(pos, board, initial, onHover, netId)` → `ScreenOpener.open(...)` |
| 板子 | `ValueSettingsBoard(title, maxValue, milestoneInterval, List<Component> rows, ValueSettingsFormatter)` |
| 回传 | 松手 → `ValueSettingsPacket(pos, row, value, null, null, UP, ctrlDown, netId)` |
| 落地 | `applySettings` 遍历行为，`behaviourIndex == behaviour.netId()` 时调 `setValueSettings` |

关键结论三条：

1. **`maxValue` 与 `milestoneInterval` 是整块板共用的**，没有"按行不同量程"。
   屏幕的坐标换算 `getCoordinateOfValue(row, value)` 也用同一个 `maxValue`。
2. **行数决定窗口高度**：`init()` 里 `setWindowSize(width, rows.size() * 11)`。
   多行是被支持的 —— Create 自己的转速控制器就是两行（转向 + 转速）。
3. **Create 只认"按住"，普通右键是空位**：它要按住 5 tick 才开屏，而且 `canInteract`
   在潜行时直接 false。本机的贴片在 y=1.0、点击点在 1.625，`testHit` 恒 false ——
   连"按住 5 tick"那条路也不会触发。所以普通右键没人用，直接做成"点一下就开"，
   潜行则原样交回原版（用来绕过交互、贴着电机放方块）。

## 2. 两行板的取舍

需求要"转速条 + 自由/固定开关"，但 ①`maxValue` 共用 ②不想自己画屏幕。于是：

- 第 0 行：模式，左端 = 自由、右端 = 固定，以 `MODE_SWITCH_AT = 128` 吸附
- 第 1 行：固定转速 0…256（`milestoneInterval = 32`，与转速控制器一致）

模式行确实退化成了"一条 0…256 的滑块只用了两端"，但：

- 行文字由 formatter 写清楚（"自由转速"/"固定转速"），读得懂
- 拖左半边/右半边就是切换，操作直觉不比开关差

要换成真二元开关，唯一办法是继承 `ValueSettingsScreen` 自己画一行 ——
那就背离"复用转速控制器 UI"的要求了，不做。

## 3. 自由度与只读

| 关注点 | 做法 |
|---|---|
| 面板打开时机 | **右键点一下**（双向取消事件，防放方块；只认主手，防开两次；潜行不拦，交回原版放置） |
| 从方块 | 点南侧半格时换算成主方块坐标（否则 `ValueSettingsPacket` 找不到 BE） |
| 自由模式下转速条 | `setValueSettings` 里服务端丢弃第 1 行写入；面板显示实时转速 |
| 行为类型 | 自定义 `YkkSpeedBehaviour.TYPE`（`ScrollValueBehaviour.TYPE` 是所有滚动行为共用的） |
| 存档兼容 | `ScrollValue` 缺键 → 补 `MAX_SPEED`（否则老存档的电机静默变 0 转速） |

### 3.1 曾用 `YkkSpeedScreen` 吞松手，已废弃

Create 的屏幕是"按住右键拖动、松手确认"，而 `ScreenOpener.open` 是
`Minecraft.tell(...)` —— **延迟一帧**才 `setScreen`。按下就开屏的话，开屏那次松手会被
*游戏*吃掉，屏幕收不到；此时任何"吞掉第一次松手"的补丁都会把玩家**真正的确认点击**吞掉
→ 面板不保存、状态停在原样（表现为"概率性切换无效"）。

现在的做法：**按下只登记 + 取消点击，等松手再开屏**（`YkkMotorScreen.arm` +
`ClientTickEvent.Post`）。屏幕出现时按钮一定已抬起，时序竞争消失。`YkkSpeedScreen` 已删除。

## 4. 应力是"每 RPM 速率"，乘转速由 Create 做

Create 6 的容量是**速率**语义，方块交出的只是 SU/RPM：

| 位置 | 算法 |
|---|---|
| `KineticNetwork#getActualCapacityOf(be)` | `sources.get(be) * |be.getGeneratedSpeed()|` |
| `GeneratingKineticBlockEntity#addToGoggleTooltip` | `calculateAddedStressCapacity() * getTheoreticalSpeed()` |

所以 `calculateAddedStressCapacity()` 返回常量 `STRESS_PER_RPM = 256`，
网络与护目镜各乘一次当前转速 → 1 RPM = 256 SU，满速 = 256 × 256 = 65536。
`BlockStressValues.CAPACITIES` 也是速率语义，登记同一个常量。

**踩过的坑**：曾经在这里返回 `|转速| × 256`（以为"表是按方块登记、做不出随转速变化"），
等于乘了两遍 → 实际输出 `256 × 转速²`：1 RPM 看不出问题，10 RPM 就 10 倍，满速到 1677 万。
症状是"转速大于 10 之后输出应力都大于正常值"。

守卫：`motorStressScalesWithSpeed` 断言这个返回值**与转速无关**（恒 256），
再断言网络 `calculateCapacity()` 等于 `转速 × 256`。负向对照已跑过（写回旧逻辑必红）。

### 4.1 第二个坑：应力"多一个固定常量"（读档记账）

实测 100 → 51200、200 → 76800、256 → 91136：斜率仍是 256/RPM，多出**恒定 25600**
（= 256 × 100，存档那一刻的容量）。公式没问题，是 `KineticNetwork.unloadedCapacity` 里
留了一份减不掉的残留。要减掉它必须同时满足：

1. `calculateAddedStressCapacity()` 里**复刻父类的副作用** `lastCapacityProvided = 容量` ——
   `write` 把它存成 `Network.AddedCapacity`，`initialize()` 时 `addSilently` 用它做
   `unloadedCapacity -= lastCapacityProvided × |转速|`；
2. 转速要落盘（`YkkSpeed`）—— 那个减法在 `initialize()` 里跑，速度是 0 就减 0。

旧存档里的残留是运行时状态，更新后把电机或任意一根传动杆拆掉重放即可重建网络。

传播免费：`GeneratingKineticBlockEntity#updateGeneratedRotation()` 在网络存在且
转速非 0 时，内部已经调 `notifyStressCapacityChange(calculateAddedStressCapacity())`。
所以只要保证"转速变了就调 `updateGeneratedRotation()`"即可，
本类把它收敛到唯一的写入口 `applySpeed(float)`。

## 5. 自由转速踩到的坑（值得记）

**第一版：把 `receiveEnergy` 实际收下的电量当输入功率。实测喂 1920 FE/t 跑 200 tick，转速只到 26。**

推导：缓冲（19200）满了之后收不进电，测得的"输入"等于"这一 tick 花掉多少"，
而花掉多少又由转速决定 ⇒ 反馈成 `s ≈ cost(s)/7.5 = s`，**任意转速都是平衡点**，
于是停在噪声给的随机值上。

修法：统计 `maxReceive`（**被提供**的功率；FE 的约定就是供方按自己吞吐量调用
`receiveEnergy`），只在 `!simulate` 时计入，单 tick 夹到 `INFLOW_CAP = 3840`。

这条也解释了为什么"自由模式"不能用缓冲液位做反馈：液位满 ≠ 输入大。

## 6. 需人工进游戏确认

1. 右键（主方块或南侧半格，**不用潜行**）点一下就开面板、且不会一闪就关；潜行右键仍是原版放置
2. 两行都在：上行左右切换自由/固定，下行拖转速；自由模式拖下行无效、显示实时转速
3. 0 转速时停转、护目镜容量显示 0；改转速时容量跟着变（1 RPM → 256 SU）
4. 上机盖能挡住人（1.625），视觉与碰撞一致
5. 自由模式：接 1920 FE/t → 跑到 256；断供 → 约 1 秒滑到 0

## 7. 工程眼镜悬浮窗

`IHaveGoggleInformation#addToGoggleTooltip`（客户端 `GoggleOverlayRenderer` 在准星指着方块时调）。

- **应力沿用父类**：`GeneratingKineticBlockEntity` 已经打印
  `calculateAddedStressCapacity() × getTheoreticalSpeed()`（含过载折算）。自己再算 = 复制 Create 的乘法。
- **转速必须自己加**：父类只在 `calculateStressApplied() != 0` 时打印转速，发电机没有消耗。
- 另加耗电（由当前转速换算）与模式；"想转却转不动"时补一行红色提示。
- **只能测值，不能测排版**：`LangBuilder.forGoggles` 需要字体度量，常量池里有
  `net/minecraft/client/Minecraft` → 服务端调用抛 `invalid dist DEDICATED_SERVER`。
  所以四项值抽成 `goggleData()`（record），GameTest 断言它；排版进游戏看。



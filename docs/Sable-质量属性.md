# Sable 物理属性（`mass` / `volume` / `inertia`）实现记录

> 目标：给四种光伏板设置 **质量 0.5 kpg、体积、各向惯量**。
> 结论：**纯数据包实现，零 Java 依赖**，0.1.4 起生效。

## 1. Sable 的接口在哪

Sable 没有为物理属性提供 Java 注册 API，它是**按方块状态挂属性**，走数据包。
源码位置（sable-main）：

| 文件 | 作用 |
|---|---|
| `common/.../physics/config/block_properties/PhysicsBlockPropertyTypes.java` | 属性注册表 |
| `common/.../PhysicsBlockPropertiesDefinitionLoader.java` | 读 `data/*/physics_block_properties/*.json`，按 `priority` 升序应用 |
| `common/.../PhysicsBlockPropertyHelper.java` | `getMass()` / `getVolume()` / `getInertia()` 取值入口 |
| `common/.../api/physics/mass/MassTracker.java` | `addBlockInertia`：把 `inertia` 写进张量对角线 |
| `wiki/Block Physics Properties.md` | 官方说明 |

三个属性：

| 属性 | 类型 | 默认 | 单位 | 语义 |
|---|---|---|---|---|
| `sable:mass` | `Codec.DOUBLE` | 1.0 | kpg | 质量 |
| `sable:volume` | `Codec.DOUBLE` | 1.0 | m³ | 体积，用于浮力 |
| `sable:inertia` | `Vec3.CODEC` | `[1/6,1/6,1/6]` | m² | **I/m**（"multiplied by the mass before usage"） |

其他事实：

- 数据包目录：`data/<namespace>/physics_block_properties/<任意名>.json`
- selector 支持 `"ns:block"` 或 `"#ns:tag"`
- 多条定义按 `priority`（默认 1000）**升序应用，后者覆盖前者**
- 未进任何定义的方块取默认值

## 2. 关键机制：inertia 不会被按朝向旋转

`MassTracker.addBlockInertia` 的实现是：

```java
BLOCK_INERTIA.identity();
BLOCK_INERTIA.m00 = blockInertia.x * blockMass;   // 只写对角线
BLOCK_INERTIA.m11 = blockInertia.y * blockMass;
BLOCK_INERTIA.m22 = blockInertia.z * blockMass;
dest.add(BLOCK_INERTIA);
```

也就是说 `sable:inertia` 的 x/y/z **直接对应世界坐标轴**，Sable 不会根据
`facing` 去旋转惯量张量。

后果：光伏板平放时厚度在 **y**，贴北/南墙时厚度在 **z**，贴东/西墙时厚度在 **x**。
如果只写一组值，侧放板会沿用平放的惯量 —— 绕"厚度轴"的转动惯量差了一倍以上。

所以定义里必须用 `overrides` 按 `facing` 分别给：

```json
"properties": { "sable:inertia": [平放值] },
"overrides": {
  "facing=north": { "sable:inertia": [...] },
  "facing=south": { ... }, "facing=east": { ... }, "facing=west": { ... }
}
```

> 条件语法：`property=value`，多条件用逗号分隔（`BlockStateConditionSet.parse`）。
> `Property#getValue("north")` 会把字符串转成 `Direction.NORTH`。

## 3. 数值怎么定的

板体几何（`SolarPanelBlock` 的 `VoxelShape`）：

| 版本 | 边长 | 厚度 | volume = 边长²×厚 |
|---|---|---|---|
| 普通版 | 14/16 = 0.875 | 1/16 = 0.0625 | **0.047852 m³** |
| 无缝版 | 1.0 | 0.0625 | **0.0625 m³** |

惯量按均匀长方体，`I/m = (b² + c²) / 12`，其中厚度轴对应 `t`、另两轴对应边长 `L`：

| 版本 | 厚度轴 | I/m |
|---|---|---|
| 普通版 | 任意 | `(L²+t²)/12 = 0.064128`，`(L²+L²)/12 = 0.127604` |
| 无缝版 | 任意 | `(L²+t²)/12 = 0.083659`，`(L²+L²)/12 = 0.166667` |

按 facing 落到具体轴：

| facing | 厚度轴 | 普通版 inertia | 无缝版 inertia |
|---|---|---|---|
| up | y | `[0.064128, 0.127604, 0.064128]` | `[0.083659, 0.166667, 0.083659]` |
| north / south | z | `[0.064128, 0.064128, 0.127604]` | `[0.083659, 0.083659, 0.166667]` |
| east / west | x | `[0.127604, 0.064128, 0.064128]` | `[0.166667, 0.083659, 0.083659]` |

计算脚本 `tools/calc_panel_physics.py`（可重算，避免手算漂移）。

> 校验用的期望值**不是**从 JSON 抄的：`check_sable_mass.py` 用同一套几何常量独立推导，
> 再与 JSON 手写值比对。

## 4. 实现（四个文件，零代码）

### 4.1 标签

| 文件 | 内容 |
|---|---|
| `tags/block/photovoltaic_panels.json` | 全部 4 种板（公共语义标签，供数据包作者复用） |
| `tags/block/photovoltaic_panels_inset.json` | 普通版 2 种（14×14 内缩） |
| `tags/block/photovoltaic_panels_full.json` | 无缝版 2 种（16×16 满格） |

为什么要拆成两套：两版板体边长不同（0.875 vs 1.0），`volume` 与 `inertia` 必须分开算。

### 4.2 物理属性定义

`physics_block_properties/panels_inset.json`

```json
{
  "selector": "#create_photonics:photovoltaic_panels_inset",
  "properties": {
    "sable:mass": 0.5,
    "sable:volume": 0.047852,
    "sable:inertia": [0.064128, 0.127604, 0.064128]
  },
  "overrides": {
    "facing=north": { "sable:inertia": [0.064128, 0.064128, 0.127604] },
    "facing=south": { "sable:inertia": [0.064128, 0.064128, 0.127604] },
    "facing=east":  { "sable:inertia": [0.127604, 0.064128, 0.064128] },
    "facing=west":  { "sable:inertia": [0.127604, 0.064128, 0.064128] }
  }
}
```

`panels_full.json` 同结构，数值换成无缝版。

`overrides` 里只写 `sable:inertia` —— `mass` 与 `volume` 从 `properties` 继承
（Sable 是逐键覆盖，未覆盖的保留）。

**不写 `priority`**，保持默认 1000：玩家/整合包可用 `priority > 1000` 覆盖。

### 4.3 未装 Sable 时

- `physics_block_properties` 只有 Sable 注册的 reload listener 才会读，没装 Sable 就没人读
- 方块标签是原版机制，照常加载，无副作用

所以**不需要** `neoforge:conditions` 条件加载。

## 5. 一个必须守住的前提：碰撞箱不能为空

`PhysicsBlockPropertyHelper.getMass()` 第一行：

```java
final boolean solid = VoxelNeighborhoodState.isSolid(level, pos, state);
if (!solid) {
    return 0.0;          // 非实体方块直接返回 0，数据包的 mass 完全不参与
}
```

`isSolid` 等价于「`state.getCollisionShape(...)` 非空」。

光伏板 `panelProps()` 只有 `.noOcclusion()`，**没有 `.noCollission()`**，且覆写了 `getShape`，
所以碰撞箱非空 → 质量生效。

> 若日后有人为「能穿过板子」加上 `Properties.noCollission()`，质量会**静默变 0**：
> 数据包、文档、配方全都没变，只有物理表现不对。

## 6. 校验

### 6.1 数据包校验（`tools/check_sable_mass.py`）

从磁盘实物出发，分两层：

**结构层**

| 检查 | 为什么 |
|---|---|
| JSON 可解析 | 语法错会让整条定义被丢弃 |
| selector 的标签文件存在 | 标签不存在 → 匹配不到任何方块 |
| 标签内每个方块都有 `blockstates/<path>.json` | 方块名拼错在这里才会暴露 |
| 属性键在 Sable 已知集合内 | 属性名拼错（如 `sable:mas`）Codec 解析失败，整条丢弃 |
| 值类型符合 Codec | 同上 |

**数值层**

| 检查 | 为什么 |
|---|---|
| `volume` 与「边长²×厚」一致（容差 1e-5） | 数值写错不会报错 |
| `properties.inertia` 与平放（厚度在 y）的推导一致 | 同上 |
| 四个水平 `facing` 都有 `inertia` override，且与「该朝向厚度轴」一致 | 漏一个，侧放板就退回平放惯量 |

已做负向对照：把 `facing=north` 的惯量改成平放值、并删掉 `facing=west`，
报出 4 条（2 个方块 × 2 个错误），并直接给出期望值；恢复后 0 条。

### 6.2 GameTest 守卫（`PanelPhysicsShapeTest`）

| 用例 | 守什么 |
|---|---|
| `allPanelsHaveSolidCollision` | 四种板的碰撞箱非空（质量能生效的前提） |
| `panelBoundsMatchPhysicsAssumptions` | 平放 / 贴北墙的碰撞箱尺寸等于 0.875³ 或 1.0 等，与数据包算式假设一致 |

第二条是**跨语言常量的守卫**：`check_sable_mass.py` 里的边长 0.875 / 1.0 是手抄自
`VoxelShape` 的，Java 改了形状脚本不会自动跟随。这条测试会在形状变化时失败并打印：

```
普通板（平放） 的碰撞箱尺寸与数据包算式的假设不符：实际 0.8125×0.0625×0.8125，
期望 0.8750×0.0625×0.8750。改过 VoxelShape 就必须同步 physics_block_properties 的 volume/inertia
```

已做负向对照：把 `BASE` 上界从 15/16 改成 14/16，该用例失败；恢复后通过。

**这是代理断言，不是直接验证物理量**：GameTest 服务端没有 Sable，读不到
`sable:mass/volume/inertia`，只能守"这些值能生效且算式成立"的前提。

### 6.3 产物核对

从 **jar 内**读两个 physics JSON，确认 selector → 标签 → 四个 blockstate 逐级存在、
`overrides` 四个朝向齐全。实测 0.1.4：全部命中。

## 7. 未做

| 项 | 说明 |
|---|---|
| 硅块 / 硅片 / 光伏电池 / 探针 | 用户只要求"光伏板"。硅块是完整方块，默认 1.0 合理 |
| 进 `#sable:light` | 刻意不依赖 Sable 内置标签（见下） |
| 按 blockstate（连接掩码）细分 inertia | 板体在 16 种连接掩码下形状略有不同（多出边条），但边条只影响平面内延伸、厚度不变，惯量差异 <1%，不值得 16 份 override |

## 8. 为什么不用 `#sable:light`

Sable 内置 `#sable:light` = mass 0.5，正好是我们要的值，把方块塞进那个标签只要一行。
但**选择自己写定义**：

| | 加进 `#sable:light` | 自己写定义（采用） |
|---|---|---|
| 依赖 | 依赖对方标签命名与内容 | 只依赖 `sable:mass` 属性名 |
| 可读性 | 看代码不知道具体数值 | JSON 里直接写着 0.5 |
| 被合并风险 | 标签还带 `type=double → 1.0` 等 overrides | 无 |
| 能一并设 volume/inertia | 不能（标签只带 mass） | 可以 |

最后一条是决定性的：既然要设三个属性，就必须自己写定义。

## 9. 已知的版本脆弱点

Sable 若在未来版本改动下列任一项，本模组的定义会**静默失效**（游戏照跑，属性回默认值）：

- 属性名 `sable:mass` / `sable:volume` / `sable:inertia`
- 数据包目录 `physics_block_properties`
- selector 的 `#tag` 语法
- **`addBlockInertia` 改成会按朝向旋转**（那样我们的 per-facing override 会重复旋转）

`check_sable_mass.py` 的 `KNOWN` 表与几何公式是手抄自 Sable 源码的，
升级 Sable 时需要复核；它只能抓"我们写错"，抓不到"Sable 改了语义"。

真正能发现后者的只有**装了 Sable 的实机**：把板搭到载具上，看质量/浮力/翻滚是否符合预期。
已列入「需人工进游戏确认」。

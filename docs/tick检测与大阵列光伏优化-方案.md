# tick 检测写法审查 与 大阵列光伏发电优化方案

> 2026-12-17；方案阶段（**已按用户决定实装到 0.6.4**：P1 + 电瓶组 §4.1 + 电机 §4.2 + 天空采样 200 tick；实装记录见 `§64-tick优化(0.6.4).md`）。
> 范围：`snapshot-0.6.3/src/main/java/com/example/createphotonics`（不含 `gametest`）—— 方案写于 0.6.3 时期。
> 红线（用户）：**严禁逐 tick 写法**——不逐 tick 轮询、不逐块常驻 ticker、不逐 tick 查世界/发包；优先事件驱动、到期调度、惰性结算；不引入内存泄漏。

## 0. 判定标准（本方案怎么算"合规"）

| 写法 | 判定 |
|---|---|
| 每块 BE 注册 ticker、每 tick 进入方法做检测/扫描 | ❌ 禁止 |
| tick 方法里查世界 / 遍历成员 / BFS / 查 capability / 发包 / 标脏 | ❌ 禁止 |
| 事件回调（`onPlace`/`onRemove`/`neighborChanged`/能力被调用/区块加载/Axiom 直写补登记） | ✅ |
| 到期调度：原版 `ServerLevel#scheduleTick`（1.21.1 的 `ChunkSerializer` 把计划 tick 存在区块 NBT 的 `block_ticks`，随区块卸载保存/加载，已核对） | ✅ 只对到期项执行 |
| 惰性结算：只在被查询时（`getEnergyStored`/`extractEnergy`/推送/同步）按经过 tick 数结算 | ✅ |
| 全局 tick 监听器在**空时 O(1)**（现有 3 个 `onLevelTick` 的 PENDING 早返回） | ✅ 允许（可合并为 1 个） |

结论先说：**光伏板、电瓶组、模块化电机这三处都有"每块每 tick 进入"的问题**；其它位置（PENDING flush、线网 TTL、Sable 帧缓存、Axiom 钩子、客户端音效/UI、风扇帽 20 tick 门控）不属于服务端逐 tick 世界扫描。

## 1. 审查结果总表（2026-12-17）

| # | 位置 | 现行写法 | 判定 | 优化方向 |
|---|---|---|---|---|
| 1 | `SolarPanelBlock#getTicker`（L144）→ `SolarPanelBlockEntity#serverTick`（L693） | **每块面板都有服务端 ticker**；每 tick 进入、每 4 tick 计算；每块推 6 面；原点每周期遍历全体成员两次；每块 `setChanged`；聚合变化时每块发包 | ❌ 重点 | §3 |
| 2 | `AccumulatorBlock#getTicker`（L111）→ `AccumulatorBlockEntity#serverTick`（L382）；`BladeBatteryFrameBlock#getTicker`（L99）→ 同名 BE `serverTick`（L346） | **每块** ticker；每 tick 每成员先做红石/首块判断；首块每 tick O(N) 遍历 `bank()` + 每成员 6 面 `getBlockState`+`getCapability`（无缓存）；红石回读 20 tick | ❌ | §4.1 |
| 3 | `AbstractMotorBlockEntity#tick`（L331）+ `ModularMotorBlockEntity#tick`（L400） | Create 的 `IBE#getTicker` 默认给 `SmartBlockEntity` 挂 ticker（动能方块本来每 tick 都 tick，**这部分是 Create 的**）；我们在 tick 里额外做：`tickPower`、`chainSegments()`（每段每 tick 两次 BFS，每次最多 ~42 次 `getBlockEntity`）、`syncFromController` 逐 tick 比较、`absorbHeldEnergy` 每段每 tick | ❌ 我们加的部分 | §4.2 |
| 4 | `BatteryBlock#getTicker`（L87） | 返回 `null`；分组刷新走 `BatteryBlock#onLevelTick`（L209，PENDING 空时早返回） | ✅ | — |
| 5 | `BatteryBlock#onLevelTick`（L209）/ `SolarPanelBlock#onLevelTick`（L497）/ `PowerCableBlock#onLevelTick`（L355） | `LevelTickEvent.Post` 里 `PENDING.get(level)`，空则 return；有则 flush（预算 32 种子/tick） | ✅（3 个可合并为 1 个） | 低优先 |
| 6 | `PowerCableBlock#onChunkLoaded`（L327）、`PowerCableNetwork#of`（L99） | `ChunkEvent.Load` 重新入队；线网按 `gameTime` TTL（40+0..16 tick）查询时重建 | ✅ 非 tick | — |
| 7 | `FanHatItem#tickWorn`（L126，由原版 `inventoryTick` L96 与 Curios `curioTick` L81 每 tick 调） | 每 tick 进入，内部 `gameTime % 20 == 0` 才结算 | ⚠️ 极便宜 | 可保留，或改到期调度（收益极小） |
| 8 | `ModEffects.ChillEffect#shouldApplyEffectTickThisTick`（L97） | 原版效果 tick 节流：`duration % 20 == 0` | ✅ | — |
| 9 | `client/*`：`MotorSpeedScreen`/`ModularMotorSpeedScreen#onClientTick`（arm 才工作）、`*Sound.tick`、`*SoundInstance.tick` | 客户端每 tick（音效需要）；不占服务端 TPS | ⚠️ 客户端 | 保留 |
| 10 | `mixin/*`（Axiom 兼容） | 注入原版 `LevelChunk`/`BlockEntity` 的方法，事件驱动 | ✅ | — |
| 11 | `SolarPanelBlockEntity#subArray` 心跳（L579、L607） | 每块 40+(hash&15) tick 时可能重算；一次 BFS 结果 `adoptSubArray` 推给全阵列 → 每阵列约 1 次/40–55 tick | ✅ 摊销低 | `oversized` 时不共享 → 每块各自 BFS（病态，停发阵列）；可顺手改 |
| 12 | `SableHeightCompat` 帧缓存（TTL 4 tick，查询时判） | 非 tick | ✅ | — |

## 2. 大阵列光伏：现状成本（证据）

### 2.1 每 4 tick（`UPDATE_INTERVAL`）的代码路径（N 块同一阵列，批量放置时相位同步）

| 项目 | 每 4 tick 次数 | 备注 |
|---|---|---|
| ticker 进入 `serverTick` | **4N** | 每 tick N 次（前 3 tick 只 `++tickCounter` 后返回） |
| `updateGeneration` | N | 每块算一次：采样缓存检查、`sunFactor`（sin）、天气、`rate`、写 `sync*` 字段、写原点池 |
| `level.getBlockEntity` 查找 | ≈ 4N 起 | 每块 `updateGeneration` 找原点 1 次；原点聚合循环 1 遍 N；dirty 广播再 1 遍 N；每块 `pushToAdjacent` 里 `master()` 再找 1 次；`energyNeedsSync` 每 5 周期每块 `master()` 一次（+N/5） |
| 原点聚合 | N + (dirty 时) N | `updateGeneration` L966–L1029 两遍遍历 |
| `pushToAdjacent` 能力调用 | **6N**（模拟） | 其中内部面（4~5N）对相邻面板的 `receiveEnergy` 恒为 0，**纯浪费** |
| `sendBlockUpdated`（发包） | **最多 N** | 白天 `|ΔtotalExact| ≥ 0.1F` 几乎每周期成立 → 原点把所有成员置 `aggregateDirty` → 每个成员 `syncIfNeeded` 各发一次包 |
| `setChanged` | N | 每块把 `gain` 写进原点池后都调用一次 `setChanged` |
| `sunFactor`/天气 | N | 全阵列同一 tick 内其实相同，可提到阵列级 1 次 |
| 采样（缓存到期才做） | 天空光 N/5、遮挡 N/5、群系 N/25、Sable 约 N/100、`onSolidOpaqueFloor` 仅双玻且事件失效 | TTL：20 / 20 / 100 / 100 或 20 |
| `subArray` BFS | ≈ 1 次 / 40–55 tick（整阵列共享） | 低；见 §1 #11 |

### 2.2 实测与推算

- **实测（最新 `gametest-0.6.3.log`）**：128 块 `ADVANCED_SEAMLESS` 满阵列：对照 均值 143.3 / 最差 167.8 µs/tick；含面板 均值 226.7 / 最差 292.8；**净增量 均值 83.3 / 最差 125.0 µs/tick（0.651 µs/块/tick）**。
- **外推（不是实测）**：1024 块幕墙阵列 ≈ 0.65 × 1024 ≈ **0.67 ms/tick 均值**；批量放置时所有面板相位一致 → 每 4 tick 一次集中爆发（最差子窗口的尖峰 × 3~5）。
- **基准测不到的成本**：GameTestServer 没有玩家追踪，`sendBlockUpdated` 几乎零成本。按代码条件推算：1024 幕墙白天几乎每个周期都 dirty → 每 4 tick 约 **1024 个包**（有玩家追踪时约 5120 包/s）。这是多人服务器上的隐藏大头。
  - 依据：幕墙 ΣF ≈ 1024×2 = 2048；`sunFactor` 每 4 tick 变化 ≈ 4·π/12000·cos ≈ 0.00105·cos；`ΔtotalExact ≈ 2.15·cos ≫ 0.1`（dirty 阈值），即除正午一小段外白天都成立。**这是按公式推算，需实测确认**（可在实现时加测试计数器/真实客户端计时）。

## 3. 光伏方案对比

### P0 现状（基线）

见 §2。

### P1 去 ticker + 原点到期调度 + 集中结算/推送/同步（推荐第一步）

1. `SolarPanelBlock#getTicker` → `null`；新增 `Block#tick` 覆写作为**到期入口**；用 `ServerLevel#scheduleTick(masterPos, 本方块, 4)` 由**阵列原点**排下一次（原版 `block_ticks` 随区块保存/加载，见 §0）。原点 BE 加 `scheduled` 标志防重；到期时若"我已不是原点/不再是面板/阵列无效"则只清理不排下一次。
2. 到期执行（原点单次调用）：
   - 一趟遍历成员（用位置表 + `getBlockEntity`，与现状相同的安全守卫）：TTL 过期才采样；算每块 `rate` 并累加（保持逐块取整，数值与现在一致）；幕墙的小数累积仍按原点 `energyFraction` 进行；
   - **只推送**给"缓存 sink 非空、对面不是面板、`canReceive`"的面 → 内部面 6N 里的 4~5N 直接跳过；
   - 池电量只由原点写一次并 `setChanged`（节流：如每 20 tick 或按池变化步长，见 `poolSyncStep` 思路）；`energyFraction` 保留；
   - 排下一次到期（4 tick）。
3. 同步：**只同步原点**（原点写自己的聚合字段并发一次 `sendBlockUpdated`）；成员只需同步 `originPos`（阵列成型时一次）；客户端 `addToGoggleTooltip` 在成员上读客户端原点 BE（若原点客户端未加载 → 退回成员的慢同步缓存字段）。客户端改动只在 goggle 方法。
   - 若不做"读原点"，退一步：成员发包加全局冷却（每成员 ≥20 tick + 提高阈值）。
4. 可选相位错开：成员按序号分 4 份，每次到期处理 1/4 的推送/采样（结算预算与帧率不变），把每 4 tick 的尖峰摊到 4 个 tick。

**数值语义**：仍每 4 tick 结算一次；每块 `rate` 取整；幕墙小数累积；缓冲容量、推送预算、相邻输出规则都不变 → 玩法数字不变。
**成本（1024 幕墙，每 4 tick，按 §2.1 逐项消去）**：ticker 4N→0；`getBlockEntity` 4N→≈N（一趟遍历，若做 P2 可再降）；能力调用 6N→边界面（平面阵列约 O(√N)）；发包 N→个位数；`setChanged` N→1（还要节流）；`sunFactor`/天气 N→1。剩下主要成本 = 单趟 N 遍历（TTL 判断 + 算术）+ 摊销采样 + 边界推送。**预计降 50%~70%（需实测；加 1024 幕墙基准用例）。**
**优点**：完全去掉逐 tick ticker；语义与数字不变 → 241 条测试基本复用；改动集中。
**缺点/风险**：原点单次 O(N) 遍历仍有尖峰（可切片）；所有"阵列/原点变化"路径都要重排调度（放置、破坏、Axiom 直写、镜像/旋转、区块加载、区块卸载、Sable 子世界）；客户端原点未加载的回退逻辑；到期任务与现有 `subArray` 自愈心跳要统一节奏。

### P2 P1 + 静态因子求和 + 成员慢采样调度（结算 O(1)）

- 每成员缓存"静态因子"`F_i = base × skyLight × occlusion × mount × biome × altitude`（幕墙的阵列级 skyRatio 由原点算/存）；`rate` 的逐块取整仍在结算时做。
- `F_i` 只在三类时机重算：① 邻居/直写事件失效；② 原有 TTL 到期（天空光 20、遮挡 20、群系 100、Sable 100/20）；③ 阵列/原点变化。重算用**到期调度**（`scheduleTick` 或原点错峰循环）而不是每块每 4 tick；`F_i` 变了就 `ΣF += ΔF`（同线程 O(1)）。
- 原点每 4 tick：`totalExact = ΣF × sunFactor(now) × weather(now)`（幕墙再乘 skyRatio）→ 逐块取整/小数累积；写池 1 次；推送只走**边界已缓存 sink**；同步 1 次。
- **成本**：结算从 O(N)/4 tick 降到 **O(1)**；N 相关只剩：慢采样摊销（N/20 左右，可调度错峰到每 tick 只有 N/20 的小工作）+ 边界推送。预计比 P1 再降一段（需实测）。
- **优点**：与大阵列块数的耦合最小；结算、发包、标脏都 O(1)；每 tick 常驻工作仅限"到期的那一小撮"。
- **缺点/风险**：要把"采样缓存 + 失效 + 数值取整"逐位对齐旧实现（sun/天气提到阵列级；幕墙 skyRatio、Sable 投影、双玻基底、天气档）；改动大、回归面广；成员慢采样仍然有世界查询（只能降频/错峰，不可能完全消失）。
- 可选项（需你拍板是否允许改游戏性）：把天空光/遮挡 TTL 20 → 100 tick，再省 5× 采样；屋顶变化后发电量最多晚 5 秒才更新。

### P3 惰性结算（按需）+ 到期推送

- 取消 4 tick 结算：`getEnergyStored`/`extractEnergy`/推送/保存/同步时 `accrue(elapsedTicks)`：`gain = rate × elapsed`；`sunFactor` 用解析积分（`∫sin` 可闭式）；天气取当前值（跨天气切换有误差）；缓冲 clamp 在查询时（与"每周期 clamp"在"最终池量"上等价，因为超额部分本来就被丢弃）。
- 推送仍需到期任务（相邻被动储能不会主动来抽）；或改成"拉取模型"（线缆已经支持拉取；但相邻电瓶/蓄能器/电池不主动拉 → 要改它们的行为 = 玩法/兼容变化）。
- **优点**：闲置大阵列成本 ≈ 0；无周期性写池/标脏；最适合超大阵列、挂机存档。
- **缺点**：跨落日/天气的积分精度与"同一 tick 全员同一天气"语义要显式处理；能力可能被其它模组在任意时机调用 → 必须处理线程/存档一致性；capability 语义变化影响兼容；测试复杂、bug 面大。**不建议作为第一步。**

### P4 只降低结算频率（4 → 20 tick）+ 缓冲 ×5

- 成本 ÷5，但每周期推送量 ×5（对方接收上限/瞬时吞吐变了）、缓冲容量改 5×（池子大小变了）→ **数值/玩法改变**。不推荐，除非你明确要改数值。（而且仍是 ticker 触发，治标不治本。）

### 对比总表

| 方案 | 每 4 tick 与 N 相关的常驻工作 | 每 tick 常驻入口 | 发包 | 尖峰 | 数值一致性 | 改动/风险 | 结论 |
|---|---|---|---|---|---|---|---|
| **P0 现状** | 4N ticker + N 计算 + 4N 查找 + 6N 能力 + N 包 + N 标脏 + 原点 2N 遍历 | 每块 ticker × N | 白天约 N/4 tick | 批量放置时每 4 tick 集中 | 基线 | — | — |
| **P1 原点到期调度** | 1 次到期任务：N 遍历（可切片）+ 边界推送 + 原点同步；ticker/发包/标脏/查找大幅下降 | **0**（无 ticker） | 个位数 | 单次 O(N)，可错峰 | **完全一致** | 中 | ✔ 推荐先做 |
| **P2 P1+静态因子** | 结算 O(1) + 摊销采样 N/20 + 边界推送 | **0** | 个位数 | 小且错峰 | 一致（需严格对齐取整/采样时机） | 大 | 进阶段 |
| **P3 惰性** | 结算 O(1)（只在查询时）+ 到期推送 | **0** | 极低 | 取决于查询 | 跨天气有近似 | 很大 | 视需要 |
| **P4 20 tick 频率** | 上述 ÷5，但周期行为改变 | 0（若同时去 ticker） | ÷5 | ÷5 | **会变**（缓冲/瞬时吞吐） | 中（但改玩法） | 不推荐 |

### 同步/发包单独看（可与 P1 独立做）

| 方案 | 现状 → 目标 | 代价 |
|---|---|---|
| S-a 阈值提高 + 每成员冷却（≥20 tick） | N 包/4 tick → N 包/20 tick（÷5） | 最小改动；goggle 刷新慢一点 |
| **S-b 只同步原点 + 成员存 originPos，客户端 goggle 读原点 BE** | N → ≈1 | 需处理原点客户端未加载的回退；成员需一次同步 originPos |
| S-c 只对"附近有玩家"的成员发包 | 取决于视距 | 复杂，不推荐 |

## 4. 其它 tick 点优化

### 4.1 电瓶组（Accumulator / BladeBatteryFrame）

现状（每 tick）：每个成员先过一遍红石（20 tick 才真读）→ `bank()`（已缓存）→ 非首块 return；首块：`arrayRedstoneSignal(bank)`（O(N) 遍历）→ `bankEnergy()`（再 O(N)）→ 对每成员 `pushFromOwnFaces`（6 面 `getBlockState` + `getCapability` + 模拟/真传，**无缓存**）= 每 tick 约 6N 能力查询 + 若干 N 遍历。

| 方案 | 内容 | 成本变化 | 优缺点 |
|---|---|---|---|
| E1 只让首块 tick（成员用调度不 tick） | 成员无 ticker；首块用 `scheduleTick` 每 tick / 或沿用 ticker 但 `if (!isFirst) return` 放到最前 | 每 tick 成员 N → 1 | 需保证首块变化/拆分时的调度与失效；首块每 tick 仍是"每 tick 结算"（这是 FE/t 流量的本质） |
| E2 缓存 sink 能力（TTL 100–200 tick + `neighborChanged` 失效），并跳过 `canReceive=false`/同类/线缆 | 与光伏 `cachedSink` 同法 | 6N capability/tick → 仅到期或事件时才查；稳态 6N 次纯比较 | 小改动、收益大；注意反向：能量接口被换（Mod 卸载）靠 TTL 兜底 |
| E3 增量聚合（bank 能量/红石和增量维护，而不是每 tick 遍历） | 成员能量变化时通知首块做差量 | O(N)/tick → O(1) | 需保证所有改能量的路径都通知；复杂度中等 |
| E4 分批输出（K tick 推一次，预算 ×K） | 4 tick 一推 | ÷K | **改变瞬时吞吐/接收上限敏感 → 不推荐**；且仍是 ticker |
| E5 改拉取模型 | 相邻设备/线缆主动来抽 | 去掉推送 | **玩法/兼容改动**（线缆已能拉；附近电瓶/储能器/电池不拉） → 不推荐单方面改 |

建议顺序：E2 → E1 → E3。E1/E2 之后稳态每 tick 只剩"首块 O(1) 结算 + 缓存命中"。

### 4.2 模块化电机（0.6.3 新增）

现状：`ModularMotorBlockEntity#tick` 每 tick（Create 的 kinetic SWBE ticker 本来每 tick 调 `tick()`，这部分不能/不必去掉）：
- `tickPower()` → `chainSegments()`：两向 BFS，最坏 ~42 次 `getBlockEntity`/次；
- 每段 `absorbHeldEnergy()` → 又一次 `chainSegments()`（即使各段电量都是 0 也走）；
- 非控制器 `syncFromController()` 每 tick 逐字段比较（5 项）；
- `syncEnergyToClient()` 每 tick 一次比较（10 tick 节流，非控制器不调）；
- `updateConnectivity`/`endsDirty`/`localSignal` 是"一次性标志"，tick 里只消费一次（合规，但可以挪到事件里）。

| 方案 | 内容 | 成本变化 | 备注 |
|---|---|---|---|
| M1 缓存链成员表 | 控制器缓存 `chainSegments` 结果（位置表或版本号），在 `setController`/`notifyMultiUpdated`/`resetConnectivity`/方块放置破坏旋转/升级变化/区块加载时失效 | 每 tick (N+1) 次 BFS（~900 次查找 @N=21）→ O(1) | **不做 BE 引用缓存**，防区块卸载泄漏 → 存位置 + 失效事件；或"缓存 + `ChunkEvent.Unload` 清理"需评估复杂度 |
| M2 缓存耗电系数 | 控制器缓存各段 (fePerRpm, minFePerTick) 列表/Σ，升级/链变化时重算 | 每 tick 只做 Σ 计算，不再碰 BE | 与 M1 一起 |
| M3 `syncFromController` 改推送 | 设置/转速/信号变化时由控制器广播到各段（现有 `forEachChain` 已有此能力），只保留"新成串/加载/重置"时同步一次；去掉每 tick 比较 | N×5 次比较/tick → 0 | 注意 `currentSpeed` 变化时点；`sendData` 节流 |
| M4 `absorbHeldEnergy` 条件化 | 各段 `energy == 0` 时直接返回（用标志/只在放置、拆分、物品读取回调里挂"待吸收"）；控制器只在有"待吸收"时遍历 | 每段每 tick 的 BFS → 0 | 需要覆盖所有"把电写入段"的路径 |
| M5 耗电惰性结算 | 每 tick 不扣电：记录 `lastSettle` + 速率；用 `scheduleTick` 在"电量耗尽时刻"排到期；设置/收到电/查询时先结算 | 每 tick tickPower → 到期才执行 | 数值语义：结算时刻从"每 tick"变"按需 + 到期"，需证明等价（Creat 动能网络要求转速在耗尽当 tick 变化 → 到期 tick 正好可做）；风险中等，可后做 |

建议：M1+M2+M3+M4 先做（都是事件失效/缓存，语义不变，tick 里只剩少量字段运算）；M5 视需要。

### 4.3 其它

- `LevelTickEvent.Post` 三个监听器可合并为一个（每 level 每 tick 3 次 map 查找 → 1 次；可忽略，顺手）。
- `FanHatItem#tickWorn`：每 tick 进入、20 tick 才工作（原版 `inventoryTick` 是每 tick 的，无法避免进入；内部成本只有取模 + 判断）。可保留。
- `subArray` 心跳：建议 `oversized` 时不做心跳（停发阵列无需每块各自 BFS）。
- `mixin`（Axiom）/线网 TTL/Sable 帧缓存：已合规，无需动。
- 客户端音效/屏幕：保留（不影响服务端 TPS）。

## 5. 建议路线（分阶段，每阶段独立可验收）

1. **Phase 0（低成本补丁，先在现架构上缓解；不改数值）**：推送跳过面板邻居/无接收面；同步阈值提高或每成员冷却（S-a，或直接上 S-b）；`master()` 结果局部缓存；池电量 `setChanged` 节流；`oversized` 心跳关闭。（仍保留现有 ticker，只作过渡——**不以它作为终点**。）
2. **Phase 1（P1）**：`SolarPanelBlock#getTicker` → null；原点 `scheduleTick` 4 tick + 到期结算/边界推送/原点同步；阵列变化重排路径覆盖；**数值逐位对照**。
3. **Phase 2（P2）**：静态因子求和 + 成员慢采样调度（+ 可选 TTL 放宽，需你同意改游戏性）。
4. **Phase 3（视需要）**：P3 惰性结算；§4.1 电瓶组 E1–E3；§4.2 电机 M1–M4（M5 可选）。
5. 每阶段：`runGameTestServer` 241 条全过 + 新增用例、`runServer` 启动检查、jar 哈希记录。

## 6. 验收 / 测试计划（新增）

- **无 ticker 断言**：`SolarPanelBlock.getTicker(...) == null`；`AccumulatorBlock`/`BladeBatteryFrameBlock` 同（若做 E1）。
- **调度语义**：`scheduleTick` 到期后能重排；4 tick 结算一次；区块卸载/重载后能自动恢复；原点被拆/换时新原点接管；Axiom 直写（mixin 补登记）后重排；阵列合并/拆分/超限时行为。
- **数值逐位对照**：同一组阵列（含幕墙小数累积、天气/夜间/遮挡切换）在旧实现与新实现下池电量/率/状态一致（可先保存旧实现的快照数据来对照）。
- **性能**：把 `PanelPerfTest` 扩成 128 无缝 + **1024 幕墙**两档；记录均值/最差子窗口；对比本次基线（0.651 µs/块/tick）。
- **发包**：加测试用计数器（如 `sendBlockUpdated` 计数），断言大阵列稳态下每周期发包 ≤ 常数（而不是 N）；真实客户端环境另测。
- **不泄漏**：不缓存跨区块的 BE 引用（或用事件清理）；静态容器沿用 WeakHashMap 约定；`runServer` 启停无残留。

## 7. 待你确认

1. 先做 P1（推荐）还是直接 P2（更大改动、结算 O(1)）？Phase 0 的补丁要不要先并进去？
2. 电瓶组 §4.1、电机 §4.2 是否同批做？还是先只做光伏板？
3. 是否允许改游戏性参数（天空光/遮挡采样 20 → 100 tick）？默认**不改**。
4. 版本：并入当前 `snapshot-0.6.3`，还是新开版本？按你之前的规则由你定。

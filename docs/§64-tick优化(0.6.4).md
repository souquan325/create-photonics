# §64 tick 优化：去 ticker / 到期队列 / 缓存（0.6.4）

> 2026-12-17。用户决定："先做 P1。电瓶与电机同步做。天空采样可降低频率改为 200 tick。开 0.6.4"。
> 方案见同目录 `tick检测与大阵列光伏优化-方案.md`（P1 + §4.1 电瓶 + §4.2 电机 + §3 天空采样可选项）。
> 0.6.3 目录保持不动；本版独立目录 `snapshot-0.6.4`，`gradle.properties` `mod_version=0.6.4`。

## 1. 光伏板：P1（去掉 block entity ticker，原点到期队列驱动）

### 1.1 不再有 ticker

- `SolarPanelBlock.getTicker(...)` **删除**（不再有服务端/客户端 ticker）；
  `SolarPanelBlockEntity.serverTick(...)` 删除（连带 `tickCounter` 字段）。
- 新增 `SolarPanelBlockEntity.onArrayDue(ServerLevel, long)`：**只有阵列原点**会被排期；
  到期时执行 `runArrayCycle(level)`，完成后给自己排下一次（`UPDATE_INTERVAL = 4` tick）。
  拆分/合流/加载导致"真实原点 ≠ 自己"时，把到期任务转交给 `subArray().master()`。

### 1.2 到期队列（不是 ticker、也不是每 tick 轮询）

- `SolarPanelBlock` 新增：
  - `ARRAY_DUE`：`WeakHashMap<Level, Map<BlockPos, Long>>`（位置 → 当前到期 tick）
  - `ARRAY_DUE_QUEUE`：`WeakHashMap<Level, PriorityQueue<ArrayDue>>`（按 due 排序；同 pos 重复项用 ARRAY_DUE 校验失效）
  - `scheduleArrayTick(level, masterPos, delay)`：只在"已有更早/相同到期项"之外才入队（去重）；
  - `runDueArrayTicks(level, now)`：**空队列 / 未到期时只做一次 peek（O(1)）**；到期才逐个调 `onArrayDue`。
- 消费点在既有 `SolarPanelBlock.onLevelTick(LevelTickEvent.Post)` 里（先合并 PENDING 刷新，再跑到期队列）。
  `ServerStoppedEvent` → `clearPending()` 同时清空 ARRAY_DUE / ARRAY_DUE_QUEUE。
- 排期触发点（事件/加载/结算后，**没有任何每 tick 检测**）：
  - `SolarPanelBlock.applyMask(...)` 末尾（放置/破坏/邻居变化/Axiom 直写都会走 PENDING flush → applyMask）——
    正常阵列排原点；`oversized` 时每个成员各自排（与旧的每块各自 tick 语义一致，成员不再共享/聚合）；
  - `SolarPanelBlockEntity.recomputeSubArray(...)` 末尾（心跳/`subArray()` 重算发现新成员时兜底排期）；
  - `setLevel(Level)`（区块加载/放置）：强制 `invalidateArray()` + `markDirty`（→ flush → applyMask → 排期）——
    重新接管到期队列；因为队列只存在内存，掉档重建走这条路径；
  - `onArrayDue` 末尾无条件再排一次（4 tick 后）。

### 1.3 原点一趟结算（`runArrayCycle`）

语义保持与旧 `serverTick` 一致（4 tick 周期、逐块 `Math.round(exactRate)`、幕墙小数累积、推面预算、
缓冲容量、聚合状态规则）：

1. 流量窗口（`FLOW_WINDOW × 4 = 20 tick`）。
2. **幕墙**阵列级天空占比：只在原点算，`SKY_RATIO_TICKS` 由 20 → **200**（用户同意）。
3. 一趟遍历 `sub.members()`（`isLoaded` 守卫与旧版相同）：对每个成员
   - `other.adoptSubArray(sub, now)`：成员不再自己 BFS/心跳，阵列归属直接由原点推；
   - `other.syncOcclusion = syncOcclusion`（幕墙）；`other.refreshRate(level)`（采样按各自 TTL 缓存）；
   - 累加 `total / totalExact`、聚合状态标志、`gain`（非幕墙按 `rate × 4`，幕墙按 `exactRate × 4` 累加到
     原点 `energyFraction`，取整后余数留存）；
   - 写形状/身份字段（`syncArraySize/W/D、syncPoolCap、syncIsMaster、originPos`）。
4. **池只由原点写一次**：`energy = min(cap, energy + gain)`，只在变化时 `setChanged()`（旧版是每块各写一次 → N 次 `setChanged`）。
5. 聚合字段广播：沿用旧阈值（`agg/total/totalExact≥0.1/size/幕墙occlusion≥0.05/poolSyncStep`）；dirty 时写成员字段并置 `aggregateDirty`。
6. 同步（见 1.4）；7. 推送（见 1.5）。

### 1.4 同步收敛：原点发数据、成员只发形状/原点

- `writeSync` 新增 `Origin`（`originPos.asLong()`）；`loadAdditional` 读回；**旧档无该键 → null → 客户端回退到本块字段**。
- 客户端 `addToGoggleTooltip`：本块 `!syncIsMaster` 且 `originPos` 存在时，按坐标取**原点 BE** 的同步字段
  （`syncArraySize/TotalRate/TotalRateExact/AggStatus/PoolEnergy/PoolCap/ArrayW/D/SkyRatio`）来显示；
  原点客户端未加载/异常时才用本块字段回退。
- 原点 `syncIfNeeded`：新增 `SYNC_MIN_TICKS = 10` 的最小发包间隔（goggle 数字 ≤2 次/秒更新）；
  `metaChanged` 增加 `originPos != lastSyncedOrigin`。
- 成员改为 `syncMemberIfNeeded`：只有 `origin/ArraySize/ArrayW/ArrayD` 变化才发包（白天不再每个成员每 4 tick 发一次包）。
  `aggregateDirty` 在成员侧清除（显示数据已走原点）。
- 旧版大阵列白天每 4 tick 约 N 个 `sendBlockUpdated` 的隐性成本在代码层被消掉（GameTestServer 无玩家追踪，**包量需实机确认**）。

### 1.5 推送收敛 + 内部面跳过

- `pushToAdjacent(Level, pool)` 改成成员方法但电量/`movedInWindow` 都走原点池（不再每块 `master()` 查原点）；
- `cachedSink` **相邻是 `SolarPanelBlock` 时直接返回 null**（旧版每个内部面每周期都做一次恒为 0 的模拟调用）；
  缓存时也检查 `canReceive()`，不能收电的方块不再每周期模拟；
- 原点统一循环成员调用 `pushToAdjacent`（仍是每成员 6 面、预算 `adjacentBudget()` 不变）。

### 1.6 其它

- `SolarPanelBlockEntity.setLevel` 覆盖：服务端 `originPos=null、invalidateArray()、markDirty()`。
- `oversized` 阵列：不再共享/聚合（每成员自己到期一次：`markOversized()` + 写自己的字段 + `syncIfNeeded`），
  不会出现 N 个成员各遍历一遍 O(N²) 的旧开销。
- 天空光 `SKY_SAMPLE_TICKS` 20 → **200**；幕墙天空占比 `SKY_RATIO_TICKS` 20 → **200**；
  遮挡 `OCCLUSION_SAMPLE_TICKS` 仍是 20（用户只同意改天空采样；近处遮挡本来就有 `neighborChanged` 立即失效）。
- Axiom mixin 路径不变（`onExternalPanelWrite/Removal` → `markDirty` → flush → applyMask → 排期/直接由到期队列接管）。

## 2. 电瓶组（Accumulator / BladeBatteryFrame）同步优化

保持"每次 tick 输出 FE/t"的语义（这是流量本身），但去掉每 tick 的重复世界/能力查询：

| 改动 | 效果 |
|---|---|
| 每面相邻储能能力缓存（TTL 200 tick + `neighborChanged` → `invalidateBank()` 作废，缓存 null/不能收电的结果） | 6N 次 `getBlockState+getCapability`/tick → 稳态 6N 次纯缓存比对；只有 TTL 到期或邻居变化才查 |
| `serverTick` 最前面就判断"是否首块"：**非首块直接 return**（不再读红石、不再查 `bank` 之外的任何东西） | 之前每块每 tick 都做红石回读判断；现在只有首块进入编排 |
| 红石：首块统一刷新**所有成员**（dirty 当 tick + 每 20 tick；成员自身 `neighborChanged` 仍会刷新自己） | 每成员 20 tick 回读 → 由首块一次循环完成；非首块彻底不碰红石 |
| 首块一趟解析成员 BE 列表（`bank()` 位置 → BE 引用，只解析一次） | 每 tick 由 2N 次 `getBlockEntity`（`arrayRedstoneSignal` + `bankEnergy` + 逐成员 `beAt`）降到 N 次；成员能量/最高红石/推送复用同一列表 |

`CachedSink` 里也跳过线缆与同类方块（与旧行为一致），并跳过 `canReceive=false` 的方块。

## 3. 模块化电机同步优化（缓存 + 事件失效）

Create 的 kinetic ticker（`IBE.getTicker` 默认给 `SmartBlockEntity`）本身保留；我们的额外工作收敛：

| 改动 | 效果 |
|---|---|
| 控制器缓存"各段耗电系数" `chainFeRates[] / chainMins[]` 与 `cachedPoolCapacity`；`ensureChainCache()` 只在缓存 null 时 BFS 一次 | `tickPower` 的每 tick `chainSegments()`（每段最多 ~42 次 `getBlockEntity`）→ 每 tick 只做 ≤21 项算术 |
| 缓存失效点：`setController` / `removeController` / `resetConnectivity` / `notifyMultiUpdated` / `updateConnectivity`（formMulti 后）/ `onUpgradesChanged` / `read` / `prepareRemoval`；方块 `neighborChanged` 的 `source` 是 `ModularMotorBlock` 时 → `invalidateControllerChainCache()` | 拓扑/升级变化后重建一次，平时 O(1) |
| `absorbHeldEnergy()`（控制器每 tick 遍历全串找带电段）→ **删除**；换成非控制器段自己 `energy>0` 时 `pushHeldEnergyToController()`（O(1)、平时零） | 每段每 tick 的 `chainSegments()` 消失；只在自己带电量（掉落物读回/拆串分摊）时动 |
| `syncFromController()` 每 tick 比较 → 改为：控制器 `chainFieldsDirty` 时 `pushControllerFields()`（BFS 一次）；非控制器只在自己的 `needsControllerSync` 时抄一次（`setController`/`notifyMultiUpdated`/`resetConnectivity`/`read` 置位） | 每 tick 的 5 字段比较 + 潜在 `getControllerBE` 查找消失 |
| `poolCapacity()` 走同一缓存（非控制器直接问控制器） | 观测/接收/掉落路径的 `chainSegments()` 消失 |

数值语义不变：21 段上限、整串总耗电=Σ 各段 `costFor`、池容量=Σ 各段缓冲、电量分摊/扣除时序（段→控制器 1 tick 内并池）均与旧版一致；
`ModularMotorTest` 12 条全过。

## 4. 验证

| 项 | 结果 |
|---|---|
| `runGameTestServer`（0.6.3 全量 241 条基线在 0.6.4 上） | **全部通过**（逐步：只改光伏 241 通过 → 加电瓶/电机仍 241 → 加新用例 **All 243 required tests passed**） |
| 新增用例 `PanelScheduleTest` | `solarPanelHasNoTicker`（基础板/幕墙 `getTicker` 均 null）；`generationContinuesAfterMasterRemoved`（拆原点后幸存者成为新原点继续发电） |
| Axiom 兼容用例（`AxiomCompatTest`） | 仍通过（直写路径 → markDirty → applyMask → 排期） |
| 光伏性能基准（128 块无缝，`PanelPerfTest`，同一日志内对照减去） | **0.6.3：0.651 µs/块/tick（最差子窗口 125.0 µs）** → **0.6.4：0.293 / 0.398 µs/块/tick（两次运行；最差 7.6 / 42.3 µs）**；且"发包"成本在 GameTestServer 里测不到（无玩家追踪），实际收益应更大 |
| `runServer` 启动 | `Create: Photonics 0.6.4`，`Done (0.437s)!` |
| `build` → jar | `create_photonics-0.6.4.jar` **1,382,062 B**，SHA256 `2BC7D8CB0318F214913A1CE268CCB8D0803B5DF365221F203AD55EE144A451DC`（后被 §6 的输入上限追加修复覆盖 → 以 §6 的哈希为准） |
| 备份 | `backups/0.6.4-final/` 同哈希 |

## 5. 已知取舍 / 待实机确认

1. **跨区块阵列**：原点区块未加载时，到期项会被丢弃（不加载区块）；该阵列暂停发电，直到原点区块加载后经
   `setLevel → markDirty → flush → applyMask → 排期` 重新接管。旧的每块各自 tick 在"原点区块未加载、成员区块加载"时
   能各自发电（但写池时也会查原点 BE）。这是 P1 明确的取舍；正常游玩（原点与成员距离 ≤ 阵列尺寸）不易触发。
2. **客户端 goggle 在成员上**依赖"原点 BE 在客户端已加载"。极限跨区块且原点客户端未加载时回退到成员最后一次
   形状同步时的旧字段（可能显示旧数字）；`originPos/形状` 变化会同步，正常不会长期错。
3. **天空采样 200 tick**：远处/高处屋顶变化后，天空光/幕墙天空占比最多晚 200 tick（10 s）才反映；
   近处（本块邻格）遮挡仍由 `neighborChanged` 立即失效，遮挡采样仍是 20 tick。双玻基底缓存仍是邻居事件失效。
4. **包量/CPU 在真实多人环境**（有玩家追踪、goggle 打开、Axiom 批量）需实机确认；建议打开 F3 或看 goggle 更新频率。
5. 电瓶组/电机的"每 tick 输出/耗电"语义仍是每 tick（`FE/t` 的流量本质）；本次优化的是其每 tick 的检测/查询/遍历部分。
6. 被移除的旧行为：光伏 `getTicker` 不再存在；若有外部代码/兼容层引用 `SolarPanelBlockEntity.serverTick` 需改（本模组内已全改）。

## 6. 追加修复（2026-12-17 晚）：串联"输入上限太低、供不上电"

**用户反馈**：模块化电机能量输入上限太低，多串联几台就供不上电。

**根因**：`ModularMotorBlockEntity` 的 `energyStorage.receiveEnergy` 把**接收量**用
`ctrl.inflowCap()` 截断，而 `inflowCap()` 只按**控制器这一台**的速率算（基础 480 / 动力 960 FE/t，满速耗电 × 2）。
可整串耗电是 Σ 各段：3 台基础满速就要 720 FE/t > 480 → 从任意一段注电都只能进 480 → 必然供不上。
而且与 YKK / 小电机的语义不一致：它们的 `inflowCap` 只用于自由模式的"**被提供**功率"统计，
**不限制接收**（接收只受缓冲剩余空间限制）。

**修复**（`ModularMotorBlockEntity`）：

1. `receiveEnergy`：接收量 = `min(maxReceive, 缓冲剩余空间)`（不再被 inflowCap 截断）；
   `inflowThisTick = min(inflowThisTick + maxReceive, ctrl.inflowCap())` 只统计"被提供"的功率（照 YKK 的注释/写法）。
2. `inflowCap()` 改为**整串**口径：`2 × MAX_SPEED × Σ 各段 fePerRpmTick`，复用 0.6.4 的整串系数缓存
   （升级变化/拓扑变化时同一套失效点重建）。数值：1 台基础 480（不变）；3 台基础 **1440**；21 台基础 **10080**。
3. 自由模式 `speedForInflow` 改为按整串总耗电反解：`总耗电(rpm) = Σ max(min_i, ceil(rpm × rate_i))`，
   二分 1..256 取"总耗电 ≤ 输入"的最大 rpm（修掉混编基础+动力时用控制器单台速率反推导致的转速/耗电不一致）。

**验证**：

| 项 | 结果 |
|---|---|
| `runGameTestServer` | **`All 244 required tests passed`**（新增 `seriesInflowAcceptsWholeChainSupply`：3 台基础串联 `inflowCap()==1440`、从串尾一次注 2000 FE 全部接受、池 = 2000） |
| `build` → jar | `create_photonics-0.6.4.jar` **1,382,313 B**，SHA256 `D399C840143FDA2120C45BDB604DF13635DD9AA5EC5F2742403603ADF9BF2810`（§4 表里旧的 `2BC7…` 版本已被本次覆盖，作废） |
| 备份 | `backups/0.6.4-final/` 已刷新为同一哈希 |

## 7. 追加（2026-12-20）：风扇帽 `onUnequipped` 早退

- 采样复核：帽子在物品栏里但**没戴**时，`FanHatItem.inventoryTick` 每 tick 走到"没戴 → onUnequipped"，
  每次做 2×`removeEffect` + 1 次 `FanHatState.of`（读冷气）。量级可忽略（用户测得整个采样窗口 140 µs）。
- 改动：`FanHatItem.onUnequipped` 顶部加一行早退：
  `if (st.coldTicks() == 0 && !player.hasEffect(ModEffects.COOL) && !player.hasEffect(ModEffects.CHILL)) return;`
  - 命中后不再调用 `removeEffect` / 不再读改状态（物品栏里的帽子每 tick 的常态路径）；
  - 有冷气进度或任一效果时行为不变（先撤两个效果，再清 `coldTicks`）；带电池的 `energy/hasBattery` 保留；
  - 放在 `onUnequipped` 里，`inventoryTick`（摘头盔）与 `CuriosCompat.onUnequip`（摘头饰栏）两个调用点一起受益。
- 新增用例 `FanHatTest.unequippedEarlyOutStillCleansAndIsIdempotent`：有冷气+效果时清干净且保留电量；
  重复调用幂等；无状态帽子+残留 COOL 效果时早退不能跳过清除。`All 245 required tests passed`。

## 8. 小改（2026-12-20）：夜晚跳过采样

- 用户选"小改"：`SolarPanelBlockEntity.refreshRate` 把太阳高度判断提到最前面（`sunFactor(dayTime)` 是纯 `gameTime` 计算，不查世界）；
  `sun <= 0` → 直接 `NIGHT / rate 0`，**跳过** Sable 投影、遮挡、天空光、天气、群系、海拔、双玻基底全部采样。
- 幕墙阵列级 `skyRatio` 也只在白天采（夜里不采，下一个白天周期补采；`SKY_RATIO_TICKS=200` 不变）。
- **已确认的副作用**：夜里被完整方块挡死的板子现在显示 `NIGHT`（原来遮挡判断在前 → `BLOCKED`）；白天仍 `BLOCKED`。
- 夜晚成本变成：每 4 tick 原点一趟遍历 N 成员（`adoptSubArray` + 一次 `sin` + 写字段 + 推空短路 + 同步节流无变化不发包），
  不再有遮挡每 20 tick 重采、天空光/天气/群系/海拔/幕墙天空占比；每 tick 仍只有 `LevelTickEvent.Post` 的一次 O(1) 队列检查。
- 新增用例 `PanelScheduleTest.nightSkipsOcclusionSamplingAndShowsNight`（午夜 + 正上方石头 → NIGHT/rate 0；切回正午 → BLOCKED）。
  `All 246 required tests passed`。

## 9. 打包（2026-12-20，用户确认"打包到0.6.4"）

| 项 | 结果 |
|---|---|
| `runGameTestServer` | **`All 246 required tests passed`**（含 §7 FanHat 早退、§8 夜晚小改的新用例） |
| `build` → jar | `create_photonics-0.6.4.jar` **1,382,410 B**，SHA256 `24E90B72DC69B077A6B5F336F2D16A163AC9B36FE5665ED7E9055BE160EED132` |
| 备份 | `backups/0.6.4-final/` 同哈希（此前 `63DC…` 的 0.6.4 包不含 §7/§8，已被本次覆盖） |

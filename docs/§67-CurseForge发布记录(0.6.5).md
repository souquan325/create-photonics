# §67 0.6.5：CurseForge 发布记录 + 项目介绍更新

> 2026-12-22 用户要求："將0.6.5发布在CF上，并修改mod 内容介绍，About下 的Event-driven整段删除，补充：新增了新的电机"模块化电机"，其他内容你自己补充。"
> 通过 Edge（独立配置目录 `.tmp-edge-profile`，CDP 9222）+ playwright-core 操作 CurseForge 作者后台；登录态沿用 0.6.1 时保存的会话（WeChat SSO 凭据不经过自动化）。

## 67.1 项目

| 项 | 内容 |
|---|---|
| 项目 | Create: Photonics（项目 ID **1874745**，slug `create-photonics`） |
| 页面 | https://www.curseforge.com/minecraft/mc-mods/create-photonics |
| 作者后台 Files | https://authors.curseforge.com/#/projects/1874745/files |
| 账户 | `sou_quan` |

## 67.2 文件 0.6.5

| 项 | 内容 |
|---|---|
| 上传文件 | `snapshot-0.6.5/build/libs/create_photonics-0.6.5.jar`，**1,389,304 B**，SHA256 `9E13B33145BBEB7A816C9F93A7B141ABDBB63C4D368ED8E7C30D232C04C7F584` |
| Display name | `0.6.5` |
| Release Type | Release（`R`） |
| Environment | Client、Server（沿用 0.6.1 的值） |
| Modloader / Java / MC | NeoForge / Java 21 / 1.21.1 |
| Release Options | **Publish this file automatically once approved**（选中的单选项） |
| Changelog | 英文 0.6.5（含 0.6.2–0.6.5 自 0.6.1 之后的全部变更），来自 `.tmp-browser/curseforge-changelog-0.6.5.md`，经编辑器 Markdown 模式写入后切回 WYSIWYG 显示为项目符号列表 |
| Related Projects | Create（Required Dependency，沿用项目默认关系） |
| 提交结果 | "File uploaded successfully"；Files 列表出现 0.6.5；提交后状态依次为 **Scanning For Malware** → **Under Review** → **Approved**（2026-12-22 01:46 提交，01:50 左右 Approved，自动发布） |

## 67.3 项目介绍（Description）修改

来源：`.tmp-browser/curseforge-description-0.6.5.md`（旧版存为 `.tmp-browser/curseforge-description-0.6.1.md`，HTML 版 `.tmp-browser/curseforge-description-0.6.5.html`）。

| 改动 | 内容 |
|---|---|
| 版本行 | `Build 0.6.1` → **`Build 0.6.5`**；安装 jar 名 `create_photonics-0.6.1.jar` → `create_photonics-0.6.5.jar` |
| About 删除 | **删除 `- **Event-driven, never a per-tick scan**: ...` 整段**；同时去掉 "built around two principles" 的列表前导语（`Every number is verifiable` 保留为普通段落） |
| About 补充 | 首段末尾加 **"… including the new chainable **Modular Motor**."** |
| §4 Transmission & Rotation | 新增 **Modular Motor** 行（单格、六向、同轴串联最多 21 台；基础 6,144 SU @256 RPM（24 SU/RPM）；动力模块 +2,048 SU → 8,192 SU；耗电 0.703125 FE/RPM·t（下限 3 → 180 FE/t）；动力后 0.9375 FE/RPM·t（下限 4 → 240 FE/t）；缓冲 5,000 + 1,000,000×容量级）+ **Power / Capacity Upgrade Module** 行 + "Modular Motor rules"（2 个升级槽、整串一池、任意段注电、输入只受缓冲余量限制、红石取整串最强、掉落保留模块/容量升级保留电量）+ "Crafting the Modular Motor"（动力锯切黄铜块 → 黄铜框架 + 45 黄铜粒；序列装配：黄铜框架 → 铜线×6 → 煤炭块 → 传动杆 → 铁栅栏×2；动力升级模块 3×3 四向铜线 + 铁板；容量升级模块 3×3 四角超薄电池叠片 + 三干海带 + 铜粒 + 蓝色染料） |
| §4 末尾（原有两条） | 改为适用于全部电机：面板打开方式（模块化电机空手右键 / YKK 小电机戴眼镜右键）；红石方向修正为 **0 = 满速、15 = 停转（反比）**，模块化电机取整串最强信号（原文写的 0 = 停转 / 15 = 满速 与实现相反，已修） |
| §6 Probes & Materials | 新增 **Brass Frame**（动力锯切黄铜块 1+45 黄铜粒；六向可放置、中空、竖放可从中间掉下去；模块化电机起点）与 **Incomplete Modular Motor**（序列装配过渡物品，外观 = 黄铜框架） |
| Highlights | 保留 0.6.0 / 0.6.1，补 **0.6.2 / 0.6.3 / 0.6.4 / 0.6.5**（0.6.2 服务端兼容；0.6.3 模块化电机 + Axiom/轻松建筑；0.6.4 性能优化与数值调整；0.6.5 配方 + 黄铜框架 + 过渡物品） |

保存与核对：
- 编辑器切换到 **Markdown** 模式写入新描述，点 Save → 页面提示 **"Changes saved successfully"**；
- 重新加载后切回 WYSIWYG：文本 12,270 字符、8 个表格、8 个 H2；`Event-driven` / `event-driven` 已不存在，`Build 0.6.5`、`Modular Motor`、`Brass Frame` 存在；About 首段为 "… including the new chainable **Modular Motor**."。

本地同步：
- `.github-publish/create-photonics/docs/CurseForge发布文案(EN).md` 与 `snapshot-0.6.5/docs/CurseForge发布文案(EN).md` 更新为 0.6.5 文案（新描述 + 0.6.5 changelog）；
- `.github-publish/create-photonics/README.md`：删除 "Arrays are event-driven…" 那句，Transmission 段加 Modular Motor，Tools & materials 加黄铜框架/升级模块，jar 名 0.6.5，Highlights 补 0.6.2–0.6.5；
- `.tmp-browser/curseforge-description.md` 同步为新版（旧版 0.6.1 备份为 `curseforge-description-0.6.1.md`）。

## 67.4 自动化脚本（复现）

`.tmp-browser/` 下：`cf-probe*.mjs`（探测/登录态）、`cf-desc-*.mjs`（Description 编辑：切 Markdown → 写入 → Save → 核对）、`cf-upload-fill.mjs`（上传 jar + Display name + Release Options + Changelog）、`cf-upload-submit.mjs`（提交 Add File）、`cf-poll-status.mjs`（轮询文件状态）、`cf-md-to-html.mjs`（marked 转 HTML）。
Edge 用 `--remote-debugging-port=9222 --user-data-dir=…/.tmp-edge-profile --remote-allow-origins=*` 启动；用完关闭该 Edge 实例。

## 67.5 状态

| 项 | 状态 |
|---|---|
| 项目介绍 | **已保存**（Changes saved successfully；核对通过） |
| 文件 0.6.5 | **Approved 并已公开**：`Publish automatically once approved` 已选；公开 Files 页显示 **Main File 0.6.5（R, 1.21.1, NeoForge）**，0.6.1 仍在列表里 |
| 本地记录 | 本节 + 文案备份已更新 |

## 67.6 最终核对（公开页）

- `https://www.curseforge.com/minecraft/mc-mods/create-photonics`：Byline 仍是 "Create: Photonics"；公开描述已不含 `Event-driven`，含 `Build 0.6.5`、`Modular Motor`；
  About 首段为 "… including the new chainable **Modular Motor**."。
- `https://www.curseforge.com/minecraft/mc-mods/create-photonics/files/all`：**Main File 0.6.5**；0.6.1 仍列在 Recent Files。

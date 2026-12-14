# §59 0.6.1：Modrinth 发布记录

2026-12-14 由用户授权，在用户的 Modrinth 账户（`sou_quan`）下发布。与 CurseForge 发布（§58）同一批内容和同一份英文文案。

## 59.1 项目

| 项 | 内容 |
|---|---|
| 项目名 | **Create: Photonics** |
| Modrinth 项目 ID | `miuo1Nw5` |
| Slug / 页面 | `create-photonics` → https://modrinth.com/mod/create-photonics |
| 类型 | Project → Mod（`project_type=mod`） |
| 所有者 | sou_quan |
| 摘要 | Solar panels, curtain walls, batteries and motors for Create: turn sunlight into rotational force. |
| 描述 | 英文 Markdown，与 CurseForge 同一份（`docs/CurseForge发布文案(EN).md`） |
| 许可证 | MIT |
| 分类 | management、storage、technology；附加分类 game-mechanics |
| 精选标签（Featured，最多 3） | technology、storage、management |
| 图标 | `docs/模组图标.png`（512×512，由 `docs/模组封面.png` 在 (598,265) 裁 560×560 后缩放） |
| 可见性 | Public（审核通过后公开） |

## 59.2 图库

| 顺序 | 标题 | 说明 | 文件 |
|---|---|---|---|
| 1 | Glass curtain walls — colorless + 16 colors | All 17 glass curtain wall variants (colorless + 16 colors) generating power as one array. | `docs/screenshots/curtain-wall-17-colors.png` |
| 2 | Photovoltaic panels — wall-mounted and flat | All photovoltaic panel tiers shown wall-mounted and flat on the ground. | `docs/screenshots/photovoltaic-panels.jpg` |
| 3 | Power cable, batteries and motors | Power cable, battery blocks/frames, and the YKK and small motors. | `docs/screenshots/power-cable-batteries-motors.jpg` |
| 4 | Fan hats on armor stands | Fan hats in all colors displayed on armor stands. | `docs/screenshots/fan-hats-armor-stands.jpg` |

- 第 1 张设为 **Banner image**（featured）。
- 图片与 CurseForge 图库用的是同一批 1920×1080 文件。

## 59.3 版本 0.6.1

| 项 | 内容 |
|---|---|
| 文件 | `create_photonics-0.6.1.jar`（1,303,102 B，`FCFAEFE3…98FB7`） |
| 版本号 | `0.6.1` |
| 版本副标题 | `Create: Photonics 0.6.1` |
| 版本类型 | Release |
| 游戏版本 | **仅 1.21.1**（jar 自动识别出 1.21.1~1.21.11 的区间，已手动改成只保留 1.21.1） |
| 加载器 | NeoForge（自动识别） |
| 运行环境 | 客户端和服务端，两端都必须安装 |
| 依赖 | **Create — Required**（Any version） |
| 更新日志 | 英文 0.6.1 更新日志（`docs/CurseForge发布文案(EN).md` 内） |

## 59.4 披露（用户确认）

| 披露项 | 状态 |
|---|---|
| **包含 AI 所生成的内容** | **开启**（用户确认：本项目的代码/文案/脚本大部分由 AI 编写，按规则如实披露） |
| 生成式 AI 功能 / 广告推广 / 付费功能 / 遥测 / 衍生内容 / 光敏性癫痫警告 / 与外部系统的交互 / 归档项目 | 关闭 |

## 59.5 状态与待办

| 项 | 状态 |
|---|---|
| 审核 | **已提交审核**（2026-12-14，页面显示“项目正在等待 Modrinth 审核团队审核”，官方说明计划一周内处理） |
| 提交后可见性 | 审核中；通过前仅项目成员可见/使用 |
| 检查单剩余项 | 「添加外部链接」（建议项）：没有源码仓库/Wiki/Discord 等链接可填，故留空；后续可补 |
| 描述语言 | 英文（与 CurseForge 相同） |

## 59.6 自动化方式（供复现）

- 同一个自动化 Edge（独立配置目录 `.tmp-edge-profile`、CDP 端口 9222）；用户在窗口里手动登录 Modrinth（GitHub/Discord/Microsoft 等方式之一）。
- 通过 Node + `playwright-core`（CDP）操作：
  - 创建项目弹窗：类型=项目，名称/URL/摘要/可见性=公开。
  - 描述：CodeMirror 编辑器，`keyboard.insertText` 写入 Markdown 后点「保存」。
  - 许可证：搜索 MIT → 选 “MIT License” → 保存。
  - 版本向导：Files（上传 jar）→ Environment（客户端和服务端 → 两者皆需）→ Metadata（改游戏版本为仅 1.21.1、添加 Create 必需依赖）→ Details（版本号 0.6.1、Release、更新日志）→ Create version。
  - 标签：勾选 4 个分类 → 选 3 个精选标签 → 保存。
  - 图库：4 张依次上传，填标题/说明/Order Index=1..4，第 1 张 Set as banner。
  - 图标：上传 `docs/模组图标.png` → 保存。
  - 披露：开启「包含 AI 所生成的内容」→ 保存。
  - 点击「提交审核」→ 跳到 `/mod/create-photonics/moderation` 显示“审核中”。
- 备注：Modrinth 页面也被 Edge 自动翻译成中文显示，但输入内容均为英文；提交后页面显示 “包含AI所生成的内容 / 许可证：MIT / 1.21.1 / NeoForge”。

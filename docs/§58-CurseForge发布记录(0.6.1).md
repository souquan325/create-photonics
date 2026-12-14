# §58 0.6.1：CurseForge 发布记录

2026-12-14 由用户授权，在用户的 CurseForge 账户（`sou_quan`）下通过 Edge 创建项目并上传 0.6.1 文件。图片类内容由用户后续自行补填。

## 58.1 项目

| 项 | 内容 |
|---|---|
| 项目名 | **Create: Photonics** |
| 项目 ID | **1874745** |
| Slug | `create-photonics` |
| 页面 | https://www.curseforge.com/minecraft/mc-mods/create-photonics （未过审时预览：`…/create-photonics/preview`） |
| Class | Mods |
| 主分类 | Addons > Create |
| 附加分类 | Technology > Energy、Technology |
| 摘要 | Solar panels, curtain walls, batteries and motors for Create: turn sunlight into rotational force. |
| 评论 | 允许 |
| Unlisted | 否（公开） |
| Logo | 由 `docs/模组封面.png` 上传，在裁剪界面把裁剪框移到中央光伏板 |
| 描述 | 英文版 `docs/模组介绍.md`；文案存于 `docs/CurseForge发布文案(EN).md`；经编辑器 WYSIWYG 源码头写入；描述里未放图片 |
| 许可 | MIT License；Project distribution：Allow distribution to 3rd party |

## 58.2 文件 0.6.1

| 项 | 内容 |
|---|---|
| 上传文件 | `snapshot-0.6.1/build/libs/create_photonics-0.6.1.jar`，**1,303,102 B**，`FCFAEFE3…98FB7` |
| Display name | `0.6.1` |
| Environment | Client、Server |
| Modloader | NeoForge |
| Java | Java 21 |
| Minecraft | 1.21.1 |
| Release Type | Release |
| Release Options | Publish this file automatically once approved |
| Changelog | 英文 0.6.1 更新日志（`docs/CurseForge发布文案(EN).md` 内） |
| 依赖（Related Projects） | Create（项目 ID 328085，simibubi）— Required Dependency |

## 58.3 状态与待办

| 项 | 状态 |
|---|---|
| 项目审核 | 新项目，**等待 Moderator 审核**；通过前项目对外不可见、文件不跨站同步 |
| 文件 0.6.1 | 上传后状态 **Processing**（2026-12-14 21:44 检查） |
| 图片 | 用户提供的 4 张截图已统一编辑并上传到 Media 页（见 58.5）；描述内未插图 |
| 项目 Logo | 已上传（封面裁剪版）；用户可后续在 General 里替换 |

## 58.4 自动化方式（供复现）

- 未使用用户日常 Edge 配置：用独立配置目录 `…/机械动力-光伏学/.tmp-edge-profile` 启动 Edge 159（`--remote-debugging-port=9222`），
  用户在该窗口内用 **WeChat SSO** 手动登录 CurseForge 作者后台；凭据不经过自动化脚本。
- 表单操作由 Node + `playwright-core` 通过 CDP（`connectOverCDP`）完成；脚本在 `…/.tmp-browser/`。
- 描述/更新日志：把 Markdown 用 `marked` 转 HTML，再经编辑器 `Source code` 弹窗写入（Markdown 模式粘贴后切 WYSIWYG 也可解析）。
- 临时配置目录保存了该窗口的登录态，用完建议关闭自动化 Edge 并删除 `.tmp-edge-profile`。

## 58.5 图库（Media）

用户于 2026-12-14 提供 4 张游戏截图（原图均 1920×1009），要求编辑到符合要求尺寸后上传。

| 顺序 | 标题（英文，已核对保存值） | 文件（`docs/screenshots/`） | 尺寸 | 大小 |
|---|---|---|---|---|
| 1 | Glass curtain walls — colorless + 16 colors | `curtain-wall-17-colors.png` | 1920×1080 | 1,412,958 B |
| 2 | Photovoltaic panels — wall-mounted and flat | `photovoltaic-panels.jpg` | 1920×1080 | 633,769 B |
| 3 | Power cable, batteries and motors | `power-cable-batteries-motors.jpg` | 1920×1080 | 517,311 B |
| 4 | Fan hats on armor stands | `fan-hats-armor-stands.jpg` | 1920×1080 | 469,295 B |

**编辑方式**：原图 1920×1009（16:9.0≈1.903）→ 水平居中裁到 1792×1008（正好 16:9）→ HighQualityBicubic 放大到 1920×1080。

**上传经验（实测）**：
- 3.17 MB 的 PNG 上传后没有任何错误提示、弹窗停在原处；同一张图导出为 0.63 MB JPG 后上传成功。按图片单张约 2 MB 上限处理（1.41 MB 的 PNG 可正常上传）。
- 因此第 2~4 张改为 JPG（质量 92），第 1 张保留 PNG（1.41 MB）。
- 上传后通过每张图的铅笔按钮把标题从 `image-attachment_<uuid>.*` 改为上表英文标题，并在编辑弹窗里逐项复核。
- 备注：编辑期间 Edge 自动翻译了作者后台页面（显示为中文），但标题输入值与保存值均为英文；重新打开编辑弹窗核对通过。
- 上传前的原始图和中间文件在 `.tmp-browser/media-src`、`.tmp-browser/media-out`（临时目录）。

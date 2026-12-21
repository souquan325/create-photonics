# §68 0.6.5：GitHub 源码更新记录

> 2026-12-22 用户："更新一下GitHub上的源码"。
> 仓库：`souquan325/create-photonics`（https://github.com/souquan325/create-photonics），分支 `main`。
> 工作副本：`.github-publish/create-photonics`（与远端同源的 git 仓库）。

## 68.1 提交

| 项 | 内容 |
|---|---|
| 远端 main 之前 | `4f83f05` docs: update GitHub release record (0.6.1) |
| 0.6.5 代码提交 | **`7df2951`** `Create: Photonics 0.6.5`（77 个文件变更，+17,111 / −320） |
| 推送结果 | `4f83f05..7df2951  main -> main`；`git ls-remote` 核对远端 `refs/heads/main = 7df2951fa427cb44d65163053676dd31e756befe` |
| 远端核对 | `origin/main:gradle.properties` 的 `mod_version=0.6.5`；`BrassFrameBlock.java` / `modular_motor.json` / `blockstates/modular_motor.json` 等 0.6.5 文件都在 |

## 68.2 同步范围（从 `snapshot-0.6.5` 复制）

| 路径 | 说明 |
|---|---|
| `src/` | 全量同步（含 0.6.3 起新增的 `ModularMotor*`、`BrassFrameBlock`、mixin、混合逻辑、配方、模型、贴图、语言、GameTest 等） |
| `docs/` | 全量同步（含 §61–§68 等 0.6.2–0.6.5 文档、CF 文案、下版本计划） |
| `libs/` | 同步（5 个文件；`libs/sable-api/classes` 被 .gitignore 忽略） |
| `gradle.properties` | `mod_version` 0.6.1 → **0.6.5**（其余字段相同） |
| `README.md` | 同步 0.6.5 版（删掉 "Arrays are event-driven…" 那句；Transmission 段加 Modular Motor；Tools & materials 加黄铜框架/升级模块；jar 名 0.6.5；Highlights 补 0.6.2–0.6.5）——与 CurseForge 描述同一轮更新 |
| `docs/CurseForge发布文案(EN).md` | 0.6.5 版（新描述 + 0.6.5 changelog） |

**未动**（保持仓库原有布局）：
- `settings.gradle`：保留发布版（不含本机离线仓库 `LocalFillIn` 那一行）；
- `build.gradle`、`gradlew`、`gradlew.bat`、`gradle/wrapper`、`LICENSE`、`.gitignore`；
- 发布仓库历来不含 `tools/`（本次也没加）。

## 68.3 推送凭据（旧 token 已失效）

- `.tmp-browser/gh-token.txt` 里的 `ghp_…` token 调 GitHub API 返回 **401**（已失效/被吊销），不能再用于推送。
- 改用 **Git Credential Manager 设备流（OAuth device flow）**：`git-credential-manager github login --device --no-ui` 输出设备码 →
  在自动化 Edge（`.tmp-edge-profile`，已登录 `souquan325`）的 `https://github.com/login/device` 输入设备码 → Confirm access 由用户手工确认（sudo）→ 授权 `git-ecosystem`；
- 授权成功后 GCM 在本机保存凭据；`git -c credential.interactive=false push https://github.com/souquan325/create-photonics.git main:main` 成功；
- 本仓库新增 `origin` 远端（`https://github.com/souquan325/create-photonics.git`，不含 token）；
- 说明：第一次跑设备流时设备码在 sudo 确认期间过了 15 分钟有效期（`fatal: expired_token`），重开了一次设备流并在 sudo 有效期内完成。
- 旧 token 文件未删（已无效）；下次推送可直接走 GCM 已保存的凭据。

## 68.4 后续

- 本次先只更新源码（`main`）；随后用户"继续"→ 又补建了 GitHub Release（见 68.5）。
- 本记录以 `docs: add GitHub release record (0.6.5)` 提交推送到 `main`。

## 68.5 GitHub Release v0.6.5（2026-12-22，用户"继续"）

| 项 | 内容 |
|---|---|
| Release | **v0.6.5** — https://github.com/souquan325/create-photonics/releases/tag/v0.6.5 （release id `491676095`） |
| tag | `v0.6.5` → commit **`0ec15e3`**（未新建轻量/附注 tag 对象，Release API 创建） |
| 名称 / 状态 | `Create: Photonics 0.6.5`；draft=false、prerelease=false |
| 说明 | 0.6.5 changelog（英文，含 0.6.2–0.6.5；来源 `.tmp-browser/curseforge-changelog-0.6.5.md`；首次上传带 UTF-8 BOM 已 PATCH 掉） |
| 附件 | `create_photonics-0.6.5.jar`，**1,389,304 B**，state=**uploaded**（asset id `917351243`） |
| 下载 | https://github.com/souquan325/create-photonics/releases/download/v0.6.5/create_photonics-0.6.5.jar |
| 凭据 | 走 GCM 已存的 OAuth token（`gho_…`）调 GitHub API；token 不落盘（Node 脚本从环境变量读取，脚本 `gh-release-065.mjs` / `gh-release-verify.mjs` / `gh-release-body-fix.mjs` 在 `.tmp-browser/`） |

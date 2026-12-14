# §60 0.6.1：GitHub 发布记录

2026-12-14 由用户授权，在用户的 GitHub 账户（`souquan325`）下发布。仓库公开、MIT 许可、含 `v0.6.1` Release。

## 60.1 仓库

| 项 | 内容 |
|---|---|
| 仓库 | **souquan325/create-photonics**（public） |
| 地址 | https://github.com/souquan325/create-photonics |
| 默认分支 | `main` |
| 提交 | 根提交 `e9979cdbceaa46067a00defbf53dac7d0794c3a6`（`Create: Photonics 0.6.1`，1033 文件）；随后追加本记录 |
| 文件数 | **1034** 个 blob（初始树 `901e1027710e51f86df1ce4fc6afc6f42de0dd52`，追加 `docs/§60-…` 后 1034） |
| 话题（topics） | create、minecraft、minecraft-mod、neoforge、solar-power |
| 许可 | MIT（`LICENSE`，Copyright (c) 2026 sou_quan） |
| 本地暂存目录 | `…/机械动力-光伏学/.github-publish/create-photonics`（本地提交 `88fc57c`；内容与远端一致，哈希不同因作者/时间不同） |

**包含**：`src/`（948）、`docs/`（72）、`libs/`（5：Curios 编译期依赖 jar + Sable API 桩源码）、`gradle/` wrapper、`gradlew`、`gradlew.bat`、`build.gradle`、`settings.gradle`、`gradle.properties`、`README.md`、`LICENSE`、`.gitignore`。

**不包含**：`tools/`（开发脚本，100 个含本机路径）、`build/`、`run/`、`backups/`、`.gradle/`、`libs/sable-api/classes/`（生成物，已在 `.gitignore`）。

## 60.2 为公开发布做的调整

| 文件 | 调整 |
|---|---|
| `README.md` | 新增英文 README：特性、公式/数值摘要、截图（引用 `docs/screenshots`）、安装、构建、版本亮点、许可、AI 协助开发说明 |
| `LICENSE` | 新增 MIT 全文，署名 `sou_quan` |
| `.gitignore` | 新增：`.gradle/`、`build/`、`run/`、`backups/`、`*.log`、IDE、`libs/sable-api/classes/` 等 |
| `settings.gradle` | 本机离线仓库 `LocalFillIn`（`file:///C:/Users/…/local-maven`）一行改为注释说明 |
| `gradle/` + `gradlew*` | 用本地 Gradle 8.10.2 生成 wrapper（`distributionUrl` 指向 services.gradle.org 的 8.10.2-bin） |

## 60.3 Release v0.6.1

| 项 | 内容 |
|---|---|
| Tag | `v0.6.1` → `e9979cdb…` |
| 名称 | `Create: Photonics 0.6.1` |
| 正文 | 英文 0.6.1 更新日志（同 `docs/CurseForge发布文案(EN).md`） |
| 附件 | `create_photonics-0.6.1.jar`，**1,303,102 B**，状态 `uploaded` |
| 链接 | https://github.com/souquan325/create-photonics/releases/tag/v0.6.1 |

## 60.4 方式与验证

- 本机 `github.com` 网页访问超时（`api.github.com`、`uploads.github.com` 正常），因此全程走 **GitHub REST API**：
  - 用户在常用浏览器生成 classic PAT（`repo` scope），存到 `.tmp-browser/gh-token.txt`（未进聊天记录）；第一次生成的 token 无 scope 被 API 拒绝（404），重新勾选 `repo` 后成功。
  - 空仓库无法直接建 blob（`Git Repository is empty.` 409）→ 先用 Contents API 写入 `README.md` 建立初始提交，再上传 1033 个 blob（并发 6；触发次级速率限制 403 时按 `Retry-After` 等 60s 重试）、建 tree/commit/更新 ref。
  - 之后把历史整理为**单个根提交**（同一 tree，`force` 更新 `main` 与 tag `v0.6.1`）。
  - Release 与附件通过 API 创建（`uploads.github.com` 上传 jar）。
- 验证结果：`main` 仅 1 个提交；blob 数 1033、树未截断；顶层只有预期目录/文件，`build|run|backups|tools|.gradle` 条目 0 个；`gradlew` 模式 `100755`；抽样比对 `README.md`、`settings.gradle`、`ModBlocks.java` 与本地逐字节一致；Release 附件 1,303,102 B、`uploaded`；仓库 `private=false`、默认分支 `main`。
- 本地 git 使用便携 **MinGit 2.56.1**（`C:\Users\Administrator\toolchain\git-min\cmd\git.exe`，`github.com` 网页不可达时仍可本地提交）。
- 安全：发布用的临时 token 由用户自行创建并保存在 `.tmp-browser/gh-token.txt`；**发布完成后用户应到 https://github.com/settings/tokens 删除该 token**。
- 自动化脚本：`.tmp-browser/gh-publish.mjs`、`gh-finalize.mjs`；暂存仓库：`.github-publish/create-photonics`。

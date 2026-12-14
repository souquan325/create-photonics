# 在电脑上构建

手机端跑不动（maven.neoforged.net 被墙、磁盘不够），工程已经按电脑构建准备好。

## 环境要求

- **JDK 21**（必须，1.21.1 用 21）
- Gradle 8.10+，或直接用 `gradle wrapper` 生成 wrapper
- 网络能连 maven.neoforged.net（电脑上通常没问题）

## 第一次构建

```bash
cd mod制作
gradle wrapper --gradle-version 8.10.2   # 可选，生成 gradlew
gradle build
```

产物在 `build/libs/create_photonics-0.1.0-alpha.jar`。

## 进游戏调试

```bash
gradle runClient
```

## 依赖版本（已写进 gradle.properties）

| 项 | 版本 |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1.266 |
| Create | 6.0.10-280 |
| Ponder | 1.0.82 |
| Flywheel | 1.0.6 |
| Registrate | MC1.21-1.3.0+67 |

Create 的 Maven：`https://maven.createmod.net`，Registrate：`https://maven.ithundxr.dev/snapshots`。

## 注意

- 工程里的 `settings.gradle` 用了国内镜像（forgecdn / BMCLAPI），**电脑上构建正常时可以把
  `dependencyResolutionManagement` 里多余的镜像删掉**，只留 createmod / neoforged 官方源。
- `PREFER_SETTINGS` 会让 build.gradle 里的 repositories 被忽略，仓库统一在 settings.gradle 维护。
- 包名 `com.example.createphotonics` 只是占位，想改的话：改 `mod_group_id` + 移动源码目录 + 改 mods.toml 即可。

---

## 实际构建记录（2026-11-17，Windows 首次编译通过）

**结果**：`build/libs/create_photonics-0.1.0-alpha.jar`（93 KB，108 个条目，Java 代码首次编译成功）。

### 工具链落盘位置

| 项 | 路径 |
| --- | --- |
| JDK 21 | `C:\Users\Administrator\toolchain\jdk21\jdk-21.0.2` |
| Gradle 8.10.2 | `C:\Users\Administrator\toolchain\gradle\gradle-8.10.2` |
| Gradle 用户目录 | `C:\Users\Administrator\toolchain\gradle-home` |
| 本地补件仓库 | `C:\Users\Administrator\toolchain\local-maven` |
| JVM hosts 文件 | `C:\Users\Administrator\toolchain\java-hosts.txt` |

### 国内网络下踩的四个坑

1. **`neoforged.forgecdn.net` 在 JVM 里 DNS 解析超时**（Python/浏览器能解析，Java 不能）。
   解决：用 `tools/gen-java-hosts.py` 生成 hosts 文件，再用
   `JAVA_TOOL_OPTIONS=-Djdk.net.hosts.file=...` 注入到所有 JVM。
   注意这个属性会**完全取代 DNS**，所以文件里必须把要用到的域名全部列上。
2. **本机代理对 neoforged CDN 返回 502**，而 neoforged 官方 maven 又被墙。
   解决：构建时清掉 `HTTP_PROXY/HTTPS_PROXY`，走直连 + 上面的 hosts 固定解析。
3. **forgecdn 镜像没有同步 `net.neoforged:minecraft-dependencies:1.21.1`**（只有 404）。
   解决：按 1.21.1 版本清单里的库列表手写一份 POM，放进 `local-maven`，
   在 `settings.gradle` 里以 `LocalFillIn` 仓库排第一位。
4. **`maven.createmod.net` 下载 Create 的 slim jar 极慢**（16 MB 用了 6 分钟，期间 Gradle 看起来像卡死）。
   解决：用 Python 预下载到 `local-maven` 后 Gradle 直接命中本地仓库。

### 代码修复

- `ModBlocks.PANEL_SOUND`：1.21.1 没有 `SoundEvents.IRON_BLOCK_*`，铁块音效实际是 `SoundEvents.METAL_BREAK / METAL_PLACE / METAL_HIT / METAL_FALL`（踩踏仍用 `GLASS_STEP`）。已改。

### 复现命令

```bash
# 1) 需要时重刷 hosts（域名解析变了就跑一次）
python tools/gen-java-hosts.py

# 2) 编译（脚本会自动设好 JDK / hosts / 清代理）
python tools/build-windows.py build
```

`tools/build-windows.py` 里写死了上表的绝对路径，换机器要改前几行常量。


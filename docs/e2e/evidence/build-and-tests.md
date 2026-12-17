# 构建与测试证据汇总（Round-2/3 APK：8b126cbf…）

> 本文件汇总 round-002 / round-003 所测 release APK 的构建、单元测试、洁净扫描与
> 修复代码探针证据。所有数字均来自真实命令输出与磁盘产物；构建/测试原始日志在
> `/tmp/emulator-e2e-build3/`（按仓库约定不入库，路径与结论在此留档）。
> 日期：2026-12-17（Asia/Shanghai）。

## 1. 构建命令与结果

| 项 | 命令 | 结果 | 日志（/tmp，不入库） |
|---|---|---|---|
| 全量单测 | `./gradlew test --rerun-tasks` | `BUILD SUCCESSFUL in 8s`，42 actionable tasks: 42 executed | `/tmp/emulator-e2e-build3/test.log` |
| release 打包 | `./gradlew assembleRelease` | `BUILD SUCCESSFUL in 37s`，44 actionable tasks: 8 executed, 36 up-to-date | `/tmp/emulator-e2e-build3/assembleRelease.log` |
| 修复轮初跑 | `./gradlew testDebugUnitTest --rerun-tasks`（worker-fix-search 修复后首跑） | `BUILD SUCCESSFUL in 5s` | `/tmp/fix-search-test.log` |

## 2. 单元测试结果（debug + release 双变体）

对 `app/build/test-results/test{Debug,Release}UnitTest/TEST-*.xml` 逐文件重汇总：

| 变体 | 测试类 | 用例 | failures | errors | skipped |
|---|---|---|---|---|---|
| debug | 33 | **389** | 0 | 0 | 0 |
| release | 33 | **389** | 0 | 0 | 0 |

构成：375 基线用例（round-001 时 32 类）+ 新增 `AuthSessionCookieTest`（14 例，
纯 JVM、假 Cookie 值、无恒真断言，交叉验证 `cookieValueFromString` 口径）。

## 3. Release APK 属性

| 项 | 值 | 核验来源 |
|---|---|---|
| 路径 | `app/build/outputs/apk/release/app-release.apk` | 本地构建产物 |
| sha256 | `8b126cbf8608051a5317fe007d8d6a09b3688b4137c7160124140d2d8fcaeb94` | 本报告落盘时 `sha256sum` 实测 |
| 大小 | 7,682,868 B | `stat` 实测 |
| 版本 | versionName=0.10.0-beta，versionCode=10010 | badging / 设备安装复核一致 |
| 签名 | BiliTV 发布签名，证书 SHA-256 `639e4d9d…88eb5c`（全值见 round-001 `evidence/00-health.log` 与 TV 部署核验）；TV 侧拉回 base.apk 证书与本地 APK 字节一致（见 [tv-deploy-round2.md](tv-deploy-round2.md)） | apksigner / CERT.RSA 比对 |
| 内容规模 | 1063 files / 17,029,483 B（解压合计） | `unzip -l` 实测 |

## 4. 洁净扫描（无插桩/无测试类）

- **插桩关键字扫描**（step00 build_clean，round-002/003 各执行一次）：解压 APK 扫
  3 个 dex + 0 个 so + resources.arsc（成功读取 4 个目标），关键字
  `INSTRUMENT|instrLog|instrument4003|FAULT-INJECT` **无命中**（`scan=CLEAN`）。
  留档：`rounds/round-002/evidence/00-apk-info.txt`、`rounds/round-003/evidence/00-apk-info.txt`。
- **测试类混入扫描**（本报告落盘时实测）：`unzip -l` 过滤
  `Test.class / test/*.class / junit / mockito / robolectric / espresso` → **0 命中**。
- 解压扫描工作目录：`/tmp/emulator-e2e-build3/apk-scan/`（不入库）。

## 5. APK 修复代码探针（确认修复已编入 release 包）

本报告落盘时对本地 release APK 实测（解压 classes*.dex 后 strings 检索）：

| 探针 | 结果 |
|---|---|
| `appendBuvid3Fallback`（EMU-08 修复核心纯函数） | **classes3.dex 命中**（classes.dex/classes2.dex 无） |
| `containsCookieKey`（配套纯函数） | **classes3.dex 命中** |
| `search page failed: `（SearchActivity onError 日志文案） | **classes3.dex 命中** |

即：Round-2/3 所测 APK（sha256 `8b126cbf…`）确含 EMU-08 修复代码与可观测性日志。

## 6. 部署去向

- **emulator-5556**（巡检设备）：`install -r` 保数据，install_rc=0 `Success`，
  安装后 versionName/versionCode 复核一致——
  `rounds/round-002/evidence/00-apk-install.txt`、`rounds/round-003/evidence/00-apk-install.txt`。
- **TCL 电视**（仅部署不测试）：2026-12-17 20:40:33 静默部署完成，
  拉回 base.apk sha256 与本地一致——见 [tv-deploy-round2.md](tv-deploy-round2.md)。

## 7. 轮次内四重一致性

round-002/003 每轮 step00 的 build_clean 断言均核验「本地源 APK == 设备已装 base.apk ==
evidence 留档 app-base.apk == summary 记录 sha256」四重一致（均为 `8b126cbf…`）。
注：`evidence/app-base.apk` 因仓库 `.gitignore` 的 `*.apk` 规则不入库，其 sha256
在 `evidence/00-apk-info.txt` / `00-apk-install.txt` 文本留档。
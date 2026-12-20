# JD-GUI 回归验证基准与测试条目

- 文档版本：v1.0（冻结日期：2026-12-20）
- 基线名称：`jdk21-swing-2026-12-20`
- 适用阶段：JDK 21 + Swing 验证版（M2），用于后续 M3（JDK 25）、ASM/JD-Core/ANTLR/RSyntaxTextArea 升级、JavaFX 混合（M5/M6）、打包与 UI 调整后的回归验证
- 基线代码状态：分支 `upgrade/jdk21`，代码提交 `2028434 Upgrade to JDK 21 and fix decompilation regressions`（父基线 `a020b81 Optimize performance and UI`）
- 配套文件：
  - 机读基准：[scripts/regression-baseline.json](scripts/regression-baseline.json)
  - 自动检查脚本：[scripts/regression-check.ps1](scripts/regression-check.ps1)
- 依据文档：
  - [JDK21阶段升级验证报告.md](JDK21阶段升级验证报告.md)
  - [JDK21-JDK25-JavaFX升级执行和测试验证方案.md](JDK21-JDK25-JavaFX升级执行和测试验证方案.md)
  - [JD-GUI-性能与UI优化方案.md](JD-GUI-性能与UI优化方案.md)

> 说明：本文件同时是“测试验证基准”（环境、产物、语料、性能数值）和“测试条目”（可执行的回归清单）。后续每次迭代必须保留本文件不被覆盖，在新的回归记录中引用条目编号并判定 PASS / FAIL / KNOWN-LIMITATION / NOT-RUN / BLOCKED。

---

## 1. 使用说明与回归分层

### 1.1 每次回归的标准流程

1. 确认工作区和分支：`git status`、`git rev-parse --short HEAD`，记录是否有未提交变更。
2. 关闭正在运行的 `JD-GUI.exe`（否则 `clean` / `packageWindows` 会因目录被锁失败）；备份 `%APPDATA%\jd-gui.cfg`，测试完成后恢复。
3. 设置目标 JDK（当前基线为 Temurin 21），执行自动脚本。
4. 核对 `dem.war` 指纹；检查测试 XML 数量、失败/跳过、43 项基线测试是否全部存在且通过。
5. 从测试输出的 `[dem.war]` / `[repeat]` 行提取性能指标；同一环境连续跑 3 次取中位数与基线比较（见第 7 节）。
6. 按第 5、8 节执行手工功能、兼容性与长稳条目，并对照第 9 节确认已知限制。
7. 按第 10 节模板写回归记录，给出 Go / Conditional Go / No-Go 结论；有差异或接受项必须写理由和负责人。
8. 归档 `build/regression-report/` 下的脚本报告与日志、JUnit XML、截图、jdeps/jdeprscan 输出。

### 1.2 回归分层

| 层级 | 适用时机 | 执行内容 | 预计耗时 |
|---|---|---|---:|
| L1 快速检查 | 开发中间提交 | `.\gradlew.bat test`；必要时 `scripts/regression-check.ps1 -SkipBuild -SkipPackage -SkipStaticScan` | 约 25–40 秒 |
| L2 标准回归 | 每个里程碑/依赖升级完成 | `scripts/regression-check.ps1`（默认：`test jar packageWindows` + 全部自动校验） | 约 1–2 分钟 + 静态扫描 |
| L3 发布候选回归 | 发布前 | L2 + 全部 P0 手工条目 + 第 8 节兼容性矩阵 + 第 7 节未建基线项补齐 + 长稳测试 | 数小时（含 2h 连续 / 8h 空闲） |

### 1.3 自动检查脚本用法

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\regression-check.ps1
pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\regression-check.ps1 -SkipBuild
pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\regression-check.ps1 -SkipBuild -SkipPackage -SkipStaticScan
pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\regression-check.ps1 -SkipPackage -SkipStaticScan
pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\regression-check.ps1 -Clean
```

| 参数 | 行为 |
|---|---|
| 默认 | 执行 `gradlew.bat test jar packageWindows`，校验全部自动项 |
| `-SkipBuild` | 跳过 Gradle，只校验现有产物与测试 XML |
| `-SkipPackage` | 跳过 `packageWindows` 与 app-image 校验（快速检查时使用，报告中会记为 WARN） |
| `-SkipStaticScan` | 跳过 `jdeps` / `jdeprscan` |
| `-Clean` | Gradle 任务前追加 `clean`（删除 `build/`，须先关闭 `JD-GUI.exe`） |

脚本只做硬性/一致性检查，不替代手工条目与性能评审；脚本退出码 0=PASS，1=FAIL。

---

## 2. 基线冻结清单

### 2.1 工具链与依赖版本

| 项目 | 基线值 | 校验方式 |
|---|---|---|
| 操作系统 | Windows x64（本次验证机；精确版本在回归记录中登记） | 回归记录 |
| JDK | Eclipse Temurin `21.0.13.1+2-LTS`（`openjdk version "21.0.13.1" 2026-11-17 LTS`） | `java -version` / 脚本输出 |
| Gradle | Wrapper `8.9`（`gradle-8.9-bin.zip`） | `gradle/wrapper/gradle-wrapper.properties` |
| JD-GUI | `1.6.6`（`VERSION` 与 `rootProject.version`） | `VERSION`、Manifest、exe 版本资源 |
| JD-Core | `1.1.3` | 根 `build.gradle` `ext.jdCoreVersion`、Manifest |
| ASM | `9.7.1` | 根 `build.gradle` `ext.asmVersion` |
| RSyntaxTextArea | `3.0.4` | 根 `build.gradle` `ext.rsyntaxtextareaVersion` |
| ANTLR | `4.5` | 根 `build.gradle` `ext.antlrVersion` |
| JUnit | `4.12` | 根 `build.gradle` `ext.junitVersion` |
| 编译 | JDK 21 toolchain，`options.release=21`，UTF-8，`-Xlint:deprecation -Xlint:unchecked` | `build.gradle` |
| 测试 JVM | `app` 模块 `maxHeapSize = '4g'`，`jdgui.test.demwar` 指向根目录 `dem.war`，`jdgui.test.tmpdir` 指向 `app/build/tmp/integration` | `app/build.gradle` |
| 构建链特性 | 已移除 ProGuard 6.1.0、launch4j 2.4.4、nebula ospackage 5.3.0 与 `rt.jar` 依赖；默认 `test`/`jar` 不触发 DEB/RPM/EXE 打包 | `build.gradle` 与任务图 |

### 2.2 冻结构建产物指纹

> 以下指纹只对“未修改代码的基线构建”有效；每次迭代有代码/依赖改动后，JAR 哈希和大小必须重新记录为新版本基线，但同一次构建中 app-image 内置 JAR 必须与 `build/libs` JAR 哈希一致。

| 产物 | 路径 | 基线值 | 校验 |
|---|---|---|---|
| fat JAR | `build/libs/jd-gui-1.6.6.jar` | 大小 `3,316,060` 字节；SHA-256 `2BBD9E8AE945E6CAF7D84F7D6D193719EC0C347515CD1229E78D493AAE6712BA` | 脚本第 6 节（指纹不一致记 WARN，需记录新指纹） |
| fat JAR Manifest | 同上 | `Main-Class: org.jd.gui.App`；`SplashScreen-Image: org/jd/gui/images/jd_icon_128.png`；`JD-GUI-Version: 1.6.6`；`JD-Core-Version: 1.1.3` | 脚本（硬性检查） |
| SPI | 同上 | `META-INF/services` 12 个描述文件；所有 provider 类存在于 JAR 中；缺失 0 | 脚本（硬性检查） |
| JAR 排除项 | 同上 | `module-info.class` 0 个；`META-INF/*.SF/*.DSA/*.RSA/*.EC` 0 个 | 脚本（硬性检查） |
| Windows app-image | `build/jpackage/JD-GUI/` | 357 个文件，约 154.5MB；内置运行时 `JAVA_VERSION="21.0.13.1"` | 脚本第 7 节 |
| 启动器 | `build/jpackage/JD-GUI/JD-GUI.exe` | 528,384 字节；`FileVersion=1.6.6`，`ProductVersion=1.6.6` | 脚本（硬性检查） |
| 内置 JAR | `build/jpackage/JD-GUI/app/jd-gui-1.6.6.jar` | 哈希与 `build/libs/jd-gui-1.6.6.jar` 完全一致 | 脚本（硬性检查） |
| 旧 JDK 8 产物（非当前交付） | 根目录 `jd-gui-1.6.6.exe`（1,635,120 字节）、根目录 `jd-gui-1.6.6.jar`（3,285,526 字节）、`build/launch4j/jd-gui.exe` | **不得用于基线回归**：为旧 JDK 8 构建，不含 JDK 21 适配与两处实测问题修复 | 人工确认 |

### 2.3 固定测试语料

#### 2.3.1 `dem.war`（官方回归必须使用同一指纹）

| 属性 | 基线值 | 校验方法 |
|---|---|---|
| 路径 | 工作区根目录 `dem.war`（未纳入 git） | 存在性 |
| 大小 | `445,058,251` 字节 | 脚本第 5 节 |
| SHA-256 | `4071D20D22CB02983EF26A105E6F5AA36F263B7C184C402B3EDF3E0F87CDC9BC` | 脚本第 5 节（不一致记 WARN，官方对比前必须重新建基线） |
| ZIP 顶层条目 | `1,970` | 语料核查 |
| `.jar` 条目 | `152`（其中 `WEB-INF/lib/*.jar` 119 个；`jdbcdriver/` 32 个；`resources/dmsdk/` 1 个） | 语料核查 |
| 嵌套 JAR | WAR 内 JAR 中还包含 1 个嵌套 JAR | 语料核查 |
| `.class` 总数 | `100,441`（152 个 WAR 内 JAR 中 `100,030` + 嵌套 JAR 中 `411`） | 语料核查 |
| `WEB-INF/classes/` | ZIP 中仅 1 个 `0` 字节空目录条目，`0` 个 `.class`/资源；**选择该目录时右侧空白属于预期** | 语料核查 + FR-04 |
| `WEB-INF/lib/dem.jar` | 大小 `88,314,081` 字节；条目 `24,103`；`.class` `21,748`（应用自身代码所在，例如 `com/dameng/JNIUtil.class`、`com/dameng/NativeLibraryDependencyTool.class`） | 语料核查 |
| 多标签回归示例 | `WEB-INF/lib/aircompressor-2.0.3.jar` → `io/airlift/compress/lz4/Lz4Codec.class`（同包 `Lz4Constants`、`Lz4Compressor`、`Lz4RawCompressor`） | FR-05 |

语料指纹复核命令（PowerShell）：

```powershell
Get-Item .\dem.war | Select-Object Length
(Get-FileHash .\dem.war -Algorithm SHA256).Hash
```

#### 2.3.2 测试内生成的合成语料

以下语料由现有自动化测试动态生成，不依赖外部二进制，后续迭代必须保持同样覆盖：

| 语料 | 生成方式 | 对应测试 |
|---|---|---|
| Java 21 class 语料 | 测试内用 JDK `javac --release 21` 编译 record/sealed/switch pattern 源码，校验 major 65 | 21–23 |
| Java 8 / Java 21 源码语料 | 测试内嵌源码字符串，经 `JavaFilePage.analyzeSource` 解析 | 36–37 |
| 旧式 WAR 语料 | 测试内合成含 `WEB-INF/classes/org/jd/gui/...` 的 WAR（含外部类、同包类、内部类） | 27 |
| 嵌套 JAR 语料 | 测试内合成 `outer.jar`（内含 `inner.jar`），循环 20 次打开/关闭 | 02 |
| 外部 SPI 扩展 JAR | 测试内用 JDK 编译器编译 provider 并打包到 `ext/`，通过 `ServiceLoader` 校验 | 11 |
| 搜索/匹配测试数据 | 测试内 StubApi 与声明/索引 Map | 03–10、28–29、31–35、38–43 |

#### 2.3.3 后续需要补充的固定语料（执行方案 3.2）

`java8-basic`、`java17-features`、`java21-features`、`java25-standard`、`module-and-mrjar`、`containers`（长路径/Unicode/损坏 ZIP）、`large-workload`（5–10MB 大文件、数万 class）、`extensions`（真实第三方扩展）。目前上述语料多数尚未落地为仓库固定样本，M3 前必须按执行方案建立 `upgrade-testdata` 或受控制品库供给；当前实测只覆盖 `dem.war` + 测试内合成语料。

### 2.4 自动化测试套件基线

- 17 个测试类、**43 个测试**；`app` 模块 6 个测试类 18 项，`services` 模块 11 个测试类 25 项（`app/src/test/.../StubApi.java` 为辅助类，不是测试类）。
- 全量执行基线：3 次连续复跑均 `43/43` 通过（0 failures / 0 errors / 0 skipped）；单次耗时约 21–23 秒（Gradle 任务，含 16 秒级 `DemWarIntegrationTest`）。
- JUnit XML 位于 `app/build/test-results/test/TEST-*.xml` 与 `services/build/test-results/test/TEST-*.xml`（基线共 17 个 XML 文件）。

| 测试类 | 模块 | 测试数 | 基线耗时（参考） |
|---|---|---:|---:|
| `org.jd.gui.controller.DemWarIntegrationTest` | app | 2 | 16.050s（15.823s + 0.226s） |
| `org.jd.gui.controller.OpenTypeControllerTest` | app | 5 | 0.013s |
| `org.jd.gui.controller.SearchInConstantPoolsControllerTest` | app | 3 | 0.015s |
| `org.jd.gui.service.extension.ExtensionServiceTest` | app | 1 | 0.619s |
| `org.jd.gui.util.swing.WindowGeometryTest` | app | 4 | 0.001s |
| `org.jd.gui.view.OpenTypeHierarchyViewTest` | app | 3 | 0.001s |
| `org.jd.gui.service.indexer.ClassFileIndexerProviderTest` | services | 2 | 0.045s |
| `org.jd.gui.service.Java21ClassCompatibilityTest` | services | 3 | 1.634s |
| `org.jd.gui.util.concurrent.BoundedCacheTest` | services | 3 | 0.060s |
| `org.jd.gui.util.container.WarClassesPathTest` | services | 1 | 0.064s |
| `org.jd.gui.util.matcher.DescriptorMatcherTest` | services | 2 | 0.006s |
| `org.jd.gui.view.component.ClassFilePageCancellationTest` | services | 1 | 0.580s |
| `org.jd.gui.view.component.ClassFilePageTest` | services | 3 | 0.001s |
| `org.jd.gui.view.component.CustomLineNumbersPageTest` | services | 2 | 0.025s |
| `org.jd.gui.view.component.Java21SourceCompatibilityTest` | services | 2 | 0.124s |
| `org.jd.gui.view.component.JavaFilePageTest` | services | 3 | 0.000s（空占位，见 AT-38~40 说明） |
| `org.jd.gui.view.component.TypePageCoreTest` | services | 3 | 0.010s |

---

## 3. 回归判定规则

### 3.1 优先级定义

| 优先级 | 定义 | 示例 |
|---|---|---|
| P0 阻断 | 启动/构建失败、核心流程不可用、数据损坏、资源泄漏、用户实测问题回归 | 窗口打不开；dem.war 索引失败；`// INTERNAL ERROR //`；`WEB-INF/classes` 包名错误；临时文件残留 |
| P1 重要 | 功能退化或性能超阈值，但可局部规避；发布前需修复或书面接受 | OpenType/常量池搜索退化；保存卡顿；窗口恢复错误；SPI 缺失；静态扫描新增告警 |
| P2 一般 | 体验/兼容性改进、平台覆盖、长稳补测项 | DPI 缩放走查；IME；键盘可访问性；长稳 8h |

### 3.2 条目结果状态

| 状态 | 含义 |
|---|---|
| `PASS` | 按条目步骤执行，所有预期满足，并有日志/截图/XML 证据 |
| `FAIL` | 存在可复现的不满足（必须记录复现步骤、环境、日志） |
| `KNOWN-LIMITATION` | 属于第 9 节已登记的已知限制，且本次观察与登记一致（不算回归） |
| `ACCEPTED-DIFF` | 与基线存在量化差异，已分析并在回归记录中书面接受（阈值/理由/负责人/后续项） |
| `NOT-RUN` | 本次未执行（发布候选回归不允许 P0/P1 为 NOT-RUN） |
| `BLOCKED` | 因环境/前置条件无法执行，需要说明阻塞和补测计划 |

### 3.3 发布/阶段准入硬性条件

| 编号 | 门槛 | 判定方式 |
|---|---|---|
| G1 | 自动化测试：基线 43 项全部存在且 PASS，0 失败/错误，0 跳过；允许新增测试，不允许减少或静默删除 | 脚本第 3 节 + JUnit XML |
| G2 | 构建产物：Manifest/SPI/provider/exclude、app-image 版本与内置 JAR 一致性、`jdeps --jdk-internals` 无输出全部通过 | 脚本第 6–8 节 |
| G3 | 核心手工 P0 条目（FR-01~FR-06、FR-10~FR-13）全部 PASS | 回归记录 |
| G4 | 性能：同环境 3 次中位数对比冻结基线（第 7 节）；≤ +10% PASS，+10%~+20% WARN 必须分析并记录，> +20% FAIL（除非书面 `ACCEPTED-DIFF`）；EDT P95 目标 < 100ms（自动断言 < 200ms），不得有可复现秒级冻结 | 3 次复跑 + 评审 |
| G5 | 无 P0/P1 未解决缺陷；已知限制清单（第 9 节）复核并更新 | 缺陷清单/回归记录 |
| G6 | 自包含 app-image 在清空 `JAVA_HOME`/最小 PATH 环境可启动打开 `dem.war`、正常退出、临时文件 0 | FR-02 / 脚本辅助 |
| G7 | `dem.war` 为同一指纹语料（官方对比）；若语料改变，必须重新建立基线后才可给出对比结论 | 脚本第 5 节 |

### 3.4 禁止的“伪通过”

- 仅因 ASM 能读取 class major 65/69，就宣布 JD-Core 支持对应新语义反编译。
- 仅因应用能启动，就宣布支持 JDK 25 或 Java 25 class。
- 忽略 `Unsupported class file major version`、资源缺失、原生库/编码警告。
- 用开发机已安装 JDK/JavaFX 的运行结果替代自包含安装包验证。
- 使用不同 SHA-256 的 `dem.war` 或不同测试 JVM 参数，却直接与基线数值比较。
- 把 `Assume` 导致的 skipped 集成测试算作 PASS（脚本按 FAIL 处理）。
- 把 Java 预览特性失败与标准特性失败混为一类。
- 删除/改名/`@Ignore` 既有 43 项基线测试而不更新基线与登记。

---

## 4. 自动化测试条目（AT-01 ~ AT-43）

执行命令：

```powershell
$env:JAVA_HOME='C:\Users\dds\scoop\apps\temurin21-jdk\current'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:GRADLE_OPTS='-Duser.language=en -Duser.country=US'
.\gradlew.bat clean test jar packageWindows
```

全量输出与结果在 `app/build/test-results/test/*.xml`、`services/build/test-results/test/*.xml`；`DemWarIntegrationTest` 的 `[dem.war]` / `[repeat]` 指标行也在 XML `system-out` 中。以下每一行都必须有对应 PASS 的 JUnit testcase。

### 4.1 集成与 dem.war（`DemWarIntegrationTest`）

| 编号 | 测试方法 | 优先级 | 核心验证/断言 |
|---|---|---|---|
| AT-01 | `DemWarIntegrationTest#demWarOptimizationVerification` | P0 | 真实 `dem.war` 打开容器；索引产生 >10,000 类型；OpenType `Ser` 总数=383、cells≤80、hasMore=true、前缀缓存 key `Se` 正确；常量池 `Except*` 非空；层级 DTO 根节点非空；30 个 class 全部反编译成功且有引用；Java 源码解析产生声明/引用；80 个后台反编译 60 秒内完成且 EDT P95 < 200ms；单文件保存存在 >100 字节且含 `/* Location:` 与 `JD-Core Version`；取消的保存不创建文件；dispose 后无 `jd-gui.tmp.*` 残留。指标行必须完整输出（见第 7 节） |
| AT-02 | `DemWarIntegrationTest#repeatedOpenCloseReleasesFileSystemsAndTempFiles` | P0 | 合成 `outer.jar` 内嵌 `inner.jar`；20 次打开/访问嵌套 children/`container.dispose()`；每次 `FileSystem.isOpen()==false`，`FileSystems.getFileSystem(uri)` 抛 `FileSystemNotFoundException`；20 次后无 `jd-gui.tmp.*` 残留 |

### 4.2 OpenType 搜索（`OpenTypeControllerTest`）

| 编号 | 测试方法 | 优先级 | 核心验证/断言 |
|---|---|---|---|
| AT-03 | `OpenTypeControllerTest#cacheKeyKeepsIndexVersionAndPrefixDropsOnlyLastPatternChar` | P0 | `buildCacheKey(42,"Ser") == "42***Ser"`；前缀 `"42***Se"`；由 `"Sere"` 得到的 key 前缀等于 `"42***Ser"`；索引版本不同 key 不同；通配符 `"A*?z"` 前缀为 `"7***A*?"`，追加字符后前缀等于前一 key |
| AT-04 | `OpenTypeControllerTest#buildUpdateCapsCellsAt80AndReportsTotalCount` | P0 | 120 个匹配 → cells=80、totalCount=120、hasMore=true；cell.typeName 非空 |
| AT-05 | `OpenTypeControllerTest#buildUpdateShowsNoPlaceholderWhenExactly80` | P0 | 恰好 80 个匹配 → cells=80、totalCount=80、hasMore=false（不得出现占位行） |
| AT-06 | `OpenTypeControllerTest#buildUpdateDiscardsCancelledWork` | P0 | 取消标记为 true 时 `buildUpdate` 返回 null，过期结果不得应用到 UI |
| AT-07 | `OpenTypeControllerTest#wildcardMatchingRespectsPackageAndCase` | P1 | `*String` 等通配匹配包含 `java/lang/String`、`com/demo/StringHelper`，排除 `java/util/List`；大小写与包名匹配规则正确 |

### 4.3 常量池搜索（`SearchInConstantPoolsControllerTest`）

| 编号 | 测试方法 | 优先级 | 核心验证/断言 |
|---|---|---|---|
| AT-08 | `SearchInConstantPoolsControllerTest#cacheKeyAndPrefixKeepVersionAndIndexName` | P0 | `buildCacheKey(9,"strings","Exception") == "9***strings***Exception"`；前缀 `"9***strings***Exceptio"`；index 名称或版本变化使 key 不同 |
| AT-09 | `SearchInConstantPoolsControllerTest#wildcardAndDotMatching` | P1 | 通配符匹配 `getValue`/`setValue`；`.` 为字面量而非任意字符：`a.b` 匹配自身、不匹配 `axb` |
| AT-10 | `SearchInConstantPoolsControllerTest#typeMatchingUsesSimpleTypeNameAndHonorsCancellation` | P0 | 类型匹配使用简单名：`String` 匹配 `java/lang/String`、`com/demo/StringHelper`，不匹配 `java/util/List`；`'*'` 返回 3 个 key；取消时返回空结果 |

### 4.4 扩展、窗口几何与层级（app 模块）

| 编号 | 测试方法 | 优先级 | 核心验证/断言 |
|---|---|---|---|
| AT-11 | `ExtensionServiceTest#loadsServiceProviderFromExtJar` | P0 | 测试内用 JDK 编译器编译并打包真实 `ext/*.jar`；通过 `ServiceLoader` 加载到 1 个扩展 provider，`describe()=="extension"`（验证扩展 ClassLoader 不被应用 ClassLoader 覆盖） |
| AT-12 | `WindowGeometryTest#restoresNegativeCoordinatesOnSecondaryMonitor` | P1 | 副屏负坐标配置 `(-1800, 100, 800, 600)` 原样恢复 |
| AT-13 | `WindowGeometryTest#offscreenWindowFallsBackToCenteredDefault` | P1 | 窗口位置离屏时回退为 1920×1080 主屏居中默认 `(460, 170, 1000, 700)` |
| AT-14 | `WindowGeometryTest#enforcesMinimumSizeAndClampsToScreen` | P1 | 最小尺寸 760×480 生效；超大窗口钳制到屏幕可用范围（1920×1040）并归位 `(0,0)`；小窗口钳制到屏幕内 `(10,10)` |
| AT-15 | `WindowGeometryTest#smallScreenShrinksDefaultAndMinimumSizes` | P1 | 800×600 小屏上默认尺寸与最小尺寸同步收缩为 800×600，位置 `(0,0)` |
| AT-16 | `OpenTypeHierarchyViewTest#buildHierarchyReturnsNullWhenCancelled` | P1 | 取消标记为 true 时层级构建返回 null |
| AT-17 | `OpenTypeHierarchyViewTest#buildHierarchyHandlesMissingTypeFactoryWithoutThrowing` | P1 | 类型工厂缺失时返回 null，不抛异常 |
| AT-18 | `OpenTypeHierarchyViewTest#hierarchyHasNodeAndDepthLimits` | P1 | `MAX_HIERARCHY_NODES` 在 (0,1000]、`MAX_HIERARCHY_DEPTH` 在 (0,64]（防失控遍历） |

### 4.5 索引器、Java 21 兼容与缓存（services 模块）

| 编号 | 测试方法 | 优先级 | 核心验证/断言 |
|---|---|---|---|
| AT-19 | `ClassFileIndexerProviderTest#indexProducesExpectedDeclarations` | P0 | 索引 `AbstractIndexerProvider` 生成类型声明；方法索引含 `getPathPattern`；字段索引含 `externalSelectors` |
| AT-20 | `ClassFileIndexerProviderTest#concurrentIndexingDoesNotContaminateOtherIndexes` | P0 | 多线程并发索引多个 class，60 秒内完成、无异常、每个索引只含自己的期望类型（无交叉污染） |
| AT-21 | `Java21ClassCompatibilityTest#asmIndexesJava21ClassMajor65` | P0 | 用 JDK `javac --release 21` 真实编译 record/sealed/switch pattern 语料，class major=65；ASM 索引出 `corpus/Java21Features`、`$Circle`、`$Rectangle`、方法 `area` 与对 `Shape` 的引用 |
| AT-22 | `Java21ClassCompatibilityTest#typeFactoryReadsJava21RecordTypes` | P0 | TypeFactory 读取外部类 `corpus/Java21Features`（含方法 `area`）与 record 类 `corpus/Java21Features$Circle`（含方法 `radius`），名称与成员正确 |
| AT-23 | `Java21ClassCompatibilityTest#jdCoreJava21DecompileResultIsRecorded` | P1 | 反编译管线返回非空 `TypePageData` 与非空文本（仅记录当前 JD-Core 结果）；**不校验 Java 21 语义正确性**，当前 JD-Core 1.1.3 的 `ClassCastException`/部分输出属 KL-02 |
| AT-24 | `BoundedCacheTest#evictsEldestEntryInAccessOrder` | P1 | 容量 2 的访问顺序 LRU：访问 `a` 后 `b` 被淘汰；最终 size=2 |
| AT-25 | `BoundedCacheTest#enforcesWeightLimitAndSkipsOversizedValue` | P1 | 权重上限 5 生效；单个超大 value 不进入缓存；`totalWeight <= 5` |
| AT-26 | `BoundedCacheTest#concurrentAccessKeepsSizeBound` | P1 | 并发读写 30 秒内完成、无异常；size≤32、totalWeight≤64 |

### 4.6 WAR classes 路径与匹配器（services 模块）

| 编号 | 测试方法 | 优先级 | 核心验证/断言 |
|---|---|---|---|
| AT-27 | `WarClassesPathTest#warClassesUseInternalNameWithoutWebInfPrefix` | P0 | 合成 WAR 中 `WEB-INF/classes/...` 类：内部名去掉 `WEB-INF/classes/` 前缀（`org/jd/gui/util/matcher/DescriptorMatcher`）；反编译不以 `// INTERNAL ERROR` 开头且输出 `package org.jd.gui.util.matcher;`，不得出现 `WEB-INF.classes`；`ContainerLoader` 能用带前缀路径加载同包类并返回字节 `other`；`ClassFilePage` 内部类查找支持前缀且找到 `$DataPrinter`；dispose 后 WAR ZIP FS 关闭 |
| AT-28 | `DescriptorMatcherTest#testMatchFieldDescriptors` | P1 | 字段描述符精确/通配匹配：`?`、`*`、基本类型、对象类型 `Ltest/Test;`、数组 `[Z`、多维数组 |
| AT-29 | `DescriptorMatcherTest#testMatchMethodDescriptors` | P1 | 方法描述符精确/通配匹配：`()I`、`(I)I`、`(IJ)I`、对象参数/返回值、多维数组、`(*)` 通配；`I` 与方法 `I` 不匹配 |

### 4.7 页面取消、查找辅助与行号（services 模块）

| 编号 | 测试方法 | 优先级 | 核心验证/断言 |
|---|---|---|---|
| AT-30 | `ClassFilePageCancellationTest#preferencesChangeCancelsWithoutInterruptingRunningDecompile` | P0 | 首次反编译启动后修改偏好：取消请求但不得中断运行中的反编译线程（`isInterrupted()==false`）；新结果写入页面缓存文本；最终文本不以 `// INTERNAL ERROR` 开头（防 ZipFS `ClosedByInterruptException` 回归） |
| AT-31 | `ClassFilePageTest#testMatchQueryAndAddDocumentRange` | P1 | `ClassFilePage` 查询匹配并添加文档高亮范围（3 组断言 ranges.size()==1） |
| AT-32 | `ClassFilePageTest#testMatchFragmentAndAddDocumentRange` | P1 | `ClassFilePage` 片段匹配并添加文档高亮范围（多组 ranges 1/2 条断言） |
| AT-33 | `ClassFilePageTest#testMatchScope` | P1 | `matchScope` 对 null/空/全名/`*/lang/String`/`*/String`/`Test` 的作用域匹配规则 |
| AT-34 | `CustomLineNumbersPageTest#binarySearchMatchesLegacyLinearScan` | P0 | 行号二分查找与旧线性扫描在随机/背景映射及所有查询 target 上结果完全一致 |
| AT-35 | `CustomLineNumbersPageTest#incrementalSetLineNumberMatchesLegacyLinearScan` | P0 | 增量 `setLineNumber` 后的查找结果与线性参考实现一致 |
| AT-36 | `Java21SourceCompatibilityTest#java8SyntaxStillAnalyzesWithDeclarationsAndReferences` | P0 | Java 8 源码（含 lambda 等）分析后文本不变；声明包含 `demo/Java8Sample` 及过滤声明；引用非空 |
| AT-37 | `Java21SourceCompatibilityTest#java21SyntaxProducesOnlyPartialDeclarationsWithJava7Grammar` | P1 | Java 21 源码经 Java 1.7 grammar 不抛异常；仅部分识别外部类/方法（`demo/Java21Sample-area-`）；`$Point`、`$Circle` 不在声明中——记录 ANTLR 4.5/Java1.7 grammar 的已知限制（KL-03） |
| AT-38 | `JavaFilePageTest#testMatchQueryAndAddDocumentRange` | P1 | **空方法占位（无断言）**：保持基线测试名数量；不构成对 JavaFilePage 查询行为的实际验证，后续迭代应补充真实断言（见 KL-14） |
| AT-39 | `JavaFilePageTest#testMatchFragmentAndAddDocumentRange` | P1 | 同上，空方法占位，无实际断言 |
| AT-40 | `JavaFilePageTest#testMatchScope` | P1 | 同上，空方法占位，无实际断言 |
| AT-41 | `TypePageCoreTest#classFileDecompileProducesPureData` | P0 | `DescriptorMatcher` class 反编译为纯数据：文本 >200 字符、不以 `// INTERNAL ERROR` 开头、包含 `DescriptorMatcher`；声明含 `org/jd/gui/util/matcher/DescriptorMatcher`；引用非空；lineNumberMap 非空且 maxLineNumber>0 |
| AT-42 | `TypePageCoreTest#javaFileAnalysisUsesSingleParseTreeAndBuildsDeclarations` | P0 | 8 行 Java 源码分析文本不变；声明包含 `demo/Sample`、字段 `value-I`/`name-Ljava/lang/String;`、方法 `get-()I`/`set-(Ljava/lang/String;)V`；references/hyperlinks/strings 非空；maxLineNumber=8 |
| AT-43 | `TypePageCoreTest#typePageDataLineNumbersMatchExpected` | P1 | 3 行数据 maxLineNumber=3、lineNumberMap[1]=1、[3]=3；空数据 maxLineNumber=0、lineNumberMap=null |

### 4.8 单类/单测试复跑命令

```powershell
.\gradlew.bat test --tests "org.jd.gui.controller.DemWarIntegrationTest"
.\gradlew.bat test --tests "org.jd.gui.controller.OpenTypeControllerTest"
.\gradlew.bat test --tests "org.jd.gui.controller.SearchInConstantPoolsControllerTest"
.\gradlew.bat test --tests "org.jd.gui.service.indexer.ClassFileIndexerProviderTest"
.\gradlew.bat test --tests "org.jd.gui.service.Java21ClassCompatibilityTest"
.\gradlew.bat test --tests "org.jd.gui.util.container.WarClassesPathTest"
.\gradlew.bat test --tests "org.jd.gui.view.component.ClassFilePageCancellationTest"
```

---

## 5. 功能回归条目（手工 / GUI，FR-01 ~ FR-24）

> 手工条目在真实桌面环境执行（当前基线为 Windows x64），每次测试前备份 `%APPDATA%\jd-gui.cfg`，结束后恢复；启动前确认无旧 `JD-GUI.exe` 进程。除非特别说明，打开方式为 `build/jpackage/JD-GUI/JD-GUI.exe` 或 `java -jar build/libs/jd-gui-1.6.6.jar` 后打开 `dem.war`。

- 编号：FR-xx | 优先级 | 场景/前置 | 操作步骤 | 预期结果 | 基线现状/证据
  （为便于阅读，拆成下表）

| 编号 | 优先级 | 场景 / 前置 | 操作步骤 | 预期结果 | 基线现状 / 证据 |
|---|---|---|---|---|---|
| FR-01 | P0 | JDK 21 直接运行 fat JAR | 设置 `JAVA_HOME` 为 Temurin 21；执行 `java -jar build\libs\jd-gui-1.6.6.jar dem.war` | 主窗口出现，标题 `dem.war - Java Decompiler`，UI 可操作，无未处理异常 | 已通过（报告 2.4） |
| FR-02 | P0 | 自包含 app-image、干净环境 | 备份配置；关闭 shell 的 `JAVA_HOME`，`PATH` 仅保留 `C:\Windows\System32;C:\Windows`；启动 `build\jpackage\JD-GUI\JD-GUI.exe dem.war` | 不依赖本机 JDK 正常启动；窗口标题、响应正常；正常退出 | 已通过（报告 2.4：清空 JAVA_HOME/PATH 启动成功，退出残留临时文件 0） |
| FR-03 | P0 | dem.war 打开与全量索引 | 打开 `dem.war`；展开根节点；等待索引完成；观察状态栏/搜索可用性 | 树显示 `META-INF`、`WEB-INF`、`jdbcdriver`、`resources` 等；索引完成且期间窗口可拖动/菜单可响应；无异常/卡死 | 已通过（AT-01 / 探针；索引 3 次中位数 13,395ms） |
| FR-04 | P0 | dem.war 的 `WEB-INF/classes` 与 `WEB-INF/lib/dem.jar` | 展开 `WEB-INF` → 选中 `classes`；再展开 `WEB-INF/lib/dem.jar` → `com.dameng` → 打开 `JNIUtil.class`、`NativeLibraryDependencyTool.class` | `classes` 为空目录（ZIP 中仅 0 字节目录条目），右侧空白属预期、不报错；`dem.jar` 展示 `com.dameng` 等包；`JNIUtil.class` 显示 `package com.dameng;` 和 `class JNIUtil`，无 `// INTERNAL ERROR //` | 已通过（语料核查 + 探针；2026-12-20） |
| FR-05 | P0 | 多标签快速切换（ZipFS 回归） | 展开 `WEB-INF/lib/aircompressor-2.0.3.jar` → `io.airlift.compress.lz4`；快速打开 `Lz4Codec`、`Lz4Constants`、`Lz4Compressor`、`Lz4RawCompressor` 四个标签，来回切换并在每页查找/复制/保存一次 | 4 个标签全部显示源码，均无 `// INTERNAL ERROR //`；日志/控制台无 `ClosedChannelException`/`ClosedByInterruptException`；切换不重置文本；查找/复制/保存读取的是当前文本 | 已通过（报告 2.5 + app-image 运行时探针 4 标签全部显示源码；AT-30 回归） |
| FR-06 | P0 | 旧式 WAR 的 `WEB-INF/classes` 类 | 准备一个 class 位于 `WEB-INF/classes/com/dameng/...` 的 WAR（或使用测试合成 WAR 经真实 App 树打开）；打开类页面并展开内部类、点击同包类型超链接；右键 Save | 源码首行为 `package com.dameng;`（或对应包），不得出现 `package WEB-INF.classes...`；同包引用/内部类可解析；保存文件路径与包名正确；无 INTERNAL ERROR | 已通过（AT-27 + 合成 WAR App 树探针；2026-12-20） |
| FR-07 | P0 | Open Type 搜索与交互 | 打开 Open Type 搜索（菜单/工具栏快捷键）；输入 `Ser` 等待结果；快速追加/删除字符、清空再输入；输入 `*String` 验证通配 | `Ser` 显示 383 条匹配、列表最多 80 项并提示还有更多；仅最后一次请求更新 UI，无过期结果覆盖；输入/删除过程 UI 不冻结 | 数据/逻辑已通过（AT-03~07、AT-01）；GUI 手工全流程待补测 |
| FR-08 | P0 | 常量池搜索与取消 | 打开常量池搜索；输入 `Except*`；尝试通配符/带点字符串；搜索中立即关闭/取消 | `Except*` 命中 142 个 key；通配与字面量 `.` 正确；取消后不再回填旧结果，无异常 | 数据/逻辑已通过（AT-08~10、AT-01）；GUI 手工待补测 |
| FR-09 | P1 | 类型层级视图 | 打开任意 class（如 `com.dameng.JNIUtil` 或 `java.lang.String` 所在类）；打开 Open Type Hierarchy；尝试取消/缺失类型场景 | 层级树显示根与父/子类型；节点/深度受上限保护；取消不弹错误；缺失类型不抛异常 | 逻辑已通过（AT-16~18、AT-01）；GUI 手工待补测 |
| FR-10 | P0 | 类页面查找/复制/跳转 | 在 class 页面打开查找栏，搜索方法名/常量；复制选中文本；点击超链接/Go To 跳转；修改反编译偏好（realign/escape）后再查找 | 查找高亮/计数正确；复制内容与当前显示一致；超链接跳到目标类型/方法；偏好修改后新文本生效且查找读取新文本（`AbstractTextPage.cachedText` 同步） | 逻辑已通过（AT-30、AT-31~33、AT-41）；GUI 手工待补测 |
| FR-11 | P0 | 单文件保存 | 右键某个 class → Save；保存到可写目录；再次保存到只读目录/取消保存 | 生成文件含 `/* Location:` 与 `JD-Core Version`，内容完整；取消不产生文件；只读/无权限显示错误且源页面不损坏；保存过程 UI 可响应 | 自动逻辑已通过（AT-01）；GUI 手工待补测 |
| FR-12 | P0 | Save All 与取消/失败 | 打开 dem.war 或中等 JAR，执行 Save All 到目录；在进度中取消；检查失败文件与错误提示 | 完成后文件数量/目录结构与源码一致；取消停止后续写入；失败路径有明确错误；EDT 不冻结 | 未覆盖（待补测） |
| FR-13 | P0 | 关闭标签/容器/退出清理 | 打开 dem.war 后关闭标签/关闭容器；重复打开关闭（至少 20 次）；退出时仍有索引/搜索任务在跑 | 进程正常退出无挂起；`%TEMP%\jd-gui.tmp.*` 相对测试前无新增；ZIP FS 关闭；无 `ClosedChannelException` | 自动化已通过（AT-01、AT-02：20 次循环 0 残留）；GUI 退出多任务待补测 |
| FR-14 | P1 | 窗口几何与多屏恢复 | 调整主窗口到 1000×700 以上、移动分割栏；放到副屏负坐标后退出重启；把配置改为离屏后启动；执行 Reset Window Layout | 默认 1000×700、最小 760×480；负坐标副屏可恢复；离屏回退居中；分割栏位置持久化；Reset 可恢复默认 | 逻辑已通过（AT-12~15）；实机多屏 GUI 待补测 |
| FR-15 | P1 | UI 布局与状态栏 | 检查主窗口/对话框/查找栏/状态栏显示；观察搜索防抖与状态提示；拖动窗口/缩放 | 控件无重叠/关键内容不裁切；状态栏提示正确；搜索防抖不逐键卡顿；对话框有 owner/正确 pack | 待补测（基线无截图走查记录） |
| FR-16 | P1 | 配置兼容与损坏恢复 | 备份 `%APPDATA%\jd-gui.cfg`；用旧配置启动、加入未知 UI key、放入损坏 XML；退出重启 | 旧配置可读；未知 key 不导致崩溃；损坏配置回退或明确提示且保留共享偏好；窗口几何/偏好正确恢复 | 待补测 |
| FR-17 | P1 | 外部 SPI 扩展 | 在 jar 同级 `ext/` 目录（`build/libs/ext` 或 app-image `app/ext`）放入带 `META-INF/services/...` 的扩展 JAR；启动查看扩展生效 | 扩展 provider 被 ServiceLoader 发现，行为生效；无扩展目录时正常启动 | 自动测试已通过（AT-11 合成扩展）；真实第三方扩展待补测 |
| FR-18 | P1 | Java 源码页面与解析 | 打开含 `.java` 的 JAR/目录中的 Java8 源码；查看语法高亮、声明/引用、超链接、查找；打开 Java21 源码观察 | Java8 源码解析出声明/引用、超链接可用、无异常；Java21 源码不崩溃但仅部分声明（已知限制 KL-03） | Java8/21 解析逻辑已通过（AT-36、AT-37、AT-42）；GUI 交互待补测 |
| FR-19 | P1 | 大文本与长行 | 打开 5–10MB Java/日志文件（后续固定语料 `large-workload`）；滚动、查找、复制、调整行号 | 行号正确（二分查找与线性一致）；滚动/查找无明显秒级冻结；内存无异常增长 | 行号算法已通过（AT-34/35）；大文本基线与手工待补测 |
| FR-20 | P1 | 搜索防抖/取消/版本失效 | 在 Open Type/常量池搜索快速连续输入/删除/关闭面板；索引重建后重复相同查询 | 仅最后请求生效；取消/关闭后无结果回填；索引版本变化后旧缓存不命中；列表上限正确 | 逻辑已通过（AT-03~10）；GUI 手工待补测 |
| FR-21 | P1 | 空目录/损坏 ZIP/无权限 | 选中空目录（如 dem.war 的 `WEB-INF/classes`）；打开损坏 ZIP/不可读文件；保存到只读目录 | 空目录不报错/show 空白；损坏文件有清晰错误提示且不崩溃；只读保存失败可追踪、源不损坏 | 空目录已验证（FR-04）；错误路径待补测 |
| FR-22 | P1 | module-info / JMOD / `classes/` 前缀 | 打开带 `module-info.class` 的 JAR 或 JDK `jmod`；查看 module-info 页面与 `classes/` 下 class | `ModuleInfoFilePage` 正常显示模块信息；`classes/` 前缀不进入包名；同包/内部类解析正确 | 实现已包含（`ContainerEntryUtil`/`ModuleInfoFilePage`）；手工待补测 |
| FR-23 | P0 | EDT 响应性（手工） | 索引 dem.war 期间拖动窗口、滚动树、打开菜单；在 80 个后台反编译期间观察窗口响应 | 无秒级冻结；EDT 心跳 P95 < 100ms（自动测试断言 < 200ms）；后台任务完成后页面正确 | 自动已通过（AT-01：3 次 P95=0ms，max 12–55ms）；GUI 手工待补测 |
| FR-24 | P2 | 键盘与可访问性 | 仅用键盘完成打开/树导航/切标签/查找/设为焦点；检查 tooltip、context menu、高对比度/字体回退 | 主要操作可键盘完成、焦点可见、无快捷键冲突；tooltip/菜单/dialog owner 正常；字体回退可读 | 待补测（计划第 12 节矩阵） |

---

## 6. 构建、产物与静态检查条目（BD-01 ~ BD-15）

| 编号 | 优先级 | 条目 | 步骤/命令 | 预期结果 | 基线现状 / 证据 |
|---|---|---|---|---|---|
| BD-01 | P0 | 全量 clean 构建 | `.\gradlew.bat clean test jar packageWindows` | `BUILD SUCCESSFUL`；43 项测试全部通过；无旧 DEB/RPM/launch4j 任务参与 | 已通过（2026-12-20；脚本 + 3 次复跑） |
| BD-02 | P0 | Wrapper 与 JDK toolchain | 检查 `gradle/wrapper/gradle-wrapper.properties`、根 `build.gradle`、`java -version` | Gradle 8.9；JDK 21 toolchain；`options.release=21`；UTF-8 | 已通过（文件核查 + 脚本输出） |
| BD-03 | P0 | 依赖版本锁定与仓库 | 检查根 `build.gradle` `ext` 与 repositories；运行 `.\gradlew.bat dependencies` 抽查 | ASM 9.7.1、JD-Core 1.1.3、RSyntaxTextArea 3.0.4、ANTLR 4.5、JUnit 4.12；无 `jcenter()`；阿里云 public + Maven Central | 已通过（源码核查） |
| BD-04 | P1 | ANTLR 生成可重复 | 连续执行两次 `.\gradlew.bat :services:antlr4GenerateGrammarSource` | 第二次任务为 `UP-TO-DATE`；生成文件在 `services/src-generated/antlr/java/org/jd/gui/util/parser/antlr/` | 已通过（报告 M1 记录） |
| BD-05 | P0 | fat JAR Manifest | 脚本第 6 节或解压查看 `META-INF/MANIFEST.MF` | `Main-Class=org.jd.gui.App`；有 `SplashScreen-Image`；`JD-GUI-Version` 等于 `VERSION`；`JD-Core-Version` 存在 | 已通过（脚本） |
| BD-06 | P0 | SPI 合并完整性 | 脚本读取 JAR 内 `META-INF/services/*`，解析 provider 行并检查对应 `.class` 存在 | 描述文件 ≥ 12 个；provider 缺失 0 | 已通过（脚本：12 个，缺失 0） |
| BD-07 | P0 | fat JAR 排除项 | 脚本统计 JAR 条目 | `module-info.class` = 0；`META-INF/*.{SF,DSA,RSA,EC}` = 0 | 已通过（脚本） |
| BD-08 | P0 | JAR 指纹参照 | `Get-FileHash build\libs\jd-gui-1.6.6.jar -Algorithm SHA256` | 基线未改代码时匹配 `2BBD9E8A...`（3,316,060 字节）；迭代改动后记录新指纹且与同次 app-image 内置 JAR 一致 | 已通过（脚本） |
| BD-09 | P0 | jdeps 模块与内部 API | `jdeps --multi-release <major> --ignore-missing-deps --recursive build\libs\jd-gui-1.6.6.jar`；`jdeps --jdk-internals build\libs\jd-gui-1.6.6.jar` | 顶层模块仅 `java.base/java.compiler/java.datatransfer/java.desktop/java.xml`（新增依赖需登记）；`--jdk-internals` 无输出 | 已通过（脚本：5 模块，internals 0 行） |
| BD-10 | P1 | jdeprscan forRemoval | `jdeprscan --release <major> --for-removal build\libs\jd-gui-1.6.6.jar` | 仅已知 RSyntaxTextArea 3.0.4 的 `AccessControlException (forRemoval=true)`（ParserManager/TokenMakerFactory/IconGroup，共 5 行）；项目自身无新增 | 已通过（脚本：5 行均为已知例外） |
| BD-11 | P2 | 编译弃用警告基线 | `.\gradlew.bat clean compileJava` 统计 `-Xlint:deprecation` 输出 | 基线 services 有 34 条 JDK 21 系列弃用警告（`JTextComponent.modelToView/viewToModel`、`InputEvent.getModifiers`/`Event.*MASK`、`Toolkit.getMenuShortcutKeyMask`）；每次迭代不得无序增长，新增需登记 | 已记录（报告 2.3）；脚本未自动统计，需人工核对日志 |
| BD-12 | P0 | Windows app-image 打包 | `.\gradlew.bat packageWindows`；检查 exe 版本、runtime release、文件数 | `build/jpackage/JD-GUI/JD-GUI.exe` 存在；exe 版本资源 `1.6.6`；`runtime/release` 含 `JAVA_VERSION="21.0.13.1"`；357 文件约 154.5MB；内置 JAR 哈希与 `build/libs` 一致 | 已通过（脚本） |
| BD-13 | P0 | 自包含干净环境启动 | 见 FR-02；退出后检查 `%TEMP%\jd-gui.tmp.*` | 清空 `JAVA_HOME` 和最小 PATH 仍可启动打开 `dem.war`；正常退出后临时文件不新增 | 已通过（报告 2.4） |
| BD-14 | P1 | 构建任务不隐式打包 | 运行 `.\gradlew.bat test jar --console=plain` 后检查 build 产物/任务列表 | 不触发打包任务；DEB/RPM/launch4j/ProGuard 任务不存在或已移除；`packageWindows` 仅在显式调用时执行 | 已通过（build.gradle/任务列表核查） |
| BD-15 | P1 | 无旧构建硬依赖 | 检查 `build.gradle` 与各模块无 `rt.jar`、ProGuard、launch4j、ospackage 引用 | 仅依赖 JDK toolchain 与 Maven 依赖；`test jar packageWindows` 不依赖旧插件 | 已通过（源码核查） |

---

## 7. 性能与资源基准条目（PF-01 ~ PF-22）

### 7.1 测量规则

1. 使用同一台机器、同一 `JAVA_HOME`、同一测试 JVM 配置（`app` 模块 `maxHeapSize=4g`）、同一 `dem.war` 指纹；关闭占用 CPU 的其他任务。
2. `DemWarIntegrationTest` 会输出 `[dem.war] ...` 与 `[repeat] ...` 行，位于 `app/build/test-results/test/TEST-org.jd.gui.controller.DemWarIntegrationTest.xml` 的 `system-out`。
3. “冻结基准（3 次复跑）”为本文件冻结前在同一环境连续执行 3 次完整 `test`（43/43 通过）的中位数与范围；历史报告值为 [JDK21阶段升级验证报告.md](JDK21阶段升级验证报告.md) 的既有记录。
4. 计时类指标对比使用 **3 次中位数**：与冻结中位数相比 ≤ +10% 为 PASS；+10% ~ +20% 为 WARN（必须分析并记录接受或修复）；> +20% 为 FAIL（除非有书面 `ACCEPTED-DIFF` 并说明原因/后续计划）。
5. 确定性指标（类型/方法/字段/字符串/subtype 计数、OpenType total/cells/hasMore、30/30 反编译、引用数、临时文件 0、SPI 12、EDT P95 门限）必须精确满足或逐项解释原因。
6. 所有堆内存记录均为未强制 GC 的 `usedHeapMB`，只能看范围和趋势，不能当峰值/稳态绝对值。

### 7.2 基准表

| 编号 | 指标（采集字段） | JDK 8 旧基线 | JDK 21 历史报告（代表值/范围） | JDK 21 冻结基准（3 次中位数 [范围]） | 回归门槛 / 备注 |
|---|---|---:|---:|---:|---|
| PF-01 | 容器打开 / root children（`containerOpenMs` / `rootChildrenMs`） | 4 / 4 ms | 6 / 6 ms | 7 / 7 ms [7,7] | 计时 % 规则；记录项 |
| PF-02 | 全量索引（`indexMs`） | 12,584 ms | 11,799 ms [10,985–13,596] | 13,395 ms [12,836–14,655] | 计时 % 规则；对比冻结中位数；3 次复跑 |
| PF-03 | 索引计数（`types / methods / fields / strings / subtypes`） | 85,903 / 176,393 / 191,305 / 286,056 / 16,824 | 85,924 / 176,431 / 191,372 / 286,112 / 16,824 | 85,924 / 176,431 / 191,372 / 286,112 / 16,824（3 次一致） | 固定语料下必须精确匹配；任何变化需解释来源（ASM/JD-Core/corpus） |
| PF-04 | 索引后堆使用（`heapUsedMB`，未强制 GC） | 1,422 MB | 680 MB [548–1,239] | 545 MB [536–548] | 仅范围/趋势；3 次中位数 > 800MB 或 > 1,300MB 需排查；连续递增需排查泄漏 |
| PF-05 | OpenType `Ser` 匹配总数/列表上限（`total / cells / hasMore`） | 383 / 80 / true | 383 / 80 / true | 383 / 80 / true | 固定语料精确匹配；cells 不得 >80 |
| PF-06 | OpenType `Ser` 匹配耗时（`matchMs`） | 36 ms | 70 ms [44–70] | 65 ms [56–71] | 计时 % 规则 |
| PF-07 | OpenType `resolveTop80Ms` | 95 ms | 187 ms [123–187] | 202 ms [199–244] | JDK 8→21 的背景线程已记录可接受差异；后续对比冻结中位数：触发 +10% 分析、+20% 阻断，或绝对值 >300ms 需评审；EDT 不受影响 |
| PF-08 | 常量池 `Except*`（`keys / ms`） | 142 / 46 ms | 142 / 43 ms | 142 / 55 ms [46–60] | keys 精确 142；计时 % 规则 |
| PF-09 | 类型层级构建（`hierarchyMs`） | 18 ms | 10 ms | 14 ms [12–14] | 计时 % 规则；样本为 `org/java_websocket/AbstractWebSocket$1` |
| PF-10 | 30 个 class 反编译（`ok / totalMs / avgMs / refs`） | 30/30 / 525 ms / 17 ms / 1,191 | 30/30 / 566 ms / 18 ms / 1,191 | 30/30 / 721 ms / 24 ms / 1,191 [685–745] | ok 必须 30/30；refs 1,191 固定；计时 % 规则 |
| PF-11 | Java 源码解析（`javaParseMs / decls / refs`） | 7 ms / 1 / 1 | 22 ms / 1 / 1 | 19 ms [12–31] / 1 / 1 | decls/refs 精确 1/1；计时 % 规则 |
| PF-12 | 80 个后台反编译期间 EDT 心跳（`samples / p95Ms / maxMs`） | samples 243 / P95 0 / max 4 ms | samples 43 / P95 0 / max 40 ms | samples 63/69/57；P95 0；max 12–55 ms | **硬门限**：P95 < 100ms（自动断言 < 200ms）；不得出现可复现秒级冻结/EDT max ≥ 500ms |
| PF-13 | 单文件保存（`singleFileSaveMs / bytes`） | 9 ms / 1,235 B | 18 ms / 1,235 B | 22 ms [22–30] / 1,235 B | bytes 参考值（JD-Core 格式变化需允许但不得截断/变空）；计时 % 规则；取消保存不得创建文件 |
| PF-14 | 20 次打开/关闭（`lingeringTempFiles`） | 无残留 | 0 | 0（3 次一致），ZIP FS 关闭 | **硬门限**：必须 0；FileSystem 必须关闭 |
| PF-15 | app-image 体积/文件数 | — | 154.5 MB / 357 文件 | 154.5 MB / 357 文件 | 参考基线；增加 >10% 需说明原因（依赖/JDK 模块变化） |
| PF-16 | 冷启动/暖启动到主窗口 | — | 未建立 | 待补测 | 按执行方案 3.3：≥5 次，记录 P50/P95，区分冷/暖启动；建议目标 < 2s 冷启动（需实测后定稿） |
| PF-17 | 小/中/大 JAR 到首个树节点与索引完成 | — | 未建立 | 待补测 | 固定 `upgrade-testdata` 后建立；区分容器占位 vs 索引完成 |
| PF-18 | 打开 class 到首个源码可用 vs 占位页出现 | — | 未建立 | 待补测 | 必须分别记录“加载占位页出现”和“内容计算完成” |
| PF-19 | 大文本 5–10MB 查找/滚动/复制响应 | — | 未建立 | 待补测 | 记录 P50/P95 与 EDT 心跳；不得有可复现秒级冻结 |
| PF-20 | Save All 吞吐与取消延迟 | — | 未建立 | 待补测 | 记录开始/取消到停止写入延迟、导出文件数 |
| PF-21 | 峰值堆、稳态堆、直接内存、文件句柄、线程数 | — | 部分（heap 范围） | 待补测 | 使用 JFR/VisualVM/OS 句柄统计；连续 50 次开关容器检查线性增长 |
| PF-22 | 空闲 CPU 与 2h 连续 / 8h 空闲恢复 | — | 未建立 | 待补测 | 无崩溃、死锁、明显泄漏；空闲 CPU 接近基线（记录值） |

> 说明：PF-16 ~ PF-22 为执行方案 3.3/13.2 要求但当前基线尚未采集的项；在后续迭代补齐前，它们不构成对既有结论的阻断，但发布候选（L3）必须补齐并写入回归记录。任何未建基线项不得伪造数值。

### 7.3 指标采集命令

```powershell
# 完整测试并输出指标（stdout 也会显示 [dem.war] 行）
.\gradlew.bat clean test --console=plain

# 从 JUnit XML 提取指标行（脚本第 4 节也会输出并保存到 build/regression-report/demwar-metrics-*.txt）
$f='app\build\test-results\test\TEST-org.jd.gui.controller.DemWarIntegrationTest.xml'
[xml]$x=Get-Content -Raw $f
($x.SelectSingleNode('//testsuite/system-out').InnerText -split "`r?`n") |
  Where-Object { $_ -match '^\[dem\.war\]|^\[repeat\]' }

# 连续 3 次复跑取中位数（每次移除测试结果以强制 Gradle 重新执行 test 任务）
1..3 | ForEach-Object {
  Remove-Item app\build\test-results,services\build\test-results -Recurse -Force -ErrorAction SilentlyContinue
  .\gradlew.bat --console=plain test
}
```

---

## 8. 兼容性、显示与长稳矩阵（CM-01 ~ CM-17）

| 编号 | 场景/矩阵项 | 优先级 | 步骤/判定标准 | 基线现状 |
|---|---|---|---|---|
| CM-01 | Windows 10/11 x64 基本运行 | P0 | app-image 启动/打开 dem.war/索引/反编译/保存/退出；文件锁释放 | 已通过（当前 Windows x64 验证机；每次记录具体 OS build） |
| CM-02 | DPI 100%/125%/150%/200% 与混合 DPI 多屏 | P1 | 在各缩放比例与混合 DPI 多屏下检查窗口、文字、对话框、图标无裁切/重叠；窗口可恢复 | 未验证（仅 `WindowGeometryTest` 逻辑覆盖） |
| CM-03 | 负坐标副屏/多显示器 | P1 | 将窗口拖到主屏左/上方的副屏负坐标，退出重开恢复原位置；断开副屏后启动回退居中 | 逻辑已通过（AT-12~15）；实机待补测 |
| CM-04 | 中文/Unicode/长路径 | P1 | 打开含中文/日文/emoji/长路径（>260 字符）的目录/JAR/WAR；保存到中文路径 | 未验证（待补测） |
| CM-05 | 输入法（中文/日文等）与剪贴板 | P1 | 在查找栏/编辑区输入中文、日文、emoji；复制粘贴 | 未验证（待补测） |
| CM-06 | 键盘导航、焦点、高对比度、字体回退 | P2 | Tab/Shift+Tab 走查全部主控件；开启高对比度/缺字体环境 | 未验证（待补测） |
| CM-07 | macOS | P1（如发布 macOS） | 菜单/文件打开/quit handler/Retina/签名/公证 | 未验证；`OsxApp` 已迁移到 `java.awt.Desktop` 且可编译，但未在真实 macOS 运行，**暂不宣称支持** |
| CM-08 | Linux x64 | P1（如发布 Linux） | GTK 3.20+、X11/Wayland、DEB/RPM、字体、输入法 | 未验证，**暂不宣称支持** |
| CM-09 | 无预装 JDK/JavaFX 的干净环境 | P0 | 清空 JDK 环境启动自包含 app-image 并完成核心流程 | 已通过（FR-02，报告 2.4） |
| CM-10 | 50 次打开/关闭容器 | P0 | 循环打开/关闭容器（含嵌套 JAR）50 次，记录临时文件、堆、线程/句柄趋势 | 自动 20 次通过（AT-02）；50 次长稳未执行（待补测） |
| CM-11 | 2 小时连续操作 | P1 | 连续索引/反编译/搜索/保存 2h；无崩溃、死锁、明显泄漏；记录堆/线程/句柄 | 未执行（待补测） |
| CM-12 | 8 小时空闲/恢复 | P1 | 空闲 8h 后唤醒操作；无崩溃、死锁、明显泄漏 | 未执行（待补测） |
| CM-13 | 执行方案 11.4 核心 UI 自动化 14 场景 | P1 | 启动打开 JAR；展开树打开 class；50 标签开关；Open Type 连续输入/快速删除；常量池搜索取消；超链接/Go To；查找/复制/拖放/剪贴板；Save/Save All/取消；改偏好重启恢复；FX/ Swing 共享配置；最小化最大化多屏；中文 IME/长 Unicode 路径；无网络/慢网络；退出时任务运行中 | 部分被单元/集成测试覆盖（AT）；真实 GUI 自动化脚本尚未建立（待补测） |
| CM-14 | JavaFX 混合阶段（M5/M6，后续） | P1（FX 发布时 P0） | 在 L2/L3 基础上追加：`--ui=swing` 回退零回归；FX/EDT 无双线程死锁；TestFX 在带显示环境运行；SwingNode 焦点/输入法/popup；FX 启动/内存增量单独报告；共享配置一致 | 不适用当前 Swing 基线；后续阶段建立 |
| CM-15 | 安装包（MSI/EXE 安装器/DEB/RPM/签名） | P1（发布时） | 安装、升级、卸载、文件关联、干净机器运行、签名验证 | 当前仅 app-image；未生成签名 MSI/EXE/DEB/RPM，未验证 |
| CM-16 | 真实第三方扩展兼容 | P1 | 使用真实外部扩展 JAR（非测试合成）验证加载/依赖冲突/错误提示 | 未验证（仅 AT-11 合成扩展） |
| CM-17 | 异常容器/权限/网络 | P1 | 损坏 ZIP、截断 JAR、无权限目录、只读目录、Maven 源慢/断网 | 未验证（待补测）；AT 已覆盖取消/无临时文件，不代表异常 UI 路径 |

---

## 9. 已知限制与例外清单（KL-01 ~ KL-15）

> 每次迭代必须复核本节：若新版本修复了某项，将其从 KNOWN-LIMITATION 移出并补充自动化断言；若出现新限制，登记编号、原因、支持等级和后续计划。已知限制不是“无需验证”，对应测试条目仍必须执行并确认行为未意外恶化。

| 编号 | 类别 | 基线事实/限制 | 影响/判定规则 | 关联条目 |
|---|---|---|---|---|
| KL-01 | ASM/JDK 版本 | ASM 9.7.1 可读取 Java 21 class（major 65）；尚不支持 JDK 25（major 69） | 后续 M3 需 ASM 9.8+、Gradle 9.1+、JDK 25；在此之前遇 major 69 报 `Unsupported class file major version` 不视为回归 | AT-21/22、BD-03 |
| KL-02 | JD-Core 1.1.3 | 对 Java 21 record/switch pattern 语料实测抛 `ClassCastException: ConstantClass cannot be cast to ConstantMethodType`（多次），仅输出不完整/非标准源码（如 `class Circle extends Record implements Shape`） | 不视为回归；不能宣称支持 Java 21 新语义反编译；后续独立评估 JD-Core 升级/兼容分支 | AT-23、FR-18 |
| KL-03 | ANTLR 4.5 / Java 1.7 grammar | Java 8 常见语法解析正常；Java 21 record/sealed/switch pattern 仅部分识别并出现错误描述（如 record 被建模为 `L*/record;` 方法描述） | 不视为回归；需独立升级 grammar/解析器，不混入宿主 JDK 升级 | AT-37、FR-18 |
| KL-04 | 性能差异 | OpenType 前 80 项元数据解析（`resolveTop80Ms`）JDK 21 冻结中位数 202ms（199–244）相对 JDK 8 基线 95ms 较慢，历史报告记录 123–187ms | 位于后台搜索线程，EDT P95 仍为 0ms；按方案门槛记录为可接受差异；后续若 >202ms 的 +20% 或 >300ms 需分析/优化（类型元数据缓存或减少预解析） | PF-07、FR-07 |
| KL-05 | RSyntaxTextArea 3.0.4 | `jdeprscan --for-removal` 发现 `java.security.AccessControlException (forRemoval=true)`，涉及 `ParserManager`、`TokenMakerFactory`、`IconGroup`（5 行输出，含重复加载路径） | 依赖升级阶段单独处理；项目自身无 forRemoval API 告警；新增告警需人工复核 | BD-10 |
| KL-06 | 编译警告 | services 模块有 34 条 JDK 21 系列弃用警告（`JTextComponent.modelToView/viewToModel`、`InputEvent.getModifiers`/`Event.*MASK`、`Toolkit.getMenuShortcutKeyMask`） | 当前不影响运行，列入后续清理；每次迭代不得无序增长 | BD-11 |
| KL-07 | 打包链 | 已移除 ProGuard 混淆、launch4j、DEB/RPM/ospackage；当前交付未混淆 JAR + `packageWindows` app-image；未生成签名 MSI/EXE 安装器 | 旧 job/产物不作为回归对象；m4 再评估 shrinker/安装器 | BD-14/15、CM-15 |
| KL-08 | 跨平台 | `OsxApp` 已迁移标准 `java.awt.Desktop` 并可编译，但未在真实 macOS 运行；Linux/macOS 打包未验证 | 不宣称 macOS/Linux 已支持；发布对应平台前必须实机验证 | CM-07/08 |
| KL-09 | 扩展验证 | 仅通过测试内合成的扩展 JAR 验证 ServiceLoader/扩展 ClassLoader；尚未用真实第三方扩展包人工验证 | 每次迭代保留 AT-11；真实扩展验证列入 L3 待补测 | AT-11、FR-17、CM-16 |
| KL-10 | 测试语料供给 | `dem.war` 未纳入 git，集成测试依赖工作区根目录文件；`app/build.gradle` 通过 `jdgui.test.demwar` 注入路径；无文件时 AT-01 会被 `Assume` 跳过 | 官方回归要求固定 SHA-256；CI 必须按执行方案固定语料供给；跳过者按 FAIL 处理（脚本） | 2.3、G7、AT-01 |
| KL-11 | 旧 JDK 8 产物 | 根目录 `jd-gui-1.6.6.exe`/`jd-gui-1.6.6.jar` 与 `build/launch4j/jd-gui.exe` 为旧 JDK 8 构建，不含 JDK 21 适配与两处修复 | 不得用于当前基线回归；清理前人工明确 | 2.2 |
| KL-12 | dem.war 结构 | `dem.war` 的 `WEB-INF/classes/` 在 ZIP 中为空目录（1 个 0 字节目录条目，0 个 class/资源），全部业务 class 在 `WEB-INF/lib/*.jar`（自身代码在 `WEB-INF/lib/dem.jar`） | 点击 `WEB-INF/classes` 右侧空白属预期；不得据此判定解析失败；查看自身类请展开 `WEB-INF/lib/dem.jar` | FR-04、2.3.1 |
| KL-13 | 旧式 WAR 路径修复边界 | 已修复 `WEB-INF/classes/`/JMOD `classes/` 前缀剥离（`ContainerEntryUtil`），合成 WAR 已通过；尚无用户真实旧式 WAR 的实机回归记录 | 若用户提供含 class 的旧式 WAR，应新增为固定语料并执行 FR-06 | AT-27、FR-06 |
| KL-14 | 手工/长稳未覆盖 | DPI、多屏实机、IME、配置损坏、Save All、长稳 2h/8h、真实扩展、异常容器等尚未执行（详见 FR/CM 的“待补测”） | 发布候选（L3）前必须补齐；不得把未执行记为通过 | 5/8 节 |
| KL-15 | 基线工作区状态 | `upgrade/jdk21` 的 JDK 21 升级与两处修复已提交为 `2028434`（父基线 `a020b81`）；`VERSION` 与根 `build.gradle` 版本仍为 `1.6.6` | 后续迭代提交后同步更新实际 commit；版本号升级需同步 `VERSION`、`build.gradle`、文档与基线 JSON | 1 节、BD-05 |

---

## 10. 每次回归必须记录的数据模板

将本模板复制到 `JDKxx阶段回归验证记录.md`（或 `regression-reports/YYYYMMDD-<stage>.md`），并附 `build/regression-report/` 报告与日志路径。

```markdown
## 回归记录：<阶段/版本>（YYYY-MM-DD）

### 1. 环境与基线
- 分支 / commit：<branch> @ <sha>（未提交变更：是/否，<数量> 项）
- 冻结基线：jdk21-swing-2026-12-20（或新基线名称/日期）
- 操作系统 / CPU / 内存 / 屏幕缩放：
- JAVA_HOME / java -version：
- Gradle wrapper / 依赖版本（ASM / JD-Core / RSyntaxTextArea / ANTLR）：
- dem.war 大小 / SHA-256（与基线一致：是/否）：

### 2. 构建与自动化
- 执行命令：
- 构建结果（BUILD SUCCESSFUL / 失败原因）：
- JUnit XML：<n> 文件；测试总数 / 通过 / 失败 / 跳过：
- 基线 43 项测试：全部存在且通过：是/否（缺失或失败列表）：
- 脚本报告：build/regression-report/regression-<timestamp>.md
- 脚本结论：PASS / FAIL；WARN 列表：

### 3. 产物与静态扫描
- fat JAR：size=_______ sha256=_______
- Manifest：Main-Class / JD-GUI-Version / JD-Core-Version：
- SPI：描述文件数=____，provider 缺失=____
- module-info.class / 签名文件：____ / ____
- app-image：exe size=____ FileVersion=____ ProductVersion=____
- runtime JAVA_VERSION=____；app-image files=____ size=____MB；内置 JAR 哈希一致：是/否
- jdeps 顶层模块：
- jdeps --jdk-internals 行数（必须 0）：
- jdeprscan forRemoval：总数____ / 已知 AccessControlException____ / 其他____
- 新增/变化告警与处理：

### 4. 性能记录（同环境 3 次中位数，单位见 PF 表）

| 编号 | 指标 | 本次 3 次值 | 中位数 | 冻结基线中位数 | 变化% | 判定（PASS/WARN/FAIL/ACCEPTED-DIFF） |
|---|---|---:|---:|---:|---:|---|
| PF-02 | indexMs |  |  | 13,395 |  |  |
| PF-04 | heapUsedMB |  |  | 545 |  |  |
| PF-06 | openType matchMs |  |  | 65 |  |  |
| PF-07 | resolveTop80Ms |  |  | 202 |  |  |
| PF-08 | constantPool ms |  |  | 55 |  |  |
| PF-10 | 30 class decompile totalMs / avgMs / refs |  |  | 721 / 24 / 1,191 |  |  |
| PF-12 | EDT samples / P95 / max |  |  | P95 0 / max ≤55 |  |  |
| PF-13 | singleFileSave ms / bytes |  |  | 22 / 1,235 |  |  |
| PF-14 | lingeringTempFiles |  |  | 0 |  |  |
| 其他 PF |  |  |  |  |  |  |

- 确定性值核对：types / methods / fields / strings / subtypes = ____ / ____ / ____ / ____ / ____（与基线 PF-03 一致：是/否；差异说明）
- OpenType：total=____ cells=____ hasMore=____；常量池 keys=____；decompile ok=____
- 差异分析/接受理由/负责人/后续项：

### 5. 手工条目结果

| 编号范围 | 结果（PASS/FAIL/KNOWN-LIMITATION/NOT-RUN/BLOCKED） | 证据/截图/日志 | 备注 |
|---|---|---|---|
| FR-01~FR-06（P0 核心） |  |  |  |
| FR-07~FR-24 |  |  |  |
| BD-01~BD-15 |  |  |  |
| CM-01~CM-17 |  |  |  |
| FR/CM 未执行项 |  |  |  |

### 6. 已知限制复核（KL-01 ~ KL-15）
- 是否有新增限制：是/否（编号与描述）：
- 是否有原限制已修复：是/否（编号与验证证据）：
- KL-04（OpenType 背景耗时）/ KL-12（dem.war 空 classes）是否仍一致：

### 7. 结论
- 未解决 P0/P1 缺陷：
- 未执行项及补测计划：
- 结论：Go / Conditional Go / No-Go
- 接受项（ACCEPTED-DIFF）：
- 后续动作/负责人/截止时间：
```

---

## 11. 基线维护规则

1. **何时更新基线**：
   - 阶段里程碑（如 M3 JDK 25、M5 JavaFX）通过准入评审并决定冻结时；
   - 依赖大版本升级（ASM/JD-Core/ANTLR/RSyntaxTextArea）改变反编译/索引行为时；
   - 打包产物或版本号变化（必须同时更新 `VERSION`、`build.gradle`、2.2 节、2.3 节与 `scripts/regression-baseline.json`）；
   - `dem.war` 或固定语料替换（必须记录新 SHA-256/大小并重测全部基准，不得沿用旧数值）；
   - 新增/修订测试条目时。
2. **更新方式**：在 `scripts/regression-baseline.json` 中更新 `baseline` 名称/日期、产物指纹、`requiredTests`、指标；在本文档末尾追加“基线版本历史”，保留旧基线记录，不静默覆盖。
3. **测试数量只增不减**：43 项为最低集合；新增测试必须同时登记到 AT 表与 `requiredTests`；删除/重命名/合并需书面决策并记录替代测试。
4. **阈值不可静默放宽**：性能/质量阈值变化必须有原因（如机器环境/基准语料变更），写入回归记录；`ACCEPTED-DIFF` 不等于修改基线。
5. **已知限制动态维护**：修复后从 KL 表移出并补对应 AT 断言/FR 步骤；新增限制必须有编号、支持等级、处理计划。

### 基线版本历史

| 基线名称 | 日期 | 说明 | 产物指纹 | 测试数 |
|---|---|---|---|---:|
| jdk21-swing-2026-12-20 | 2026-12-20 | JDK 21 + Swing 验证版（M2）首次冻结；含性能/UI 优化、JDK 21 适配、多标签 ZipFS 取消修复、WAR `WEB-INF/classes` 路径修复 | JAR `3,316,060` B / `2BBD9E8A…`；exe `528,384` B / `1.6.6`；runtime `21.0.13.1` | 43 |

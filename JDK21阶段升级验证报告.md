# JD-GUI JDK 21 阶段升级验证报告

- 升级分支：`upgrade/jdk21`（基线：`a020b81 Optimize performance and UI`）
- 验证日期：2026-12-20
- 运行平台：Windows x64
- 验证 JDK：Eclipse Temurin `21.0.13.1+2-LTS`
- 构建工具：Gradle `8.9`（wrapper 已更新）
- JD-GUI 版本：`1.6.6`（JD-Core `1.1.3`）

## 1. 本阶段完成内容（M1 + M2：JDK 21 + Swing）

### 1.1 构建链现代化（M1）

- Gradle wrapper 由 `5.2.1` 升级为 `8.9`，更新 `gradle-wrapper.jar`、`gradlew`、`gradlew.bat`。
- 移除 `buildscript` 外部插件依赖：不再加载 ProGuard 6.1.0、launch4j 2.4.4、nebula ospackage 5.3.0。
- 旧配置 `compile/runtime/testCompile/testRuntime/provided` 全部迁移为 `implementation/runtimeOnly/testImplementation/testRuntimeOnly`。
- Java 编译统一使用 JDK 21 toolchain，`options.release = 21`，编码 UTF-8。
- 依赖版本集中在根 `build.gradle` 的 `ext` 中锁定：
  - ASM `9.7.1`（原 `7.1`）
  - JD-Core `1.1.3`（保持不变）
  - RSyntaxTextArea `3.0.4`（保持不变）
  - ANTLR `4.5`（保持不变）
  - JUnit `4.12`（保持不变）
- ANTLR 生成任务改为现代 `JavaExec` 配置（`mainClass`、显式 inputs/outputs、`doFirst` 创建输出目录、`sourceSets` srcDir）；重复执行显示 `UP-TO-DATE`。
- fat JAR 任务重写：
  - 不再依赖ProGuard、`rt.jar` 或旧 launch4j。
  - `mergeSpi` 任务合并各模块 `META-INF/services`，显式依赖模块 `processResources`，去重并保留完整 provider 列表。
  - 排除依赖中的 `module-info.class`、签名文件（`*.SF/*.DSA/*.RSA/*.EC`），避免 fat JAR 被误识别为依赖模块或触发签名校验错误。
  - 开启 `preserveFileTimestamps = false` 与 `reproducibleFileOrder = true`。
- 默认 `build/test/jar` 不再触发 DEB/RPM/EXE 打包；新增显式任务 `packageWindows`（调用 JDK 21 `jpackage --type app-image`）与 `packageAll`。

### 1.2 JDK 21 + Swing 适配（M2）

- `GenericContainer`：修复 JDK 21 下 `FileSystems.newFileSystem(Path, null)` 重载歧义（显式 `(ClassLoader) null`）。
- `OsxApp`：移除 `com.apple.eawt.Application` 与 `orange-extensions` 依赖，改用标准 `java.awt.Desktop` 的 `APP_OPEN_FILE` / `APP_QUIT_HANDLER`。
- `ExtensionService`：修复构造器末尾无条件用应用 ClassLoader 覆盖扩展 `URLClassLoader` 的缺陷，并增加可测试的 baseDirectory 构造器与 null 防护。
- ASM visitor API 常量由 `Opcodes.ASM7` 升级为 `Opcodes.ASM9`（覆盖 indexer、type factory、module-info indexer、JarContainerEntryUtil），修复分析 record 属性时 `Record requires ASM8` 异常。

### 1.3 新增测试

- `services/.../Java21ClassCompatibilityTest`（3 个测试）：
  - 用 JDK 21 `javac --release 21` 实际编译 record/sealed/switch pattern 语料，校验 class major 65；
  - 验证 ASM 9.7.1 索引器与类型模型可读取 Java 21 class；
  - 记录 JD-Core 1.1.3 对 Java 21 class 的实际反编译结果。
- `services/.../Java21SourceCompatibilityTest`（2 个测试）：
  - Java 8 常见语法声明/引用解析正常；
  - 记录 Java 1.7 ANTLR grammar 对 Java 21 语法的部分解析限制与不抛异常行为。
- `app/.../ExtensionServiceTest`（1 个测试）：
  - 动态编译并打包一个真实 `ext/*.jar` 扩展，通过 `ServiceLoader` 验证外部 provider 加载成功。

## 2. 测试与验证结果

### 2.1 自动化测试

执行（JDK 21）：

```powershell
.\gradlew.bat clean test jar packageWindows
```

结果：`BUILD SUCCESSFUL`，共 **43 个测试全部通过**（0 failures / 0 errors / 0 skipped），覆盖 services 与 app 模块，包含 dem.war 集成测试、取消回归测试与 WAR classes 路径测试。

### 2.2 dem.war 集成与性能对比

`dem.war`：约 445MB，152 个嵌套 JAR，约 10 万个 class。JDK 8 基线来自升级前同一工作区测试记录；JDK 21 为多次运行范围与最终一次结果。

| 指标 | JDK 8 基线 | JDK 21（代表值 / 范围） |
|---|---:|---:|
| 容器打开 / root children | 4ms / 4ms | 6ms / 6ms |
| 全量索引耗时 | 12,584ms | 11,799ms（多次范围 10,985–13,596ms） |
| 索引类型数 | 85,903 | 85,924（+21，ASM 可读取原跳过的高版本 class） |
| methods / fields / strings / subtypes | 176,393 / 191,305 / 286,056 / 16,824 | 176,431 / 191,372 / 286,112 / 16,824 |
| 测试期间堆使用 | 1,422MB | 680MB（多次范围 548–1,239MB，未强制 GC） |
| Open Type `Ser` | 383 条 / 展示 80 / match 36ms / resolveTop80 95ms | 383 条 / 展示 80 / match 70ms（范围 44–70ms）/ resolveTop80 187ms（范围 123–187ms） |
| 常量池 `Except*` | 142 keys / 46ms | 142 keys / 43ms |
| 类型层级构建 | 18ms | 10ms |
| 30 个 class 反编译 | 30/30，525ms，平均 17ms，引用 1,191 | 30/30，566ms，平均 18ms，引用 1,191 |
| Java 源码解析 | 7ms，decls=1，refs=1 | 22ms，decls=1，refs=1 |
| 80 个后台反编译期间 EDT 心跳 | samples=243，P95=0ms，max=4ms | samples=43，P95=0ms，max=40ms |
| 单文件保存 | 9ms，1,235 字节 | 18ms，1,235 字节 |
| 20 次打开/关闭 + dispose | 无残留临时文件 | 无残留临时文件，ZIP FS 正常关闭 |

**OpenType 前 80 项元数据解析差异说明**：JDK 21 下 resolveTop80 比 JDK 8 基线慢约 30–95%（绝对增量约 30–90ms），多次运行均可复现；该步骤位于后台搜索线程，不占用 EDT（EDT P95 仍为 0ms），主要耗时来自嵌套 ZIP FileSystem 读取 80 个 entry 的 class 元数据（JDK 21 `ZipFileSystem` 实现与原 JDK 8 有差异）。按方案门槛记录为**可接受差异**，后续如需优化可在 M4/后续阶段加入类型元数据缓存或减少列表元数据预解析。

### 2.3 静态兼容扫描（JDK 21 工具）

- `jdeps --multi-release 21 --ignore-missing-deps --recursive build/libs/jd-gui-1.6.6.jar`：
  - 模块依赖：`java.base`、`java.compiler`、`java.datatransfer`、`java.desktop`、`java.xml`
  - `jdeps --jdk-internals`：无输出（未使用 JDK 内部 API）
- `jdeprscan --release 21 --for-removal build/libs/jd-gui-1.6.6.jar`：
  - 仅发现 RSyntaxTextArea 3.0.4 使用 `java.security.AccessControlException (forRemoval=true)`，涉及 `ParserManager`、`TokenMakerFactory`、`IconGroup`（5 条输出，含重复加载路径）；项目自身代码无 forRemoval API 告警。
  - 该依赖升级按方案留在后续独立依赖升级阶段处理。
- 编译警告：services 模块有 34 条 JDK 21 系列弃用警告（`JTextComponent.modelToView/viewToModel`、`InputEvent.getModifiers`/`Event.*MASK`、`Toolkit.getMenuShortcutKeyMask`），当前不影响运行，列入后续清理清单。

### 2.4 打包与运行验证

- fat JAR：`build/libs/jd-gui-1.6.6.jar`，3,316,060 字节，SHA-256 `2BBD9E8AE945E6CAF7D84F7D6D193719EC0C347515CD1229E78D493AAE6712BA`。
- SPI 完整性：fat JAR 内含 12 个 `META-INF/services` 描述文件，与源资源合并结果比对缺失 provider = 0。
- Windows 自包含 app-image：`build/jpackage/JD-GUI/JD-GUI.exe`
  - 整体约 154.5MB，357 个文件，exe 528,384 字节
  - exe 版本资源：`FileVersion=1.6.6`、`ProductVersion=1.6.6`
  - 内置运行时 `runtime/release`：`JAVA_VERSION="21.0.13.1"`，包含 `java.desktop` 等模块
- 自包含 app-image 冒烟：清空 `JAVA_HOME` 并仅保留系统 PATH 后启动打开 `dem.war`：窗口标题 `dem.war - Java Decompiler`，进程响应正常，正常关闭退出，残留临时文件 0，用户配置已备份恢复。
- 直接 `java -jar build/libs/jd-gui-1.6.6.jar dem.war`（JDK 21）冒烟：窗口正常打开并响应，退出后临时文件 0。

### 2.5 用户实测问题修复：多标签 class 反编译导致嵌套 JAR ZipFS 失效

- **现象**：使用 app-image 打开 dem.war 后，快速打开多个 class 标签（如 aircompressor 的 Lz4Codec/Lz4Constants/Lz4Compressor）时，多个 class 页面显示 `// INTERNAL ERROR //`。
- **根因**：`ClassFilePage` 构造时启动后台反编译，随后标签页切换触发 `preferencesChanged()` 再次启动反编译并通过 `Future.cancel(true)` 中断旧任务；旧任务若正通过 JDK 21 `ZipFileSystem` 读取嵌套 JAR，`FileChannel` 因线程中断抛出 `ClosedByInterruptException` 并关闭共享通道，导致该嵌套 JAR 后续所有 class 读取抛出 `ClosedChannelException`，整批页面显示 `INTERNAL ERROR`。
- **修复**：
  - `ClassFilePage`/`JavaFilePage`/`TypePage`/OpenType/层级/常量池搜索/文本与图片页面的任务取消统一改为协作式 `cancel(false)`，通过版本号、`requestId` 与 `disposed` 丢弃过期结果，不中断可能读取共享 ZIP FileSystem 的线程。
  - `ClassFilePage.decompile()` 增加反编译相关偏好指纹判断，偏好未变化时不重复启动/取消任务。
  - `ClassFilePage.applyDecompilation()` 改为调用 `setText()`，同步 `AbstractTextPage.cachedText`，修复查找/复制/保存读取旧文本的问题。
- **回归验证**：
  - 新增 `ClassFilePageCancellationTest`，断言任务取消不会中断正在运行的反编译线程，且新结果正确写入缓存文本。
  - 在完整 App 进程内及最终 app-image 自带运行时中，用 dem.war 快速打开上述 4 个 class 标签，4 个标签均显示源码、无 `INTERNAL ERROR`、无 `ClosedChannelException`。
- **说明**：dem.war 的 `WEB-INF/classes` 目录在 ZIP 中本身为空（仅含目录条目），其约 10 万个 class 全部位于 `WEB-INF/lib/*.jar` 内（应用自身代码在 `WEB-INF/lib/dem.jar`）；选择空目录时右侧不显示页面属于预期行为。
- **旧式 WAR `WEB-INF/classes` 路径修复**：新增 `ContainerEntryUtil`，在反编译、单文件保存、`ContainerLoader` 同包引用加载和 `ClassFileTypeFactoryProvider` 内部类查找中剥离 `WEB-INF/classes/`（以及 JMOD `classes/`）前缀；修复前合成 WAR 会输出错误包名 `package WEB-INF.classes...`，修复后输出 `package com.dameng;`。新增 `WarClassesPathTest` 覆盖该场景。

## 3. 已知限制与后续事项

### 3.1 字节码读取与反编译

- **ASM 9.7.1**：已验证可读取 Java 21 class（major 65），包括 records/sealed/switch pattern 语料的索引与类型模型读取；JDK 25（major 69）尚未验证，属于下一阶段 M3，需要 ASM 9.8+。
- **JD-Core 1.1.3 语义限制**：宿主可在 JDK 21 运行并反编译 Java 8 及旧语料；但对 Java 21 record/switch pattern 语料实测抛出 `ClassCastException: ConstantClass cannot be cast to ConstantMethodType`（多次），仅输出不完整/非标准源码（如 `class Circle extends Record implements Shape`），不能视为支持 Java 21 新语义反编译。该问题属于 JD-Core 引擎限制，后续独立评估升级或兼容分支，不回滚 ASM。
- **ANTLR 4.5 / Java 1.7 grammar**：Java 8 常见语法解析正常；Java 21 的 record/sealed/switch pattern 仅部分识别且会出现错误描述（例如把 record 误建模为 `L*/record;` 方法描述）。需要独立升级 grammar/解析器，不在本次 JDK 宿主升级中混入。

### 3.2 构建与打包

- ProGuard 混淆已从基线构建移除，当前交付为未混淆 JAR 与 app-image；shrinkers 重新评估属于后续阶段。
- 旧 launch4j/DEB/RPM 任务已移除；当前新增 `packageWindows`（Windows `jpackage --type app-image`），未生成签名 MSI/EXE 安装器；Linux/macOS 打包需在对应平台使用 JDK 21 工具链验证。
- `OsxApp` 已迁移到标准 `java.awt.Desktop` API 并可在 JDK 21 编译，但未在真实 macOS 上运行验证。
- 扩展加载使用动态生成 jar 的测试通过；尚未使用真实第三方扩展包做人工验证。
- `dem.war` 集成测试仍依赖工作区根目录未跟踪的 `dem.war`，CI 需按执行方案固定语料供给方式，不能依赖单台开发机文件。
- JDK 21 编译弃用警告 34 条（见 2.3）待后续清理；RSyntaxTextArea 3.0.4 的 `AccessControlException` forRemoval 警告待依赖升级处理。

## 4. 阶段结论与回退

- **结论（JDK 21 + Swing 验证基线）：Go（有条件）**。
  - 构建链、JDK 21 编译、43 项自动化测试、dem.war 集成、SPI 合并、jdeps/jdeprscan、自包含 app-image 启动均通过。
  - 可进入下一阶段（M3 JDK 25 + Swing 评估/迁移），但必须保留并处理上述已知限制：JD-Core/ANTLR 对 Java 21 新语义的支持边界、JDK 21 `ZipFileSystem` 元数据解析性能差异、以及 Windows 安装器/跨平台打包未验证项。
- **回退方式**：
  - 当前工作位于独立分支 `upgrade/jdk21`；回退可切回 `master`/基线提交 `a020b81`。
  - 旧 Java 8/Gradle 5.2.1 构建位于基线提交历史中，可按原 JDK 8 环境重建旧版本产物；本次未修改原有 `VERSION`（仍为 `1.6.6`）。

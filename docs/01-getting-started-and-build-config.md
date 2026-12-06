# 01. 环境准备与构建配置详解（Build Logic & Configuration）

本文是 `android-play` 系列文档的第 1 篇。在深入业务代码之前，我们先从工程根目录的配置文件入手，一步步看清整个多模块 Android 工程是如何组织依赖、管理编译参数，并通过 **`build-logic` 复合构建（Composite Build）** 让 20 个模块的 `build.gradle.kts` 保持极简与统一的。

---

## 1. 基础环境与编译基线

| 配置项 | 当前版本 / 设定值 | 定义位置 | 说明 |
| :--- | :--- | :--- | :--- |
| **JDK 版本** | **Java 17** (`JvmTarget.JVM_17`) | `KotlinAndroid.kt` / `ci.yml` | AGP 8.x 官方要求的标准字节码与运行环境（推荐 Temurin 17） |
| **Gradle Wrapper** | **Gradle 8.13** (`-bin`, 含 SHA-256 校验) | `gradle/wrapper/gradle-wrapper.properties` | 锁定构建工具版本并开启 `validateDistributionUrl=true` 防篡改 |
| **Android Gradle Plugin** | **AGP 8.9.0** | `gradle/libs.versions.toml` | 支持最新 Android SDK 35 与非传递 R 类优化 |
| **Kotlin & KSP** | **Kotlin 2.1.10** / **KSP 2.1.10-1.0.31** | `gradle/libs.versions.toml` | 全量采用 **KSP**（替代老旧 KAPT）驱动 Hilt 与 Room 注解生成，大幅提速编译 |
| **SDK 版本区间** | `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26` | `AndroidBuildConfig` (`KotlinAndroid.kt`) | 覆盖 Android 8.0 ~ Android 15，同时开启 `coreLibraryDesugaring` 支持现代 `java.time` API |
| **UI 技术栈** | **XML Views + ViewBinding + Material 3** | 各模块约定插件 | 不使用 Jetpack Compose，100% 原生 View 体系 + 自定义 Canvas / 物理弹簧动画 |

---

## 2. 根目录核心配置文件逐一解读

### 2.1 `settings.gradle.kts`：仓库安全边界与模块注册

打开根目录的 `settings.gradle.kts`，可以看到三个关键设计：

1. **引入 `build-logic` 复合构建**：
   ```kotlin
   pluginManagement {
       includeBuild("build-logic")
       // ...
   }
   ```
   这行配置把 `build-logic/` 作为独立的插件工程先行编译，使主工程所有子模块都能像使用官方插件一样直接引用 `playhm.android.feature`、`playhm.hilt` 等内部约定插件。

2. **仓库正则过滤与禁止子模块私设仓库**：
   ```kotlin
   dependencyResolutionManagement {
       repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
       repositories {
           google {
               content {
                   includeGroupByRegex("com\\.android.*")
                   includeGroupByRegex("com\\.google.*")
                   includeGroupByRegex("androidx.*")
               }
           }
           mavenCentral()
       }
   }
   ```
   - `FAIL_ON_PROJECT_REPOS` 强制所有依赖源统一由根工程管控，任何子模块私自声明 `repositories {}` 会直接报错。
   - `includeGroupByRegex` 限定只有 `com.android.*`、`com.google.*`、`androidx.*` 才去查询 Google Maven，其余第三方库优先走 Google Cloud 官方 Maven Central 全球镜像（`maven-central.storage-download.googleapis.com/maven2/`）并以 `mavenCentral()` 兜底，既彻底规避共享 CI Runner 并发拉取大体积测试运行时包（如 Robolectric Native Runtime）触发的 HTTP 429 限流，又杜绝供应链同名包混淆风险。

3. **开启类型安全项目访问器（Type-Safe Project Accessors）**：
   ```kotlin
   enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
   ```
   开启后，子模块之间声明依赖不再写容易拼错的字符串 `project(":core:designsystem")`，而是写成支持 IDE 自动补全与编译期检查的 `projects.core.designsystem`。

---

### 2.2 `gradle.properties`：构建加速与包体积瘦身开关

`gradle.properties` 中的每一项配置都有明确的工程目的：

- **守护进程内存与 GC 调优**：
  - `org.gradle.jvmargs=... -XX:+UseG1GC -Xmx4g -Xms1g`
  - `kotlin.daemon.jvmargs=... -XX:+UseG1GC -Xmx3g`
  多模块并行执行 KSP（Hilt/Room）与 R8 时内存开销较大，显式分配 4GB 堆内存与 G1GC 避免频繁 GC 抖动。
- **三大构建缓存全开**：
  - `org.gradle.parallel=true`：20 个无互相依赖的子模块多核并行编译。
  - `org.gradle.caching=true`：开启任务输出本地/CI 缓存复用。
  - `org.gradle.configuration-cache=true`：缓存整个 Gradle 配置阶段图，二次增量编译可省去数秒配置耗时。
- **非传递 R 类（极其重要）**：
  - `android.nonTransitiveRClass=true`
  开启后，每个 Android 模块生成的 `R` 类**只包含本模块自己定义的资源**，不再把上游模块的成千上万个 ID 复制一份。这不仅大幅减小 DEX 字段数、加快增量打包速度，还强制代码显式指明资源归属（例如各 Feature 模块中统一通过 `import com.playhm.android.core.designsystem.R as DesignR` 引用公共字符串、颜色与图标）。
- **默认关闭无用 BuildFeatures**：
  ```properties
  android.defaults.buildfeatures.buildconfig=false
  android.defaults.buildfeatures.aidl=false
  android.defaults.buildfeatures.renderscript=false
  android.defaults.buildfeatures.resvalues=false
  android.defaults.buildfeatures.shaders=false
  ```
  默认关闭所有库模块的 `BuildConfig.java`、AIDL、RenderScript 生成（仅 `:app` 按需开启 `buildConfig = true`），减少无意义的生成代码任务。

---

### 2.3 `gradle/libs.versions.toml`：单一版本目录（Version Catalog）

全工程所有第三方库与 Gradle 插件的版本号**唯一集中**在 `gradle/libs.versions.toml` 中，分为三段：

1. **`[versions]`**：集中声明版本号（如 `kotlin = "2.1.10"`, `hilt = "2.56"`, `room = "2.7.2"`, `okhttp = "4.12.0"`, `jsoup = "1.18.3"`, `coil = "2.7.0"` 等）。
2. **`[libraries]`**：按职责分组声明 Maven 坐标：
   - **AndroidX & XML View 体系**：`appcompat`, `activity-ktx`, `fragment-ktx`, `constraintlayout`, `recyclerview`, `viewpager2`, `swiperefreshlayout`, `dynamicanimation`（物理弹簧动画）, `core-splashscreen`, `window`, `webkit`, `datastore-preferences`, `google-material`, `facebook-shimmer`。
   - **依赖注入**：`hilt-android`, `hilt-core`, `hilt-compiler`, `javax-inject`。
   - **协程与序列化**：`kotlinx-coroutines-core/android`, `kotlinx-serialization-json`（不依赖反射的编译期 JSON 序列化）。
   - **网络、HTML 解析与图片**：`okhttp`, `retrofit`, `jsoup`, `coil`。
   - **数据库**：`room-runtime`, `room-ktx`, `room-compiler`。
   - **测试体系**：`junit4`, `kotlinx-coroutines-test`, `truth`, `turbine`, `mockk`, `okhttp-mockwebserver`。
3. **`[plugins]`**：除了官方插件别名外，还注册了本项目自定义的 7 个约定插件别名（`libs.plugins.playhm.*`）。

---

## 3. `build-logic` 复合约定插件体系（核心工程化亮点）

如果不用 `build-logic`，20 个模块每个都要重复写 40~60 行 `compileSdk`、`minSdk`、`JavaVersion.VERSION_17`、`jvmTarget`、`desugaring`、`hilt`、`viewBinding` 等样板代码。

在 `build-logic/convention/` 下，我们将这些通用规则封装成了 **7 个职责清晰的 Convention Plugin**，并且开启了最严格的 Gradle 插件校验（`enableStricterValidation = true`, `failOnWarning = true`）：

### 3.1 7 大自定义约定插件一览

| 插件 ID | 实现类 | 适用模块 | 自动完成的配置内容 |
| :--- | :--- | :--- | :--- |
| `playhm.jvm.library` | `JvmLibraryConventionPlugin` | `:core:common`, `:core:model`, `:core:domain`, `:core:testing` | 应用 `org.jetbrains.kotlin.jvm`；配置 JDK 17 与协程编译参数；自动注入 `junit4`、`kotlin-test`、`coroutines-test`、`truth` 测试依赖。 |
| `playhm.android.library` | `AndroidLibraryConventionPlugin` | `:core:datastore`, `:core:database`, `:core:network`, `:core:reader`, `:core:data` | 应用 `com.android.library` + `kotlin.android`；设置 `compileSdk=35`、`minSdk=26`、`targetSdk=35`；开启 `coreLibraryDesugaring`；按需挂载 `consumer-rules.pro`；配置单元测试包含 Android 资源与默认返回值；自动注入 `timber` 及单元测试基础库。 |
| `playhm.android.library.viewbinding` | `AndroidLibraryViewBindingConventionPlugin` | `:core:designsystem`, `:core:ui` | 继承 `playhm.android.library`，并自动开启 `buildFeatures { viewBinding = true }`。 |
| `playhm.android.feature` | `AndroidFeatureConventionPlugin` | 全部 8 个 `:feature:*` 模块 | 组合应用 `playhm.android.library.viewbinding` + `playhm.hilt` + `kotlin-parcelize`；自动关联 `:core:{common,model,domain,designsystem,ui}` 以及 `appcompat`、`activity-ktx`、`fragment-ktx`、`lifecycle`、`recyclerview`、`swiperefreshlayout`、`constraintlayout`、`material`、`coil`；自动挂载 `:core:testing`、`turbine`、`mockk`。 |
| `playhm.android.application` | `AndroidApplicationConventionPlugin` | `:app` | 应用 `com.android.application` + `kotlin.android`；统一 SDK 35 / JDK 17 / Desugaring；开启 `viewBinding = true` 与 `buildConfig = true`。 |
| `playhm.android.room` | `AndroidRoomConventionPlugin` | `:core:database` | 应用 `androidx.room` + `com.google.devtools.ksp`；开启 `room.generateKotlin = true`（生成纯 Kotlin DAO 实现类）；自动创建并配置 `schemas/` 目录；注入 `room-runtime`、`room-ktx` 与 `ksp(room-compiler)`。 |
| `playhm.hilt` | `HiltConventionPlugin` | `:app`, `:core:{datastore,database,network,reader,data}`, 全部 `:feature:*` | 智能感知宿主类型：若是纯 JVM 模块则仅注入 `hilt-core` + `ksp(hilt-compiler)`；若是 Android 模块则自动应用 `com.google.dagger.hilt.android` 插件并注入 `hilt-android` + `ksp(hilt-compiler)`。 |

### 3.2 效果对比：子模块的 `build.gradle.kts` 有多干净？

得益于 `AndroidFeatureConventionPlugin`，一个完整的业务模块（如 `:feature:home`）的 `build.gradle.kts` 只需要 **13 行代码**：

```kotlin
plugins {
    alias(libs.plugins.playhm.android.feature)
}

android {
    namespace = "com.playhm.android.feature.home"
}

dependencies {
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.recyclerview)
}
```

而且你在里面看不到任何 `:core:data`、`:core:network` 或 `:core:database` 的身影——从构建脚本层面就强制保证了 **Feature 层只能依赖 `:core:domain` 抽象接口，绝不能直接触碰底层数据源实现**。

---

## 4. 常用开发与验证命令速查

在配置好 **JDK 17** 与 **Android SDK 35**（通过 `ANDROID_HOME` 指定或写入根目录 `local.properties` 的 `sdk.dir=...`）的机器上，可在仓库根目录执行以下命令：

```bash
# 1. 运行全量 JVM 单元测试 + Robolectric 全页面 UI 冒烟测试 + MockWebServer 协议冒烟测试
./gradlew testDebugUnitTest :core:common:test :core:model:test :core:domain:test

# 2. 单独运行应用级 UI 冒烟测试（或编译真机 Espresso 插桩冒烟测试 APK）
./gradlew :app:testDebugUnitTest :app:assembleDebugAndroidTest

# 3. 执行全局 Android Lint 静态代码与资源检查
./gradlew :app:lintDebug

# 4. 编译生成可安装的 Debug APK（输出路径：app/build/outputs/apk/debug/app-debug.apk）
./gradlew :app:assembleDebug

# 5. 编译经过 R8 代码压缩与资源瘦身的 Release 包
./gradlew :app:assembleRelease

# 6. 校验 build-logic 自定义 Gradle 插件规范性
./gradlew :build-logic:convention:validatePlugins
```

### 4.1 覆盖安装（升级安装）约定：固定包名 + 固定共享签名

为了让**任意两次构建产出的 APK 都能直接覆盖旧包安装**（`INSTALL_FAILED_UPDATE_INCOMPATIBLE` / `INSTALL_FAILED_VERSION_DOWNGRADE` 不再出现），`app/build.gradle.kts` 严格遵循三条规则：

| 规则 | 配置位置 | 说明 |
| :--- | :--- | :--- |
| **包名唯一且稳定** | `defaultConfig.applicationId = "com.playhm.android"` | `debug` **不再**附加 `applicationIdSuffix = ".debug"`。否则 debug 与 release 会是两个独立应用，互不覆盖，且同一台手机上会出现两个“克隆图标”。 |
| **签名证书固定** | `signingConfigs.sharedDebug` -> `app/keystore/playhm-shared-debug.p12` | CI Runner 默认的 `~/.android/debug.keystore` **每次构建都会重新随机生成**，导致每个包的签名证书都不同，覆盖安装必然失败。仓库内随源码管理的共享 keystore 让 CI / 本地 / Release 的所有包签名指纹一致（SHA-256：`55:13:1C:A8:…:1D:E9`）。 |
| **版本号单调递增** | `versionCode = 2` / `versionName = "1.0.1"` | 新包 `versionCode` 必须 > 旧包，否则系统判定为降级并拒绝安装。 |

> 📦 **固定下载地址**：`main` 分支每次 CI 通过后都会把最新 APK 覆盖更新到滚动 Release
> [`latest-debug`](https://github.com/hfcypm/android-play/releases/tag/latest-debug)（直链 `playhm-android-latest.apk`），
> 以后每次都从这同一个地址下载最新包，直接覆盖安装即可，无需卸载。
>
> ⚠️ **首次从旧包升级**：早期构建的 Debug 包使用的是 CI 随机 debug 证书（且包名为 `com.playhm.android.debug`），与现在的固定签名/包名不兼容。请先在设备上卸载旧的 `com.playhm.android` 与 `com.playhm.android.debug`（或执行 `adb uninstall com.playhm.android.debug`），之后安装本版本；从本版本起，后续所有更新均可直接覆盖安装并保留本地自选股数据。
>
> 🔐 该共享证书仅用于内测分发与本地安装；如需上架应用商店，请替换为你自己的私有签名密钥，并通过 `~/.gradle/gradle.properties` 或 CI Secrets 注入口令，切勿把正式签名私钥提交进仓库。

> 下一篇我们将进入工程骨架核心：阅读 [`02-architecture-and-modularization.md`](./02-architecture-and-modularization.md)，了解 20 个模块是如何分层协作、注入依赖并驱动 UI 状态流转的。

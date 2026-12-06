# 05. 自动化测试体系、冒烟测试、Android Lint、CI 与发布加固

本文是 `android-play` 系列文档的第 5 篇（完结篇），详细介绍工程如何构建**“纯 JVM 单元测试 + MockWebServer 协议冒烟测试 + Robolectric 全页面 UI 冒烟测试 + Espresso 真机插桩冒烟测试”**四位一体的自动化质量防线，并配合 Android Lint、R8 混淆规则与 GitHub Actions 流水线保障每次交付稳定可靠。

---

## 1. 四层自动化测试金字塔总览

为了兼顾**执行速度（CI 秒级反馈）**与**真实度（覆盖 XML 布局解析、Hilt 依赖注入图、HTTP 字节流拦截器与真机渲染）**，本工程建立了完整的四层自动化测试体系：

| 测试层级 | 技术栈 | 所在目录 | 是否每次 CI 自动跑？ | 核心拦截的故障类型 |
| :--- | :--- | :--- | :---: | :--- |
| **L1. 领域与状态机单元测试** | JUnit4 + Coroutines Test + `:core:testing` Fakes | 各模块 `src/test/`（11 个测试类） | **是** | 业务逻辑错误、分页越界、东八区统计偏差、URL/IP 安全规则漏判、SWR 缓存状态错误 |
| **L2. 网络与阅读器闭环冒烟测试** | OkHttp `MockWebServer` + 真实拦截器链 + Jsoup | `core/network/src/test/.../WanHttpClientSmokeTest.kt`<br>`core/reader/src/test/.../ArticleReaderSmokeTest.kt` | **是** | Cookie 串号泄漏到公共接口、登出未清会话、`-1001` 解析失败、302 跳转内网 SSRF 绕过 |
| **L3. 全应用 UI 级冒烟测试（JVM）** | **Robolectric 4.14 + Hilt Testing (`@TestInstallIn`) + ActivityScenario** | `app/src/test/.../PlayHmAppSmokeTest.kt` | **是** | **XML 布局 inflate 崩溃、ViewBinding 绑定异常、7 套节日皮肤缺失主题属性、`sw600dp` 平板布局失效、5 大 Tab / 登录 / 体系 / 阅读器 / 9 大实验室页面启动闪退** |
| **L4. 真机 / 模拟器插桩冒烟测试** | **Espresso + `HiltTestRunner` (`AndroidJUnit4`)** | `app/src/androidTest/.../MainInstrumentedSmokeTest.kt` | **CI 编译校验 APK**（连真机一键运行） | 真机 ART 运行时兼容、系统 WindowInsets 渲染与硬件加速下页面可交互性验证 |

---

## 2. 冒烟测试（Smoke Tests）深度解析

冒烟测试的目标是用最短时间回答一个最核心的问题：**“安装包启动后，所有主干链路、核心协议和全部页面能不能正常打开、渲染、交互而不崩溃？”**

### 2.1 全应用 UI 冒烟测试：`PlayHmAppSmokeTest`（Robolectric + Hilt）

位于 `app/src/test/kotlin/com/playhm/android/smoke/PlayHmAppSmokeTest.kt`，配合 `SmokeTestDataModule.kt`（使用 `@TestInstallIn` 将底层网络/数据库仓库替换为确定性的内存级 Fakes，保留全部真实 UI、ViewModel、Theme 与 Hilt 注入图），在 CI 的纯 JVM 环境中真实执行 Android SDK 34 框架代码，覆盖 **7 条关键冒烟路径**：

1. **`smoke 01` — 手机端冷启动与 5 大根 Tab 遍历切换**
   - 启动 `MainActivity`，断言手机竖屏下加载悬浮 `SpringBottomNavBar`（且 `NavigationRailView == null`），依次触发 `博文 -> 项目 -> 公众号 -> 体系 -> 我 -> 博文` 全部 5 个主 Tab 切换，校验每个 Fragment 均成功挂载显示且顶栏标题同步更新。
2. **`smoke 02` — `sw600dp` 平板 / 折叠屏自适应侧边栏布局验证**
   - 通过 `@Config(qualifiers = "sw600dp")` 模拟平板宽度启动 `MainActivity`，断言自动切换至 `layout-sw600dp/activity_main.xml`（启用左侧 `NavigationRailView` 且隐藏底部胶囊栏），并验证侧边栏点击切换体系 Tab 正常。
3. **`smoke 03` — 全部 7 套节日皮肤全量渲染冒烟**
   - 循环遍历 `AppSkin.entries`（默认、春节、圣诞、万圣、中秋、七夕、端午），逐一应用 `ThemeOverlay.PlayHM.Skin.*` 并完整拉起 `MainActivity`，确保全部 18 个 `?attr/pal*` 语义属性与 `SkinDecorBackgroundView` 无任何资源缺失异常。
4. **`smoke 04` — 登录 / 注册页双态切换冒烟**
   - 在未登录态启动 `AuthActivity`，校验默认登录表单展示（隐藏确认密码框），点击切换按钮后平滑切换为注册模式并显示确认密码输入框。
5. **`smoke 05` — 知识体系二级详情页启动与子标签渲染**
   - 携带 `cid = 150` 启动 `TreeDetailActivity`，验证标题栏与横向二级分类 `PillTabs` 正常展示。
6. **`smoke 06` — 原生文章阅读器 AST 渲染与恶意伪协议拦截**
   - 使用合法技术文章链接启动 `WebDetailActivity`，验证净化后的 `ReaderNode` AST 原生阅读视图成功渲染；再传入危险的 `javascript:alert(1)` 伪协议链接启动，验证安全门禁立即拦截并落入无效地址兜底提示卡片。
7. **`smoke 07` — 实验室首页及全部 9 款交互微工具逐一打开**
   - 先启动 `LabActivity` 索引页，再循环遍历 `LabTool.entries`（计算器、像素换算、省市联动、九宫格抽奖、待办清单、目标管理、Swiper 画廊、路由栈模拟、网络诊断）逐一冷启动挂载视图，确保 9 个子工具 0 崩溃。

### 2.2 网络协议与防 SSRF 闭环冒烟测试（`MockWebServer`）

1. **`WanHttpClientSmokeTest` (`:core:network`)**：
   - 在本地启动真实 TCP 端口的 `MockWebServer`，挂载真实的 `RequestTraceInterceptor` + `WanSessionCookieInterceptor` + `WanHttpClient`。
   - 端到端验证：`POST /user/login` 自动持久化多条 `Set-Cookie` 并注入 `x-request-id` -> 请求公共接口 `/article/list/0/json` 时**严格不携带 `Cookie` 请求头** -> 请求个人收藏 `/lg/collect/list/0/json` 时自动附带完整会话 Cookie -> 请求 `/user/logout/json` 收到空值 `Set-Cookie` 后彻底清空 Cookie Jar -> 访问非白名单路径 `/admin/internal/secret` 在本地直接阻断（`0` 网络请求）且 `-1001` 业务码精确映射为不可重试的 `WanErrorKind.BUSINESS`。
2. **`ArticleReaderSmokeTest` (`:core:reader`)**：
   - 通过 `MockWebServer` 模拟真实 HTML 响应与 302 重定向链：验证首次抓取剥离 `<script>` 生成 AST、第二次读取直接命中 Room 1 小时缓存，以及当白名单域名 `302` 重定向到解析为云元数据私网 IP `169.254.169.254` 的子域名时，被防 SSRF 逐跳门禁当场拦截回退。

### 2.3 真机 / 模拟器 Espresso 插桩冒烟测试（`androidTest`）

位于 `app/src/androidTest/kotlin/com/playhm/android/smoke/MainInstrumentedSmokeTest.kt`（配套自定义 `HiltTestRunner`）：
- CI 每次构建会自动执行 `./gradlew :app:assembleDebugAndroidTest` 确保插桩测试代码与 Hilt 测试组件图 100% 编译通过、永不腐烂。
- 本地连接 Android 真机或启动模拟器后，可随时运行真机 UI 冒烟测试：
  ```bash
  ./gradlew :app:connectedDebugAndroidTest
  ```

- **真机冷启动依赖注入与 `ViewPager2` 崩溃拦截案例**：在首次引入 `PlayHmAppSmokeTest` 时，自动化冒烟测试连续捕获并修复了两处仅靠纯 ViewModel 测试无法暴露的真机启动崩溃：
  1. 全部 5 个 `@AndroidEntryPoint` Activity 在 `super.onCreate()` 之前访问 `@Inject lateinit var settingsRepository` 导致的 `UninitializedPropertyAccessException`；
  2. 首页轮播图 `item_banner_slide.xml` 根高度写成 `160dp` 而非 `match_parent`，触发 `ViewPager2` 严格的 `IllegalStateException: Pages must fill the whole ViewPager2 (use match_parent)`！

---

## 3. 全工程自动化测试清单速查（共 14 套测试类）

| 模块 | 测试类 | 类型 | 关键验证点 |
| :--- | :--- | :---: | :--- |
| `:app` | `PlayHmAppSmokeTest` | **UI 冒烟** | 手机/平板双壳层、5 主 Tab、7 节日皮肤、登录/注册、体系详情、阅读器 AST/恶意链接拦截、9 实验室工具 |
| `:app` | `MainInstrumentedSmokeTest` | **真机冒烟** | Espresso 真机/模拟器启动、底部导航遍历与实验室页面跳转 |
| `:core:network` | `WanHttpClientSmokeTest` | **协议冒烟** | MockWebServer 登录写 Cookie、公共接口剥离 Cookie、登出清会话、路径白名单与 `-1001` 映射 |
| `:core:reader` | `ArticleReaderSmokeTest` | **安全冒烟** | MockWebServer HTML 抽取、1h Room 缓存命中、302 跳转 `169.254.169.254` SSRF 阻断 |
| `:core:common` | `UrlPolicyTest` | 单元测试 | 外链协议过滤、10 大阅读器域名匹配、IPv4/IPv6 全私网段识别 |
| `:core:model` | `TrendAnalyticsTest` | 单元测试 | `Asia/Shanghai` 7 日阅读/积分分桶聚合、皮肤枚举容错 |
| `:core:domain` | `DomainUseCasesTest` | 单元测试 | 登录/注册/分享输入合法性校验、阅读历史去重置顶 |
| `:core:network` | `WanCookieAndMapperTest` | 单元测试 | Cookie RFC 合并算法、HTML 标签剥离与字符实体解码 |
| `:core:reader` | `ReaderSanitizerTest` | 单元测试 | Jsoup 危险节点/事件剔除、相对链接转绝对链接、200 字长度下限 |
| `:core:data` | `PublicCacheCoordinatorTest` | 单元测试 | Room SWR 新鲜直返、过期弱网兜底、损坏 JSON 自愈剔除 |
| `:feature:home` | `HomeViewModelTest` | 单元测试 | 0 起始分页加载、去重续页、收藏遇 `-1001` 触发登录事件 |
| `:feature:project` | `ProjectViewModelTest` | 单元测试 | 默认选中首 Tab、切换分类刷新、两级错误重试逻辑 |
| `:feature:system` | `TreeDetailViewModelTest` | 单元测试 | 子分类 `perCidCache` 内存缓存复用（切回不重拉） |
| `:feature:mine` | `MineViewModelTest` | 单元测试 | 积分面板互斥展开、`-1001` 隐藏积分区、弱网保留 `cachedUser` |
| `:feature:lab` | `LabEnginesTest` | 单元测试 | `BigDecimal` 计算器四则运算与除零保护、`px/vp/fp/lpx` 换算 |

常用测试执行命令：
```bash
# 仅跑全应用 Robolectric UI 冒烟测试
./gradlew :app:testDebugUnitTest

# 仅跑网络与防 SSRF 协议冒烟测试
./gradlew :core:network:testDebugUnitTest :core:reader:testDebugUnitTest

# 一次性跑完全部单元测试 + JVM 冒烟测试
./gradlew testDebugUnitTest :core:common:test :core:model:test :core:domain:test
```

---

## 4. Android Lint 静态检查与多配置资源规范

在 `app/build.gradle.kts` 中开启了应用级全局 Lint 门禁（`abortOnError = true`）：
- 任何未解析资源引用、Manifest 组件导出漏洞、API 等级越界调用或格式化占位符不匹配都会直接阻断 CI。
- **双语资源 100% 对齐**：`core/designsystem/src/main/res/values/strings.xml`（简体中文）与 `values-en/strings.xml`（英文）严格保持 **266 / 266** 键名与占位符一一对应。
- **Android 13+ 自适应主题图标完备**：`ic_launcher.xml` 与 `ic_launcher_round.xml` 同时提供 `<background>`、`<foreground>` 与 `<monochrome>` 单色层。

---

## 5. Release 构建瘦身与 R8 / ProGuard 规则（`app/proguard-rules.pro`）

在 `release` 构建中默认启用 `isMinifyEnabled = true` 与 `isShrinkResources = true`：
1. **保留 Kotlinx Serialization 生成序列化器**：保留 `com.playhm.android.**$$serializer` 与 `Companion.serializer(...)` 签名，无需反射即可安全混淆。
2. **保留 Room 数据库子类与 Jsoup 节点包名**：`-keep class * extends androidx.room.RoomDatabase` 与 `-keeppackagenames org.jsoup.nodes`。
3. **抑制 OkHttp / Okio 可选平台注解告警**。

---

## 6. GitHub Actions 持续集成流水线（`.github/workflows/ci.yml`）

每次向 `main` 或 `arena/**` 推送代码或发起 PR 时，`Android CI` 工作流都会自动执行以下完整门禁：

1. **环境初始化**：检出代码 -> 安装 Temurin JDK 17 (`actions/setup-java@v5`) -> 挂载 Gradle 缓存。
2. **全量单元测试 + Robolectric/MockWebServer 冒烟测试门禁**：
   `./gradlew testDebugUnitTest :core:common:test :core:model:test :core:domain:test --stacktrace`
3. **真机插桩冒烟测试 APK 编译校验**：
   `./gradlew :app:assembleDebugAndroidTest --stacktrace`
4. **Android Lint 静态检查门禁**：
   `./gradlew :app:lintDebug --stacktrace`
5. **Debug APK 组装与产物归档**：
   `./gradlew :app:assembleDebug --stacktrace`，并上传 `playhm-debug-apk` 供直接下载安装体验。
6. **覆盖安装契约校验（新）**：`Verify installable & overwrite-upgradable APK` 步骤用 `aapt2 dump packagename` 与 `apksigner verify --print-certs` 校验产物必须满足
   - `applicationId == com.playhm.android`（无 `.debug` 后缀，debug/release 落在同一个包）；
   - 签名证书 SHA-256 与仓库内固定共享 keystore 完全一致。

   任一条不满足，CI 直接失败。配合 `app/src/test/.../OverwriteInstallContractTest.kt`（断言包名、`versionCode >= 2` 与共享 keystore 有效期），可以彻底避免“新包安装不上 / 每次构建都要卸载重装”的回归。

---

## 7. 二次开发扩展指南：如何新增一个业务模块？

1. **注册模块**：在 `settings.gradle.kts` 中加入 `include(":feature:wenda")`。
2. **编写 10 行构建脚本**：创建 `feature/wenda/build.gradle.kts`，应用 `alias(libs.plugins.playhm.android.feature)` 并指定 `namespace`。
3. **定义契约与实现**：在 `:core:domain` 新增接口、在 `:core:data` 实现并绑定 Hilt、在 `:core:testing` 补充 `FakeWendaRepository`。
4. **编写 UI 与冒烟/单元测试**：编写 XML 与 ViewModel，并在 `PlayHmAppSmokeTest` 中加入新入口的启动冒烟断言即可！

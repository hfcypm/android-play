# 05. 单元测试体系、Android Lint、CI 与发布加固

本文是 `android-play` 系列文档的第 5 篇（完结篇），介绍工程如何通过**自动化单元测试、静态代码检查（Lint）、R8/ProGuard 混淆规则与 GitHub Actions 持续集成流水线**保障每一次代码提交的交付质量。

---

## 1. 纯 JVM 单元测试架构与测试套件全景

客户端测试最怕“慢”和“脆弱”（依赖模拟器启动或真实外网接口）。本项目遵循 **Testing Pyramid（测试金字塔）** 原则，通过构造函数接口注入 + `:core:testing` 内存测试替身，让核心逻辑测试 **100% 运行在本机/CI 的纯 JVM 上**，无需连接真机或外网即可在数秒内跑完全量断言。

### 1.1 `:core:testing` 公共测试基础设施

位于 `core/testing/src/main/kotlin/com/playhm/android/core/testing/TestingDoubles.kt`：
- **`MainDispatcherRule`**：JUnit4 `@Rule`，在每个测试方法开始前通过 `Dispatchers.setMain(UnconfinedTestDispatcher())` 接管 Android `viewModelScope` 的主线程调度器，测试结束后自动 `resetMain()`，使 `ViewModel` 协程逻辑能够同步、确定性地执行断言。
- **全套状态可控的 `Fake*Repository`**：提供 `FakeAuthRepository`、`FakeHomeRepository`、`FakeProjectRepository`、`FakeSystemRepository`、`FakeMineRepository`、`FakeHistoryRepository`、`FakeSettingsRepository` 与标准夹具 `PlayHmTestFixtures`，可在测试中随时注入成功分页数据、网络超时错误或 `-1001` 登录失效业务码。

### 1.2 全工程 10 大单元测试套件覆盖清单

| 所属模块 | 测试类文件 | 重点验证的业务与安全不变量 |
| :--- | :--- | :--- |
| `:core:common` | `UrlPolicyTest.kt` | 验证 `http/https` 外链白名单、拦截 `javascript:`/`file:`/`data:`/URL 内嵌账密；验证 10 大阅读器域名匹配（防 `evil-wanandroid.com` 后缀欺骗）；验证 IPv4/IPv6 回环、私网、链路本地、CGNAT、ULA 等防 SSRF 地址识别。 |
| `:core:model` | `TrendAnalyticsTest.kt` | 验证基于 `Asia/Shanghai` 时区的 7 日阅读趋势桶聚合、跨日积分净增求和格式化（`+45`）以及未知皮肤键名安全回退 `AppSkin.NONE`。 |
| `:core:domain` | `DomainUseCasesTest.kt` | 验证登录/注册用户名与密码长度下限、确认密码不一致拦截；验证分享链接协议合法性校验；验证浏览历史按 URL 去重并将重访文章置顶。 |
| `:core:network` | `WanCookieAndMapperTest.kt` | 验证 `WanCookieMerger` 多字段合并、局部轮换覆盖、空值删除至 `SessionUpdate.Clear`；验证 `WanHtmlTextCleaner` 剥离高亮标签与解码 HTML 实体（`&amp;`, `&mdash;`, `&#33;`）。 |
| `:core:reader` | `ReaderSanitizerTest.kt` | 验证 Jsoup 净化器彻底移除 `<script>`、`onclick` 事件与 `javascript:` 链接、将相对路径补全为绝对 URL，以及正文少于 200 字时返回 `null` 触发回退。 |
| `:core:data` | `PublicCacheCoordinatorTest.kt` | 验证 Room SWR 协调器完整生命周期：冷启动写缓存 -> TTL 内命中零网络请求 -> 过期后断网回退陈旧快照 -> 损坏 JSON 自动剔除重拉 -> 404 错误不误用缓存。 |
| `:feature:home` | `HomeViewModelTest.kt` | 验证首页 0 起始分页加载、`loadMore()` 去重合并，以及点赞收藏遇 `-1001` 自动发出 `HomeUiEvent.RequireLogin` 单次事件。 |
| `:feature:project` | `ProjectViewModelTest.kt` | 验证项目页自动选中首个分类 Tab、切换 Tab 刷新列表，以及两级重试逻辑（分类失败重试分类 vs 列表失败重试当前列表）。 |
| `:feature:system` | `TreeDetailViewModelTest.kt` | 验证 `SavedStateHandle` 参数解析与子分类 `perCidCache` 内存缓存命中（切走再切回同一子分类不重复发起网络请求）。 |
| `:feature:mine` | `MineViewModelTest.kt` | 验证积分明细与排行榜面板互斥展开/收起、`-1001` 自动隐藏积分区、刷新超时保留 `cachedUser` 不掉线以及退出登录状态重置。 |
| `:feature:lab` | `LabEnginesTest.kt` | 验证实验室计算器连续四则运算与除零保护（`Error` 态），以及 `px / vp / fp / lpx` 多密度双向无损换算。 |

运行全部单元测试的命令：
```bash
./gradlew testDebugUnitTest :core:common:test :core:model:test :core:domain:test
```

---

## 2. Android Lint 静态检查与多配置资源规范

在 `app/build.gradle.kts` 中配置了应用级全局 Lint 门禁：

```kotlin
lint {
    abortOnError = true
    checkReleaseBuilds = false
    // 屏蔽纯版本升级提示与装饰性自定义绘图噪音，保留所有实质性安全/崩溃/生命周期/资源缺失 Error
    disable += setOf(
        "AndroidGradlePluginVersion",
        "GradleDependency",
        "NewerVersionAvailable",
        "OldTargetApi",
        "UnusedResources",
        "VectorPath",
        "ContentDescription",
        "SetTextI18n",
        "HardcodedText",
        "ClickableViewAccessibility",
        "SmallSp",
    )
}
```

- **`abortOnError = true`**：任何未解析资源引用、Manifest 组件导出漏洞、API 等级越界调用（低于 `minSdk = 26` 未加版本判断）或类型格式占位符不匹配都会直接令 CI 失败。
- **双语资源 100% 对齐**：`core/designsystem/src/main/res/values/strings.xml`（简体中文）与 `values-en/strings.xml`（英文）严格保持 **266 / 266** 键名、数量与格式化占位符（`%1$s`, `%1$d`）一一对应。
- **Android 13+ 自适应主题图标完备**：`mipmap-anydpi-v26/ic_launcher.xml` 与 `ic_launcher_round.xml` 同时提供 `<background>`、`<foreground>` 与 `<monochrome>` 单色层，完美支持 Android 13~15 系统桌面图标自动染色。

---

## 3. Release 构建瘦身与 R8 / ProGuard 规则（`app/proguard-rules.pro`）

在 `app/build.gradle.kts` 的 `release` 构建类型中默认开启了深度优化：
- `isMinifyEnabled = true`：启用 R8 代码缩减、优化与符号混淆。
- `isShrinkResources = true`：启用未使用 Drawable/Layout 资源自动剔除。

由于项目使用 **Kotlinx Serialization（编译期生成 `$$serializer` 伴生序列化器）** 而非反射式 Gson，运行速度更快且混淆配置极为清晰（见 `app/proguard-rules.pro`）：
1. **保留 Kotlinx Serialization 序列化器与伴生对象**：保留 `com.playhm.android.**$$serializer` 与 `Companion.serializer(...)` 方法签名，确保开启 R8 后所有网络 DTO 与缓存 JSON 正常编解码。
2. **保留 Room 数据库子类与 Jsoup 节点包名**：`-keep class * extends androidx.room.RoomDatabase` 与 `-keeppackagenames org.jsoup.nodes`。
3. **抑制 OkHttp / Okio 可选平台编译期注解告警**：避免 Conscrypt / JSR-305 可选依赖触发 R8 警告中断打包。

---

## 4. GitHub Actions 持续集成流水线（`.github/workflows/ci.yml`）

每次向 `main` 或 `arena/**` 分支推送代码或发起 Pull Request 时，`.github/workflows/ci.yml`（工作流名称：`Android CI`）都会在干净的 `ubuntu-latest` 云端 Runner 上自动执行以下 6 个标准阶段：

1. **并发去重（`concurrency`）**：同一分支连续推送时自动取消旧的在途任务（`cancel-in-progress: true`），节省构建队列时间。
2. **环境初始化**：`actions/checkout@v4` 检出源码 -> `actions/setup-java@v5` 安装 **Temurin JDK 17** -> `gradle/actions/setup-gradle@v4` 自动挂载并缓存 Gradle Wrapper 与依赖包缓存。
3. **全量单元测试门禁**：运行 `./gradlew testDebugUnitTest :core:common:test :core:model:test :core:domain:test --stacktrace`。
4. **Android Lint 门禁**：运行 `./gradlew :app:lintDebug --stacktrace`。
5. **Debug APK 组装门禁**：运行 `./gradlew :app:assembleDebug --stacktrace`（完整跑通 KSP 注解生成、Hilt 依赖图校验、ViewBinding 代码生成、资源合并与 DEX 打包）。
6. **构建产物归档与错误摘要注解**：
   - 构建成功后通过 `actions/upload-artifact@v4` 自动上传编译好的 `playhm-debug-apk`（可直接下载安装到真机/模拟器测试）。
   - 若任一步骤失败，流水线脚本会自动提取日志尾部的关键异常行输出为 GitHub Check Run `::error::` 注解，在 PR 页面一眼定位故障根因。

---

## 5. 二次开发扩展指南：如何新增一个业务模块？

得益于完善的模块化与约定插件体系，未来若要新增一个业务功能（例如新增“问答 `:feature:wenda`”），只需标准化的 4 步：

1. **注册模块**：在 `settings.gradle.kts` 中加入 `include(":feature:wenda")`。
2. **编写 10 行构建脚本**：创建 `feature/wenda/build.gradle.kts`，应用 `alias(libs.plugins.playhm.android.feature)` 并指定 `namespace`。
3. **定义契约与实现**：
   - 在 `:core:domain` 新增 `WendaRepository` 接口；
   - 在 `:core:data` 实现 `OfflineFirstWendaRepository`（直接复用 `PublicCacheCoordinator` 与 `WanHttpClient`）并在 `DataModule` 中添加 `@Binds`；
4. **编写 UI 与测试**：在 `:feature:wenda` 中编写 XML 布局、`@HiltViewModel` 与 `@AndroidEntryPoint Fragment/Activity`，并在 `src/test/` 中基于 `:core:testing` 编写单元测试即可！

# 02. 整体分层架构与 20 模块依赖图（Architecture & Modularization）

本文是 `android-play` 系列文档的第 2 篇。了解完构建系统后，我们来看整个客户端的软件架构设计：**为什么拆成 20 个模块？每一层允许依赖谁、禁止依赖谁？Hilt 如何在运行时把接口与实现拼装起来？Fragment / Activity 又是如何实现无耦合跳转与单向数据流（UDF）的？**

---

## 1. 五层 Clean Architecture 架构全景

本项目严格遵循 Google 官方 Android 架构指南（Clean Architecture + MVVM/MVI 单向数据流），自顶向下划分为 5 个逻辑层：

```text
┌────────────────────────────────────────────────────────────────────────────┐
│                           1. App 组装壳层 (:app)                            │
│   PlayHmApplication (@HiltAndroidApp) · MainActivity (自适应底栏/侧边栏)     │
│   负责将所有 Feature 与 Core Data/Network/Database 实现模块在编译期拼装合一   │
└───────────────┬────────────────────────────────────────────┬───────────────┘
                │                                            │
                ▼                                            ▼
┌───────────────────────────────────────┐    ┌───────────────────────────────┐
│      2. Feature 业务表现层 (8 模块)     │    │  3. Data & Infra 实现层        │
│  :feature:home      :feature:project  │    │  :core:data (SWR 仓库实现)      │
│  :feature:official  :feature:system   │    │  :core:network (OkHttp/DTO)   │
│  :feature:mine      :feature:auth     │    │  :core:database (Room DAO)    │
│  :feature:reader    :feature:lab      │    │  :core:datastore (Preferences)│
│  (Activity/Fragment + ViewBinding     │    │  :core:reader (SSRF + Jsoup)  │
│   + HiltViewModel + StateFlow/Events) │    └───────────────┬───────────────┘
└───────────────┬───────────────────────┘                    │
                │ 仅依赖抽象契约 (不知道实现)                   │ 实现契约 (@Binds)
                ▼                                            ▼
┌────────────────────────────────────────────────────────────────────────────┐
│                     4. Domain 领域契约层 (:core:domain)                     │
│   纯 Kotlin JVM 模块（零 Android 依赖）                                      │
│   Repository 接口契约 · UseCase 业务校验与用例（Login/Register/Share/Visit） │
└─────────────────────────────────────┬──────────────────────────────────────┘
                                      │
                                      ▼
┌────────────────────────────────────────────────────────────────────────────┐
│                   5. Foundation 公共基础与视觉层                             │
│  纯 JVM 基础:  :core:common (AppResult, WanError, UrlPolicy, Clock)         │
│               :core:model  (Article, User, AppSkin, TrendAnalytics)        │
│  UI 基础组件:  :core:designsystem (18 个 pal* 属性, 7 套皮肤, 粒子与弹簧导航) │
│               :core:ui (通用卡片 XML, Adapter, 轮播图, 趋势柱状图, 导航契约)  │
│  测试基础设施: :core:testing (MainDispatcherRule, Fake*Repository 测试替身)  │
└────────────────────────────────────────────────────────────────────────────┘
```

### 三条铁律（依赖方向约束）

1. **Feature 模块之间横向完全隔离**：`:feature:home`、`:feature:mine`、`:feature:auth`、`:feature:reader` 等 8 个业务模块**彼此互不依赖**。修改任意一个 Feature，其他 7 个 Feature 无需重新编译，可以完全并行构建。
2. **Feature 层对基础设施实现零感知**：除 `:feature:reader` 直接消费 `:core:reader` 的 AST 数据结构外，其余所有 Feature 模块只依赖 `:core:domain` 中的 `Repository` 接口与 `UseCase`，**绝不直接依赖** `:core:data`、`:core:network`、`:core:database` 或 `:core:datastore`。
3. **纯 Kotlin 内核最大化**：`:core:common`、`:core:model`、`:core:domain`、`:core:testing` 全部是纯 JVM 模块（`org.jetbrains.kotlin.jvm`），不混入任何 `android.*` 类，单元测试可在百毫秒级直接运行。

---

## 2. 全部 20 个模块职责清单

### 2.1 应用壳层（1 个）
| 模块路径 | Gradle 插件 | 核心职责 |
| :--- | :--- | :--- |
| `:app` | `playhm.android.application`, `playhm.hilt` | 应用入口 `PlayHmApplication`（初始化 Timber、配置复用 `@WanApiOkHttp` 的全局 Coil 图片加载器）、主壳层 `MainActivity`（管理 5 大根 Fragment 的懒加载与 `show/hide` 状态保活、实现 `PlayHmNavigator`）、全局 `AndroidManifest.xml`、网络安全配置与 R8 混淆规则。 |

### 2.2 Core 核心层（11 个）
| 模块路径 | 模块类型 | 核心职责 |
| :--- | :--- | :--- |
| `:core:common` | 纯 JVM | 统一结果代数类型 `AppResult<T>`、六分类错误模型 `WanError` / `WanErrorKind`、`Asia/Shanghai` 东八区日历工具 `PlayHmTime`、外链与内网 IP 校验策略 `UrlPolicy`、协程调度器限定符 `@IoDispatcher` / `@DefaultDispatcher`。 |
| `:core:model` | 纯 JVM + Serialization | 全站领域实体（`Article`, `CollectArticle`, `Banner`, `ProjectItem`, `TreeChapter`, `WxChapter`, `User`, `CoinRecord`, `CoinRankEntry`, `HistoryEntry`, `PageData`）、偏好枚举（`AppSkin`, `ThemeMode`, `LanguageMode`, `ReaderFontRatio`）及 7 日阅读/积分聚合算法 `TrendAnalytics`。 |
| `:core:domain` | 纯 JVM | 定义 9 大仓库接口（`HomeRepository`, `ProjectRepository`, `OfficialRepository`, `SystemRepository`, `AuthRepository`, `MineRepository`, `HistoryRepository`, `SettingsRepository`, `NetTestRepository`）与领域用例（`LoginUseCase`, `RegisterUseCase`, `AddShareUseCase`, `RecordArticleVisitUseCase`）。 |
| `:core:datastore` | Android + Hilt | 基于 Jetpack `Preferences DataStore` 持久化主题模式、语言偏好、节日皮肤、阅读器字号比例、WanAndroid 登录会话 Cookie 串以及登录用户快照 JSON。 |
| `:core:database` | Android + Room + Hilt | Room 数据库 `PlayHmDatabase`，包含两张表：`reading_history`（`HistoryDao`，按 URL 去重置顶并自动裁剪至最新 100 条）与 `public_api_cache`（`ApiCacheDao`，存储公共 GET 接口 JSON 响应与 TTL 元数据）。 |
| `:core:network` | Android + Hilt + Serialization | 路径白名单与超时/缓存策略 `UpstreamPolicy`、RFC 兼容 Cookie 合并器 `WanCookieMerger`、请求追踪拦截器 `RequestTraceInterceptor`（注入 `x-request-id`）、会话隔离拦截器 `WanSessionCookieInterceptor`、底层 `WanHttpClient` 以及全部 DTO 与 HTML 实体清洗映射器 `WanMappers`。 |
| `:core:reader` | Android + Hilt + Jsoup | 7 道安全门禁的正文抓取引擎 `DefaultArticleReaderExtractor`（协议校验、10 大技术域名白名单、每次重定向逐跳 DNS 公网 IP 校验防 SSRF、MIME 校验、3MB 流式上限、1 小时 Room 缓存）+ Jsoup 白名单 AST 净化器 `ReaderSanitizer`。 |
| `:core:data` | Android + Hilt | 实现 `:core:domain` 中的全部 9 个 Repository 接口；内建 `PublicCacheCoordinator` 实现 SWR（新鲜直返 + 弱网/断网陈旧缓存兜底 + 损坏 JSON 自愈剔除）与三态登录会话状态机。 |
| `:core:designsystem` | Android + ViewBinding | 视觉原子库：18 个 `pal*` 语义属性、7 套节日皮肤 × 明暗双模式共 221 个调色板色值、中英双语各 266 条国际化文案、27 个矢量图形/毛玻璃 Drawable、主题管理器 `PlayHmThemeManager`、全屏粒子背景 `SkinDecorBackgroundView` 与弹簧底部导航栏 `SpringBottomNavBar`。 |
| `:core:ui` | Android + ViewBinding | 跨模块可复用业务 UI 组件：文章/项目/胶囊标签/列表底栏 `Adapter`、3 秒自动轮播 `BannerCarouselView`、7 日趋势图 `TrendBarsView`、弹簧分段控制器 `SegmentedTabsView`、阅读进度悬浮气泡滚动条 `ScrollBarIndicatorView`、空/错/骨架屏控制器 `PageStateController` 以及跨模块导航接口 `PlayHmNavigator`。 |
| `:core:testing` | 纯 JVM | 单元测试公共基座：协程主线程替换规则 `MainDispatcherRule`、全套内存级 `Fake*Repository` 测试替身与标准测试夹具 `PlayHmTestFixtures`。 |

### 2.3 Feature 业务模块层（8 个）
| 模块路径 | 页面载体 | 对应业务功能 |
| :--- | :--- | :--- |
| `:feature:home` | `HomeFragment` | 首页 Banner 轮播（独立静默降级）+ 0 起始分页文章流 + 长按收藏/取消收藏（未登录自动引导登录）。 |
| `:feature:project` | `ProjectFragment` | 项目分类胶囊标签栏 + 1 起始分页项目图文封面列表 + 双层重试（区分分类加载失败与列表加载失败）。 |
| `:feature:official` | `OfficialFragment` | 公众号作者横向胶囊切换 + 1 起始分页历史文章流。 |
| `:feature:system` | `SystemFragment` + `TreeDetailActivity` | 知识体系双列/三列玻璃卡片网格 + 二级体系详情页（子分类胶囊切换 + 按 `cid` 内存缓存已加载分页数据）。 |
| `:feature:mine` | `MineFragment` | 三态个人中心卡片、积分 7 日趋势与可折叠互斥面板（积分明细 / 排行榜）、阅读 7 日统计、收藏（支持本地实时搜索）/分享（内联表单新增与删除）/历史三合一分段列表、7 皮肤实时预览切换器、语言与深浅色设置。 |
| `:feature:auth` | `AuthActivity` | 登录 / 注册双模式无缝切换页，接入 `LoginUseCase` / `RegisterUseCase` 前端校验与已登录防重入检测。 |
| `:feature:reader` | `WebDetailActivity` | 文章阅读页：优先渲染净化后的原生 `ReaderNode` AST 视图树（防御性二次标签/URL 校验），不支持域名或提取过短时平滑回退沙箱 `WebView`，支持 `Reader/Web` 一键切换、`90%/100%/120%` 字号缩放、8 秒加载受阻提示与阅读进度悬浮胶囊。 |
| `:feature:lab` | `LabActivity` | 实验室索引页及 9 个完整交互小工具（科学计算器、HarmonyOS/Android 像素单位换算、省市二级联动、九宫格抽奖、待办事项、目标进度管理、Swiper 画廊、路由栈模拟器、`httpbin` 网络诊断）。 |

---

## 3. Hilt 全局依赖注入装配关系

在多模块架构下，Feature 模块编译期根本看不见 `:core:data`，那么运行时 `HomeViewModel` 构造函数里的 `HomeRepository` 是从哪来的？答案是 `:app` 在最终打包时将所有 `@InstallIn(SingletonComponent::class)` 模块汇聚到了同一个 Dagger 组件图中：

| Hilt Module | 所在模块 | 提供的核心单例绑定 |
| :--- | :--- | :--- |
| `DispatchersModule` | `:core:data` | 提供 `@IoDispatcher` (`Dispatchers.IO`)、`@DefaultDispatcher` (`Dispatchers.Default`) 与全局 `Clock` (`SystemClock`)。 |
| `DataStoreModule` | `:core:datastore` | 创建 `playhm_preferences.preferences_pb` 单例 `DataStore<Preferences>` 并绑定 `PlayHmPreferencesDataSource`。 |
| `DatabaseModule` | `:core:database` | 构建 `playhm.db` 单例 `PlayHmDatabase`，暴露 `HistoryDao` 与 `ApiCacheDao`。 |
| `NetworkModule` | `:core:network` | 提供宽容模式 `Json` 序列化器、`@WanApiOkHttp OkHttpClient`（挂载 `RequestTraceInterceptor` + `WanSessionCookieInterceptor`）与 `@ReaderOkHttp OkHttpClient`（禁用自动重定向 `followRedirects(false)` 专供防 SSRF 逐跳检查）。 |
| `ReaderModule` | `:core:reader` | 将 `DefaultArticleReaderExtractor` 绑定到 `ArticleReaderExtractor` 接口。 |
| `DataModule` | `:core:data` | 使用 `@Binds` 将 `OfflineFirstHomeRepository`、`DefaultAuthRepository` 等 9 个实现类绑定到 `:core:domain` 的 9 个接口。 |

> **工程细节注意**：因为工程中同时存在两个不同配置的 `OkHttpClient`（API 专用 `@WanApiOkHttp` 与防 SSRF 专用 `@ReaderOkHttp`），任何注入 `OkHttpClient` 的地方（包括 `PlayHmApplication` 中的 Coil 图片加载器）都必须显式标注 `@WanApiOkHttp`，从而在编译期杜绝歧义绑定。

---

## 4. 零耦合跨模块导航设计（`PlayHmNavigator`）

为了避免各个 Feature 模块互相引用对方的 `Activity` 类（或引入沉重的全局路由表框架），我们在 `:core:ui` 中定义了轻量级的 `PlayHmNavigator` 接口：

```kotlin
interface PlayHmNavigator {
    fun openArticleDetail(url: String, title: String)
    fun openTreeDetail(chapterId: Long, chapterName: String)
    fun openLogin()
    fun openRegister()
    fun openLabIndex()
}

tailrec fun Context.findNavigator(): PlayHmNavigator? = when (this) {
    is PlayHmNavigator -> this
    is ContextWrapper -> baseContext?.findNavigator()
    else -> null
}
```

- **宿主统一实现**：`MainActivity` 实现 `PlayHmNavigator`，在方法内部调用 `WebDetailActivity.createIntent(...)`、`AuthActivity.createIntent(...)` 等完成跳转。
- **递归解包 `ContextWrapper`**：在 Android 中开启应用内多语言切换（`AppCompatDelegate.setApplicationLocales`）或动态叠加节日皮肤 `ThemeOverlay` 时，`Fragment.requireContext()` 返回的往往是一层或多层包装后的 `ContextThemeWrapper`。通过 `tailrec fun Context.findNavigator()` 沿着 `baseContext` 链递归向上查找，确保无论嵌套多少层主题/语言上下文都能稳健拿到宿主 `MainActivity`。
- **二级 Activity 间解耦回调**：对于不挂在 `MainActivity` 下的独立 `TreeDetailActivity`，其点击文章跳转阅读器通过伴生对象函数槽位 `TreeDetailActivity.articleOpener` 由 `PlayHmApplication.onCreate()` 在启动时注入，彻底消除 `:feature:system` 与 `:feature:reader` 之间的模块依赖。

---

## 5. 单向数据流（UDF）与生命周期安全订阅

所有 Feature 模块的 `ViewModel` 与 `Fragment / Activity` 均遵循统一的响应式状态管理范式：

1. **持久 UI 状态用 `StateFlow<UiState>`**：
   - 每个页面定义一个不可变 `data class XxxUiState(...)`，包含列表数据、`isLoading`、`isRefreshing`、`isLoadingMore`、`hasMore`、`error` 等完整快照。
   - 视图层通过 `:core:ui` 提供的扩展函数 `viewLifecycleOwner.launchOnStarted { viewModel.uiState.collect { ... } }`（内部封装 `repeatOnLifecycle(Lifecycle.State.STARTED)`）收集状态——当页面退到后台（`STOPPED`）时自动挂起收集，回到前台重新恢复，既不浪费资源也绝不会在 `onDestroyView` 后触发空指针崩溃。
2. **一次性副作用用 `Channel<UiEvent>(Channel.BUFFERED)`**：
   - 诸如弹出 Toast 提示、401 未登录拉起登录页、登录成功关闭当前页等**只应消费一次**的事件，绝不塞进 `StateFlow`（否则屏幕旋转重建会重复触发），而是通过 `Channel(Channel.BUFFERED).receiveAsFlow()` 精准投递一次。
3. **主壳层 5 Tab 状态保活**：
   - `MainActivity` 切换底部 5 个主 Tab 时，使用 `FragmentTransaction.hide(old).show(target)` + 首次访问按需 `add()`，并配合 `onSaveInstanceState` 保存当前选中 Tab。用户在“博文”滑到第 5 页切去“我”再切回“博文”时，列表滚动位置与已加载分页数据毫秒级原样保留。

---

> 下一篇我们将深入本工程最硬核的底层机制：阅读 [`03-data-network-cache-and-security.md`](./03-data-network-cache-and-security.md)，解析网络协议策略、Cookie 会话隔离、Room SWR 离线缓存与 7 道门禁防 SSRF 阅读器安全架构。

# PlayHM Android 技术文档导航 (`docs/`)

欢迎阅读 `android-play`（PlayHM Android 客户端）的工程架构与配置说明文档。本项目采用 **纯原生 Kotlin + XML 视图体系（ViewBinding + 自定义 View + Material 3）**，以 **20 个 Gradle 模块** 的 Clean Architecture + UDF（单向数据流）架构实现，与 [`next-play-hm`](https://github.com/hfcypm/next-play-hm) 保持 1:1 的功能、视觉、数据语义与安全基线对齐。

为了方便不同背景的开发者**由浅入深、循序渐进**地掌握整个工程，文档按阅读顺序拆分为以下 5 个专题章节：

---

## 推荐阅读路线（循序渐进）

| 阅读顺序 | 文档文件 | 核心主题 | 适合了解的问题 |
| :---: | :--- | :--- | :--- |
| **第 1 步** | [`01-getting-started-and-build-config.md`](./01-getting-started-and-build-config.md) | **环境准备与构建配置详解** | JDK / SDK 版本要求、`settings.gradle.kts` 仓库隔离、`gradle.properties` 性能开关、`libs.versions.toml` 版本目录，以及 `build-logic` 7 个复合约定插件如何消除重复配置。 |
| **第 2 步** | [`02-architecture-and-modularization.md`](./02-architecture-and-modularization.md) | **整体分层架构与 20 模块依赖图** | App / Feature / Domain / Data / Core 五层职责划分、20 个模块的完整清单与依赖规则、Hilt 依赖注入装配图、UDF 单向数据流（`StateFlow` + `Channel`）以及零耦合跨模块导航 `PlayHmNavigator`。 |
| **第 3 步** | [`03-data-network-cache-and-security.md`](./03-data-network-cache-and-security.md) | **数据层、网络会话、SWR 缓存与安全体系** | `WanHttpClient` 超时与重试预算、Cookie 会话隔离与 RFC 合并算法、Room 公共接口 SWR 离线回退缓存、7 道门禁防 SSRF 阅读器清洗引擎（`ReaderSanitizer`）与 `network_security_config.xml`。 |
| **第 4 步** | [`04-ui-design-system-and-features.md`](./04-ui-design-system-and-features.md) | **Liquid-Glass 视觉系统、节日皮肤与业务模块** | XML + ViewBinding 视图工程规范、18 个 `pal*` 语义主题属性、7 套节日皮肤（Canvas 粒子背景 + 明暗双色盘）、物理弹簧导航栏（`SpringBottomNavBar`）、平板自适应布局（`sw600dp` / `840dp`）以及 8 大业务模块实现细节。 |
| **第 5 步** | [`05-testing-ci-and-release.md`](./05-testing-ci-and-release.md) | **自动化测试、冒烟测试、Lint、CI 与发布加固** | 四层测试金字塔（纯 JVM 单元测试 + `MockWebServer` 协议冒烟 + Robolectric 全页面 UI 冒烟 + Espresso 真机插桩冒烟）、Android Lint 规则、R8 混淆与 GitHub Actions 流水线。 |
| **扩展** | [`06-ashare-news-design.md`](./06-ashare-news-design.md) | **「A股资讯」功能设计方案** | 顶部 Tabs 分类导航的金融资讯数据源盘点（东方财富栏目号、7×24 快讯、新浪滚动、华尔街见闻、财联社签名、Tushare 授权）、统一领域模型与去重策略、Liquid-Glass 界面规范、缓存/安全清单与三阶段实施计划。 |
| **扩展** | [`07-ashare-market-design.md`](./07-ashare-market-design.md) | **「A股行情」功能设计方案**（沪深京 / 板块 / 创业板 / 科创板 / 北交所） | 东方财富 `push2/push2his/push2ex/datacenter-web` 四类接口的字段字典（`f`/`fs`/`secid` 市场号）、腾讯 `qt.gtimg.cn` 与 `ifzq.gtimg.cn` 备源、`MarketModule` 配置化 + **沪/深/京 三页签（不合并）**、`MarketSourceRouter` 主备冷却、零依赖自绘图表（分时/K线/treemap/涨跌分布）、SWR 缓存 TTL 表与 220ms 限流、一期只做 ★ 项的 8 天实施计划。 |

---

## 快速索引：我想直接找某个功能的源码位置？

- **应用入口 & 底部栏/侧边栏壳层**：`app/src/main/kotlin/com/playhm/android/MainActivity.kt`
- **构建约定插件（Convention Plugins）**：`build-logic/convention/src/main/kotlin/`
- **依赖版本单一数据源**：`gradle/libs.versions.toml`
- **18 个语义颜色 Token & 7 套皮肤样式**：`core/designsystem/src/main/res/values/attrs.xml`、`colors.xml`、`themes.xml`、`values-night/themes.xml`
- **全屏节日粒子背景 & 弹簧胶囊导航栏**：`core/designsystem/src/main/kotlin/com/playhm/android/core/designsystem/view/`
- **WanAndroid 网络客户端 & Cookie 合并器**：`core/network/src/main/kotlin/com/playhm/android/core/network/`
- **防 SSRF 正文抓取 & Jsoup AST 净化器**：`core/reader/src/main/kotlin/com/playhm/android/core/reader/`
- **Room 数据库 & SWR 离线缓存协调器**：`core/database/` 与 `core/data/src/main/kotlin/com/playhm/android/core/data/cache/PublicCacheCoordinator.kt`
- **5 大主 Tab + 登录 + 阅读器 + 9 合 1 实验室**：`feature/{home,project,official,system,mine,auth,reader,lab}/`
- **「A股资讯」设计方案（数据源 / Tabs / 界面规范 / 实施计划）**：[`06-ashare-news-design.md`](./06-ashare-news-design.md) 与预览图 `docs/assets/stock-news/`
- **「A股行情」设计方案（数据源 / 四模块 / 图表 / 限流 / 实施计划）**：[`07-ashare-market-design.md`](./07-ashare-market-design.md) 与预览图 `docs/assets/stock-market/`
- **全应用 UI 冒烟测试 & 网络/安全协议冒烟测试**：`app/src/test/kotlin/com/playhm/android/smoke/`、`app/src/androidTest/kotlin/com/playhm/android/smoke/`、`core/network/src/test/.../WanHttpClientSmokeTest.kt`、`core/reader/src/test/.../ArticleReaderSmokeTest.kt`

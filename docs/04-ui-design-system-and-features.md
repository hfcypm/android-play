# 04. Liquid-Glass 视觉系统、节日皮肤与业务模块详解

本文是 `android-play` 系列文档的第 4 篇。本项目坚持采用 **100% 原生 Android XML 视图体系 + ViewBinding + 自定义 Canvas / 物理弹簧动画**（不依赖 Jetpack Compose），完整还原了 HarmonyOS / `next-play-hm` 的 **Liquid-Glass（液态毛玻璃）** 质感、**7 套中国传统与西方节日主题皮肤**以及手机/平板响应式布局。

---

## 1. 18 个语义化设计 Token（`pal*` Theme Attributes）

为了让全站所有 XML 布局与自定义 View 在切换 **浅色 / 深色模式** 以及 **7 套节日皮肤** 时无需硬编码任何色值，`:core:designsystem` 在 `res/values/attrs.xml` 中定义了 **18 个 `pal*` 语义主题属性**：

| 属性分组 | 属性名 (`?attr/...`) | 视觉语义用途 |
| :--- | :--- | :--- |
| **三段环境背景** | `palBgTop`, `palBgMid`, `palBgBottom` | 全屏自顶向下（`0% -> 40% -> 100%`）三色柔和渐变底色 |
| **毛玻璃卡片** | `palCard`, `palCardBorder`, `palCardShadow` | 半透明卡片填充色、`0.75dp` 高光细描边与阴影色调 |
| **三级文字层级** | `palTextPrimary`, `palTextSecondary`, `palTextTertiary` | 主标题、摘要/副标题、时间戳/辅助说明三级对比度文字 |
| **品牌强调与态** | `palAccent`, `palIdle` | 主题强调色（默认朱砂红 `#E8423F` 及其各节日专属主色）与未激活图标态 |
| **胶囊与顶底栏** | `palPill`, `palPillShadow`, `palBar`, `palBarBorder`, `palBarShadow` | 悬浮底部导航栏、分段控制器滑块、分类胶囊背景与描边 |
| **表单与浮层** | `palMuted`, `palInput`, `palPopover` | 代码块/引用块弱化底色、搜索/登录输入框背景、弹窗浮层底色 |

### 主题叠加机制（`Theme.PlayHM` + `ThemeOverlay`）

1. 基础主题 `Theme.PlayHM`（分别定义在 `values/themes.xml` 与 `values-night/themes.xml`）继承自 `Theme.Material3.DayNight.NoActionBar`，提供默认经典配色的全套 `pal*` 值，并将 Material 3 原生属性（`colorPrimary`, `colorSurface`, `colorOnSurface`）桥接到 `?attr/pal*`。
2. 7 套皮肤对应 7 个轻量级 `ThemeOverlay.PlayHM.Skin.*` 样式（同样在 `values/` 与 `values-night/` 各有一份，合计 **7 × 2 = 14 套完整明暗调色板**）。
3. 每个 `@AndroidEntryPoint` `Activity.onCreate()` 在 `super.onCreate(savedInstanceState)` 完成 Hilt 依赖注入之后、`inflate` 视图树之前读取当前皮肤并执行一行：
   ```kotlin
   theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)
   ```
   既保证 Hilt 字段注入严格先于属性读取（杜绝冷启动 `UninitializedPropertyAccessException`），又让随后渲染的整个视图树中的 `@drawable/bg_glass_card`、`?attr/palTextPrimary` 等所有 XML 引用瞬间解析为目标节日皮肤色值！

---

## 2. 7 套节日皮肤与全屏 Canvas 粒子引擎（`SkinDecorBackgroundView`）

位于 `:core:designsystem` 的 `SkinDecorBackgroundView` 铺在每个 Activity 根布局的最底层，严格不可交互（`isClickable = false`, `importantForAccessibility = NO`），绝不抢占上层列表滑动手势，同时通过 `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` 自动感知系统“减弱动态效果 / 无障碍关闭动画”设置。

7 套皮肤各自的主题色调与自定义 Canvas 绘制元素如下：

| 皮肤枚举 (`AppSkin`) | 存储键值 | 主题主色印象 | `SkinDecorBackgroundView` 专属 Canvas 场景与粒子动画 |
| :--- | :--- | :--- | :--- |
| `NONE` | `none` | 经典纯白/深空灰 + 朱砂红 | 纯净三段式背景渐变，不启动帧动画定时器（零额外 GPU 开销） |
| `SPRING_FESTIVAL` | `spring-festival` | 新春暖金绯红 | 顶部暖金径向光晕 + 左右微风摆动的红金灯笼 + 8 颗闪烁四角金星 |
| `CHRISTMAS` | `christmas` | 圣诞松林绿与雪白 | 顶部四弧段彩色呼吸串灯（红/黄/绿/蓝交替明灭）+ 随正弦横向飘落的雪花粒子 |
| `HALLOWEEN` | `halloween` | 万圣暗夜紫与南瓜橙 | 右上角暖黄满月光晕 + 左上角放射状蛛网 + 展翅波浪滑翔的夜蝠 |
| `MID_AUTUMN` | `mid-autumn` | 中秋桂花金与夜空蓝 | 右上角皎洁圆月光晕 + 底部冉冉升起并带烛芯暖光的孔明灯群 |
| `QIXI` | `qixi` | 七夕粉紫星河 | 横跨顶部的抛物线星光鹊桥 + 柔粉闪烁星尘 |
| `DUANWU` | `duanwu` | 端午艾草竹叶青 | 右上角斜生修竹叶簇 + 随风旋转飘落的竹叶粒子 |

此外，在“我（Mine）”页面的皮肤选择器中，自定义视图 `SkinMiniSwatchView` 还为每套皮肤实时绘制了微缩版 UI 骨架卡片 + 节日专属徽章矢量图标（红灯笼、圣诞树、南瓜灯、满月云纹、双星鹊桥、竹叶香粽），所见即所得。

---

## 3. 核心自定义交互控件（物理弹簧与微交互）

工程在 `:core:designsystem` 与 `:core:ui` 中封装了多个高帧率自定义组件：

1. **`LiquidGlassTabBar<K>` + `LiquidGlassBackdropHost`（iOS 26+ 通用液态玻璃底部切换栏组件）**
   - 沉淀在 `:core:designsystem` 中的**泛型可复用控件体系**（主导航栏 `SpringBottomNavBar` 即为 `LiquidGlassTabBar<MainTab>` 的开箱即用派生类，任意页面亦可通过 `LiquidGlassTabBar.Item<K>` 与 `R.styleable.LiquidGlassTabBar` 自定义属性直接复用）：
   - **实时底层画面折射与动态材质色调适配**：配合外层 `LiquidGlassBackdropHost`（在采样时自动剔除底栏自身防止套娃残影），在 `OnPreDraw` 中以低开销降采样实时捕获底栏正下方的滚动图文与节日背景粒子，执行双通道可分离扩散模糊，并实时提取底层画面的**感知亮度（Luminance）与平均环境色温**——外层半透明玻璃层折射柔和漫反射底图并动态呼吸调节不透明度与环境色渗透，内部激活液滴则以凸透镜放大率（`lgtbRefractionScale = 1.12x`）折射下方画面。
   - **双锚点弹簧流体果冻形变与跟手滑动（Jelly Fluid Physics）**：激活指示器并非刚性平移块，而是由前后两个独立物理弹簧（领航快弹簧 `stiffness = 490f` + 拖尾粘滞弹簧 `stiffness = 235f`）驱动的**体积守恒液滴**——跨 Tab 切换时水平拉长、垂直微收腰，抵达终点时弹性聚拢回弹；按住并左右横滑时，液滴实时膨胀（`pressSpring`）并粘滞跟随指尖连续滑过各个 Tab，同时投射径向手指环境反光光晕（`touchGlow`）。
   - **曲面凸透镜高光边缘与焦散质感**：外层胶囊与内部液滴均采用多段式斜向高光渐变描边（左上迎光弯月面亮白高光 + 右下主题色微焦散边缘），彻底区别于传统死板的单色静态毛玻璃。
   - **按需可配的滚动流体收缩 / 展开（默认主页保持固定尺寸）**：`LiquidGlassBackdropHost` 与 `LiquidGlassTabBar` 支持 `app:lgtbAutoCollapseOnScroll` 开关；主页 `activity_main.xml` 显式配置 `app:lgtbAutoCollapseOnScroll="false"`，在上下滑动浏览列表时底栏始终保持固定尺寸不缩放，完整保留实时折射、果冻液滴与跟手光晕体验（其他业务页复用时开启 `true` 即可获得滚动收缩/展开能力）。
2. **`SegmentedTabsView`（弹簧分段控制器）**
   - 用于“我”页面的“收藏 / 分享 / 历史”切换、语言/深浅色切换以及实验室工具栏，同样内置 `SpringForce` 胶囊指示器。
3. **`BannerCarouselView`（首页 3 秒自动轮播图）**
   - 基于 `ViewPager2` 封装，手指按下拖拽（`SCROLL_STATE_DRAGGING`）或视图滚出屏幕可视区（`getGlobalVisibleRect` 检测）时自动暂停轮播，松手恢复，底部配有动态伸长的胶囊圆点指示器（当前页 `18dp` 宽，非当前页 `6dp` 宽）。
4. **`TrendBarsView`（7 日阅读与积分趋势柱状图）**
   - 基于 `Asia/Shanghai` 东八区自然日聚合最近 7 天数据，有数据的日期按最大值比例绘制圆角主题色柱体并在柱顶标注数值，0 值日期绘制 `2dp` 柔和基线。
5. **`ScrollBarIndicatorView`（阅读进度悬浮百分比胶囊）**
   - 在文章阅读页右侧绘制 `5dp` 半透明圆角滑块，并在滑块左侧同步跟随一枚 `22dp` 高的磨砂胶囊实时显示 `1% ~ 100%` 阅读进度；停止滚动 `700ms` 后自动在 `200ms` 内淡出隐藏。

---

## 4. 手机 / 平板 / 折叠屏自适应响应式布局

应用全面开启 `enableEdgeToEdge()` 沉浸式系统栏，并通过 `ViewCompat.setOnApplyWindowInsetsListener` 精确处理状态栏、手势导航栏与软键盘（IME）内边距，同时针对不同屏幕宽度做了多级适配：

- **导航壳层两套布局自动切换**：
  - 手机竖屏（`app/src/main/res/layout/activity_main.xml`，`< 600dp`）：内容区全宽 + 底部悬浮 `SpringBottomNavBar`。
  - 平板/横屏/折叠屏展开态（`app/src/main/res/layout-sw600dp/activity_main.xml`，`>= 600dp`）：左侧固定 `NavigationRailView` 侧边导航栏 + 右侧主内容区（`ActivityMainBinding` 自动将两端独有控件生成为安全可空属性 `bottomNavMain?` / `navRailMain?`）。
- **列表列数动态扩展（`>= 840dp` 宽屏）**：
  - `HomeFragment`、`ProjectFragment`、`OfficialFragment` 在大屏下自动从单列 `LinearLayoutManager` 切换为双列 `GridLayoutManager(spanCount = 2)`，并通过自定义 `SpanSizeLookup` 让顶部 Banner 轮播图与底部加载状态条横跨整行（`spanSize = 2`）。
  - `SystemFragment` 知识体系网格在手机上展示 2 列，在 `>= 840dp` 大屏上自动扩展为 3 列，皮肤选择器扩展为 4 列。

---

## 5. 八大业务模块关键交互速览

1. **博文 (`:feature:home`)**：并发请求 `/banner/json` 与 `/article/list/0/json`（`async` 并行协程），即使轮播图接口异常也不阻塞文章流展示；支持下拉刷新、触底提前 4 个元素无感预加载（`attachInfiniteScrollListener(prefetchThreshold = 4)`）以及长按卡片弹窗收藏/取消收藏。
2. **项目 (`:feature:project`)**：先拉取项目分类树默认选中首项，分页从 **第 1 页** 开始；内置两级错误重试逻辑——分类为空时重试分类接口，分类已存在仅列表失败时精准重试当前 `cid` 列表。
3. **公众号 (`:feature:official`)**：展示技术公众号列表，切换作者时自动取消上一个未完成的列表请求 `Job` 防止数据串台。
4. **体系 (`:feature:system`)**：主网格展示一级体系章节、子分类数量大字号角标及 `" · "` 拼接的子节预览；点击进入 `TreeDetailActivity`，内部维护 `perCidCache: MutableMap<Long, CachedSectionFeed>`，在子标签间来回切换无需重复请求网络。
5. **我 (`:feature:mine`)**：集个人资料、积分趋势/明细/排行榜（互斥折叠面板，默认预览前 5 条支持展开与继续加载更多）、阅读活跃统计、收藏夹（支持按标题/作者/分类实时过滤搜索，取消收藏自动处理 `originId = -1` 兜底）、我的分享（校验非空标题与合法 `http/https` 链接）、本地浏览历史（自动去重上限 100 条）、7 套节日皮肤、中英双语与深浅色切换于一体。**零黑屏原地语言切换与丝滑外观过渡**：`MainActivity` 声明 `android:configChanges="locale|layoutDirection"` 并实现 `applyLanguageInPlace`，在切换中文/英文/跟随系统时**绝不销毁重建 Activity 与底层 `Window` / `Surface`**（从物理渲染层彻底根除窗口重建带来的黑屏闪烁），在存活窗口内直接热刷新顶栏、底部胶囊栏及 Fragment 视图（同时保留 `ViewModel` 数据与滚动位置）并配合 `180ms` 帧淡出遮罩；深浅色与节日皮肤切换则先确保 DataStore 落盘，再通过 `performSmoothAppearanceChange` 帧快照渐变遮罩与无闪窗口样式平滑过渡。
6. **认证 (`:feature:auth`)**：单页支持登录/注册模式切换，内置用户名 `>= 3` 位、密码 `>= 6` 位及二次密码一致性校验，若进入时检测到已登录自动提示并关闭。
7. **阅读器 (`:feature:reader`)**：支持原生 AST 阅读模式与 WebView 模式一键互切，支持 `90% / 100% / 120%` 三档字号持久化调节（同时作用于原生排版 `textSize` 与 WebView `settings.textZoom`）。
8. **实验室、自选股 + A股24小时快讯双Tab中心与A股实时行情系统 (`:feature:lab` + `:core:database`)**：除内置 9 款交互微应用（`BigDecimal` 高精度计算器、`px / vp / fp / lpx` 像素换算器等）外，置顶集成了完整的 **本地数据库自选股 + 24小时快讯 + 搜索看盘套件**：
   - **自选股与A股24小时快讯双 Tab 左右切换中心 (`StockFlashListActivity`)**：采用分段胶囊 Tab 栏 + `ViewPager2` 横向滑动架构统一承载 **「自选股」** 与 **「A股24小时快讯」**；其中自选股列表持久化存储于本地 Room 数据库（`watchlist_stocks` 表），按 `added_at DESC` 排序保证**新增加的自选股始终排在第一位（置顶）**，严格按**每页 30 条**加载并批量刷新实时红涨绿跌报价，完整支持下拉刷新与上拉无限分页加载；
   - **双右上角快捷搜股入口**：实验室首页入口卡片右上方与行情快讯中心顶栏右上方均配备 **「搜A股」** 快捷胶囊入口，一键进入 `StockSearchActivity`；
   - **A股实时搜索与右侧一键加自选 (`StockSearchActivity`)**：支持按 6 位代码、中文名称或拼音首字母防抖联想搜索沪深北 A 股、指数与场内 ETF，搜索结果与热门股列表右侧均配备 **`+ 自选 / ✓ 已自选`** 胶囊按钮，点击直接写入/移除本地 Room 自选股数据库；
   - **个股行情详情与盘口右上角加自选 (`StockDetailActivity` + `StockInteractiveChartView`)**：顶栏右上方与「实时盘口指标」卡片右上角均配备 **`+ 自选 / ✓ 已自选`** 联动按钮，集实时大字报价与日内高低区间条、15 项盘口核心指标网格、五档买卖盘口深度条，以及纯原生高性能 `Canvas` 图表（支持 **`分时` / `5日` / `日K` / `周K` / `月K`** 前复权无缝切换、VWAP 均价黄线、MA5/MA10/MA20 三色均线、红绿成交量副图及按住滑动十字光标逐点检视）于一体。
   - **实验室列表长按拖拽排序 + 顺序本地持久化 (`LabToolReorderAdapter` + `LabToolDragHelper`)**：首页 9 款微应用工具改为 `RecyclerView` 卡片列表，**长按任意卡片即可上下拖动**（拖到列表边缘自动滚动、拖拽卡片放大浮起并轻微倾斜、上下相邻卡片缩小让位，松手后 `ItemAnimator` 平滑归位）；落位后只在顺序真正变化时把 `LabTool` 枚举名序列写入 **DataStore**（`lab_tool_order`），**下次进入实验室自动按保存顺序渲染**，并在首项显示「置顶」标记；新增工具自动追加到末尾、已下线工具自动忽略（`LabToolOrdering.normalize`），不会破坏用户已排好的顺序。

---

> 最后一篇我们将聚焦质量保障与交付流水线：阅读 [`05-testing-ci-and-release.md`](./05-testing-ci-and-release.md)，了解单元测试矩阵、Lint 规则、R8 混淆配置与 GitHub Actions 自动化构建流程。

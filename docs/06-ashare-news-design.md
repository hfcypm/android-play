# 06. 「A股资讯」功能设计方案（我的 → 功能实验室 → A股资讯）

> 本文档回答两个问题：
> 1. **如果要做「顶部 Tabs 分类导航」的 A 股资讯聚合页，目前可用的金融资讯数据源有哪些？**
> 2. **在 PlayHM Android 现有架构（20 模块 Clean Architecture + XML ViewBinding + Liquid-Glass 设计系统）下，这个功能应该怎么设计与实现？**
>
> 文档中的接口地址、字段名与参数取值，均以公开资料 + 第三方开源实现（`akshare` 1.20.x、公开的东财 / 新浪 / 华尔街见闻 / 财联社抓取脚本）交叉核对而来。**这些第三方网页接口随时可能改版或加风控，接入前务必先做一次连通性验证**（健康检查方案见第 4.6 节与第 7 章）。数据版权与合规问题见第 5 章。

---

## 0. 结论速览（TL;DR）

| 问题 | 结论 |
| :--- | :--- |
| 顶部 Tabs 能不能直接由「一个接口」驱动？ | **不能**。国内所有公开财经资讯源都只提供「固定频道（栏目号）」，没有可远程拉取的「Tab 元数据接口」；Tabs 必须由客户端内置配置 + 单接口多渠道拉取。 |
| 推荐数据源组合 | 主源 **东方财富**（栏目最全、带证券关联、有 7×24 快讯）+ 备源/补充 **新浪财经滚动**、**华尔街见闻 7×24**、**财联社电报**（需签名，建议放服务端）；公告用 **巨潮 / 东财公告**；研报用 **东财研报 API**。 |
| 需要 API Key 吗？ | 上述公开接口都**不需要 Key**；但都有**非正式授权、无 SLA、可能加风控**的属性，正式商用必须走授权渠道（Tushare / Wind / 聚源等付费源，见 1.6）。 |
| 纯客户端直连可行吗？ | 技术上可行（现有 `WanHttpClient` 支持 `customBaseUrl`），但**推荐服务端聚合**：统一字段、统一风控、可换源、可缓存、可做合规过滤。 |
| Tabs 建议 | 首版 5 个固定 Tab：**快讯 / 要闻 / 公司 / 宏观 / 行业研报**，后续可扩 **公告**、**自选股**。首屏 0 延迟切换靠「单请求多栏目 + 分类预算」。 |

---

## 1. 数据源盘点：目前可用的 A 股资讯接口

### 1.1 东方财富（主源，栏目最全）

三类接口，按「资讯形态」分工：

#### (A) 频道资讯列表 `getNewsByColumns`：**驱动顶部 Tabs 的主力接口**

```
GET https://np-listapi.eastmoney.com/comm/web/getNewsByColumns
    ?client=web&biz=web_news_col
    &column={栏目号}
    &order=1&needInteractData=0
    &page_index={1..n}&page_size={20..200}
    &req_trace={13 位毫秒时间戳}
    &fields=code,showTime,title,mediaName,summary,image,url,uniqueUrl,Np_dst
```

返回结构（`data.list[]`）关键字段：

| 字段 | 含义 | 备注 |
| :--- | :--- | :--- |
| `title` | 标题 | |
| `summary` | 摘要 | 可能为空 |
| `showTime` | 发布时间 | `yyyy-MM-dd HH:mm:ss`，**注意是驼峰命名** |
| `mediaName` | 来源媒体 | 显示「来源」角标时直接用 |
| `uniqueUrl` | PC 详情页链接 | 优先于 `url` |
| `code` | 文章 ID | 拼移动端详情 `https://finance.eastmoney.com/a/{code}.html` |
| `image` | 配图 | 可为空数组 |
| `Np_dst` | 板块/分类辅助字段 | 可忽略 |

**栏目号（`column`）实测/社区交叉验证值**（来源：`zlai`、`k-spider`、`akshare` 等开源实现，均为同一套东财栏目体系）：

| Tab 建议 | 栏目名（东财站内） | `column` |
| :--- | :--- | :--- |
| 要闻 | 财经导读 | `344` |
| 宏观 | 国内经济 | `350` |
| 国际 | 国际经济 | `351` |
| 宏观研究 | 宏观研究 | `352` |
| 市场 | 证券聚焦 | `353` |
| 行业 | 产经新闻 | `355` |
| 深度 | 纵深调查 | `363` |
| 热点 | 热点扫描 | `365` |
| 评论 | 经济时评 | `371` |
| 产业 | 产业透视 | `372` |
| 公司 | 沪深公司（A 股） | `349` |
| 港股 | 港股公司 | `535` |
| 中概股 | 中概股公司 | `437` |
| 海外 | 欧美公司 | `440` |
| 研报 | 行业研究 | `421` |
| 早餐 | 财经早餐 | `1207` |

> ⚠️ 该接口的 `column` 是东财内部栏目 ID，**改版时可能变动**；上线前应逐栏目拉一次做「近 24h 是否有新条目」的健康检查，不健康的栏目自动降级隐藏（见 4.6 栏目健康检查）。

#### (B) 7×24 快讯 `getFastNewsList`：**「快讯」Tab + 实时增量**

```
GET https://np-weblist.eastmoney.com/comm/web/getFastNewsList
    ?client=web&biz=web_724&fastColumn={101..109}
    &sortEnd={上一页最后一条的 realSort，增量拉取用}
    &pageSize=200&req_trace={毫秒时间戳}
```

`data.fastNewsList[]` 关键字段：`code`、`title`、`summary`、`showTime`、`realSort`（自增排序水位线，做增量拉取/去重）、`stockList`（关联证券，格式 `市场.代码`，如 `0.000001` / `1.600000` / `90.BK0428`）、`titleColor`（1 = 红字焦点）。

`fastColumn` 频道（社区交叉验证）：

| 值 | 频道 | 可映射 Tab |
| :---: | :--- | :--- |
| `101` | 焦点快讯（红字） | 快讯（置顶） |
| `102` | 7×24 全球直播 | **快讯（默认）** |
| `103` | 上市公司快讯 | 公司 |
| `105` | 全球股市快讯 | 市场 |
| `106` | 商品快讯 | 期货/商品 |
| `107` | 外汇快讯 | 外汇 |
| `108` | 债券快讯 | 债券 |
| `109` | 基金快讯 | 基金 |

#### (C) 公告 & 研报

| 用途 | 接口 |
| :--- | :--- |
| 沪深京 A 股公告 | `GET https://np-anotice-stock.eastmoney.com/api/security/ann?sr=-1&page_size=50&page_index=1&ann_type=A&client_source=web&f_node={0 全部/1 财报/2 融资/3 风险/4 变更/5 重大/6 重组/7 持股变动}` |
| 公告详情 | `https://data.eastmoney.com/notices/detail/{stock_code}/{art_code}.html` |
| 个股/行业/策略/宏观/晨报研报 | `GET https://reportapi.eastmoney.com/report/list?...&qType={0 个股,1 行业,2 策略,3 宏观,4 券商晨报}`，PDF 模板：`https://pdf.dfcfw.com/pdf/H3_{infoCode}_1.pdf` |
| 个股新闻（按代码） | `GET https://search-api-web.eastmoney.com/search/jsonp?cb=...&param={JSON}`（JSONP，需剥壳；`type=cmsArticleWebOld`） |

### 1.2 新浪财经（备源，成熟稳定）

| 用途 | 接口 | 关键参数 |
| :--- | :--- | :--- |
| 7×24 全球快讯 | `GET https://zhibo.sina.com.cn/api/zhibo/feed` | `zhibo_id=152&page=1&page_size=20&tag_id=0&type=1`；解析 `result.data.feed.list[]` → `rich_text` / `create_time` |
| 频道滚动新闻（15 频道） | `GET https://feed.mix.sina.com.cn/api/roll/get` | `pageid=153&lid={频道}&num=50&page=1`；`lid`：`2516` 财经、`2517` 股票、`2518` 美股、`2510` 国内、`2511` 国际…；解析 `result.data[]` → `title` / `media_name` / `intro` / `url` / `ctime`（秒） |

> 新浪的资料最全、稳定性高，缺点是**没有「分类 = 股票相关」的强语义字段**，需要用标题关键词二次打标。

### 1.3 华尔街见闻（7×24 快讯，频道化）

```
GET https://api-one.wallstcn.com/apiv1/content/lives
    ?channel={global-channel|a-stock-channel|us-stock-channel|forex-channel|commodity-channel|hk-stock-channel|blockchain-channel}
    &client=pc&cursor={next_cursor}&limit=40
```

解析 `data.items[]` → `content_text`（正文）、`title`、`display_time`（秒）、`uri`（原文）、`is_important`（重要）、`channels`（标签）。
**`a-stock-channel` 几乎就是现成的「A 股快讯」Tab 数据源**，且支持 `cursor` 游标翻页，适合做下拉刷新 + 加载更多。

### 1.4 财联社电报（需签名，建议放服务端）

```
GET https://www.cls.cn/v1/roll/get_roll_list
    ?app=CailianpressWeb&category=&last_time={秒}&os=web&refresh_type=1&rn=20&sv=8.4.6
    &sign={md5(sha1(按 key 字典序拼接的 query))}
```

- 解析 `data.roll_data[]` → `title` / `content` / `ctime` / `level`（`A`/`B` 为「重点」）。
- 签名是**纯本地可算**的（`sign = md5(sha1(sortedQuery))`，见 `akshare.stock_info_global_cls`），不依赖任何 Key；但拿到客户端里等于把爬虫逻辑公开，且财联社风控较严，**更推荐服务端代理**。
- 旧版 `cls.cn/nodeapi/telegraphList` 等接口已 404，不要再接。

### 1.5 同花顺 / 金十 / 富途 / 财新（可作补充）

| 来源 | 接口 | 说明 |
| :--- | :--- | :--- |
| 同花顺全球直播 | `GET https://news.10jqka.com.cn/tapp/news/push/stock?page=1&tag=&track=website` | `data.list[]` → `title` / `digest` / `rtime`（秒）/ `url`；防爬较严，可能需 `hexin-v` 头 |
| 金十数据快讯 | `GET https://flash-api.jin10.com/get_flash_list?channel=-8200&max_time=` | 需要 `x-app-id` 头，**不建议直连** |
| 富途牛牛快讯 | `GET https://news.futunn.com/news-site-api/main/get-flash-list?pageSize=50` | `data.data.news[]` → `title` / `content` / `time` / `detailUrl` |
| 财新数据通 | `GET https://cxdata.caixin.com/api/dataplus/sjtPc/news?pageNum=1&pageSize=100` | `tag` / `summary` / `url`，偏深度 |

### 1.6 付费 / 授权源（正式商用首选）

| 源 | 能力 | 成本与门槛（公开资料） |
| :--- | :--- | :--- |
| **Tushare Pro** `news` / `major_news` / `anns_d` / `cctv_news` | 统一字段的新闻快讯、长文、公告、新闻联播；`src` 支持新浪/东财/财联社/华尔街见闻/同花顺等 | `news` 等**需单独开权限（与积分无关）**，公开报价约 1000 元/年（个人），机构 10 倍 |
| Wind / 聚源 / 恒生 | 机构级资讯 + 行情 + 研报 | 商务采购 |
| 交易所官方 | 巨潮 `cninfo` 公告（免费公开）、沪深交易所官网公告 | 免费但需要自行清洗 |

> 现实建议：**Demo / 内部版本**用 1.1–1.4 的公开源；**面向 App Store 的商业版本**优先「服务端 + 官方授权源（Tushare 或更上游数据商）+ 公开源兜底」，并在应用内声明数据来源与「不构成投资建议」。

### 1.7 数据源对比矩阵（选型依据）

| 维度 | 东财 `getNewsByColumns` | 东财 `getFastNewsList` | 新浪 roll / zhibo | 华尔街见闻 lives | 财联社 roll | Tushare |
| :--- | :-: | :-: | :-: | :-: | :-: | :-: |
| 免费、无 Key | ✅ | ✅ | ✅ | ✅ | ✅（需本地签名） | ❌（付费权限） |
| 中文章节分类 | ✅ 16+ 栏目 | ✅ 9 频道 | ⚠️ 仅 15 个大频道 | ✅ 6 频道 | ⚠️ 仅「全部 / 重点」 | ✅ `channels` 字段 |
| 证券关联（stockList） | ✅ | ✅ | ❌ | ⚠️ 部分带代码 | ⚠️ `subjects` | ✅ |
| 游标/增量拉取 | ⚠️ 仅分页 | ✅ `sortEnd` + `realSort` | ✅ 分页 | ✅ `cursor` | ✅ `last_time` | ✅ 时间窗 |
| 字段稳定性 | 中（改版频繁） | 中 | 中高 | 中高 | 中 | 高（有文档） |
| 风控强度 | 中（会封 IP） | 中高 | 低 | 低 | 高（签名 + 风控） | — |
| 适合客户端直连 | ⚠️ 可，但需限流 | ⚠️ | ✅ | ✅ | ❌ 建议服务端 | ❌ 会泄露 token |

---

## 2. 关键约束：为什么「Tabs 不能靠一个接口拿全」

1. **没有 Tab 元数据接口**：所有公开源都只接受「栏目号 / 频道号」参数，栏目清单随站点改版，没有稳定的「栏目列表 API」可远程拉取。
2. **单接口 = 单栏目**：想同时展示 5 个 Tab，朴素做法是 5 个请求；首屏会同时发起 5 个请求，冷启动变慢，且触发风控概率翻倍。
3. **跨栏目去重**：「7×24 快讯」与「频道资讯」会有重叠条目，需要 `title + 发布时间（分钟级归一）` 或 `articleId` 去重。
4. **证券关联格式不统一**：东财是 `0.000001`（市场.代码），新浪没有、华尔街见闻部分有，必须统一成 `SecId { market, code, name }`（见 3.2）。
5. **版权与合规**：公开接口是「网页接口」而不是「授权 API」，商用需评估；且资讯类内容必须带免责声明与来源标注。

---

## 3. 总体设计

### 3.1 架构分层（与现有工程一致）

```
┌──────────────────────────── feature/stocknews ────────────────────────────┐
│ StockNewsActivity (Liquid-Glass 壳 + SkinDecorBackgroundView)              │
│   ├─ HorizontalScroll PillTabBar  ── 顶部 Tabs（快讯/要闻/公司/宏观/研报） │
│   ├─ ViewPager2 + 每 Tab 独立 RecyclerView + SwipeRefresh                  │
│   └─ StockNewsViewModel (StateFlow<UiState> + Channel<Event>)              │
└───────────────────────────────────┬──────────────────────────────────────┘
                                    │ StockNewsRepository (domain)
┌───────────────────────────────────▼──────────────────────────────────────┐
│ core/domain: StockNewsRepository / NewsChannel / NewsItem / SecQuote       │
└───────────────────────────────────┬──────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼──────────────────────────────────────┐
│ core/data: DefaultStockNewsRepository                                     │
│   ├─ EastMoneyNewsSource / SinaNewsSource / WallStreetCnSource …          │
│   ├─ NewsMerger（去重 + 多源排序）                                        │
│   └─ StockNewsCache（Room：分 Tab 分页缓存 + ETag/游标）                   │
└───────────────────────────────────┬──────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼──────────────────────────────────────┐
│ core/network: 复用 WanHttpClient（customBaseUrl / 重试 / 5MB 上限 / 超时） │
└──────────────────────────────────────────────────────────────────────────┘
```

> 现有工程里的 `WanHttpClient.fetchRaw(...)` 已经支持 `customBaseUrl` 与 `enforceUpstreamAllowlist = false`（`DefaultNetTestRepository` 就是这么请求 httpbin 的），资讯源可以**直接复用**这套超时 / 重试 / 响应体上限 / `x-request-id` 链路，不必新造网络层。

### 3.2 统一领域模型（关键：把多源「归一化」）

```kotlin
// core/model
data class NewsChannel(
    val id: String,                 // "flash" / "headline" / "company" / "macro" / "report"
    val titleRes: Int,              // 便于多语言
    val source: NewsSourceKind,     // EASTMONEY / SINA / WALLSTREETCN / CLS
    val sourceChannel: String,      // 东财 column="350" / 华尔街见闻 "a-stock-channel" …
    val defaultTop = false,         // 是否置顶显示
)

data class SecRef(                  // 关联证券（行情 chip 用）
    val secId: String,              // 东财风格 "0.000001"
    val code: String,               // "000001"
    val name: String?,              // 服务端补全
    val market: Market,             // SZ / SH / BJ / INDEX / BK
)

data class NewsItem(
    val id: String,                 // 稳定去重键（见下）
    val channelId: String,
    val title: String,
    val summary: String?,
    val sourceName: String,         // "东方财富" / "财联社"
    val publishAt: Long,            // epoch millis（Asia/Shanghai 解析）
    val url: String,                // 原文（PC 详情）
    val mobileUrl: String?,         // 移动详情（优先）
    val isTop: Boolean = false,     // 红字焦点 / level A·B
    val imageUrl: String? = null,
    val stocks: List<SecRef> = emptyList(),
)

// 去重键策略（按优先级）：
// 1) 源文章 ID：东财 code / 华尔街见闻 uri / 财联社 id
// 2) 无 ID 时：normalize(title).take(40) + "|" + floor(publishAt / 60_000)   // 分钟级
```

### 3.3 Tab 配置（客户端常量，随版本更新）

```kotlin
object StockNewsChannels {
    val DEFAULT: List<NewsChannel> = listOf(
        NewsChannel("flash",    R.string.news_tab_flash,     EASTMONEY, "102", defaultTop = true), // 7×24
        NewsChannel("headline", R.string.news_tab_headline,  EASTMONEY, "344"),                   // 财经导读
        NewsChannel("company",  R.string.news_tab_company,   EASTMONEY, "349"),                   // 沪深公司
        NewsChannel("macro",    R.string.news_tab_macro,     EASTMONEY, "350"),                   // 国内经济
        NewsChannel("report",   R.string.news_tab_report,    EASTMONEY, "421"),                   // 行业研究
    )
    // 可选扩展：国际 351 / 市场 353 / 公告 np-anotice / 自选股（多源关键词）
}
```

> **Tab 是否动态**：建议「服务端下发可覆盖 + 客户端内置兜底」。服务端配置（Firebase Remote Config / 自建 `/config`）只覆盖 `id → 栏目号 → 展示顺序 → 是否默认选中`，客户端永远有内置默认值，避免配置服务不可用时页面空白。

### 3.4 快速入口：要不要复用「我的」页已有的 Lab 卡片？

「我的」页当前只有一个 `btnOpenLab` 卡片进入实验室索引。若产品希望「少点一次」，**二期**可把该卡片拆成
「功能实验室」+「A股资讯」两个入口，或长按「功能实验室」直达资讯页；一期建议**保持单一入口**
（我的 → 功能实验室 → A股资讯），改动最小、也与实验室「工具集合」的心智一致。

### 3.5 首屏 Tabs 的三种实现策略（选型）

| 方案 | 请求数 | 切换成本 | 风控风险 | 结论 |
| :--- | :-: | :--- | :-: | :--- |
| A. 每 Tab 一个请求，懒加载 | 1（首 Tab）+ N | 首次切换要等 | 中 | 简单，但 Tabs 之间来回切会反复请求 |
| **B. 首屏并发聚合（5 个栏目各 1 页）+ ViewPager2 预加载 1 页** | 5 | 0（已预取） | 中高（并发） | **推荐**：`coroutineScope { async × 5 }`，单机限流 ≤ 2 并发 / 秒 |
| C. 服务端聚合接口 `/api/news?tab=flash` | 1 | 0 | 低（服务端统一限流 + 缓存） | 正式版推荐（见 3.7） |

**推荐落地顺序**：先做 B（纯客户端，最快看到效果），接口稳定后再把 `StockNewsRepository` 的实现切到 C，UI 与 ViewModel 完全不动（Repository 要预留单一接口）。

### 3.6 交互与状态设计（对齐现有 UDF 规范）

```
UiState
├─ channels: List<NewsChannel>          // 顶部 Tabs（来自配置）
├─ selectedChannelId: String
├─ pages: Map<String, ChannelState>     // 每个 Tab 独立分页/加载/错误状态
└─ refreshing: Boolean

ChannelState
├─ items: List<NewsItem>                // 已去重、已排序
├─ nextCursor / page: Int
├─ hasMore: Boolean
├─ status: Idle / Loading / Appending / Error(throwable, cachedItems)
└─ lastUpdatedAt: Long                  // 展示「16:39:02 已更新 24 条」
```

- **刷新**：顶部「7×24 直播中 · 最近刷新时间 · 刷新按钮」；`SwipeRefreshLayout` 下拉同效。
- **增量**：快讯 Tab 用 `realSort` / `last_time` 增量拉取（每 30s 轮询，页面 `onStop` 停掉），插入顶部并显示「N 条新内容」胶囊。
- **加载更多**：`page_index + 1`（东财）或 `cursor`（华尔街见闻）；`over` / 空列表判定 `hasMore=false`。
- **状态复用**：空 / 错误 / 加载直接复用 `core/ui/src/main/res/layout/view_page_state.xml` + `PageStateController`（`showLoading()` / `showError(e) { retry }` / `showEmpty(msg)`），与首页 / 项目页写法完全一致。
- **详情**：优先复用 `WebDetailActivity`（阅读器 + WebView 降级），但需把新域名加入 `UrlPolicy.DEFAULT_READER_ALLOWED_HOSTS`（`eastmoney.com`、`finance.eastmoney.com`、`wallstreetcn.com`、`cls.cn`、`sina.com.cn` 已包含 `sina.com.cn`）；**公告 PDF 不适合阅读器**，应走「系统浏览器打开」或内置 PDF 预览（二期）。

### 3.7 服务端聚合接口（正式版推荐形态）

```
GET /api/stock-news?tab=flash&cursor=&limit=20&lang=zh
→ {
    "tab": "flash",
    "serverTime": 1765000000000,
    "nextCursor": "1744706307082069",
    "items": [
      {
        "id": "em:202504153377382069",
        "title": "德国次日交付的基本负荷电力价格上涨32.3%",
        "summary": "…",
        "source": "东方财富",
        "publishAt": 1765000000000,
        "url": "https://finance.eastmoney.com/a/…",
        "important": true,
        "stocks": [{"secId":"0.000001","code":"000001","name":"平安银行"}]
      }
    ]
  }
```

服务端职责（这是「客户端直连」无法替代的部分）：

1. **限流与缓存**：同一栏目 30–60s 内只回源一次（`Cache-Control: s-maxage=30`），客户端 QPS 再高也不会打到上游。
2. **多源合并与去重**：同一事件（如某会议通稿）在新浪 / 东财 / 财联社都有，按 3.2 的去重键合并，保留最早来源 + 其他来源链接。
3. **关键词打标**：`股票代码 / 「A股」「沪指」「北向」「涨停」「并购重组」` → `stocks` 或标签，弥补新浪等源没有证券关联的缺口。
4. **合规过滤**：屏蔽「荐股」「目标价」类易踩线内容，统一加免责声明。
5. **换源**：上游改版时只改服务端，App 不用发版。

---

## 4. 详细界面设计（Liquid-Glass）

> 预览图（示意稿，基于 `pal*` 语义色 + 现有卡片样式绘制）见：
> `docs/assets/stock-news/01-entry-lab.png`（入口）、`02-feed-light.png`（浅色 Tabs 页）、`03-feed-dark.png`（深色）、`04-detail-light-dark.png`（详情）。

### 4.1 入口：我的 → 功能实验室

- 「我的」页仅把 `mine_lab_desc` 文案从「9 个鸿蒙练习页的原生 Android 复刻」改为「**10 个练习工具 · 新增 A股资讯**」，卡片右侧加 `NEW` 徽标 30 天后自动下线（`SettingsRepository` 里存 `news_badge_seen_at`）。
- 实验室索引屏**建议新增一条独立入口**，而不是直接扩 `LabTool` 枚举：

```kotlin
// LabActivity.buildIndexScreen() 内，在 LabTool.entries 之前单独渲染一张卡
addLabLaunchCard(
    title = getString(DesignR.string.lab_stock_news_title),  // "A股资讯"
    desc  = getString(DesignR.string.lab_stock_news_desc),   // "7×24 快讯 · 沪深公司 · 公告研报"
    badge = "A股",
    isNew = true,
) { startActivity(StockNewsActivity.createIntent(this)) }
```

> ⚠️ **为什么不直接往 `LabTool` 里加一项？** 现有 `PlayHmAppSmokeTest` 的 `smoke 07` 会
> `for (tool in LabTool.entries)` 逐个启动 `LabActivity` 并断言 `containerLabScreen.childCount == 1`
> —— 若新工具点击后跳到独立 Activity（容器内 0 个子 View），这条断言会失败。用「索引屏独立卡片」的方式，
> `LabTool` 保持 9 个不变，冒烟测试零改动，也避免把资讯这种重页面塞进 lab 的 `buildXxxScreen()` 体系。
> 若后续确实希望 `LabTool` 也包含它，则需同步把 `smoke 07` 改成「跳过 NEWS_STOCK 或断言启动了新 Activity」。

- 徽标样式复用现有 `bg_accent_pill_button`（accent 底 + 白字），与其它 9 个工具视觉一致；文案与 `lab_subtitle` 同屏展示（「鸿蒙练习页的 Android 原生复刻合集」→ 建议改为「练习页复刻 + 新增 A股资讯」）。

### 4.2 页面结构（Activity 级，而非 LabActivity 内嵌）

建议新增独立 Activity（`:feature:stocknews`），而不是继续往 `LabActivity` 的 `buildXxxScreen()` 里塞：

| 理由 | 说明 |
| :--- | :--- |
| 生命周期 | 资讯页需要 30s 轮询、`onStop` 暂停、下拉刷新、分页；`LabActivity` 的临时 View 会被 `containerLabScreen.removeAllViews()` 直接丢弃 |
| 导航 | 资讯 → 详情 → 返回要保持 Tab 与滚动位置；独立 Activity + `ViewModel` 天然支持 |
| 测试 | 现有 `PlayHmAppSmokeTest` 会遍历 `LabTool.entries` 并断言 `container.childCount == 1`；独立 Activity 不破坏该断言，只需为新工具加一条「点击后启动 Intent」的断言 |
| 体积 | 资讯模块依赖 `repository` + Room 缓存，独立模块避免把 lab 变成万能模块 |

`Activity` 根布局沿用现有壳层：

```xml
<FrameLayout>
    <SkinDecorBackgroundView id="@+id/skinDecorStockNews"/>   <!-- 节日皮肤背景 -->
    <LinearLayout id="@+id/layoutStockNewsRoot" orientation="vertical">
        <!-- ① 顶部栏：返回 + 标题 + 副标题（刷新时间） -->
        <include layout="@layout/view_stock_news_header"/>
        <!-- ② Tabs：横向滚动 Pill，选中项 accent 描边 + 胶囊底 -->
        <HorizontalScrollView><LinearLayout id="@+id/containerNewsTabs"/></HorizontalScrollView>
        <!-- ③ 直播状态条：● 7×24 直播中 · 16:39:02 已更新 24 条 · [刷新] -->
        <include layout="@layout/view_stock_news_live_strip"/>
        <!-- ④ ViewPager2：每 Tab 一页 -->
        <androidx.viewpager2.widget.ViewPager2 id="@+id/vpNewsPages"/>
    </LinearLayout>
</FrameLayout>
```

### 4.3 顶部 Tabs 视觉规范（与现有 `SegmentedTabsView` / `PillTabsAdapter` 对齐）

| 元素 | 规格 |
| :--- | :--- |
| 容器 | 固定在 header 下方（Tab 行本身**不参与列表滚动**），随 `enableEdgeToEdge` 处理 `statusBars` 内边距 |
| Tab 高度 | `28dp`，圆角 `14dp`（全胶囊） |
| 选中态 | 背景 `?attr/palPill`，描边 `?attr/palAccent`（`0.8dp`），文字 `?attr/palAccent` + bold |
| 未选中态 | 无背景（或 `palCard` 55% 透明），文字 `?attr/palTextSecondary`（**不要**用 `palTextTertiary`，深色模式下对比度不足） |
| 间距 | 首尾 `16dp`，Tab 间距 `10–12dp` |
| 指示器 | 选中胶囊用 `SpringAnimation`（`stiffness = 480f`）平滑滑动，复用 `SegmentedTabsView` 的弹簧逻辑 |
| 徽标 | 「公司」「公告」Tab 可挂未读红点（`8dp` 圆点，`palAccent`） |

> 现有 `core/ui/src/main/kotlin/com/playhm/android/core/ui/adapter/FeedAdapters.kt` 中的 `PillTabsAdapter`（`PillTabOption(id, label)`）可直接复用；若需要「不等宽 + 横向滚动」，把承载它的 `RecyclerView` 换成 `LinearLayoutManager(context, HORIZONTAL, false)` 即可（项目页 / 公众号页也是这么做的）。
>
> ⚠️ 首页 / 项目页的 Pill Tabs 是**随列表一起滚动**的；资讯页由于 5 个 Tab 需要常驻可见，建议把 Tab 行放在 `SwipeRefreshLayout` **外部**（固定 header 区），只有卡片列表滚动。这也是本文预览图里的布局。

### 4.4 资讯卡片（Liquid-Glass 玻璃卡）

```
┌────────────────────────────────────────────────────────────┐
│ 16:38   [焦点] 财联社                                         │  ← 时间 + 来源 + 重要标签
│ 国常会定调资本市场，券商板块午后集体拉升，两市成交额重回 1.6 万亿 │  ← 标题 14.5sp/700，最多 3 行
│ 会议提出增强资本市场内在稳定性；多家券商解读…                    │  ← 摘要 11sp/400，最多 2 行
│ [东方财富 +3.42%] [中信证券 +2.18%]                            │  ← 关联个股 chip（可选）
└────────────────────────────────────────────────────────────┘
```

- 卡片：`@drawable/bg_glass_card`（现有），`cornerRadius = 16dp`，`padding = 12dp`，卡片间距 `10dp`。
- 标题最多 3 行 `ellipsize=end`；摘要在「快讯」Tab 隐藏（快讯只需 1–2 行），在「要闻 / 公司 / 宏观」显示 2 行。
- **快讯首条**可加左侧 `2dp` accent 竖条 + 「最新」小标签，强化 7×24 体感。
- **涨跌色**：A 股习惯「红涨绿跌」，与美股相反。颜色建议新增语义 token（不要硬编码）：

  ```xml
  <!-- core/designsystem/src/main/res/values/colors.xml（浅色） -->
  <color name="pal_quote_up_light">#FFD92B27</color>
  <color name="pal_quote_down_light">#FF1E9E68</color>
  <!-- core/designsystem/src/main/res/values-night/colors.xml（深色） -->
  <color name="pal_quote_up_dark">#FFFF6B5E</color>
  <color name="pal_quote_down_dark">#FF3DBE8B</color>
  ```

  并在 `attrs.xml` 增加 `palQuoteUp` / `palQuoteDown`（`format="color"`），`values/themes.xml` 与 `values-night/themes.xml` 各绑定一次；7 套节日皮肤若需要单独微调，再在各 `ThemeOverlay.PlayHM.Skin.*` 里覆盖（默认继承即可，不用 7×2 全写一遍）。**色觉无障碍**：不要只用颜色区分，涨跌 chip 同时带 `+` / `-` 符号与箭头 `▲` / `▼`。
- 每张卡整体 `clickable` → `WebDetailActivity`；长按 → 收藏或「复制链接」。**注意**：现有收藏接口是 WanAndroid 的文章收藏（`/lg/collect/{id}/json`，`id` 是 WanAndroid 文章 ID），第三方资讯 URL 不能用它，一期建议**本地收藏（写 Room，复用 `HistoryRepository` 的建表/裁剪思路）**，二期再考虑同步。
- 列表日期分隔用 `RecyclerView.ItemDecoration` 绘制（或 `ConcatAdapter` 插入 header item，更简单）；时间显示规则：今天 `HH:mm`，昨天 `昨天 HH:mm`，更早 `MM-dd HH:mm`，跨年 `yyyy-MM-dd HH:mm`。

### 4.5 响应式与平板

- `>= 600dp`：Tabs 固定在左侧 `NavigationRailView` 外；可在 `sw600dp` 布局里改为「左侧栏目列表 + 右侧单栏内容」的 Master-Detail（复用 `activity_main.xml` 的 rail 思路）。
- `>= 840dp`：正文最大宽度 `720dp` 居中，避免长行难读。
- 字号跟随现有 `readerFontRatio` 只在详情页生效，列表不提供字号调节（避免行高错乱）。

### 4.6 栏目健康检查（上线前必做）

`column` / `fastColumn` 都是上游内部编号，没有官方文档。建议写一个一次性的校验脚本或 Debug 页，对每个候选栏目：

1. 拉 `page_size=5` 的第 1 页；
2. 记录 `HTTP 状态 / 返回条数 / 最新一条 showTime / 字段完整率（title+showTime+mediaName）`；
3. 判定：`条数 > 0 && 最新 showTime 距今 < 24h && 完整率 > 90%` 才算健康；
4. 不健康的栏目在配置里标记 `enabled = false`，客户端启动时只渲染健康栏目（避免出现永远空白的 Tab）。

```bash
# 快速验证（本机 curl，仅用于开发调试）
curl -s 'https://np-listapi.eastmoney.com/comm/web/getNewsByColumns?client=web&biz=web_news_col&column=350&order=1&needInteractData=0&page_index=1&page_size=5&req_trace=1765000000000&fields=code,showTime,title,mediaName,summary,image,url,uniqueUrl,Np_dst' \
  | python3 -c 'import json,sys; d=json.load(sys.stdin); rows=d["data"]["list"]; print(len(rows), rows[0]["showTime"], rows[0]["title"])'
```

### 4.7 深色 / 皮肤

- 全部使用 `?attr/pal*`，禁止在布局里写死色值；深色预览见 `docs/assets/stock-news/03-feed-dark.png`。
- 7 套节日皮肤下，卡片会随 `ThemeOverlay.PlayHM.Skin.*` 自动换色；唯一需要单独处理的是**涨跌色**（4.4 的 `palQuoteUp/Down`），其余不需要分支。

---

## 5. 数据层与安全

### 5.1 网络接入方式（复用现有内核）

```kotlin
// 1) 新增 DTO（core/network/dto/StockNewsDtos.kt）——注意：不是 WanAndroid 的 {errorCode,data} 信封
@Serializable
data class EmColumnsResponseDto(
    val code: String = "",
    val data: EmColumnsDataDto? = null,
)

@Serializable
data class EmColumnsDataDto(
    val list: List<EmNewsDto> = emptyList(),
    val total: Int? = null,
)

@Serializable
data class EmNewsDto(
    val code: String = "",
    val title: String = "",
    val summary: String? = null,
    val mediaName: String? = null,
    val showTime: String = "",                 // "2026-12-06 16:38:27"
    val url: String? = null,
    val uniqueUrl: String? = null,
    // 现有 LooseStringSerializer 只处理标量；list 型字段建议照它的写法再补一个
    // LooseStringListSerializer（JsonNull / 非数组 → emptyList()），或直接声明为 JsonElement 手动判空
    @Serializable(with = LooseStringListSerializer::class)
    val image: List<String> = emptyList(),     // 上游可能给 null / [] / ["url"]
)

// 2) 数据源（core/data/repository/StockNewsRepositories.kt）
@Singleton
class EastMoneyNewsSource @Inject constructor(
    private val client: WanHttpClient,
) {
    suspend fun fetchChannel(column: String, page: Int, pageSize: Int): List<NewsItem> {
        val trace = System.currentTimeMillis().toString()
        val path = "/comm/web/getNewsByColumns" +
            "?client=web&biz=web_news_col&column=$column&order=1&needInteractData=0" +
            "&page_index=$page&page_size=$pageSize&req_trace=$trace" +
            "&fields=code,showTime,title,mediaName,summary,image,url,uniqueUrl,Np_dst"
        val raw = client.fetchRaw(
            path = path,
            method = "GET",
            customBaseUrl = "https://np-listapi.eastmoney.com",
            enforceUpstreamAllowlist = false,     // 非 WanAndroid 域名，需显式放行
            retriesOverride = 1,                  // 资讯允许一次重试，但别放大风控
            timeoutMsOverride = 10_000,
        )
        if (!raw.ok) throw WanError.fromStatus(raw.status)
        // ⚠️ 不能复用 requestData()：它会校验 {errorCode,data} 信封，而东财返回 {code:"1",data:{...}}
        val dto = client.json.decodeFromString(EmColumnsResponseDto.serializer(), raw.text)
        if (dto.data == null) throw WanError.parse("eastmoney: empty data, code=${'"'}${'$'}{dto.code}${'"'}")
        return dto.data.list.map { it.toDomain(channelId = column) }
    }
}
```

> 如果后续要给 `fetchRaw` 加自定义头（东财/华尔街见闻的 `Referer`、`User-Agent`），最小改动是给 `fetchRaw` 增加一个
> `headers: Map<String, String> = emptyMap()` 参数并透传给 `Request.Builder()`；不建议为此改 `UpstreamPolicy`。

要点：
1. **`customBaseUrl` + `enforceUpstreamAllowlist = false`**：与 `DefaultNetTestRepository` 请求 httpbin 完全一致的方式，不改 `UpstreamPolicy` 的白名单（避免把 WanAndroid 的路径策略污染成「什么都能请求」）。
2. **独立 OkHttp 客户端**（可选）：资讯域名的 `User-Agent` / `Referer` 需要单独设置，建议在 `:core:network` 加一个 `@Named("news")` 的 OkHttp 实例，或给 `fetchRaw` 增加 `headers: Map<String,String>` 参数（更小改动）。
3. **响应体上限**：`WanHttpClient` 已有 5MB 上限，资讯返回 ≤ 200KB，安全。
4. **强制 HTTPS**：`network_security_config.xml` 的 `base-config` 目前 `cleartextTrafficPermitted="true"`（为兼容老博客图片）。新资讯域名应加进 `domain-config` 的 `cleartextTrafficPermitted="false"` 列表（纯 HTTPS、无明文回退）。

### 5.2 缓存与离线

| 层 | 策略 |
| :--- | :--- |
| 内存 | `ViewModel` 内 `Map<channelId, List<NewsItem>>`，切换 Tab 不重拉 |
| Room | 复用 `api_cache` 表（`ApiCacheEntity`）：`cacheKey = "news:{channelId}:{page}"`，`tag = "news:{channelId}"`，TTL 快讯 `30s` / 栏目 `120s`；离线时回退 stale 数据并显示「离线缓存 · HH:mm」 |
| 去重 | 入库前按 `NewsItem.id` 覆盖；分页合并时保持 `publishAt` 降序 |
| 清理 | 每个频道最多保留 5 页（≈ 100 条）；`ApiCacheDao` 现有 `evictByTag(tag)` / `pruneExpired(now, maxStale)` 已够用（`pruneExpired` 在 App 启动时统一清理 7 天前的 `news:*`） |

### 5.3 安全清单

- [ ] 所有资讯请求走 `fetchRaw(customBaseUrl=…)`，**不透传用户输入**拼进 URL（Tab → 固定栏目号映射，白名单枚举）。
- [ ] 详情页复用 `UrlPolicy.parseExternalUrl` + 阅读器 7 道门禁；**新增域名必须显式加白名单**，不允许「任意 https 都进阅读器」。
- [ ] 若接服务端，客户端只信 `https://api.playhm.example`，服务端再出网；**不要**在客户端内置财联社签名或任何第三方 token。
- [ ] WebView 降级继续使用现有 `WebDetailActivity` 的沙箱配置（`allowFileAccess = false`）。
- [ ] 资讯内容渲染为纯文本 `TextView`（不用 `Html.fromHtml` 直接渲染上游 HTML），图片用 Coil 加载且只允许 `https`。
- [ ] 隐私：不做设备 ID / IMEI 采集；如接服务端，仅带匿名 `X-Request-Id` 与本工程的 `x-request-id` 约定一致。

---

## 6. 实施计划（建议拆 3 个 PR）

| 阶段 | 内容 | 验收 |
| :--- | :--- | :--- |
| **P1（1–2 天）静态骨架** | `:feature:stocknews` 模块 + `StockNewsActivity` + 实验室索引屏独立入口卡 + 顶部 Tabs + 假数据卡片 + 浅/深色截图 | 现有 Robolectric 冒烟全绿（`LabTool` 不动）；截图与本文预览一致 |
| **P2（2–3 天）真实数据** | `NewsColumnsDto` + `EastMoneyNewsSource` + `StockNewsRepository` + Room 缓存 + 下拉刷新 / 分页 / 去重 + 详情跳转（域名加白） | MockWebServer 契约测试 + 真机弱网回归；栏目健康检查 |
| **P3（2 天）增强** | 华尔街见闻 / 新浪备源切换、关键词打标、自选股 Tab、收藏与「我的」联动、App Widget（可选） | 断网可读缓存；源切换无感 |

**新增文件清单（预估 20 个）**：

```
feature/stocknews/
├── build.gradle.kts
└── src/main/
    ├── kotlin/com/playhm/android/feature/stocknews/
    │   ├── StockNewsActivity.kt
    │   ├── StockNewsViewModel.kt
    │   ├── StockNewsPagerAdapter.kt
    │   └── StockNewsListFragment.kt
    └── res/{layout,values,drawable}/
core/model/  NewsItem.kt / NewsChannel.kt / SecRef.kt
core/network/dto/ StockNewsDtos.kt（EmColumnsResponseDto / EmNewsDto / FastNewsDto）
core/data/repository/ StockNewsRepositories.kt
core/domain/ StockNewsRepository（接口）
app/  AndroidManifest.xml（注册 StockNewsActivity，入口仍在 lab，MainActivity 不用改）
feature/lab/ LabActivity.kt（buildIndexScreen() 增加独立入口卡，不动 LabTool 枚举）
core/designsystem/ strings（zh/en）+ colors（palQuoteUp/Down）
core/common/url/UrlPolicy.kt（新增域名白名单）
```

---

## 7. 测试与可观测

1. **契约测试**：`MockWebServer` 分别录制东财栏目 / 快讯 / 公告 / 研报的真实响应体（脱敏），断言 DTO 解析 + 归一化 + 去重。
2. **单元测试**：`NewsMerger`（跨源去重、时间排序、置顶优先）、`NewsTimeFormatter`（今天/昨天/跨年）。
3. **Robolectric UI 冒烟**：`StockNewsActivity` 启动 → 切换 5 个 Tab → 断言每页 `RecyclerView` 有数据（fake repository）。
4. **真机 Espresso**：离线模式进入页面 → 断言缓存提示可见。
5. **线上监控**：每个栏目记录 `status / costMs / itemCount`，连续 3 次空数据 → 本地隐藏该 Tab 并埋点（`news_channel_unhealthy`）。
6. **告警**：服务端模式下，上游 4xx/5xx 比例 > 5% 或 P95 > 2s 时告警。

---

## 8. 风险与对策

| 风险 | 影响 | 对策 |
| :--- | :--- | :--- |
| 上游栏目号变更 / 接口路径调整 | 某 Tab 永久空白 | 启动时栏目健康检查 + 服务端远程配置覆盖 + 客户端内置兜底 |
| 东财风控封 IP | 客户端请求 403 | 服务端聚合 + 单机限流（≤ 2 req/s）+ 切换新浪/华尔街见闻 |
| 内容版权 / 商用合规 | 上架风险 | 优先授权源；公开源仅做「标题 + 摘要 + 跳转原文」；声明来源；提供举报入口 |
| 资讯误导 / 投资建议 | 合规风险 | 显著位置「内容仅供参考，不构成投资建议」；不展示荐股/目标价；不提供交易入口 |
| Tab 过多导致横向滚动难发现 | 交互问题 | 首屏 5 个 Tab 一屏放下；更多栏目放「全部」二级页 |
| 深色/皮肤下涨跌色不可读 | 视觉问题 | 新增 `palQuoteUp/Down` 语义 token，7 套皮肤逐一声色验证（含色盲模拟） |

---

## 9. 竞品与可复用经验

| 产品 | 可借鉴点 |
| :--- | :--- |
| 东方财富 App | 「7×24」与「要闻」双通道；卡片带关联证券与涨跌；红字焦点 |
| 同花顺 | 「个股新闻」按自选股聚合；利好/利空标签 |
| 雪球 | 话题（Tag）与个股页联动，卡片信息密度高但有层次 |
| 华尔街见闻 | 快讯按 `channel` 拆分，支持 `cursor` 无限翻页；「重要」标记 |
| 财联社 | 「电报」按重要性 A/B 分级，重点内容加粗 + 红边 |

---

## 10. 开放问题（需要产品决策）

1. **是否需要「自选股」Tab？** 需要的话，自选股数据存哪（本地 DataStore 还是账号同步），以及是否要行情（复用东财 `push2` 行情接口 / 腾讯 `qt.gtimg.cn`），行情是否需要 5s 级刷新（耗电与合规）。
2. **是否要推送？** 焦点快讯推送需要接入 FCM/自建长连接，且需用户订阅策略（默认关闭，避免骚扰）。
3. **是否要 AI 摘要？** 可用服务端接入 LLM 做「3 行摘要 + 影响板块」，但需标注「AI 生成」并做合规审核。
4. **是否允许登录后收藏资讯？** 现有收藏接口是 WanAndroid 的文章收藏（`/lg/collect/{id}/json`），资讯是第三方 URL，建议**本地收藏（Room）**，不与 WanAndroid 账号耦合。

---

## 附：本文预览图的绘制说明

`docs/assets/stock-news/` 下的 4 张 PNG 是按本工程设计规格**用脚本绘制的设计示意稿**（非 App 截图）：

- 颜色全部取自 `core/designsystem/src/main/res/values/colors.xml` 的 `pal_classic_light_*` / `pal_classic_dark_*`；
- 卡片为 16dp 圆角玻璃卡 + 1dp 高光描边，模拟 `@drawable/bg_glass_card`；
- 字体为 Noto Sans SC（与 Android 默认中文字体 Noto Sans CJK 同族）；
- 内容为示例数据，**不代表真实行情**。

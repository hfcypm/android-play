# 03. 数据层、网络会话、SWR 缓存与安全体系

本文是 `android-play` 系列文档的第 3 篇。一个生产级客户端与普通 Demo 的最大差距往往体现在**弱网容错、会话边界隔离、脏数据清洗以及外部不可信网页/链接的安全防御**上。本章详细拆解 `:core:network`、`:core:datastore`、`:core:database`、`:core:data` 与 `:core:reader` 五大模块的协同机制。

---

## 1. 上游路径白名单与分级超时/重试策略（`UpstreamPolicy`）

在 `core/network/src/main/kotlin/com/playhm/android/core/network/policy/WanUpstreamPolicy.kt` 中，客户端并没有把所有 HTTP 请求一视同仁，而是先通过 `UpstreamPolicy.classifyUpstreamPath(path)` 对每一个请求路径做**白名单准入与分类定级**：

### 1.1 路径白名单与公共/会话严格二分

所有允许访问的 WanAndroid 接口路径由正则集合精确枚举，未命中白名单的路径直接在客户端本地拒绝（`WanErrorKind.CLIENT`），并严格划分为两类：

| 接口类别 | 代表路径示例 | 携带/写入 Cookie？ | 写入本地 Room 缓存？ | 缓存 TTL |
| :--- | :--- | :---: | :---: | :---: |
| **公共高频列表** | `/article/list/{p}/json`, `/project/list/{p}/json`, `/wxarticle/list/{id}/{p}/json` | **否** | **是** | **120 秒** (`2 min`) |
| **公共轮播/榜单** | `/banner/json`, `/coin/rank/{p}/json` | **否** | **是** | **120 ~ 180 秒** |
| **公共目录树** | `/tree/json`, `/project/tree/json`, `/wxarticle/chapters/json` | **否** | **是** | **300 秒** (`5 min`) |
| **会话敏感接口** | `/user/login`, `/user/register`, `/user/logout/json`, `/user/lg/**`, `/lg/collect/**`, `/lg/coin/**` | **是 (`session=true`)** | **绝对禁止 (`ttl=0`)** | `0`（永不落盘公共缓存） |

> **为什么要把公共接口与会话接口隔离得这么彻底？**
> 1. 隐私与多账号安全：个人收藏、分享、积分流水绝不进入公共缓存表，退出登录时无需担心残留隐私缓存被下一个账号读到。
> 2. 命中率最大化：公共文章流与知识体系树不随 Cookie 变化，剥离会话头后能稳定复用本地 SWR 缓存。

### 1.2 指数退避重试与总耗时预算（`WanHttpClient`）

位于 `WanHttpClient.kt` 的底层执行器实现了精细的容错控制：
- **单次尝试超时**：普通 GET 请求 `8,000 ms`；POST 写操作与认证请求 `10,000 ms`。
- **全局总预算（Total Budget）**：包含重试等待在内，整次调用最长不超过 `12,000 ms`，防止弱网下无限卡死 UI loading。
- **幂等重试规则**：**仅对 `GET` 请求**且错误属于瞬态故障（网络断连 `IOException`、超时 `SocketTimeoutException`、服务端 `502 / 503 / 504` 或限流 `429`）执行最多 1 次重试，采用 `200ms * 2^attempt + 随机抖动 (Jitter)` 退避；非幂等的 `POST` 请求（登录、收藏、新增分享）绝不自动重发。
- **响应体大小硬上限**：流式读取最多 `2 MB`（`MAX_API_BODY_BYTES`），超出立即中断连接并抛出 `WanError.fromStatus(502)`，防止异常网关返回超大响应撑爆内存（OOM）。

### 1.3 全链路结构化追踪日志（`RequestTraceInterceptor`）

每个请求自动生成或透传 `x-request-id` UUID 请求头，并在请求结束时通过 `Timber.tag("wan.http")` 输出单行 JSON 结构化日志：
```json
{"event":"wan.fetch","requestId":"...","method":"GET","path":"/article/list/0/json","status":200,"costMs":142}
```
日志**仅记录方法、路径、状态码与耗时**，严格不打印 `Cookie`、`Set-Cookie`、表单密码或响应正文。

---

## 2. WanAndroid Cookie 会话管理与三态认证模型

WanAndroid 采用传统的 HTTP Cookie（`loginUserName` + `token_pass` 等）维持登录态。客户端通过三层协作实现媲美现代 Token 体系的可靠性：

### 2.1 RFC 兼容的 Cookie 合并器（`WanCookieMerger`）

`WanSessionCookieInterceptor` 在收到会话接口的 `Set-Cookie` 响应头时，在协程互斥锁 `Mutex` 保护下调用 `WanCookieMerger.resolveSessionUpdate(currentJar, setCookies)`：
1. 只提取每条 `Set-Cookie` 第一个分号 `;` 之前的 `name=value` 主键值对，自动忽略 `Path`、`Domain`、`Expires`、`Max-Age`、`HttpOnly`、`Secure`、`SameSite` 等属性后缀。
2. **增量合并**：服务端若只刷新了单个字段（如轮换 `token_pass`），原先保存的 `loginUserName` 会完好保留。
3. **空值删除语义**：当调用 `/user/logout/json` 时，上游常返回 `token_pass=""; Expires=...`，合并器识别到值为空（`""` 或空串）会精确移除该键；若所有键均被清空，触发 `SessionUpdate.Clear` 彻底擦除 DataStore 中的 Cookie Jar。

### 2.2 三态用户会话状态机（拒绝“假登出”）

很多客户端一旦遇到电梯/地铁弱网导致 `/user/lg/userinfo/json` 请求超时，就会错误地把用户当成“未登录”踢回访客态。`DefaultAuthRepository` 通过 `AuthSessionState` 密封接口彻底解决了这一痛点：

- **`Loading`**：冷启动初始化读取本地会话状态中。
- **`Unauthenticated`**：本地无 Cookie，或服务端明确返回 WanAndroid 业务码 **`errorCode == -1001`**（真正的未登录/会话过期）。此时立即清空 DataStore 中的 Cookie 与用户快照。
- **`Authenticated(user)`**：成功拉取并同步最新个人信息、积分、等级与排名，同时将 `User` 快照序列化写入 DataStore。
- **`Error(error, cachedUser)`**：本地有会话，但刷新个人信息时遇到网络断开、超时或服务端 5xx 错误。此时**完整保留上次缓存的 `cachedUser` 正常展示头像、昵称与等级**，仅在卡片底部显示一条温和的错误提示条与“重试”按钮！

---

## 3. Room SWR 离线优先缓存协调器（`PublicCacheCoordinator`）

公共接口通过 `core/data/.../PublicCacheCoordinator.kt` 与 Room 的 `public_api_cache` 表实现 **SWR（Stale-While-Revalidate / Offline Fallback）** 策略：

```text
调用 fetchCached(cacheKey, tag, ttlMillis, forceRefresh)
  │
  ├─ 1. 若 forceRefresh == false：查询 Room 中对应的 ApiCacheEntity
  │      ├─ JSON 反序列化失败（脏数据/版本升级结构变化）？
  │      │     └─ 立即 evictByKey 自愈删除，转入网络拉取
  │      └─ 距离 updatedAt 未超过 ttlMillis（缓存新鲜）？
  │            └─ 直接返回缓存数据（0 网络耗时！）
  │
  └─ 2. 发起网络请求 networkFetch()
         ├─ 成功：将最新 DTO 序列化写入 Room（刷新 updatedAt），并异步清理超过 7 天的陈旧记录
         └─ 失败（捕获 Throwable）：
               ├─ 若属于瞬态网络错误（NETWORK / TIMEOUT / SERVER 5xx）且本地存在过期缓存快照：
               │     └─ 自动回退返回本地陈旧快照（离线依然能流畅看首页/项目/体系！）
               └─ 若无本地缓存或属于 4xx 客户端错误：
                     └─ 包装为 AppResult.Error 交由 UI 展示错误页与重试按钮
```

---

## 4. 7 道门禁防 SSRF 原生阅读器与 AST 净化引擎

当用户点击任意技术文章进入 `WebDetailActivity` 时，`DefaultArticleReaderExtractor`（`:core:reader`）并不是简单地把网页塞进 WebView，而是先尝试提取干净、无广告、支持字号排版与主题变色的原生阅读视图。由于文章链接可能指向公网任意地址，抓取器按顺序执行 **7 道严格的安全门禁**：

| 门禁序号 | 防御层 | 具体规则与阈值 |
| :---: | :--- | :--- |
| **第 1 关** | **URL 协议与凭证过滤** | `UrlPolicy.parseExternalUrl()` 仅放行 `http://` 与 `https://`；严禁 `javascript:`、`file:`、`content:`、`data:`、`intent:`，且拒绝携带 `user:password@host` 凭据的 URL。 |
| **第 2 关** | **10 大技术社区域名白名单** | `UrlPolicy.isReaderHostAllowed()` 仅对已知优质技术站点启用原生抓取：`wanandroid.com`, `juejin.cn`, `csdn.net`, `cnblogs.com`, `jianshu.com`, `oschina.net`, `segmentfault.com`, `zhihu.com`, `mp.weixin.qq.com`, `github.io`（含子域名，精确防后缀欺骗如 `evil-wanandroid.com`）。非白名单站点直接跳过抓取，回退沙箱 WebView。 |
| **第 3 关** | **DNS 公网 IP 校验（防 SSRF）** | 发起连接前先执行 `InetAddress.getAllByName(host)`，通过 `UrlPolicy.isPrivateInetAddress()` 拦截所有回环地址（`127.0.0.0/8`, `::1`）、RFC1918 私网（`10/8`, `172.16/12`, `192.168/16`）、链路本地与云元数据网段（`169.254.0.0/16`）、CGNAT（`100.64.0.0/10`）、IPv6 唯一本地地址（`fc00::/7`）及 IPv4-mapped IPv6 内网地址。 |
| **第 4 关** | **禁用自动重定向，手动逐跳复检** | `@ReaderOkHttp` 强制配置 `followRedirects(false)` 与 `followSslRedirects(false)`。遇到 `301/302/303/307/308` 时最多跟踪 **5 跳**，**每一跳的目标 `Location` 都会重新跑一遍第 1~3 关（协议 + 域名白名单 + 私网 IP 检查）**，彻底堵死“白名单域名 302 跳转到内网 `127.0.0.1` / `169.254.169.254`”的经典 SSRF 绕过手法。 |
| **第 5 关** | **MIME Content-Type 校验** | 响应头 `Content-Type` 必须包含 `text/html` 或 `application/xhtml+xml`，防止误下载二进制安装包或媒体流。 |
| **第 6 关** | **3 MB 流式读取熔断** | 按分块流式读取 HTML 字节流，一旦累计超过 **3 MB (`3,145,728 bytes`)** 立即关闭 Socket 并回退 WebView。 |
| **第 7 关** | **Jsoup AST 白名单净化与二次校验** | `ReaderSanitizer.extractFromHtml()` 剥离 `<script>`, `<style>`, `<iframe>`, `<form>`, `<nav>`, `<footer`> 等危险/噪音节点及所有 `on*` 事件属性；仅将 33 种安全排版标签转换为纯数据类型 `ReaderNode` 树（最大深度 `25`、最大节点数 `4,000`、正文有效字符数 `< 200` 则判定提取不足自动回退）。渲染层 `WebDetailActivity` 在构建原生 Android `TextView`/`ImageView` 时还会做**二次标签白名单与 `http/https` 链接校验（纵深防御）**。提取成功的 AST 在 Room 中缓存 **1 小时**。 |

---

## 5. Android 系统级网络安全与沙箱 WebView 加固

除了阅读器引擎外，系统层与 WebView 回退层也做了配套加固：

1. **`app/src/main/res/xml/network_security_config.xml`**：
   - 对核心 API 域名 `wanandroid.com`（含子域名）与实验室诊断域名 `httpbin.org` 配置 `cleartextTrafficPermitted="false"`，**由系统底层强制只允许 HTTPS 加密通信**。
   - 基础配置允许老旧第三方技术博客的 HTTP 配图或历史文章在阅读器/WebView 中正常显示，避免图文破裂。
2. **沙箱化回退 `WebView`（`WebDetailActivity.configureWebView()`）**：
   - 显式关闭本地文件与 ContentProvider 访问：`allowFileAccess = false`、`allowContentAccess = false`、`setSupportMultipleWindows(false)`。
   - 在 `shouldOverrideUrlLoading` 中接入 `UrlPolicy.parseExternalUrl()`，拦截所有自定义 App Scheme 唤醒与 `javascript:` 伪协议跳转。
   - 内置 **8 秒加载受阻守卫（`BLOCKED_GUARD_MS = 8_000L`）**：当微信公众号等页面长期卡白屏或主框架报错时，自动浮出毛玻璃引导卡片，方便用户一键使用系统外部浏览器打开。

---

> 下一篇我们将来到视觉与交互层：阅读 [`04-ui-design-system-and-features.md`](./04-ui-design-system-and-features.md)，详解 Liquid-Glass 毛玻璃设计系统、18 个动态语义颜色属性、7 套节日皮肤粒子动画以及全套业务模块实现。

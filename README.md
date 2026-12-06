# PlayHM Android (`android-play`)

Production-grade **Kotlin + XML (Android Views & ViewBinding)** native Android client cloned 1:1 in features, visual design, security posture, and data semantics from [`next-play-hm`](https://github.com/hfcypm/next-play-hm) (PlayHM HarmonyOS / Next.js WanAndroid client).

---

## Architecture & Configuration Documentation (`docs/`)

For a progressive, step-by-step Chinese technical guide covering project configuration, multi-module architecture, network/cache/security internals, Liquid-Glass UI, and CI/testing, see [`docs/README.md`](./docs/README.md):

1. [`docs/01-getting-started-and-build-config.md`](./docs/01-getting-started-and-build-config.md) — 环境准备、Gradle 调优、Version Catalog 与 `build-logic` 7 大约定插件详解
2. [`docs/02-architecture-and-modularization.md`](./docs/02-architecture-and-modularization.md) — Clean Architecture 五层职责、20 模块依赖图、Hilt 装配与零耦合导航
3. [`docs/03-data-network-cache-and-security.md`](./docs/03-data-network-cache-and-security.md) — 网络分级超时重试、Cookie 会话隔离、Room SWR 缓存与 7 道防 SSRF 阅读器门禁
4. [`docs/04-ui-design-system-and-features.md`](./docs/04-ui-design-system-and-features.md) — Liquid-Glass 语义属性、7 套节日皮肤粒子引擎、弹簧导航与业务模块实现
5. [`docs/05-testing-ci-and-release.md`](./docs/05-testing-ci-and-release.md) — 四层自动化测试与冒烟测试（Robolectric + MockWebServer + Espresso）、Android Lint、R8 混淆与 GitHub Actions 流水线

---

## Key Capabilities (1:1 Feature Parity)

1. **Adaptive Liquid-Glass Shell & Navigation**
   - **5 Primary Tabs**: Home (`博文`), Projects (`项目`), Official Accounts (`公众号`), Knowledge System (`体系` + `TreeDetailActivity`), and Mine (`我`), preserving scroll position and ViewModel state across switches.
   - **Phone (`< 600dp`)**: Floating translucent glass pill `SpringBottomNavBar` powered by `DynamicAnimation` (`SpringForce`) sliding capsule indicator.
   - **Tablet / Foldable (`sw600dp+`)**: Persistent Material `NavigationRailView` + edge-to-edge window insets handling.

2. **7 Holiday Skins + Light / Dark / System Palettes**
   - **18 semantic `pal*` theme attributes** resolved dynamically across Light & Dark themes.
   - **7 Skins**: Classic Red (`none`), Spring Festival (`spring-festival`), Christmas (`christmas`), Halloween (`halloween`), Mid-Autumn (`mid-autumn`), Qixi (`qixi`), and Dragon Boat (`duanwu`).
   - **Canvas `SkinDecorBackgroundView`**: Renders ambient 3-stop gradients, holiday ornaments (swaying lanterns, fairy lights, moon & cobweb, magpie bridge, bamboo leaves), and foreground particles strictly beneath content while respecting system reduced-motion (`ANIMATOR_DURATION_SCALE == 0`).

3. **Content Feeds & Multi-Tier SWR Caching**
   - **Home**: 3-second auto-advancing `BannerCarouselView` (silent degradation if `/banner/json` fails) + 0-indexed infinite-scroll article feed + long-press collect/uncollect.
   - **Projects**: Horizontal pill tabs (`/project/tree/json`) + 1-indexed cover-card feed (`/project/list/{p}/json?cid=`).
   - **Official Accounts**: Horizontal pill tabs (`/wxarticle/chapters/json`) + 1-indexed official account feed (`/wxarticle/list/{id}/{p}/json`).
   - **Knowledge System**: 2-column / 3-column glass `SystemCard` grid (`/tree/json`) showing chapter title, child section count, and `" · "` joined child summary -> `TreeDetailActivity` with horizontal sub-section `PillTabs` and per-`cid` in-memory paginated feed cache (`/article/list/{p}/json?cid=`, 0-indexed).
   - **Room SWR Cache**: Public GET responses cached in Room (`120s` feeds / `5m` trees / `2m` banners) with offline fallback on transient network failures.

4. **SSRF-Hardened Clean Article Reader + Sandboxed WebView Fallback**
   - **7-Gate Extractor (`DefaultArticleReaderExtractor`)**: Validates `http/https` scheme, enforces `DEFAULT_READER_ALLOWED_HOSTS` (`wanandroid.com`, `juejin.cn`, `csdn.net`, `cnblogs.com`, `jianshu.com`, `oschina.net`, `segmentfault.com`, `zhihu.com`, `mp.weixin.qq.com`, `github.io`), resolves DNS and rejects private/loopback/link-local/CGNAT/ULA IPs on every hop (`<= 5` manual redirects), verifies `text/html`, caps body at `3 MB`, and sanitizes via Jsoup into a typed `ReaderNode` AST (`>= 200` chars, depth `<= 25`, nodes `<= 4000`) cached for `1 hour`.
   - **Fallback & Controls**: Automatically degrades to a sandboxed `WebView` (`allowFileAccess = false`, `allowContentAccess = false`, external scheme guard) with instant Reader/Web toggle, `90% / 100% / 120%` font scaling, custom `ScrollBarIndicatorView`, reload, and external browser launch.

5. **3-State Auth Session & Mine Dashboard**
   - **Auth (`AuthActivity`)**: Login & Register (`username.trim >= 3`, `password >= 6`, confirm password match) with RFC-compliant `WanCookieMerger` persisting WanAndroid session cookies in DataStore.
   - **3-State Profile (`Loading` / `Authenticated` / `RefreshError(cachedUser)` / `Guest`)**: Transient `/user/lg/userinfo/json` errors preserve cached user profile with an inline retry alert instead of falsely logging out; only business code `-1001` clears session state.
   - **7-Day Analytics (`Asia/Shanghai`)**: Coin 7-day trend + mutually exclusive collapsible `PREVIEW_COUNT = 5` panels for Coin History (`/lg/coin/list/{p}/json`) and Leaderboard (`/coin/rank/{p}/json` with pinned user rank & top-3 badges), plus Reading Activity (`Today` + `Last 7 Days` + `TrendBarsView`).
   - **Segmented Content Tabs**: Favorites (client-side search + uncollect with `originId` fallback `-1`), My Shares (inline add share form + delete), and local Reading History (Room-backed, deduplicated by URL, capped at `100` entries).
   - **Runtime Localization & Theme**: Per-app language (`System` / `中文` / `English` via `AppCompatDelegate.setApplicationLocales`) and DayNight mode (`System` / `Light` / `Dark`).

6. **Feature Lab (`/lab` — All 9 Interactive Tools)**
   - Calculator (`BigDecimal` engine with division-by-zero guard), Pixel Unit Converter (`px` / `vp·dp` / `fp·sp` / `lpx`), Province-City Linked Selector, 9-Grid Lucky Draw Wheel, Todo List (`All / Active / Done`), Goal Progress Manager, Interactive Swiper Gallery, Navigation Stack Simulator (`Push / Pop / Replace / Reset`), and `httpbin` `GET / POST` Network Diagnostics.

---

## Multi-Module Architecture

```text
android-play/
├── build-logic/convention/   # Composite Gradle convention plugins (AGP 8.9, Kotlin 2.1, KSP, Hilt, Room)
├── app/                      # Application shell, MainActivity (BottomBar / NavigationRail), DI wiring, ProGuard
├── core/
│   ├── common/               # AppResult, WanError/WanErrorKind, Asia/Shanghai clock, SSRF UrlPolicy
│   ├── model/                # Pure Kotlin domain models, AppSkin/ThemeMode/LanguageMode, TrendAnalytics
│   ├── datastore/            # Preferences DataStore (theme, language, skin, font ratio, session cookies)
│   ├── database/             # Room database (reading_history + public_api_cache)
│   ├── network/              # OkHttp + Kotlinx Serialization WanHttpClient, cookie merger, x-request-id trace
│   ├── reader/               # Jsoup ReaderSanitizer AST + 7-gate SSRF DefaultArticleReaderExtractor
│   ├── domain/               # Repository interfaces & validation/history UseCases
│   ├── data/                 # Offline-first SWR repositories & Hilt bindings
│   ├── designsystem/         # 18 semantic pal* attrs, 7 skin overlays (Light/Dark), SkinDecor, SpringBottomNavBar
│   ├── ui/                   # Shared XML cards, BannerCarouselView, SegmentedTabsView, TrendBarsView, adapters
│   └── testing/              # MainDispatcherRule, FakeRepositories, test fixtures
└── feature/
    ├── home/                 # HomeFragment + HomeViewModel
    ├── project/              # ProjectFragment + ProjectViewModel
    ├── official/             # OfficialFragment + OfficialViewModel
    ├── system/               # SystemFragment + TreeDetailActivity
    ├── mine/                 # MineFragment + MineViewModel
    ├── auth/                 # AuthActivity + AuthViewModel
    ├── reader/               # WebDetailActivity + WebDetailViewModel
    └── lab/                  # LabActivity + 9 interactive tools
```

---

## Build & Verification

### Requirements
- **JDK 17** (Temurin 17 recommended)
- **Android SDK 35** (`minSdk = 26`, `targetSdk = 35`)

### Common Gradle Commands
```bash
# Run all JVM unit tests + Robolectric UI smoke tests + MockWebServer protocol smoke tests
./gradlew testDebugUnitTest :core:common:test :core:model:test :core:domain:test

# Run only full-app UI smoke tests (JVM) or compile on-device Espresso smoke test APK
./gradlew :app:testDebugUnitTest :app:assembleDebugAndroidTest

# Run Android Lint checks
./gradlew :app:lintDebug

# Build debug APK (signed with the checked-in shared keystore)
./gradlew :app:assembleDebug
```

### Install & overwrite upgrades (覆盖安装)

`com.playhm.android` is the single, stable applicationId for both `debug` and `release` builds, and
every build (CI or local) is signed with the checked-in `app/keystore/playhm-shared-debug.p12`.
That means any newer build can be installed straight over the previous one — no uninstall needed and
your local watchlist / history / cache stay intact:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Please uninstall the legacy `com.playhm.android.debug` package **once** (`adb uninstall com.playhm.android.debug`)
if you installed it earlier. The shared keystore is for internal distribution only — replace it with your
own private upload key before publishing to an app store.

package com.playhm.android.core.network.smoke

import com.google.common.truth.Truth.assertThat
import com.playhm.android.core.model.StockFlashPage
import com.playhm.android.core.network.client.StockFlashNetworkDataSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StockFlashNetworkDataSourceTest {

    private lateinit var sinaServer: MockWebServer
    private lateinit var eastMoneyServer: MockWebServer
    private lateinit var dataSource: StockFlashNetworkDataSource

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Before
    fun setUp() {
        sinaServer = MockWebServer().apply { start() }
        eastMoneyServer = MockWebServer().apply { start() }

        dataSource = StockFlashNetworkDataSource(
            httpClient = OkHttpClient.Builder().build(),
            json = json,
            ioDispatcher = UnconfinedTestDispatcher(),
            sinaBaseUrl = sinaServer.url("/").toString().trimEnd('/'),
            eastMoneyBaseUrl = eastMoneyServer.url("/").toString().trimEnd('/'),
        )
    }

    @After
    fun tearDown() {
        sinaServer.shutdown()
        eastMoneyServer.shutdown()
    }

    @Test
    fun `fetches 30-item page from Sina 7x24 primary feed and extracts clean title + full content`() = runTest {
        sinaServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "result": {
                        "status": {"code": 0, "msg": "OK"},
                        "data": {
                          "feed": {
                            "list": [
                              {
                                "id": 389001,
                                "rich_text": "【央行开展1000亿元逆回购操作】人民银行今日以固定利率、数量招标方式开展了1000亿元7天期逆回购操作，操作利率1.50%。",
                                "create_time": "2026-12-05 09:25:10",
                                "docurl": "https://finance.sina.com.cn/7x24/389001.shtml",
                                "is_focus": 1,
                                "tag": [{"id": "10", "name": "A股"}, {"id": "1", "name": "宏观"}]
                              }
                            ],
                            "page_info": {"totalPage": 12}
                          }
                        }
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val page = dataSource.fetchFlashPage(page = 1, cursor = "", pageSize = StockFlashPage.PAGE_SIZE)
        val recorded = sinaServer.takeRequest()
        assertThat(recorded.requestUrl?.queryParameter("page_size")).isEqualTo("30")
        assertThat(recorded.requestUrl?.queryParameter("tag_id")).isEqualTo("10")

        assertThat(page.activeSource).isEqualTo(StockFlashNetworkDataSource.SOURCE_SINA)
        assertThat(page.hasMore).isTrue()
        assertThat(page.nextPage).isEqualTo(2)
        assertThat(page.items).hasSize(1)

        val first = page.items.first()
        assertThat(first.title).isEqualTo("央行开展1000亿元逆回购操作")
        assertThat(first.content).contains("人民银行今日以固定利率、数量招标方式开展了1000亿元7天期逆回购操作")
        assertThat(first.important).isTrue()
        assertThat(first.tags).containsExactly("A股", "宏观")
    }

    @Test
    fun `automatically fails over to EastMoney 7x24 feed with pageSize 30 when primary fails`() = runTest {
        sinaServer.enqueue(MockResponse().setResponseCode(502))
        eastMoneyServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    jQuery1830_1764900000({
                      "code": "1",
                      "data": {
                        "fastNewsList": [
                          {
                            "code": "20261205998877",
                            "title": "沪深两市午后放量拉升",
                            "summary": "【沪深两市午后放量拉升】创业板指涨超2%，半导体与算力板块掀起涨停潮。",
                            "showTime": "2026-12-05 13:45:00",
                            "realSort": "1764913500001",
                            "titleColor": 1,
                            "stockList": ["1.688981", "0.300750"]
                          }
                        ]
                      }
                    })
                    """.trimIndent(),
                ),
        )

        val page = dataSource.fetchFlashPage(page = 1, cursor = "", pageSize = 1)
        val emReq = eastMoneyServer.takeRequest()
        assertThat(emReq.requestUrl?.queryParameter("pageSize")).isEqualTo("1")

        assertThat(page.activeSource).isEqualTo(StockFlashNetworkDataSource.SOURCE_EAST_MONEY)
        assertThat(page.nextCursor).isEqualTo("em:1764913500001")
        assertThat(page.hasMore).isTrue()
        assertThat(page.items).hasSize(1)

        val item = page.items.first()
        assertThat(item.title).isEqualTo("沪深两市午后放量拉升")
        assertThat(item.content).isEqualTo("创业板指涨超2%，半导体与算力板块掀起涨停潮。")
        assertThat(item.tags).containsExactly("688981", "300750")
    }
}

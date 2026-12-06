package com.playhm.android.core.network.smoke

import com.google.common.truth.Truth.assertThat
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.network.client.StockMarketNetworkDataSource
import java.nio.charset.Charset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StockMarketNetworkDataSourceTest {

    private lateinit var tencentServer: MockWebServer
    private lateinit var eastMoneyServer: MockWebServer
    private lateinit var dataSource: StockMarketNetworkDataSource

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Before
    fun setUp() {
        tencentServer = MockWebServer().apply { start() }
        eastMoneyServer = MockWebServer().apply { start() }

        val txBase = tencentServer.url("/").toString().trimEnd('/')
        val emBase = eastMoneyServer.url("/").toString().trimEnd('/')

        dataSource = StockMarketNetworkDataSource(
            httpClient = OkHttpClient.Builder().build(),
            json = json,
            ioDispatcher = UnconfinedTestDispatcher(),
            tencentSmartboxBaseUrl = txBase,
            tencentQuoteBaseUrl = txBase,
            tencentIfzqBaseUrls = listOf(txBase),
            eastMoneySearchBaseUrl = emBase,
            eastMoneyPushBaseUrl = emBase,
            eastMoneyHisBaseUrl = emBase,
        )
    }

    @After
    fun tearDown() {
        tencentServer.shutdown()
        eastMoneyServer.shutdown()
    }

    @Test
    fun `searchStocks parses Tencent Smartbox unicode escapes, filters non-A-share, and enriches GB18030 quote`() =
        runTest {
            // 1st call: Tencent smartbox with Moutai (sh600519) + Tencent HK (hk00700 -> filtered out)
            tencentServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""v_hint="sh~600519~\u8d35\u5dde\u8305\u53f0~gzmt~GP-A^hk~00700~\u817e\u8baf~tx~GP";"""),
            )

            // 2nd call: Tencent batch quote in raw GB18030 bytes with 5-level order book & PE/PB/MarketCap
            val gbkQuoteLine = buildTencentQuoteLine(
                symbol = "sh600519",
                name = "贵州茅台",
                code = "600519",
                price = "1528.00",
                prevClose = "1495.00",
                open = "1500.00",
                change = "33.00",
                changePct = "2.21",
                high = "1535.00",
                low = "1492.00",
            )
            val gbkBuffer = Buffer().write(gbkQuoteLine.toByteArray(Charset.forName("GB18030")))
            tencentServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(gbkBuffer),
            )

            val results = dataSource.searchStocks("茅台")
            assertThat(results).hasSize(1)
            val moutai = results.first()
            assertThat(moutai.symbol).isEqualTo("sh600519")
            assertThat(moutai.name).isEqualTo("贵州茅台")
            assertThat(moutai.board).isEqualTo(StockMarketBoard.SH_MAIN)
            assertThat(moutai.price).isWithin(0.01).of(1528.00)
            assertThat(moutai.changePercent).isWithin(0.01).of(2.21)
        }

    @Test
    fun `fetchStockQuote parses full 5-level bid ask order book and falls back to EastMoney when Tencent fails`() =
        runTest {
            // Primary Tencent returns 502 -> automatic failover to EastMoney push2 quote
            tencentServer.enqueue(MockResponse().setResponseCode(502))
            eastMoneyServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "data": {
                            "f57": "300750",
                            "f58": "宁德时代",
                            "f43": 248.60,
                            "f60": 242.00,
                            "f46": 243.50,
                            "f44": 251.20,
                            "f45": 241.80,
                            "f47": 365000,
                            "f48": 9020000000,
                            "f51": 290.40,
                            "f52": 193.60,
                            "f86": 1764918000,
                            "f116": 1095000000000,
                            "f117": 968000000000,
                            "f162": 22.45,
                            "f167": 5.12,
                            "f168": 1.68,
                            "f169": 6.60,
                            "f170": 2.73,
                            "f171": 3.88,
                            "f19": 248.59, "f20": 120,
                            "f17": 248.58, "f18": 95,
                            "f39": 248.61, "f40": 88,
                            "f37": 248.62, "f38": 140
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            val detail = dataSource.fetchStockQuote("sz300750")
            assertThat(detail.name).isEqualTo("宁德时代")
            assertThat(detail.board).isEqualTo(StockMarketBoard.SZ_CHINEXT)
            assertThat(detail.price).isWithin(0.01).of(248.60)
            assertThat(detail.limitUp).isWithin(0.01).of(290.40)
            assertThat(detail.bidLevels.first().price).isWithin(0.01).of(248.59)
            assertThat(detail.askLevels.first().price).isWithin(0.01).of(248.61)
            assertThat(detail.source).isEqualTo(StockMarketNetworkDataSource.SOURCE_EAST_MONEY)
        }

    @Test
    fun `fetchIntradaySeries and fetchKlineSeries parse VWAP minute points and QFQ MA5 MA10 MA20 candles`() =
        runTest {
            tencentServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "code": 0,
                          "data": {
                            "sh600519": {
                              "qt": {
                                "sh600519": ["1", "贵州茅台", "600519", "1528.00", "1500.00"]
                              },
                              "data": [
                                {
                                  "date": "20261205",
                                  "prec": "1500.00",
                                  "data": [
                                    "0930 1505.00 100 15050000.00",
                                    "0931 1515.00 260 39290000.00",
                                    "0932 1528.00 400 60682000.00"
                                  ]
                                }
                              ]
                            }
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            val intraday = dataSource.fetchIntradaySeries("sh600519", days = 1)
            assertThat(intraday.prevClose).isWithin(0.01).of(1500.00)
            assertThat(intraday.points).hasSize(3)
            assertThat(intraday.points[0].time).isEqualTo("09:30")
            assertThat(intraday.points[1].volumeHands).isEqualTo(160L) // 260 - 100 cumulative delta
            assertThat(intraday.points[2].avgPrice).isGreaterThan(1500.0)

            val rowsJson = (1..25).joinToString(",") { d ->
                val dayStr = String.format("2026-11-%02d", d)
                val base = 1480.0 + d
                """["$dayStr","${base - 3}","$base","${base + 8}","${base - 6}","32500"]"""
            }
            tencentServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"code":0,"data":{"sh600519":{"qfqday":[$rowsJson]}}}"""),
            )

            val kline = dataSource.fetchKlineSeries("sh600519", StockChartPeriod.KLINE_DAY, count = 60)
            assertThat(kline.bars).hasSize(25)
            val lastBar = kline.bars.last()
            assertThat(lastBar.ma5).isNotNull()
            assertThat(lastBar.ma10).isNotNull()
            assertThat(lastBar.ma20).isNotNull()
        }

    private fun buildTencentQuoteLine(
        symbol: String,
        name: String,
        code: String,
        price: String,
        prevClose: String,
        open: String,
        change: String,
        changePct: String,
        high: String,
        low: String,
    ): String {
        val slots = MutableList(55) { "0" }
        slots[0] = "1"
        slots[1] = name
        slots[2] = code
        slots[3] = price
        slots[4] = prevClose
        slots[5] = open
        slots[6] = "128000"
        slots[9] = "1527.90"
        slots[10] = "42"
        slots[19] = "1528.10"
        slots[20] = "38"
        slots[30] = "20261205150000"
        slots[31] = change
        slots[32] = changePct
        slots[33] = high
        slots[34] = low
        slots[37] = "195600"
        slots[38] = "1.02"
        slots[39] = "25.4"
        slots[43] = "2.88"
        slots[44] = "19180"
        slots[45] = "19180"
        slots[46] = "7.65"
        slots[47] = "1644.50"
        slots[48] = "1345.50"
        slots[49] = "1.18"
        return """v_$symbol="${slots.joinToString("~")}";"""
    }
}

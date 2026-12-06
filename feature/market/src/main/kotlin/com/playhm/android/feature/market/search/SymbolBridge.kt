package com.playhm.android.feature.market.search

import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockSearchCandidate

/**
 * 两套符号体系之间的桥。
 *
 * 本模块内部一律用东财 `secId`（`1.600519` / `0.000001`）；
 * 而搜索结果、自选股库用的是「腾讯风格」的 `symbol`（`sh600519` / `sz000001`）。
 *
 * 两套都从 main 继承下来，不宜为统一而大改（自选股库已有用户数据，
 * 主键就是 `symbol`），因此集中在这里做转换，避免散落各处的 `substring`。
 */
object SymbolBridge {

    /**
     * `sh600519` → `1.600519`，其余（`sz` / `bj` / `jj`）→ `0.xxxxxx`。
     *
     * 与 `MarketParsers.secIdOf` 的口径保持一致：只有沪市是 `1.` 前缀。
     */
    fun symbolToSecId(symbol: String): String {
        val clean = symbol.trim().lowercase()
        val code = clean.dropWhile { !it.isDigit() }
        if (code.isEmpty()) return clean
        return if (clean.startsWith("sh")) "1.$code" else "0.$code"
    }

    /** `1.600519` → `sh600519`；`0.000001` / `0.399001` 视交易所区分 `sz` / `bj`。 */
    fun secIdToSymbol(secId: String): String {
        val trimmed = secId.trim()
        val market = trimmed.substringBefore('.', missingDelimiterValue = "")
        val code = trimmed.substringAfter('.', missingDelimiterValue = trimmed)
        return when {
            market == "1" -> "sh$code"
            // 北交所代码段：8xxxxx / 4xxxxx / 92xxxx
            market == "0" && (code.startsWith("8") || code.startsWith("4") || code.startsWith("92")) -> "bj$code"
            market == "0" -> "sz$code"
            // 已经是 symbol 形式（`sh600519`）就直接返回
            trimmed.startsWith("sh") || trimmed.startsWith("sz") || trimmed.startsWith("bj") -> trimmed
            else -> "sh$code"
        }
    }

    /**
     * 搜索结果 → `secId`。
     *
     * 搜索结果里 `symbol` 与 `code` 都有，优先用 `symbol` 判断交易所（它带着 `sh`/`sz`/`bj`），
     * 退化成 `code` 时按代码段推断。
     */
    fun candidateToSecId(candidate: StockSearchCandidate): String {
        val bySymbol = symbolToSecId(candidate.symbol)
        if (bySymbol.contains('.')) {
            val digits = bySymbol.substringAfter('.')
            if (digits.length == 6) return bySymbol
        }
        return codeToSecId(candidate.code, candidate.board)
    }

    /** 只有 6 位代码时，按代码段 + 板块推断交易所。 */
    fun codeToSecId(code: String, board: StockMarketBoard = StockMarketBoard.SH_MAIN): String {
        val digits = code.trim().takeWhile { it.isDigit() }.padStart(6, '0').take(6)
        return when {
            digits.startsWith("8") || digits.startsWith("4") || digits.startsWith("92") -> "0.$digits"
            digits.startsWith("6") -> "1.$digits"
            digits.startsWith("0") || digits.startsWith("3") || digits.startsWith("1") || digits.startsWith("2") -> "0.$digits"
            board == StockMarketBoard.SH_MAIN || board == StockMarketBoard.SH_STAR -> "1.$digits"
            else -> "0.$digits"
        }
    }

    /**
     * `secId` → 板块枚举（用于写入自选股记录）。
     *
     * 板块划分依据代码段，与 `StockMarketBoard` 的定义保持一致：
     * - `688/689` → 科创板
     * - `300/301` → 创业板
     * - `8x / 4x / 92x` → 北交所
     * - 指数段（`000001` 沪指 / `399xxx` 深指）→ `INDEX`
     */
    fun boardOf(secId: String): StockMarketBoard {
        val code = secId.substringAfter('.')
        return when {
            secId.startsWith("90.") || code.startsWith("BK") -> StockMarketBoard.INDEX
            code.startsWith("688") || code.startsWith("689") -> StockMarketBoard.SH_STAR
            code.startsWith("300") || code.startsWith("301") -> StockMarketBoard.SZ_CHINEXT
            code.startsWith("8") || code.startsWith("4") || code.startsWith("92") -> StockMarketBoard.BJ
            code.startsWith("39") -> StockMarketBoard.INDEX
            code.startsWith("6") -> StockMarketBoard.SH_MAIN
            else -> StockMarketBoard.SZ_MAIN
        }
    }
}

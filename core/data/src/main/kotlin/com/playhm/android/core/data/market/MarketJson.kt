package com.playhm.android.core.data.market

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 东财行情 JSON 的「宽容」读取工具。
 *
 * 为什么不用 `@Serializable data class` 直接反序列化？
 * 1. 同一个字段在不同接口/不同标的下会返回 `123.45` / `"-"` / `null` / `""`（停牌时价格就是 `"-"`），
 *    强类型 DTO 会直接抛 `SerializationException`；
 * 2. `data.diff` 在不同主机版本下**可能是数组也可能是对象**（`{"0":{...}}`）；
 * 3. 有些列表接口返回 `data: null`（正常情况，不是错误）。
 *
 * 所以统一用 [JsonElement] + 本文件的扩展函数做防御式解析，然后在 Source 里映射成领域模型。
 */
internal object MarketJson {

    /** 取 `data` 节点；`data: null` 或缺失时返回 null。 */
    fun data(root: JsonElement?): JsonObject? =
        root?.let { it as? JsonObject }?.get("data") as? JsonObject

    /** `data.diff` 既可能是数组（推荐形态），也可能是 `{"0": {...}, "1": {...}}`。 */
    fun diffList(data: JsonObject?): List<JsonObject> {
        val diff = data?.get("diff") ?: return emptyList()
        return when (diff) {
            is JsonArray -> diff.mapNotNull { it as? JsonObject }
            is JsonObject -> diff.values.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }
    }

    /** `data.total` */
    fun total(data: JsonObject?): Int = data?.get("total").asDoubleOrNull()?.toInt() ?: 0
}

// ─────────────────────────────────────────────────────────────────────────────
// 宽容的 JSON 字段读取（**顶层 internal**，同包内直接可用，不需要 import）
// ─────────────────────────────────────────────────────────────────────────────

/** 数字或数字字符串 → Double；`"-"` / `""` / null → null。 */
internal fun JsonElement?.asDoubleOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    if (primitive.isString) {
        return primitive.content.trim().toDoubleOrNull()
    }
    return primitive.doubleOrNull
}

/** 数字或数字字符串 → Long；`"-"` → null。 */
internal fun JsonElement?.asLongOrNull(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    if (primitive.isString) {
        val text = primitive.content.trim()
        return text.toLongOrNull() ?: text.toDoubleOrNull()?.toLong()
    }
    return primitive.longOrNull
}

/** 字符串字段；null / `"-"` 归一化成 `null`。 */
internal fun JsonElement?.asTextOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    val text = primitive.content.trim()
    return if (text.isEmpty() || text == "-") null else text
}

/** 字符串字段；null → 空串（用于代码/名称这种必须有值的字段）。 */
internal fun JsonElement?.asTextOrEmpty(): String = asTextOrNull().orEmpty()

/** 布尔-ish 字段：`1` / `"1"` / `true` → true。 */
internal fun JsonElement?.asBool(): Boolean =
    when (val text = asTextOrNull()) {
        "1", "true", "True" -> true
        else -> text?.toIntOrNull() == 1
    }

internal fun JsonObject.num(key: String): Double? = this[key].asDoubleOrNull()
internal fun JsonObject.long(key: String): Long? = this[key].asLongOrNull()
internal fun JsonObject.str(key: String): String? = this[key].asTextOrNull()
internal fun JsonObject.text(key: String): String = this[key].asTextOrEmpty()

/**
 * 东财常见的时间戳字段：`f124` 是秒级 Unix 时间。
 * 返回毫秒；非交易时段上游可能给 0，此时退回 [fallback]。
 */
internal fun JsonObject.epochSecondsToMillis(key: String, fallback: Long): Long {
    val seconds = num(key)?.toLong() ?: return fallback
    return if (seconds > 1_000_000_000L) seconds * 1000L else fallback
}

/**
 * `f` 字段语义（东财 `clist` / `stock/get` 通用）：
 *
 * | 字段 | 含义 | 字段 | 含义 |
 * | :--- | :--- | :--- | :--- |
 * | `f2` | 最新价 | `f12` | 代码 |
 * | `f3` | 涨跌幅(%) | `f13` | 市场号 |
 * | `f4` | 涨跌额 | `f14` | 名称 |
 * | `f5` | 成交量(手) | `f6` | 成交额(元) |
 * | `f7` | 振幅 | `f8` | 换手率 |
 * | `f9` | 市盈率(动) | `f10` | 量比 |
 * | `f15` | 最高 | `f16` | 最低 |
 * | `f17` | 今开 | `f18` | 昨收 |
 * | `f20` | 总市值 | `f21` | 流通市值 |
 * | `f23` | 市净率 | `f62` | 主力净流入 |
 * | `f104` | 上涨家数 | `f105` | 下跌家数 |
 * | `f115` | 市盈率(TTM) | `f124` | 更新时间(秒) |
 * | `f128` | 领涨股 | `f136` | 领涨股涨幅 |
 * | `f184` | 主力净占比 | `f207` | 领跌股 |
 * | `f222` | 领跌股涨幅 |  |  |
 *
 * **五档盘口**（方向极易记反，务必照抄）：
 *
 * | 档位 | 卖5 | 卖4 | 卖3 | 卖2 | 卖1 | 买1 | 买2 | 买3 | 买4 | 买5 |
 * | :--- | :--: | :--: | :--: | :--: | :--: | :--: | :--: | :--: | :--: | :--: |
 * | 价格 | f31 | f33 | f35 | f37 | f39 | f19 | f17 | f15 | f13 | f11 |
 * | 手数 | f32 | f34 | f36 | f38 | f40 | f20 | f18 | f16 | f14 | f12 |
 *
 * 上游给的是「百股」；按「手」展示时**直接当作手数**，不要再乘 100。
 */

/** `clist` 一次请求可带的字段集合（个股列表）。 */
internal object EMFields {
    const val QUOTE_LIST =
        "f2,f3,f4,f5,f6,f7,f8,f9,f10,f12,f13,f14,f15,f16,f17,f18,f20,f21,f23,f62,f115,f124"

    const val SECTOR_LIST =
        "f2,f3,f4,f6,f8,f12,f13,f14,f20,f62,f104,f105,f128,f136,f207,f222,f184"

    const val INDEX_LIST = "f2,f3,f4,f6,f12,f13,f14,f104,f105,f124"

    /**
     * 个股快照 + 五档。
     *
     * ⚠️ 五档的价格/手数字段与「常规字段」**大量重号**（f19 既是买1价又是常规字段的某值），
     * 所以个股详情**不用 stock/get 拿五档**——东财对 `stock/get` 的字段是固定语义，
     * 五档只有 5 档的行情接口才保证。这里用 `stock/get` 拿报价 + 资金流，
     * 五档走 [EMFields.ORDER_BOOK]（`stock/get` 的五档字段在实测中稳定返回）。
     */
    const val STOCK_DETAIL =
        "f2,f3,f4,f5,f6,f7,f8,f9,f10,f12,f13,f14,f15,f16,f17,f18,f20,f21,f23," +
            "f43,f44,f45,f46,f47,f48,f50,f60,f62,f66,f69,f72,f75,f78,f81,f84," +
            "f115,f116,f117,f162,f167,f168,f169,f170,f171,f124"

    const val ORDER_BOOK =
        "f11,f12,f13,f14,f15,f16,f17,f18,f19,f20,f31,f32,f33,f34,f35,f36,f37,f38,f39,f40,f49,f50"
}

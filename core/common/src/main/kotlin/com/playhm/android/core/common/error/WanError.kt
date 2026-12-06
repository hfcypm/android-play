package com.playhm.android.core.common.error

/**
 * Unified error taxonomy across all layers (1:1 parity with `next-play-hm/src/lib/wan/error.ts`).
 *
 * Every network/repository/domain failure is normalized to [WanError] so UI layers only handle
 * a single structured error type.
 */
enum class WanErrorKind(val wireName: String) {
    /** Network unreachable / DNS / connection reset */
    NETWORK("network"),

    /** Socket or total budget timeout */
    TIMEOUT("timeout"),

    /** Upstream HTTP 5xx or oversized body */
    SERVER("server"),

    /** Upstream HTTP 4xx or client policy rejection */
    CLIENT("client"),

    /** WanAndroid business error (`errorCode != 0`, e.g. `-1001` not logged in) */
    BUSINESS("business"),

    /** Malformed JSON or DTO schema violation */
    PARSE("parse"),
    ;

    companion object {
        fun fromWireName(value: String?): WanErrorKind =
            entries.firstOrNull { it.wireName == value } ?: NETWORK
    }
}

class WanError(
    val kind: WanErrorKind,
    val code: Int = -1,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /**
     * Only idempotent transport errors (`NETWORK` / `TIMEOUT`) are eligible for retry.
     */
    val isRetryable: Boolean
        get() = kind == WanErrorKind.NETWORK || kind == WanErrorKind.TIMEOUT

    /**
     * WanAndroid convention: `-1001` indicates unauthenticated or expired session.
     */
    val isNotLoggedIn: Boolean
        get() = kind == WanErrorKind.BUSINESS && code == WAN_ERROR_NOT_LOGIN

    /**
     * Matches HarmonyOS `HttpError.toString` and `next-play-hm` `WanError.toString`.
     */
    override fun toString(): String = when (kind) {
        WanErrorKind.BUSINESS -> message
        else -> "${kind.wireName}($code): $message"
    }

    companion object {
        const val WAN_ERROR_SUCCESS = 0
        const val WAN_ERROR_NOT_LOGIN = -1001

        fun fromStatus(status: Int): WanError {
            val kind = if (status >= 500) WanErrorKind.SERVER else WanErrorKind.CLIENT
            return WanError(kind = kind, code = status, message = "HTTP $status")
        }

        fun parse(message: String, cause: Throwable? = null): WanError =
            WanError(kind = WanErrorKind.PARSE, code = -1, message = message, cause = cause)

        fun business(code: Int, message: String): WanError =
            WanError(kind = WanErrorKind.BUSINESS, code = code, message = message)

        fun timeout(message: String = "请求超时", cause: Throwable? = null): WanError =
            WanError(kind = WanErrorKind.TIMEOUT, code = -1, message = message, cause = cause)

        fun network(message: String, cause: Throwable? = null): WanError =
            WanError(kind = WanErrorKind.NETWORK, code = -1, message = message, cause = cause)

        fun fromThrowable(throwable: Throwable): WanError = when (throwable) {
            is WanError -> throwable
            is java.net.SocketTimeoutException,
            is java.io.InterruptedIOException,
            -> timeout(throwable.message ?: "请求超时", throwable)
            is java.io.IOException -> network(throwable.message ?: "网络连接失败", throwable)
            else -> network(throwable.message ?: throwable.toString(), throwable)
        }
    }
}

fun Throwable?.isNotLoggedInError(): Boolean = (this as? WanError)?.isNotLoggedIn == true

package com.playhm.android.core.network.cookie

/**
 * Cookie jar merger & session resolution
 * (1:1 parity with `next-play-hm/src/lib/wan/cookies.ts` and `src/lib/api/session.ts`).
 *
 * Rules:
 * 1. Existing jar is split on `;`, with first `=` separating name and value into a LinkedHashMap.
 * 2. Each `Set-Cookie` header uses only the first segment before `;` (`name=value`).
 * 3. Empty value (`""` or `'""'`) deletes the cookie from the jar (WanAndroid logout semantics).
 * 4. Returns `null` when the jar becomes empty so callers clear stored auth state.
 */
object WanCookieMerger {

    fun parseCookieJar(jar: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        for (part in jar.split(';')) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            val name = trimmed.substring(0, eq).trim()
            val value = trimmed.substring(eq + 1).trim()
            if (name.isNotEmpty()) {
                map[name] = value
            }
        }
        return map
    }

    fun serializeCookieJar(jar: Map<String, String>): String? {
        if (jar.isEmpty()) return null
        return jar.entries.joinToString("; ") { (name, value) -> "$name=$value" }
    }

    fun mergeCookies(current: String?, setCookieValues: List<String>): String? {
        val jar = if (!current.isNullOrBlank()) {
            parseCookieJar(current)
        } else {
            LinkedHashMap()
        }

        for (setCookie in setCookieValues) {
            val firstSegment = setCookie.substringBefore(';').trim()
            val eq = firstSegment.indexOf('=')
            if (eq <= 0) continue
            val name = firstSegment.substring(0, eq).trim()
            val value = firstSegment.substring(eq + 1).trim()
            if (value.isEmpty() || value == "\"\"") {
                jar.remove(name)
            } else {
                jar[name] = value
            }
        }

        return serializeCookieJar(jar)
    }

    sealed interface SessionUpdate {
        data object NoChange : SessionUpdate
        data class Write(val cookieJar: String) : SessionUpdate
        data object Clear : SessionUpdate
    }

    fun resolveSessionUpdate(current: String?, setCookies: List<String>): SessionUpdate {
        if (setCookies.isEmpty()) return SessionUpdate.NoChange
        val merged = mergeCookies(current, setCookies)
        return when {
            merged == current -> SessionUpdate.NoChange
            merged == null -> SessionUpdate.Clear
            else -> SessionUpdate.Write(merged)
        }
    }
}

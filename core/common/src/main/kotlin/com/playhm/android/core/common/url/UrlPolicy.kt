package com.playhm.android.core.common.url

import java.net.InetAddress
import java.net.URI

/**
 * External URL validation & SSRF protection policy
 * (1:1 parity with `next-play-hm/src/lib/reader/url-policy.ts` and `lib/wan/open-article.ts`).
 *
 * Enforces:
 * 1. Only `http` and `https` protocols, max length 2048
 * 2. Disallows embedded user credentials (`user:pass@host`)
 * 3. Blocks loopback, private, link-local, CGNAT, multicast, cloud metadata, and internal domains
 * 4. Host allowlist matching for server/reader HTML fetching
 * 5. DNS resolution re-verification to block DNS rebinding to private networks
 */
object UrlPolicy {
    const val MAX_URL_LENGTH = 2048

    val DEFAULT_READER_ALLOWED_HOSTS: List<String> = listOf(
        // WanAndroid
        "wanandroid.com",
        // Domestic tech communities
        "weixin.qq.com",
        "jianshu.com",
        "csdn.net",
        "zhihu.com",
        "juejin.cn",
        "juejin.im",
        "cnblogs.com",
        "segmentfault.com",
        "51cto.com",
        "imooc.com",
        "jb51.net",
        "oschina.net",
        "infoq.cn",
        "ithome.com",
        "sspai.com",
        "36kr.com",
        "qq.com",
        "163.com",
        "sina.com.cn",
        "sohu.com",
        "baidu.com",
        "aliyun.com",
        "tencent.com",
        "huawei.com",
        "xiaomi.com",
        "oppo.com",
        "vivo.com.cn",
        "meizu.com",
        "hencoder.com",
        "gityuan.com",
        "v2ex.com",
        "coolshell.cn",
        "ruanyifeng.com",
        "zhangxinxu.com",
        "yuque.com",
        // Android & official docs
        "android.com",
        "googleblog.com",
        "google.cn",
        "google.dev",
        "google.com",
        "kotlinlang.org",
        "jetbrains.com",
        "github.com",
        "github.io",
        "gitlab.com",
        "gitee.com",
        "apache.org",
        "microsoft.com",
        "mozilla.org",
        "web.dev",
        "react.dev",
        "nextjs.org",
        "nodejs.org",
        "nodejs.cn",
        "reactnative.cn",
        "flutter.cn",
        "dart.cn",
        "go.dev",
        "rust-lang.org",
        "python.org",
        // Global tech media & blogs
        "medium.com",
        "dev.to",
        "hackernoon.com",
        "substack.com",
        "hashnode.com",
        "stackoverflow.com",
        "freecodecamp.org",
        "smashingmagazine.com",
        "css-tricks.com",
        "overreacted.io",
        "proandroiddev.com",
        "androidauthority.com",
        "xda-developers.com",
        "9to5google.com",
        "infoq.com",
        "dzone.com",
        "baeldung.com",
        "towardsdatascience.com",
        "aws.amazon.com",
        "cloud.google.com",
        "azure.microsoft.com",
        "cloudflare.com",
        "vercel.com",
        "netlify.com",
        "techcrunch.com",
        "arstechnica.com",
        "theverge.com",
        "wired.com",
    )

    private val BLOCKED_HOSTS = setOf("localhost", "metadata", "instance-data", "broadcasthost")

    private val BLOCKED_HOST_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".localdomain",
        ".internal",
        ".intranet",
        ".corp",
        ".private",
        ".lan",
        ".home.arpa",
    )

    private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val MAPPED_IPV4_REGEX = Regex("""(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})$""")

    fun isIpv4(host: String): Boolean {
        val match = IPV4_REGEX.matchEntire(host) ?: return false
        return match.groupValues.drop(1).all { (it.toIntOrNull() ?: 999) <= 255 }
    }

    fun isIpv6(host: String): Boolean = host.contains(':')

    fun isPrivateIpv4(ip: String): Boolean {
        val match = IPV4_REGEX.matchEntire(ip) ?: return true
        val octets = match.groupValues.drop(1).map { it.toIntOrNull() ?: return true }
        if (octets.any { it > 255 }) return true
        val (a, b, c, _) = octets
        if (a == 0 || a == 10 || a == 127) return true
        if (a == 169 && b == 254) return true
        if (a == 172 && b in 16..31) return true
        if (a == 192 && b == 168) return true
        if (a == 192 && b == 0 && c == 0) return true
        if (a == 192 && b == 0 && c == 2) return true
        if (a == 198 && (b == 18 || b == 19)) return true
        if (a == 198 && b == 51 && c == 100) return true
        if (a == 203 && b == 0 && c == 113) return true
        if (a == 100 && b in 64..127) return true
        if (a >= 224) return true
        return false
    }

    fun isPrivateIpv6(ip: String): Boolean {
        val host = ip.lowercase()
            .removePrefix("[")
            .removeSuffix("]")
            .substringBefore('%')
        if (host == "::1" || host == "::" || host == "0:0:0:0:0:0:0:1" || host == "0:0:0:0:0:0:0:0") {
            return true
        }
        val mapped = MAPPED_IPV4_REGEX.find(host)
        if (mapped != null) {
            return isPrivateIpv4(mapped.groupValues[1])
        }
        val first = host.substringBefore(':')
        if (first.startsWith("fc") || first.startsWith("fd")) return true
        if (Regex("""^fe[89ab]""").containsMatchIn(first)) return true
        if (first == "ff" || first.startsWith("ff")) return true
        if (host.startsWith("2001:db8:") || host.startsWith("2001:0db8:")) return true
        if (host.startsWith("64:ff9b:")) return true
        return false
    }

    fun isPrivateAddress(ip: String): Boolean =
        if (isIpv6(ip)) isPrivateIpv6(ip) else isPrivateIpv4(ip)

    fun isPrivateInetAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        return isPrivateAddress(address.hostAddress ?: return true)
    }

    fun isBlockedHostname(hostname: String): Boolean {
        val host = hostname.lowercase()
            .removePrefix("[")
            .removeSuffix("]")
            .trimEnd('.')
        if (host.isEmpty()) return true
        if (host in BLOCKED_HOSTS) return true
        if (BLOCKED_HOST_SUFFIXES.any { host.endsWith(it) }) return true
        if (isIpv4(host) || isIpv6(host)) {
            return isPrivateAddress(host)
        }
        return false
    }

    /**
     * Validates and normalizes an external article/web URL.
     * Returns null if invalid, non-http(s), contains credentials, or targets a blocked host.
     */
    fun parseExternalUrl(raw: String): URI? {
        if (raw.isEmpty() || raw.length > MAX_URL_LENGTH) return null
        val uri = try {
            URI(raw.trim())
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (!uri.rawUserInfo.isNullOrEmpty()) return null
        val host = uri.host ?: return null
        if (isBlockedHostname(host)) return null
        return uri
    }

    /**
     * Normalizes user-entered http(s) link (e.g. Add Share dialog & local history).
     * Note: matches `normalizeHttpLink` / `normalizeHistoryLink` in `next-play-hm`.
     */
    fun normalizeHttpLink(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return null
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return null
            if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
                uri.toASCIIString()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun linkHostname(link: String): String = try {
        URI(link.trim()).host?.removePrefix("[")?.removeSuffix("]").orEmpty()
    } catch (_: Exception) {
        ""
    }

    fun parseHostAllowlist(csv: String): List<String> =
        csv.split(',')
            .map { it.trim().lowercase().trimStart('.').trimEnd('.') }
            .filter { it.isNotEmpty() }

    fun isReaderHostAllowed(hostname: String, allowlist: List<String> = DEFAULT_READER_ALLOWED_HOSTS): Boolean {
        val host = hostname.lowercase().trimEnd('.')
        return allowlist.any { entry -> host == entry || host.endsWith(".$entry") }
    }
}

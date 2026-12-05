package com.playhm.android.core.common.url

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class UrlPolicyTest {

    @Test
    fun `parseExternalUrl allows http and https and rejects dangerous schemes`() {
        assertNotNull(UrlPolicy.parseExternalUrl("https://www.wanandroid.com/blog/show/2"))
        assertNotNull(UrlPolicy.parseExternalUrl("http://juejin.cn/post/123"))

        assertNull(UrlPolicy.parseExternalUrl(""))
        assertNull(UrlPolicy.parseExternalUrl("javascript:alert(1)"))
        assertNull(UrlPolicy.parseExternalUrl("file:///etc/passwd"))
        assertNull(UrlPolicy.parseExternalUrl("data:text/html,<h1>x</h1>"))
        assertNull(UrlPolicy.parseExternalUrl("https://user:pass@wanandroid.com/"))
    }

    @Test
    fun `isReaderHostAllowed matches exact domain and subdomains only`() {
        assertTrue(UrlPolicy.isReaderHostAllowed("wanandroid.com"))
        assertTrue(UrlPolicy.isReaderHostAllowed("www.wanandroid.com"))
        assertTrue(UrlPolicy.isReaderHostAllowed("mp.weixin.qq.com"))
        assertTrue(UrlPolicy.isReaderHostAllowed("blog.csdn.net"))

        assertFalse(UrlPolicy.isReaderHostAllowed("evil-wanandroid.com"))
        assertFalse(UrlPolicy.isReaderHostAllowed("localhost"))
        assertFalse(UrlPolicy.isReaderHostAllowed("127.0.0.1"))
    }

    @Test
    fun `isPrivateInetAddress blocks loopback private linkLocal CGNAT and IPv6 ULA`() {
        fun ip(literal: String): InetAddress = InetAddress.getByName(literal)

        assertTrue(UrlPolicy.isPrivateInetAddress(ip("127.0.0.1")))
        assertTrue(UrlPolicy.isPrivateInetAddress(ip("10.0.0.8")))
        assertTrue(UrlPolicy.isPrivateInetAddress(ip("172.16.5.4")))
        assertTrue(UrlPolicy.isPrivateInetAddress(ip("192.168.1.1")))
        assertTrue(UrlPolicy.isPrivateInetAddress(ip("169.254.169.254")))
        assertTrue(UrlPolicy.isPrivateInetAddress(ip("100.64.0.1")))
        assertTrue(UrlPolicy.isPrivateInetAddress(ip("::1")))
        assertTrue(UrlPolicy.isPrivateInetAddress(ip("fc00::1")))

        assertFalse(UrlPolicy.isPrivateInetAddress(ip("8.8.8.8")))
        assertFalse(UrlPolicy.isPrivateInetAddress(ip("1.1.1.1")))
    }

    @Test
    fun `linkHostname returns normalized host`() {
        assertEquals("www.wanandroid.com", UrlPolicy.linkHostname("https://www.wanandroid.com/index"))
    }
}

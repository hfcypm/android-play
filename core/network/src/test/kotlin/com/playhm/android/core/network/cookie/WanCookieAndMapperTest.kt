package com.playhm.android.core.network.cookie

import com.playhm.android.core.network.mapper.WanHtmlTextCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WanCookieAndMapperTest {

    @Test
    fun `mergeCookies preserves existing pairs updates overrides and deletes empty values`() {
        val initial = WanCookieMerger.mergeCookies(
            current = null,
            setCookieValues = listOf(
                "loginUserName=playhm; Path=/; HttpOnly",
                "token_pass=secret123; Path=/; Secure",
            ),
        )
        assertNotNull(initial)
        assertTrue(initial!!.contains("loginUserName=playhm"))
        assertTrue(initial.contains("token_pass=secret123"))

        // Partial Set-Cookie update preserves loginUserName while updating token_pass
        val updated = WanCookieMerger.mergeCookies(
            current = initial,
            setCookieValues = listOf("token_pass=rotated456; Path=/"),
        )
        assertNotNull(updated)
        assertTrue(updated!!.contains("loginUserName=playhm"))
        assertTrue(updated.contains("token_pass=rotated456"))

        // Deletion via empty value removes token_pass
        val afterDelete = WanCookieMerger.mergeCookies(
            current = updated,
            setCookieValues = listOf("token_pass=; Path=/"),
        )
        assertEquals("loginUserName=playhm", afterDelete)

        // Deleting final cookie returns null and triggers SessionUpdate.Clear
        val finalUpdate = WanCookieMerger.resolveSessionUpdate(
            current = afterDelete,
            setCookies = listOf("loginUserName=\"\"; Path=/"),
        )
        assertEquals(WanCookieMerger.SessionUpdate.Clear, finalUpdate)
        assertNull(WanCookieMerger.mergeCookies(afterDelete, listOf("loginUserName=; Path=/")))
    }

    @Test
    fun `WanHtmlTextCleaner strips highlight tags and decodes entities`() {
        val raw = "<em class='highlight'>Kotlin</em> &amp; Android &mdash; 实战&#33;"
        assertEquals("Kotlin & Android — 实战!", WanHtmlTextCleaner.clean(raw))
    }
}

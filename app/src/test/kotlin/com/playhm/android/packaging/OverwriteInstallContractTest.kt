package com.playhm.android.packaging

import com.google.common.truth.Truth.assertThat
import com.playhm.android.BuildConfig
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * 覆盖安装（覆盖升级）契约测试。
 *
 * 这两类问题会直接导致“新包安装不上”（`INSTALL_FAILED_UPDATE_INCOMPATIBLE` /
 * `INSTALL_FAILED_VERSION_DOWNGRADE` / 同机出现两个克隆应用），本测试把它们钉死：
 *
 * 1. **包名必须稳定且唯一**：Debug 与 Release 都使用 `com.playhm.android`，不允许再出现
 *    `.debug` 之类的 `applicationIdSuffix`（否则 debug / release 会变成两个互不覆盖的独立应用）。
 * 2. **签名必须来自仓库内固定的共享 keystore**：CI 每次运行使用的
 *    `~/.android/debug.keystore` 都是重新随机生成的，用它签名会导致“每次 CI 包的证书都不同”，
 *    覆盖安装必然失败。仓库内 `app/keystore/playhm-shared-debug.p12` 保证所有构建签名指纹一致。
 * 3. **versionCode 必须单调递增**：低版本号安装包无法覆盖高版本号，会被系统判定为降级。
 */
class OverwriteInstallContractTest {

    @Test
    fun `applicationId stays stable and never carries a debug suffix`() {
        assertThat(BuildConfig.APPLICATION_ID).isEqualTo("com.playhm.android")
        assertThat(BuildConfig.APPLICATION_ID.endsWith(".debug")).isFalse()
    }

    @Test
    fun `versionCode is monotonically releasable`() {
        // 1.0.0 的首包是 versionCode 1；任何后续改动都必须抬升 versionCode 才能被识别为升级。
        assertThat(BuildConfig.VERSION_CODE).isAtLeast(2)
    }

    @Test
    fun `checked-in shared keystore is present and holds the signing alias`() {
        val keystoreFile = resolveSharedKeystore()
        assertThat(keystoreFile.exists()).isTrue()

        val keyStore = KeyStore.getInstance("PKCS12").apply {
            keystoreFile.inputStream().use { load(it, "android".toCharArray()) }
        }
        assertThat(keyStore.containsAlias(SHARED_ALIAS)).isTrue()

        val certificate = keyStore.getCertificate(SHARED_ALIAS)
        assertThat(certificate).isNotNull()
        val x509 = certificate as X509Certificate
        // 证书有效期必须足够长，避免未来的构建因为证书过期而签名失败或换证书。
        assertThat(x509.notAfter.time)
            .isGreaterThan(System.currentTimeMillis() + TEN_YEARS_MILLIS)
    }

    private fun resolveSharedKeystore(): File {
        // Gradle 单元测试工作目录是模块目录（app/）；同时兼容从仓库根目录执行的环境。
        val candidates = listOf(
            File("keystore/$SHARED_KEYSTORE_NAME"),
            File("app/keystore/$SHARED_KEYSTORE_NAME"),
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    private companion object {
        const val SHARED_KEYSTORE_NAME = "playhm-shared-debug.p12"
        const val SHARED_ALIAS = "androiddebugkey"
        const val TEN_YEARS_MILLIS = 10L * 365 * 24 * 60 * 60 * 1000
    }
}

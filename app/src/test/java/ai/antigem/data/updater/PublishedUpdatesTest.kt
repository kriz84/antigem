package ai.antigem.data.updater

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class PublishedUpdatesTest {
    private val feedUrl = "https://raw.githubusercontent.com/antigem/antigem/main/published.json"
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val requests = mutableListOf<String>()

    private fun entry(code: Int, name: String): String {
        val files = listOf("", "-chroot", "-x86_64").joinToString(",") {
            """"AntiGem-v$name$it.apk":{"size":3,"sha256":"$digest"}"""
        }
        return """{"version_code":$code,"version_name":"$name","changelog":["Notes for $name"],
            "published_at":"2026-12-24T11:51:02Z","assets":{$files}}"""
    }

    private val feed = entry(10, "1.0.0").dropLast(1) + """,
        "min_supported_version_code":5,"is_critical":false,
        "beta":${entry(11, "1.1.0-beta.1")},"alpha":${entry(12, "2.0.0-alpha.1")}}"""

    // No HTTP request can leave this interceptor. In particular an APK probe must fail this test.
    private fun updater(
        content: String = feed, installed: Int = 9, alpha: Boolean = false, beta: Boolean = false,
        status: Int = 200, sameTag: String? = null, installedBeta: Boolean = false
    ): PublishedUpdates {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            val url = request.url.toString()
            requests += url
            val (code, body) = when (url) {
                feedUrl -> status to content
                "https://api.github.com/repos/antigem/antigem/releases/tags/v0.9.0" ->
                    200 to checkNotNull(sameTag) { "Unexpected same-tag request" }
                else -> error("Unexpected URL: $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(body.toResponseBody()).build()
        }.build()
        return PublishedUpdates(client, installed, if (installedBeta) "0.9.0-beta.1" else "0.9.0",
            alpha = alpha, installedBeta = installedBeta, includeBeta = beta)
    }

    @Test fun oneManifestRequestPerCheckAndCorrectAssetForEachVariant() {
        for (suffix in listOf("", "-chroot", "-x86_64")) {
            val result = updater().checkForUpdates(suffix)!!
            assertEquals(10, result.versionCode)
            assertFalse(result.isCritical)
            assertEquals(listOf("Notes for 1.0.0"), result.changelog)
            assertEquals("https://github.com/antigem/antigem/releases/download/v1.0.0/AntiGem-v1.0.0$suffix.apk", result.apk.url)
            assertEquals(3L, result.apk.size)
            assertEquals(digest, result.apk.sha256)
        }
        assertEquals(List(3) { feedUrl }, requests)
    }

    @Test fun betaPrefersHigherCodeAndInheritsStableCriticalPolicy() {
        assertEquals(11, updater(beta = true).checkForUpdates("")!!.versionCode)
        assertTrue(updater(installed = 4, beta = true).checkForUpdates("")!!.isCritical)
        assertTrue(updater(feed.replace("false", "true"), beta = true).checkForUpdates("")!!.isCritical)
        assertFalse(updater(installed = 5, beta = true).checkForUpdates("")!!.isCritical)
        val stableWins = feed.replace("\"version_code\":10", "\"version_code\":15")
        assertEquals(15, updater(stableWins, beta = true).checkForUpdates("")!!.versionCode)
        assertEquals(10, updater(entry(10, "1.0.0"), beta = true).checkForUpdates("")!!.versionCode)
    }

    @Test fun installedBetaRequiresBothLaterBetasAndTheNextStableRelease() {
        val preview = updater(installedBeta = true).checkForUpdates("")!!
        assertEquals(11, preview.versionCode)
        assertTrue(preview.isRequired)
        assertFalse(preview.isCritical)
        val stable = updater(entry(15, "1.1.0"), installedBeta = true).checkForUpdates("")!!
        assertEquals(15, stable.versionCode)
        assertTrue(stable.isRequired)
        assertNull(updater(installed = 11, installedBeta = true).checkForUpdates(""))
    }

    @Test fun stableBetaOptInDoesNotMakeOrdinaryUpdatesMandatory() {
        assertFalse(updater().checkForUpdates("")!!.isRequired)
        assertFalse(updater(beta = true).checkForUpdates("")!!.isRequired)
        assertTrue(updater(installed = 4, beta = true).checkForUpdates("")!!.isRequired)
        assertTrue(updater(feed.replace("false", "true")).checkForUpdates("")!!.isRequired)
    }

    @Test fun alphaIsIsolatedAndEqualOrOlderBuildsDoNotPrompt() {
        val alpha = updater(installed = 4, alpha = true, beta = true).checkForUpdates("")!!
        assertEquals(12, alpha.versionCode)
        assertFalse(alpha.isCritical)
        assertFalse(alpha.isRequired)
        assertNull(updater(entry(10, "1.0.0"), alpha = true).checkForUpdates(""))
        assertNull(updater(installed = 10).checkForUpdates(""))
        assertNull(updater(installed = 11, beta = true).checkForUpdates(""))
        assertNull(updater(installed = 14, alpha = true).checkForUpdates(""))
        assertEquals(List(5) { feedUrl }, requests)
    }

    @Test fun missingOrInvalidMetadataCannotTriggerAnApkProbeOrOffer() {
        assertThrows(ReleaseHttpError::class.java) { updater(status = 404).checkForUpdates("") }
        assertThrows(IllegalArgumentException::class.java) { updater("{}").checkForUpdates("") }
        assertThrows(IOException::class.java) {
            updater(feed.replace("1.0.0-chroot.apk", "1.0.0-other.apk")).checkForUpdates("-chroot")
        }
        assertThrows(IllegalArgumentException::class.java) { updater(feed.replace(digest, "bad")).checkForUpdates("") }
        assertThrows(IllegalArgumentException::class.java) { updater(feed.replace("1.0.0", "../1.0.0")).checkForUpdates("") }
        assertEquals(List(5) { feedUrl }, requests)
    }

    @Test fun chrootAllowsSameVersionAndFallsBackOnlyToInstalledTagMetadata() {
        val chroot = updater(installed = 10).findChrootBuild()
        assertTrue(chroot.url.endsWith("/AntiGem-v1.0.0-chroot.apk"))
        assertEquals(listOf(feedUrl), requests)
        val metadata = """{"draft":false,"tag_name":"v0.9.0","assets":[
            {"name":"AntiGem-v0.9.0-chroot.apk","size":3,"state":"uploaded","digest":"sha256:$digest"}]}"""
        val fallback = updater(status = 503, sameTag = metadata).findChrootBuild()
        assertTrue(fallback.url.endsWith("/AntiGem-v0.9.0-chroot.apk"))
        assertEquals(3, requests.size)
        assertThrows(IOException::class.java) {
            updater(status = 503, sameTag = metadata.replace("false", "true")).findChrootBuild()
        }
    }

    @Test fun actualPublishedFeedCanBeReadForAllPlatforms() {
        val raw = listOf(File("../published.json"), File("published.json")).first { it.isFile }.readText()
        for (suffix in listOf("", "-chroot", "-x86_64")) {
            for (client in listOf(updater(raw, 1), updater(raw, 1, beta = true), updater(raw, 1, alpha = true))) {
                assertTrue(client.checkForUpdates(suffix)!!.apk.url.endsWith("$suffix.apk"))
            }
        }
        assertEquals(List(9) { feedUrl }, requests)
    }

    @Test fun checksumAndSizeAreBothRequiredBeforeInstallation() {
        val apk = updater().checkForUpdates("")!!.apk
        fun copy(text: String) = runBlocking {
            val output = ByteArrayOutputStream()
            apk.copyVerified(text.byteInputStream(), output) { }
            output.toString("UTF-8")
        }
        assertEquals("abc", copy("abc"))
        for (bad in listOf("", "ab", "abcd", "abd")) assertThrows(InvalidApk::class.java) { copy(bad) }
    }
}

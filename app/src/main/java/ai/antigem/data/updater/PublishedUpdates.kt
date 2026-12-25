package ai.antigem.data.updater

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

private const val FEED = "https://raw.githubusercontent.com/antigem/antigem/main/published.json"
private val versionPattern = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-(?:beta|alpha)\.[1-9][0-9]*)?""")
private val shaPattern = Regex("[a-f0-9]{64}")
private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class Asset(val size: Long, val sha256: String)

@Serializable
private data class Release(
    @SerialName("version_code") val code: Int,
    @SerialName("version_name") val name: String,
    @SerialName("published_at") val publishedAt: String,
    val changelog: List<String>,
    val assets: Map<String, Asset>,
    @SerialName("min_supported_version_code") val minimum: Int = 0,
    @SerialName("is_critical") val critical: Boolean = false
) {
    fun apk(suffix: String): PublishedApk {
        val asset = assets["AntiGem-v$name$suffix.apk"] ?: throw IOException("Missing APK for v$name$suffix")
        return PublishedApk(name, suffix, asset.size, asset.sha256)
    }
}

/** Construct download URLs only from a validated tag and the local build variant. */
class PublishedApk internal constructor(version: String, suffix: String, val size: Long, val sha256: String) {
    init {
        require(versionPattern.matches(version) && suffix in setOf("", "-chroot", "-x86_64"))
        require(size in 1..Int.MAX_VALUE.toLong() && shaPattern.matches(sha256))
    }

    val url = "https://github.com/antigem/antigem/releases/download/v$version/AntiGem-v$version$suffix.apk"

    internal suspend fun copyVerified(input: InputStream, output: OutputStream, progress: suspend (Long) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var count = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            count += read
            if (count > size) throw InvalidApk()
            digest.update(buffer, 0, read)
            output.write(buffer, 0, read)
            progress(count)
        }
        if (count != size || digest.digest().toHexString() != sha256) throw InvalidApk()
    }
}

internal class InvalidApk : IOException("APK does not match the published release")
internal class ReleaseHttpError(val status: Int) : IOException("Failed to fetch release metadata (HTTP $status)")

/** Discovery only reads metadata. The first APK request belongs to the user's download action. */
internal class PublishedUpdates(
    private val client: OkHttpClient,
    private val installedCode: Int,
    private val installedName: String,
    private val alpha: Boolean,
    private val installedBeta: Boolean,
    private val includeBeta: Boolean
) {
    private fun read(url: String): JsonObject {
        val request = Request.Builder().url(url)
            .header("User-Agent", "antiGem-Updater/$installedName")
            .header("Cache-Control", "no-cache")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ReleaseHttpError(response.code)
            json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
        }
    }

    private fun entry(block: JsonObject, channel: String): Release {
        val release = json.decodeFromJsonElement<Release>(block)
        val actual = release.name.substringAfter('-', "stable").substringBefore('.')
        require(versionPattern.matches(release.name) && actual == channel && release.code > 0 &&
            release.publishedAt.isNotBlank()) { "Invalid $channel release" }
        return release
    }

    private fun latest(): Release? {
        val feed = read(FEED)
        // Alpha is a different app. It must never be offered a stable or beta APK.
        if (alpha) return feed["alpha"]?.let { entry(it.jsonObject, "alpha") }
        val stable = entry(feed, "stable")
        if (!installedBeta && !includeBeta) return stable
        val preview = feed["beta"]?.let { entry(it.jsonObject, "beta") } ?: return stable
        // The stable channel owns the minimum supported build and critical-update policy for both.
        return if (preview.code > stable.code) preview.copy(minimum = stable.minimum, critical = stable.critical)
        else stable
    }

    fun checkForUpdates(suffix: String): AppUpdateInfo? {
        val release = latest()?.takeIf { it.code > installedCode } ?: return null
        return AppUpdateInfo(
            versionCode = release.code, versionName = release.name,
            currentVersionCode = installedCode, currentVersionName = installedName,
            apk = release.apk(suffix), changelog = release.changelog,
            isCritical = release.critical || installedCode < release.minimum,
            installedBeta = installedBeta
        )
    }

    // Only for a user-requested switch to the chroot build. If the feed is unavailable or
    // behind the installed version, look up the same tag's metadata without probing the APK.
    fun findChrootBuild(): PublishedApk {
        val latest = runCatching { latest()?.takeIf { it.code >= installedCode }?.apk("-chroot") }.getOrNull()
        if (latest != null) return latest
        require(versionPattern.matches(installedName))
        val tag = "v$installedName"
        val release = json.decodeFromJsonElement<Tag>(read("https://api.github.com/repos/antigem/antigem/releases/tags/$tag"))
        val asset = release.assets.singleOrNull { it.name == "AntiGem-$tag-chroot.apk" }
        if (release.draft || release.tag != tag || asset == null || asset.state != "uploaded" ||
            !asset.digest.orEmpty().startsWith("sha256:")) {
            throw IOException("No published chroot APK for $tag")
        }
        return PublishedApk(installedName, "-chroot", asset.size, asset.digest.orEmpty().removePrefix("sha256:"))
    }

    @Serializable
    private data class Tag(@SerialName("tag_name") val tag: String, val draft: Boolean, val assets: List<TagAsset>)

    @Serializable
    private data class TagAsset(val name: String, val state: String, val size: Long, val digest: String? = null)
}

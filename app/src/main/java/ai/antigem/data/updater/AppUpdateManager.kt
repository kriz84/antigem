package ai.antigem.data.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import ai.antigem.BuildConfig
import ai.antigem.data.local.StorageSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import ai.antigem.i18n.L

private const val TAG = "AppUpdateManager"
// the updater's prefs (UpdateCheckWorker keeps its "last notified" version there too)
private const val UPDATE_PREFS = "app_update_prefs"
// the version_code beta updates were turned on at (on a beta build: the beta's own, kept up to date by offNoticeDue)
private const val KEY_BETA_ON_AT = "beta_updates_on_at"
private const val KEY_ALWAYS_BETA = "always_beta"
// the version_code whose "beta updates turned off" notice was shown
private const val KEY_BETA_OFF_NOTICE = "beta_updates_off_notice"
// before: a plain on/off kept for good; read once by offNoticeDue, then removed
private const val KEY_BETA_UPDATES_OLD = "beta_updates"

/** Temporary opt-in expires at the next stable release. Permanent opt-in survives version changes. */
object BetaUpdates {
    private fun prefs(context: Context) = context.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)

    internal fun migrateAlways(context: Context, active: Boolean) {
        val saved = prefs(context)
        if (!saved.contains(KEY_ALWAYS_BETA)) saved.edit().putBoolean(KEY_ALWAYS_BETA, active).apply()
    }

    fun isAlwaysEnabled(context: Context): Boolean =
        !BuildConfig.IS_ALPHA && prefs(context).getBoolean(KEY_ALWAYS_BETA, false)

    fun setAlwaysEnabled(context: Context, enabled: Boolean) {
        if (BuildConfig.IS_ALPHA) return
        // Preserve the current beta cycle when switching back to temporary updates.
        prefs(context).edit().putBoolean(KEY_ALWAYS_BETA, enabled)
            .putInt(KEY_BETA_ON_AT, BuildConfig.VERSION_CODE).apply()
    }

    fun isEnabled(context: Context): Boolean =
        !BuildConfig.IS_ALPHA && (BuildConfig.IS_BETA ||
            prefs(context).getInt(KEY_BETA_ON_AT, -1) == BuildConfig.VERSION_CODE ||
            isAlwaysEnabled(context))

    /** Only on a stable build (on a beta the switch is locked on). */
    fun setEnabled(context: Context, enabled: Boolean) {
        if (BuildConfig.IS_ALPHA) return
        prefs(context).edit().apply {
            if (enabled) putInt(KEY_BETA_ON_AT, BuildConfig.VERSION_CODE) else remove(KEY_BETA_ON_AT)
        }.apply()
    }

    /** Beta updates were on for an older version and turned off by themselves when this stable version was installed. */
    fun turnedOffByStable(context: Context): Boolean {
        if (BuildConfig.IS_ALPHA || BuildConfig.IS_BETA || isAlwaysEnabled(context)) return false
        val prefs = prefs(context)
        return prefs.contains(KEY_BETA_ON_AT) && prefs.getInt(KEY_BETA_ON_AT, -1) != BuildConfig.VERSION_CODE
    }

    /**
     * At app start (MainActivity): true on the first start of the stable version that turned beta updates off, so
     * the app tells the user once ([offNoticeShown] after). On a beta it notes the beta, so the next stable one tells.
     */
    fun offNoticeDue(context: Context): Boolean {
        if (BuildConfig.IS_ALPHA) return false
        val prefs = prefs(context)
        prefs.edit().apply {
            if (prefs.contains(KEY_BETA_UPDATES_OLD)) {
                // turned on before this version (old switch): it turned off with this update too
                if (prefs.getBoolean(KEY_BETA_UPDATES_OLD, false) && !prefs.contains(KEY_BETA_ON_AT)) putInt(KEY_BETA_ON_AT, 0)
                remove(KEY_BETA_UPDATES_OLD)
            }
            if (BuildConfig.IS_BETA) putInt(KEY_BETA_ON_AT, BuildConfig.VERSION_CODE)
        }.apply()
        return turnedOffByStable(context) && prefs.getInt(KEY_BETA_OFF_NOTICE, -1) != BuildConfig.VERSION_CODE
    }

    fun offNoticeShown(context: Context) {
        prefs(context).edit().putInt(KEY_BETA_OFF_NOTICE, BuildConfig.VERSION_CODE).apply()
    }
}

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val currentVersionCode: Int,
    val currentVersionName: String,
    val apk: PublishedApk,
    val changelog: List<String>,
    val isCritical: Boolean,
    val installedBeta: Boolean
) {
    // Required beta updates need the same dismissal rules without labeling every beta as critical.
    val isRequired: Boolean get() = isCritical || installedBeta
}

sealed class DownloadState {
    object Idle : DownloadState()
    data class Downloading(val progress: Float, val downloadedBytes: Long, val totalBytes: Long) : DownloadState()
    data class Completed(val file: File) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

class AppUpdateManager(private val context: Context) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun updates() = PublishedUpdates(
        httpClient, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME,
        alpha = BuildConfig.IS_ALPHA,
        installedBeta = BuildConfig.IS_BETA,
        includeBeta = BetaUpdates.isEnabled(context)
    )

    suspend fun checkForUpdates(): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        // A release APK cannot install over a debug build.
        if (BuildConfig.DEBUG) return@withContext Result.failure(Exception("Update checks are off in debug builds."))
        try {
            Result.success(updates().checkForUpdates(BuildConfig.APK_SUFFIX))
        } catch (e: ReleaseHttpError) {
            val message = when (e.status) {
                404 -> L.updater.appUpdateManager.feedUnavailable
                403 -> L.updater.appUpdateManager.githubRateLimitExceededOrAccess
                else -> e.message
            }
            Result.failure(Exception(message, e))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check for updates: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun findChrootBuild(): Result<PublishedApk> = withContext(Dispatchers.IO) {
        runCatching { updates().findChrootBuild() }
    }

    /** Only hand Android a complete file matching the size and SHA-256 from the release workflow. */
    suspend fun downloadApk(
        apk: PublishedApk,
        onProgress: (Float, Long, Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var targetFile: File? = null
        try {
            // Use private cache. Android's installer makes a second copy of the APK.
            val dir = context.cacheDir
            StorageSpace.shortage(dir, apk.size * 2 + StorageSpace.MARGIN_BYTES, L.updater.appUpdateManager.theUpdate)?.let {
                return@withContext Result.failure(Exception(it))
            }
            val request = Request.Builder().url(apk.url)
                .header("User-Agent", "antiGem-Updater/${BuildConfig.VERSION_NAME}")
                .build()
            val file = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw Exception("Download failed: HTTP ${response.code}")
                val body = response.body ?: throw Exception("Empty download body")
                if (body.contentLength() >= 0 && body.contentLength() != apk.size) throw InvalidApk()
                val temp = File.createTempFile("antiGem_update_", ".apk", dir)
                targetFile = temp
                temp.outputStream().use { output ->
                    apk.copyVerified(body.byteStream(), output) { done ->
                        withContext(Dispatchers.Main) {
                            onProgress(done.toFloat() / apk.size, done, apk.size)
                        }
                    }
                }
                temp
            }
            Result.success(file)
        } catch (e: Exception) {
            targetFile?.delete()
            Log.e(TAG, "Download APK error: ${e.message}", e)
            when {
                e is InvalidApk -> Result.failure(Exception(L.updater.appUpdateManager.verificationFailed, e))
                StorageSpace.isOutOfSpace(e) -> Result.failure(Exception(StorageSpace.outOfSpaceMessage(L.updater.appUpdateManager.theUpdate)))
                else -> Result.failure(e)
            }
        }
    }

    /**
     * Launches the system Package Installer using FileProvider.
     */
    fun installApk(apkFile: File): Boolean {
        return try {
            val authority = "${context.packageName}.fileprovider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            // Android 8.0+ Unknown sources permission check
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    val manageIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(manageIntent)
                    return false
                }
            }

            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch package installer: ${e.message}", e)
            false
        }
    }
}

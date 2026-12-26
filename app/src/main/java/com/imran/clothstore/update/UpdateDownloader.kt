package com.imran.clothstore.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.imran.clothstore.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * অ্যাপের ভেতরেই আপডেট ডাউনলোড (কুরআন অ্যাপের মতো) — APK অ্যাপের cache-এ নেমে
 * FileProvider দিয়ে ইনস্টল পর্দা খোলে; ব্রাউজারে গিয়ে লিংক থেকে নামাতে হয় না।
 */
object UpdateDownloader {

    sealed class Result {
        data class Success(val apkFile: File) : Result()
        data class Failure(val message: String) : Result()
    }

    /**
     * [apkUrl] থেকে APK নামায়; [onProgress] ০–১০০ শতাংশ জানায় (সাইজ জানা থাকলে)।
     * ব্যর্থ হলে বাংলা বার্তাসহ Failure — ডায়ালগে দেখিয়ে আবার চেষ্টার সুযোগ থাকে।
     */
    suspend fun download(
        context: Context,
        apkUrl: String,
        versionName: String,
        onProgress: (Int) -> Unit
    ): Result = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "clothstore-v$versionName.apk")
        val partial = File(dir, "clothstore-v$versionName.apk.part")
        try {
            val connection = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ClothStore/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (connection.responseCode !in 200..299) {
                    return@withContext Result.Failure(
                        "ডাউনলোড ব্যর্থ হয়েছে (সার্ভার ${connection.responseCode})। ইন্টারনেট দেখে আবার চেষ্টা করুন।"
                    )
                }
                val total = connection.contentLengthLong
                var downloaded = 0L
                var lastPercent = -1
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0) {
                                val percent = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    withContext(Dispatchers.Main) { onProgress(percent) }
                                }
                            }
                        }
                    }
                }
                if (downloaded <= 0L || (total > 0 && downloaded < total)) {
                    partial.delete()
                    return@withContext Result.Failure(
                        "ডাউনলোড অসম্পূর্ণ হয়েছে। ইন্টারনেট দেখে আবার চেষ্টা করুন।"
                    )
                }
            } finally {
                connection.disconnect()
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            Result.Success(target)
        } catch (e: Exception) {
            partial.delete()
            Result.Failure("ডাউনলোড ব্যর্থ হয়েছে। ইন্টারনেট সংযোগ দেখে আবার চেষ্টা করুন।")
        }
    }

    /** "অজানা অ্যাপ ইনস্টল" অনুমতি আছে কিনা (Android 8+ এ অ্যাপভিত্তিক অনুমতি লাগে)। */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /** অনুমতি না থাকলে সেটিংসের ওই পর্দায় নিয়ে যায়। */
    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** নামানো APK-র ইনস্টল পর্দা খোলে। */
    fun install(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

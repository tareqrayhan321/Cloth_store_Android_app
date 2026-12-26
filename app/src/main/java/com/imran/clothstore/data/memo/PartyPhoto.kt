package com.imran.clothstore.data.memo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.imran.clothstore.util.MemoImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * পার্টির প্রোফাইল ছবি — মেমোর ছবির একই Drive ব্যবস্থা (Apps Script proxy, DriveProxy)।
 *
 * ছবির বাইট থাকে Google Drive-এ (ImranClothStore-Memos ফোল্ডারেই, নামের শুরুতে "party_")।
 * Entry.photoUrl-এ থাকে শুধু রেফারেন্স: "drive:<fileId>"। আগে base64 data URL সরাসরি
 * photoUrl-এ থাকত — পুরো দোকানের ডাটা একটাই Firestore ডকুমেন্টে (১MB সীমা) থাকায়
 * কয়েকটা ছবিতেই সিঙ্ক নীরবে ব্যর্থ হতো। পুরনো data URL SyncWorker মাইগ্রেশনে
 * Drive-এ তুলে রেফারেন্স বসিয়ে দেয়।
 *
 * দেখানোর জন্য ছবি একবার নামিয়ে filesDir/party_images-এ রাখা হয় (cacheDir নয়,
 * যাতে সিস্টেম মুছে না ফেলে) — অফলাইনেও দেখা যায়। ফাইল অপরিবর্তনীয়, ক্যাশ চিরস্থায়ী।
 */
object PartyPhoto {
    private const val PREFIX = "drive:"
    private const val AVATAR_PX = 512
    private const val JPEG_QUALITY = 82

    private const val TAG = "PartyPhoto"

    private val drive = DriveProxy()
    private val downloadGate = Semaphore(3)

    fun isDriveRef(photoUrl: String): Boolean = photoUrl.startsWith(PREFIX)

    fun isLegacyDataUrl(photoUrl: String): Boolean = photoUrl.startsWith("data:image")

    private fun fileIdOf(photoUrl: String): String = photoUrl.removePrefix(PREFIX)

    private fun cacheDir(context: Context) = File(context.filesDir, "party_images")

    private fun cacheFile(context: Context, fileId: String) =
        File(cacheDir(context), "$fileId.jpg")

    /**
     * গ্যালারি/ক্যামেরার ছবি বর্গাকার center-crop + 512px compress করে Drive-এ তোলে।
     * সফল হলে "drive:<fileId>" রেফারেন্স ফেরত দেয়; ব্যর্থ হলে ব্যতিক্রম ছোড়ে
     * (কলার বাংলায় বার্তা দেখাবে — হিসাব সেভ এতে আটকায় না)।
     */
    suspend fun upload(context: Context, uri: Uri, partyName: String): String {
        val bytes = withContext(Dispatchers.IO) {
            val img = MemoImage.compress(context.contentResolver, uri, context.cacheDir)
            squareJpeg(img.bytes)
        }
        return uploadBytes(context, bytes, partyName)
    }

    /** পুরনো base64 data URL Drive-এ তুলে রেফারেন্স দেয় (মাইগ্রেশন)। */
    suspend fun migrateLegacy(context: Context, dataUrl: String, partyName: String): String {
        val base64 = dataUrl.substringAfter(",", "")
        val raw = Base64.decode(base64, Base64.DEFAULT)
        val bytes = withContext(Dispatchers.IO) { squareJpeg(raw) }
        return uploadBytes(context, bytes, partyName)
    }

    private suspend fun uploadBytes(context: Context, bytes: ByteArray, partyName: String): String {
        check(MemoConfig.isConfigured) { "ছবির Drive সেটআপ বাকি (Apps Script কী বসানো হয়নি)" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val safeName = partyName.replace(Regex("[\\\\/:*?\"<>|']"), "").trim().take(40)
            .ifBlank { "party" }
        val up = withContext(Dispatchers.IO) {
            drive.upload("party_${safeName}_$stamp.jpg", "image/jpeg", bytes)
        }
        // সাথে সাথে ক্যাশে — নিজের ফোনে আবার ডাউনলোড লাগবে না
        withContext(Dispatchers.IO) {
            cacheFile(context, up.id).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        }
        return PREFIX + up.id
    }

    /**
     * পুরনো base64 data URL থেকে ছবির বাইট — মাইগ্রেশনের আগেও ছবি দেখানোর জন্য।
     * Coil 2.x data: URL সরাসরি পড়তে পারে না, তাই বাইট decode করে দিতে হয়।
     * ব্যর্থ হলে null (কলার আদ্যক্ষর দেখাবে)।
     */
    fun decodeLegacyBytes(dataUrl: String): ByteArray? = try {
        val base64 = dataUrl.substringAfter(",", "")
        if (base64.isBlank()) null else Base64.decode(base64, Base64.DEFAULT)
    } catch (e: Exception) {
        Log.w(TAG, "Legacy party photo decode failed; showing initial", e)
        null
    }

    /** ফাইলটা আসল ছবি কিনা — নষ্ট/আংশিক ক্যাশ যেন স্থায়ীভাবে আটকে না থাকে। */
    private fun isValidImage(file: File): Boolean {
        if (!file.exists() || file.length() <= 0) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    /**
     * দেখানোর ফাইল: ক্যাশে থাকলে সাথে সাথে, নাহলে Drive থেকে নামিয়ে ক্যাশ করে।
     * ব্যর্থ হলে null (কলার আদ্যক্ষর দেখাবে), কারণ Log-এ থাকে, আর নষ্ট ক্যাশ
     * মুছে ফেলা হয় যাতে পরেরবার আবার ডাউনলোডের চেষ্টা হয়।
     */
    suspend fun resolveFile(context: Context, photoUrl: String): File? {
        if (!isDriveRef(photoUrl)) return null
        val fileId = fileIdOf(photoUrl)
        val cached = cacheFile(context, fileId)
        if (isValidImage(cached)) return cached
        if (cached.exists()) cached.delete()
        if (!MemoConfig.isConfigured) {
            Log.w(TAG, "Party photo download skipped: Drive setup missing")
            return null
        }
        return try {
            downloadGate.withPermit {
                if (isValidImage(cached)) return@withPermit cached
                withContext(Dispatchers.IO) { drive.download(fileId, cached) }
                if (isValidImage(cached)) {
                    cached
                } else {
                    // ছবি নয় এমন কিছু নেমেছে — ক্যাশে রেখে দিলে আর কখনো চেষ্টা হতো না
                    cached.delete()
                    Log.w(TAG, "Party photo download invalid; will retry next time")
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Party photo download failed; will retry next time", e)
            null
        }
    }

    /** Drive থেকে ছবি মোছে + লোকাল ক্যাশ সরায়। ব্যর্থ হলেও ব্যতিক্রম ছোড়ে না। */
    suspend fun deleteQuietly(context: Context, photoUrl: String) {
        if (!isDriveRef(photoUrl)) return
        val fileId = fileIdOf(photoUrl)
        runCatching { withContext(Dispatchers.IO) { drive.delete(fileId) } }
        runCatching { cacheFile(context, fileId).delete() }
    }

    /** যেকোনো আকারের ছবিকে মাঝখান থেকে বর্গাকার কেটে 512px JPEG বানায়। */
    private fun squareJpeg(raw: ByteArray): ByteArray {
        val src = BitmapFactory.decodeByteArray(raw, 0, raw.size)
            ?: throw IllegalStateException("ছবিটি পড়া যায়নি; অন্য ছবি বেছে নিন")
        try {
            val side = minOf(src.width, src.height)
            val x = (src.width - side) / 2
            val y = (src.height - side) / 2
            var square = Bitmap.createBitmap(src, x, y, side, side)
            if (side > AVATAR_PX) {
                val scaled = Bitmap.createScaledBitmap(square, AVATAR_PX, AVATAR_PX, true)
                if (scaled !== square) square.recycle()
                square = scaled
            }
            val out = ByteArrayOutputStream()
            if (!square.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                throw IllegalStateException("ছবিটি JPEG-এ রূপান্তর করা যায়নি")
            }
            if (square !== src) square.recycle()
            return out.toByteArray()
        } finally {
            src.recycle()
        }
    }
}

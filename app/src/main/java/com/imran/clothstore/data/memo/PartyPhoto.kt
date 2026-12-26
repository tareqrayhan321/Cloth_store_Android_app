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

    // ফুলস্ক্রিনে ঝাপসা না দেখাতে ছবি বড় রেজোলিউশনেই Drive-এ ওঠে (আগে 512px
    // বর্গাকার ছিল বলে ফুলস্ক্রিনে নিম্নমানের দেখাত)। বড় পাশ ২০৪৮px, JPEG ৮৮ —
    // সাধারণ ছবি ৩০০–৮০০KB থাকে, আপলোডে সমস্যা হয় না। আসপেক্ট রেশিও অপরিবর্তিত;
    // তালিকার গোলে Coil নিজে crop করে, আর ছোট থাম্বনেইল আলাদা cache হয়।
    private const val MAX_SIDE_PX = 2048
    private const val JPEG_QUALITY = 88
    private const val MAX_UPLOAD_BYTES = 2_500_000
    private const val THUMB_PX = 256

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
     * গ্যালারি/ক্যামেরার ছবি বড় রেজোলিউশনে (বড় পাশ ২০৪৮px, আসপেক্ট অপরিবর্তিত)
     * Drive-এ তোলে — ফুলস্ক্রিনে পরিষ্কার দেখা যাবে। সফল হলে "drive:<fileId>"
     * রেফারেন্স ফেরত দেয়; ব্যর্থ হলে ব্যতিক্রম ছোড়ে (কলার বাংলায় বার্তা দেখাবে —
     * হিসাব সেভ এতে আটকায় না)।
     */
    suspend fun upload(context: Context, uri: Uri, partyName: String): String {
        val bytes = withContext(Dispatchers.IO) {
            val img = MemoImage.compress(
                context.contentResolver, uri, context.cacheDir,
                maxSide = MAX_SIDE_PX, quality = JPEG_QUALITY
            )
            if (img.bytes.size <= MAX_UPLOAD_BYTES) img.bytes else shrinkJpeg(img.bytes)
        }
        return uploadBytes(context, bytes, partyName)
    }

    /** পুরনো base64 data URL Drive-এ তুলে রেফারেন্স দেয় (মাইগ্রেশন)। */
    suspend fun migrateLegacy(context: Context, dataUrl: String, partyName: String): String {
        val base64 = dataUrl.substringAfter(",", "")
        val raw = Base64.decode(base64, Base64.DEFAULT)
        // পুরনো ছবি যেমন আছে তেমনই ওঠে — আবার compress করলে মান আরও কমত
        return uploadBytes(context, raw, partyName)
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

    /** অতিরিক্ত বড় JPEG-কে ১৬০০px/মান ৭৫-এ নামায় — আপলোড আটকানো ঠেকাতে। */
    private fun shrinkJpeg(raw: ByteArray): ByteArray {
        val src = BitmapFactory.decodeByteArray(raw, 0, raw.size)
            ?: throw IllegalStateException("ছবিটি পড়া যায়নি; অন্য ছবি বেছে নিন")
        try {
            val longSide = maxOf(src.width, src.height)
            val scaled = if (longSide > 1600) {
                val scale = 1600f / longSide
                Bitmap.createScaledBitmap(
                    src,
                    (src.width * scale).toInt().coerceAtLeast(1),
                    (src.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else src
            val out = ByteArrayOutputStream()
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)) {
                throw IllegalStateException("ছবিটি JPEG-এ রূপান্তর করা যায়নি")
            }
            if (scaled !== src) scaled.recycle()
            return out.toByteArray()
        } finally {
            src.recycle()
        }
    }

    /**
     * তালিকার ছোট গোলের জন্য ২৫৬px থাম্বনেইল — বড় ছবি প্রতিটা সারিতে decode
     * করলে তালিকা ধীর হতো। মূল ছবি cache-এ এলে থাম্বনেইল বানিয়ে রাখা হয়;
     * ফুলস্ক্রিনে সবসময় মূল বড় ছবিটাই (resolveFile) যায়।
     */
    suspend fun resolveThumbFile(context: Context, photoUrl: String): File? {
        if (!isDriveRef(photoUrl)) return null
        val fileId = fileIdOf(photoUrl)
        val thumb = File(cacheDir(context), "thumb_$fileId.jpg")
        if (isValidImage(thumb)) return thumb
        val full = resolveFile(context, photoUrl) ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(full.absolutePath, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_PX) {
                    sample *= 2
                }
                val bmp = BitmapFactory.decodeFile(
                    full.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return@withContext full
                try {
                    thumb.parentFile?.mkdirs()
                    thumb.outputStream().use { out ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                    }
                } finally {
                    bmp.recycle()
                }
                if (isValidImage(thumb)) thumb else full
            } catch (e: Exception) {
                Log.w(TAG, "Party photo thumbnail failed; using full image", e)
                full
            }
        }
    }
}

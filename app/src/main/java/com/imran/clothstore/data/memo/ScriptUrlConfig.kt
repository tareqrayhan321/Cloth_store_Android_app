package com.imran.clothstore.data.memo

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Apps Script deployment URL দূর থেকে বদলানোর ব্যবস্থা।
 *
 * 2026-12-26-এ আগের deployment মুছে/আর্কাইভ হয়ে যাওয়ায় ছবি আপলোডে HTTP 404
 * আসছিল, আর URL অ্যাপে hard-coded থাকায় নতুন APK ছাড়া ঠিক করার পথ ছিল না।
 * এখন Firestore-এর imran_store/config ডকে scriptUrl থাকলে অ্যাপ সেটাই ব্যবহার
 * করে (MemoConfig.overrideUrl); না থাকলে/পড়া না গেলে অ্যাপে বসানো URL-ই চলে।
 * শেষ পড়া URL ফোনে cache থাকে, তাই অফলাইনেও আগেরটাই চলবে।
 *
 * নতুন deployment হলে শুধু ওই ডকে scriptUrl বদলে দিলেই সব ফোনে ছবি আবার
 * চলবে — অ্যাপ আপডেট লাগবে না। ডক লেখার অধিকার শুধু মালিকের (firestore.rules)।
 */
object ScriptUrlConfig {
    private const val TAG = "ScriptUrlConfig"
    private const val PREFS = "script_url_config"
    private const val KEY_URL = "script_url"

    /** cache থেকে সাথে সাথে বসায়, তারপর Firestore থেকে হালনাগাদ করে। */
    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_URL, null)?.let { MemoConfig.overrideUrl = it }
        try {
            FirebaseFirestore.getInstance()
                .collection("imran_store").document("config")
                .get()
                .addOnSuccessListener { snap ->
                    val url = snap.getString("scriptUrl")?.trim().orEmpty()
                    if (url.startsWith("https://script.google.com/")) {
                        MemoConfig.overrideUrl = url
                        prefs.edit().putString(KEY_URL, url).apply()
                        Log.d(TAG, "Script URL from Firestore config applied")
                    }
                }
                .addOnFailureListener { e ->
                    // ডক নেই/rules-এ পড়ার অনুমতি নেই — অ্যাপে বসানো URL-ই চলবে
                    Log.w(TAG, "Script URL config read failed; using bundled URL", e)
                }
        } catch (e: Exception) {
            Log.w(TAG, "Script URL config unavailable; using bundled URL", e)
        }
    }
}

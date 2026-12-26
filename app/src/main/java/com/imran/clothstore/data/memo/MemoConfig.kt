package com.imran.clothstore.data.memo

/**
 * Google Apps Script (ছবির স্টোরেজ) সংযোগের তথ্য — apps-script/Code.gs ডেপ্লয়ের পর এখানে বসান।
 * SCRIPT_KEY অবশ্যই Code.gs-এর SECRET-এর সাথে হুবহু এক হতে হবে।
 */
object MemoConfig {
    const val SCRIPT_URL = "https://script.google.com/macros/s/AKfycbzr9fMKKucKvlPRB7HrRu0QfXJyAuUHFSys3-RQqqJccdVhe7QiOJiNU-u8oJ3ixtBHMQ/exec"
    const val SCRIPT_KEY = "CHANGE_ME"

    /**
     * Firestore imran_store/config ডকে scriptUrl থাকলে সেটাই চলবে (ScriptUrlConfig
     * অ্যাপ শুরুর সময় পড়ে এখানে বসায়) — Apps Script নতুন করে deploy হলে URL বদলায়,
     * তখন নতুন APK ছাড়াই শুধু ওই ডকে নতুন URL বসালেই ছবি আবার চলবে।
     */
    @Volatile
    var overrideUrl: String? = null

    val effectiveUrl: String
        get() = overrideUrl?.takeIf { it.startsWith("https://script.google.com/") } ?: SCRIPT_URL

    val isConfigured: Boolean
        get() = SCRIPT_URL.startsWith("https://script.google.com/") && SCRIPT_KEY != "CHANGE_ME"
}

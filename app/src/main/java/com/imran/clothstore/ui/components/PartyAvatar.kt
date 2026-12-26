package com.imran.clothstore.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.imran.clothstore.data.memo.PartyPhoto
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * পার্টির গোল ছবি। photoUrl তিন রকম হতে পারে:
 * - "drive:<fileId>" — Drive থেকে নামিয়ে ফোনে ক্যাশ করা ফাইল (অফলাইনেও চলে)
 * - পুরনো base64 data URL — নিজে decode করে বাইট হিসেবে Coil-কে দেওয়া হয়
 *   (Coil 2.x data: URL পড়তে পারে না; সরাসরি দিলে error হয়ে ফাঁকা গোল দেখাত)
 * - http লিংক — সরাসরি Coil
 * - ফাঁকা — নামের প্রথম অক্ষর, নাম অনুযায়ী স্থির রঙিন গোলে
 */
@Composable
fun PartyAvatar(
    photoUrl: String,
    name: String,
    size: Dp = 52.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var driveFile by remember(photoUrl) { mutableStateOf<File?>(null) }
    var imageFailed by remember(photoUrl) { mutableStateOf(false) }

    LaunchedEffect(photoUrl) {
        driveFile = if (PartyPhoto.isDriveRef(photoUrl)) {
            PartyPhoto.resolveFile(context, photoUrl)
        } else {
            null
        }
    }

    // পুরনো base64 ছবি মাইগ্রেশনের আগেও দেখা যাবে — বাইট decode করে দেওয়া হয়
    val legacyBytes by produceState<ByteArray?>(null, photoUrl) {
        value = if (PartyPhoto.isLegacyDataUrl(photoUrl)) {
            withContext(Dispatchers.IO) { PartyPhoto.decodeLegacyBytes(photoUrl) }
        } else {
            null
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(avatarColor(name)),
        contentAlignment = Alignment.Center
    ) {
        // অক্ষর সবসময় নিচে আঁকা থাকে — ছবি লোড হচ্ছে/ব্যর্থ যেকোনো অবস্থায়
        // ফাঁকা রঙিন গোল নয়, অক্ষর দেখাবে; ছবি এলে ওপরে বসবে
        Text(
            text = name.trim().take(1).ifEmpty { "?" },
            fontSize = (size.value * 0.38f).sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        val model: Any? = when {
            PartyPhoto.isDriveRef(photoUrl) -> driveFile
            PartyPhoto.isLegacyDataUrl(photoUrl) -> legacyBytes
            photoUrl.isNotBlank() -> photoUrl
            else -> null
        }
        if (model != null && !imageFailed) {
            AsyncImage(
                model = model,
                contentDescription = "${name} এর ছবি",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).clip(CircleShape),
                onError = { imageFailed = true }
            )
        }
    }
}

/** নাম থেকে স্থির রঙ — একই পার্টির গোল সবসময় একই রঙের। */
private fun avatarColor(name: String): Color {
    val palette = listOf(
        Color(0xFF3D6B4F), Color(0xFF8A6D3B), Color(0xFF5B5EA6), Color(0xFF9B4D5C),
        Color(0xFF2F6F7E), Color(0xFF7A5C2E), Color(0xFF6C4A8A), Color(0xFF4A6741)
    )
    val idx = (name.trim().hashCode() and Int.MAX_VALUE) % palette.size
    return palette[idx]
}

package com.imran.clothstore.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
 *
 * [fullscreenOnTap] true হলে ছবিতে ট্যাপে ফুলস্ক্রিনে বড় ছবি খোলে (তালিকা/ডিটেইল);
 * ফর্মে ছবিতে ট্যাপে মেনু খোলে বলে সেখানে false থাকে।
 */
@Composable
fun PartyAvatar(
    photoUrl: String,
    name: String,
    size: Dp = 52.dp,
    modifier: Modifier = Modifier,
    fullscreenOnTap: Boolean = false
) {
    var imageFailed by remember(photoUrl) { mutableStateOf(false) }
    var showFullscreen by remember(photoUrl) { mutableStateOf(false) }
    val model = rememberPartyImageModel(photoUrl, fullSize = false)
    val hasPhoto = photoUrl.isNotBlank()

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(avatarColor(name))
            .then(
                if (fullscreenOnTap && hasPhoto) {
                    Modifier.clickable { showFullscreen = true }
                } else {
                    Modifier
                }
            ),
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

    if (showFullscreen) {
        PartyPhotoFullscreen(
            photoUrl = photoUrl,
            name = name,
            onDismiss = { showFullscreen = false }
        )
    }
}

/**
 * photoUrl থেকে Coil-এর মডেল। তালিকার গোলে ছোট থাম্বনেইল (তালিকা দ্রুত থাকে),
 * ফুলস্ক্রিনে মূল বড় ছবি — Drive-এ ছবি এখন ২০৪৮px পর্যন্ত থাকে বলে পরিষ্কার দেখায়।
 */
@Composable
private fun rememberPartyImageModel(photoUrl: String, fullSize: Boolean): Any? {
    val context = LocalContext.current
    var driveFile by remember(photoUrl) { mutableStateOf<File?>(null) }

    LaunchedEffect(photoUrl) {
        driveFile = if (PartyPhoto.isDriveRef(photoUrl)) {
            if (fullSize) PartyPhoto.resolveFile(context, photoUrl)
            else PartyPhoto.resolveThumbFile(context, photoUrl)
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

    return when {
        PartyPhoto.isDriveRef(photoUrl) -> driveFile
        PartyPhoto.isLegacyDataUrl(photoUrl) -> legacyBytes
        photoUrl.isNotBlank() -> photoUrl
        else -> null
    }
}

/**
 * ফুলস্ক্রিন ছবি — কালো পটভূমি, ছবি পুরোটা (crop নয়), পিঞ্চ-জুম ও টেনে সরানো যায়।
 * ট্যাপ বা ব্যাক বাটনে বন্ধ।
 */
@Composable
private fun PartyPhotoFullscreen(photoUrl: String, name: String, onDismiss: () -> Unit) {
    val model = rememberPartyImageModel(photoUrl, fullSize = true)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 5f)
        offset = if (scale > 1f) offset + panChange else Offset.Zero
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
            contentAlignment = Alignment.Center
        ) {
            if (model != null) {
                AsyncImage(
                    model = model,
                    contentDescription = "${name} এর ছবি",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                        .transformable(state = transformState)
                )
            } else {
                // ছবি এখনো নামছে/আসেনি — নামের অক্ষর বড় করে, ট্যাপে বন্ধ
                Text(
                    text = name.trim().take(1).ifEmpty { "?" },
                    fontSize = 96.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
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

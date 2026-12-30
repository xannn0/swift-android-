package dev.swift.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.swift.android.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val iconCache = object : LruCache<String, Bitmap>(64) {}

/** A project icon from Modrinth. Until it loads (or if it has none) a rounded tile shows the first letter. */
@Composable
fun RemoteIcon(url: String?, fallback: String, size: Dp = 44.dp) {
    var bmp by remember(url) { mutableStateOf(url?.let { iconCache.get(it) }) }
    LaunchedEffect(url) {
        if (url == null || bmp != null) return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) {
            try {
                val bytes = Http.getIcon(url)
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also { iconCache.put(url, it) }
            } catch (e: Exception) { null }
        }
    }
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.size(size).clip(shape).background(SwiftColors.CardRaised), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Text(fallback.take(1).uppercase(), color = SwiftColors.TextSecondary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

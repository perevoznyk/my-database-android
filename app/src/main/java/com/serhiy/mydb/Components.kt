package com.serhiy.mydb

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ---------- colours ----------

val PALETTE: List<Int> = listOf(
    0xFFB71C1C, 0xFFC2185B, 0xFF6A1B9A, 0xFF283593, 0xFF1565C0,
    0xFF00796B, 0xFF2E7D32, 0xFFEF6C00, 0xFF4E342E, 0xFF455A64
).map { it.toInt() }
val DEFAULT_COLOR = PALETTE[4]

fun Tbl.accent() = Color(if (color == 0) DEFAULT_COLOR else color)
fun onAccent(c: Color) = if (c.luminance() > 0.5f) Color.Black else Color.White

// ---------- adaptive layout ----------

/** Content is limited to this width on tablets, unfolded foldables and desktop windows. */
val CONTENT_MAX_WIDTH = 640.dp

/** Centres a non-scrolling content area (for example a LazyColumn) and limits its width on large windows. */
@Composable
fun CenteredContent(pad: PaddingValues, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxSize(), content = content)
    }
}

/** Scrollable form column that is centred, width-limited on large windows and keyboard aware. */
@Composable
fun FormColumn(pad: PaddingValues, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)
            .verticalScroll(rememberScrollState()).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

// ---------- images ----------

private object ImageCache {
    private val cache = object : LruCache<String, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 16).coerceAtMost(24L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, value: ImageBitmap) { cache.put(key, value) }
}

/** Decodes a file off the main thread (and caches it). Returns null while loading or when the file is missing. */
@Composable
fun rememberBitmap(file: File, sample: Int): ImageBitmap? {
    val key = "${file.path}@$sample"
    return produceState<ImageBitmap?>(null, key) {
        val cached = ImageCache.get(key)
        value = cached
        if (cached == null) {
            value = withContext(Dispatchers.IO) {
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }?.also { ImageCache.put(key, it) }
        }
    }.value
}

@Composable
fun Thumb(name: String, modifier: Modifier, scale: ContentScale, sample: Int) {
    val bmp = rememberBitmap(imageFile(LocalContext.current, name), sample)
    if (bmp != null) Image(bmp, null, modifier, contentScale = scale)
}

/** Round table icon: the chosen image, or the table colour with the first letter of the name. */
@Composable
fun TableIcon(t: Tbl, size: Dp) {
    val ctx = LocalContext.current
    val bmp = if (t.icon.isEmpty()) null else rememberBitmap(iconFile(ctx, t.icon), 1)
    if (bmp != null) {
        Image(bmp, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    } else {
        Box(Modifier.size(size).clip(CircleShape).background(t.accent()), contentAlignment = Alignment.Center) {
            Text(
                t.name.take(1).uppercase(), color = onAccent(t.accent()),
                style = if (size > 48.dp) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium
            )
        }
    }
}

/** Material "content copy" icon (not part of the core icon set, so defined here). */
val CopyIcon: ImageVector by lazy {
    ImageVector.Builder("Copy", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(
            "M16,1L4,1c-1.1,0 -2,0.9 -2,2v14h2L4,3h12L16,1zM19,5L8,5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2L21,7c0,-1.1 -0.9,-2 -2,-2zM19,21L8,21L8,7h11v14z"
        ).toNodes(),
        fill = SolidColor(Color.Black)
    ).build()
}

package eu.belgium.perevoznyk.mydb

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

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

/**
 * The launcher icon (blue tile with a white table), drawn with the same coordinates as
 * res/drawable/ic_launcher_foreground.xml. The adaptive icon is 108 dp wide and only its central 72 dp
 * are visible, so that window is mapped onto the whole tile.
 */
@Composable
fun AppLogo(logoSize: Dp) {
    Canvas(Modifier.size(logoSize).clip(RoundedCornerShape(logoSize * 0.22f))) {
        val k = this.size.width / 72f
        fun block(x: Float, y: Float, w: Float, h: Float, c: Color) =
            drawRect(c, Offset((x - 18f) * k, (y - 18f) * k), Size(w * k, h * k))
        drawRect(Color(0xFF1565C0))
        block(30f, 32f, 48f, 12f, Color.White)
        val cell = Color.White.copy(alpha = 0.85f)
        block(30f, 48f, 14f, 12f, cell)
        block(48f, 48f, 30f, 12f, cell)
        block(30f, 64f, 14f, 12f, cell)
        block(48f, 64f, 30f, 12f, cell)
    }
}

/** Material "schedule" (clock) icon, defined here because it is not part of the core icon set. */
val ClockIcon: ImageVector by lazy {
    ImageVector.Builder("Clock", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(
            "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z"
        ).toNodes(),
        fill = SolidColor(Color.Black)
    ).build()
}

/** Colourful page header with the app logo and a big title (main screen, Data and Settings). */
@Composable
fun AppHeader(title: String) {
    val headerColor = MaterialTheme.colorScheme.primary
    val fg = MaterialTheme.colorScheme.onPrimary
    StatusBarIcons(headerColor.luminance() > 0.5f)
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
            .background(headerColor)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppLogo(40.dp) // same artwork as the launcher icon
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
    }
}

/**
 * The app's date picker (Material 3 "Select date" dialog: calendar, month/year selection and a pencil button
 * to type the date). Values go in and out as yyyy-MM-dd; an empty value starts at today.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerModal(current: String, onPicked: (String) -> Unit, onDismiss: () -> Unit) {
    // Dates outside the picker's range (1900-2100) would not be accepted, so start at today for them
    val start = runCatching { LocalDate.parse(current) }.getOrNull()?.takeIf { it.year in 1900..2100 } ?: LocalDate.now()
    val state = rememberDatePickerState(initialSelectedDateMillis = start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPicked(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    ) {
        DatePicker(state = state, modifier = Modifier.verticalScroll(rememberScrollState()))
    }
}

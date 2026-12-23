package eu.belgium.perevoznyk.mydb

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val db = Db.get(this)
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { App(db) } } }
    }

    // Reminder notifications: set the next alarm when the app is opened and after anything was changed in it.
    override fun onStart() {
        super.onStart()
        refreshReminders()
    }

    override fun onStop() {
        super.onStop()
        refreshReminders()
    }

    private fun refreshReminders() {
        val app = applicationContext
        Thread { Reminders.refresh(app, Db.get(app), Reminders.GRACE_APP) }.start()
    }
}

// ---------- navigation ----------

/** Screens hold ids only, so the current screen survives rotation, window resizing and process death. */
sealed class Screen {
    data object Home : Screen()
    data class Editor(val tid: Long?) : Screen()
    data class Records(val tid: Long) : Screen()
    data class Form(val tid: Long, val rid: Long?) : Screen()

    fun encode(): String = when (this) {
        Home -> "home"
        is Editor -> "editor:${tid ?: ""}"
        is Records -> "records:$tid"
        is Form -> "form:$tid:${rid ?: ""}"
    }
}

private fun decodeScreen(s: String): Screen = try {
    val p = s.split(":")
    when (p[0]) {
        "editor" -> Screen.Editor(p.getOrNull(1)?.toLongOrNull())
        "records" -> Screen.Records(p[1].toLong())
        "form" -> Screen.Form(p[1].toLong(), p.getOrNull(2)?.toLongOrNull())
        else -> Screen.Home
    }
} catch (e: Exception) {
    Screen.Home
}

private val ScreenSaver = Saver<Screen, String>(save = { it.encode() }, restore = { decodeScreen(it) })

@Composable
fun App(db: Db) {
    var screen by rememberSaveable(stateSaver = ScreenSaver) { mutableStateOf<Screen>(Screen.Home) }
    var ver by remember { mutableIntStateOf(0) } // bumped after every change so that lists reload
    val go: (Screen) -> Unit = { screen = it }
    val changed: () -> Unit = { ver++ }

    // Editor and form register their own (higher priority) back handlers.
    BackHandler(screen != Screen.Home) { screen = Screen.Home }

    when (val s = screen) {
        Screen.Home -> HomeScreen(db, ver, go, changed)

        is Screen.Editor -> {
            val t = remember(s.tid, ver) { s.tid?.let { db.table(it) } }
            if (s.tid != null && t == null) {
                LaunchedEffect(Unit) { screen = Screen.Home }
            } else {
                TableEditorScreen(
                    db, t,
                    back = { screen = if (t != null) Screen.Records(t.id) else Screen.Home }
                ) { savedId -> ver++; screen = if (savedId != null) Screen.Records(savedId) else Screen.Home }
            }
        }

        is Screen.Records -> {
            val t = remember(s.tid, ver) { db.table(s.tid) }
            if (t == null) LaunchedEffect(Unit) { screen = Screen.Home }
            else {
                LaunchedEffect(t.id) { db.markOpened(t.id) } // feeds the "Recently opened" group
                RecordsScreen(db, t, ver, changed, go)
            }
        }

        is Screen.Form -> {
            val t = remember(s.tid) { db.table(s.tid) }
            if (t == null) LaunchedEffect(Unit) { screen = Screen.Home }
            else FormScreen(db, t, s.rid) { ver++; screen = Screen.Records(t.id) }
        }
    }
}

// ---------- theme ----------

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Makes status bar icons dark or light so they stay readable on the current header colour. */
@Composable
fun StatusBarIcons(darkIcons: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = darkIcons
    }
}

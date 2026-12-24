package eu.belgium.perevoznyk.mydb

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private val SIDE_PADDING = 16.dp
private const val MAX_GROUP = 5 // favorites and recently opened tables shown at the top
private const val RECENT_MIN_TABLES = 10 // the "Recently opened" group appears only with more tables than this

@Composable
fun HomeScreen(db: Db, ver: Int, go: (Screen) -> Unit, changed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tables = remember(ver) { db.tables() }
    var del by remember { mutableStateOf<Tbl?>(null) }
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) } // message while a long job runs
    var confirmRestore by rememberSaveable { mutableStateOf(false) }
    val headerColor = MaterialTheme.colorScheme.primary
    val fg = MaterialTheme.colorScheme.onPrimary

    val importNew = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            // (table id, record count) or null when the file cannot be read
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val rows = parseCsv(readCsvText(ctx, uri))
                    if (rows.isEmpty()) null else {
                        val headers = rows[0].mapIndexed { i, h -> h.trim().ifEmpty { "Column ${i + 1}" } }
                        val name = displayName(ctx, uri).ifBlank { "Imported table" }
                        db.createTableFromCsv(name, headers, rows.drop(1)) to rows.size - 1
                    }
                }.getOrNull()
            }
            if (result == null) {
                toast(ctx, "Could not read data from this file")
            } else {
                changed()
                go(Screen.Records(result.first))
                toast(ctx, "Imported ${result.second} records")
            }
        }
    }

    val backupFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = "Creating backup…"
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { writeBackup(ctx, db, it) } }.isSuccess
            }
            busy = null
            toast(ctx, if (ok) "Backup saved" else "Could not write the backup file")
        }
    }

    val restoreFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = "Restoring…"
            val result = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)!!.use { restoreBackup(ctx, db, it) } }
            }
            busy = null
            result.onSuccess { s ->
                changed()
                toast(ctx, "Restored ${s.tables} tables, ${s.records} records and ${s.files} files")
            }.onFailure { e ->
                toast(ctx, (e as? BackupException)?.message ?: "Could not read the backup file")
            }
        }
    }

    val importTableFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = "Importing…"
            val result = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)!!.use { importTables(ctx, db, it) } }
            }
            busy = null
            result.onSuccess { stats ->
                changed()
                if (stats.lastTableId >= 0) go(Screen.Records(stats.lastTableId))
                toast(ctx, importMessage(stats))
            }.onFailure { e ->
                toast(ctx, (e as? BackupException)?.message ?: "Could not read the file")
            }
        }
    }

    val pdfFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch {
            busy = "Creating PDF…"
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val sections = db.tables().map { t -> PdfSection(t, db.fields(t.id), db.records(t.id).asReversed()) }
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { writePdf(sections, it) }
                }.isSuccess
            }
            busy = null
            toast(ctx, if (ok) "PDF report saved" else "Could not create the PDF")
        }
    }

    StatusBarIcons(headerColor.luminance() > 0.5f)
    Scaffold(
        topBar = {
            // Compact colourful header: icon + title on one line
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
                    .background(headerColor)
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppLogo(40.dp) // same artwork as the launcher icon
                Spacer(Modifier.width(12.dp))
                Text(
                    "My Tables", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, color = fg, maxLines = 1
                )
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More", tint = fg) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Import CSV as new table") },
                            onClick = { menu = false; importNew.launch(arrayOf("*/*")) }
                        )
                        DropdownMenuItem(
                            text = { Text("Import table file") },
                            onClick = { menu = false; importTableFile.launch(arrayOf("application/json", "*/*")) }
                        )
                        DropdownMenuItem(
                            text = { Text("PDF report (all tables)") },
                            onClick = { menu = false; pdfFile.launch("my-database-report-${LocalDate.now()}.pdf") }
                        )
                        DropdownMenuItem(
                            text = { Text("Backup (JSON)") },
                            onClick = { menu = false; backupFile.launch("my-database-backup-${LocalDate.now()}.json") }
                        )
                        DropdownMenuItem(
                            text = { Text("Restore from backup") },
                            onClick = { menu = false; confirmRestore = true }
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { go(Screen.Editor(null)) },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("New table") }
            )
        }
    ) { pad ->
        if (tables.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text(
                    "No tables yet.\nTap “New table” to create one,\nor import a CSV file from the ⋮ menu.",
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(SIDE_PADDING)
                )
            }
        } else {
            val favoriteCount = tables.count { it.favorite }
            val favorites = tables.filter { it.favorite }.take(MAX_GROUP)
            val recent = if (tables.size > RECENT_MIN_TABLES) {
                tables.filter { it.lastOpened > 0 }.sortedByDescending { it.lastOpened }.take(MAX_GROUP)
            } else emptyList()
            val open: (Tbl) -> Unit = { go(Screen.Records(it.id)) }
            val toggleFavorite: (Tbl) -> Unit = { t ->
                if (!t.favorite && favoriteCount >= MAX_GROUP) {
                    toast(ctx, "You can have up to $MAX_GROUP favorite tables. Remove one first.")
                } else {
                    db.setFavorite(t.id, !t.favorite)
                    changed()
                }
            }
            val ask: (Tbl) -> Unit = { del = it }
            CenteredContent(pad) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(SIDE_PADDING, 8.dp, SIDE_PADDING, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (favorites.isNotEmpty()) {
                        item(key = "h-fav") { GroupHeader("Favorites") }
                        items(favorites, key = { "fav-${it.id}" }) { t -> TableCard(t, open, toggleFavorite, ask) }
                    }
                    if (recent.isNotEmpty()) {
                        item(key = "h-recent") { GroupHeader("Recently opened") }
                        items(recent, key = { "recent-${it.id}" }) { t -> TableCard(t, open, toggleFavorite, ask) }
                    }
                    if (favorites.isNotEmpty() || recent.isNotEmpty()) item(key = "h-all") { GroupHeader("All tables") }
                    items(tables, key = { "all-${it.id}" }) { t -> TableCard(t, open, toggleFavorite, ask) }
                }
            }
        }
    }

    del?.let { t ->
        AlertDialog(
            onDismissRequest = { del = null },
            title = { Text("Delete table?") },
            text = { Text("“${t.name}” and all its records will be deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    db.deleteTable(t.id).forEach { deleteAttachment(ctx, it) }
                    deleteIcon(ctx, t.icon)
                    del = null
                    changed()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { del = null }) { Text("Cancel") } }
        )
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore from backup?") },
            text = { Text("All current tables, records and photos are replaced by the content of the backup file.") },
            confirmButton = {
                TextButton(onClick = { confirmRestore = false; restoreFile.launch(arrayOf("application/json", "*/*")) }) {
                    Text("Choose file")
                }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } }
        )
    }

    busy?.let { message ->
        AlertDialog(
            onDismissRequest = {}, // cannot be dismissed while the job runs
            confirmButton = {},
            title = { Text(message) },
            text = { CircularProgressIndicator() }
        )
    }
}

@Composable
private fun GroupHeader(title: String) {
    Text(
        title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp)
    )
}

@Composable
private fun TableCard(t: Tbl, onOpen: (Tbl) -> Unit, onFavorite: (Tbl) -> Unit, onDelete: (Tbl) -> Unit) {
    Card(
        onClick = { onOpen(t) },
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TableIcon(t, 44.dp)
            Spacer(Modifier.width(16.dp))
            Text(t.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = { onFavorite(t) }) {
                Icon(
                    Icons.Default.Star,
                    if (t.favorite) "Remove from favorites" else "Add to favorites",
                    tint = if (t.favorite) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                )
            }
            IconButton(onClick = { onDelete(t) }) { Icon(Icons.Default.Delete, "Delete table") }
        }
    }
}

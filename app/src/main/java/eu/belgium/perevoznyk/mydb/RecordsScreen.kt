package eu.belgium.perevoznyk.mydb

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsScreen(db: Db, t: Tbl, ver: Int, changed: () -> Unit, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = t.accent()
    val fg = onAccent(accent)
    val fields = remember(t.id, ver) { db.fields(t.id) }
    val recs = remember(t.id, ver) { db.records(t.id) }
    var q by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }

    // Search looks at text values only (not at photo file names).
    val searchable = remember(fields) { fields.filter { it.type !in FieldType.NON_SEARCHABLE } }
    val shown = remember(recs, q, searchable) {
        if (q.isBlank()) recs
        else recs.filter { r ->
            searchable.any { f ->
                val v = r.values[f.id].orEmpty()
                // search the stored text and the text as shown (for example dates as dd.mm.yyyy)
                v.contains(q, ignoreCase = true) || displayValue(f, v).contains(q, ignoreCase = true)
            }
        }
    }

    // Sort order, remembered for each table
    var sortKey by rememberSaveable(t.id) { mutableStateOf(Settings.sort(ctx, t.id)) }
    var showSort by rememberSaveable { mutableStateOf(false) }
    val order = parseSort(sortKey)
    val sorted = remember(shown, fields, sortKey) { sortRecords(shown, fields, parseSort(sortKey)) }

    // CSV export is a backup: it always contains every record, whatever the search says.
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(toCsv(fields, recs).toByteArray()) } != null
                }.getOrDefault(false)
            }
            if (!ok) toast(ctx, "Could not write the file")
        }
    }

    val pdfFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { writePdf(listOf(PdfSection(t, fields, sorted)), it) }
                }.isSuccess
            }
            toast(ctx, if (ok) "PDF report saved" else "Could not create the PDF")
        }
    }

    // A table file contains the structure (fields, types, options), colour, icon, all records and photos.
    val exportTable = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { writeTableFile(ctx, db, t, it) } }.isSuccess
            }
            toast(ctx, if (ok) "Table exported" else "Could not write the file")
        }
    }

    // Importing adds a new table (it never changes the current one).
    val importTable = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)!!.use { importTables(ctx, db, it) } }
            }
            result.onSuccess { stats ->
                changed()
                if (stats.lastTableId >= 0) go(Screen.Records(stats.lastTableId))
                toast(ctx, importMessage(stats))
            }.onFailure { e ->
                toast(ctx, (e as? BackupException)?.message ?: "Could not read the file")
            }
        }
    }

    val importCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            // Number of imported records, -1 = unreadable file, -2 = no column matches
            val n = withContext(Dispatchers.IO) {
                runCatching {
                    val rows = parseCsv(readCsvText(ctx, uri))
                    if (rows.size < 2) return@runCatching -1
                    val header = rows[0].map { it.trim().lowercase() }
                    val columns = header.map { h ->
                        fields.firstOrNull { !FieldType.isFile(it.type) && it.name.trim().lowercase() == h }
                    }
                    val fids = columns.map { it?.id }
                    val types = columns.map { it?.type }
                    val data = rows.drop(1).map { row ->
                        row.mapIndexed { i, v -> normalizeImport(types.getOrNull(i), v) }
                    }
                    if (fids.all { it == null }) -2 else db.importCsvRows(t.id, fids, data)
                }.getOrDefault(-1)
            }
            when {
                n == -1 -> toast(ctx, "No data rows found in this file")
                n == -2 -> toast(ctx, "No column names match the fields of this table")
                else -> { changed(); toast(ctx, "Imported $n records") }
            }
        }
    }

    if (showSort) {
        val currentField = fields.firstOrNull { it.id == order.fieldId }
        val (ascLabel, descLabel) = sortDirectionLabels(currentField)
        // Changing what is sorted by resets the direction to a sensible default for it
        fun choose(fieldId: Long?, ascending: Boolean) {
            val key = SortOrder(fieldId, ascending).encode()
            sortKey = key
            Settings.setSort(ctx, t.id, key)
        }
        AlertDialog(
            onDismissRequest = { showSort = false },
            title = { Text("Sort records") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Sort by", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    SortChoice("Date added", order.fieldId == null) { choose(null, false) }
                    fields.filter { it.type !in NOT_SORTABLE }.forEach { f ->
                        SortChoice(f.name, order.fieldId == f.id) { choose(f.id, true) }
                    }
                    Text(
                        "Order", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                    SortChoice(ascLabel, order.ascending) { choose(order.fieldId, true) }
                    SortChoice(descLabel, !order.ascending) { choose(order.fieldId, false) }
                }
            },
            confirmButton = { TextButton(onClick = { showSort = false }) { Text("Done") } }
        )
    }

    StatusBarIcons(accent.luminance() > 0.5f)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { go(Screen.Home) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Edit table") }, onClick = { menu = false; go(Screen.Editor(t.id)) })
                        DropdownMenuItem(text = { Text("Import CSV") }, onClick = { menu = false; importCsv.launch(arrayOf("*/*")) })
                        DropdownMenuItem(
                            text = { Text("Export CSV") },
                            onClick = { menu = false; export.launch(safeFileName(t.name) + ".csv") }
                        )
                        DropdownMenuItem(
                            text = { Text("Import table (new table)") },
                            onClick = { menu = false; importTable.launch(arrayOf("application/json", "*/*")) }
                        )
                        DropdownMenuItem(
                            text = { Text("Export table") },
                            onClick = { menu = false; exportTable.launch(safeFileName(t.name) + ".table.json") }
                        )
                        DropdownMenuItem(
                            text = { Text("PDF report") },
                            onClick = { menu = false; pdfFile.launch(safeFileName(t.name) + ".pdf") }
                        )
                        DropdownMenuItem(
                            text = { Text("Print") },
                            onClick = {
                                menu = false
                                scope.launch {
                                    val html = withContext(Dispatchers.IO) { tableToHtml(ctx, t, fields, sorted) }
                                    printHtml(ctx, t.name, html)
                                }
                            }
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = accent, titleContentColor = fg,
                    navigationIconContentColor = fg, actionIconContentColor = fg
                )
            )
        },
        bottomBar = { AppBottomBar(Tab.Tables, go) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { go(Screen.Form(t.id, null)) }, containerColor = accent, contentColor = fg
            ) { Icon(Icons.Default.Add, "Add record") }
        }
    ) { pad ->
        CenteredContent(pad) {
            OutlinedTextField(
                value = q, onValueChange = { q = it }, placeholder = { Text("Search") },
                singleLine = true, shape = RoundedCornerShape(28.dp),
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Default.Clear, "Clear search") } },
                modifier = Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 4.dp)
            )
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${shown.size} record${if (shown.size == 1) "" else "s"}", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { showSort = true }) { Text("Sort: " + describeSort(order, fields)) }
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(sorted, key = { it.id }) { r ->
                    val img = fields.firstOrNull { FieldType.isPhoto(it.type) }?.let { fileNames(r.values[it.id].orEmpty()).firstOrNull() }.orEmpty()
                    val previews = fields.filter { !FieldType.isPhoto(it.type) }
                        .map { f -> f to previewText(f, r.values[f.id]) }.filter { it.second != null }
                    val titleEntry = previews.firstOrNull { it.first.type !in FieldType.NOT_A_TITLE }
                    val title = titleEntry?.second ?: "(empty)"
                    val details = previews.filter { it !== titleEntry }.map { it.second }
                    Card(
                        onClick = { go(Screen.Form(t.id, r.id)) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (img.isNotEmpty()) {
                                Thumb(img, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)), ContentScale.Crop, 8)
                                Spacer(Modifier.width(12.dp))
                            }
                            Column {
                                Text(
                                    title, style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                if (details.isNotEmpty()) Text(
                                    details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SortChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(10.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

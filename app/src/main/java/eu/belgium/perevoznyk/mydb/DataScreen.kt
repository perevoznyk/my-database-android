package eu.belgium.perevoznyk.mydb

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Import, reports and backups of the whole database (the table menu has the same for a single table). */
@Composable
fun DataScreen(db: Db, changed: () -> Unit, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) } // message while a long job runs
    var confirmRestore by rememberSaveable { mutableStateOf(false) }
    var choosingTemplateTable by rememberSaveable { mutableStateOf(false) }
    var templateTableId by rememberSaveable { mutableStateOf(-1L) } // the table being saved as a template

    val saveTemplate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val table = db.table(templateTableId)
        if (uri != null && table != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { writeTemplateFile(ctx, db, table, it) } }.isSuccess
            }
            toast(ctx, if (ok) "Template saved" else "Could not write the file")
        }
    }

    // Creates an empty table from a template (or from any table file; its records are ignored).
    val useTemplate = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)!!.use { importTables(ctx, db, it, definitionOnly = true) }
                }
            }
            result.onSuccess { stats ->
                changed()
                if (stats.lastTableId >= 0) {
                    go(Screen.Records(stats.lastTableId))
                    toast(ctx, "Table created from the template")
                } else {
                    toast(ctx, "This file contains no table")
                }
            }.onFailure { e ->
                toast(ctx, (e as? BackupException)?.message ?: "Could not read the file")
            }
        }
    }

    val importCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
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

    Scaffold(
        topBar = { AppHeader("Data") },
        bottomBar = { AppBottomBar(Tab.Data, go) }
    ) { pad ->
        FormColumn(pad) {
            SectionTitle("Import")
            ActionCard(Icons.Default.Add, "Import CSV as a new table", "Create a table from a spreadsheet file (CSV).") {
                importCsv.launch(arrayOf("*/*"))
            }
            ActionCard(Icons.Default.Add, "Import a table file", "Add a table that was exported from this app, with its photos.") {
                importTableFile.launch(arrayOf("application/json", "*/*"))
            }

            SectionTitle("Templates")
            ActionCard(Icons.Default.Share, "Save a table as a template", "Save only the design of a table (fields, colour, icon), without its records.") {
                if (db.tables().isEmpty()) {
                    toast(ctx, "There are no tables yet")
                } else {
                    choosingTemplateTable = true
                }
            }
            ActionCard(Icons.Default.Add, "Create a table from a template", "Make a new, empty table from a saved design.") {
                useTemplate.launch(arrayOf("application/json", "*/*"))
            }

            SectionTitle("Reports")
            ActionCard(Icons.Default.Share, "PDF report of all tables", "One PDF with every table and its records.") {
                pdfFile.launch("my-database-report-${LocalDate.now()}.pdf")
            }

            SectionTitle("Backup")
            ActionCard(Icons.Default.Share, "Back up everything", "Save all tables, records, photos and files in one file (JSON).") {
                backupFile.launch("my-database-backup-${LocalDate.now()}.json")
            }
            ActionCard(Icons.Default.Refresh, "Restore from a backup", "Replace all current data with the content of a backup file.") {
                confirmRestore = true
            }
            Text(
                "Tip: to export, print or share a single table, open it and use its ⋮ menu.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }

    if (choosingTemplateTable) {
        AlertDialog(
            onDismissRequest = { choosingTemplateTable = false },
            title = { Text("Save which table?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    db.tables().forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                choosingTemplateTable = false
                                templateTableId = t.id
                                saveTemplate.launch(safeFileName(t.name) + ".template.json")
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TableIcon(t, 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(t.name, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingTemplateTable = false }) { Text("Cancel") } }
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
private fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp)
    )
}

@Composable
private fun ActionCard(icon: ImageVector, title: String, text: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(text) },
            leadingContent = { Icon(icon, null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        )
    }
}

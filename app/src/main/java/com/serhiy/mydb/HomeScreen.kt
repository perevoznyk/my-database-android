package com.serhiy.mydb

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
import androidx.compose.material.icons.automirrored.filled.List as ListIcon
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SIDE_PADDING = 16.dp

@Composable
fun HomeScreen(db: Db, ver: Int, go: (Screen) -> Unit, changed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tables = remember(ver) { db.tables() }
    var del by remember { mutableStateOf<Tbl?>(null) }
    var menu by remember { mutableStateOf(false) }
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
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(fg.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Filled.ListIcon, null, tint = fg, modifier = Modifier.size(24.dp))
                }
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
            CenteredContent(pad) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(SIDE_PADDING, 8.dp, SIDE_PADDING, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(tables, key = { it.id }) { t ->
                        Card(
                            onClick = { go(Screen.Records(t.id)) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                TableIcon(t, 44.dp)
                                Spacer(Modifier.width(16.dp))
                                Text(t.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                IconButton(onClick = { del = t }) { Icon(Icons.Default.Delete, "Delete table") }
                            }
                        }
                    }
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
                    db.deleteTable(t.id).forEach { deleteImage(ctx, it) }
                    deleteIcon(ctx, t.icon)
                    del = null
                    changed()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { del = null }) { Text("Cancel") } }
        )
    }
}

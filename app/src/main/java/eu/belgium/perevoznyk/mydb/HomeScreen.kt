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
    val tables = remember(ver) { db.tables() }
    var del by remember { mutableStateOf<Tbl?>(null) }

    Scaffold(
        topBar = { AppHeader("My Tables") },
        bottomBar = { AppBottomBar(Tab.Tables, go) },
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
                    "No tables yet.\nTap “New table” to create one,\nor import data on the Data tab.",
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

package eu.belgium.perevoznyk.mydb

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Editable copy of a field while the table editor is open. origType = type before editing (null for new fields). */
data class FieldDraft(
    val id: Long?, val name: String, val type: String, val origType: String? = null,
    val opts: List<String> = emptyList()
)

/** Only the settings that belong to the type are saved (choices, currency, days before). */
private fun FieldDraft.toSpec() = FieldSpec(
    id, name.trim(), type,
    when {
        type in FieldType.OPTION_TYPES -> opts.map { it.trim().replace(";", ",") }.filter { it.isNotEmpty() }
        type == FieldType.PRICE -> listOf(opts.firstOrNull().orEmpty().trim()).filter { it.isNotEmpty() }
        type == FieldType.REMINDER -> listOf((opts.firstOrNull().orEmpty().toIntOrNull() ?: 0).toString())
        else -> emptyList()
    }
)

/** Keeps the drafts when the activity is recreated (rotation, window resize, process death). */
private val DraftsSaver = listSaver<SnapshotStateList<FieldDraft>, String>(
    save = { list ->
        list.map { d ->
            JSONObject()
                .put("id", d.id ?: JSONObject.NULL)
                .put("name", d.name)
                .put("type", d.type)
                .put("orig", d.origType ?: JSONObject.NULL)
                .put("opts", JSONArray(d.opts))
                .toString()
        }
    },
    restore = { saved ->
        mutableStateListOf<FieldDraft>().also { out ->
            saved.forEach { json ->
                val o = JSONObject(json)
                val opts = o.getJSONArray("opts")
                out.add(
                    FieldDraft(
                        id = if (o.isNull("id")) null else o.getLong("id"),
                        name = o.getString("name"),
                        type = o.getString("type"),
                        origType = if (o.isNull("orig")) null else o.getString("orig"),
                        opts = List(opts.length()) { opts.getString(it) }
                    )
                )
            }
        }
    }
)

/** Create ([editing] = null) or edit a table. [done] gets the id of the edited table, or null for a new table. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TableEditorScreen(db: Db, editing: Tbl?, back: () -> Unit, done: (Long?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val original = editing?.icon.orEmpty()

    var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name ?: "") }
    var color by rememberSaveable(editing?.id) {
        mutableIntStateOf(editing?.let { if (it.color == 0) DEFAULT_COLOR else it.color } ?: DEFAULT_COLOR)
    }
    var icon by rememberSaveable(editing?.id) { mutableStateOf(original) }
    val fields = rememberSaveable(editing?.id, saver = DraftsSaver) {
        mutableStateListOf<FieldDraft>().apply {
            if (editing != null) addAll(db.fields(editing.id).map { FieldDraft(it.id, it.name, it.type, it.type, it.opts) })
            else add(FieldDraft(null, "", FieldType.TEXT))
        }
    }
    var removeAsk by rememberSaveable { mutableStateOf<Int?>(null) }
    // The field whose type is being chosen on the separate "Field type" screen (null = editor is shown)
    var pickingFor by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingType by rememberSaveable { mutableStateOf("") }

    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val newIcon = withContext(Dispatchers.IO) { importIcon(ctx, uri) }
            if (newIcon == null) toast(ctx, "Could not read this image") else {
                if (icon != original) deleteIcon(ctx, icon) // an unsaved icon that is being replaced
                icon = newIcon
            }
        }
    }
    val cancel = {
        if (icon != original) deleteIcon(ctx, icon) // discard an icon picked in this session
        back()
    }
    BackHandler { cancel() }
    BackHandler(enabled = pickingFor != null) { pickingFor = null } // "<" on the type screen: no change

    val valid = name.isNotBlank() && fields.any { it.name.isNotBlank() } &&
        fields.none { it.id != null && it.name.isBlank() }

    fun save() {
        if (!valid) return
        val specs = fields.filter { it.name.isNotBlank() }.map { it.toSpec() }
        if (editing == null) {
            db.addTable(name.trim(), color, icon, specs)
            done(null)
        } else {
            db.updateTable(editing.id, name.trim(), color, icon, specs).forEach { deleteAttachment(ctx, it) }
            if (original != icon) deleteIcon(ctx, original)
            done(editing.id)
        }
    }

    fun swap(a: Int, b: Int) {
        val x = fields[a]; fields[a] = fields[b]; fields[b] = x
    }

    val picking = pickingFor
    if (picking != null && picking in fields.indices) {
        val d = fields[picking]
        FieldTypePicker(
            fieldName = d.name, origType = d.origType, pending = pendingType,
            onPending = { pendingType = it },
            onBack = { pickingFor = null },
            onSelect = { ty ->
                if (ty != d.type) fields[picking] = d.copy(type = ty, opts = FieldType.defaultOpts(d.type, ty, d.opts))
                pickingFor = null
            }
        )
        return
    }

    StatusBarIcons(!LocalAppDark.current)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (editing == null) "New table" else "Edit table") },
                navigationIcon = { IconButton(onClick = { cancel() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { save() },
                containerColor = if (valid) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                icon = { Icon(Icons.Default.Check, null) },
                text = { Text("Save") }
            )
        }
    ) { pad ->
        FormColumn(pad) {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("Table name") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )

            Text("Table icon", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TableIcon(Tbl(0, name.ifBlank { "?" }, color, icon), 64.dp)
                Spacer(Modifier.width(16.dp))
                FilledTonalButton(onClick = {
                    iconPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (icon.isEmpty()) "Choose image" else "Change image") }
                if (icon.isNotEmpty()) TextButton(onClick = {
                    if (icon != original) deleteIcon(ctx, icon)
                    icon = ""
                }) { Text("Remove") }
            }

            Text("Header colour", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(color)).padding(20.dp)) {
                Text(
                    name.ifBlank { "Table name" }, style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, color = onAccent(Color(color))
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PALETTE.chunked(5).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { c ->
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).background(Color(c)).clickable { color = c },
                                contentAlignment = Alignment.Center
                            ) {
                                if (c == color) Icon(Icons.Default.Check, "Selected", tint = Color.White)
                            }
                        }
                    }
                }
            }

            Text("Fields", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            if (editing != null) Text(
                "Existing fields can be renamed or removed. Text-like types (Text, Note, Number, Price, Choices, Phone, Email, Location, Barcode) can be switched into each other, Date and Date + reminder too, and a Photo can become Photos. Other types are fixed.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            fields.forEachIndexed { i, d ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Field ${i + 1}", Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            IconButton(enabled = i > 0, onClick = { swap(i, i - 1) }) {
                                Icon(Icons.Default.KeyboardArrowUp, "Move up")
                            }
                            IconButton(enabled = i < fields.size - 1, onClick = { swap(i, i + 1) }) {
                                Icon(Icons.Default.KeyboardArrowDown, "Move down")
                            }
                            if (fields.size > 1) IconButton(onClick = { if (d.id != null) removeAsk = i else fields.removeAt(i) }) {
                                Icon(Icons.Default.Close, "Remove field")
                            }
                        }
                        OutlinedTextField(
                            value = d.name, onValueChange = { fields[i] = d.copy(name = it) },
                            label = { Text("Field name") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .clickable { pendingType = d.type; pickingFor = i }
                                .padding(horizontal = 4.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Field type", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                FieldType.label(d.type), style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        when {
                            d.type in FieldType.OPTION_TYPES -> OptionsEditor(d.opts) { fields[i] = d.copy(opts = it) }
                            d.type == FieldType.PRICE -> OutlinedTextField(
                                value = d.opts.firstOrNull().orEmpty(),
                                onValueChange = { fields[i] = d.copy(opts = listOf(it.take(4))) },
                                label = { Text("Currency, for example € or USD") },
                                singleLine = true, modifier = Modifier.fillMaxWidth()
                            )
                            d.type == FieldType.REMINDER -> OutlinedTextField(
                                value = d.opts.firstOrNull().orEmpty(),
                                onValueChange = { v -> fields[i] = d.copy(opts = listOf(v.filter { c -> c in '0'..'9' }.take(3))) },
                                label = { Text("Notify this many days before (0 = on the day)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            else -> Unit
                        }
                    }
                }
            }
            TextButton(onClick = { fields.add(FieldDraft(null, "", FieldType.TEXT)) }) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add field")
            }
            Spacer(Modifier.height(72.dp))
        }
    }

    removeAsk?.let { i ->
        AlertDialog(
            onDismissRequest = { removeAsk = null },
            title = { Text("Remove field?") },
            text = { Text("“${fields.getOrNull(i)?.name.orEmpty()}” and all its data will be deleted when you save.") },
            confirmButton = {
                TextButton(onClick = { if (i < fields.size) fields.removeAt(i); removeAsk = null }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removeAsk = null }) { Text("Cancel") } }
        )
    }
}

/** Editor for the predefined values of a "Selection" field. */
@Composable
private fun OptionsEditor(opts: List<String>, onChange: (List<String>) -> Unit) {
    var menuFor by remember { mutableStateOf<Int?>(null) }
    Text("Options", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    opts.forEachIndexed { j, o ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = o, onValueChange = { v -> onChange(opts.toMutableList().also { it[j] = v }) },
                singleLine = true, label = { Text("Option ${j + 1}") }, modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(onClick = { menuFor = j }) { Icon(Icons.Default.MoreVert, "Option menu") }
                DropdownMenu(expanded = menuFor == j, onDismissRequest = { menuFor = null }) {
                    DropdownMenuItem(
                        text = { Text("Move up") }, enabled = j > 0,
                        onClick = { menuFor = null; onChange(opts.toMutableList().also { java.util.Collections.swap(it, j, j - 1) }) }
                    )
                    DropdownMenuItem(
                        text = { Text("Move down") }, enabled = j < opts.size - 1,
                        onClick = { menuFor = null; onChange(opts.toMutableList().also { java.util.Collections.swap(it, j, j + 1) }) }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = { menuFor = null; onChange(opts.toMutableList().also { it.removeAt(j) }) }
                    )
                }
            }
        }
    }
    TextButton(onClick = { onChange(opts + "") }) {
        Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add option")
    }
}

/** Separate screen with the list of field types. "<" goes back without a change, "Select" applies the choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FieldTypePicker(
    fieldName: String, origType: String?, pending: String,
    onPending: (String) -> Unit, onBack: () -> Unit, onSelect: (String) -> Unit
) {
    StatusBarIcons(!LocalAppDark.current)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Field type") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onSelect(pending) },
                icon = { Icon(Icons.Default.Check, null) },
                text = { Text("Select") }
            )
        }
    ) { pad ->
        FormColumn(pad) {
            Text(
                if (fieldName.isBlank()) "What will this field contain?" else "What will “$fieldName” contain?",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FieldType.ALL.forEach { ty ->
                val locked = origType != null && ty != origType && !FieldType.canSwitch(origType, ty)
                val selected = ty == pending
                Card(
                    onClick = { onPending(ty) },
                    enabled = !locked,
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp), enabled = !locked)
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(FieldType.label(ty), style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (locked) "Cannot be changed for an existing field" else FieldType.description(ty),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
    }
}

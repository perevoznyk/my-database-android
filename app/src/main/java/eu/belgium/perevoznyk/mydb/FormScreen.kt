package eu.belgium.perevoznyk.mydb

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the typed values when the activity is recreated (rotation, window resize, process death). */
private val ValuesSaver = listSaver<SnapshotStateMap<Long, String>, String>(
    save = { m -> m.flatMap { listOf(it.key.toString(), it.value) } },
    restore = { l ->
        mutableStateMapOf<Long, String>().also { m -> l.chunked(2).forEach { m[it[0].toLong()] = it[1] } }
    }
)

/** View, create ([rid] = null) or edit one record. [done] is called after saving, discarding or deleting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormScreen(db: Db, t: Tbl, rid: Long?, done: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = t.accent()
    val fg = onAccent(accent)
    val fields = remember(t.id) { db.fields(t.id) }

    // Values as stored when the form was opened (used to detect changes and to clean up photo files).
    val initial = rememberSaveable(t.id, rid) {
        HashMap<Long, String>().also { if (rid != null) it.putAll(db.recordValues(rid)) }
    }
    val vals = rememberSaveable(t.id, rid, saver = ValuesSaver) {
        mutableStateMapOf<Long, String>().apply { putAll(initial) }
    }
    var pickFor by rememberSaveable { mutableLongStateOf(-1L) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val dirty = fields.any { vals[it.id].orEmpty() != initial[it.id].orEmpty() }
    val photoFields = fields.filter { it.type == FieldType.IMAGE }

    /** Replaces a photo; a photo that was added in this session and is now replaced is deleted at once. */
    fun setPhoto(fid: Long, name: String) {
        val current = vals[fid].orEmpty()
        if (current.isNotEmpty() && current != initial[fid].orEmpty()) deleteImage(ctx, current)
        vals[fid] = name
    }

    fun save() {
        val values = fields.associate { it.id to vals[it.id].orEmpty() }
        db.saveRecord(t.id, rid, values)
        photoFields.forEach { f ->
            val old = initial[f.id].orEmpty()
            if (old.isNotEmpty() && old != values[f.id]) deleteImage(ctx, old)
        }
        done()
    }

    fun discard() {
        photoFields.forEach { f ->
            val current = vals[f.id].orEmpty()
            if (current.isNotEmpty() && current != initial[f.id].orEmpty()) deleteImage(ctx, current)
        }
        done()
    }

    fun leave() {
        if (dirty) confirmDiscard = true else done()
    }

    BackHandler { leave() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val fid = pickFor
        if (uri != null && fid >= 0) scope.launch {
            val name = withContext(Dispatchers.IO) { importPhoto(ctx, uri) }
            if (name == null) toast(ctx, "Could not read this image") else setPhoto(fid, name)
        }
    }

    StatusBarIcons(accent.luminance() > 0.5f)
    Scaffold(
        topBar = {
            // Header: table colour background + big table title
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
                    .background(accent)
                    .statusBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = fg) }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { shareText(ctx, recordSubject(t, fields, vals), recordAsText(t, fields, vals)) }) {
                        Icon(Icons.Default.Share, "Share as text", tint = fg)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More", tint = fg) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Print") },
                                onClick = {
                                    menu = false
                                    scope.launch {
                                        val html = withContext(Dispatchers.IO) { recordToHtml(ctx, t, fields, vals.toMap()) }
                                        printHtml(ctx, t.name, html)
                                    }
                                }
                            )
                            if (rid != null) DropdownMenuItem(
                                text = { Text("Delete") },
                                onClick = { menu = false; confirmDelete = true }
                            )
                        }
                    }
                }
                Text(
                    if (rid == null) "NEW RECORD" else "RECORD",
                    style = MaterialTheme.typography.labelLarge, color = fg.copy(alpha = 0.8f),
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
                Text(
                    t.name, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                    color = fg, modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { save() },
                containerColor = accent, contentColor = fg,
                icon = { Icon(Icons.Default.Check, null) }, text = { Text("Save") }
            )
        }
    ) { pad ->
        FormColumn(pad) {
            fields.forEach { f ->
                val v = vals[f.id].orEmpty()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        FieldInput(
                            f, v,
                            onChange = { vals[f.id] = it },
                            onChoosePhoto = {
                                pickFor = f.id
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onRemovePhoto = { setPhoto(f.id, "") }
                        )
                    }
                    if (f.type != FieldType.IMAGE && f.type != FieldType.BOOLEAN && v.isNotEmpty()) {
                        IconButton(onClick = { copyToClipboard(ctx, f.name, v) }) { Icon(CopyIcon, "Copy ${f.name}") }
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
    }

    if (confirmDelete && rid != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this record?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    db.deleteRecord(rid).forEach { deleteImage(ctx, it) }
                    done()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("Your changes to this record have not been saved.") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; discard() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } }
        )
    }
}

/** The input control for one field, chosen by the field type. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FieldInput(
    f: Fld, v: String, onChange: (String) -> Unit, onChoosePhoto: () -> Unit, onRemovePhoto: () -> Unit
) {
    val ctx = LocalContext.current
    when (f.type) {
        FieldType.IMAGE -> OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(f.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (v.isNotEmpty()) Thumb(
                    v, Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(max = 280.dp).clip(RoundedCornerShape(12.dp)),
                    ContentScale.Fit, 2
                )
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = onChoosePhoto) {
                        Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp))
                        Text(if (v.isEmpty()) "Choose photo" else "Change photo")
                    }
                    if (v.isNotEmpty()) TextButton(onClick = onRemovePhoto) { Text("Remove") }
                }
            }
        }

        FieldType.DATE -> OutlinedCard(onClick = { pickDate(ctx, v, onChange) }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        v.ifEmpty { "Select date" }, style = MaterialTheme.typography.bodyLarge,
                        color = if (v.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }
                if (v.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Clear date") }
                Icon(Icons.Default.DateRange, null)
            }
        }

        FieldType.TIME -> OutlinedCard(onClick = { pickTime(ctx, v, onChange) }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        v.ifEmpty { "Select time" }, style = MaterialTheme.typography.bodyLarge,
                        color = if (v.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }
                if (v.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Clear time") }
                Icon(ClockIcon, null)
            }
        }

        FieldType.BOOLEAN -> OutlinedCard(
            onClick = { onChange(if (v == "true") "" else "true") },
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = v == "true", onCheckedChange = { onChange(if (it) "true" else "") })
                Text(f.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            }
        }

        FieldType.LINK -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            trailingIcon = { if (v.isNotBlank()) TextButton(onClick = { openLink(ctx, v) }) { Text("Open") } }
        )

        FieldType.NUMBER -> OutlinedTextField(
            value = v, onValueChange = { onChange(cleanNumber(it)) }, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )

        FieldType.SELECTION -> {
            var open by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                OutlinedTextField(
                    value = v, onValueChange = {}, readOnly = true, label = { Text(f.name) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    if (v.isNotEmpty()) DropdownMenuItem(text = { Text("(clear)") }, onClick = { onChange(""); open = false })
                    f.opts.forEach { o ->
                        DropdownMenuItem(text = { Text(o) }, onClick = { onChange(o); open = false })
                    }
                }
            }
        }

        FieldType.NOTE -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            minLines = 4, modifier = Modifier.fillMaxWidth()
        )

        else -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
    }
}

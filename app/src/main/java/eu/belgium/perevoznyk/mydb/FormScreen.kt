package eu.belgium.perevoznyk.mydb

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.Color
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

private const val MAX_PHOTOS_AT_ONCE = 10
private val STAR_COLOR = Color(0xFFFFB300)

/** What a photo or document field can do: open the picker, remove one file. */
private class FileActions(val add: () -> Unit, val remove: (String) -> Unit)

/** View, create ([rid] = null) or edit one record. [done] is called after saving, discarding or deleting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormScreen(db: Db, t: Tbl, rid: Long?, done: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = t.accent()
    val fg = onAccent(accent)
    val fields = remember(t.id) { db.fields(t.id) }

    // Values as stored when the form was opened (used to detect changes and to clean up files).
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
    val fileFields = fields.filter { FieldType.isFile(it.type) }

    /**
     * Sets the files of a photo or document field. A file that was added in this session and is now dropped
     * is deleted at once; files that were stored before are only deleted when the record is saved.
     */
    fun setFiles(fid: Long, names: List<String>) {
        val stored = fileNames(initial[fid].orEmpty()).toSet()
        fileNames(vals[fid].orEmpty()).filter { it !in names && it !in stored }.forEach { deleteAttachment(ctx, it) }
        vals[fid] = names.joinToString("|")
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun save() {
        val values = fields.associate { it.id to vals[it.id].orEmpty() }
        db.saveRecord(t.id, rid, values)
        fileFields.forEach { f ->
            val keep = fileNames(values[f.id].orEmpty()).toSet()
            fileNames(initial[f.id].orEmpty()).filter { it !in keep }.forEach { deleteAttachment(ctx, it) }
        }
        val hasReminder = fields.any { it.type == FieldType.REMINDER && values[it.id].orEmpty().isNotEmpty() }
        if (hasReminder && Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        done()
    }

    fun discard() {
        fileFields.forEach { f ->
            val stored = fileNames(initial[f.id].orEmpty()).toSet()
            fileNames(vals[f.id].orEmpty()).filter { it !in stored }.forEach { deleteAttachment(ctx, it) }
        }
        done()
    }

    fun leave() {
        if (dirty) confirmDiscard = true else done()
    }

    BackHandler { leave() }

    // One photo
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val fid = pickFor
        if (uri != null && fid >= 0) scope.launch {
            val name = withContext(Dispatchers.IO) { importPhoto(ctx, uri) }
            if (name == null) toast(ctx, "Could not read this image") else setFiles(fid, listOf(name))
        }
    }
    // Several photos
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS_AT_ONCE)) { uris ->
        val fid = pickFor
        if (uris.isNotEmpty() && fid >= 0) scope.launch {
            val added = withContext(Dispatchers.IO) { uris.mapNotNull { importPhoto(ctx, it) } }
            if (added.size < uris.size) toast(ctx, "Some images could not be read")
            if (added.isNotEmpty()) setFiles(fid, fileNames(vals[fid].orEmpty()) + added)
        }
    }
    // Documents (any file type, up to 10 MB each)
    val pickDocuments = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val fid = pickFor
        if (uris.isNotEmpty() && fid >= 0) scope.launch {
            var tooLarge = 0
            var failed = 0
            val added = withContext(Dispatchers.IO) {
                val names = ArrayList<String>()
                for (u in uris) {
                    if (querySize(ctx, u) > MAX_DOCUMENT_BYTES) { tooLarge++; continue }
                    val n = importDocument(ctx, u)
                    if (n == null) failed++ else names.add(n)
                }
                names
            }
            if (added.isNotEmpty()) setFiles(fid, fileNames(vals[fid].orEmpty()) + added)
            if (tooLarge > 0) toast(ctx, "Files larger than 10 MB were skipped")
            else if (failed > 0) toast(ctx, "Some files could not be read")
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
                            files = FileActions(
                                add = {
                                    pickFor = f.id
                                    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    when (f.type) {
                                        FieldType.IMAGE -> pickPhoto.launch(images)
                                        FieldType.PHOTOS -> pickPhotos.launch(images)
                                        else -> pickDocuments.launch(arrayOf("*/*"))
                                    }
                                },
                                remove = { name -> setFiles(f.id, fileNames(v).filter { it != name }) }
                            )
                        )
                    }
                    if (FieldType.copyable(f.type) && v.isNotEmpty()) {
                        IconButton(onClick = { copyToClipboard(ctx, f.name, displayValue(f, v)) }) {
                            Icon(CopyIcon, "Copy ${f.name}")
                        }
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
                    db.deleteRecord(rid).forEach { deleteAttachment(ctx, it) }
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

/** A card with the field name as a small heading; the content goes below it. */
@Composable
private fun LabeledCard(name: String, content: @Composable () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

/** The input control for one field, chosen by the field type. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FieldInput(f: Fld, v: String, onChange: (String) -> Unit, files: FileActions) {
    val ctx = LocalContext.current
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    if (showDatePicker) DatePickerModal(v, onChange) { showDatePicker = false }
    when (f.type) {
        FieldType.IMAGE -> LabeledCard(f.name) {
            if (v.isNotEmpty()) Thumb(
                fileNames(v).first(),
                Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(max = 280.dp).clip(RoundedCornerShape(12.dp)),
                ContentScale.Fit, 2
            )
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = files.add) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp))
                    Text(if (v.isEmpty()) "Choose photo" else "Change photo")
                }
                if (v.isNotEmpty()) TextButton(onClick = { files.remove(fileNames(v).first()) }) { Text("Remove") }
            }
        }

        FieldType.PHOTOS -> LabeledCard(f.name) {
            val names = fileNames(v)
            if (names.isNotEmpty()) Row(
                Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                names.forEach { n ->
                    Box(Modifier.size(96.dp)) {
                        Thumb(n, Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)), ContentScale.Crop, 4)
                        IconButton(onClick = { files.remove(n) }, modifier = Modifier.align(Alignment.TopEnd).size(32.dp)) {
                            Icon(
                                Icons.Default.Close, "Remove photo", tint = Color.White,
                                modifier = Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(2.dp)
                            )
                        }
                    }
                }
            }
            FilledTonalButton(onClick = files.add, modifier = Modifier.padding(top = 8.dp)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add photos")
            }
        }

        FieldType.DOCUMENTS -> LabeledCard(f.name) {
            fileNames(v).forEach { n ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "📎 " + displayFileName(n), color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f).clickable { openAttachment(ctx, n) }.padding(vertical = 12.dp)
                    )
                    IconButton(onClick = { files.remove(n) }) { Icon(Icons.Default.Close, "Remove file") }
                }
            }
            FilledTonalButton(onClick = files.add, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add documents")
            }
        }

        FieldType.DATE -> OutlinedCard(onClick = { showDatePicker = true }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        formatDate(v).ifEmpty { "Select date" }, style = MaterialTheme.typography.bodyLarge,
                        color = if (v.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }
                if (v.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Clear date") }
                Icon(Icons.Default.DateRange, null)
            }
        }

        FieldType.REMINDER -> OutlinedCard(onClick = { showDatePicker = true }, modifier = Modifier.fillMaxWidth()) {
            val days = f.opts.firstOrNull()?.toIntOrNull() ?: 0
            val at = Settings.reminderTime(ctx)
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        formatDate(v).ifEmpty { "Select date" }, style = MaterialTheme.typography.bodyLarge,
                        color = if (v.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        if (days == 0) "Reminder on the day, at $at" else "Reminder $days days before, at $at",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (v.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Clear date") }
                Icon(Icons.Default.Notifications, null)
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

        FieldType.RATING -> LabeledCard(f.name) {
            val stars = v.toIntOrNull() ?: 0
            Row(Modifier.padding(top = 4.dp)) {
                for (i in 1..5) {
                    // Tapping the current rating again clears it.
                    IconButton(onClick = { onChange(if (i == stars) "" else i.toString()) }) {
                        Icon(
                            Icons.Default.Star, "$i stars",
                            tint = if (i <= stars) STAR_COLOR else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
            }
        }

        FieldType.MULTI -> LabeledCard(f.name) {
            val selected = v.split("; ").filter { it.isNotBlank() }
            val all = f.opts + selected.filter { it !in f.opts } // values whose choice was deleted stay visible
            if (all.isEmpty()) Text(
                "No choices defined. Use Edit table to add some.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)
            )
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                all.forEach { o ->
                    FilterChip(
                        selected = o in selected,
                        onClick = {
                            val set = if (o in selected) selected - o else selected + o
                            onChange(all.filter { it in set }.joinToString("; "))
                        },
                        label = { Text(o) }
                    )
                }
            }
        }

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

        FieldType.NUMBER -> OutlinedTextField(
            value = v, onValueChange = { onChange(cleanNumber(it)) }, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )

        FieldType.PRICE -> OutlinedTextField(
            value = v, onValueChange = { onChange(cleanNumber(it)) }, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            suffix = { Text(f.opts.firstOrNull().orEmpty()) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )

        FieldType.LINK -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            trailingIcon = { if (v.isNotBlank()) TextButton(onClick = { openLink(ctx, v) }) { Text("Open") } }
        )

        FieldType.PHONE -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            trailingIcon = { if (v.isNotBlank()) TextButton(onClick = { dial(ctx, v) }) { Text("Call") } }
        )

        FieldType.EMAIL -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            trailingIcon = { if (v.isNotBlank()) TextButton(onClick = { writeEmail(ctx, v) }) { Text("Write") } }
        )

        FieldType.LOCATION -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            maxLines = 3, modifier = Modifier.fillMaxWidth(),
            trailingIcon = { if (v.isNotBlank()) TextButton(onClick = { openMap(ctx, v) }) { Text("Map") } }
        )

        FieldType.BARCODE -> OutlinedTextField(
            value = v, onValueChange = onChange, label = { Text(f.name) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            trailingIcon = { TextButton(onClick = { scanBarcode(ctx, onChange) }) { Text("Scan") } }
        )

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

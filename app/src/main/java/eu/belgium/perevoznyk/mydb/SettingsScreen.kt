package eu.belgium.perevoznyk.mydb

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(db: Db, theme: String, onTheme: (String) -> Unit, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    var reminderTime by remember { mutableStateOf(Settings.reminderTime(ctx)) }

    Scaffold(
        topBar = { AppHeader("Settings") },
        bottomBar = { AppBottomBar(Tab.Settings, go) }
    ) { pad ->
        FormColumn(pad) {
            Text(
                "Appearance", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp)
            )
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                listOf(
                    Settings.THEME_SYSTEM to "Follow the system",
                    Settings.THEME_LIGHT to "Light",
                    Settings.THEME_DARK to "Dark"
                ).forEach { (mode, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onTheme(mode) }.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = theme == mode, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }

            Text(
                "Reminders", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp)
            )
            Card(
                onClick = {
                    pickTime(ctx, reminderTime) { picked ->
                        Settings.setReminderTime(ctx, picked)
                        reminderTime = picked
                        // set the next alarm for the new time
                        val app = ctx.applicationContext
                        Thread { Reminders.refresh(app, db, Reminders.GRACE_APP) }.start()
                    }
                },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        Text("Reminder time", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "The time of day at which the notifications of “Date + reminder” fields are shown.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(reminderTime, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

package eu.belgium.perevoznyk.mydb

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List as ListIcon
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

enum class Tab { Tables, Data, Settings }

/**
 * Bottom bar of the main sections. It is deliberately NOT shown on the record form and the table editor:
 * leaving those screens would drop work that has not been saved yet.
 */
@Composable
fun AppBottomBar(selected: Tab, go: (Screen) -> Unit) {
    NavigationBar {
        NavigationBarItem(
            selected = selected == Tab.Tables, onClick = { go(Screen.Home) },
            icon = { Icon(Icons.AutoMirrored.Filled.ListIcon, null) }, label = { Text("Tables") }
        )
        NavigationBarItem(
            selected = selected == Tab.Data, onClick = { go(Screen.DataTab) },
            icon = { Icon(Icons.Default.Share, null) }, label = { Text("Data") }
        )
        NavigationBarItem(
            selected = selected == Tab.Settings, onClick = { go(Screen.SettingsTab) },
            icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") }
        )
    }
}

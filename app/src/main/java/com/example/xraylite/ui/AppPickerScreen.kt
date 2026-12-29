package com.example.xraylite.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.xraylite.config.AppMode
import com.example.xraylite.config.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledApp(val packageName: String, val label: String)

/** [onClose] is told whether anything changed. */
@Composable
fun AppPickerScreen(onClose: (changed: Boolean) -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(AppPrefs.appMode(context)) }
    var selected by remember { mutableStateOf(AppPrefs.selectedApps(context)) }
    var search by rememberSaveable { mutableStateOf("") }
    val initial = rememberSaveable { "$mode${selected.sorted()}" }

    // Already-selected apps are listed first, in the order found when the screen opened.
    val apps by produceState<List<InstalledApp>?>(initialValue = null) {
        val first = AppPrefs.selectedApps(context)
        value = withContext(Dispatchers.IO) {
            launchableApps(context).sortedWith(
                compareBy<InstalledApp> { it.packageName !in first }.thenBy { it.label.lowercase() }
            )
        }
    }

    val close = { onClose(initial != "$mode${selected.sorted()}") }
    BackHandler(onBack = close)

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Per-app proxy", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = close) { Text("Done") }
            }

            AppMode.values().forEach { option ->
                val choose = {
                    mode = option
                    AppPrefs.setAppMode(context, option)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = mode == option, onClick = choose)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RadioButton(selected = mode == option, onClick = null)
                    Text(option.label)
                }
            }

            if (mode == AppMode.ALL) return@Column

            Text(
                if (mode == AppMode.ONLY_SELECTED) "Apps left unchecked connect without the proxy."
                else "Checked apps connect without the proxy.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Search (${selected.size} selected)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            val list = apps
            if (list == null) {
                Text("Loading apps…", Modifier.padding(vertical = 16.dp))
            } else {
                val shown = remember(list, search) {
                    list.filter { it.label.contains(search, ignoreCase = true) }
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(shown, key = { it.packageName }) { app ->
                        val checked = app.packageName in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .toggleable(value = checked) { on ->
                                    selected = if (on) selected + app.packageName
                                    else selected - app.packageName
                                    AppPrefs.setSelectedApps(context, selected)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(app.label)
                                Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                            }
                            Checkbox(checked = checked, onCheckedChange = null)
                        }
                    }
                }
            }
        }
    }
}

/** Apps with a launcher icon, without XrayLite itself. */
private fun launchableApps(context: Context): List<InstalledApp> {
    val manager = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return manager.queryIntentActivities(launcher, 0)
        .filter { it.activityInfo.packageName != context.packageName }
        .distinctBy { it.activityInfo.packageName }
        .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(manager).toString()) }
}

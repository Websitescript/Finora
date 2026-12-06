package com.falah.pulse

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pick the 4 rows of the Price widget. Opens when adding the widget, from widget header, or from Settings. */
class ConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.load(this)
        val wid = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Teal, onPrimary = Bg, background = Bg, surface = CardBg, onSurface = Color.White, surfaceVariant = Card2, onSurfaceVariant = Muted)) {
                Surface(Modifier.fillMaxSize(), color = Bg) {
                    Picker(onSave = {
                        Store.setWidgetItems(this, it)
                        if (wid != AppWidgetManager.INVALID_APPWIDGET_ID) setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid))
                        Widgets.updateAll(this)
                        finish()
                    }, onCancel = { finish() })
                }
            }
        }
    }
}

@Composable
private fun Picker(onSave: (List<String>) -> Unit, onCancel: () -> Unit) {
    val watch by Store.watch.collectAsState()
    val q by Store.quotes.collectAsState()
    val options = Metals.list.map { it.id to it.name } + watch.map { "s:${it.symbol}" to "${it.symbol.removeSuffix(".NS")} · ${q["s:${it.symbol}"]?.name ?: it.name}" }
    val cur = Store.widgetItems.value
    val slots = remember { mutableStateListOf(*Array(4) { cur.getOrNull(it) ?: "" }) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 40.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Widget prices", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Choose what each of the 4 rows shows. Stocks come from your watchlist (add more on the Prices tab).", color = Muted, fontSize = 13.sp)
        slots.forEachIndexed { i, id ->
            var open by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("${i + 1}.  " + (options.firstOrNull { it.first == id }?.second ?: "Empty"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    DropdownMenuItem(text = { Text("Empty") }, onClick = { slots[i] = ""; open = false })
                    options.forEach { (oid, n) -> DropdownMenuItem(text = { Text(n) }, onClick = { slots[i] = oid; open = false }) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(slots.filter { it.isNotBlank() }) }, colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = Bg)) { Text("Save") }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

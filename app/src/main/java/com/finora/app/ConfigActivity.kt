package com.finora.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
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
    val options = Metals.list.map { it.id to it.name } + watch.map { "s:${it.symbol}" to stockLabel(it.symbol, q["s:${it.symbol}"]?.name ?: it.name) }
    val selected = remember { mutableStateListOf(*Store.widgetItems.value.toTypedArray()) }
    var known by remember { mutableStateOf(watch.map { it.symbol }.toSet()) }
    var adding by remember { mutableStateOf(false) }
    // stocks added from here are ticked automatically
    LaunchedEffect(watch) {
        watch.forEach { if (it.symbol !in known) selected.add("s:${it.symbol}") }
        known = watch.map { it.symbol }.toSet()
    }
    Column(Modifier.fillMaxSize().padding(20.dp, 40.dp, 20.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Widget prices", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Tick everything the widget should list. It shows 4 at a time; flip pages with the ‹ › arrows on the widget.", color = Muted, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f)) {
            items(options) { (id, name) ->
                Row(Modifier.fillMaxWidth().clickable { if (id in selected) selected.remove(id) else selected.add(id) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = id in selected, onCheckedChange = { if (it) selected.add(id) else selected.remove(id) }, colors = CheckboxDefaults.colors(checkedColor = Teal, checkmarkColor = Bg))
                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                }
            }
        }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("+ Add a stock") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(options.map { it.first }.filter { it in selected }) }, colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = Bg)) { Text("Save") }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
    if (adding) AddStock { adding = false }
}

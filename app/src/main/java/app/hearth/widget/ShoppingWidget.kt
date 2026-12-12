package app.hearth.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.hearth.HearthApp
import app.hearth.MainActivity
import app.hearth.data.model.ListItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The shopping list on the home screen: the list last opened in the app,
 * what's still to buy (tap to tick it off, also without signal), and quick
 * ways into the list and to "Ran out". It shows what the phone keeps, so it
 * works in a shop with no connection.
 */
class ShoppingWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val c = (context.applicationContext as HearthApp).container
        val listId = shownList(context)
        val list = listId?.let { l -> c.offline.keptLists()?.find { it.id == l } }
        val items = listId?.let { c.offline.overlay(it, c.offline.keptItems(it).orEmpty()) }.orEmpty().filter { !it.checked }
        provideContent {
            GlanceTheme { Content(context, listId, list?.name, items) }
        }
    }

    @Composable
    private fun Content(context: Context, listId: String?, name: String?, items: List<ListItem>) {
        val ink = ColorProvider(Color(0xFF2B1B24))
        val paper = Color(0xFFFFF6EE)
        Column(GlanceModifier.fillMaxSize().background(paper).cornerRadius(18.dp).padding(12.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name ?: "Hearth",
                    style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp, color = ink),
                    modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity(open(context, listId?.let { "list/$it" }))),
                )
                Text(
                    "Ran out",
                    style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ink),
                    modifier = GlanceModifier.background(Color(0xFFFDEBA8)).cornerRadius(12.dp).padding(horizontal = 10.dp, vertical = 5.dp)
                        .clickable(actionStartActivity(open(context, "pantry"))),
                )
            }
            Spacer(GlanceModifier.width(4.dp))
            when {
                listId == null -> Text("Open a list in Hearth and it shows here.", style = TextStyle(color = ink), modifier = GlanceModifier.padding(top = 8.dp))
                items.isEmpty() -> Text("All done. Nothing left to buy.", style = TextStyle(color = ink), modifier = GlanceModifier.padding(top = 8.dp))
                else -> LazyColumn(GlanceModifier.fillMaxWidth().padding(top = 6.dp)) {
                    items(items, itemId = { it.id.hashCode().toLong() }) { item ->
                        Row(
                            GlanceModifier.fillMaxWidth().padding(vertical = 5.dp)
                                .clickable(actionRunCallback<TickItem>(actionParametersOf(ListKey to listId, ItemKey to item.id))),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("○  ", style = TextStyle(color = ink, fontSize = 16.sp))
                            Text(
                                listOf(item.quantity, item.name).filter { it.isNotBlank() }.joinToString(" "),
                                style = TextStyle(color = ink, fontSize = 15.sp),
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        val ListKey = ActionParameters.Key<String>("list")
        val ItemKey = ActionParameters.Key<String>("item")
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private fun prefs(context: Context) = context.getSharedPreferences("widget", Context.MODE_PRIVATE)

        /** The list the widget shows: the one last opened in the app. */
        fun shownList(context: Context): String? = prefs(context).getString("list", null)

        /** Called when a list is opened in the app: the widget follows it. */
        fun showList(context: Context, listId: String) {
            if (shownList(context) == listId) return
            prefs(context).edit().putString("list", listId).apply()
            refresh(context)
        }

        /** After signing out: shows nothing until a list is opened again. */
        fun forget(context: Context) {
            prefs(context).edit().remove("list").apply()
            refresh(context)
        }

        /** Called when what the phone keeps of a list changes. */
        fun listChanged(context: Context, listId: String) {
            if (shownList(context) == listId) refresh(context)
        }

        fun refresh(context: Context) {
            scope.launch { runCatching { ShoppingWidget().updateAll(context) } }
        }

        /** Opens the app on a screen ("list/<id>", "pantry"). */
        fun open(context: Context, route: String?): Intent =
            Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { route?.let { putExtra(MainActivity.OPEN, it) } }
    }
}

/** Ticks an item off from the home screen; without signal it is sent later. */
class TickItem : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val listId = parameters[ShoppingWidget.ListKey] ?: return
        val itemId = parameters[ShoppingWidget.ItemKey] ?: return
        val c = (context.applicationContext as HearthApp).container
        val item = c.offline.overlay(listId, c.offline.keptItems(listId).orEmpty()).find { it.id == itemId } ?: return
        runCatching { c.offline.setChecked(listId, item, true) }
        ShoppingWidget().updateAll(context)
    }
}

class ShoppingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ShoppingWidget()
}

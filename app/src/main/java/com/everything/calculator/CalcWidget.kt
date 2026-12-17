package com.everything.calculator

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject

/** Home-screen widget: your latest answers, plus one-tap shortcuts into each calculator. */
class CalcWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = build(context)
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    companion object {
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private const val PREFS = "widget"
        private val TABS = listOf(
            R.id.w_sci to "scientific", R.id.w_graph to "graph", R.id.w_conv to "convert",
            R.id.w_alg to "algebra", R.id.w_nb to "notebook", R.id.w_screen to "scientific"
        )

        private fun recent(ctx: Context): JSONArray =
            try { JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("recent", "[]")) } catch (e: Exception) { JSONArray() }

        /** Called by the app for each new answer; keeps the last four and refreshes every widget. */
        fun addRecent(ctx: Context, expression: String, value: String) {
            val old = recent(ctx)
            val list = JSONArray().put(JSONObject().put("e", expression.take(60)).put("v", value.take(30)))
            for (i in 0 until minOf(old.length(), 3)) list.put(old.get(i))
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("recent", list.toString()).apply()
            val m = AppWidgetManager.getInstance(ctx)
            val ids = m.getAppWidgetIds(ComponentName(ctx, CalcWidget::class.java))
            if (ids.isNotEmpty()) {
                val views = build(ctx)
                ids.forEach { m.updateAppWidget(it, views) }
            }
        }

        private fun build(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget)
            TABS.forEachIndexed { i, (viewId, tab) ->
                val open = Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, tab)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                views.setOnClickPendingIntent(viewId, PendingIntent.getActivity(context, i + 1, open, FLAGS))
            }
            val float = Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_BUBBLE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            views.setOnClickPendingIntent(R.id.w_float, PendingIntent.getActivity(context, 99, float, FLAGS))

            val r = recent(context)
            if (r.length() > 0) {
                val top = r.getJSONObject(0)
                views.setTextViewText(R.id.w_expr, top.optString("e"))
                views.setTextViewText(R.id.w_value, top.optString("v"))
                val older = (1 until r.length()).joinToString("\n") {
                    val o = r.getJSONObject(it)
                    "${o.optString("e")} = ${o.optString("v")}"
                }
                views.setTextViewText(R.id.w_recent, older)
                views.setContentDescription(R.id.w_screen, "Latest answer ${top.optString("e")} equals ${top.optString("v")}. Tap to open the calculator.")
            } else {
                views.setTextViewText(R.id.w_expr, "Your answers will show here")
                views.setTextViewText(R.id.w_value, "0")
                views.setTextViewText(R.id.w_recent, "")
            }
            return views
        }
    }
}

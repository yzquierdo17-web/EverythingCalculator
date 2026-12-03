package com.everything.calculator

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home-screen widget with one-tap shortcuts into each calculator. */
class CalcWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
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
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    companion object {
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private val TABS = listOf(
            R.id.w_sci to "scientific", R.id.w_graph to "graph", R.id.w_conv to "convert",
            R.id.w_alg to "algebra", R.id.w_prec to "precision"
        )
    }
}

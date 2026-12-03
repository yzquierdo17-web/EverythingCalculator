package com.everything.calculator

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tiles: open the calculator, or start the floating calculator. */
abstract class LaunchTile : TileService() {
    abstract fun intent(): Intent

    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }

    override fun onClick() {
        val i = intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

class CalcTile : LaunchTile() {
    override fun intent() = Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "scientific")
}

class FloatTile : LaunchTile() {
    override fun intent() = Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_BUBBLE, true)
}

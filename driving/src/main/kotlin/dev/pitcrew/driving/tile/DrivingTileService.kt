package dev.pitcrew.driving.tile

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.driving.R
import dev.pitcrew.driving.drivingControllerOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The Quick Settings tile: lit while a driving session runs, one tap to start or stop.
 *
 * Stopping is direct. Starting opens a transparent activity ([DrivingTrampolineActivity]) that starts the
 * session while it is visible, because Android may refuse to start a microphone foreground service from a
 * tile press (unverified on a device; the activity route is the documented safe one).
 */
public class DrivingTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        watching?.cancel()
        val controller = drivingControllerOrNull()
        if (controller == null) {
            render(active = false, available = false)
            return
        }
        watching = scope.launch {
            combine(controller.active, controller.starting, ::Pair).collect { (active, starting) -> render(active, available = true, starting = starting) }
        }
    }

    override fun onStopListening() {
        watching?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val controller = drivingControllerOrNull() ?: return
        if (controller.active.value) {
            PitcrewLog.i(PitcrewLog.UI, "tile tapped: stopping")
            controller.stopDriving()
            return
        }
        if (controller.starting.value) {
            PitcrewLog.i(PitcrewLog.UI, "tile tapped: ignored, a start is already in progress")
            return
        }
        PitcrewLog.i(PitcrewLog.UI, "tile tapped: starting through the trampoline")
        val intent = Intent(this, DrivingTrampolineActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(DrivingTrampolineActivity.EXTRA_SOURCE, "tile")
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun render(active: Boolean, available: Boolean, starting: Boolean = false) {
        val tile = qsTile ?: return
        tile.state = if (active || starting) Tile.STATE_ACTIVE else if (available) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
        tile.label = getString(R.string.driving_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_pitcrew_notification)
        tile.subtitle = getString(
            when {
                active -> R.string.driving_tile_subtitle_on
                starting -> R.string.driving_tile_subtitle_starting
                else -> R.string.driving_tile_subtitle_off
            },
        )
        tile.updateTile()
    }
}

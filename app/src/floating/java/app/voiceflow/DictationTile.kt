package app.voiceflow

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import android.service.quicksettings.*
import kotlinx.coroutines.*

/** Quick Settings switch for turning VoiceFlow off before opening a payment app. */
class DictationTile : TileService() {
    private var watcher: Job? = null

    override fun onStartListening() {
        watcher?.cancel()
        watcher =
            CoroutineScope(Dispatchers.Main.immediate).launch {
                Status.service.collect { show(ServiceSwitch.isOn(this@DictationTile)) }
            }
    }

    override fun onStopListening() {
        watcher?.cancel()
    }

    private fun show(on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (on) "On" else "Off"
        tile.updateTile()
    }

    override fun onClick() {
        when {
            ServiceSwitch.isOn(this) -> {
                ServiceSwitch.off()
                show(false)
            }
            isLocked -> unlockAndRun(::turnOn)
            else -> turnOn()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun turnOn() {
        if (ServiceSwitch.turnOn(this)) {
            show(true)
            return
        }
        val intent =
            Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            )
        else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
}

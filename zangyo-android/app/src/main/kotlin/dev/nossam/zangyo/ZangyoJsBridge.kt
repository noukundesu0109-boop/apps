package dev.nossam.zangyo

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

class ZangyoJsBridge(
    private val appContext: Context,
    private val ui: Ui,
) {
    interface Ui {
        fun shareBackup(name: String, content: String)
        fun saveToDrive(name: String, content: String)
        fun restoreFromDrive(phase: String)
        fun openPermissions()
        fun openSetting(kind: String)
        fun requestNotifications()
    }

    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun setAlarmSkipped(id: String, skipped: Boolean) {
        if (id.length > 400) return
        AlarmScheduler.enqueue { AlarmScheduler.setAlarmSkipped(appContext, id, skipped) }
    }

    @JavascriptInterface
    fun cancelSnooze(id: String) {
        if (id.length > 400) return
        AlarmScheduler.enqueue { AlarmScheduler.cancelSnooze(appContext, id) }
    }

    @JavascriptInterface
    fun onState(json: String) {
        if (json.length > 8_000_000) return
        AlarmScheduler.enqueue { AlarmScheduler.updateWork(appContext, json) }
    }

    @JavascriptInterface
    fun saveBackup(name: String, content: String) {
        if (content.length > 8_000_000) return
        main.post { ui.shareBackup(name, content) }
    }

    @JavascriptInterface
    fun saveToDrive(name: String, content: String) {
        main.post { ui.saveToDrive(name, content) }
    }

    @JavascriptInterface
    fun restoreFromDrive(phase: String) {
        val safe = if (phase == "download") "download" else "preview"
        main.post { ui.restoreFromDrive(safe) }
    }

    @JavascriptInterface
    fun openPermissions() {
        main.post { ui.openPermissions() }
    }

    @JavascriptInterface
    fun openSetting(kind: String) {
        if (kind.length > 40) return
        main.post { ui.openSetting(kind) }
    }

    @JavascriptInterface
    fun getNextAlarmNotice(): String = if (NextAlarmPrefs.enabled(appContext)) "true" else "false"

    @JavascriptInterface
    fun setNextAlarmNotice(value: String) {
        if (value.length > 8) return
        val on = value == "true"
        NextAlarmPrefs.setEnabled(appContext, on)
        if (on) main.post { ui.requestNotifications() }
        AlarmScheduler.enqueue { AlarmScheduler.reschedule(appContext) }
    }

    @JavascriptInterface
    fun requestNotifications() {
        main.post { ui.requestNotifications() }
    }

    /** Current phone alarm level, as a percent of its maximum. 80 when it cannot be read. */
    @JavascriptInterface
    fun getAlarmVolume(): String {
        AlarmLevels.restoreIfIdle(appContext)
        val device = AlarmLevels.devicePercent(appContext) ?: 80
        return dev.nossam.zangyo.plan.AlarmSound.floorPercent(device).toString()
    }

    /** Play about two seconds at [volume] (50-100). Does nothing while an alarm is ringing. */
    @JavascriptInterface
    fun previewAlarm(volume: String) {
        val percent = volume.toIntOrNull() ?: return
        if (percent !in 0..100) return
        main.post { AlarmPreview.play(appContext, dev.nossam.zangyo.plan.AlarmSound.floorPercent(percent)) }
    }

    @JavascriptInterface
    fun stopPreview() {
        main.post { AlarmPreview.stop(appContext) }
    }

    @JavascriptInterface
    fun isPreviewing(): String = if (AlarmPreview.isPlaying()) "true" else "false"

    @JavascriptInterface
    fun getRingLog(): String = RingLogStore.json(appContext)

    @JavascriptInterface
    fun importRingLog(text: String) {
        if (text.length > 8_000_000) return
        RingLogStore.importBackup(appContext, text)
    }
}

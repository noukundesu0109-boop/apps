package dev.nossam.zangyo

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import dev.nossam.zangyo.plan.PreviewPlan

/** A ten-second looping sample at the chosen alarm level. It does not start while a real alarm is ringing. */
internal object AlarmPreview {
    private const val OWNER = "preview"
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null

    fun isPlaying(): Boolean = player != null

    fun play(context: Context, percent: Int) {
        val app = context.applicationContext
        if (AlarmRingService.isRinging()) return
        stop(app)
        AlarmLevels.begin(app, OWNER, dev.nossam.zangyo.plan.AlarmSound.floorPercent(percent))
        val created = MediaPlayer()
        player = created
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        created.setAudioAttributes(attributes)
        created.isLooping = PreviewPlan.LOOPING
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            created.setDataSource(app, uri)
            created.prepare()
            created.start()
        } catch (_: Exception) {
            releasePlayer()
            AlarmLevels.end(app, OWNER)
            return
        }
        main.postDelayed({ stop(app) }, PreviewPlan.DURATION_MS)
    }

    fun stop(context: Context) {
        main.removeCallbacksAndMessages(null)
        releasePlayer()
        AlarmLevels.end(context.applicationContext, OWNER)
    }

    private fun releasePlayer() {
        val current = player ?: return
        player = null
        try {
            if (current.isPlaying) current.stop()
        } catch (_: Exception) {
        }
        current.release()
    }
}

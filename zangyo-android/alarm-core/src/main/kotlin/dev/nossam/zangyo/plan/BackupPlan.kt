package dev.nossam.zangyo.plan

/**
 * A backup ring three minutes after a real shift alarm.
 * Snooze and the backup itself do not get another backup.
 */
object BackupPlan {
    const val DELAY_MS = 3 * 60 * 1000L
    const val SOURCE = "backup"

    data class Backup(
        val originalId: String,
        val originalAt: Long,
        val backupAt: Long,
        val title: String,
        val detail: String,
    )

    fun wantsBackup(source: String): Boolean = source != "snooze" && source != SOURCE

    fun backupId(originalId: String): String = "b|$originalId"

    fun backupAt(triggerAtMillis: Long): Long = triggerAtMillis + DELAY_MS

    fun forAlarm(id: String, triggerAtMillis: Long, title: String, detail: String, source: String): Backup? {
        if (!wantsBackup(source) || id.isBlank()) return null
        return Backup(id, triggerAtMillis, backupAt(triggerAtMillis), title, detail)
    }

    /**
     * Keep a backup after the original time has passed, until the backup time
     * or until the user stops it. Drop it if the original was removed before it rang.
     */
    fun keepFired(
        stored: List<Backup>,
        scheduledOriginalIds: Set<String>,
        nowMillis: Long,
    ): List<Backup> {
        return stored.filter { backup ->
            backup.originalId !in scheduledOriginalIds &&
                backup.originalAt <= nowMillis &&
                backup.backupAt > nowMillis
        }
    }

    fun ignoreWhileRinging(source: String, ringing: Boolean): Boolean {
        return source == SOURCE && ringing
    }
}

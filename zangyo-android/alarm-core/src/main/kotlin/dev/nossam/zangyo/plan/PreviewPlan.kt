package dev.nossam.zangyo.plan

/** The in-app sample ring. It loops for ten seconds and can be stopped early. */
object PreviewPlan {
    const val DURATION_MS = 10_000L
    const val LOOPING = true

    fun finished(elapsedMs: Long): Boolean = elapsedMs >= DURATION_MS

    /** Stopping, finishing, or leaving the screen all end the sample and put the volume back. */
    fun shouldRestore(stopped: Boolean, elapsedMs: Long, leftScreen: Boolean): Boolean {
        return stopped || leftScreen || finished(elapsedMs)
    }
}

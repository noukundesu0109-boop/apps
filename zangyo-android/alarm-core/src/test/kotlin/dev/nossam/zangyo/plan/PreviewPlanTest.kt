package dev.nossam.zangyo.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PreviewPlanTest {
    @Test
    fun theSampleLoopsForTenSecondsAndCanBeStoppedEarly() {
        assertEquals(10_000L, PreviewPlan.DURATION_MS)
        assertTrue(PreviewPlan.LOOPING)
        assertFalse(PreviewPlan.finished(9_999L))
        assertTrue(PreviewPlan.finished(10_000L))
        assertTrue(PreviewPlan.shouldRestore(stopped = true, elapsedMs = 1_000L, leftScreen = false))
        assertTrue(PreviewPlan.shouldRestore(stopped = false, elapsedMs = 10_000L, leftScreen = false))
        assertTrue(PreviewPlan.shouldRestore(stopped = false, elapsedMs = 500L, leftScreen = true))
        assertFalse(PreviewPlan.shouldRestore(stopped = false, elapsedMs = 500L, leftScreen = false))
    }

    @Test
    fun theAndroidSampleUsesTheSameTenSecondLoopAndRestoresTheVolume() {
        val root = repoRoot()
        val preview = File(root, "zangyo-android/app/src/main/kotlin/dev/nossam/zangyo/AlarmPreview.kt").readText()
        val bridge = File(root, "zangyo-android/app/src/main/webbridge/android-bridge.js").readText()
        val activity = File(root, "zangyo-android/app/src/main/kotlin/dev/nossam/zangyo/MainActivity.kt").readText()
        assertTrue(preview.contains("PreviewPlan.DURATION_MS"))
        assertTrue(preview.contains("isLooping = PreviewPlan.LOOPING"))
        assertTrue(preview.contains("AlarmLevels.end"))
        assertTrue(bridge.contains("止める"))
        assertTrue(bridge.contains("stopPreview"))
        assertTrue(activity.contains("AlarmPreview.stop"))
        assertFalse(preview.contains("RingLog"))
    }

    private fun repoRoot(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            if (File(dir, "zangyo-app/index.html").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }
}

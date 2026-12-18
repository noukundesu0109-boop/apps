package dev.nossam.task.plan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReviewScrollTest {
    @Test
    fun reviewScreenScrollsVerticallyAndKeepsBottomPadding() {
        val html = File(repoRoot(), "task-app/index.html").readText()
        val start = html.indexOf("\"data-review-screen\"")
        assertTrue(start >= 0)
        val screen = html.substring(start, start + 700)
        assertTrue(screen.contains("overflow-y-auto"))
        assertFalse(screen.contains("overflow-auto "))
        assertTrue(screen.contains("pb-24"))
        assertFalse(screen.contains("pb-16"))
        assertTrue(html.contains(".overflow-y-auto{overflow-y:auto}"))
        assertTrue(screen.contains("overflowY:\"auto\""))
        assertTrue(screen.contains("WebkitOverflowScrolling:\"touch\""))
        assertTrue(screen.contains("paddingBottom:\"max(64px, env(safe-area-inset-bottom))\""))
    }

    private fun repoRoot(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            if (File(dir, "task-app/index.html").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }
}

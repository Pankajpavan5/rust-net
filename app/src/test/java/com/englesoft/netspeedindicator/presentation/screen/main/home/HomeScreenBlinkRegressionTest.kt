package com.englesoft.netspeedindicator.presentation.screen.main.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guard for the infinite blink animation defect:
 * `rememberInfiniteTransition` in HomeScreen scheduled a continuous
 * draw-phase animation for the whole time Home was composed, driving
 * RenderThread/Mali frames (report-test.md B1).
 *
 * Fails if anyone reintroduces an infinite transition into HomeScreen.
 * The dot itself is presentational (no semantics), so the defect is
 * guarded at the source level where it lives.
 */
class HomeScreenBlinkRegressionTest {

    private fun homeScreenSource(): String {
        val rel = "src/main/java/com/englesoft/netspeedindicator/" +
            "presentation/screen/main/home/HomeScreen.kt"
        val candidates = listOf(File(rel), File("app/$rel"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("HomeScreen.kt not found from ${System.getProperty("user.dir")}", file != null)
        return file!!.readText()
    }

    @Test
    fun `home screen has no infinite transition animation`() {
        val source = homeScreenSource()
        assertFalse(
            "HomeScreen must not schedule rememberInfiniteTransition; " +
                "it redraws every frame while composed (report-test.md B1)",
            source.contains("rememberInfiniteTransition"),
        )
        assertFalse(
            "BlinkingDot must not return; use a static status dot",
            source.contains("fun BlinkingDot"),
        )
    }
}

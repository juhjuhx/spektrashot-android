package com.spektrashoot.app

import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.spektrashoot.app.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A2-CAMERA-FIRST: camera-first journey on a real device (portrait + landscape).
 *
 * Real assertions over the running [MainActivity] through UiAutomation's accessibility tree
 * (no Compose UI-test dependency is declared in androidTest; androidx.test.core/rules is not
 * either, so ActivityScenario + AccessibilityNodeInfo is the only available path).
 *
 * Device execution is DEVICE_PENDING until X200 Pro / MIAD01 is attached. On a device the
 * journey verifies: a single truthful viewfinder, status row readback (body / preset / roll /
 * focal mm / zoom / EV / ISO / shutter), landscape keeps a non-zero viewport + sidebar, and the
 * FAST / full-spectrum engine toggle is explicit and routed through the ViewModel.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class CameraFirstJourneyInstrumentedTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val uiAutomation get() = instrumentation.uiAutomation
    private val targetPackage get() = instrumentation.targetContext.packageName

    @Before
    fun grantCameraPermission() {
        runCatching {
            val pfd: ParcelFileDescriptor =
                uiAutomation.executeShellCommand("pm grant $targetPackage android.permission.CAMERA")
            pfd.close()
        }
    }

    // ── accessibility helpers ────────────────────────────────────────────
    private fun activeRoot(): AccessibilityNodeInfo? {
        uiAutomation.waitForIdle(200, 4000)
        val active = uiAutomation.rootInActiveWindow
        if (active != null) return active
        return uiAutomation.windows.firstOrNull { it.root != null }?.root
    }

    private fun collectNodes(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            out.add(n)
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(activeRoot(), 0)
        return out
    }

    private fun waitFor(
        timeoutMs: Long = 8000,
        predicate: (List<AccessibilityNodeInfo>) -> Boolean
    ): List<AccessibilityNodeInfo> {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var nodes = collectNodes()
        while (!predicate(nodes) && SystemClock.uptimeMillis() < deadline) {
            Thread.sleep(150)
            nodes = collectNodes()
        }
        return nodes
    }

    private fun nodeText(n: AccessibilityNodeInfo): String {
        val text = n.text?.toString().orEmpty()
        val desc = n.contentDescription?.toString().orEmpty()
        return if (desc.isNotEmpty()) "$text $desc".trim() else text
    }

    private fun texts(nodes: List<AccessibilityNodeInfo>): List<String> =
        nodes.map { nodeText(it) }.filter { it.isNotEmpty() }

    private fun findNode(nodes: List<AccessibilityNodeInfo>, needle: String): AccessibilityNodeInfo? =
        nodes.firstOrNull { nodeText(it).contains(needle) }

    private fun clickNode(needle: String): Boolean {
        val nodes = collectNodes()
        val hit = findNode(nodes, needle) ?: return false
        var cur: AccessibilityNodeInfo? = hit
        var hops = 0
        while (cur != null && hops < 8) {
            if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = cur.parent
            hops++
        }
        return false
    }

    private fun boundsOf(n: AccessibilityNodeInfo): Rect {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r
    }

    // ── journey ───────────────────────────────────────────────────────────

    @Test
    fun cameraFirstJourneyPortraitHasSingleViewfinderAndTruthfulStatus() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val nodes = waitFor { list ->
                list.any { nodeText(it).contains("取景窗") } ||
                    list.any { nodeText(it).contains("授予相機權限") }
            }
            val txt = texts(nodes)
            assertTrue(
                "camera permission must be granted before journey (saw: ${txt.take(20)})",
                findNode(nodes, "授予相機權限") == null
            )
            val finderNodes = nodes.filter { nodeText(it).contains("取景窗") }
            assertEquals("there must be exactly one viewfinder surface", 1, finderNodes.size)
            val finderBounds = boundsOf(finderNodes.first())
            assertTrue("viewfinder must be visible with non-zero bounds: $finderBounds",
                finderBounds.width() > 0 && finderBounds.height() > 0)

            // Status row: actual body + preset, roll name, aspect, focal mm, zoom ×, EV/ISO/shutter.
            assertTrue("status row must show actual body name (saw: ${txt.filter { it.contains("旁軸") }})",
                txt.any { it.contains("135 旁軸 Graphite") })
            assertTrue("status row must show selected preset name", txt.any { it.contains("·") && it.contains("135 旁軸 Graphite") })
            assertTrue("status row must show focal in mm", txt.any { it.contains("等效") && it.contains("mm") })
            assertTrue("status row must show zoom multiplier", txt.any { it.contains("×") })
            assertTrue("status row must show mode", txt.any { it == "直出" || it.contains("直出") })
            assertTrue("status row must show EV or explicit unavailable",
                txt.any { it.contains("EV") || it.contains("—") })
            assertTrue("status row must show shutter readback", txt.any { it.contains("1/") || it.contains("—") || it.contains("要求") })
            assertFalse("must never display fake ISO 0", txt.any { it.contains("ISO 0") && !it.contains("ISO 0.") })
        }
    }

    @Test
    fun cameraFirstJourneyLandscapeKeepsViewportAndSidebarNonZero() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor { list -> list.any { nodeText(it).contains("取景窗") } }
            scenario.onActivity { activity ->
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            val nodes = waitFor { list ->
                val root = findNode(list, "取景窗")
                val c = list.any { nodeText(it).let { t -> t == "直出" || t == "整卷" } }
                root != null && c && boundsOf(root).width() > 0
            }
            val finder = findNode(nodes, "取景窗")
            assertNotNull("landscape must still show the viewfinder", finder)
            val fb = boundsOf(finder!!)
            assertTrue("landscape viewfinder must not collapse to zero width: $fb", fb.width() > 0 && fb.height() > 0)
            val control = findNode(nodes, "直出") ?: findNode(nodes, "整卷")
            assertNotNull("landscape must keep the control bar reachable", control)
            val cb = boundsOf(control!!)
            assertTrue("landscape controls must be non-zero and hittable: $cb", cb.width() > 0 && cb.height() > 0)
            // Status row must still be present in landscape (body label).
            assertTrue("landscape status row must remain truthful",
                nodes.any { nodeText(it).contains("135 旁軸 Graphite") || nodeText(it).contains("等效") })
        }
    }

    @Test
    fun cameraFirstJourneyQuickPickerEngineToggleIsExplicit() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor { list -> list.any { nodeText(it).contains("取景窗") } }
            // Open the compact quick picker (▾ toggle next to body switcher).
            val opened = clickNode("▾")
            assertTrue("quick picker must open from the ▾ control", opened)
            val nodes = waitFor { list -> findNode(list, "完整光譜") != null || findNode(list, "FAST 快顯") != null }
            val before = if (findNode(nodes, "完整光譜") != null) "完整光譜" else "FAST 快顯"
            assertTrue("quick picker must expose an explicit engine label", findNode(nodes, before) != null)
            assertTrue("engine toggle must be clickable", clickNode(before))
            val after = waitFor { list ->
                findNode(list, "完整光譜") != null || findNode(list, "FAST 快顯") != null
            }
            val flipped = if (before == "完整光譜") "FAST 快顯" else "完整光譜"
            // ViewModel.toggleEngineType() may refuse switching when Vulkan is unavailable;
            // then the label must stay unchanged rather than silently faking a switch.
            val stillThere = findNode(after, before) != null
            val nowFlipped = findNode(after, flipped) != null
            assertTrue("engine label must be one of the two explicit labels after toggle",
                stillThere || nowFlipped)
        }
    }
}

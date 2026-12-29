package com.spektrashoot.app.ui

import com.spektrashoot.app.camera.QualityMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-13 (owner 8187255018 R5-B) — settings reuse the existing
 * "設定與關於" panel for capture quality, shutter feedback (haptic/sound/motion),
 * storage location and about/license/diagnostics. No second settings screen.
 */
class DOTS13SettingsPanelContractTest {

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    @Test
    fun qualityLabelCoversEveryModeHonestly() {
        val labels = QualityMode.entries.associateWith { SettingsPanelPolicy.qualityLabel(it) }
        assertTrue(labels.values.all { it.isNotBlank() })
        assertEquals(7, labels.size)
        assertEquals("自動（預設 JPEG）", labels[QualityMode.AUTO])
        assertTrue(labels[QualityMode.RAW]!!.contains("RAW"))
        assertTrue(labels[QualityMode.RAW_PLUS_JPEG]!!.contains("RAW + JPEG"))
        // Every label is distinct so the settings row never looks unchanged after a switch.
        assertEquals(labels.size, labels.values.toSet().size)
    }

    @Test
    fun nextQualityModeCyclesAndNeverInventsUnsupportedModes() {
        val available = listOf(QualityMode.AUTO, QualityMode.MAX_QUALITY, QualityMode.RAW)
        assertEquals(QualityMode.MAX_QUALITY, SettingsPanelPolicy.nextQualityMode(QualityMode.AUTO, available))
        assertEquals(QualityMode.RAW, SettingsPanelPolicy.nextQualityMode(QualityMode.MAX_QUALITY, available))
        assertEquals(QualityMode.AUTO, SettingsPanelPolicy.nextQualityMode(QualityMode.RAW, available))
        // Not in the available list (e.g. RAW on a lens without RAW) → last available, not a fake RAW.
        assertEquals(QualityMode.RAW, SettingsPanelPolicy.nextQualityMode(QualityMode.ULTRA_HDR, available))
        // Empty list → unchanged.
        assertEquals(QualityMode.AUTO, SettingsPanelPolicy.nextQualityMode(QualityMode.AUTO, emptyList()))
    }

    @Test
    fun formatBytesAndStorageSummaryAreHonest() {
        assertEquals("未知", SettingsPanelPolicy.formatBytes(-1L))
        assertEquals("0 MB", SettingsPanelPolicy.formatBytes(0L))
        assertTrue(SettingsPanelPolicy.formatBytes(2L * 1024L * 1024L * 1024L).endsWith("GB"))
        val summary = SettingsPanelPolicy.storageSummary(3L * 1024L * 1024L * 1024L)
        assertTrue(summary.contains(SettingsPanelPolicy.ORIGINALS_SUBPATH))
        assertTrue(summary.contains(SettingsPanelPolicy.EXPORTS_LABEL))
        assertTrue(summary.contains("可用空間：3.0 GB"))
        // The summary must say app-specific originals can be removed with the app.
        assertTrue(summary.contains("移除 App 會清除"))
    }

    @Test
    fun settingsDialogExposesQualityFeedbackAndStorageInTheExistingPanel() {
        val main = readRepoFile("java/com/spektrashoot/app/ui/MainActivity.kt")
        assertTrue(main.contains("【拍攝設定】"))
        assertTrue(main.contains("拍攝品質："))
        assertTrue(main.contains("cameraManager.availableQualityModes()"))
        assertTrue(main.contains("cameraManager.applyQualityMode(next)"))
        assertTrue(main.contains("SettingsPanelPolicy.qualityLabel(qualityMode)"))
        assertTrue(main.contains("SettingsPanelPolicy.nextQualityMode("))
        assertTrue(main.contains("【快門回饋】"))
        assertTrue(main.contains("觸感（馬達）"))
        assertTrue(main.contains("音效"))
        assertTrue(main.contains("動態"))
        assertTrue(main.contains("【儲存位置】"))
        assertTrue(main.contains("SettingsPanelPolicy.storageSummary(freeBytes)"))
        assertTrue(main.contains("hapticFeedbackEnabled = viewModel.hapticFeedbackEnabled"))
        assertTrue(main.contains("onHapticFeedbackChanged = { viewModel.setHapticFeedback(it) }"))
        assertTrue(main.contains("onSoundFeedbackChanged = { viewModel.setSoundFeedback(it) }"))
        assertTrue(main.contains("onMotionFeedbackChanged = { viewModel.setMotionFeedback(it) }"))
        // Quality switch is disabled when only one mode is offered (no dead toggle).
        assertTrue(main.contains("enabled = availableQualityModes.size > 1"))
    }

    @Test
    fun viewModelOwnsFeedbackPrefsAndPersistsThem() {
        val vm = readRepoFile("java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        assertTrue(vm.contains("getSharedPreferences(\"camera_feedback\""))
        assertTrue(vm.contains("var hapticFeedbackEnabled: Boolean"))
        assertTrue(vm.contains("var soundFeedbackEnabled: Boolean"))
        assertTrue(vm.contains("var motionFeedbackEnabled: Boolean"))
        assertTrue(vm.contains("fun setHapticFeedback(enabled: Boolean)"))
        assertTrue(vm.contains("fun setSoundFeedback(enabled: Boolean)"))
        assertTrue(vm.contains("fun setMotionFeedback(enabled: Boolean)"))
        assertTrue(vm.contains("putBoolean(\"haptic\", enabled)"))
        assertTrue(vm.contains("putBoolean(\"sound\", enabled)"))
        assertTrue(vm.contains("putBoolean(\"motion\", enabled)"))
    }

    @Test
    fun cameraScreenReadsFeedbackStateFromViewModel() {
        val screen = readRepoFile("java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue(screen.contains("val hapticOn = viewModel.hapticFeedbackEnabled"))
        assertTrue(screen.contains("val soundOn = viewModel.soundFeedbackEnabled"))
        assertTrue(screen.contains("val motionOn = viewModel.motionFeedbackEnabled"))
        assertFalse(
            "camera screen must not keep a private copy of the feedback prefs",
            screen.contains("getSharedPreferences(\"camera_feedback\"")
        )
    }
}

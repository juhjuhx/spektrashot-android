package com.spektrashoot.app.ui.filmbody

/**
 * R5 C1a1：機身 → 預設片幅／片幅焦距（35mm 等效）／輸出畫幅的單一對照表。
 *
 * 機身選擇不再只是改顯示字串：選機身時把這組預設寫進 Recipe，讓
 * CropSpec（畫幅）與 filmFormatMm（焦距）真的跟著變。使用者仍可在
 * 畫幅面板覆寫輸出比例（R5 SPEC：body defaults + overridable aspect）。
 */
data class BodyDefaults(
    val variant: String,
    val label: String,
    val filmFormat: String,
    val filmFormatMm: Float,
    val outputAspectId: String
)

data class BodyApplyPlan(
    val allowed: Boolean,
    val reason: String?,
    val defaults: BodyDefaults
)

object BodyDefaultsPolicy {
    const val REASON_ROLL_LOADED = "ROLL_LOADED_IMMUTABLE_BODY"
    const val ROLL_LOCKED_MESSAGE = "已裝卷：機身與片幅已固定，請先收卷或切換直出模式"

    private val table: Map<String, BodyDefaults> = listOf(
        BodyDefaults("rf", "135 旁軸 Graphite", "35mm", 35.0f, "3:2"),
        BodyDefaults("slr", "單反 35mm", "35mm", 35.0f, "3:2"),
        BodyDefaults("hf", "半格 35mm", "half", 17.5f, "4:3"),
        BodyDefaults("mf", "中片幅 6×7", "6x7", 70.0f, "stock"),
        BodyDefaults("ccd", "數位 CCD", "35mm", 35.0f, "4:3"),
        BodyDefaults("instant", "即影", "instant-square", 42.0f, "1:1")
    ).associateBy { it.variant }

    val variants: List<String> = table.keys.toList()

    fun defaultsFor(variant: String): BodyDefaults = table[variant] ?: table.getValue("rf")

    fun labels(): List<Pair<String, String>> = variants.map { it to table.getValue(it).label }

    /**
     * 已裝卷（rollLoaded）時機身/片幅不可改：底片卷的片幅已固定，改機身只會
     * 造成 UI 與卷不一致。直出模式才允許套用預設。
     */
    fun planSelection(variant: String, rollLoaded: Boolean): BodyApplyPlan {
        val defaults = defaultsFor(variant)
        return if (rollLoaded) {
            BodyApplyPlan(allowed = false, reason = REASON_ROLL_LOADED, defaults = defaults)
        } else {
            BodyApplyPlan(allowed = true, reason = null, defaults = defaults)
        }
    }
}

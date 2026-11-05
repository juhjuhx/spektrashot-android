package com.spektrashoot.app.model

/** Camera framing is independent of the physical film stock and the print paper. */
enum class CaptureAspectRatio(
    val id: String,
    val width: Int,
    val height: Int
) {
    FOUR_THREE("4:3", 4, 3),
    THREE_TWO("3:2", 3, 2),
    SQUARE("1:1", 1, 1),
    SIXTEEN_NINE("16:9", 16, 9);

    val label: String get() = id

    /** Ratio of the visible preview box for the current screen orientation. */
    fun previewAspectRatio(isPortrait: Boolean): Float {
        val landscapeRatio = width.toFloat() / height.toFloat()
        return if (isPortrait) 1f / landscapeRatio else landscapeRatio
    }

    /** Ratio in the same orientation as the source image pixels. */
    fun ratioForSource(sourceWidth: Int, sourceHeight: Int): Float {
        val landscapeRatio = width.toFloat() / height.toFloat()
        return if (sourceHeight > sourceWidth) 1f / landscapeRatio else landscapeRatio
    }

    companion object {
        fun fromId(id: String?): CaptureAspectRatio =
            values().firstOrNull { it.id == id } ?: FOUR_THREE
    }
}

enum class PaperAspectRatio(
    val id: String,
    val label: String,
    val width: Int,
    val height: Int
) {
    CAPTURE("capture", "隨拍攝比例", 0, 0),
    ORIGINAL("original", "原始比例", 0, 0),
    FOUR_THREE("4:3", "4:3", 4, 3),
    THREE_TWO("3:2", "3:2", 3, 2),
    SQUARE("1:1", "1:1", 1, 1),
    SIXTEEN_NINE("16:9", "16:9", 16, 9),
    LEGACY_FILM("legacy-film", "舊配方底片比例", 0, 0);

    /** Aspect ratio oriented like the actual decoded source; null means keep its full bounds. */
    fun aspectRatioForSource(
        sourceWidth: Int,
        sourceHeight: Int,
        captureAspectRatioId: String,
        filmFormat: String
    ): Float? {
        if (sourceWidth <= 0 || sourceHeight <= 0) return null
        val isPortrait = sourceHeight > sourceWidth
        fun orient(landscapeRatio: Float): Float =
            if (isPortrait) 1f / landscapeRatio else landscapeRatio

        return when (this) {
            CAPTURE -> CaptureAspectRatio.fromId(captureAspectRatioId)
                .ratioForSource(sourceWidth, sourceHeight)
            ORIGINAL -> null
            LEGACY_FILM -> legacyFilmPortraitRatio(filmFormat)?.let { portraitRatio ->
                if (isPortrait) portraitRatio else 1f / portraitRatio
            }
            else -> orient(width.toFloat() / height.toFloat())
        }
    }

    companion object {
        val userChoices: List<PaperAspectRatio>
            get() = values().filter { it != LEGACY_FILM }

        fun fromId(id: String?): PaperAspectRatio =
            values().firstOrNull { it.id == id } ?: CAPTURE

        private fun legacyFilmPortraitRatio(format: String): Float? {
            val key = format.lowercase().filter { it.isLetterOrDigit() }
            return when (key) {
                "half", "halfframe" -> 1f / 1.414f
                "35mm", "135" -> 1f / 1.5f
                "645", "6x45" -> 4f / 5f
                "6x6" -> 1f
                "6x7" -> 6f / 7f
                else -> null
            }
        }
    }
}

enum class PaperFitMode(val id: String, val label: String) {
    FIT("fit", "適合全圖"),
    FILL("fill", "填滿紙張");

    companion object {
        fun fromId(id: String?): PaperFitMode =
            values().firstOrNull { it.id == id } ?: FILL
    }
}

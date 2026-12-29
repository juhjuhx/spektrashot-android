package com.spektrashoot.app.render

/**
 * Immutable source encoding of the pixels a [SpectralSession] was opened with.
 *
 * `spk_set_params` carries `input_color_space` / `input_cctf_decoding`, and the
 * native engine uses them to decide whether the buffer is encoded sRGB (bitmap
 * decode) or linear ProPhoto RGB (LibRaw RAW ingress). Those two fields are an
 * ingress property, **not** a recipe field: user-facing recipe edits must never
 * change them (P0 from the #43 colour-contract review). The session fixes the encoding when it
 * is opened and every `applyRecipe*` path writes it unchanged.
 *
 * [SRGB_ENCODED] is the 8-bit bitmap path (`SpectralEngine.openSession`).
 * [PROPHOTO_LINEAR] is the LibRaw packed float path (`openSessionFromLinear`).
 */
enum class SourceEncoding(val colorSpace: String, val cctfDecoding: Boolean) {
    SRGB_ENCODED("sRGB", true),
    PROPHOTO_LINEAR("ProPhoto RGB", false);

    companion object {
        val DEFAULT: SourceEncoding = SRGB_ENCODED
    }
}

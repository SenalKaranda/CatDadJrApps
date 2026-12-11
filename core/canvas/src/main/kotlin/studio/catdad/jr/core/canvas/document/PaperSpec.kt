package studio.catdad.jr.core.canvas.document

import androidx.compose.runtime.Immutable

/**
 * The paper under every layer (01 §6.4 layer 1, Q1): procedural, never a bitmap, and never baked into the layers.
 *
 * **Data-only placeholder (WP-S01).** The Compositor fills the canvas with [color] (always opaque, [opaqueColor]) and
 * ignores [texture]; WP-S10b adds the texture shader (the default grain of Q1), the 8 colours × 5 textures of
 * `sketch.paper_choices` and the "include paper" export option.
 *
 * @property color ARGB; the alpha byte is ignored when drawing (paper is opaque).
 * @property texture the paper texture WP-S10b will draw.
 */
@Immutable
data class PaperSpec(
    val color: Int = WHITE,
    val texture: PaperTexture = PaperTexture.Grain,
) {
    /** [color] with a full alpha byte: what the Compositor fills the canvas with. */
    val opaqueColor: Int get() = color or OPAQUE

    companion object {
        /** The default paper colour (Q1: white). */
        const val WHITE: Int = -0x1 // 0xFFFFFFFF

        private const val OPAQUE: Int = -0x1000000 // 0xFF000000
    }
}

/** The paper textures of `sketch.paper_choices` (01 §4.2). Drawn from WP-S10b on; WP-S01 draws plain colour. */
enum class PaperTexture { Plain, Grain, Dots, Lines, Kraft }

package studio.catdad.jr.core.designsystem.theme

import android.content.res.AssetManager
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import java.io.IOException

/**
 * The bundled fonts (00-shared-platform §7.2): rounded, OFL-licensed families shipped inside the app. Never
 * downloadable fonts, never a font provider: both need the network or Google Play services.
 *
 * **The slot.** The font files are not in the repository yet. They go into
 * `core/designsystem/src/main/assets/fonts/` with exactly the names of [Slot] (`docs/licenses/fonts.md` lists the
 * files, their sources and the licence files that go with them). Until then, and for any single file that is
 * missing, the family falls back to the system font: [FontFamily.Default]. Nothing else changes when the files
 * arrive: [load] finds them at run time.
 */
@Immutable
class KidFonts internal constructor(
    /** UI text: Nunito when bundled, else the system font. */
    val ui: FontFamily,
    /** Display text and titles: Fredoka when bundled, else the system font. */
    val display: FontFamily,
    /** Reading and early-literacy text (NotePad): Andika when bundled, else the system font. */
    val reading: FontFamily,
    /** The font files that were found, by asset name. Empty while no font is bundled. */
    val bundledFiles: Set<String>,
) {
    /** One font file the owner adds: [file] under `assets/fonts/`. */
    enum class Slot(val family: Family, val file: String, val weight: FontWeight, val style: FontStyle = FontStyle.Normal) {
        NUNITO_REGULAR(Family.NUNITO, "Nunito-Regular.ttf", FontWeight.Normal),
        NUNITO_SEMI_BOLD(Family.NUNITO, "Nunito-SemiBold.ttf", FontWeight.SemiBold),
        NUNITO_BOLD(Family.NUNITO, "Nunito-Bold.ttf", FontWeight.Bold),
        NUNITO_EXTRA_BOLD(Family.NUNITO, "Nunito-ExtraBold.ttf", FontWeight.ExtraBold),
        FREDOKA_MEDIUM(Family.FREDOKA, "Fredoka-Medium.ttf", FontWeight.Medium),
        FREDOKA_SEMI_BOLD(Family.FREDOKA, "Fredoka-SemiBold.ttf", FontWeight.SemiBold),
        ANDIKA_REGULAR(Family.ANDIKA, "Andika-Regular.ttf", FontWeight.Normal),
        ANDIKA_BOLD(Family.ANDIKA, "Andika-Bold.ttf", FontWeight.Bold),
    }

    /** A bundled family and the licence file that ships next to its fonts (shown on the licences screen). */
    enum class Family(val displayName: String, val licenceFile: String) {
        NUNITO("Nunito", "OFL-Nunito.txt"),
        FREDOKA("Fredoka", "OFL-Fredoka.txt"),
        ANDIKA("Andika", "OFL-Andika.txt"),
    }

    /** The families of which at least one font file is bundled. */
    val bundledFamilies: List<Family> get() = Family.entries.filter { family -> Slot.entries.any { it.family == family && it.file in bundledFiles } }

    companion object {
        /** The assets folder of the font files. */
        const val ASSET_DIR: String = "fonts"

        /** No bundled font at all: the system font everywhere. */
        val SystemFallback: KidFonts = KidFonts(FontFamily.Default, FontFamily.Default, FontFamily.Default, emptySet())

        @Volatile
        private var cached: KidFonts? = null

        /** The fonts of this app, found once per process in `assets/fonts/`. */
        fun load(assets: AssetManager): KidFonts =
            cached ?: synchronized(this) {
                cached ?: resolve(listAssets(assets)) { slot -> Font("$ASSET_DIR/${slot.file}", assets, slot.weight, slot.style) }.also { cached = it }
            }

        private fun listAssets(assets: AssetManager): Set<String> =
            try {
                assets.list(ASSET_DIR).orEmpty().toSet()
            } catch (e: IOException) {
                emptySet()
            }

        /**
         * The families for the font files in [available]. A family with no file at all is the system font; a family
         * with some of its files uses those (Compose picks the nearest weight).
         */
        internal fun resolve(available: Set<String>, font: (Slot) -> Font): KidFonts {
            fun family(family: Family): FontFamily {
                val fonts = Slot.entries.filter { it.family == family && it.file in available }.map(font)
                return if (fonts.isEmpty()) FontFamily.Default else FontFamily(fonts)
            }
            val present = Slot.entries.map { it.file }.filterTo(LinkedHashSet()) { it in available }
            return KidFonts(family(Family.NUNITO), family(Family.FREDOKA), family(Family.ANDIKA), present)
        }
    }
}

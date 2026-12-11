package studio.catdad.jr.core.designsystem.theme

import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import studio.catdad.jr.core.designsystem.R

/** The four apps and their signature colours (00-shared-platform §7.1). */
enum class AppBrand(
    /** The seed of the app's Signature scheme, 0xRRGGBB. The committed schemes are generated from it. */
    val seedRgb: Int,
    internal val light: TonalScheme,
    internal val dark: TonalScheme,
) {
    /** Tangerine. */
    SKETCHPAD(0xFF7A1A, GeneratedTonalSchemes.SketchpadLight, GeneratedTonalSchemes.SketchpadDark),

    /** Electric Teal. */
    PIXELPAD(0x00B3A6, GeneratedTonalSchemes.PixelpadLight, GeneratedTonalSchemes.PixelpadDark),

    /** Sunshine Yellow, with the Ink Blue accent (`#2F5BEA`) as its tertiary colour. */
    NOTEPAD(0xFFC21A, GeneratedTonalSchemes.NotepadLight, GeneratedTonalSchemes.NotepadDark),

    /** Grape. */
    LAUNCHER(0x7A4DFF, GeneratedTonalSchemes.LauncherLight, GeneratedTonalSchemes.LauncherDark),
}

/**
 * The kid themes, shared by the whole suite (00-shared-platform §7.1). The child picks one when
 * `common.kid_theme_picker` is on; otherwise the parent's choice applies. Every theme is a full light scheme,
 * except [NIGHT_SKY], the dark option.
 */
enum class KidTheme(
    /** Persisted in `look.pb`: never change it. */
    internal val storageId: String,
    /** The theme's name, for content descriptions (the picker shows no text) and the parent area. */
    @StringRes val label: Int,
    private val scheme: TonalScheme?,
) {
    /** The app's own signature colour ([AppBrand]); the default. */
    SIGNATURE("signature", R.string.ds_theme_signature, null),
    OCEAN("ocean", R.string.ds_theme_ocean, GeneratedTonalSchemes.Ocean),
    JUNGLE("jungle", R.string.ds_theme_jungle, GeneratedTonalSchemes.Jungle),
    CANDY("candy", R.string.ds_theme_candy, GeneratedTonalSchemes.Candy),
    SUNSET("sunset", R.string.ds_theme_sunset, GeneratedTonalSchemes.Sunset),

    /** The dark option. */
    NIGHT_SKY("night_sky", R.string.ds_theme_night_sky, GeneratedTonalSchemes.NightSky),
    ;

    /** True for the one theme that is dark by itself. */
    val isDark: Boolean get() = this == NIGHT_SKY

    internal fun tonalScheme(brand: AppBrand, signatureDark: Boolean): TonalScheme =
        scheme ?: if (signatureDark) brand.dark else brand.light

    companion object {
        internal fun fromStorageId(id: String?): KidTheme? = entries.firstOrNull { it.storageId == id }
    }
}

/**
 * The committed colour schemes (00-shared-platform §7.1). No wallpaper-derived dynamic colour, no colour library at
 * run time: every scheme was generated at design time and is plain data.
 */
object KidColorSchemes {
    private val cache = HashMap<String, ColorScheme>()

    /**
     * The scheme of [theme] in [brand]'s app. [signatureDark] picks the dark variant of [KidTheme.SIGNATURE] (the only
     * theme that has one); the other themes ignore it.
     */
    fun scheme(brand: AppBrand, theme: KidTheme, signatureDark: Boolean = false): ColorScheme =
        colorScheme(theme.tonalScheme(brand, signatureDark))

    /**
     * The scheme the kid UI shows. "Follow system light/dark" ([followSystem], a parent setting) maps Signature to its
     * dark variant while the system is dark ([systemDark]); every other theme stays as chosen.
     */
    fun resolve(brand: AppBrand, theme: KidTheme, followSystem: Boolean, systemDark: Boolean): ColorScheme =
        scheme(brand, theme, signatureDark = isDark(theme, followSystem, systemDark))

    /** Whether the scheme [resolve] returns for these arguments is a dark one. */
    fun isDark(theme: KidTheme, followSystem: Boolean, systemDark: Boolean): Boolean =
        theme.isDark || (theme == KidTheme.SIGNATURE && followSystem && systemDark)

    /** The parent area's scheme: the app's Signature colours, light or dark with the system. */
    fun parent(brand: AppBrand, systemDark: Boolean): ColorScheme = colorScheme(if (systemDark) brand.dark else brand.light)

    internal fun colorScheme(scheme: TonalScheme): ColorScheme =
        synchronized(cache) { cache.getOrPut(scheme.id) { scheme.toColorScheme() } }

    /** Every committed scheme: 4 brands × light and dark, the four light kid themes and Night Sky. */
    internal val all: List<TonalScheme> = GeneratedTonalSchemes.all
}

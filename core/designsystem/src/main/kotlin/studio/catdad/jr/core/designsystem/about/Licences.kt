package studio.catdad.jr.core.designsystem.about

import android.content.Context
import androidx.annotation.RawRes
import androidx.compose.runtime.Immutable
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.theme.KidFonts
import java.io.IOException

/** The licences the apps may bundle (00-shared-platform §9.5: Apache-2.0, MIT, BSD, OFL; never GPL/LGPL/AGPL). */
enum class LicenceKind(val displayName: String) {
    APACHE_2_0("Apache License 2.0"),
    OFL_1_1("SIL Open Font License 1.1"),
    MIT("MIT License"),
    BSD("BSD License"),

    /** Made for these apps: nothing to license from anyone else. */
    ORIGINAL("Original work"),
}

/** Where the full text of a notice comes from. */
sealed interface LicenceText {
    /** A text file in `res/raw`. */
    class Raw(@RawRes val id: Int) : LicenceText

    /** A text file in the APK's assets, e.g. `fonts/OFL-Nunito.txt`. */
    class Asset(val path: String) : LicenceText

    /** The text itself (an MIT or BSD notice with its copyright line). */
    class Inline(val text: String) : LicenceText

    /** No licence text: original work. */
    data object None : LicenceText
}

/**
 * One entry of the licences screen: [title] ("Jetpack Compose"), [detail] (the copyright line, or what it is),
 * the [kind] of licence and its full [text].
 */
@Immutable
class LicenceNotice(val title: String, val detail: String, val kind: LicenceKind, val text: LicenceText)

/** The notices every CatDad Jr app shows (00-shared-platform §7.7): fonts (once bundled), sounds, libraries. */
object Licences {
    /**
     * The shared notices, in display order: the bundled fonts with their OFL texts (none until the font files are
     * added, see `docs/licenses/fonts.md`), the sound effects, then the open-source libraries in every app.
     * An app appends its own (`shared(…) + listOf(…)`): word lists, art, any library only it uses.
     */
    fun shared(fonts: KidFonts): List<LicenceNotice> = buildList {
        for (family in fonts.bundledFamilies) {
            add(
                LicenceNotice(
                    title = family.displayName,
                    detail = "Font",
                    kind = LicenceKind.OFL_1_1,
                    text = LicenceText.Asset("${KidFonts.ASSET_DIR}/${family.licenceFile}"),
                ),
            )
        }
        add(
            LicenceNotice(
                title = "Sound effects",
                detail = "Made for these apps by Cat Dad Studios. Synthesized, not recorded or sampled.",
                kind = LicenceKind.ORIGINAL,
                text = LicenceText.None,
            ),
        )
        for ((title, detail) in ApacheLibraries) {
            add(LicenceNotice(title, detail, LicenceKind.APACHE_2_0, LicenceText.Raw(R.raw.ds_licence_apache_2_0)))
        }
    }

    /**
     * The Apache-2.0 components in every app (`docs/licenses/dependencies.md`). Copyright lines as the projects
     * state them.
     */
    private val ApacheLibraries: List<Pair<String, String>> = listOf(
        "Android Jetpack (AndroidX)" to "Copyright The Android Open Source Project. Compose, Material 3, " +
            "Activity, Lifecycle, DataStore, Graphics Shapes and their AndroidX dependencies.",
        "Material Design icons" to "Copyright Google LLC. The shapes of this app's interface icons.",
        "Kotlin" to "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors. The Kotlin standard " +
            "library.",
        "kotlinx.coroutines" to "Copyright JetBrains s.r.o. and contributors.",
        "kotlinx.serialization" to "Copyright JetBrains s.r.o. and contributors.",
    )

    /** Reads the full text of [text]; null when there is none or the file is missing. Blocking: call off the UI thread. */
    fun read(context: Context, text: LicenceText): String? = when (text) {
        is LicenceText.Inline -> text.text
        LicenceText.None -> null
        is LicenceText.Raw -> context.resources.openRawResource(text.id).use { it.readBytes().toString(Charsets.UTF_8) }
        is LicenceText.Asset ->
            try {
                context.assets.open(text.path).use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: IOException) {
                null
            }
    }
}

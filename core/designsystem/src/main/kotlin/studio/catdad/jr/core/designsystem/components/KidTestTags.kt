package studio.catdad.jr.core.designsystem.components

import studio.catdad.jr.core.designsystem.theme.KidTheme

/** Test tags of the kit's parts that tests need to find. Features use `Modifier.featureTag(key)` instead. */
object KidTestTags {
    /** The check badge of a selected tool, swatch or theme card: present only while selected. */
    const val SELECTED_CHECK: String = "kid:selected_check"

    /** A colour swatch. */
    const val SWATCH: String = "kid:swatch"

    /** The "new" card of a gallery grid. */
    const val GALLERY_NEW: String = "kid:gallery_new"

    /** A gallery item card. */
    const val GALLERY_ITEM: String = "kid:gallery_item"

    /** The particle canvas of a celebration burst: composed only while particles fly (full motion). */
    const val CELEBRATION_PARTICLES: String = "kid:celebration_particles"

    /** The calm celebration (a fading star): composed only while it shows (calm motion). */
    const val CELEBRATION_CALM: String = "kid:celebration_calm"

    /** The undo snackbar. */
    const val UNDO_SNACKBAR: String = "kid:undo_snackbar"

    /** The undo button of the undo snackbar. */
    const val UNDO_SNACKBAR_ACTION: String = "kid:undo_snackbar_action"

    /** The parent button. */
    const val PARENT_BUTTON: String = "kid:parent_button"

    /** The two buttons of an undo / redo pair. */
    const val UNDO: String = "kid:undo"
    const val REDO: String = "kid:redo"

    /** A [KidTextField] (callers' own tags win: a tag in the field's `modifier` replaces this one). */
    const val TEXT_FIELD: String = "kid:text_field"

    /** The text menu of a [KidTextField] (long-press toolbar and right-click menu): composed only while it shows. */
    const val TEXT_MENU: String = "kid:text_menu"

    /** The four items the text menu can have; no other item exists. */
    const val TEXT_MENU_CUT: String = "kid:text_menu:cut"
    const val TEXT_MENU_COPY: String = "kid:text_menu:copy"
    const val TEXT_MENU_PASTE: String = "kid:text_menu:paste"
    const val TEXT_MENU_SELECT_ALL: String = "kid:text_menu:select_all"

    /** A choice of a kid dialog: `kid:dialog_choice:0` (the primary one) and `kid:dialog_choice:1`. */
    fun dialogChoice(index: Int): String = "kid:dialog_choice:$index"

    /** A card of the kid theme picker: `kid:theme:<storage id>`, e.g. `kid:theme:ocean`. */
    fun themeCard(storageId: String): String = "kid:theme:$storageId"

    /** The card of [theme] in the kid theme picker. */
    fun themeCard(theme: KidTheme): String = themeCard(theme.storageId)
}

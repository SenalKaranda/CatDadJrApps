package studio.catdad.jr.core.designsystem.testing

import android.graphics.Rect
import android.view.View
import android.view.autofill.AutofillManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAutofillManager

/**
 * Robolectric's AutofillManager, recording every request to show autofill suggestions (Compose's Autofill menu item
 * ends in `requestAutofill(View, int, Rect)`). The request does nothing else: there is no autofill service in a test.
 * Use with `@Config(shadows = [RecordingAutofillManager::class])` and clear [requests] before each test.
 */
@Implements(AutofillManager::class)
class RecordingAutofillManager : ShadowAutofillManager() {

    @Implementation
    protected fun requestAutofill(view: View) {
        requests += view
    }

    @Implementation
    protected fun requestAutofill(view: View, virtualId: Int, absBounds: Rect) {
        requests += view
    }

    companion object {
        /** The views autofill was requested for, in order. */
        val requests = ArrayList<View>()
    }
}

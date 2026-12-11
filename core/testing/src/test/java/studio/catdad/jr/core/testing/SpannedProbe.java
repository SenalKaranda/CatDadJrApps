package studio.catdad.jr.core.testing;

import android.text.Spanned;
import androidx.compose.ui.text.AnnotatedString;
import androidx.compose.ui.text.Html_androidKt;

/** A probe of ParentExitGuardTest, in Java: the function is internal to Kotlin callers and public in the class file. */
final class SpannedProbe {
    static AnnotatedString text(Spanned spanned) {
        return Html_androidKt.toAnnotatedString(spanned, null, null);
    }
}

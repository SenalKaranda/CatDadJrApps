package studio.catdad.jr.core.testing;

import android.content.Context;
import androidx.compose.ui.platform.AndroidClipboardManager;
import androidx.compose.ui.text.AnnotatedString;

/**
 * A probe of ParentExitGuardTest, in Java: the class is internal to Kotlin callers and public in the class file, so
 * Java code (or Kotlin code that suppresses the error) can name it.
 */
final class AndroidClipboardManagerProbe {
    static void go(Context context, AnnotatedString text) {
        new AndroidClipboardManager(context).setText(text);
    }
}

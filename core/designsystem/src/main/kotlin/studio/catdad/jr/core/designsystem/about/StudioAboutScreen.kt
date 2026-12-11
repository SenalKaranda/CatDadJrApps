/*
 * The Cat Dad Studios "About" screen, ported from the studio template `StudioAboutScreen.kt` (as Plinth and
 * TCTracker did): the cat mascot peeking over the header band, the centred app identity, the version and "Email us"
 * pills, and the optional "More from <studio>" row. Layout, sizes and colours are the template's.
 *
 * What differs from the template, and why (00-shared-platform §7.7, §6.5, §9.4):
 *  - Package.
 *  - Icons: `material-icons` is not in the Compose BOM the catalog pins, so the two pill icons come from KidIcons.
 *  - **No exit of its own.** The template opened `mailto:` itself through `LocalUriHandler`. Leaving the app for a
 *    mail app is an exit, and every exit sits behind the per-action PIN gate (§6.5). This module cannot know the
 *    gate, so the screen takes [onContactClick] and opens nothing: the parent area (WP-C08) passes a lambda that
 *    asks the PIN gate (WP-C02) and then starts `mailto:`. Tiles of [moreApps] were caller-supplied already.
 *  - The two fixed strings are string resources (00 §4).
 *
 * Parent area only (§7.7): it leads out of the app. `moreApps` is `emptyList()` in v1 (cross-promotion may count as
 * ads under the Play Families rules; UNCONFIRMED, see §7.7).
 */
package studio.catdad.jr.core.designsystem.about

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.components.KidIcons

/** An entry in the "more apps" row. [onClick] is optional (e.g. open a store link, behind the PIN gate). */
data class MoreApp(val name: String, val icon: ImageVector, val onClick: (() -> Unit)? = null)

/** Test tags of the About screen. */
object AboutTestTags {
    const val EMAIL_PILL: String = "about:email_pill"
    const val EMAIL_ADDRESS: String = "about:email_address"
}

/**
 * The About screen. Per app (00 §7.7): [appName] = the store title, [version] = `BuildConfig.VERSION_NAME`,
 * [tagline] from the app's spec, [studioName] = "Cat Dad Studios", [contactEmail] = "catdadstudios@gmail.com",
 * [appIcon] = the app's icon, [moreApps] = `emptyList()` in v1.
 *
 * [onContactClick] runs when the parent taps "Email us" or the address. This screen starts no intent and opens no
 * link itself: pass a lambda that goes through the per-action PIN gate before it leaves the app (00 §6.5).
 */
@Composable
fun StudioAboutScreen(
    appName: String,
    version: String,
    tagline: String,
    studioName: String,
    contactEmail: String,
    onContactClick: () -> Unit,
    modifier: Modifier = Modifier,
    appIcon: Painter? = null,
    moreApps: List<MoreApp> = emptyList(),
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        val typo = MaterialTheme.typography
        val titleStyle = if (wide) typo.headlineMedium else typo.headlineSmall
        val eyebrowStyle = if (wide) typo.titleSmall else typo.labelMedium
        val taglineStyle = if (wide) typo.titleMedium else typo.bodyMedium
        val sectionStyle = if (wide) typo.titleMedium else typo.labelLarge
        val emailStyle = if (wide) typo.bodyLarge else typo.bodySmall
        val pillStyle = if (wide) typo.titleSmall else typo.labelLarge
        val tileNameStyle = if (wide) typo.bodyMedium else typo.labelSmall
        val logoSize = if (wide) 116.dp else 84.dp
        val tileSize = if (wide) 74.dp else 56.dp
        val tileIcon = if (wide) 34.dp else 26.dp
        val bandHeight = if (wide) 200.dp else 150.dp
        val contentMax = if (wide) 600.dp else 520.dp
        val pillH = if (wide) 18.dp else 14.dp
        val pillV = if (wide) 10.dp else 7.dp
        val pillIcon = if (wide) 20.dp else 16.dp

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Full-bleed header band with the cat peeking up over its bottom edge.
            Box(
                Modifier.fillMaxWidth().height(bandHeight).clipToBounds()
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.BottomCenter,
            ) {
                CatMascot(Modifier.fillMaxHeight().aspectRatio(140f / 92f))
            }

            // Centered identity (constrained so it doesn't sprawl on tablets / desktop).
            Column(
                Modifier.widthIn(max = contentMax).padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(if (wide) 24.dp else 20.dp))
                Text(
                    studioName.uppercase(),
                    style = eyebrowStyle,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 2.sp,
                )
                Text(appName, style = titleStyle, modifier = Modifier.padding(top = 4.dp))
                if (appIcon != null) {
                    Image(
                        painter = appIcon,
                        contentDescription = appName,
                        modifier = Modifier.padding(top = if (wide) 18.dp else 14.dp).size(logoSize),
                    )
                }
                Text(
                    tagline,
                    style = taglineStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = if (wide) 16.dp else 14.dp),
                )

                Row(
                    Modifier.padding(top = if (wide) 18.dp else 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Pill(
                        text = stringResource(R.string.ds_about_version, version),
                        icon = KidIcons.Tag,
                        background = MaterialTheme.colorScheme.surfaceVariant,
                        foreground = MaterialTheme.colorScheme.onSurfaceVariant,
                        textStyle = pillStyle, iconSize = pillIcon, hPad = pillH, vPad = pillV,
                    )
                    Pill(
                        text = stringResource(R.string.ds_about_email_us),
                        icon = KidIcons.Mail,
                        background = MaterialTheme.colorScheme.primaryContainer,
                        foreground = MaterialTheme.colorScheme.onPrimaryContainer,
                        textStyle = pillStyle, iconSize = pillIcon, hPad = pillH, vPad = pillV,
                        onClick = onContactClick,
                        modifier = Modifier.testTag(AboutTestTags.EMAIL_PILL),
                    )
                }
                Text(
                    contactEmail,
                    style = emailStyle,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .testTag(AboutTestTags.EMAIL_ADDRESS)
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onContactClick)
                        .padding(vertical = 12.dp),
                )
            }

            if (moreApps.isNotEmpty()) {
                Column(
                    Modifier.widthIn(max = contentMax)
                        .padding(start = 24.dp, end = 24.dp, top = if (wide) 36.dp else 30.dp, bottom = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.ds_about_more_from, studioName),
                        style = sectionStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        Modifier.padding(top = if (wide) 16.dp else 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(if (wide) 20.dp else 16.dp),
                    ) {
                        moreApps.forEach { app -> AppTile(app, tileSize, tileIcon, tileNameStyle) }
                    }
                }
            }
        }
    }
}

/**
 * The Cat Dad Studios mascot: a cat peeking up over the bottom edge — ears angled outward, dome
 * head, round eyes, small nose. Drawn in a 140×92 design space so the head's flat bottom sits at
 * the bottom of the canvas (which aligns to the band edge). Keep it gray so it reads on any accent.
 */
@Composable
private fun CatMascot(
    modifier: Modifier = Modifier,
    fur: Color = Color(0xFF9AA6AD),
    innerEar: Color = Color(0xFFC9B6BE),
    eye: Color = Color(0xFF2E3338),
    noseColor: Color = Color(0xFFF08AA6),
) {
    Canvas(modifier) {
        val s = size.width / 140f
        fun tri(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) = Path().apply {
            moveTo(ax * s, ay * s); lineTo(bx * s, by * s); lineTo(cx * s, cy * s); close()
        }
        drawPath(tri(30f, 60f, 42f, 14f, 72f, 50f), fur)
        drawPath(tri(110f, 60f, 98f, 14f, 68f, 50f), fur)
        drawPath(tri(39f, 50f, 46f, 24f, 58f, 46f), innerEar)
        drawPath(tri(101f, 50f, 94f, 24f, 82f, 46f), innerEar)
        val dome = Path().apply {
            arcTo(Rect(16f * s, 42f * s, 124f * s, 142f * s), 180f, 180f, true)
            close()
        }
        drawPath(dome, fur)
        drawCircle(eye, radius = 8f * s, center = Offset(54f * s, 74f * s))
        drawCircle(eye, radius = 8f * s, center = Offset(86f * s, 74f * s))
        drawCircle(Color.White, radius = 2.8f * s, center = Offset(56.5f * s, 71f * s))
        drawCircle(Color.White, radius = 2.8f * s, center = Offset(88.5f * s, 71f * s))
        drawPath(tri(64f, 86f, 76f, 86f, 70f, 92f), noseColor)
        val w = 2f * s
        drawLine(eye, Offset(18f * s, 82f * s), Offset(42f * s, 84f * s), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(eye, Offset(122f * s, 82f * s), Offset(98f * s, 84f * s), strokeWidth = w, cap = StrokeCap.Round)
    }
}

@Composable
private fun Pill(
    text: String,
    icon: ImageVector,
    background: Color,
    foreground: Color,
    textStyle: TextStyle,
    iconSize: Dp,
    hPad: Dp,
    vPad: Dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val pill: @Composable (Modifier) -> Unit = { pillModifier ->
        Row(
            pillModifier
                .clip(CircleShape)
                .background(background)
                .padding(horizontal = hPad, vertical = vPad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(iconSize))
            Spacer(Modifier.width(6.dp))
            Text(text, style = textStyle, color = foreground)
        }
    }
    if (onClick == null) {
        pill(modifier)
    } else {
        // The pill looks as in the template; its touch target is at least 48 dp high (parent area minimum, 00 §7.3).
        Box(
            modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            pill(Modifier)
        }
    }
}

@Composable
private fun AppTile(app: MoreApp, tileSize: Dp, iconSize: Dp, nameStyle: TextStyle) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = if (app.onClick != null) Modifier.clickable(role = Role.Button) { app.onClick.invoke() } else Modifier,
    ) {
        Box(
            Modifier.size(tileSize).clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                app.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(iconSize),
            )
        }
        Text(
            app.name,
            style = nameStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

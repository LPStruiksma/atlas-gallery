package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Editorial colours (EDITORIAL.md, direction C) for the current theme. */
class AtlasEditorialColors(val dark: Boolean) {
    val ground = if (dark) AtlasTokens.Colors.Dark.Ground else AtlasTokens.Colors.Editorial.LightPaper
    val rule = if (dark) AtlasTokens.Colors.Editorial.DarkRule else AtlasTokens.Colors.Editorial.LightRule
    val ink = if (dark) AtlasTokens.Colors.Dark.Ink else AtlasTokens.Colors.Light.Ink
    val inkSecondary = if (dark) AtlasTokens.Colors.Dark.InkSecondary else AtlasTokens.Colors.Light.InkSecondary
    val brandText = if (dark) AtlasTokens.Colors.Dark.BrandText else AtlasTokens.Colors.Light.BrandText
    val brandFill = if (dark) AtlasTokens.Colors.Dark.BrandFill else AtlasTokens.Colors.Light.BrandFill
    val onBrand: Color = AtlasTokens.Colors.Light.OnBrand
    val mist = if (dark) AtlasTokens.Colors.Dark.Surface else AtlasTokens.Colors.Light.Surface
}

@Composable
fun atlasEditorialColors(): AtlasEditorialColors {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return remember(dark) { AtlasEditorialColors(dark) }
}

/**
 * ONE-14A (#1898): an Editorial task page. Back arrow (never a close cross, the page is
 * navigated to), Funnel headline at 32 sp with an optional secondary line and a rule, a
 * scrolling [content] area that takes all remaining height, and an optional pinned
 * [bottomBar] that stays above the system bars. Every text size follows the user's font
 * scale (the headline wraps; nothing is capped), so the pinned bar is the only fixed part.
 */
@Composable
fun AtlasTaskPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sub: String? = null,
    backTag: String = "atlas-task-back",
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = atlasEditorialColors()
    Column(modifier.fillMaxSize().background(c.ground).statusBarsPadding()
        .testTag("atlas-task-page")) {
        IconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp).size(AtlasSpace.MinimumTarget)
            .testTag(backTag)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = c.ink)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(title, color = c.ink,
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 32.sp, lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.045f).em),
                modifier = Modifier.testTag("atlas-task-headline"))
            if (sub != null) {
                Text(sub, color = c.inkSecondary, style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp).testTag("atlas-task-sub"))
            }
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(1.dp).background(c.rule))
        }
        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        if (bottomBar != null) {
            Column(Modifier.fillMaxWidth().background(c.ground).navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)) { bottomBar() }
        }
    }
}

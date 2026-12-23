package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * ONE-14A (#1898): a task page. The shared header with a back arrow (never a close cross, the
 * page is navigated to), a [content] area that takes all remaining height, and a [bottomBar]
 * pinned above the system bars.
 */
@Composable
fun AtlasTaskPage(
    title: String,
    sub: String,
    onBack: () -> Unit,
    backTag: String,
    modifier: Modifier = Modifier,
    bottomBar: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        AtlasGalleryHeader(title, subtitle = sub, onBack = onBack, backTag = backTag, headline = AtlasHeadline.Sub)
        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        Column(Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp)) { bottomBar() }
    }
}

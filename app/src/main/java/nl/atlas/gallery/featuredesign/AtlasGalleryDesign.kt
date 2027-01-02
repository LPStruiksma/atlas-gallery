package nl.atlas.gallery.featuredesign

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.background
import android.os.Build
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.Stable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.ExperimentalTextApi
import nl.atlas.gallery.R
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.graphics.toArgb

/** Original ATLAS palette: muted chrome, image-first surfaces, one cool blue accent (Quiet Frame). */
/** Compatibility aliases: source values now live in AtlasTokens. */
object AtlasColor {
    val Ink = AtlasTokens.Colors.Ink
    val InkRaised = AtlasTokens.Colors.InkRaised
    val Mist = AtlasTokens.Colors.Mist
    val Paper = AtlasTokens.Colors.Paper
    val Tidal = AtlasTokens.Colors.Tidal
    val DeepTidal = AtlasTokens.Colors.DeepTidal
    val WarmGray = AtlasTokens.Colors.WarmGray
    val QuietGray = AtlasTokens.Colors.QuietGray
}

object AtlasSpace {
    val Gutter = AtlasTokens.Spacing.Gutter
    val Section = AtlasTokens.Spacing.Section
    val TileGap = AtlasTokens.Spacing.TileGap
    val MinimumTarget = AtlasTokens.Spacing.MinimumTarget
    val CoverCorner = AtlasTokens.Radii.Cover
}

/*
 * #657: every container role is set explicitly. Material's defaults for the
 * roles left out are its purple baseline (dialogs, menus, sheets and text
 * fields read surfaceContainer*, surfaceTint and outline), which is how the
 * "Add name" dialog came out light lavender. Ours stay in the Quiet Frame neutral/blue family.
 */
internal val darkGalleryColors = darkColorScheme(
    // #1011 review: TextButton, links and other text actions draw in `primary`.
    // Dark BrandFill is only 3.15:1 on the black ground, so dark `primary` is
    // BrandText (>= 4.5:1) and filled buttons draw Ground on it. Brand fill stays
    // in primaryContainer and surfaceTint.
    primary = AtlasTokens.Colors.Dark.BrandText,
    onPrimary = AtlasTokens.Colors.Dark.Ground,
    primaryContainer = AtlasTokens.Colors.Dark.BrandFill,
    onPrimaryContainer = AtlasTokens.Colors.Dark.OnBrand,
    inversePrimary = AtlasTokens.Colors.Light.BrandFill,
    secondary = AtlasTokens.Colors.Dark.InkSecondary,
    onSecondary = AtlasTokens.Colors.Dark.Ground,
    secondaryContainer = AtlasTokens.Colors.Dark.Surface,
    onSecondaryContainer = AtlasTokens.Colors.Dark.Ink,
    tertiary = AtlasTokens.Colors.Dark.BrandText,
    onTertiary = AtlasTokens.Colors.Dark.Ground,
    tertiaryContainer = AtlasTokens.Colors.Dark.Surface,
    onTertiaryContainer = AtlasTokens.Colors.Dark.Ink,
    background = AtlasTokens.Colors.Dark.Ground,
    onBackground = AtlasTokens.Colors.Dark.Ink,
    surface = AtlasTokens.Colors.Dark.Surface,
    onSurface = AtlasTokens.Colors.Dark.Ink,
    surfaceVariant = AtlasTokens.Colors.Dark.Surface,
    onSurfaceVariant = AtlasTokens.Colors.Dark.InkSecondary,
    surfaceTint = AtlasTokens.Colors.Dark.BrandFill,
    inverseSurface = AtlasTokens.Colors.Light.Surface,
    inverseOnSurface = AtlasTokens.Colors.Light.Ink,
    outline = AtlasTokens.Colors.Dark.InkSecondary,
    outlineVariant = AtlasTokens.Colors.Dark.OutlineVariant,
    surfaceBright = AtlasTokens.Colors.Dark.Surface,
    surfaceDim = AtlasTokens.Colors.Dark.Ground,
    surfaceContainerLowest = AtlasTokens.Colors.Dark.Ground,
    surfaceContainerLow = AtlasTokens.Colors.Dark.Surface,
    surfaceContainer = AtlasTokens.Colors.Dark.Surface,
    surfaceContainerHigh = AtlasTokens.Colors.Dark.Surface,
    surfaceContainerHighest = AtlasTokens.Colors.Dark.Surface
)

internal val lightGalleryColors = lightColorScheme(
    primary = AtlasTokens.Colors.Light.BrandFill,
    onPrimary = AtlasTokens.Colors.Light.OnBrand,
    primaryContainer = AtlasTokens.Colors.Light.BrandFill,
    onPrimaryContainer = AtlasTokens.Colors.Light.OnBrand,
    inversePrimary = AtlasTokens.Colors.Dark.BrandText,
    secondary = AtlasTokens.Colors.Light.BrandFill,
    onSecondary = AtlasTokens.Colors.Light.OnBrand,
    secondaryContainer = AtlasTokens.Colors.Light.Surface,
    onSecondaryContainer = AtlasTokens.Colors.Light.Ink,
    tertiary = AtlasTokens.Colors.Light.InkSecondary,
    onTertiary = AtlasTokens.Colors.Light.OnBrand,
    tertiaryContainer = AtlasTokens.Colors.Light.Surface,
    onTertiaryContainer = AtlasTokens.Colors.Light.Ink,
    background = AtlasTokens.Colors.Light.Ground,
    onBackground = AtlasTokens.Colors.Light.Ink,
    surface = AtlasTokens.Colors.Light.Surface,
    onSurface = AtlasTokens.Colors.Light.Ink,
    surfaceVariant = AtlasTokens.Colors.Light.Surface,
    onSurfaceVariant = AtlasTokens.Colors.Light.InkSecondary,
    surfaceTint = AtlasTokens.Colors.Light.BrandFill,
    inverseSurface = AtlasTokens.Colors.Dark.Surface,
    inverseOnSurface = AtlasTokens.Colors.Dark.Ink,
    outline = AtlasTokens.Colors.Light.InkSecondary,
    outlineVariant = AtlasTokens.Colors.Light.OutlineVariant,
    surfaceBright = AtlasTokens.Colors.Light.Ground,
    surfaceDim = AtlasTokens.Colors.Light.Surface,
    surfaceContainerLowest = AtlasTokens.Colors.Light.Ground,
    surfaceContainerLow = AtlasTokens.Colors.Light.Surface,
    surfaceContainer = AtlasTokens.Colors.Light.Surface,
    surfaceContainerHigh = AtlasTokens.Colors.Light.Surface,
    surfaceContainerHighest = AtlasTokens.Colors.Light.Surface
)

// The two bundled variable TTFs each carry several weights. Bind the variable
// wght axis explicitly to each declared weight rather than depending on the
// platform resolver to choose an instance from a shared resource file.
@OptIn(ExperimentalTextApi::class)
private val funnelDisplay = FontFamily(
    // EDITORIAL.md §2: the day lede's number is Funnel Display 300.
    Font(R.font.funnel_display, weight = FontWeight.Light,
        variationSettings = FontVariation.Settings(FontVariation.weight(300))),
    // EDITORIAL.md §1: the year or count on the headline's baseline is Funnel Display 500.
    Font(R.font.funnel_display, weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    // EDITORIAL.md §6: the name above a group of rows is Funnel Display 600.
    Font(R.font.funnel_display, weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.funnel_display, weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.funnel_display, weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800)))
)
@OptIn(ExperimentalTextApi::class)
internal val funnelSans = FontFamily(
    Font(R.font.funnel_sans, weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.funnel_sans, weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.funnel_sans, weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)))
)

internal fun lapisTypography(dark: Boolean): Typography {
    val base = Typography()
    val brand = if (dark) AtlasTokens.Colors.Dark.BrandText else AtlasTokens.Colors.Light.BrandText
    val ink = if (dark) AtlasTokens.Colors.Dark.Ink else AtlasTokens.Colors.Light.Ink
    return Typography(
        displayLarge = base.displayLarge.copy(fontFamily = funnelDisplay, fontWeight = FontWeight.ExtraBold,
            letterSpacing = AtlasTokens.Type.DisplayTracking, color = brand),
        // EDITORIAL-0 (#2027): the Editorial headline, 52 / 54 sp ink (EDITORIAL.md §1).
        displayMedium = editorialHeadline(AtlasTokens.Type.HeadlineSize, AtlasTokens.Type.HeadlineLineHeight, ink),
        displaySmall = base.displaySmall.copy(fontFamily = funnelDisplay, fontWeight = FontWeight.Bold),
        // EDITORIAL-0 (#2027): screen titles are ink, never lapis. headlineLarge is the
        // 32 / 36 sp sub-screen and sheet headline (was the 38 / 44 sp lapis title).
        headlineLarge = editorialHeadline(AtlasTokens.Type.SubHeadlineSize, AtlasTokens.Type.SubHeadlineLineHeight, ink),
        headlineMedium = base.headlineMedium.copy(fontFamily = funnelDisplay, fontWeight = FontWeight.Bold),
        headlineSmall = base.headlineSmall.copy(fontFamily = funnelDisplay, fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontFamily = funnelSans, fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp, lineHeight = 24.sp),
        titleMedium = base.titleMedium.copy(fontFamily = funnelSans, fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp, lineHeight = 24.sp),
        titleSmall = base.titleSmall.copy(fontFamily = funnelSans, fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp, lineHeight = 22.sp),
        bodyLarge = base.bodyLarge.copy(fontFamily = funnelSans, fontWeight = FontWeight.Normal,
            fontSize = 15.sp, lineHeight = 22.sp),
        bodyMedium = base.bodyMedium.copy(fontFamily = funnelSans, fontWeight = FontWeight.Normal,
            fontSize = 15.sp, lineHeight = 22.sp),
        bodySmall = base.bodySmall.copy(fontFamily = funnelSans, fontWeight = FontWeight.Normal,
            fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = base.labelLarge.copy(fontFamily = funnelSans, fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = base.labelMedium.copy(fontFamily = funnelSans, fontWeight = FontWeight.Normal,
            fontSize = 14.sp, lineHeight = 20.sp),
        labelSmall = base.labelSmall.copy(fontFamily = funnelSans, fontWeight = FontWeight.Normal,
            fontSize = 14.sp, lineHeight = 20.sp)
    )
}

/** EDITORIAL.md §1: Funnel Display 700 at [size], tracking -0.045em, in [ink]. */
internal fun editorialHeadline(size: TextUnit, lineHeight: TextUnit, ink: Color) = TextStyle(
    fontFamily = funnelDisplay, fontWeight = FontWeight.Bold, fontSize = size,
    lineHeight = lineHeight, letterSpacing = AtlasTokens.Type.HeadlineTracking, color = ink)

/**
 * #662: true under a dark ATLAS theme. MainActivity follows the phone's
 * light/dark setting; full-screen media routes ([AtlasDarkRoute]) stay dark.
 */
val LocalAtlasDark = staticCompositionLocalOf { true }

/**
 * DESIGN-8 (#142): the phone's own light/dark setting inside an [AtlasDarkRoute],
 * for a surface there that follows the phone (the viewer's details sheet).
 * Null outside one, where [LocalAtlasDark] already is that setting.
 */
val LocalAtlasPhoneDark = staticCompositionLocalOf<Boolean?> { null }

/** The page behind every gallery screen: black in dark, paper in light (EDITORIAL-0 #2027). */
val AtlasPageColor: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerLowest

/** Caller-controlled root theme; does not change Activity or system bars. */
@Composable
fun AtlasGalleryTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
  CompositionLocalProvider(LocalAtlasDark provides dark) {
    MaterialTheme(
        colorScheme = if (dark) darkGalleryColors else lightGalleryColors,
        typography = lapisTypography(dark),
        content = content
    )
  }
}

/**
 * #662: system bar icons that read on the current page, light icons on dark
 * and dark icons on light. Call once at the root with the theme's darkness.
 */
@Composable
fun AtlasSystemBarIcons(dark: Boolean) {
    val view = LocalView.current
    LaunchedEffect(view, dark) { setSystemBarIcons(view, dark) }
}

/**
 * #662: Samsung keeps its viewer and other full-screen media dark whatever the
 * phone's setting. [content] gets the dark theme and light bar icons while it
 * is shown; leaving it restores the icons for the surrounding theme.
 */
@Composable
fun AtlasDarkRoute(
    // FLOW-3 (#593): the viewer passes Transparent and draws its own ground,
    // so the positioned grid can show through while a photo is dragged home.
    pageColor: Color = AtlasPageColor,
    content: @Composable () -> Unit
) {
    val outerDark = LocalAtlasDark.current
    val view = LocalView.current
    DisposableEffect(view, outerDark) {
        setSystemBarIcons(view, dark = true)
        onDispose { setSystemBarIcons(view, outerDark) }
    }
    val phoneDark = LocalAtlasPhoneDark.current ?: outerDark
    CompositionLocalProvider(LocalAtlasPhoneDark provides phoneDark) { AtlasGalleryTheme(dark = true) {
        // Its own full-screen dark page. The app draws edge to edge, so the
        // system bars show whatever is behind them: without this the light
        // theme's white root page showed through a route that pads itself
        // above the navigation bar (white bar, light glyphs: #670 review).
        // The route's own text colour too: screens drawn on a fixed dark
        // backdrop (Declutter) set none, and would otherwise inherit the
        // surrounding page's, which is near-black under the light theme.
        Surface(
            Modifier.fillMaxSize(),
            color = pageColor,
            contentColor = MaterialTheme.colorScheme.onBackground,
            content = content
        )
    } }
}

/**
 * DETAILS-TAPS (#1653): an album page opened from inside [AtlasDarkRoute] (the
 * viewer's Details) follows the phone's light/dark setting again, as every other
 * album page does. [darkBars] keeps the bars dark while a viewer is shown above
 * it. Leaving it gives the bars back as they were ([AtlasBarIconsWhile]).
 */
@Composable
fun AtlasPhoneThemeLayer(
    phoneDark: Boolean,
    darkBars: Boolean = phoneDark,
    content: @Composable () -> Unit
) {
    AtlasBarIconsWhile(darkBars)
    AtlasGalleryTheme(dark = phoneDark) {
        Surface(
            Modifier.fillMaxSize(),
            color = AtlasPageColor,
            contentColor = MaterialTheme.colorScheme.onBackground,
            content = content
        )
    }
}

/**
 * EDIT-4 (#634): a full-screen layer with its own theme over a route (Atlas Editor over the
 * dark viewer). Bar icons follow [dark] while it is shown. Leaving gives the bars back as they
 * were, not the surrounding theme's: the viewer's light sheet (#142) has its own.
 */
@Suppress("DEPRECATION") // Bar colours only matter below Android 15 (edge-to-edge).
@Composable
fun AtlasBarIconsWhile(dark: Boolean) {
    val view = LocalView.current
    // The phone's setting is a key too: when it changes, the route below sets the bars again first.
    DisposableEffect(view, dark, LocalAtlasPhoneDark.current) {
        val window = view.context.findActivity()?.window?.takeUnless { view.isInEditMode }
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val statusColor = window?.statusBarColor
        val navigationColor = window?.navigationBarColor
        val lightStatus = bars?.isAppearanceLightStatusBars
        val lightNavigation = bars?.isAppearanceLightNavigationBars
        setSystemBarIcons(view, dark)
        onDispose {
            statusColor?.let { window.statusBarColor = it }
            navigationColor?.let { window.navigationBarColor = it }
            lightStatus?.let { bars.isAppearanceLightStatusBars = it }
            lightNavigation?.let { bars.isAppearanceLightNavigationBars = it }
        }
    }
}

@Suppress("DEPRECATION") // Bar colours only matter below Android 15 (edge-to-edge).
private fun setSystemBarIcons(view: android.view.View, dark: Boolean) {
    if (view.isInEditMode) return
    val window = (view.context.findActivity() ?: return).window
    // EDITORIAL-0 (#2027): the light bars match the paper ground.
    val page = if (dark) android.graphics.Color.rgb(11, 13, 16) else AtlasTokens.Colors.Light.Ground.toArgb()
    window.statusBarColor = page
    window.navigationBarColor = page
    WindowCompat.getInsetsController(window, view).apply {
        isAppearanceLightStatusBars = !dark
        isAppearanceLightNavigationBars = !dark
    }
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

enum class AtlasDestination(
    val title: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
) {
    // BRAND-L4 (#657, Quiet Frame v3 Structure 1): two places and search.
    // PHOTOS is "Pictures"; ALBUMS is "Collections", which also hosts People
    // and Stories until BRAND-L5. PEOPLE stays a route, never a primary place.
    PHOTOS("Pictures", Icons.Outlined.Image, Icons.Filled.Image),
    ALBUMS("Collections", Icons.Outlined.GridView, Icons.Filled.GridView),
    PEOPLE("People", Icons.Outlined.People, Icons.Filled.People),
    SEARCH("Search", Icons.Outlined.Search, Icons.Filled.Search)
}

/** The slab's places, in order. The search sphere follows them. */
val AtlasSlabPlaces: List<AtlasDestination> = listOf(AtlasDestination.PHOTOS, AtlasDestination.ALBUMS)

/** BRAND-L4: which slab target shows as current; People lives under Collections. */
fun navigationSelection(destination: AtlasDestination): AtlasDestination =
    if (destination == AtlasDestination.PEOPLE) AtlasDestination.ALBUMS else destination

/**
 * BRAND-L4 (#657; Quiet Frame v3 Structure 1, Components "Navigation slab"):
 * a short, centred, lapis-filled slab with a 24 dp radius. It holds the two
 * places, Pictures and Collections, and the search sphere. The current place
 * is a white pill with lapis text; the search sphere is the white held sphere
 * with a lapis glyph. It is opaque, so nothing is sampled or blurred under it.
 *
 * Every target is at least 48 dp. Labels grow with the system font (a 200 %
 * cap); if a very long label ever runs out of width the sphere moves to a
 * second row inside the same slab, never detached (#816 geometry audit).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AtlasGalleryNavigation(
    selected: AtlasDestination,
    onSelect: (AtlasDestination) -> Unit,
    modifier: Modifier = Modifier,
    /** BRAND-L7 (#660): the sphere has grown into the search bar above the slab. */
    searchOpen: Boolean = false,
    /** BRAND-L7: the current screen's search bar, drawn right above the slab. */
    searchBar: (@Composable () -> Unit)? = null
) {
    if (searchBar != null) {
        AtlasSearchBarOverSlab(searchOpen, searchBar) {
            AtlasGalleryNavigation(selected, onSelect, modifier, searchOpen)
        }
        return
    }
    val current = navigationSelection(selected)
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            // 8 dp above the slab is the bars' shared top padding: the
            // selection result's 12–16 dp gap is measured from it.
            .padding(start = AtlasPillEdge, end = AtlasPillEdge, top = 8.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            // No shadow: the opaque lapis slab already stands off any page, and a
            // shadow would spill over the tiles just above it.
            modifier = Modifier.testTag("atlas-nav-pill")
        ) {
            FlowRow(
                Modifier.padding(AtlasTokens.Spacing.SlabPadding),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                AtlasSlabPlaces.forEach { destination ->
                    AtlasSlabPlace(
                        destination = destination,
                        selected = current == destination,
                        onClick = { onSelect(destination) }
                    )
                }
                // BRAND-L7: the sphere becomes the bar, so it leaves the slab.
                if (!searchOpen) AtlasSearchSphere(
                    selected = current == AtlasDestination.SEARCH,
                    onClick = { onSelect(AtlasDestination.SEARCH) }
                )
            }
        }
    }
}

/** The pages behind the first rows of Collections. */
enum class AtlasCollectionsSection(val title: String) {
    ALBUMS("Albums"), PEOPLE("People"), STORIES("Stories")
}

/**
 * #652: height of the floating tab bar (pill, its margins and the system
 * navigation bar) that a screen lets its scrolling content draw under. Lazy
 * grids add it as bottom content padding so their last row stays reachable;
 * 0 when the screen is padded above the bar instead.
 */
val LocalAtlasBottomChrome = compositionLocalOf { 0.dp }

/**
 * Floating chrome (#509 §0) for the selection action bar: translucent pill,
 * 12 dp from the screen edges; dark on the dark theme (#652 alpha), white with
 * a soft lift on light (#662). The navigation slab itself is opaque lapis.
 */
val AtlasPillColor: Color
    @Composable @ReadOnlyComposable get() =
        if (LocalAtlasDark.current) AtlasTokens.Colors.Dark.Pill.copy(alpha = 0.80f)
        else AtlasTokens.Colors.Paper.copy(alpha = 0.90f)
val AtlasPillEdge = AtlasTokens.Spacing.PillEdge
val AtlasTabPillHeight = AtlasTokens.Spacing.TabHeight

/**
 * BRAND-L4: the effective font-scale factor for slab labels. Labels follow the
 * system font up to 200 % (the approved slab geometry, #816); beyond that the
 * size is capped so the slab stays one control.
 */
internal fun navigationLabelCap(fontScale: Float) =
    fontScale.coerceAtLeast(1f).coerceAtMost(2f) / fontScale.coerceAtLeast(0.01f)

/** Slab label size in sp, with [navigationLabelCap] applied. */
internal fun navigationLabelSize(fontScale: Float) =
    AtlasTokens.Type.NavigationLabel * navigationLabelCap(fontScale)

@Composable
private fun AtlasSlabPlace(
    destination: AtlasDestination,
    selected: Boolean,
    onClick: () -> Unit
) {
    val fontScale = LocalDensity.current.fontScale
    val labelSize = navigationLabelSize(fontScale)
    // #413: an sp line height must take the same cap as the size.
    val lineHeight = AtlasTokens.Type.NavigationLineHeight * navigationLabelCap(fontScale)
    // Current place: white pill, lapis text. Others: white text on the lapis slab.
    val ink = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Box(
        Modifier
            .heightIn(min = AtlasTokens.Spacing.MinimumTarget)
            .widthIn(min = AtlasTokens.Spacing.MinimumTarget)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.onPrimaryContainer else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = AtlasTokens.Spacing.SlabPlacePadding, vertical = 6.dp)
            .testTag("atlas-nav-" + destination.name.lowercase()),
        contentAlignment = Alignment.Center
    ) {
        Text(
            destination.title,
            color = ink,
            fontSize = labelSize,
            lineHeight = lineHeight,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.testTag("atlas-nav-label-" + destination.name.lowercase())
        )
    }
}

/** The search sphere: the held sphere in white with a lapis glyph, 48 dp. */
@Composable
private fun AtlasSearchSphere(selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(AtlasTokens.Spacing.MinimumTarget)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onPrimaryContainer)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .testTag("atlas-nav-search"),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Filled.Search, contentDescription = AtlasDestination.SEARCH.title,
            tint = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(24.dp))
    }
}

/**
 * #641: true while the page under an [AtlasGalleryHeader] is scrolled so far
 * that the header keeps only the slim bar with title, sort and ⋮ (#509 §2: "no
 * permanent second line", "a compact bar (search, ⋮) that stays"). Over a grid
 * that is when the headline has passed under the bar (#2353); a header that
 * stands above a list folds at the first pixel ([AtlasFoldWhenScrolled]).
 */
val LocalAtlasHeaderCollapsed = compositionLocalOf { false }

/** True when [state] is scrolled away from its first item's top edge. */
fun LazyGridState.scrolledFromTop(): Boolean =
    firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0

/** True when [this] list is scrolled away from its first item's top edge. */
fun LazyListState.scrolledFromTop(): Boolean =
    firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0

/**
 * EDITORIAL-0B (#2044): a header that sits above a scrolling list (not drawn
 * over it, like [AtlasScrollAwayHeader]) folds its headline into the slim bar
 * while [listState] is scrolled, so the 52 sp block does not take a third of
 * the window from the rows for good. Null [listState] leaves [header] as is.
 */
@Composable
fun AtlasFoldWhenScrolled(listState: LazyListState?, header: @Composable () -> Unit) {
    if (listState == null) { header(); return }
    // Folding gives the rows more room. If they then all fit, the list clamps
    // back to its top; reopening the headline there would hide the last rows
    // again and every swipe would flip it (Codex on #2082). So a folded
    // headline stays folded while the list is at its top with nothing more
    // below, and opens again once the list can scroll and is back at the top.
    // #2200: the room for a result card counts as "nothing more": it goes away
    // by itself, and the headline would then have opened over the last rows.
    val clearance = LocalAtlasResultClearance.current
    var folded by remember(listState) { mutableStateOf(false) }
    LaunchedEffect(listState, clearance) {
        snapshotFlow { listState.scrolledFromTop() to (listState.canScrollForward && clearance.heightPx == 0) }
            .collect { (scrolled, more) -> folded = scrolled || (folded && !more) }
    }
    CompositionLocalProvider(LocalAtlasHeaderCollapsed provides folded, content = header)
}

/**
 * Samsung shell (#506, #641): [header] is drawn over the top of a lazy grid.
 * Its bar stays while the grid scrolls under it; its headline, count and order
 * line leave with the photos ([AtlasHeaderMotion], #2353). [content] receives
 * the header's height to use as top content padding, so the first row starts
 * below the header and the grid keeps its full size. [pinned] is kept for
 * callers (e.g. a selection top bar); the header is always on screen.
 */
@Composable
fun AtlasScrollAwayHeader(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    pinned: Boolean = false,
    header: @Composable () -> Unit,
    content: @Composable (headerHeight: Dp) -> Unit
) {
    // VIEW-R2 (#2241): the open height outlives this composable, so a grid that
    // comes back scrolled keeps its rows where they were.
    val openHeader = rememberOpenHeaderHeight(gridState, "scroll-away")
    Box(modifier.clipToBounds()) {
        content(with(LocalDensity.current) { openHeader.px.toDp() })
        AtlasHeaderOverGrid(rememberAtlasHeaderMotion(gridState, openHeader), pinned, header = header)
    }
}

/** Samsung Gallery-style slim bar: everything sits in one row of at most this height. */
val AtlasHeaderHeight = AtlasTokens.Spacing.HeaderHeight

/**
 * One overflow (⋮) entry. [checked] non-null renders a checkmark state, so a
 * view toggle reads as a setting rather than as a command.
 */
data class AtlasHeaderMenuItem(
    val label: String,
    val testTag: String,
    val checked: Boolean? = null,
    val enabled: Boolean = true,
    /** One short line under the label, e.g. what an action leaves untouched (ORG-2 Delete album). */
    val subtitle: String? = null,
    val onClick: () -> Unit
)

/**
 * #1599: lets a search action inside an [AtlasGalleryHeader] take over the
 * whole header while it is open (a full-width search bar, like every modern
 * app), instead of a small popup that a tap on the page would dismiss.
 * The search composable stays in the header's actions (so it keeps its
 * state) and hands the header the bar to draw in [bar].
 */
@Stable
class AtlasHeaderSearchSlot {
    var bar: (@Composable () -> Unit)? by mutableStateOf(null)
}

/** The [AtlasHeaderSearchSlot] of the enclosing header, or null outside one. */
val LocalAtlasHeaderSearchSlot = staticCompositionLocalOf<AtlasHeaderSearchSlot?> { null }

/**
 * EDITORIAL-0 (#2027, EDITORIAL.md §1): the size of an [AtlasGalleryHeader]
 * headline. [Page] is the 52 / 54 sp magazine headline of a place, album,
 * person or screen; [Sub] is the 32 / 36 sp headline of a sub-screen, task
 * page or sheet. A [Page] title that cannot fit one line at 52 sp (a long
 * album name, a large system font) is set at the [Sub] size instead, so a
 * headline is never cut mid-word.
 */
enum class AtlasHeadline {
    Page, Sub,
    /**
     * The slim header: one bar with the title (32 sp ink, 20 sp ink for a
     * wrapping task title) and its count line, the order line under it, no
     * headline block. Since EDITORIAL-0B (#2044) every titled screen picks
     * [Page] or [Sub]; Slim is left for the Details day layer (EDITORIAL-1
     * #2028 owns its lede) and bars whose page draws its own name.
     */
    Slim
}

/**
 * The header shared by every gallery surface (#492), in the Atlas Editorial
 * look (EDITORIAL-0 #2027, EDITORIAL.md "Page grammar" §1):
 *
 * - a slim bar of at most [AtlasHeaderHeight]: optional Back, caller icon
 *   [actions] and the overflow menu holding secondary actions and Settings;
 * - under it the headline block: the title in Funnel Display 700 at 52 sp
 *   ([AtlasHeadline.Page]) or 32 sp ([AtlasHeadline.Sub]) in ink, an
 *   optional [secondary] (the year or a count) on the same baseline in
 *   Funnel Display 500, 22 sp, ink-secondary, the [subtitle] count in full,
 *   the [orderLine], then a 1 dp `rule` that closes the block.
 *
 * Over a grid ([AtlasScrollAwayHeader]) everything under the bar leaves with
 * the photos and fades as it goes under the bar; when it has passed
 * ([LocalAtlasHeaderCollapsed]) the title stands in the slim bar at 20 sp, so
 * the bar that stays is as slim as before (#509 §2, #2353). No inert controls:
 * Back, actions and menu entries appear only when real.
 */
@Composable
fun AtlasGalleryHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backDescription: String = "Back",
    /** TRASH-1 (#1188): an abandonable task (selection) shows a cross instead of the Back arrow. */
    backIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.AutoMirrored.Filled.ArrowBack,
    onOpenLibraryStatus: (() -> Unit)? = null,
    menuItems: List<AtlasHeaderMenuItem> = emptyList(),
    /** #2303: a page that draws its header above its loading sign and later in its list owns this, so ⋮ stays open. */
    menuOpen: MutableState<Boolean> = remember { mutableStateOf(false) },
    /** EDITORIAL-0B (#2044): a screen that adopted the shared header keeps its own Back tag. */
    backTag: String = "atlas-header-back",
    /** False while the page is saving and may not be left. */
    backEnabled: Boolean = true,
    /** A long task title (Declutter) may wrap to three lines at the [AtlasHeadline.Sub] size. */
    wrapTitle: Boolean = false,
    /**
     * SORT-UI #1797: the page's [AtlasOrderLine], drawn as one quiet line
     * under the headline. It leaves with the headline when the page is scrolled.
     */
    orderLine: (@Composable () -> Unit)? = null,
    /**
     * SORT-1S (#177): the open search field takes the headline block's place, and the
     * [orderLine]'s. This one stands under the field, for a page whose results stand in it.
     */
    searchOrderLine: (@Composable () -> Unit)? = null,
    headline: AtlasHeadline = AtlasHeadline.Slim,
    /** EDITORIAL.md §1: the year or count set on the headline's baseline, e.g. "2026". */
    secondary: String? = null,
    /** False on a page that must not move under a finger while the keyboard opens ([AtlasHeaderAboveList]). */
    foldsForKeyboard: Boolean = true,
    /** #2353: a page that draws its own headline under the bar names itself in the bar once that has passed. */
    passedTitle: String = title,
    /** EDITORIAL.md, page grammar 3: one large photo under the rule. It leaves with the headline, and makes room for a search. */
    hero: (@Composable () -> Unit)? = null,
    /** A selection bar in the place of the bar; the headline and the [hero] stay, so that no photo moves. */
    bar: (@Composable () -> Unit)? = null,
    titleTag: String = "atlas-header-title",
    /** The title is a count that changes while the page is open (ONE-9 #1226): TalkBack then says the new one. */
    titleIsLive: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val overflow = buildList {
        addAll(menuItems)
        if (onOpenLibraryStatus != null) add(AtlasHeaderMenuItem(
            "Settings", "atlas-library-status",
            onClick = onOpenLibraryStatus))
    }
    val searchSlot = remember { AtlasHeaderSearchSlot() }
    val searchBar = searchSlot.bar
    // A short window (landscape phone) has no room for a magazine headline: the
    // title stays in the slim bar there, as it does while the page is scrolled.
    // EDITORIAL-0B (#2044): the same while the keyboard is up, so a form or a
    // search under the header keeps the room it had under the slim bar.
    val imeUp = foldsForKeyboard && atlasImeUp()
    val inBar = imeUp || atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    val slim = headline == AtlasHeadline.Slim
    val hasTitle = title.isNotBlank()
    val hasBlock = hasTitle || !subtitle.isNullOrBlank()
    // #1599: an open search field keeps its place and its order line, as while the page rests.
    if (searchBar != null) HoldAtlasHeader()
    // Over what the page itself draws under the bar: that leaves behind it.
    Column((if (LocalAtlasHeaderMotion.current != null) Modifier.zIndex(1f) else Modifier).then(modifier).fillMaxWidth()) {
    CompositionLocalProvider(LocalAtlasHeaderSearchSlot provides searchSlot) {
    if (bar != null) Box(Modifier.atlasHeaderBar()) { bar() }
    // #1599: while search is open the bar and headline stay composed (the
    // actions own the search state) but are neither placed nor announced.
    else Row(
        (if (searchBar == null) Modifier.atlasHeaderBar() else Modifier.atlasHeaderRowHidden())
            .fillMaxWidth().heightIn(min = AtlasHeaderHeight)
            .padding(start = if (onBack != null) 4.dp else AtlasSpace.Gutter, end = 4.dp)
            .testTag("atlas-header"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                enabled = backEnabled,
                modifier = Modifier.size(AtlasSpace.MinimumTarget).testTag(backTag)
            ) {
                Icon(backIcon, contentDescription = backDescription)
            }
            Spacer(Modifier.width(4.dp))
        }
        if (slim && passedTitle == title) AtlasSlimTitle(title, subtitle, wrapTitle, Modifier.weight(1f))
        else Box(Modifier.weight(1f)) {
            if (passedTitle.isNotBlank()) AtlasPassedTitle(passedTitle, inBar && hasTitle, titleTag, titleIsLive)
        }
        actions()
        if (overflow.isNotEmpty()) AtlasHeaderOverflow(overflow, menuOpen)
    }
    // The headline block folds and returns in one frame, never through an
    // animated height: the scroll-away hosts take their top padding from the
    // header's open height, and an expanding block would shrink that padding
    // for a few frames and make the page jump as it reaches its top.
    if (searchBar == null && hasBlock && !inBar && !slim) AtlasUntilPassed {
        AtlasHeadlineBlock(
            title = title,
            secondary = secondary,
            subtitle = subtitle,
            headline = headline,
            maxLines = if (wrapTitle) 3 else 2,
            titleTag = if (atlasHeadlinePassed()) "$titleTag-leaving" else titleTag,
            titleIsLive = titleIsLive && !atlasHeadlinePassed(),
            modifier = Modifier.leavesWithAtlasHeader().fadesUnderAtlasBar()
        )
    }
    if (orderLine != null && searchBar == null) AtlasHeaderPart(Modifier.fadesUnderAtlasBar(), content = orderLine)
    if (searchBar == null && hasBlock && !inBar && !slim) AtlasUntilPassed { AtlasHeadlineRule() }
    if (hero != null && searchBar == null && !inBar) AtlasHeaderPart(Modifier.fadesUnderAtlasBar(), content = hero)
    }
    searchBar?.invoke()
    if (searchBar != null && searchOrderLine != null) AtlasHeaderPart(content = searchOrderLine)
    }
}

/**
 * The folded title: the headline's words in the slim bar, 20 sp ink. [always]: the headline has no
 * room on this page now. Only the title on screen carries the "atlas-header-title" tag.
 */
@Composable
private fun AtlasPassedTitle(title: String, always: Boolean, tag: String, live: Boolean) {
    val shown = always || atlasHeadlinePassed()
    AnimatedVisibility(shown, enter = fadeIn(AtlasMotion.quickIn()), exit = fadeOut(AtlasMotion.quickOut())) {
        Text(
            title,
            modifier = Modifier.semantics { heading(); if (live && shown) liveRegion = LiveRegionMode.Polite }
                .testTag(if (shown) tag else "$tag-leaving"),
            style = atlasCompactTitleStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Goes and comes back in one frame; alone in reading that the page was scrolled so far. */
@Composable
private fun AtlasUntilPassed(content: @Composable () -> Unit) {
    if (!LocalAtlasHeaderCollapsed.current) content()
}

/**
 * The [AtlasHeadline.Slim] title column: the title in ink (Editorial type, no
 * lapis) with its count line under it; the count folds away while the grid is
 * scrolled (#641) and the row keeps its height, so nothing below it moves.
 */
@Composable
private fun AtlasSlimTitle(
    title: String,
    subtitle: String?,
    wrapTitle: Boolean,
    modifier: Modifier
) {
    val scrolled = LocalAtlasHeaderCollapsed.current
    // BRAND-L2: share 5 dp of line-box leading so title and count keep the
    // compact header height without shrinking the 48 dp action targets.
    Column(modifier, verticalArrangement = Arrangement.spacedBy((-5).dp)) {
        Text(
            title,
            modifier = Modifier.semantics { heading() }.testTag("atlas-header-title"),
            style = if (wrapTitle) atlasCompactTitleStyle() else MaterialTheme.typography.headlineLarge
                .copy(color = MaterialTheme.colorScheme.onBackground),
            maxLines = if (wrapTitle) 3 else 1,
            overflow = TextOverflow.Ellipsis
        )
        AnimatedVisibility(
            visible = !subtitle.isNullOrBlank() && !scrolled,
            enter = fadeIn(AtlasMotion.quickIn()) + expandVertically(AtlasMotion.rigid()),
            exit = fadeOut(AtlasMotion.quickOut()) + shrinkVertically(AtlasMotion.rigid())
        ) {
            Text(
                subtitle.orEmpty(),
                modifier = Modifier.testTag("atlas-header-subtitle"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * EDITORIAL-0B (#2044): the headline block and its rule without the slim bar,
 * for a screen whose top row is not an [AtlasGalleryHeader] (Search start,
 * whose top row is the search field). A short window (landscape phone) shows
 * nothing, as [AtlasGalleryHeader] folds its headline there.
 */
@Composable
fun AtlasPageHeadline(
    title: String,
    modifier: Modifier = Modifier,
    headline: AtlasHeadline = AtlasHeadline.Page,
    titleTag: String = "atlas-header-title",
    /** ONE-4 (#1213): two lines at the [AtlasHeadline.Page] size, when no word is cut ("Help and diagnostics"). */
    twoLinePage: Boolean = false,
    /** False where more stands under the headline, above the rule (ONE-7 #1222). */
    rule: Boolean = true
) {
    if (atlasShortWindow(LocalConfiguration.current.screenHeightDp) || atlasImeUp()) return
    Column(modifier.fillMaxWidth()) {
        AtlasHeadlineBlock(
            title = title,
            secondary = null,
            subtitle = null,
            headline = headline,
            maxLines = 2,
            titleTag = titleTag,
            twoLinePage = twoLinePage
        )
        if (rule) AtlasHeadlineRule()
    }
}

/**
 * EDITORIAL-0B (#2044): true while the keyboard is shown. Read through
 * derivedStateOf so the header recomposes when the keyboard comes or goes,
 * not on every frame of its animation (the #411 lesson: per-frame
 * recomposition lost a tap).
 */
@Composable
internal fun atlasImeUp(): Boolean {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val up by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    return up
}

/** EDITORIAL-0 (#2027): windows shorter than this (a landscape phone) keep the title in the slim bar. */
internal const val AtlasHeadlineMinWindowHeightDp = 480

internal fun atlasShortWindow(screenHeightDp: Int): Boolean =
    screenHeightDp in 1 until AtlasHeadlineMinWindowHeightDp

/**
 * The 1 dp `rule` that closes a headline block (EDITORIAL.md §1). The headline
 * block and rule sit on the page gutter that the content under them already
 * uses, so the headline's left edge lines up with the first tile and row.
 */
@Composable
fun AtlasHeadlineRule(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier.fillMaxWidth()
            .padding(horizontal = AtlasSpace.Gutter)
            .padding(top = 4.dp, bottom = 4.dp)
            .testTag("atlas-header-rule"),
        thickness = 1.dp,
        color = atlasRuleColor()
    )
}

/** The theme's `rule` colour: #E3E4EC on paper, #24263A on black. */
@Composable
@ReadOnlyComposable
fun atlasRuleColor(): Color =
    if (LocalAtlasDark.current) AtlasTokens.Colors.Dark.Rule else AtlasTokens.Colors.Light.Rule

/** The title in the slim bar while the headline is folded away: Funnel Display 700, 20 sp ink. */
@Composable
@ReadOnlyComposable
internal fun atlasCompactTitleStyle(): TextStyle = TextStyle(
    fontFamily = funnelDisplay, fontWeight = FontWeight.Bold,
    fontSize = AtlasTokens.Type.CompactTitleSize, lineHeight = AtlasTokens.Type.CompactTitleLineHeight,
    letterSpacing = AtlasTokens.Type.DisplayTracking, color = MaterialTheme.colorScheme.onBackground)

/** EDITORIAL.md §6: the name above a group of rows, Funnel Display 600, 18 / 24 sp, in ink. */
@Composable
@ReadOnlyComposable
fun atlasGroupTitleStyle(): TextStyle = TextStyle(
    fontFamily = funnelDisplay, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp,
    color = MaterialTheme.colorScheme.onBackground)

/** A number that stands on its own above what it counts: Funnel Display 500, 22 sp, in ink. */
@Composable
@ReadOnlyComposable
internal fun atlasFigureStyle(): TextStyle = atlasHeadlineSecondaryStyle().copy(color = MaterialTheme.colorScheme.onBackground)

/** EDITORIAL.md §1: the year or count on the headline's baseline. */
@Composable
@ReadOnlyComposable
internal fun atlasHeadlineSecondaryStyle(): TextStyle = TextStyle(
    fontFamily = funnelDisplay, fontWeight = FontWeight.Medium,
    fontSize = AtlasTokens.Type.HeadlineSecondarySize, lineHeight = 28.sp,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * Whether [title] can be set at the [AtlasHeadline.Page] size: it must fit
 * one line in [available] pixels. Pure, so it is unit-tested with a fake width.
 */
internal fun headlineFitsPage(titleWidthPx: Int, availablePx: Int): Boolean =
    availablePx > 0 && titleWidthPx <= availablePx

/**
 * EDITORIAL-0 (#2027): the headline block under the slim bar. The title is
 * one TalkBack heading; the secondary and count follow as plain text.
 */
@Composable
private fun AtlasHeadlineBlock(
    title: String,
    secondary: String?,
    subtitle: String?,
    headline: AtlasHeadline,
    maxLines: Int,
    titleTag: String,
    modifier: Modifier = Modifier,
    twoLinePage: Boolean = false,
    titleIsLive: Boolean = false
) {
    val ink = MaterialTheme.colorScheme.onBackground
    val page = MaterialTheme.typography.displayMedium.copy(color = ink)
    val sub = MaterialTheme.typography.headlineLarge.copy(color = ink)
    val secondaryStyle = atlasHeadlineSecondaryStyle()
    val measurer = rememberTextMeasurer()
    Column(
        modifier.fillMaxWidth()
            .padding(horizontal = AtlasSpace.Gutter)
            .padding(top = 8.dp, bottom = 10.dp)
            .testTag("atlas-header-headline")
    ) {
        if (title.isNotBlank()) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
            val secondaryPx = if (secondary.isNullOrBlank()) 0
                else measurer.measure(secondary, secondaryStyle, maxLines = 1).size.width + gap
            val available = constraints.maxWidth - secondaryPx
            fun widthOf(text: String) = measurer.measure(text, page, maxLines = 1, softWrap = false,
                constraints = Constraints()).size.width
            val style = if (headline == AtlasHeadline.Page && (headlineFitsPage(widthOf(title), available) ||
                    twoLinePage && title.split(' ').all { headlineFitsPage(widthOf(it), available) } &&
                    measurer.measure(title, page, constraints = Constraints(
                        maxWidth = available.coerceAtLeast(0))).lineCount <= 2)) page else sub
            Row(Modifier.fillMaxWidth()) {
                Text(
                    title,
                    // The title takes the row; the secondary sits at its end on the
                    // same last baseline (no shared weights, which would halve the title).
                    modifier = Modifier.weight(1f)
                        .alignBy(LastBaseline)
                        .atlasHeadlineTitle()
                        .semantics { heading(); if (titleIsLive) liveRegion = LiveRegionMode.Polite }
                        .testTag(titleTag),
                    style = style,
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis
                )
                if (!secondary.isNullOrBlank()) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        secondary,
                        modifier = Modifier.alignBy(LastBaseline).testTag("atlas-header-secondary"),
                        style = secondaryStyle,
                        maxLines = 1
                    )
                }
            }
        }
        // #1779: never cut. A count is one line at the normal text size and takes the
        // lines it needs at a large one, or when an album adds a note to it.
        if (!subtitle.isNullOrBlank()) Text(
            subtitle,
            modifier = Modifier.testTag("atlas-header-subtitle"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Measured (so its children stay composed) but takes no space, draws nothing and is not announced. */
internal fun Modifier.atlasHeaderRowHidden(): Modifier = this
    .clearAndSetSemantics { }
    .layout { measurable, constraints ->
        measurable.measure(constraints)
        layout(0, 0) { }
    }

@Composable
private fun AtlasHeaderOverflow(items: List<AtlasHeaderMenuItem>, open: MutableState<Boolean>) {
    var expanded by open
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(AtlasSpace.MinimumTarget).testTag("atlas-header-more")
        ) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More options")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = {
                        val sub = item.subtitle
                        if (sub == null) Text(item.label) else Column {
                            Text(item.label)
                            Text(sub, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    enabled = item.enabled,
                    onClick = { expanded = false; item.onClick() },
                    trailingIcon = item.checked?.let { checked ->
                        {
                            Icon(
                                if (checked) Icons.Filled.CheckBox
                                else Icons.Filled.CheckBoxOutlineBlank,
                                contentDescription = null
                            )
                        }
                    },
                    modifier = Modifier.testTag(item.testTag).semantics {
                        item.checked?.let { selected = it }
                    }
                )
            }
        }
    }
}

/**
 * DESIGN-6 #136, Quiet Frame: the one shared quiet state for empty,
 * permission and error surfaces. Centred in the content area (above the
 * floating nav pill, so the bars never move), an optional 22 dp ink-muted
 * outline icon, one short sentence, an optional one-line body and at most one
 * next step that does the real recovery. No illustration or banner. Never
 * simulates a scanner, imported faces, cached photos or destructive actions.
 *
 * BRAND-V15 (#801, Quiet Frame v3 "Empty state"): the sentence uses the
 * section title role (Funnel Sans 600, 18 / 24 sp) in ink, the body the body
 * role in ink-secondary, and the one next step is the lapis action slab
 * (brand fill, white label, 24 dp radius, 48 dp tall) so it reads as the
 * thing to do. The heading and the action stay separate TalkBack stops.
 */
@Composable
fun AtlasEmptyState(
    title: String,
    explanation: String = "",
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    /** The floating nav pill's height where content draws under it; 0 on overlays. */
    bottomInset: Dp = LocalAtlasBottomChrome.current,
    /** Screen-specific test tags on the title and body text nodes. */
    titleTag: String = "atlas-quiet-title",
    bodyTag: String = "atlas-quiet-body",
    /** Compact media overlay: preserve shared typography and action semantics. */
    compact: Boolean = false
) {
    Column(
        modifier.then(if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
            .padding(bottom = bottomInset)
            .padding(horizontal = AtlasQuietState.SideMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                icon, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AtlasQuietState.IconSize).testTag("atlas-quiet-icon")
            )
            Spacer(Modifier.height(12.dp))
        }
        Text(
            title,
            modifier = Modifier.semantics { heading() }.testTag(titleTag),
            style = AtlasQuietState.titleStyle(),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        if (explanation.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                explanation, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                modifier = Modifier.testTag(bodyTag)
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(AtlasQuietState.ActionGap))
            AtlasQuietAction(actionLabel, onAction)
        }
    }
}

/**
 * BRAND-V15 (#801): the quiet state's one next step on the lapis action slab:
 * brand fill, white label, 24 dp radius, at least 48 dp tall. White on the
 * light fill is 8.36:1 and on the dark fill 6.67:1 (QUIET_FRAME.md colour).
 */
@Composable
internal fun AtlasQuietAction(
    label: String, onAction: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    tag: String = "atlas-empty-action", primary: Boolean = true
) {
    // One lapis action per screen (EDITORIAL.md): a second one beside it is ink on a quiet slab.
    Button(
        onClick = onAction,
        enabled = enabled,
        modifier = modifier.heightIn(min = AtlasSpace.MinimumTarget)
            .widthIn(min = AtlasQuietState.ActionMinWidth)
            .testTag(tag),
        shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
        colors = if (primary) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
        else ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
    ) { Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
}

/** Quiet Frame measures for [AtlasEmptyState] and [AtlasGalleryLoading]. */
object AtlasQuietState {
    /** QUIET_FRAME.md icons: 22 dp outline. The brief's 48 dp is only a ceiling. */
    val IconSize = 22.dp
    val SideMargin = 32.dp
    /** Gap above the action slab, so the sentence and its next step read as a pair. */
    val ActionGap = 16.dp
    /** A short label still gets a slab wide enough to aim at with a thumb. */
    val ActionMinWidth = 160.dp
    /** Space between the loading sphere's arc and its line. */
    val LoadingGap = 12.dp
    /** Brief state 7: show nothing at all for loads that finish sooner. */
    const val LoadingQuietMillis = 300L

    /** QUIET_FRAME.md v3 section title: Funnel Sans 600, 18 / 24 sp. */
    @Composable
    fun titleStyle(): TextStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
}

/**
 * BRAND-V15 (#801): the plain count beside the loading sphere, only when both
 * numbers are real: a known positive [total] and [done] within it. Grouped in
 * the phone's locale ("7.140 of 12.305" in Dutch, "7,140 of 12,305" in
 * English). Null otherwise, so an unknown total never borrows a fake count.
 */
fun atlasLoadingCount(
    done: Int?,
    total: Int?,
    locale: java.util.Locale = java.util.Locale.getDefault()
): String? {
    if (done == null || total == null || total <= 0 || done < 0 || done > total) return null
    val format = java.text.NumberFormat.getIntegerInstance(locale)
    return "${format.format(done)} of ${format.format(total)}"
}

/**
 * BRAND-V15 (#801): the loading line. With a real count it becomes
 * "Finding faces, 7.140 of 12.305"; the trailing ellipsis of an open-ended
 * message is dropped then, because the count already says it is going on.
 */
fun atlasLoadingLine(message: String, count: String?): String =
    if (count == null) message else "${message.trimEnd('…', '.', ' ')}, $count"

/**
 * DESIGN-6 #136 state 7: a load shows nothing for its first 300 ms, then one
 * small indicator and a short line at the same centre as [AtlasEmptyState],
 * so neither a fast load nor the empty result that follows makes it jump.
 * Never a full-screen spinner wall.
 *
 * BRAND-V15 (#801, Quiet Frame v3 "Loading"): the held sphere climbs its arc
 * beside the line, not above it. Callers that know a real [done] / [total]
 * count pass it: the sphere then sits at that point of the arc (determinate
 * progress for TalkBack) and the line carries the plain count. Without one it
 * stays indeterminate: no invented percentage, no endless fake progress.
 */
@Composable
fun AtlasGalleryLoading(
    message: String = "Loading photos…",
    modifier: Modifier = Modifier,
    bottomInset: Dp = LocalAtlasBottomChrome.current,
    compact: Boolean = false,
    done: Int? = null,
    total: Int? = null
) {
    // Explicit compact retry is user-initiated: show feedback immediately.
    var visible by remember(compact) { mutableStateOf(compact) }
    LaunchedEffect(compact) {
        if (compact) return@LaunchedEffect
        kotlinx.coroutines.delay(AtlasQuietState.LoadingQuietMillis)
        visible = true
    }
    val count = atlasLoadingCount(done, total)
    val line = atlasLoadingLine(message, count)
    val fraction = if (count != null) done!!.toFloat() / total!! else null
    Column(
        modifier.then(if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
            .padding(bottom = bottomInset)
            .padding(horizontal = AtlasQuietState.SideMargin)
            .semantics { stateDescription = line }
            .testTag("atlas-quiet-loading"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (visible) {
            // BRAND-L4 (#657) sphere; BRAND-V15 (#801): beside the line.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (fraction == null) AtlasLoadingArc(progress = null)
                else AtlasLoadingArc(progress = fraction)
                Spacer(Modifier.width(AtlasQuietState.LoadingGap))
                Text(line, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f, fill = false)
                        .testTag("atlas-quiet-loading-line"))
            }
        }
    }
}

/** Each line of a lede is exactly as high as its line height, so that a page can plan the lede before it is drawn. */
private val ledeLine = TextStyle(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

/**
 * EDITORIAL.md §2 day lede: the day number large and light (Funnel Display
 * 300, 44 sp, brand-text) beside two lines, the weekday (and place, when one
 * is known; never invented) in Funnel Sans 600 14 sp, and a plain count line.
 * One TalkBack stop that reads the whole date and count.
 */
@Composable
fun AtlasDayLede(
    dayNumber: String,
    weekdayLine: String,
    countLine: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = AtlasSpace.Gutter, vertical = 12.dp),
    /** A page that planned the lede's height says how far the count may run on. */
    countLines: Int = Int.MAX_VALUE,
    /** What TalkBack reads instead of the three texts, for a page that names the month elsewhere. */
    spoken: String? = null,
    trailing: @Composable () -> Unit = {}
) {
    Row(modifier.fillMaxWidth().padding(contentPadding)
        .then(if (spoken == null) Modifier.semantics(mergeDescendants = true) {}
            else Modifier.clearAndSetSemantics { contentDescription = spoken; heading() }),
        verticalAlignment = Alignment.CenterVertically) {
        Text(dayNumber, fontFamily = funnelDisplay, fontWeight = FontWeight.Light,
            fontSize = 44.sp, lineHeight = 48.sp, style = ledeLine, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(weekdayLine, fontFamily = funnelSans, fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp, lineHeight = 20.sp, style = ledeLine, color = MaterialTheme.colorScheme.onBackground)
            Text(countLine, style = MaterialTheme.typography.bodyMedium.merge(ledeLine),
                maxLines = countLines, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

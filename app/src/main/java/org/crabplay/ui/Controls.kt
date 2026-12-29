package org.crabplay.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.crabplay.R

val Accent: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
val Ink: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface
val Soft: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Night: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
val Panel: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface
val CardSurface: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerLow
val Control: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainer
val ControlElevated: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerHigh
val Hairline: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.outlineVariant
val Online: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.secondary
val OnlineContainer: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.secondaryContainer
val OnOnlineContainer: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSecondaryContainer
val Danger: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error
val DangerContainer: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.errorContainer
val OnDangerContainer: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onErrorContainer

val LocalWide = staticCompositionLocalOf { false }
val LocalIsTv = staticCompositionLocalOf { false }
val LocalPageInitialFocus = staticCompositionLocalOf<FocusRequester?> { null }

/** Requests focus and returns true only when a focusable node actually took focus. */
fun FocusRequester.tryFocus(): Boolean =
    runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)

@Immutable
data class FocusPalette(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val ring: Color,
    val surfaceFill: Color,
    val primaryFill: Color,
    val primaryGap: Color,
    val selectedFill: Color,
    val dangerFill: Color,
)

enum class FocusAccent(val id: String, @get:StringRes val labelRes: Int) {
    White("white", R.string.focus_color_white),
    Cyan("cyan", R.string.focus_color_cyan),
    Mint("mint", R.string.focus_color_mint),
    Violet("violet", R.string.focus_color_violet),
    Coral("coral", R.string.focus_color_coral);

    fun palette(dark: Boolean): FocusPalette = if (dark) darkPalette() else lightPalette()

    private fun darkPalette(): FocusPalette = when (this) {
        White -> FocusPalette(
            primary = Color(0xFFF2F5FA),
            onPrimary = Color(0xFF0E131B),
            primaryContainer = Color(0xFF263142),
            onPrimaryContainer = Color(0xFFF2F5FA),
            ring = Color(0xFFFFFFFF),
            surfaceFill = Color(0xFF253042),
            primaryFill = Color(0xFFFFFFFF),
            primaryGap = Color(0xFF0D1016),
            selectedFill = Color(0xFF334157),
            dangerFill = Color(0xFF542323),
        )
        Cyan -> FocusPalette(
            primary = Color(0xFF38D6FF),
            onPrimary = Color(0xFF031D26),
            primaryContainer = Color(0xFF123344),
            onPrimaryContainer = Color(0xFF9BEBFF),
            ring = Color(0xFF38D6FF),
            surfaceFill = Color(0xFF172E3D),
            primaryFill = Color(0xFF5CE0FF),
            primaryGap = Color(0xFF0D1016),
            selectedFill = Color(0xFF1B445A),
            dangerFill = Color(0xFF542323),
        )
        Mint -> FocusPalette(
            primary = Color(0xFF3EE8A5),
            onPrimary = Color(0xFF042117),
            primaryContainer = Color(0xFF13362B),
            onPrimaryContainer = Color(0xFF9AF5CE),
            ring = Color(0xFF3EE8A5),
            surfaceFill = Color(0xFF163029),
            primaryFill = Color(0xFF5FF0B6),
            primaryGap = Color(0xFF0D1016),
            selectedFill = Color(0xFF1A4738),
            dangerFill = Color(0xFF542323),
        )
        Violet -> FocusPalette(
            primary = Color(0xFFB388FF),
            onPrimary = Color(0xFF1B0A38),
            primaryContainer = Color(0xFF2D1F4D),
            onPrimaryContainer = Color(0xFFDEC9FF),
            ring = Color(0xFFB388FF),
            surfaceFill = Color(0xFF26203E),
            primaryFill = Color(0xFFC4A3FF),
            primaryGap = Color(0xFF0D1016),
            selectedFill = Color(0xFF3B2A63),
            dangerFill = Color(0xFF542323),
        )
        Coral -> FocusPalette(
            primary = Color(0xFFFF7336),
            onPrimary = Color(0xFF1D0B04),
            primaryContainer = Color(0xFF392017),
            onPrimaryContainer = Color(0xFFFFA982),
            ring = Color(0xFFFF7336),
            surfaceFill = Color(0xFF33231F),
            primaryFill = Color(0xFFFF8752),
            primaryGap = Color(0xFF0D1016),
            selectedFill = Color(0xFF4C2A1E),
            dangerFill = Color(0xFF542323),
        )
    }

    private fun lightPalette(): FocusPalette = when (this) {
        White -> FocusPalette(
            primary = Color(0xFF182230),
            onPrimary = Color(0xFFFAFBFD),
            primaryContainer = Color(0xFFDCE4F0),
            onPrimaryContainer = Color(0xFF151C28),
            ring = Color(0xFF151C28),
            surfaceFill = Color(0xFFE2E8F2),
            primaryFill = Color(0xFF263448),
            primaryGap = Color(0xFFFAFBFD),
            selectedFill = Color(0xFFCBD6E6),
            dangerFill = Color(0xFFFBCBCA),
        )
        Cyan -> FocusPalette(
            primary = Color(0xFF0277BD),
            onPrimary = Color(0xFFFAFBFD),
            primaryContainer = Color(0xFFD6EEFA),
            onPrimaryContainer = Color(0xFF014670),
            ring = Color(0xFF0277BD),
            surfaceFill = Color(0xFFDFF0FA),
            primaryFill = Color(0xFF0164A0),
            primaryGap = Color(0xFFFAFBFD),
            selectedFill = Color(0xFFBFE3F7),
            dangerFill = Color(0xFFFBCBCA),
        )
        Mint -> FocusPalette(
            primary = Color(0xFF0B7A56),
            onPrimary = Color(0xFFFAFBFD),
            primaryContainer = Color(0xFFD3F3E6),
            onPrimaryContainer = Color(0xFF054A33),
            ring = Color(0xFF0B7A56),
            surfaceFill = Color(0xFFD8F3E8),
            primaryFill = Color(0xFF086546),
            primaryGap = Color(0xFFFAFBFD),
            selectedFill = Color(0xFFB8EAD7),
            dangerFill = Color(0xFFFBCBCA),
        )
        Violet -> FocusPalette(
            primary = Color(0xFF6A35D9),
            onPrimary = Color(0xFFFAFBFD),
            primaryContainer = Color(0xFFE9DFFC),
            onPrimaryContainer = Color(0xFF3D168A),
            ring = Color(0xFF6A35D9),
            surfaceFill = Color(0xFFECE4FC),
            primaryFill = Color(0xFF5827BE),
            primaryGap = Color(0xFFFAFBFD),
            selectedFill = Color(0xFFD9C7FA),
            dangerFill = Color(0xFFFBCBCA),
        )
        Coral -> FocusPalette(
            primary = Color(0xFFC84308),
            onPrimary = Color(0xFFFAFBFD),
            primaryContainer = Color(0xFFFFE5D8),
            onPrimaryContainer = Color(0xFF7D2600),
            ring = Color(0xFFC84308),
            surfaceFill = Color(0xFFFCE8DE),
            primaryFill = Color(0xFFAF3805),
            primaryGap = Color(0xFFFAFBFD),
            selectedFill = Color(0xFFFFD4BE),
            dangerFill = Color(0xFFFBCBCA),
        )
    }

    companion object {
        fun fromId(id: String): FocusAccent = entries.find { it.id == id } ?: White
    }
}

val LocalDarkTheme = staticCompositionLocalOf { true }
val LocalFocusPalette = staticCompositionLocalOf { FocusAccent.White.palette(dark = true) }

enum class FocusRole { Surface, Primary, Selected, Danger }

val Corners = RoundedCornerShape(14.dp)
val CardCorners = RoundedCornerShape(16.dp)
val PillShape = RoundedCornerShape(50)

val TabularStyle = TextStyle(fontFeatureSettings = "tnum")

private val darkColors = darkColorScheme(
    primary = Color(0xFFFF7336),
    onPrimary = Color(0xFF1D0B04),
    primaryContainer = Color(0xFF392017),
    onPrimaryContainer = Color(0xFFFFA982),
    secondary = Color(0xFF4FD99F),
    onSecondary = Color(0xFF062117),
    secondaryContainer = Color(0xFF15342A),
    onSecondaryContainer = Color(0xFF8BF0C4),
    background = Color(0xFF0D1016),
    onBackground = Color(0xFFF2F4F8),
    surface = Color(0xFF141922),
    onSurface = Color(0xFFF2F4F8),
    surfaceVariant = Color(0xFF283345),
    onSurfaceVariant = Color(0xFF9AA7BC),
    surfaceContainerLowest = Color(0xFF0A0D12),
    surfaceContainerLow = Color(0xFF171D28),
    surfaceContainer = Color(0xFF202836),
    surfaceContainerHigh = Color(0xFF273142),
    surfaceContainerHighest = Color(0xFF313D52),
    outline = Color(0xFF536075),
    outlineVariant = Color(0xFF273041),
    error = Color(0xFFFF756B),
    onError = Color(0xFF2A0806),
    errorContainer = Color(0xFF3E1B1B),
    onErrorContainer = Color(0xFFFFB4AE),
)

private val lightColors = lightColorScheme(
    primary = Color(0xFFC84308),
    onPrimary = Color(0xFFFAFBFD),
    primaryContainer = Color(0xFFFFE5D8),
    onPrimaryContainer = Color(0xFF7D2600),
    secondary = Color(0xFF0E7C5A),
    onSecondary = Color(0xFFFAFBFD),
    secondaryContainer = Color(0xFFD6F4E9),
    onSecondaryContainer = Color(0xFF074D37),
    background = Color(0xFFF3F5F9),
    onBackground = Color(0xFF151C28),
    surface = Color(0xFFFAFBFD),
    onSurface = Color(0xFF151C28),
    surfaceVariant = Color(0xFFDCE4F0),
    onSurfaceVariant = Color(0xFF516075),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCFDFF),
    surfaceContainer = Color(0xFFE9EEF5),
    surfaceContainerHigh = Color(0xFFDDE4EE),
    surfaceContainerHighest = Color(0xFFD1DAE7),
    outline = Color(0xFF8190A6),
    outlineVariant = Color(0xFFD5DDE8),
    error = Color(0xFFC62828),
    onError = Color(0xFFFAFBFD),
    errorContainer = Color(0xFFFDE3E2),
    onErrorContainer = Color(0xFF7F1414),
)

private fun appTypography(isTv: Boolean): Typography {
    val boost = if (isTv) 1.08f else 1f
    fun sp(v: Float) = (v * boost).sp
    return Typography(
        headlineMedium = TextStyle(
            fontSize = sp(26f),
            lineHeight = sp(32f),
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
        ),
        headlineSmall = TextStyle(
            fontSize = sp(21f),
            lineHeight = sp(27f),
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
        ),
        titleLarge = TextStyle(
            fontSize = sp(19f),
            lineHeight = sp(25f),
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.2).sp,
        ),
        titleMedium = TextStyle(
            fontSize = sp(16f),
            lineHeight = sp(22f),
            fontWeight = FontWeight.SemiBold,
        ),
        titleSmall = TextStyle(
            fontSize = sp(14f),
            lineHeight = sp(19f),
            fontWeight = FontWeight.SemiBold,
        ),
        bodyLarge = TextStyle(
            fontSize = sp(16f),
            lineHeight = sp(22f),
            fontWeight = FontWeight.Normal,
        ),
        bodyMedium = TextStyle(
            fontSize = sp(14f),
            lineHeight = sp(20f),
            fontWeight = FontWeight.Normal,
        ),
        labelLarge = TextStyle(
            fontSize = sp(15f),
            lineHeight = sp(20f),
            fontWeight = FontWeight.SemiBold,
        ),
        labelMedium = TextStyle(
            fontSize = sp(12.5f),
            lineHeight = sp(16f),
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.2.sp,
        ),
        labelSmall = TextStyle(
            fontSize = sp(11.5f),
            lineHeight = sp(15f),
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
        ),
    )
}

/**
 * Keeps generous breathing room above and below the focused item during D-pad and keyboard
 * navigation so headers and preceding items stay visible as the user moves up and down.
 */
@OptIn(ExperimentalFoundationApi::class)
internal val ComfortableBringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        val trailingEdge = offset + size
        val leadingMargin = containerSize * 0.30f
        val trailingMargin = containerSize * 0.20f
        val targetTop = leadingMargin.coerceAtMost((containerSize - size).coerceAtLeast(0f))
        val targetBottom = (containerSize - trailingMargin).coerceAtLeast(size)
        return when {
            size >= containerSize -> offset
            offset < targetTop -> offset - targetTop
            trailingEdge > targetBottom -> trailingEdge - targetBottom
            else -> 0f
        }
    }
}

/** Lets D-pad and arrow Up/Down always leave single-line text fields on remotes and keyboards. */
fun Modifier.dpadTextField(empty: Boolean = false): Modifier = composed {
    val focusManager = LocalFocusManager.current
    onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
            Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
            Key.DirectionLeft -> if (empty) focusManager.moveFocus(FocusDirection.Left) else false
            Key.DirectionRight -> if (empty) focusManager.moveFocus(FocusDirection.Right) else false
            else -> false
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlayTheme(
    wide: Boolean,
    theme: String,
    isTv: Boolean = false,
    focusColor: String = FocusAccent.White.id,
    content: @Composable () -> Unit,
) {
    val dark = when (theme) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    val activity = LocalActivity.current as? ComponentActivity
    val focusPalette = remember(focusColor, dark) { FocusAccent.fromId(focusColor).palette(dark) }
    val colors = remember(focusPalette, dark) {
        (if (dark) darkColors else lightColors).copy(
            primary = focusPalette.primary,
            onPrimary = focusPalette.onPrimary,
            primaryContainer = focusPalette.primaryContainer,
            onPrimaryContainer = focusPalette.onPrimaryContainer,
        )
    }
    val typography = remember(isTv) { appTypography(isTv) }
    LaunchedEffect(activity, dark) {
        val transparent = Color.Transparent.toArgb()
        val bars = if (dark) {
            SystemBarStyle.dark(transparent)
        } else {
            // Older versions without dark navigation icons need an opaque dark scrim.
            SystemBarStyle.light(transparent, darkColors.background.toArgb())
        }
        activity?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }
    MaterialTheme(colorScheme = colors, typography = typography) {
        CompositionLocalProvider(
            LocalWide provides wide,
            LocalIsTv provides isTv,
            LocalDarkTheme provides dark,
            LocalFocusPalette provides focusPalette,
            LocalBringIntoViewSpec provides ComfortableBringIntoViewSpec,
            LocalContentColor provides colors.onSurface,
            content = content,
        )
    }
}

private fun DrawScope.drawInsetOutline(
    shape: Shape,
    inset: Float,
    strokeWidth: Float,
    color: Color? = null,
    brush: Brush? = null,
) {
    val width = size.width - inset * 2f
    val height = size.height - inset * 2f
    if (width <= 0f || height <= 0f) return
    val style = Stroke(width = strokeWidth)
    val topLeft = Offset(inset, inset)
    val rectSize = Size(width, height)
    when (val outline = shape.createOutline(size, layoutDirection, this)) {
        is Outline.Rounded -> {
            val rr = outline.roundRect
            val uniform = rr.topLeftCornerRadius == rr.topRightCornerRadius &&
                rr.topLeftCornerRadius == rr.bottomLeftCornerRadius &&
                rr.topLeftCornerRadius == rr.bottomRightCornerRadius
            if (uniform) {
                val radius = CornerRadius(
                    (rr.topLeftCornerRadius.x - inset).coerceAtLeast(0f),
                    (rr.topLeftCornerRadius.y - inset).coerceAtLeast(0f),
                )
                if (brush != null) {
                    drawRoundRect(brush = brush, topLeft = topLeft, size = rectSize, cornerRadius = radius, style = style)
                } else if (color != null) {
                    drawRoundRect(color = color, topLeft = topLeft, size = rectSize, cornerRadius = radius, style = style)
                }
            } else {
                fun shrink(c: CornerRadius) = CornerRadius(
                    (c.x - inset).coerceAtLeast(0f),
                    (c.y - inset).coerceAtLeast(0f),
                )
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = inset,
                            top = inset,
                            right = size.width - inset,
                            bottom = size.height - inset,
                            topLeftCornerRadius = shrink(rr.topLeftCornerRadius),
                            topRightCornerRadius = shrink(rr.topRightCornerRadius),
                            bottomRightCornerRadius = shrink(rr.bottomRightCornerRadius),
                            bottomLeftCornerRadius = shrink(rr.bottomLeftCornerRadius),
                        ),
                    )
                }
                if (brush != null) {
                    drawPath(path = path, brush = brush, style = style)
                } else if (color != null) {
                    drawPath(path = path, color = color, style = style)
                }
            }
        }
        is Outline.Rectangle -> {
            if (brush != null) {
                drawRect(brush = brush, topLeft = topLeft, size = rectSize, style = style)
            } else if (color != null) {
                drawRect(color = color, topLeft = topLeft, size = rectSize, style = style)
            }
        }
        is Outline.Generic -> {
            if (brush != null) {
                drawOutline(outline = outline, brush = brush, style = style)
            } else if (color != null) {
                drawOutline(outline = outline, color = color, style = style)
            }
        }
    }
}

/**
 * Draws a crisp, solid focus outline strictly inside the element bounds so parent clipping
 * (SurfaceGroup, Form scroll, LazyColumn, SegmentedRow) never slices off its edges.
 */
fun Modifier.drawFocusRing(
    focused: Boolean,
    shape: Shape,
    role: FocusRole = FocusRole.Surface,
    border: BorderStroke? = null,
): Modifier = composed {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    val isTv = LocalIsTv.current
    val rimWidth = if (isTv) 3.dp else 2.dp
    val cutoutWidth = 2.dp
    val ringColor = when (role) {
        FocusRole.Danger -> colors.error
        else -> palette.ring
    }
    val progress by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "focusRing",
    )
    this.drawWithContent {
        drawContent()
        if (border != null && progress < 0.99f) {
            val widthPx = border.width.toPx()
            drawInsetOutline(
                shape = shape,
                inset = widthPx / 2f,
                strokeWidth = widthPx,
                brush = border.brush,
            )
        }
        if (progress > 0.01f) {
            val rimPx = rimWidth.toPx()
            if (role == FocusRole.Primary) {
                // Solid contrast gap so a solid focus ring remains distinct around filled primary buttons.
                val gapPx = cutoutWidth.toPx()
                drawInsetOutline(
                    shape = shape,
                    inset = rimPx + gapPx / 2f,
                    strokeWidth = gapPx,
                    color = palette.primaryGap.copy(alpha = progress),
                )
            }
            drawInsetOutline(
                shape = shape,
                inset = rimPx / 2f,
                strokeWidth = rimPx,
                color = ringColor.copy(alpha = progress),
            )
        }
    }
}

fun Modifier.focusableRow(
    focused: Boolean,
    onFocusChange: (Boolean) -> Unit,
    fill: Color = Color.Transparent,
    shape: Shape = RoundedCornerShape(12.dp),
    border: BorderStroke? = null,
    role: FocusRole = FocusRole.Surface,
): Modifier = composed {
    val palette = LocalFocusPalette.current
    val targetFill = when {
        !focused -> fill
        role == FocusRole.Primary -> palette.primaryFill
        role == FocusRole.Danger -> palette.dangerFill
        role == FocusRole.Selected -> palette.selectedFill
        else -> palette.surfaceFill
    }
    val animatedFill by animateColorAsState(
        targetValue = targetFill,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "focusableRowFill",
    )
    this
        // A quick D-pad move can enter and leave a row before it recomposes.
        .onFocusChanged { onFocusChange(it.isFocused) }
        .clip(shape)
        .background(animatedFill, shape)
        .drawFocusRing(focused = focused, shape = shape, role = role, border = border)
}

fun Modifier.focusableCard(
    shape: Shape = CardCorners,
    fill: Color? = null,
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val baseFill = fill ?: CardSurface
    this
        .focusableRow(
            focused = focused,
            onFocusChange = { focused = it },
            fill = baseFill,
            shape = shape,
            border = BorderStroke(1.dp, Hairline.copy(alpha = 0.75f)),
        )
        .focusable()
}

@Composable
fun appTextFieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = palette.surfaceFill,
        unfocusedContainerColor = colors.surfaceContainer.copy(alpha = 0.45f),
        disabledContainerColor = colors.surfaceContainer.copy(alpha = 0.25f),
        errorContainerColor = colors.errorContainer.copy(alpha = 0.35f),
        focusedBorderColor = palette.ring,
        unfocusedBorderColor = colors.outlineVariant,
        disabledBorderColor = colors.outlineVariant.copy(alpha = 0.5f),
        errorBorderColor = colors.error,
        focusedLabelColor = palette.ring,
        unfocusedLabelColor = colors.onSurfaceVariant,
        errorLabelColor = colors.error,
        cursorColor = palette.ring,
    )
}

@Composable
fun appSwitchColors(focused: Boolean): SwitchColors {
    val colors = MaterialTheme.colorScheme
    return SwitchDefaults.colors(
        checkedThumbColor = colors.onPrimary,
        checkedTrackColor = colors.primary,
        checkedBorderColor = colors.primary,
        uncheckedThumbColor = if (focused) colors.onSurface else colors.onSurfaceVariant,
        uncheckedTrackColor = colors.surfaceContainer,
        uncheckedBorderColor = if (focused) colors.onSurfaceVariant else colors.outline,
    )
}

fun Modifier.pressable(
    fill: Color = Color.Transparent,
    enabled: Boolean = true,
    shape: Shape = Corners,
    border: BorderStroke? = null,
    role: FocusRole? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val resolvedRole = role ?: when (fill) {
        colors.primary -> FocusRole.Primary
        colors.errorContainer -> FocusRole.Danger
        colors.primaryContainer -> FocusRole.Selected
        else -> FocusRole.Surface
    }
    this
        .alpha(if (enabled) 1f else 0.45f)
        .focusableRow(
            focused = focused,
            onFocusChange = {
                focused = it
                onFocusChange?.invoke(it)
            },
            fill = fill,
            shape = shape,
            border = border,
            role = resolvedRole,
        )
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
}

@Composable
fun Action(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    subtle: Boolean = false,
    enabled: Boolean = true,
    compact: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val fill = when {
        primary -> colors.primary
        danger -> colors.errorContainer
        subtle -> Color.Transparent
        else -> colors.surfaceContainer
    }
    val ink = when {
        primary -> colors.onPrimary
        danger -> colors.onErrorContainer
        else -> colors.onSurface
    }
    val border = when {
        subtle -> BorderStroke(1.dp, colors.outlineVariant)
        danger -> BorderStroke(1.dp, colors.error.copy(alpha = 0.35f))
        !primary -> BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f))
        else -> null
    }
    val role = when {
        primary -> FocusRole.Primary
        danger -> FocusRole.Danger
        else -> FocusRole.Surface
    }
    val minHeight = if (compact) 42.dp else if (LocalIsTv.current) 52.dp else 48.dp
    Row(
        modifier
            .heightIn(min = minHeight)
            .pressable(fill = fill, enabled = enabled, border = border, role = role, onClick = onClick)
            .padding(
                horizontal = if (compact) 14.dp else 18.dp,
                vertical = if (compact) 8.dp else 11.dp,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            CompositionLocalProvider(LocalContentColor provides ink) {
                leading()
            }
            Spacer(Modifier.size(8.dp))
        }
        Text(
            text = label,
            color = ink,
            style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun Tool(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    tint: Color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else LocalContentColor.current,
) {
    var focused by remember { mutableStateOf(false) }
    val fill = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val iconTint = if (focused && !active) Ink else tint
    Box(
        modifier
            .size(44.dp)
            .pressable(
                fill = fill,
                shape = CircleShape,
                role = if (active) FocusRole.Selected else FocusRole.Surface,
                onFocusChange = { focused = it },
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = iconTint)
    }
}

@Composable
fun Tool(
    label: String,
    onClick: () -> Unit,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    tint: Color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else LocalContentColor.current,
) {
    var focused by remember { mutableStateOf(false) }
    val fill = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val iconTint = if (focused && !active) Ink else tint
    Box(
        modifier
            .size(44.dp)
            .pressable(
                fill = fill,
                shape = CircleShape,
                role = if (active) FocusRole.Selected else FocusRole.Surface,
                onFocusChange = { focused = it },
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, Modifier.size(22.dp), tint = iconTint)
    }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.headlineMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Caption(
    text: String,
    modifier: Modifier = Modifier,
    lines: Int = Int.MAX_VALUE,
    color: Color = Soft,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Form(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val isTv = LocalIsTv.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Column(
        modifier
            .widthIn(max = if (isTv) 760.dp else 680.dp)
            .fillMaxWidth()
            .focusProperties {
                onExit = {
                    if (requestedFocusDirection == FocusDirection.Up && scroll.value > 0) {
                        scope.launch { scroll.animateScrollTo(0) }
                        cancelFocusChange()
                    }
                }
            }
            .focusGroup()
            .verticalScroll(scroll)
            .padding(
                start = if (isTv) 8.dp else 4.dp,
                end = if (isTv) 8.dp else 4.dp,
                top = 10.dp,
                bottom = if (isTv) 44.dp else 28.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
fun SectionHeader(
    @StringRes title: Int,
    modifier: Modifier = Modifier,
    @StringRes subtitle: Int = 0,
) {
    Column(
        modifier = modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = stringResource(title).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = Accent,
            letterSpacing = 0.9.sp,
            fontWeight = FontWeight.Bold,
        )
        if (subtitle != 0) {
            Caption(stringResource(subtitle))
        }
    }
}

@Composable
fun SurfaceGroup(
    modifier: Modifier = Modifier,
    padding: Dp = 0.dp,
    spacing: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CardCorners,
        color = CardSurface,
        border = BorderStroke(1.dp, Hairline.copy(alpha = 0.8f)),
    ) {
        Column(
            modifier = Modifier.padding(padding),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

@Composable
fun GroupDivider(inset: Dp = 16.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = inset),
        thickness = 1.dp,
        color = Hairline.copy(alpha = 0.65f),
    )
}

@Composable
fun SettingRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null,
    enabled: Boolean = true,
    showChevron: Boolean = true,
    icon: (@Composable () -> Unit)? = null,
    badge: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    var focused by remember { mutableStateOf(false) }
    val iconBoxBg by animateColorAsState(
        targetValue = if (focused) colors.primaryContainer else Control,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "settingIconBg",
    )
    val iconFg by animateColorAsState(
        targetValue = if (focused) colors.primary else colors.onSurfaceVariant,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "settingIconFg",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (LocalIsTv.current) 60.dp else 56.dp)
            .pressable(
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
                onFocusChange = { focused = it },
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBoxBg),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides iconFg) {
                    icon()
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) Ink else Soft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Caption(subtitle, lines = 2)
            }
        }
        if (badge != null) {
            badge()
        } else if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (focused) Ink else Soft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showChevron) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (focused) palette.ring else Soft,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun ListButton(
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    compact: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 42.dp else if (LocalIsTv.current) 52.dp else 48.dp)
            .semantics { this.selected = selected }
            .pressable(
                fill = if (selected) colors.primaryContainer else Color.Transparent,
                shape = RoundedCornerShape(12.dp),
                role = if (selected) FocusRole.Selected else FocusRole.Surface,
                onFocusChange = { focused = it },
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        val color = if (selected) colors.onPrimaryContainer else Ink
        val iconColor = if (selected || focused) colors.primary else Soft
        CompositionLocalProvider(LocalContentColor provides iconColor) {
            icon()
        }
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = color,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        trailing()
    }
}

@Composable
fun StatusPill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Soft,
    containerColor: Color = Control,
    dotColor: Color? = null,
) {
    Row(
        modifier = modifier
            .clip(PillShape)
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dotColor != null) {
            Box(Modifier.size(7.dp).background(dotColor, CircleShape))
        }
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SegmentedRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    initialFocus: FocusRequester? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Corners)
            .background(Control)
            .border(1.dp, Hairline.copy(alpha = 0.7f), Corners)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = if (LocalIsTv.current) 46.dp else 40.dp)
                    .then(if (selected && initialFocus != null) Modifier.focusRequester(initialFocus) else Modifier)
                    .semantics { this.selected = selected }
                    .pressable(
                        fill = if (selected) colors.primary else Color.Transparent,
                        enabled = enabled,
                        shape = RoundedCornerShape(10.dp),
                        role = if (selected) FocusRole.Primary else FocusRole.Surface,
                        onClick = { onSelect(index) },
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) colors.onPrimary else Ink,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(1.dp, Hairline.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Soft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.merge(TabularStyle),
            color = if (accent) Accent else Ink,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun InlineBanner(
    text: String,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val bg = if (error) colors.errorContainer else colors.surfaceContainer
    val fg = if (error) colors.onErrorContainer else colors.onSurface
    val borderColor = if (error) colors.error.copy(alpha = 0.45f) else colors.outlineVariant
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Corners)
            .background(bg)
            .border(1.dp, borderColor, Corners)
            .padding(start = 14.dp, end = if (onDismiss != null) 4.dp else 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (error) Icons.Default.Warning else Icons.Default.Info,
            contentDescription = null,
            tint = if (error) colors.error else colors.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = fg,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (onDismiss != null) {
            Tool(stringResource(R.string.close), onDismiss, Icons.Default.Close, tint = fg)
        }
    }
}

@Composable
fun Confirm(
    title: String,
    label: String,
    dismiss: () -> Unit,
    destructive: Boolean = false,
    proceed: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = Panel,
        shape = CardCorners,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = Ink,
            )
        },
        dismissButton = {
            Action(stringResource(R.string.cancel), dismiss, compact = true)
        },
        confirmButton = {
            Action(
                label = label,
                onClick = proceed,
                primary = !destructive,
                danger = destructive,
                compact = true,
            )
        },
    )
}

fun Context.copyLink(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("CrabPlay", text))
    if (android.os.Build.VERSION.SDK_INT < 33) {
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }
}

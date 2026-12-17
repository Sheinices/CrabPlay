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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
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

@Composable
fun PlayTheme(
    wide: Boolean,
    theme: String,
    isTv: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (theme) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    val activity = LocalActivity.current as? ComponentActivity
    val colors = if (dark) darkColors else lightColors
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
            LocalContentColor provides colors.onSurface,
            content = content,
        )
    }
}

fun Modifier.pressable(
    fill: Color = Color.Transparent,
    enabled: Boolean = true,
    shape: Shape = Corners,
    border: BorderStroke? = null,
    scaleOnFocus: Boolean = false,
    onClick: () -> Unit,
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val isTv = LocalIsTv.current
    val isPrimary = fill == colors.primary
    val isDanger = fill == colors.errorContainer
    val targetFill = when {
        !focused -> fill
        isPrimary -> colors.onPrimaryContainer
        isDanger -> colors.errorContainer
        fill == colors.primaryContainer -> colors.primaryContainer
        fill == Color.Transparent -> colors.surfaceContainer
        else -> colors.surfaceContainerHigh
    }
    val animatedFill by animateColorAsState(
        targetValue = targetFill,
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "pressableFill",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused && (isTv || scaleOnFocus)) 1.02f else 1f,
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "pressableScale",
    )
    val focusRingColor = when {
        isPrimary -> colors.onSurface
        isDanger -> colors.error
        else -> colors.primary
    }
    val focusBorderWidth = if (isTv) 2.5.dp else 2.dp
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .alpha(if (enabled) 1f else 0.45f)
        .onFocusChanged { focused = it.isFocused }
        .clip(shape)
        .background(animatedFill, shape)
        .then(
            when {
                focused -> Modifier.border(focusBorderWidth, focusRingColor, shape)
                border != null -> Modifier.border(border, shape)
                else -> Modifier
            }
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
    val minHeight = if (compact) 42.dp else if (LocalIsTv.current) 52.dp else 48.dp
    Row(
        modifier
            .heightIn(min = minHeight)
            .pressable(fill = fill, enabled = enabled, border = border, scaleOnFocus = primary, onClick = onClick)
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
    val fill = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Box(
        modifier.size(44.dp).pressable(fill = fill, shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = tint)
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
    val fill = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Box(
        modifier.size(44.dp).pressable(fill = fill, shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, Modifier.size(22.dp), tint = tint)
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
fun Form(content: @Composable ColumnScope.() -> Unit) {
    val isTv = LocalIsTv.current
    Column(
        Modifier
            .widthIn(max = if (isTv) 760.dp else 680.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 2.dp,
                end = 2.dp,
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (LocalIsTv.current) 60.dp else 56.dp)
            .pressable(enabled = enabled, shape = RoundedCornerShape(12.dp), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Control),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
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
                color = Soft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showChevron) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Soft,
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
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 42.dp else if (LocalIsTv.current) 52.dp else 48.dp)
            .semantics { this.selected = selected }
            .pressable(
                fill = if (selected) colors.primaryContainer else Color.Transparent,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        val color = if (selected) colors.onPrimaryContainer else Ink
        val iconColor = if (selected) colors.primary else Soft
        CompositionLocalProvider(LocalContentColor provides iconColor) {
            icon()
        }
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = color,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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
                    .semantics { this.selected = selected }
                    .pressable(
                        fill = if (selected) colors.primary else Color.Transparent,
                        enabled = enabled,
                        shape = RoundedCornerShape(10.dp),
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

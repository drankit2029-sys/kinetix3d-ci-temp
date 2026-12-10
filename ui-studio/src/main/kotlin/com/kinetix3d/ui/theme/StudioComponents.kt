package com.kinetix3d.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.render.RenderStats
import java.util.Locale

@Composable
fun ObsidianCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(ObsidianCard, RoundedCornerShape(10.dp))
                .border(1.dp, ObsidianHairline, RoundedCornerShape(10.dp))
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun ObsidianSegmentedBar(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minTouchTarget: Dp = 44.dp,
    /** Equal-weight, non-scrolling cells so every label stays on-screen (Display 0 export). */
    equalWeight: Boolean = false,
) {
    val verticalPadding = if (minTouchTarget < 40.dp) 4.dp else 8.dp
    Row(
        modifier =
            modifier
                .background(Color(0xFF0D1016), RoundedCornerShape(8.dp))
                .border(1.dp, ObsidianHairline, RoundedCornerShape(8.dp))
                .padding(3.dp)
                .then(if (equalWeight) Modifier else Modifier.horizontalScroll(rememberScrollState())),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val bg = if (selected) ObsidianElevated else Color.Transparent
            val fg = if (selected) KinetixCyan else InkSecondary
            Box(
                modifier =
                    Modifier
                        .then(if (equalWeight) Modifier.weight(1f) else Modifier)
                        .widthIn(min = minTouchTarget)
                        .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                        .clip(RoundedCornerShape(6.dp))
                        .background(bg)
                        .clickable(role = Role.Tab) { onSelect(index) }
                        .padding(horizontal = if (equalWeight) 2.dp else 12.dp, vertical = verticalPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style =
                        if (label.any { it.isDigit() }) {
                            MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
                        } else {
                            MaterialTheme.typography.labelLarge
                        },
                )
            }
        }
    }
}

@Composable
fun ObsidianIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minTouchTarget: Dp = 44.dp,
    tint: Color = InkPrimary,
    enabled: Boolean = true,
) {
    val actualTint = if (enabled) tint else InkMuted
    Box(
        modifier =
            modifier
                .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = actualTint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun ObsidianPillBadge(
    text: String,
    modifier: Modifier = Modifier,
    statusColor: Color? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(999.dp)
    val base =
        modifier
            .background(Color(0xCC12151B), shape)
            .border(1.dp, ObsidianHairline, shape)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    val clickableMod = if (onClick != null) base.clickable(role = Role.Button, onClick = onClick) else base
    Row(
        modifier = clickableMod,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (statusColor != null) {
            Box(Modifier.size(6.dp).background(statusColor, CircleShape))
        }
        Text(
            text = text,
            color = InkPrimary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        )
    }
}

internal fun sanitizeTelemetryDisplayName(rawName: String): String {
    val stem = rawName.substringBeforeLast('.').trim()
    if (stem.isEmpty()) return "Clip"
    val hexPrefix = stem.substringBefore('_')
    val isHashLike =
        hexPrefix.length >= 24 &&
            hexPrefix.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    return if (isHashLike) "Clip" else stem
}

@Composable
fun PreviewTelemetryPill(
    statsProvider: () -> RenderStats,
    displayName: String,
    isProxy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Read stats strictly in this leaf scope so 4Hz updates don't recompose the app root.
    val stats = statsProvider()
    val fps = stats.fps.toInt().coerceAtLeast(0)
    val quality = if (isProxy) "PROXY" else "LIVE"
    val label = "${displayName.take(22)} · $fps fps · $quality"
    ObsidianPillBadge(
        text = label,
        statusColor =
            if (fps >= 50) {
                KinetixCyan
            } else if (fps > 0) {
                KinetixAmber
            } else {
                InkMuted
            },
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
fun ObsidianDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable (() -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = ObsidianPanel,
        titleContentColor = InkPrimary,
        textContentColor = InkSecondary,
        iconContentColor = KinetixCyan,
        title = title,
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObsidianBottomSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    title: String,
    sheetGesturesEnabled: Boolean = true,
    shouldDismissOnBackPress: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = sheetGesturesEnabled,
        properties =
            androidx.compose.material3.ModalBottomSheetProperties(
                shouldDismissOnBackPress = shouldDismissOnBackPress,
            ),
        containerColor = ObsidianPanel,
        contentColor = InkPrimary,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .background(ObsidianHairline, RoundedCornerShape(2.dp)),
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, color = InkPrimary, fontWeight = FontWeight.SemiBold)
            content()
            Spacer(Modifier.height(16.dp))
        }
    }
}

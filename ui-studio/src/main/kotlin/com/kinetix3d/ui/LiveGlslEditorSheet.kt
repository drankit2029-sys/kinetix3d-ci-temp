/*
 * Kinetix3D Studio — :ui-studio
 * Obsidian live GLSL editor sheet with a DECOUPLED compile-error UI model
 * ([GlslCompileErrorUi]) so :ui-studio never imports :engine-render's error
 * type.
 *
 * In portrait the bottom-sheet drag gestures are disabled
 * (sheetGesturesEnabled = false) so scrolling code never fights the sheet, and
 * Modifier.onFocusChanged is forwarded through
 * onTextInputOrModalActiveChange for 6D's IME / keyboard guard.
 */

package com.kinetix3d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.ui.theme.InkMuted
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixDanger
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.ObsidianBottomSheet
import com.kinetix3d.ui.theme.ObsidianCanvas
import com.kinetix3d.ui.theme.ObsidianElevated
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.ObsidianPillBadge

/**
 * Pure-UI compile error: line number + message. Defined inside :ui-studio so
 * no :engine-render import leaks into the editor sheet.
 */
data class GlslCompileErrorUi(
    val lineNumber: Int,
    val message: String,
)

/** Portrait sheets disable drag gestures so code scrolling stays authoritative. */
fun liveGlslSheetGesturesEnabled(layoutMode: StudioLayoutMode): Boolean =
    layoutMode != StudioLayoutMode.COMPACT_PORTRAIT

/** Minimum touch target for the Reset / Apply actions. */
val GLSL_ACTION_MIN_TARGET = 44.dp

/**
 * Lightweight recipe UI model. Defined inside :ui-studio so the editor sheet
 * stays DECOUPLED from :engine-render (no GlslRecipe import leaks in).
 */
data class GlslRecipeUi(
    val id: String,
    val name: String,
    val source: String,
)

/**
 * Obsidian live GLSL editor, hostable in [ObsidianBottomSheet] or a side panel.
 *
 * @param source current shader text (initial draft value)
 * @param onSourceChange called on every edit
 * @param onApply apply the draft
 * @param onReset reset the draft to [source]
 * @param onTextInputOrModalActiveChange true while sheet/field active, false on dismiss/dispose
 * @param compileError optional decoupled compile error
 * @param layoutMode portrait disables bottom-sheet drag gestures
 */
@Composable
fun LiveGlslEditorSheet(
    source: String,
    onSourceChange: (String) -> Unit,
    onApply: (String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onTextInputOrModalActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    sheetHosted: Boolean = true,
    compileError: GlslCompileErrorUi? = null,
    layoutMode: StudioLayoutMode = StudioLayoutMode.COMPACT_PORTRAIT,
    title: String = "Live GLSL",
    recipes: List<GlslRecipeUi> = emptyList(),
) {
    val touchTarget = Stage3DViewportMath.touchTarget(layoutMode, 0)
    val actionTarget = maxOf(GLSL_ACTION_MIN_TARGET, touchTarget)
    var draft by remember(source) { mutableStateOf(source) }
    var fieldFocused by remember { mutableStateOf(false) }
    val activeChangeState = rememberUpdatedState(onTextInputOrModalActiveChange)
    val gesturesEnabled = liveGlslSheetGesturesEnabled(layoutMode)

    LaunchedEffect(visible, fieldFocused) {
        activeChangeState.value(visible || fieldFocused)
    }
    DisposableEffect(Unit) {
        onDispose { activeChangeState.value(false) }
    }

    fun dismiss() {
        activeChangeState.value(false)
        onDismiss()
    }

    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ObsidianPillBadge(text = "GLSL ES 3.00", statusColor = KinetixCyan)
                Spacer(Modifier.weight(1f))
                ObsidianPillBadge(
                    text = if (gesturesEnabled) "SHEET DRAG" else "SCROLL LOCKED",
                    statusColor = if (gesturesEnabled) InkMuted else KinetixCyan,
                )
            }

            // 1-tap horizontal recipe strip above the code editor.
            if (recipes.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(recipes, key = { it.id }) { recipe ->
                        GlslRecipeChip(
                            label = recipe.name,
                            onClick = {
                                draft = recipe.source
                                onSourceChange(recipe.source)
                                onApply(recipe.source)
                            },
                        )
                    }
                }
            }

            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 320.dp)
                        .background(ObsidianCanvas, RoundedCornerShape(8.dp))
                        .border(
                            1.dp,
                            if (compileError != null) KinetixDanger else ObsidianHairline,
                            RoundedCornerShape(8.dp),
                        ).padding(10.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = "// fragment shader source…",
                        color = InkMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        onSourceChange(it)
                    },
                    textStyle =
                        TextStyle(
                            color = InkPrimary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                    cursorBrush = SolidColor(KinetixCyan),
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .onFocusChanged { focus ->
                                fieldFocused = focus.isFocused
                                activeChangeState.value(visible || focus.isFocused)
                            },
                )
            }

            if (compileError != null) {
                GlslErrorBanner(error = compileError, draft = draft)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlslActionButton(
                    label = "Reset",
                    onClick = {
                        draft = source
                        onReset()
                    },
                    modifier = Modifier.weight(1f),
                    minTouchTarget = actionTarget,
                )
                GlslActionButton(
                    label = "Apply",
                    onClick = { onApply(draft) },
                    modifier = Modifier.weight(1f),
                    accent = true,
                    minTouchTarget = actionTarget,
                )
            }
        }
    }

    if (sheetHosted) {
        ObsidianBottomSheet(
            show = visible,
            onDismiss = ::dismiss,
            title = title,
            sheetGesturesEnabled = gesturesEnabled,
        ) {
            Box(modifier = modifier) { content() }
        }
    } else {
        if (!visible) return
        Column(
            modifier =
                modifier
                    .fillMaxWidth()
                    .background(ObsidianPanel)
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, color = InkPrimary, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun GlslRecipeChip(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .defaultMinSize(minHeight = 44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ObsidianElevated)
                .border(1.dp, KinetixCyan, RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = InkPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GlslErrorBanner(
    error: GlslCompileErrorUi,
    draft: String,
) {
    val offendingLine = draft.lines().getOrNull(error.lineNumber - 1)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(Color(0x33EF4444), RoundedCornerShape(8.dp))
                .border(1.dp, KinetixDanger, RoundedCornerShape(8.dp))
                .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ObsidianPillBadge(text = "L${error.lineNumber}", statusColor = KinetixDanger)
            Text(
                text = error.message,
                color = KinetixDanger,
                fontSize = 10.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (offendingLine != null) {
            Text(
                text = "${error.lineNumber}: $offendingLine",
                color = InkSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GlslActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    minTouchTarget: Dp = GLSL_ACTION_MIN_TARGET,
) {
    Box(
        modifier =
            modifier
                .defaultMinSize(minHeight = minTouchTarget)
                .clip(RoundedCornerShape(8.dp))
                .background(if (accent) KinetixCyan else ObsidianElevated)
                .border(1.dp, if (accent) KinetixCyan else ObsidianHairline, RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (accent) KinetixOnCyan else InkPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

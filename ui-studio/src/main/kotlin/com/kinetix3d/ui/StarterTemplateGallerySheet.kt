/*
 * Kinetix3D Studio — :ui-studio
 * Zero-permission cold-start starter template gallery (TASK-007H).
 *
 * TASK-007I-D §1: hosted as a warm, permanently-mounted in-window overlay
 * inside StudioDialogHost. The pre-composed 6-card Column (never a
 * LazyColumn) stays mounted for the lifetime of the studio; open/close is
 * driven purely in the draw/graphicsLayer phase by a single
 * animateFloatAsState progress value, so opening performs zero
 * recomposition of the cards and zero Android DialogWindow creation.
 * While hidden (!visible && progress == 0f) there is zero pointer or
 * scroll leakage: zIndex -1, scrim has no clickable, the sheet card has
 * no pointer consumption, the list scroll and every Use Template button
 * are enabled = visible, and BackHandler is enabled only when visible.
 * Reads zero playhead state, so KinetixRecomp == 0.
 */

package com.kinetix3d.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kinetix3d.model.StarterTemplate
import com.kinetix3d.model.StarterTemplateCatalog
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianHairline
import com.kinetix3d.ui.theme.ObsidianPanel
import com.kinetix3d.ui.theme.ObsidianPillBadge

@Composable
fun StarterTemplateGallerySheet(
    visible: Boolean,
    templates: List<StarterTemplate> = StarterTemplateCatalog.ALL,
    onSelectTemplate: (StarterTemplate) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress by
        animateFloatAsState(
            targetValue = if (visible) 1f else 0f,
            animationSpec = tween(durationMillis = 240),
            label = "starterSheet",
        )
    BackHandler(enabled = visible) { onDismiss() }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(if (visible || progress > 0f) 30f else -1f)
                .graphicsLayer {
                    alpha = progress
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
                    .then(
                        if (visible) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismiss,
                            )
                        } else {
                            Modifier
                        },
                    ),
        )
        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .graphicsLayer { translationY = (1f - progress) * 96.dp.toPx() }
                    .background(ObsidianPanel, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .navigationBarsPadding()
                    .then(
                        if (visible) {
                            Modifier.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent().changes.forEach { it.consume() }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        },
                    ).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 10.dp, bottom = 6.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .background(ObsidianHairline, RoundedCornerShape(2.dp)),
            )
            Text(
                text = "Starter Templates",
                color = InkPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState(), enabled = visible)
                        .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "No permissions needed — pick a look and make it yours.",
                    color = InkSecondary,
                    fontSize = 12.sp,
                )
                templates.forEach { template ->
                    ObsidianCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ObsidianPillBadge(text = template.aspectLabel)
                            ObsidianPillBadge(text = template.category)
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = starterTemplateDurationLabel(template.durationUs),
                                color = InkSecondary,
                                fontSize = 11.sp,
                            )
                        }
                        Text(
                            text = template.name,
                            color = InkPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = template.description,
                            color = InkSecondary,
                            fontSize = 12.sp,
                        )
                        Button(
                            onClick = { onSelectTemplate(template) },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 44.dp),
                            enabled = visible,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = KinetixCyan,
                                    contentColor = KinetixOnCyan,
                                ),
                        ) {
                            Text(
                                text = "Use Template",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun starterTemplateDurationLabel(durationUs: Long): String {
    val seconds = durationUs / 1_000_000L
    val remainder = durationUs % 1_000_000L
    return if (remainder == 0L) "${seconds}s" else "$seconds.${remainder / 100_000L}s"
}

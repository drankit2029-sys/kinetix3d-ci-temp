/*
 * Kinetix3D Studio — :ui-studio
 * Zero-permission cold-start starter template gallery (TASK-007H).
 *
 * TASK-007I-C §1.3: hosted as an in-window animated overlay (no new Android
 * DialogWindow / ComposeView), so opening it is a single composite animation
 * instead of a modal-sheet cold start. Reads zero playhead state, so opening
 * or scrolling the gallery never recomposes the studio root
 * (KinetixRecomp == 0 invariant).
 *
 * Warm keep-alive (TASK-007I-C follow-up from run4/run5 SM-M366B evidence):
 * the measured first open still paid a ~150 ms first-composition frame
 * (framestats 1-2 janky of 13), so the sheet content is composed once after
 * the first frame and kept mounted at alpha 0, placed far offscreen while
 * hidden so its pointer nodes can never intercept touches (exactly like the
 * §1.4 warm panes). The observable enter/exit
 * animation is unchanged: fade tween(150/120) and slide by sheet-height/3
 * with tween(180/140), driven by animateFloatAsState progress values.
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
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
    var contentWarmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        contentWarmed = true
    }
    val fadeProgress by
        animateFloatAsState(
            targetValue = if (visible) 1f else 0f,
            animationSpec = tween(if (visible) 150 else 120),
            label = "starterSheetFade",
        )
    val slideProgress by
        animateFloatAsState(
            targetValue = if (visible) 1f else 0f,
            animationSpec = tween(if (visible) 180 else 140),
            label = "starterSheetSlide",
        )
    BackHandler(enabled = visible) { onDismiss() }
    Box(modifier.fillMaxSize().zIndex(30f)) {
        if (contentWarmed) {
            // Hidden (warmed, alpha 0): place the whole sheet far offscreen so
            // its (disabled) pointer nodes can never intercept touches meant
            // for the studio below (run6 SM-M366B evidence: pill tap blocked).
            // During enter/exit animations (visible or fade in progress) it
            // stays onscreen.
            val onScreen = visible || fadeProgress > 0f
            Box(
                Modifier
                    .fillMaxSize()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            if (onScreen) {
                                placeable.place(0, 0)
                            } else {
                                placeable.place(-100000, -100000)
                            }
                        }
                    },
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.62f * fadeProgress))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                )
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .graphicsLayer {
                                // 0.01 floor while hidden: alpha-0 layers skip
                                // rasterization, which made the first visible
                                // frame pay panel raster (~32 ms, run8 evidence).
                                alpha = 0.01f + 0.99f * fadeProgress
                                translationY = (1f - slideProgress) * size.height / 3f
                            }.background(ObsidianPanel, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                            .navigationBarsPadding()
                            .clickable(enabled = false) {}
                            .padding(horizontal = 16.dp, vertical = 8.dp),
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
                    LazyColumn(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 480.dp)
                                .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = "subtitle") {
                            Text(
                                text = "No permissions needed — pick a look and make it yours.",
                                color = InkSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        items(items = templates, key = { it.id }) { template ->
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
    }
}

private fun starterTemplateDurationLabel(durationUs: Long): String {
    val seconds = durationUs / 1_000_000L
    val remainder = durationUs % 1_000_000L
    return if (remainder == 0L) "${seconds}s" else "$seconds.${remainder / 100_000L}s"
}

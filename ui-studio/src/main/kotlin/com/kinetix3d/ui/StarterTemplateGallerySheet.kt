/*
 * Kinetix3D Studio — :ui-studio
 * Zero-permission cold-start starter template gallery (TASK-007H).
 *
 * Hosted in ObsidianBottomSheet with a scrollable column (foldable/compact/
 * tablet-safe) and >= 44.dp 1-tap actions. Reads zero playhead state, so
 * opening or scrolling the gallery never recomposes the studio root
 * (KinetixRecomp == 0 invariant).
 */

package com.kinetix3d.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetix3d.model.StarterTemplate
import com.kinetix3d.model.StarterTemplateCatalog
import com.kinetix3d.ui.theme.InkPrimary
import com.kinetix3d.ui.theme.InkSecondary
import com.kinetix3d.ui.theme.KinetixCyan
import com.kinetix3d.ui.theme.KinetixOnCyan
import com.kinetix3d.ui.theme.ObsidianBottomSheet
import com.kinetix3d.ui.theme.ObsidianCard
import com.kinetix3d.ui.theme.ObsidianPillBadge

@Composable
fun StarterTemplateGallerySheet(
    visible: Boolean,
    templates: List<StarterTemplate> = StarterTemplateCatalog.ALL,
    onSelectTemplate: (StarterTemplate) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ObsidianBottomSheet(
        show = visible,
        onDismiss = onDismiss,
        title = "Starter Templates",
    ) {
        LazyColumn(
            modifier =
                modifier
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
    }
}

private fun starterTemplateDurationLabel(durationUs: Long): String {
    val seconds = durationUs / 1_000_000L
    val remainder = durationUs % 1_000_000L
    return if (remainder == 0L) "${seconds}s" else "$seconds.${remainder / 100_000L}s"
}

package com.qiyuanq05.helper.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.model.PipelineStepState
import com.qiyuanq05.helper.model.StepStatus
import com.qiyuanq05.helper.ui.theme.LocalAppleColors

/**
 * Signature Element: Live 4-stage installation ledger.
 * Uses consistent linear progress tracks (determinate when progress is known, indeterminate when waiting on pm install)
 * and pairs every status with a distinct glyph + color + text label.
 */
@Composable
fun PipelineCard(state: InstallerUiState) {
    PipelineStepsCard(
        steps = state.pipelineSteps,
        resultMessage = state.overallResultMessage,
        resultIsError = state.overallResultIsError
    )
}

@Composable
fun PipelineStepsCard(
    steps: List<PipelineStepState>,
    resultMessage: String?,
    resultIsError: Boolean
) {
    val colors = LocalAppleColors.current

    InsetGroupedCard {
        steps.forEachIndexed { idx, step ->
            PipelineStepRow(step = step)
            if (idx < steps.lastIndex) {
                HairlineDivider(startIndentDp = 50)
            }
        }

        if (resultMessage != null) {
            HairlineDivider(startIndentDp = 16)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (resultIsError) colors.signalRedSoftBg else colors.signalGreenSoftBg)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (resultIsError) Icons.Rounded.Cancel else Icons.Rounded.CheckCircle,
                    contentDescription = if (resultIsError) "失败" else "成功",
                    tint = if (resultIsError) colors.signalRed else colors.signalGreen,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = resultMessage,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = if (resultIsError) colors.signalRed else colors.signalGreen
                )
            }
        }
    }
}

@Composable
private fun PipelineStepRow(step: PipelineStepState) {
    val colors = LocalAppleColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Leading state glyph
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(22.dp),
            contentAlignment = Alignment.Center
        ) {
            when (step.status) {
                StepStatus.DONE -> Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "已完成",
                    tint = colors.signalGreen,
                    modifier = Modifier.size(22.dp)
                )

                StepStatus.FAILED -> Icon(
                    imageVector = Icons.Rounded.Cancel,
                    contentDescription = "失败",
                    tint = colors.signalRed,
                    modifier = Modifier.size(22.dp)
                )

                StepStatus.SKIPPED -> Icon(
                    imageVector = Icons.Rounded.RemoveCircleOutline,
                    contentDescription = "已跳过",
                    tint = colors.labelTertiary,
                    modifier = Modifier.size(20.dp)
                )

                StepStatus.RUNNING -> Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(colors.accentSoftBg),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                    )
                }

                StepStatus.PENDING -> Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(colors.tertiarySurface),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = step.id.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.labelSecondary
                    )
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = step.title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (step.status == StepStatus.RUNNING) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = when (step.status) {
                    StepStatus.PENDING, StepStatus.SKIPPED -> colors.labelSecondary
                    StepStatus.FAILED -> colors.signalRed
                    else -> colors.labelPrimary
                }
            )
            if (step.detail.isNotEmpty()) {
                Text(
                    text = step.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = when (step.status) {
                        StepStatus.FAILED -> colors.signalRed
                        StepStatus.RUNNING -> colors.accentOnSurfaceText
                        else -> colors.labelSecondary
                    }
                )
            }
            if (step.status == StepStatus.RUNNING) {
                Spacer(Modifier.height(2.dp))
                val p = step.progress
                if (p != null) {
                    LinearProgressIndicator(
                        progress = { p.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = colors.accent,
                        trackColor = colors.tertiarySurface,
                        strokeCap = StrokeCap.Round
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = colors.accent,
                        trackColor = colors.tertiarySurface,
                        strokeCap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

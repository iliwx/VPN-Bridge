package com.techube.vpnbridge.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.techube.vpnbridge.ui.theme.*

enum class LinkState { Off, Starting, On }

/**
 * The single control of the app: a VPN-style power button.
 * Off      -> muted grey ring
 * Starting -> orange arc sweeping around the ring
 * On       -> orange glyph with a slow breathing halo
 */
@Composable
fun PowerButton(state: LinkState, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "power")

    val sweepAngle by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "sweep",
    )
    val breathe by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathe",
    )

    Box(
        modifier = Modifier
            .size(196.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(196.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val ringRadius = size.minDimension * 0.34f
            val ringWidth = size.minDimension * 0.035f

            // breathing halo when connected: expands and fades in together, then contracts back
            if (state == LinkState.On) {
                val haloRadius = ringRadius * (1.14f + breathe * 0.16f)
                val haloAlpha = 0.08f + breathe * 0.20f
                drawCircle(
                    color = Accent.copy(alpha = haloAlpha * 0.5f),
                    radius = haloRadius * 1.10f,
                    center = center,
                    style = Stroke(width = ringWidth * 1.3f),
                )
                drawCircle(
                    color = Accent.copy(alpha = haloAlpha),
                    radius = haloRadius,
                    center = center,
                    style = Stroke(width = ringWidth * 2.0f),
                )
            }

            // static track
            drawCircle(
                color = LineColor,
                radius = ringRadius,
                center = center,
                style = Stroke(width = ringWidth),
            )

            // sweeping arc while starting
            if (state == LinkState.Starting) {
                rotate(degrees = sweepAngle, pivot = center) {
                    drawArc(
                        color = Accent,
                        startAngle = -90f,
                        sweepAngle = 96f,
                        useCenter = false,
                        topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                        size = Size(ringRadius * 2, ringRadius * 2),
                        style = Stroke(width = ringWidth, cap = StrokeCap.Round),
                    )
                }
            }

            // inner disc
            drawCircle(color = PanelSoft, radius = ringRadius * 0.78f, center = center)

            // power glyph: arc with a gap at the top + vertical stem
            val glyphColor = when (state) {
                LinkState.On -> Accent
                LinkState.Starting -> AccentDim
                LinkState.Off -> TextMuted
            }
            val glyphRadius = ringRadius * 0.40f
            val glyphStroke = ringWidth * 0.85f
            drawArc(
                color = glyphColor,
                startAngle = -60f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = Offset(center.x - glyphRadius, center.y - glyphRadius + glyphRadius * 0.18f),
                size = Size(glyphRadius * 2, glyphRadius * 2),
                style = Stroke(width = glyphStroke, cap = StrokeCap.Round),
            )
            drawLine(
                color = glyphColor,
                start = Offset(center.x, center.y - glyphRadius * 1.15f),
                end = Offset(center.x, center.y + glyphRadius * 0.02f),
                strokeWidth = glyphStroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

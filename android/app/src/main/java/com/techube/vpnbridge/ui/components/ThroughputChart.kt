package com.techube.vpnbridge.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.techube.vpnbridge.core.Throughput
import com.techube.vpnbridge.ui.theme.*

/**
 * Minimal live traffic chart: filled orange line for download, thin blue line for upload.
 * Both series share one vertical scale so the shapes stay comparable.
 */
@Composable
fun ThroughputChart(
    down: List<Float>,
    up: List<Float>,
    downRate: Float,
    upRate: Float,
    peak: Float,
    capacity: Int = 60,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(Accent)
            Text(
                "  " + Throughput.format(downRate),
                color = TextMain,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.width(14.dp))
            Dot(UploadBlue)
            Text(
                "  " + Throughput.format(upRate),
                color = TextMain,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "peak " + Throughput.format(peak),
                color = TextMuted,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            )
        }

        Spacer(Modifier.height(10.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp)
        ) {
            val scale = maxOf(peak, 1f)
            val stepX = size.width / (capacity - 1).toFloat()
            fun yFor(value: Float) = size.height - (value / scale) * (size.height - 6f) - 3f

            // baseline grid
            repeat(3) { index ->
                val y = size.height * (index + 1) / 4f
                drawLine(
                    color = LineColor.copy(alpha = 0.65f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                )
            }
            if (down.isEmpty()) return@Canvas

            val offset = capacity - down.size

            // download area + line
            val area = Path().apply {
                moveTo((offset).toFloat() * stepX, size.height)
                down.forEachIndexed { i, v -> lineTo((offset + i) * stepX, yFor(v)) }
                lineTo((offset + down.size - 1) * stepX, size.height)
                close()
            }
            drawPath(
                path = area,
                brush = Brush.verticalGradient(listOf(Accent.copy(alpha = 0.30f), Accent.copy(alpha = 0.02f))),
            )
            val downPath = Path().apply {
                down.forEachIndexed { i, v ->
                    val x = (offset + i) * stepX
                    if (i == 0) moveTo(x, yFor(v)) else lineTo(x, yFor(v))
                }
            }
            drawPath(downPath, color = Accent, style = Stroke(width = 2.4f, cap = StrokeCap.Round))

            // upload line
            if (up.isNotEmpty()) {
                val upPath = Path().apply {
                    up.forEachIndexed { i, v ->
                        val x = (capacity - up.size + i) * stepX
                        if (i == 0) moveTo(x, yFor(v)) else lineTo(x, yFor(v))
                    }
                }
                drawPath(upPath, color = UploadBlue, style = Stroke(width = 1.8f, cap = StrokeCap.Round))
            }
        }
    }
}

@Composable
private fun Dot(color: androidx.compose.ui.graphics.Color) {
    Canvas(Modifier.size(7.dp)) { drawCircle(color) }
}

package com.mcnaveen.watchrelay.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * The phone, the watch, and the link between them. The line is dashed until the watch connects,
 * and a dot crosses it each time [deliveryId] changes, so motion always reports a real event.
 */
@Composable
fun LinkFigure(
    enabled: Boolean,
    connected: Boolean,
    deliveryId: Long?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val link by animateFloatAsState(
        targetValue = if (connected) 1f else 0f,
        animationSpec = tween(if (connected) 300 else 160, easing = EaseOut),
        label = "link",
    )
    val watchColor by animateColorAsState(
        targetValue = if (connected) cs.onSurface else cs.outline,
        animationSpec = tween(200),
        label = "watch",
    )
    val phoneColor by animateColorAsState(
        targetValue = if (enabled) cs.onSurface else cs.outline,
        animationSpec = tween(200),
        label = "phone",
    )

    val travel = remember { Animatable(0f) }
    val glow = remember { Animatable(0f) }
    var lastSeen by remember { mutableStateOf(deliveryId) }
    LaunchedEffect(deliveryId) {
        if (deliveryId == null || deliveryId == lastSeen) return@LaunchedEffect
        lastSeen = deliveryId
        glow.snapTo(0f)
        travel.snapTo(0f)
        travel.animateTo(1f, tween(450, easing = EaseInOut))
        travel.snapTo(0f)
        glow.snapTo(1f)
        glow.animateTo(0f, tween(300, easing = EaseOut))
    }

    Canvas(modifier = modifier.fillMaxWidth().height(96.dp)) {
        val stroke = 2.dp.toPx()
        val midY = size.height / 2
        val phone = Size(48.dp.toPx(), size.height - stroke)
        val watch = Size(48.dp.toPx(), 56.dp.toPx())
        val watchX = size.width - watch.width - 6.dp.toPx()
        val watchY = midY - watch.height / 2

        drawRoundRect(
            color = phoneColor,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = phone,
            cornerRadius = CornerRadius(10.dp.toPx()),
            style = Stroke(stroke),
        )

        // Straps, case, crown.
        val strapInset = 9.dp.toPx()
        val strapLength = 18.dp.toPx()
        for (x in listOf(watchX + strapInset, watchX + watch.width - strapInset)) {
            drawLine(watchColor, Offset(x, watchY - strapLength), Offset(x, watchY), stroke, StrokeCap.Round)
            drawLine(
                watchColor,
                Offset(x, watchY + watch.height),
                Offset(x, watchY + watch.height + strapLength),
                stroke,
                StrokeCap.Round,
            )
        }
        val caseRadius = CornerRadius(15.dp.toPx())
        if (glow.value > 0f) {
            drawRoundRect(
                color = cs.secondary.copy(alpha = glow.value * 0.45f),
                topLeft = Offset(watchX, watchY),
                size = watch,
                cornerRadius = caseRadius,
            )
        }
        drawRoundRect(
            color = watchColor,
            topLeft = Offset(watchX, watchY),
            size = watch,
            cornerRadius = caseRadius,
            style = Stroke(stroke),
        )
        val crownX = watchX + watch.width + 4.dp.toPx()
        drawLine(
            watchColor,
            Offset(crownX, midY - 12.dp.toPx()),
            Offset(crownX, midY - 3.dp.toPx()),
            stroke * 1.5f,
            StrokeCap.Round,
        )

        val gap = 14.dp.toPx()
        val start = Offset(phone.width + gap, midY)
        val end = Offset(watchX - gap, midY)
        val head = start.x + (end.x - start.x) * link
        if (enabled && link < 1f) {
            drawLine(
                color = cs.outline,
                start = Offset(head, midY),
                end = end,
                strokeWidth = stroke,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(1f, 8.dp.toPx())),
            )
        }
        if (link > 0f) {
            drawLine(cs.secondary, start, Offset(head, midY), stroke, StrokeCap.Round)
        }
        if (travel.value > 0f) {
            drawCircle(
                color = cs.secondary,
                radius = 5.dp.toPx(),
                center = Offset(start.x + (end.x - start.x) * travel.value, midY),
            )
        }
    }
}

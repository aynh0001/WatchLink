package com.wearlink.assistant.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlink.assistant.ui.theme.Brand

/** 页面统一头部：大标题 + 副标题 + 右侧操作。 */
@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surface,
    corner: Dp = 22.dp,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(color)
            .border(1.dp, borderColor, RoundedCornerShape(corner))
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun GradientButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val background = if (enabled) {
        Brush.horizontalGradient(Brand.Gradient)
    } else {
        Brush.horizontalGradient(listOf(Color(0xFF232A35), Color(0xFF232A35)))
    }
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(shape)
            .background(background)
            .clickable(enabled = enabled && !loading, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = Color(0xFF04110E),
                    strokeWidth = 2.dp
                )
            } else {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = Color(0xFF04110E), modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (enabled) Color(0xFF04110E) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun StepIndicator(steps: List<String>, current: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            steps.forEachIndexed { index, _ ->
                val done = index < current
                val active = index == current
                val fill = when {
                    done -> Brush.linearGradient(Brand.Gradient)
                    active -> Brush.linearGradient(listOf(Brand.Mint.copy(alpha = 0.22f), Brand.Blue.copy(alpha = 0.22f)))
                    else -> Brush.linearGradient(listOf(Color(0xFF1A1F29), Color(0xFF1A1F29)))
                }
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(fill)
                        .border(
                            width = 1.dp,
                            color = if (active) Brand.Mint else Color.Transparent,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            done -> Color(0xFF04110E)
                            active -> Brand.Mint
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
                if (index != steps.lastIndex) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp)
                            .height(1.5.dp)
                            .background(
                                if (index < current) Brand.Mint.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.outlineVariant
                            )
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            steps.forEachIndexed { index, label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (index == current) Brand.Mint else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    textAlign = when (index) {
                        0 -> TextAlign.Start
                        steps.lastIndex -> TextAlign.End
                        else -> TextAlign.Center
                    }
                )
            }
        }
    }
}

/** 手机与手表之间的加密链路示意图。 */
@Composable
fun LinkIllustration(modifier: Modifier = Modifier) {
    Box(modifier) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(132.dp)) {
            val w = size.width
            val h = size.height
            val stroke = 1.6.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx()), 0f)

            // 左侧手机
            val phoneW = 46.dp.toPx()
            val phoneH = 88.dp.toPx()
            val phoneLeft = w * 0.16f
            val phoneTop = (h - phoneH) / 2
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Brand.Mint.copy(alpha = 0.85f), Brand.Blue.copy(alpha = 0.65f))),
                topLeft = Offset(phoneLeft, phoneTop),
                size = Size(phoneW, phoneH),
                cornerRadius = CornerRadius(12.dp.toPx()),
                style = Stroke(width = stroke)
            )
            drawRoundRect(
                color = Color(0xFF1B2230),
                topLeft = Offset(phoneLeft + 5.dp.toPx(), phoneTop + 9.dp.toPx()),
                size = Size(phoneW - 10.dp.toPx(), phoneH - 20.dp.toPx()),
                cornerRadius = CornerRadius(7.dp.toPx())
            )
            drawCircle(
                color = Brand.Mint.copy(alpha = 0.7f),
                radius = 1.6.dp.toPx(),
                center = Offset(phoneLeft + phoneW / 2, phoneTop + phoneH - 5.dp.toPx())
            )

            // 右侧手表
            val watchCenter = Offset(w * 0.8f, h / 2)
            val watchRadius = 34.dp.toPx()
            drawCircle(
                color = Color(0xFF161C26),
                radius = watchRadius,
                center = watchCenter
            )
            drawCircle(
                brush = Brush.linearGradient(listOf(Brand.Mint, Brand.Blue)),
                radius = watchRadius,
                center = watchCenter,
                style = Stroke(width = 2.dp.toPx())
            )
            drawCircle(
                color = Color(0xFF0C1118),
                radius = watchRadius - 8.dp.toPx(),
                center = watchCenter
            )
            drawArc(
                brush = Brush.sweepGradient(listOf(Brand.Mint, Brand.Blue, Brand.Mint)),
                startAngle = -90f,
                sweepAngle = 240f,
                useCenter = false,
                topLeft = Offset(watchCenter.x - watchRadius + 14.dp.toPx(), watchCenter.y - watchRadius + 14.dp.toPx()),
                size = Size((watchRadius - 14.dp.toPx()) * 2, (watchRadius - 14.dp.toPx()) * 2),
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
            )
            // 表冠
            drawRoundRect(
                color = Brand.Mint.copy(alpha = 0.8f),
                topLeft = Offset(watchCenter.x + watchRadius - 1.dp.toPx(), watchCenter.y - 6.dp.toPx()),
                size = Size(5.dp.toPx(), 12.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx())
            )

            // 中间虚线链路
            val startX = phoneLeft + phoneW + 10.dp.toPx()
            val endX = watchCenter.x - watchRadius - 10.dp.toPx()
            val midY = h / 2
            drawLine(
                brush = Brush.horizontalGradient(listOf(Brand.Mint.copy(alpha = 0.6f), Brand.Blue.copy(alpha = 0.6f))),
                start = Offset(startX, midY),
                end = Offset(endX, midY),
                strokeWidth = 1.6.dp.toPx(),
                pathEffect = dash
            )
            // 锁
            val lockCenter = Offset((startX + endX) / 2, midY)
            drawCircle(color = Color(0xFF101720), radius = 15.dp.toPx(), center = lockCenter)
            drawCircle(
                color = Brand.Mint.copy(alpha = 0.85f),
                radius = 15.dp.toPx(),
                center = lockCenter,
                style = Stroke(width = 1.4.dp.toPx())
            )
            val bodyW = 9.dp.toPx()
            val bodyH = 7.dp.toPx()
            drawRoundRect(
                color = Brand.Mint,
                topLeft = Offset(lockCenter.x - bodyW / 2, lockCenter.y - 1.dp.toPx()),
                size = Size(bodyW, bodyH),
                cornerRadius = CornerRadius(2.dp.toPx())
            )
            drawArc(
                color = Brand.Mint,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(lockCenter.x - bodyW / 2 + 1.dp.toPx(), lockCenter.y - 5.dp.toPx()),
                size = Size(bodyW - 2.dp.toPx(), bodyW - 2.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
fun Pill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) Brand.Mint.copy(alpha = 0.16f) else Color.Transparent,
        label = "pillBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) Brand.Mint.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline,
        label = "pillBorder"
    )
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(17.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Brand.Mint else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun MonogramAvatar(text: String, size: Dp = 44.dp) {
    val palette = listOf(
        listOf(Color(0xFF00BFA5), Color(0xFF1E88E5)),
        listOf(Color(0xFF7C4DFF), Color(0xFF3D8BFF)),
        listOf(Color(0xFFFF8A65), Color(0xFFFF5252)),
        listOf(Color(0xFF43A047), Color(0xFF00ACC1)),
        listOf(Color(0xFFF9A825), Color(0xFFFF7043))
    )
    val colors = palette[(text.hashCode().let { if (it == Int.MIN_VALUE) 0 else kotlin.math.abs(it) }) % palette.size]
    val initial = text.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size / 2.6f))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun BatteryRing(percent: Int, charging: Boolean, modifier: Modifier = Modifier) {
    val known = percent in 0..100
    val safe = percent.coerceIn(0, 100)
    val animated by animateFloatAsState(targetValue = safe / 100f, label = "battery")
    Box(modifier.size(64.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(64.dp)) {
            val stroke = 6.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = Color(0xFF232B38),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            if (safe > 0) {
                drawArc(
                    brush = when {
                        safe <= 20 -> Brush.sweepGradient(listOf(Brand.Danger, Color(0xFFFF9A76)))
                        charging -> Brush.sweepGradient(listOf(Brand.Success, Brand.Mint))
                        else -> Brush.sweepGradient(listOf(Brand.Mint, Brand.Blue))
                    },
                    startAngle = -90f,
                    sweepAngle = 360f * animated,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (!known) "--" else "$safe",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (charging) "充电中" else "%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.sp
            )
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            action()
        }
    }
}

@Composable
fun KeyValueRow(
    icon: ImageVector,
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

fun Modifier.dashedBorder(
    color: Color,
    cornerRadius: Dp = 20.dp,
    strokeWidth: Dp = 1.5.dp
): Modifier = this.drawBehind {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(cornerRadius.toPx()),
        style = Stroke(
            width = strokeWidth.toPx(),
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(9.dp.toPx(), 7.dp.toPx()),
                0f
            )
        )
    )
}

@Composable
fun SectionLabel(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

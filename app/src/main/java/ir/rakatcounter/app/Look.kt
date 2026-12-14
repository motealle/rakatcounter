package ir.rakatcounter.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** نقش هشت‌پر (دو مربع چرخیده) که در معماری اسلامی تکرار می‌شود. */
private fun starPath(center: Offset, radius: Float): Path = Path().apply {
    for (square in 0..1) {
        val offset = if (square == 0) 0.0 else Math.PI / 4
        for (i in 0..3) {
            val angle = offset + i * Math.PI / 2 + Math.PI / 4
            val x = center.x + radius * cos(angle).toFloat()
            val y = center.y + radius * sin(angle).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

/** زمینهٔ بسیار کمرنگ از ستاره‌های هشت‌پر؛ فقط یک بار برای هر اندازه ساخته می‌شود. */
internal fun Modifier.starLattice(color: Color, tile: Dp = 64.dp): Modifier = drawWithCache {
    val cell = tile.toPx()
    val path = Path()
    var y = 0f
    var row = 0
    while (y < size.height + cell) {
        var x = if (row % 2 == 0) 0f else cell / 2
        while (x < size.width + cell) {
            path.addPath(starPath(Offset(x, y), cell * .30f))
            x += cell
        }
        y += cell / 2
        row++
    }
    onDrawBehind { drawPath(path, color, style = Stroke(1.1f)) }
}

/** نشان برنامه: ستارهٔ هشت‌پر زرین درون حلقه. */
@Composable
internal fun Emblem(gold: Color, highlight: Color, size: Dp = 46.dp) {
    Box(Modifier.size(size)) {
        Canvas(Modifier.size(size)) {
            val c = Offset(this.size.width / 2, this.size.height / 2)
            val r = this.size.minDimension / 2
            drawCircle(Brush.linearGradient(listOf(gold.copy(alpha = .22f), Color.Transparent)), r)
            drawCircle(gold.copy(alpha = .75f), r - 1f, style = Stroke(1.6f))
            drawPath(starPath(c, r * .66f), Brush.linearGradient(listOf(highlight, gold)))
            drawCircle(gold.copy(alpha = .9f), r * .13f, c)
        }
    }
}

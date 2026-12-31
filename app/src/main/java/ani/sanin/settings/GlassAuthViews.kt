package ani.sanin.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

class GlassTriangleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    var flipped: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fill.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            Color.argb(210, 0, 212, 255), Color.argb(180, 0, 102, 190), Shader.TileMode.CLAMP
        )
        edge.color = Color.argb(230, 140, 235, 255)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        path.reset()
        if (flipped) {
            path.moveTo(w, h)
            path.lineTo(0f, h)
            path.lineTo(w, 0f)
            path.close()
        } else {
            path.moveTo(0f, 0f)
            path.lineTo(w, 0f)
            path.lineTo(0f, h)
            path.close()
        }
        canvas.drawPath(path, fill)
        canvas.drawPath(path, edge)
    }
}

class GlassRibbonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(Color.rgb(10, 14, 24))
        for (i in 0..5) {
            paint.color = Color.argb(28 + (i % 3) * 14, 0, 180 - i * 12, 235 - i * 10)
            paint.strokeWidth = (9 + (i % 3) * 7) * resources.displayMetrics.density
            val y0 = h * (0.12f + i * 0.15f)
            val p = Path().apply {
                moveTo(-120f, y0 + 60f)
                cubicTo(
                    w * 0.22f, y0 - 120f,
                    w * 0.62f, y0 + 160f,
                    w + 120f, y0 - 40f
                )
            }
            canvas.drawPath(p, paint)
        }
    }
}

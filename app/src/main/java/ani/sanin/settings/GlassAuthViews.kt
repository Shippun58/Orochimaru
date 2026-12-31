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
import ani.sanin.R
import ani.sanin.getThemeColor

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
    }
    private val path = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val primary = context.getThemeColor(R.attr.colorPrimary)
        val light = Color.argb(
            255,
            minOf(255, Color.red(primary) + 70),
            minOf(255, Color.green(primary) + 70),
            minOf(255, Color.blue(primary) + 70)
        )
        fill.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), primary, light, Shader.TileMode.CLAMP)
        edge.color = light
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = minOf(w, h) * 0.14f
        path.reset()
        if (flipped) {
            path.moveTo(w, h - r)
            path.lineTo(w, h)
            path.lineTo(w - r, h)
            path.lineTo(r * 0.2f, r * 0.2f)
            path.lineTo(r * 0.2f, 0f)
            path.lineTo(r, 0f)
            path.close()
        } else {
            path.moveTo(0f, r)
            path.lineTo(0f, 0f)
            path.lineTo(r, 0f)
            path.lineTo(w - r * 0.2f, h - r * 0.2f)
            path.lineTo(w - r * 0.2f, h)
            path.lineTo(w - r, h)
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
        val primary = context.getThemeColor(R.attr.colorPrimary)
        canvas.drawColor(Color.rgb(14, 18, 30))
        for (i in 0..5) {
            paint.color = Color.argb(45 + (i % 3) * 26, Color.red(primary), Color.green(primary), Color.blue(primary))
            paint.strokeWidth = (12 + (i % 3) * 10) * resources.displayMetrics.density
            val p = Path().apply {
                moveTo(-100f, h * (0.15f + i * 0.13f))
                cubicTo(
                    w * 0.25f, h * (0.05f + i * 0.11f),
                    w * 0.65f, h * (0.35f + i * 0.12f),
                    w + 100f, h * (0.12f + i * 0.14f)
                )
            }
            canvas.drawPath(p, paint)
        }
    }
}

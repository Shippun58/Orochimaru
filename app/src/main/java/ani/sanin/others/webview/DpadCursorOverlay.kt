package ani.sanin.others.webview

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import kotlin.math.max
import kotlin.math.min

class DpadCursorOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var target: WebView? = null
    private var pointerX = 0f
    private var pointerY = 0f
    private val density = resources.displayMetrics.density
    private val step = 56f * density
    private val radius = 22f * density

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 2.5f * density
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(70, 255, 255, 255)
        strokeWidth = 9f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val triangle = Path().apply {
        moveTo(0f, -radius - 10f * density)
        lineTo(-7f * density, -radius + 3f * density)
        lineTo(7f * density, -radius + 3f * density)
        close()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (pointerX == 0f && pointerY == 0f) {
            pointerX = w / 2f
            pointerY = h / 2f
        }
        clamp()
        invalidate()
    }

    fun attach(webView: WebView) {
        target = webView
        pointerX = width / 2f
        pointerY = height / 2f
        visibility = VISIBLE
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    fun onDpadKey(event: KeyEvent): Boolean {
        if (visibility != VISIBLE) return false
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_MULTIPLE) return false

        val margin = radius + 8f * density
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (pointerX <= margin) return false
                pointerX -= step
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (pointerX >= width - margin) return false
                pointerX += step
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (pointerY <= margin) return false
                pointerY -= step
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (pointerY >= height - margin) return false
                pointerY += step
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                tapTarget()
                return true
            }
            else -> return false
        }

        val animator = ValueAnimator.ofFloat(0f, 1f).setDuration(90)
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { invalidate() }
        animator.start()
        clamp()
        invalidate()
        return true
    }

    private fun clamp() {
        val margin = radius + 8f * density
        pointerX = max(margin, min(pointerX, width - margin))
        pointerY = max(margin, min(pointerY, height - margin))
    }

    private fun tapTarget() {
        val webView = target ?: return
        val now = android.os.SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, pointerX, pointerY, 1)
        val up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, pointerX, pointerY, 1)
        webView.dispatchTouchEvent(down)
        webView.post { webView.dispatchTouchEvent(up) }
        down.recycle()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (visibility != VISIBLE) return
        canvas.save()
        canvas.translate(pointerX, pointerY)
        canvas.drawCircle(0f, 0f, radius + 8f * density, glowPaint)
        canvas.drawCircle(0f, 0f, radius, ringPaint)
        canvas.drawCircle(0f, 0f, 3.5f * density, dotPaint)
        canvas.drawPath(triangle, dotPaint)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = false
}

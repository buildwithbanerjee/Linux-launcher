package com.pocketlinux.touchpad

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.pocketlinux.MouseButton
import kotlin.math.abs

/** Touch input surface. Emits normalized pointer deltas for the future VNC input bridge. */
class TouchpadView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var onPointerDelta: ((Float, Float) -> Unit)? = null
    var onButton: ((MouseButton, Boolean) -> Unit)? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val panel = RectF()
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        panel.set(width * .06f, height * .12f, width * .94f, height * .88f)
        paint.color = 0xFF30394F.toInt()
        canvas.drawRoundRect(panel, 24f, 24f, paint)
        paint.color = 0xFFADB8D0.toInt()
        paint.textSize = 12f * resources.displayMetrics.scaledDensity
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("TOUCHPAD  •  MOVE TO CONTROL POINTER", width / 2f, height / 2f, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y; moved = false; return true }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                if (abs(dx) + abs(dy) > 3f) {
                    moved = true
                    onPointerDelta?.invoke(dx / width.coerceAtLeast(1), dy / height.coerceAtLeast(1))
                }
                lastX = event.x; lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) emitButtonClick(MouseButton.LEFT)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    fun emitButtonClick(button: MouseButton) {
        onButton?.invoke(button, true)
        onButton?.invoke(button, false)
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}

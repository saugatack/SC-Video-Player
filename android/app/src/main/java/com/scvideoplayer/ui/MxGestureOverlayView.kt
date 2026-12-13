package com.scvideoplayer.ui

import android.content.Context
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs

class MxGestureOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Listener {
        fun onSingleTap()
        fun onDoubleTapLeft()
        fun onDoubleTapCenter()
        fun onDoubleTapRight()
        fun onLongPressSpeedStart()
        fun onLongPressSpeedEnd()
        fun onVerticalBrightnessDelta(deltaFraction: Float)
        fun onVerticalVolumeDelta(deltaFraction: Float)
        fun onHorizontalSeekDelta(deltaMs: Long, isFinal: Boolean)
        fun onPinchZoom(scaleFactor: Float)
        fun onLockedTouchAttempt()
    }

    var listener: Listener? = null
    var isScreenLocked: Boolean = false
    var gesturesEnabled: Boolean = true

    private enum class DragMode { NONE, BRIGHTNESS, VOLUME, SEEK }
    private var dragMode = DragMode.NONE
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var pendingSeekMs = 0L
    private var isLongPressing = false
    private val touchSlop = 26f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!isScreenLocked && gesturesEnabled) {
                    cancelLongPressIfActive()
                    listener?.onPinchZoom(detector.scaleFactor)
                }
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isScreenLocked) listener?.onLockedTouchAttempt() else listener?.onSingleTap()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isScreenLocked) {
                    listener?.onLockedTouchAttempt()
                    return true
                }
                val third = width / 3f
                when {
                    e.x < third -> listener?.onDoubleTapLeft()
                    e.x > third * 2f -> listener?.onDoubleTapRight()
                    else -> listener?.onDoubleTapCenter()
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (!isScreenLocked && dragMode == DragMode.NONE) {
                    isLongPressing = true
                    listener?.onLongPressSpeedStart()
                }
            }
        }
    )

    private fun cancelLongPressIfActive() {
        if (isLongPressing) {
            isLongPressing = false
            listener?.onLongPressSpeedEnd()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isScreenLocked) {
            if (event.actionMasked == MotionEvent.ACTION_UP) listener?.onLockedTouchAttempt()
            return true
        }

        if (event.pointerCount > 1) cancelLongPressIfActive()
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress) return true
        gestureDetector.onTouchEvent(event)

        if (!gesturesEnabled) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                cancelLongPressIfActive()
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastY = event.y
                dragMode = DragMode.NONE
                pendingSeekMs = 0L
            }
            MotionEvent.ACTION_MOVE -> {
                if (isLongPressing) return true
                val dx = event.x - downX
                val dy = event.y - downY

                if (dragMode == DragMode.NONE && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    dragMode = if (abs(dx) > abs(dy)) DragMode.SEEK
                    else if (downX < width / 2f) DragMode.BRIGHTNESS
                    else DragMode.VOLUME
                }

                when (dragMode) {
                    DragMode.BRIGHTNESS -> {
                        val delta = (lastY - event.y) / (height.coerceAtLeast(1) * 0.65f)
                        listener?.onVerticalBrightnessDelta(delta)
                        lastY = event.y
                    }
                    DragMode.VOLUME -> {
                        val delta = (lastY - event.y) / (height.coerceAtLeast(1) * 0.65f)
                        listener?.onVerticalVolumeDelta(delta)
                        lastY = event.y
                    }
                    DragMode.SEEK -> {
                        pendingSeekMs = ((dx / width.coerceAtLeast(1)) * 90_000f).toLong()
                        listener?.onHorizontalSeekDelta(pendingSeekMs, isFinal = false)
                    }
                    DragMode.NONE -> Unit
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelLongPressIfActive()
                if (dragMode == DragMode.SEEK) {
                    listener?.onHorizontalSeekDelta(pendingSeekMs, isFinal = true)
                }
                dragMode = DragMode.NONE
            }
        }
        return true
    }
}

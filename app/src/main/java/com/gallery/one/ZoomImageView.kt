package com.gallery.one

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

class ZoomImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ImageView(context, attrs, defStyleAttr) {

    private val matrixValues = FloatArray(9)
    private val imgMatrix = Matrix()

    private var minScale = 1f
    private var maxScale = 4f
    private var currentScale = 1f
    private var baseScale = 1f
    private var viewWidth = 0
    private var viewHeight = 0

    private val lastTouch = PointF()
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var isDragging = false

    var onSingleTap: (() -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                val target = (currentScale * factor).coerceIn(minScale, maxScale)
                val applied = target / currentScale
                if (applied != 1f) {
                    currentScale = target
                    imgMatrix.postScale(applied, applied, detector.focusX, detector.focusY)
                    constrainTranslation()
                    imageMatrix = imgMatrix
                }
                parent?.requestDisallowInterceptTouchEvent(currentScale > 1.02f)
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (currentScale > 1.05f) {
                    resetZoom()
                } else {
                    val target = 2.5f
                    val applied = target / currentScale
                    currentScale = target
                    imgMatrix.postScale(applied, applied, e.x, e.y)
                    constrainTranslation()
                    imageMatrix = imgMatrix
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        fitToScreen()
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        fitToScreen()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewWidth = w
        viewHeight = h
        fitToScreen()
    }

    fun resetZoom() {
        fitToScreen()
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun fitToScreen() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth
        val dh = d.intrinsicHeight
        if (dw <= 0 || dh <= 0 || viewWidth <= 0 || viewHeight <= 0) return

        val scale = minOf(viewWidth.toFloat() / dw, viewHeight.toFloat() / dh)
        baseScale = scale
        currentScale = 1f

        val dx = (viewWidth - dw * scale) * 0.5f
        val dy = (viewHeight - dh * scale) * 0.5f

        imgMatrix.reset()
        imgMatrix.postScale(scale, scale)
        imgMatrix.postTranslate(dx, dy)
        imageMatrix = imgMatrix
    }

    private fun constrainTranslation() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth * baseScale * currentScale
        val dh = d.intrinsicHeight * baseScale * currentScale

        imgMatrix.getValues(matrixValues)
        var tx = matrixValues[Matrix.MTRANS_X]
        var ty = matrixValues[Matrix.MTRANS_Y]

        val minX = viewWidth - dw
        val minY = viewHeight - dh

        tx = if (dw <= viewWidth) {
            (viewWidth - dw) * 0.5f
        } else {
            tx.coerceIn(minX, 0f)
        }

        ty = if (dh <= viewHeight) {
            (viewHeight - dh) * 0.5f
        } else {
            ty.coerceIn(minY, 0f)
        }

        matrixValues[Matrix.MTRANS_X] = tx
        matrixValues[Matrix.MTRANS_Y] = ty
        imgMatrix.setValues(matrixValues)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastTouch.set(event.x, event.y)
                isDragging = true
                parent?.requestDisallowInterceptTouchEvent(currentScale > 1.02f)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val ptrIndex = event.findPointerIndex(activePointerId)
                if (ptrIndex >= 0 && isDragging && currentScale > 1.02f && !scaleDetector.isInProgress) {
                    val x = event.getX(ptrIndex)
                    val y = event.getY(ptrIndex)
                    val dx = x - lastTouch.x
                    val dy = y - lastTouch.y
                    imgMatrix.postTranslate(dx, dy)
                    constrainTranslation()
                    imageMatrix = imgMatrix
                    lastTouch.set(x, y)
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastTouch.set(event.getX(newIndex), event.getY(newIndex))
                    }
                } else {
                    val keepIndex = event.findPointerIndex(activePointerId)
                    if (keepIndex >= 0) {
                        lastTouch.set(event.getX(keepIndex), event.getY(keepIndex))
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isDragging = false
                if (currentScale <= 1.02f) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
        }
        return true
    }
}

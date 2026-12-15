package com.ai.assistance.operit.ui.main

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.roundToInt

internal class DesktopPetDrag(private val slop: Int) {
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var pressed = false
    private var dragging = false

    fun begin(x: Float, y: Float, left: Int, top: Int) {
        downX = x
        downY = y
        startX = left
        startY = top
        pressed = true
        dragging = false
    }

    fun move(x: Float, y: Float, place: (Int, Int) -> Unit) {
        if (!pressed) return
        val dx = x - downX
        val dy = y - downY
        if (dx * dx + dy * dy > slop * slop) dragging = true
        if (dragging) place(startX + dx.roundToInt(), startY + dy.roundToInt())
    }

    fun release(): Boolean {
        val tap = pressed && !dragging
        pressed = false
        return tap
    }

    fun cancel() { pressed = false }
}

internal fun desktopPetOffset(offset: Int, available: Int, size: Int): Int =
    offset.coerceIn(0, (available - size).coerceAtLeast(0))

/** 只创建图片和关闭按钮占用的小窗口。窗口外的手势、按键和焦点都交给系统。 */
internal class DesktopPetWindow(
    host: Context,
    artwork: DesktopPetArtwork,
    openChat: () -> Unit,
    close: () -> Unit,
    private val windowFailed: () -> Unit
) {
    private val context = if (Build.VERSION.SDK_INT >= 30) {
        host.createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else host
    private val manager = requireNotNull(context.getSystemService(WindowManager::class.java))
    private fun dp(value: Int) = (context.resources.displayMetrics.density * value).roundToInt()
    private val picture = ImageView(context)
    private val root = FrameLayout(context)
    private val area = Rect()
    private val drag = DesktopPetDrag(ViewConfiguration.get(context).scaledTouchSlop)
    private var attached = false
    private val params = LayoutParams(
        dp(artwork.shape.widthDp + 20), dp(artwork.shape.heightDp + 20),
        LayoutParams.TYPE_APPLICATION_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_SECURE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = "星语桌宠"
    }

    init {
        root.isSaveEnabled = false
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        picture.apply {
            contentDescription = "打开角色私聊"
            setImageBitmap(artwork.bitmap)
            if (artwork.shape == DesktopPetShape.AVATAR) {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    cornerRadius = dp(22).toFloat()
                    setColor(Color.WHITE)
                }
                clipToOutline = true
            } else {
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            setOnClickListener { openChat() }
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> drag.begin(event.rawX, event.rawY, params.x, params.y)
                    MotionEvent.ACTION_MOVE -> drag.move(event.rawX, event.rawY, ::place)
                    MotionEvent.ACTION_UP -> {
                        drag.move(event.rawX, event.rawY, ::place)
                        if (drag.release()) view.performClick()
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> drag.cancel()
                }
                true
            }
        }
        root.addView(picture, FrameLayout.LayoutParams(
            dp(artwork.shape.widthDp), dp(artwork.shape.heightDp), Gravity.BOTTOM or Gravity.LEFT
        ))
        val dismiss = FrameLayout(context).apply {
            contentDescription = "关闭桌宠"
            setOnClickListener { close() }
            addView(TextView(context).apply {
                text = "×"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xEB282633.toInt())
                    setStroke(dp(1), Color.WHITE)
                }
            }, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        }
        root.addView(dismiss, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.RIGHT))
        root.viewTreeObserver.addOnGlobalLayoutListener {
            // 旋转和系统栏变化后按窗口自己的可见区域修正位置，保证关闭按钮仍然可达。
            val frame = Rect()
            root.getWindowVisibleDisplayFrame(frame)
            if (!frame.isEmpty && frame != area) {
                val initial = area.isEmpty
                area.set(frame)
                drag.cancel()
                if (initial) place(area.width() - params.width - dp(12), area.height() / 3)
                else place(params.x, params.y)
            }
        }
    }

    fun show() {
        manager.addView(root, params)
        attached = true
    }

    private fun place(x: Int, y: Int) {
        if (!attached || area.isEmpty) return
        val left = desktopPetOffset(x, area.width(), params.width)
        val top = desktopPetOffset(y, area.height(), params.height)
        if (params.x == left && params.y == top) return
        params.x = left
        params.y = top
        try {
            manager.updateViewLayout(root, params)
        } catch (_: SecurityException) {
            windowFailed()
        } catch (_: IllegalArgumentException) {
            windowFailed()
        }
    }

    fun dismiss() {
        drag.cancel()
        picture.setImageDrawable(null)
        root.visibility = View.GONE
        if (attached) {
            attached = false
            manager.removeViewImmediate(root)
        }
    }
}

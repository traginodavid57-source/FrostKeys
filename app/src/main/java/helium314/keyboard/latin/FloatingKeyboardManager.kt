// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.FoldableUtils
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class FloatingKeyboardManager {

    companion object {
        const val PREF_FLOATING_KEYBOARD_PREFIX = "floating_keyboard_enabled"
        const val PREF_FLOATING_SCALE_PREFIX = "floating_keyboard_scale"
        const val PREF_FLOATING_X_PREFIX = "floating_keyboard_x"
        const val PREF_FLOATING_Y_PREFIX = "floating_keyboard_y"

        private const val DEFAULT_BOTTOM_MARGIN_DP = 40f
        private const val MIN_TOP_MARGIN_DP = 48f
        private const val MIN_SIDE_MARGIN_DP = 8f
        private const val MIN_BOTTOM_MARGIN_DP = 24f

        private var lastTapTime = 0L

        // Guard against reentrant layout passes that cause the keyboard to jitter ("tremedeira").
        // window.attributes = lp triggers a new layout, which can re-enter this method.
        private var isApplyingLayout = false
        private var lastScreenW = 0
        private var lastScreenH = 0
        private var lastKbW = 0

        // Only reposition if the change is large enough to be visible; avoids micro-oscillations.
        private const val POSITION_THRESHOLD_PX = 4

        private fun dpToPx(context: Context, dp: Float): Int {
            return (dp * context.resources.displayMetrics.density + 0.5f).toInt()
        }

        fun isFloatingModeEnabled(context: Context): Boolean {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            return Settings.readFloatingKeyboardEnabled(context.prefs(), isLandscape, FoldableUtils.isFolded)
        }

        fun setFloatingModeEnabled(context: Context, enabled: Boolean) {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            Settings.writeFloatingKeyboardEnabled(context.prefs(), enabled, isLandscape, FoldableUtils.isFolded)
        }

        fun getFloatingScale(context: Context): Float {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            return Settings.readFloatingKeyboardScale(context.prefs(), isLandscape, FoldableUtils.isFolded)
        }

        fun setFloatingScale(context: Context, scale: Float) {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            Settings.writeFloatingKeyboardScale(context.prefs(), scale, isLandscape, FoldableUtils.isFolded)
        }

        fun getFloatingKeyboardWidth(context: Context, screenWidth: Int): Int {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val savedWidth = Settings.readFloatingKeyboardWidth(context.prefs(), isLandscape, FoldableUtils.isFolded)
            if (savedWidth > 0) {
                return savedWidth.coerceIn((screenWidth * 0.40f).toInt(), screenWidth)
            }
            val scale = getFloatingScale(context)
            val baseScale = if (isLandscape) 0.58f else 0.84f
            val effectiveScale = (baseScale * scale).coerceIn(0.45f, 0.96f)
            return (screenWidth * effectiveScale).toInt().coerceIn(min(screenWidth, (screenWidth * 0.40f).toInt()), screenWidth)
        }

        fun getFloatingKeyboardWidthDp(context: Context): Int {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            return Settings.readFloatingKeyboardWidth(context.prefs(), isLandscape, FoldableUtils.isFolded)
        }

        fun setFloatingKeyboardWidthDp(context: Context, widthDp: Int) {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            Settings.writeFloatingKeyboardWidth(context.prefs(), widthDp, isLandscape, FoldableUtils.isFolded)
        }

        fun getFloatingPosition(
            context: Context,
            outPos: IntArray,
            screenWidth: Int,
            screenHeight: Int,
            keyboardWidth: Int,
            keyboardHeight: Int
        ) {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val prefs = context.prefs()
            val savedX = Settings.readFloatingKeyboardX(prefs, isLandscape, FoldableUtils.isFolded)
            val savedY = Settings.readFloatingKeyboardY(prefs, isLandscape, FoldableUtils.isFolded)

            val sideMargin = dpToPx(context, MIN_SIDE_MARGIN_DP)
            val topMargin = dpToPx(context, MIN_TOP_MARGIN_DP)
            val bottomMargin = dpToPx(context, MIN_BOTTOM_MARGIN_DP)
            val defaultBottomMargin = dpToPx(context, DEFAULT_BOTTOM_MARGIN_DP)

            val minX = sideMargin
            val maxX = max(minX, screenWidth - keyboardWidth - sideMargin)
            val minY = topMargin
            val maxY = max(minY, screenHeight - keyboardHeight - bottomMargin)

            val finalX = if (savedX < 0) {
                ((screenWidth - keyboardWidth) / 2).coerceIn(minX, maxX)
            } else {
                savedX.coerceIn(minX, maxX)
            }

            val finalY = if (savedY < 0) {
                // Default position: floating comfortably above the bottom of the screen with a clean margin
                (screenHeight - keyboardHeight - defaultBottomMargin).coerceIn(minY, maxY)
            } else {
                savedY.coerceIn(minY, maxY)
            }

            outPos[0] = finalX
            outPos[1] = finalY
        }

        fun saveFloatingPosition(context: Context, x: Int, y: Int) {
            val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            Settings.writeFloatingKeyboardPosition(context.prefs(), x, y, isLandscape, FoldableUtils.isFolded)
        }

        fun applyFloatingWindowLayout(service: InputMethodService, inputView: View?) {
            if (isApplyingLayout) return
            isApplyingLayout = true
            try {
                applyFloatingWindowLayoutInternal(service, inputView)
            } finally {
                isApplyingLayout = false
            }
        }

        private fun applyFloatingWindowLayoutInternal(service: InputMethodService, inputView: View?) {
            val window = service.window?.window ?: return
            val lp = window.attributes ?: return
            val floating = isFloatingModeEnabled(service)

            val mainFrame = inputView?.findViewById<RoundedKeyboardFrameView>(R.id.main_keyboard_frame)
            mainFrame?.isFloatingMode = floating

            val controlBar = inputView?.findViewById<View>(R.id.floating_control_bar)
            controlBar?.visibility = if (floating) View.VISIBLE else View.GONE

            val metrics = service.resources.displayMetrics
            val screenW = metrics.widthPixels
            val screenH = metrics.heightPixels

            // Cache dimensions to avoid recalculating when nothing changed.
            if (!floating && screenW == lastScreenW && screenH == lastScreenH) {
                return
            }
            lastScreenW = screenW
            lastScreenH = screenH

            if (floating) {
                val kbWidth = getFloatingKeyboardWidth(service, ResourceUtils.getDefaultKeyboardWidth(service))
                lastKbW = kbWidth

                val estimatedHeight = mainFrame?.height?.takeIf { it > 0 }
                    ?: inputView?.measuredHeight?.takeIf { it > 0 }
                    ?: (screenH * 0.35f).toInt()

                val pos = IntArray(2)
                getFloatingPosition(service, pos, screenW, screenH, kbWidth, estimatedHeight)

                var changed = false
                if (lp.gravity != (Gravity.TOP or Gravity.START)) {
                    lp.gravity = Gravity.TOP or Gravity.START
                    changed = true
                }
                if (abs(lp.x - pos[0]) > POSITION_THRESHOLD_PX) {
                    lp.x = pos[0]
                    changed = true
                }
                if (abs(lp.y - pos[1]) > POSITION_THRESHOLD_PX) {
                    lp.y = pos[1]
                    changed = true
                }
                if (lp.width != kbWidth) {
                    lp.width = kbWidth
                    changed = true
                }
                if (lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    changed = true
                }
                if (changed) {
                    window.attributes = lp
                    inputView?.requestLayout()
                }

                // Ensure position is adjusted once the view is measured and real height is known.
                // Idempotent: only reposition if the change is visible, and save only on real moves.
                mainFrame?.post {
                    if (isApplyingLayout) return@post
                    if (!isFloatingModeEnabled(service)) return@post
                    val realH = mainFrame.height
                    if (realH <= 0) return@post
                    val sideMargin = dpToPx(service, MIN_SIDE_MARGIN_DP)
                    val topMargin = dpToPx(service, MIN_TOP_MARGIN_DP)
                    val bottomMargin = dpToPx(service, MIN_BOTTOM_MARGIN_DP)
                    val currentX = lp.x
                    val currentY = lp.y
                    val maxX = max(sideMargin, screenW - kbWidth - sideMargin)
                    val maxY = max(topMargin, screenH - realH - bottomMargin)
                    val clampedX = currentX.coerceIn(sideMargin, maxX)
                    val clampedY = currentY.coerceIn(topMargin, maxY)
                    val dx = abs(clampedX - currentX)
                    val dy = abs(clampedY - currentY)
                    if (dx > POSITION_THRESHOLD_PX || dy > POSITION_THRESHOLD_PX) {
                        lp.x = clampedX
                        lp.y = clampedY
                        window.attributes = lp
                        saveFloatingPosition(service, clampedX, clampedY)
                    }
                }
            } else {
                var changed = false
                if (lp.gravity != Gravity.BOTTOM) {
                    lp.gravity = Gravity.BOTTOM
                    changed = true
                }
                if (lp.x != 0) {
                    lp.x = 0
                    changed = true
                }
                if (lp.y != 0) {
                    lp.y = 0
                    changed = true
                }
                if (lp.width != WindowManager.LayoutParams.MATCH_PARENT) {
                    lp.width = WindowManager.LayoutParams.MATCH_PARENT
                    changed = true
                }
                if (lp.height != WindowManager.LayoutParams.WRAP_CONTENT) {
                    lp.height = WindowManager.LayoutParams.WRAP_CONTENT
                    changed = true
                }
                if (changed) {
                    window.attributes = lp
                }
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        fun setupFloatingControlBar(service: LatinIME, mainKeyboardFrame: View) {
            val controlBar = mainKeyboardFrame.findViewById<View>(R.id.floating_control_bar) ?: return
            val btnDock = controlBar.findViewById<ImageButton>(R.id.btn_floating_dock)
            val btnShrink = controlBar.findViewById<ImageButton>(R.id.btn_floating_shrink)
            val btnGrow = controlBar.findViewById<ImageButton>(R.id.btn_floating_grow)
            val btnResize = controlBar.findViewById<ImageButton>(R.id.btn_floating_resize)
            val dragContainer = controlBar.findViewById<View>(R.id.floating_drag_handle_container)
            val dragHandlePill = controlBar.findViewById<View>(R.id.floating_drag_handle_pill)

            val colors = Settings.getValues()?.mColors
            if (colors != null) {
                btnDock?.let { colors.setColor(it, ColorType.ONE_HANDED_MODE_BUTTON) }
            }

            btnDock?.setOnClickListener {
                setFloatingModeEnabled(service, false)
                KeyboardSwitcher.getInstance().setFloatingModeEnabled(false)
            }

            val screenDpW = (service.resources.displayMetrics.widthPixels / service.resources.displayMetrics.density).toInt()
            val widthStepDp = 20

            btnShrink?.setOnClickListener {
                val currentW = getFloatingKeyboardWidthDp(service)
                val newW = if (currentW > 0) {
                    (currentW - widthStepDp).coerceAtLeast((screenDpW * 0.40f).toInt())
                } else {
                    // From auto/scale mode: start at current computed width minus step
                    val curPx = getFloatingKeyboardWidth(service, ResourceUtils.getDefaultKeyboardWidth(service))
                    ((curPx / service.resources.displayMetrics.density).toInt() - widthStepDp).coerceAtLeast((screenDpW * 0.40f).toInt())
                }
                setFloatingKeyboardWidthDp(service, newW)
                applyFloatingWindowLayout(service, mainKeyboardFrame)
                KeyboardSwitcher.getInstance().reloadKeyboard()
            }

            btnGrow?.setOnClickListener {
                val currentW = getFloatingKeyboardWidthDp(service)
                val newW = if (currentW > 0) {
                    (currentW + widthStepDp).coerceAtMost(screenDpW.toInt())
                } else {
                    val curPx = getFloatingKeyboardWidth(service, ResourceUtils.getDefaultKeyboardWidth(service))
                    ((curPx / service.resources.displayMetrics.density).toInt() + widthStepDp).coerceAtMost(screenDpW)
                }
                setFloatingKeyboardWidthDp(service, newW)
                applyFloatingWindowLayout(service, mainKeyboardFrame)
                KeyboardSwitcher.getInstance().reloadKeyboard()
            }

            var startTouchX = 0f
            var startTouchY = 0f
            var startWindowX = 0
            var startWindowY = 0
            var isDragging = false

            var pendingX = 0
            var pendingY = 0
            var frameScheduled = false
            var cachedScreenW = 0
            var cachedScreenH = 0
            var cachedKbW = 0
            var cachedKbH = 0
            var cachedMinX = 0
            var cachedMaxX = 0
            var cachedMinY = 0
            var cachedMaxY = 0

            var lastAppliedX = 0
            var lastAppliedY = 0

            // Resize state
            var isResizing = false
            var startResizeX = 0f
            var startResizeY = 0f
            var startWindowW = 0
            var startWindowH = 0
            var pendingW = 0
            var pendingH = 0
            var frameScheduledResize = false
            var lastAppliedW = 0
            var lastAppliedH = 0

            val frameCallback = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    frameScheduled = false
                    service.window?.window?.let { window ->
                        window.attributes?.let { lp ->
                            // Só reescreve window.attributes quando a posição mudou o suficiente
                            // para ser visível, evitando relayout caro a cada frame (60fps).
                            if (abs(pendingX - lastAppliedX) > 2 || abs(pendingY - lastAppliedY) > 2) {
                                lp.x = pendingX.coerceIn(cachedMinX, cachedMaxX)
                                lp.y = pendingY.coerceIn(cachedMinY, cachedMaxY)
                                window.attributes = lp
                                lastAppliedX = lp.x
                                lastAppliedY = lp.y
                            }
                            // Reagenda se ainda estiver arrastando
                            if (isDragging) {
                                frameScheduled = true
                                Choreographer.getInstance().postFrameCallback(this)
                            }
                        }
                    }
                }
            }

            val frameCallbackResize = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    frameScheduledResize = false
                    service.window?.window?.let { window ->
                        window.attributes?.let { lp ->
                            // Só reescreve quando mudou o suficiente para ser visível
                            if (abs(pendingW - lastAppliedW) > 2 || abs(pendingH - lastAppliedH) > 2) {
                                lp.width = pendingW
                                lp.height = pendingH
                                window.attributes = lp
                                lastAppliedW = lp.width
                                lastAppliedH = lp.height
                                mainKeyboardFrame.requestLayout()
                            }
                            if (isResizing) {
                                frameScheduledResize = true
                                Choreographer.getInstance().postFrameCallback(this)
                            }
                        }
                    }
                }
            }

            btnResize?.setOnTouchListener { v, event ->
                val window = service.window?.window ?: return@setOnTouchListener false
                val lp = window.attributes ?: return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        mainKeyboardFrame.parent?.requestDisallowInterceptTouchEvent(true)

                        startResizeX = event.rawX
                        startResizeY = event.rawY
                        startWindowW = lp.width
                        startWindowH = lp.height
                        isResizing = true

                        val metrics = service.resources.displayMetrics
                        cachedScreenW = metrics.widthPixels
                        cachedScreenH = metrics.heightPixels
                        cachedKbW = lp.width
                        cachedKbH = mainKeyboardFrame.height.takeIf { it > 0 } ?: (cachedScreenH * 0.35f).toInt()

                        val sideMargin = dpToPx(service, MIN_SIDE_MARGIN_DP)
                        val topMargin = dpToPx(service, MIN_TOP_MARGIN_DP)
                        val bottomMargin = dpToPx(service, MIN_BOTTOM_MARGIN_DP)

                        cachedMinX = sideMargin
                        cachedMaxX = max(sideMargin, cachedScreenW - sideMargin)
                        cachedMinY = topMargin
                        cachedMaxY = max(topMargin, cachedScreenH - bottomMargin)

                        // Visual feedback
                        dragHandlePill?.animate()?.scaleX(1.15f)?.scaleY(1.25f)?.alpha(0.85f)?.setDuration(120)?.start()
                        runCatching {
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!isResizing) return@setOnTouchListener true

                        val dx = (event.rawX - startResizeX).toInt()
                        val dy = (event.rawY - startResizeY).toInt()

                        // Redimensiona largura e altura livremente, com limites
                        pendingW = (startWindowW + dx).coerceIn(
                            (cachedScreenW * 0.40f).toInt(), cachedMaxX - cachedMinX
                        )
                        pendingH = (startWindowH + dy).coerceIn(
                            (cachedScreenH * 0.25f).toInt(), cachedMaxY - cachedMinY
                        )

                        if (!frameScheduledResize) {
                            frameScheduledResize = true
                            Choreographer.getInstance().postFrameCallback(frameCallbackResize)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        Choreographer.getInstance().removeFrameCallback(frameCallbackResize)
                        if (frameScheduledResize) {
                            frameScheduledResize = false
                            lp.width = pendingW.coerceIn(cachedMinX, cachedMaxX)
                            lp.height = pendingH.coerceIn(cachedMinY, cachedMaxY)
                            window.attributes = lp
                            mainKeyboardFrame.requestLayout()
                        }
                        val saveW = lp.width
                        val saveH = lp.height
                        if (isResizing) {
                            isResizing = false
                            dragHandlePill?.animate()?.scaleX(1.0f)?.scaleY(1.0f)?.alpha(1.0f)?.setDuration(150)?.start()
                            // Salva largura em dp para persistência
                            val density = service.resources.displayMetrics.density
                            setFloatingKeyboardWidthDp(service, (saveW / density).toInt())
                            applyFloatingWindowLayout(service, mainKeyboardFrame)
                            KeyboardSwitcher.getInstance().reloadKeyboard()
                        }
                        true
                    }
                    else -> false
                }
            }

            dragContainer?.setOnTouchListener { v, event ->
                val window = service.window?.window ?: return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val lp = window.attributes ?: return@setOnTouchListener false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        mainKeyboardFrame.parent?.requestDisallowInterceptTouchEvent(true)

                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 300) {
                            // Double tap: toggle scale preset (e.g. 0.85 -> 1.0 -> 1.22 -> 0.85)
                            val currentScale = getFloatingScale(service)
                            val nextScale = when {
                                currentScale < 0.92f -> 1.0f
                                currentScale < 1.15f -> 1.22f
                                else -> 0.85f
                            }
                            setFloatingScale(service, nextScale)
                            applyFloatingWindowLayout(service, mainKeyboardFrame)
                            KeyboardSwitcher.getInstance().reloadKeyboard()
                            lastTapTime = 0L
                            return@setOnTouchListener true
                        }
                        lastTapTime = now

                        startTouchX = event.rawX
                        startTouchY = event.rawY
                        startWindowX = lp.x
                        startWindowY = lp.y
                        isDragging = true

                        val metrics = service.resources.displayMetrics
                        cachedScreenW = metrics.widthPixels
                        cachedScreenH = metrics.heightPixels
                        cachedKbW = lp.width
                        cachedKbH = mainKeyboardFrame.height.takeIf { it > 0 } ?: (cachedScreenH * 0.35f).toInt()

                        val sideMargin = dpToPx(service, MIN_SIDE_MARGIN_DP)
                        val topMargin = dpToPx(service, MIN_TOP_MARGIN_DP)
                        val bottomMargin = dpToPx(service, MIN_BOTTOM_MARGIN_DP)

                        cachedMinX = sideMargin
                        cachedMaxX = max(sideMargin, cachedScreenW - cachedKbW - sideMargin)
                        cachedMinY = topMargin
                        cachedMaxY = max(topMargin, cachedScreenH - cachedKbH - bottomMargin)

                        // Smooth visual feedback on touch down
                        dragHandlePill?.animate()?.scaleX(1.15f)?.scaleY(1.25f)?.alpha(0.85f)?.setDuration(120)?.start()
                        runCatching {
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!isDragging) return@setOnTouchListener true

                        pendingX = (startWindowX + (event.rawX - startTouchX).toInt()).coerceIn(cachedMinX, cachedMaxX)
                        pendingY = (startWindowY + (event.rawY - startTouchY).toInt()).coerceIn(cachedMinY, cachedMaxY)

                        if (!frameScheduled) {
                            frameScheduled = true
                            Choreographer.getInstance().postFrameCallback(frameCallback)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        Choreographer.getInstance().removeFrameCallback(frameCallback)
                        val lp = window.attributes
                        if (frameScheduled && lp != null) {
                            frameScheduled = false
                            lp.x = pendingX.coerceIn(cachedMinX, cachedMaxX)
                            lp.y = pendingY.coerceIn(cachedMinY, cachedMaxY)
                            window.attributes = lp
                        }
                        val saveX = lp?.x ?: 0
                        val saveY = lp?.y ?: 0
                        if (isDragging) {
                            isDragging = false
                            dragHandlePill?.animate()?.scaleX(1.0f)?.scaleY(1.0f)?.alpha(1.0f)?.setDuration(150)?.start()
                            saveFloatingPosition(service, saveX, saveY)
                        }
                        true
                    }
                    else -> false
                }
            }
        }
    }
}

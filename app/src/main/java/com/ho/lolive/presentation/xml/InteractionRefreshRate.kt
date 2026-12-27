package com.ho.lolive.presentation.xml

import android.view.View
import android.view.Window
import androidx.recyclerview.widget.RecyclerView

/** 只在交互时请求当前分辨率的高刷新率，静止后交还系统调度。 */
class InteractionRefreshRate(private val window: Window) {
    private val decor get() = window.decorView
    private var cachedModeId = -1
    private var cachedDisplayId = -1
    private var fastest = 0f
    private var original: Float? = null
    private var scrolling = false
    private val restore = Runnable { release() }

    fun boost() {
        if (original == null) {
            val display = decor.display ?: return
            val mode = display.mode
            if (cachedModeId != mode.modeId || cachedDisplayId != display.displayId) {
                cachedModeId = mode.modeId
                cachedDisplayId = display.displayId
                fastest = display.supportedModes
                    .filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
                    .maxOfOrNull { it.refreshRate } ?: mode.refreshRate
            }
            if (fastest <= 61f || window.attributes.preferredRefreshRate == fastest) return
            original = window.attributes.preferredRefreshRate
            window.attributes = window.attributes.apply { preferredRefreshRate = fastest }
        }
        decor.removeCallbacks(restore)
        if (!scrolling) decor.postDelayed(restore, 650L)
    }

    fun track(list: RecyclerView) {
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                scrolling = newState != RecyclerView.SCROLL_STATE_IDLE
                boost()
            }
        })
        list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = release()
        })
    }

    fun release() {
        scrolling = false
        decor.removeCallbacks(restore)
        val rate = original ?: return
        original = null
        window.attributes = window.attributes.apply { preferredRefreshRate = rate }
    }
}

package com.ho.lolive.presentation.xml

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/** 网格先决定宽度，封面下载前就能确定行高。 */
class RoomCoverCard(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec((width * 5 + 2) / 4, MeasureSpec.EXACTLY))
    }
}

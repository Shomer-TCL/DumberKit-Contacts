package com.shomer.contacts.views

import android.content.Context
import android.util.AttributeSet
import org.fossify.commons.views.MyRecyclerView

/**
 * A short list inside a scrolling dialog. A plain one is measured with only the height left on the screen, so on the
 * 240x320 screen just its first row was laid out and the keys went from there to the buttons. This one is as tall as
 * all its rows, and the dialog scrolls.
 */
class FullHeightRecyclerView(context: Context, attrs: AttributeSet) : MyRecyclerView(context, attrs) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Int.MAX_VALUE shr 2, MeasureSpec.AT_MOST))
}

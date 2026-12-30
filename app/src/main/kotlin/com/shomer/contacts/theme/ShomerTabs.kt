package com.shomer.contacts.theme

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import org.fossify.commons.databinding.BottomTablayoutItemBinding

internal fun BottomTablayoutItemBinding.prepareShomerTab(label: CharSequence) {
    tabItemIcon.visibility = View.GONE
    tabItemLabel.visibility = View.VISIBLE
    tabItemLabel.text = label
    tabItemLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP,12f)
    val dp=tabItemLabel.resources.displayMetrics.density
    tabItemLabel.setPadding((5*dp).toInt(),(4*dp).toInt(),(5*dp).toInt(),(4*dp).toInt())
    (tabItemHolder.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin=0
}

internal fun paintShomerTab(view: View?, active: Boolean) {
    if(view==null) return
    val nav=BottomTablayoutItemBinding.bind(view)
    val look=view.context.shomerLook()
    nav.tabItemLabel.setTextColor(if(active) look.focusText else look.barText)
    nav.tabItemLabel.setTypeface(null,if(active) Typeface.BOLD else Typeface.NORMAL)
    nav.tabItemHolder.background=if(active) GradientDrawable().apply {
        cornerRadius=6 * view.resources.displayMetrics.density
        setColor(look.focusFill)
    } else null
}

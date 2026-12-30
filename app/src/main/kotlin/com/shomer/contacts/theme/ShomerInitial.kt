package com.shomer.contacts.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import java.util.Locale

/** Compact stable initials, with no per-bind bitmap decode/allocation. */
internal class ShomerInitial(private val context: Context, name: String) : Drawable() {
    private val text = name.trim().let {
        if(it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))).uppercase(Locale.getDefault())
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign=Paint.Align.CENTER
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    override fun draw(canvas: Canvas) {
        val look=context.shomerLook()
        val diameter=minOf(bounds.width(),bounds.height()).toFloat()
        val x=bounds.exactCenterX()
        val y=bounds.exactCenterY()
        paint.color=look.chip
        canvas.drawCircle(x,y,diameter/2f,paint)
        paint.color=look.text
        paint.textSize=diameter*0.48f
        val width=paint.measureText(text)
        if(width>diameter*0.8f) paint.textSize*=diameter*0.8f/width
        canvas.drawText(text,x,y-(paint.ascent()+paint.descent())/2f,paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

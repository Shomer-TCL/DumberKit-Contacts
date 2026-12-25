package com.shomer.contacts.helpers

import android.view.View
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class FirstRowTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun anEmptiedPartGetsOneNewRow() {
        val part = LinearLayout(context).apply { addView(View(context)) }
        part.removeAllViews()
        val row = View(context)
        assertSame(row, part.firstRow { row })
        assertEquals(1, part.childCount)
        assertSame(row, part.getChildAt(0))
    }

    @Test fun aRowThatIsThereIsKept() {
        val row = View(context)
        val part = LinearLayout(context).apply { addView(row); addView(View(context)) }
        assertSame(row, part.firstRow { error("no new row is needed") })
        assertEquals(2, part.childCount)
    }
}

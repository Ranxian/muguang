package io.github.ranxian.muguang.ui

import io.github.ranxian.muguang.data.BoundWasherState
import org.junit.Assert.assertEquals
import org.junit.Test

/** 使用页计时主视觉的格式：和洗衣时间块同一个写法 */
class ShowerClockTest {

    @Test
    fun `minutes are padded and seconds always two digits`() {
        assertEquals("00:00", showerClock(0))
        assertEquals("00:07", showerClock(7))
        assertEquals("03:12", showerClock(3 * 60 + 12))
        assertEquals("59:59", showerClock(59 * 60 + 59))
        assertEquals("1:00:00", showerClock(3600))
        assertEquals("1:02:05", showerClock(3725))
    }

    @Test
    fun `negative is clamped and matches the laundry clock`() {
        assertEquals("00:00", showerClock(-3))
        // 两个页面的时长读起来必须一致
        listOf(0, 7, 192, 3725).forEach { sec ->
            assertEquals(BoundWasherState.paddedClock(sec), showerClock(sec))
        }
    }
}

package io.github.ranxian.muguang.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 账单里的洗鞋 / 烘干消费要归到洗衣类，不能记成「卫生间热水器」 */
class BillLaundryKindTest {

    @Test
    fun `shoe washing bill is a washer bill`() {
        // 实测某校洗鞋机账单：前缀 / 设备名都是「洗鞋」
        val shoe = BillDTO(
            orderId = "1", consumeDate = "2026-12-20 10:00:00", consumeMoney = "3.00",
            description = "洗鞋:洗鞋--7栋-1层-1"
        )
        assertTrue(shoe.isWasher)
        assertEquals("洗鞋机", shoe.deviceTypeLabel)
        assertEquals("👟", shoe.deviceEmoji)
        assertEquals("7栋 1", shoe.displayDesc)
    }

    @Test
    fun `dryer and washer bills keep their kinds`() {
        val dryer = BillDTO("2", "2026-12-20 10:00:00", "4.00", "烘干:烘干--7栋-1层-1")
        assertTrue(dryer.isWasher)
        assertEquals("烘干机", dryer.deviceTypeLabel)
        assertEquals("🧺", dryer.deviceEmoji)
        val washer = BillDTO("3", "2026-12-20 10:00:00", "3.00", "洗衣:洗衣--7栋-1层-102")
        assertTrue(washer.isWasher)
        assertEquals("洗衣机", washer.deviceTypeLabel)
        assertEquals("7栋 102", washer.displayDesc)
    }

    @Test
    fun `shower and drinking bills are not washer bills`() {
        val shower = BillDTO("4", "2026-12-20 10:00:00", "1.20", "热水表:热水表-龙川北苑-3号楼南-3层-320房")
        assertFalse(shower.isWasher)
        assertEquals("卫生间热水器", shower.deviceTypeLabel)
        val drink = BillDTO("5", "2026-12-20 10:00:00", "0.30", "直饮热水:直饮热水-1")
        assertFalse(drink.isWasher)
        assertEquals("饮水机", drink.deviceTypeLabel)
    }
}

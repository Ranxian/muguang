package io.github.ranxian.muguang.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceInfoWasherTest {

    private fun dev(name: String, bigTypeId: Int? = null) = DeviceInfo(
        deviceId = 1,
        deviceName = name,
        snCode = "SN1",
        macAddress = "AA:BB:CC:DD:EE:FF",
        withholdMoney = 0.0,
        onlineStatusId = 1,
        bigTypeId = bigTypeId
    )

    @Test
    fun `bigTypeId 6 marks laundry even without name keyword`() {
        assertTrue(dev("3号楼-320", bigTypeId = 6).isLaundry)
    }

    @Test
    fun `name keyword marks laundry`() {
        assertTrue(dev("洗烘一体机-1").isLaundry)
        assertTrue(dev("洗衣机-320房").isLaundry)
    }

    @Test
    fun `water heater and drinking water are not laundry`() {
        assertFalse(dev("热水器-320房").isLaundry)
        val drink = dev("直饮热水-1", bigTypeId = 5)
        assertFalse(drink.isLaundry)
        assertTrue(drink.isDrinkingWater)
    }

    @Test
    fun `washer display name strips type prefix`() {
        assertEquals("320房", dev("洗衣机-320房", bigTypeId = 6).displayName)
    }

    // ── 2026-12 新增设备：洗鞋机 + 「洗衣--」命名 ──

    /** 实测某校（吉安幼专）洗衣类设备的字段组合 */
    private fun laundry(name: String, childTypeId: Int, smallTypeName: String? = null) = DeviceInfo(
        deviceId = 1,
        deviceName = name,
        snCode = "SN1",
        macAddress = "AA:BB:CC:DD:EE:FF",
        withholdMoney = 0.0,
        onlineStatusId = 1,
        bigTypeId = 6,
        bigTypeName = "洗烘设备",
        childTypeId = childTypeId,
        smallTypeName = smallTypeName
    )

    @Test
    fun `childTypeId tells washer dryer and shoe washer apart`() {
        // 官方 6.5.29 DeviceOrderWashAdapter：1 洗衣机 / 2 烘干机 / 3 洗鞋机
        val washer = laundry("洗衣--7栋-1层-102", childTypeId = 1, smallTypeName = "洗衣")
        val shoe = laundry("洗鞋--7栋-1层-1", childTypeId = 3, smallTypeName = "洗鞋")
        val dryer = laundry("烘干--7栋-1层-1", childTypeId = 2, smallTypeName = "烘干")

        assertTrue(listOf(washer, shoe, dryer).all { it.isLaundry })
        assertFalse(washer.isShoeWasher)
        assertTrue(shoe.isShoeWasher)
        assertTrue(dryer.isDryer)
        assertFalse(shoe.isDryer)

        assertEquals("洗衣机", washer.laundryTypeName)
        assertEquals("洗鞋机", shoe.laundryTypeName)
        assertEquals("烘干机", dryer.laundryTypeName)
        assertEquals("洗鞋机", shoe.typeName)
        assertEquals("洗鞋机", shoe.typeLabel)
        assertEquals("👟", shoe.typeEmoji)
        assertEquals("🧺", washer.typeEmoji)
        assertEquals("正在洗鞋", shoe.statusText)
        assertEquals("正在烘干", dryer.statusText)
    }

    @Test
    fun `name prefix works when childTypeId is missing`() {
        val byName = dev("洗鞋--7栋-1层-1", bigTypeId = 6)
        assertTrue(byName.isShoeWasher)
        assertTrue(byName.isLaundry)
        assertEquals("洗鞋机", byName.typeName)
        // 别的设备大类里 childTypeId=3 不代表洗鞋机（没有样本，不当证据）
        val other = dev("3号楼-320", bigTypeId = 4).copy(childTypeId = 3)
        assertFalse(other.isShoeWasher)
    }

    @Test
    fun `double-dash type prefix is stripped from display names`() {
        // 实测命名没有「机」字、双横线；以前只认「洗衣机-」，首页会显示「洗衣  7栋 102」
        assertEquals("7栋 102", laundry("洗衣--7栋-1层-102", childTypeId = 1).displayName)
        assertEquals("7栋 102", DeviceInfo.formatDeviceName("洗衣机-7栋-1层-102"))
        // 洗鞋机 / 烘干机把类型写回名字：同一层并列着洗衣机，只显示编号分不清
        assertEquals("洗鞋机 · 7栋 1", laundry("洗鞋--7栋-1层-1", childTypeId = 3).displayName)
        assertEquals("烘干机 · 7栋 1", laundry("烘干--7栋-1层-1", childTypeId = 2).displayName)
    }

    @Test
    fun `double-dash prefix does not leak into room keys`() {
        // 寝室筛选的键从原始设备名取：前缀必须剥干净，否则同寝室两台设备对不上
        assertEquals("7栋-1层-102", DeviceInfo.roomKey("洗衣--7栋-1层-102"))
        assertEquals("7栋-1层-102", DeviceInfo.roomKey("洗衣机-7栋-1层-102"))
        assertEquals("7栋-1层-1", DeviceInfo.roomKey("洗鞋--7栋-1层-1"))
        // 裸类型词后面必须至少一个分隔符才算前缀：「洗衣房-3号机」的「洗衣」不是类型，
        // 剥了会改变它的寝室键，原本被寝室筛选挡在外面的机器会全部冒出来
        assertEquals("洗衣", DeviceInfo.roomKey("洗衣房-3号机"))
        assertEquals("洗衣房 3号机", DeviceInfo.formatDeviceName("洗衣房-3号机"))
        // 键是幂等的：绑定值存的就是键，筛选时会再走一次
        listOf("洗衣--7栋-1层-102", "洗鞋--7栋-1层-1", "热水表-龙川北苑-3号楼南-3层-320房").forEach { name ->
            val key = DeviceInfo.roomKey(name)!!
            assertEquals(key, DeviceInfo.roomKey(key))
        }
    }

    @Test
    fun `laundry devices are never mistaken for shower heater`() {
        // 「我的热水器」自动检测不能把洗衣类设备认走
        assertFalse(laundry("洗鞋--7栋-1层-1", childTypeId = 3).isShowerHeater)
        assertFalse(laundry("洗衣--7栋-1层-102", childTypeId = 1).isShowerHeater)
    }
}

package io.github.ranxian.muguang.model

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 洗衣房清单（楼层设备 + 楼栋楼层）的解析与机器状态判定。
 *
 * 样本取自 2026-12-20 某校实测响应（吉安幼专：10 台洗衣机 + 3 台洗鞋机，MAC 已替换）。
 * 官方 6.5.29 用 `childTypeId` 区分洗衣类子类：1 洗衣机 / 2 烘干机 / 3 洗鞋机。
 */
class LaundryModelsTest {

    private val gson = Gson()

    @Test
    fun `floor device entry parses with official field names`() {
        val d = gson.fromJson(
            """{"deviceId":203,"deviceName":"102","roomName":"102","onlineStatusId":1,
                "smallTypeId":2,"isBooking":1,"childTypeId":1,"isUse":1,"workStatusName":"漂洗中",
                "macAddress":"AA:BB:CC:DD:EE:02","rankCount":0,"isBookable":0,
                "maxBookingNum":3,"remainBookingNum":3}""",
            LaundryDevice::class.java
        )
        assertEquals(203L, d.deviceId)
        assertEquals(1, d.childTypeId)
        assertEquals(2, d.smallTypeId)
        assertTrue(d.isBusy)
        assertTrue(d.isWashing)
        assertEquals("漂洗中", d.stageText)
        assertFalse(d.isFault)
        assertFalse(d.isWaitingStart)
        assertEquals("洗衣机", d.typeName)
        assertEquals("🧺", d.typeEmoji)
    }

    @Test
    fun `DevID alternate name parses`() {
        val d = gson.fromJson("""{"DevID":9,"deviceName":"1","childTypeId":3}""", LaundryDevice::class.java)
        assertEquals(9L, d.deviceId)
        assertTrue(d.isShoeWasher)
    }

    @Test
    fun `missing fields never break the list`() {
        val d = gson.fromJson("""{"deviceName":"102"}""", LaundryDevice::class.java)
        assertFalse(d.isBusy)
        assertEquals("空闲", d.statusLine)
    }

    @Test
    fun `shoe washer and dryer are told apart from plain washer`() {
        val washer = LaundryDevice(deviceName = "101", childTypeId = 1, smallTypeId = 2)
        val shoe = LaundryDevice(deviceName = "1", childTypeId = 3, smallTypeId = 3)
        val dryer = LaundryDevice(deviceName = "5", childTypeId = 2, smallTypeId = 4)
        assertFalse(washer.isShoeWasher)
        assertTrue(shoe.isShoeWasher)
        assertFalse(shoe.isDryer)
        assertTrue(dryer.isDryer)
        assertEquals("洗衣机", washer.typeName)
        assertEquals("洗鞋机", shoe.typeName)
        assertEquals("烘干机", dryer.typeName)
        assertEquals("👟", shoe.typeEmoji)
        assertEquals("🧺", washer.typeEmoji)
    }

    @Test
    fun `list names are completed into readable machine names`() {
        // 楼层清单里的 deviceName 只是编号：洗衣机 101 / 102 / 103，洗鞋机 1
        assertEquals("101 号机", LaundryDevice(deviceName = "101", childTypeId = 1).displayName)
        assertEquals("1 号洗鞋机", LaundryDevice(deviceName = "1", childTypeId = 3).displayName)
        assertEquals("2 号烘干机", LaundryDevice(deviceName = "2", childTypeId = 2).displayName)
        // 编号不是纯数字的学校：原样显示，洗鞋机 / 烘干机带上类型
        assertEquals("3号楼-320", LaundryDevice(deviceName = "3号楼-320", childTypeId = 1).displayName)
        assertEquals("洗鞋机 · 3号楼-320", LaundryDevice(deviceName = "3号楼-320", childTypeId = 3).displayName)
        assertEquals("洗衣机", LaundryDevice(deviceName = "  ", childTypeId = 1).displayName)
    }

    @Test
    fun `shoe washer without childTypeId is still recognised by name`() {
        val d = LaundryDevice(deviceName = "洗鞋--7栋-1层-1")
        assertTrue(d.isShoeWasher)
        assertEquals("洗鞋机", d.typeName)
        assertEquals("洗鞋机 · 洗鞋--7栋-1层-1", d.displayName)
    }

    @Test
    fun `machine stages map to fault waiting and washing`() {
        fun d(stage: String, use: Int, rank: Int = 0) =
            LaundryDevice(deviceName = "1", childTypeId = 1, isUse = use, workStatusName = stage, rankCount = rank)

        // 实测某校故障机：workStatusName=异常、isUse=1
        assertTrue(d("异常", 1).isFault)
        assertEquals("故障", d("异常", 1).statusLine)
        assertTrue(d("设备离线", 1).isFault)

        // 刚下单：机器显示「使用中」，还没开洗
        val waiting = d("使用中", 1)
        assertTrue(waiting.isBusy)
        assertTrue(waiting.isWaitingStart)
        assertFalse(waiting.isWashing)
        assertEquals("等待启动", waiting.statusLine)

        assertTrue(d("洗涤中", 1).isWashing)
        assertTrue(d("漂洗中", 1).isWashing)
        assertTrue(d("脱水中", 1).isWashing)
        assertEquals("脱水中", d("脱水中", 1).statusLine)
        assertEquals("洗涤中 · 排队 2 人", d("洗涤中", 1, rank = 2).statusLine)

        val idle = d("空闲", 0)
        assertFalse(idle.isBusy)
        assertEquals("空闲", idle.statusLine)
    }

    @Test
    fun `list entry becomes a laundry DeviceInfo that knows its floor`() {
        val d = LaundryDevice(
            deviceId = 203, deviceName = "102", childTypeId = 1, smallTypeId = 2,
            macAddress = "AA:BB:CC:DD:EE:02", isUse = 1, workStatusName = "漂洗中",
            areaId = 31, buildingId = 7, buildingName = "7栋", floorId = 71, floorName = "1层"
        )
        val info = d.toDeviceInfo()
        assertTrue(info.isWasher)
        assertFalse(info.isShoeWasher)
        // 清单没有 SN：绑定 / 启动都要等 device/info/mac 回来
        assertEquals("", info.snCode)
        assertEquals(6, info.bigTypeId)
        assertEquals(1, info.childTypeId)
        assertEquals(2, info.smallTypeId)
        assertEquals(31L, info.areaId)
        assertEquals(7L, info.buildingId)
        assertEquals("7栋", info.buildingName)
        assertEquals(71L, info.floorId)
        assertEquals("1层", info.floorName)

        val shoe = d.copy(deviceName = "1", childTypeId = 3, smallTypeId = 3).toDeviceInfo()
        assertTrue(shoe.isShoeWasher)
        assertEquals("洗鞋机", shoe.typeName)
        assertEquals("👟", shoe.typeEmoji)
        assertEquals("洗鞋机 · 1", shoe.displayName)
    }

    @Test
    fun `wash area rows parse for buildings and floors`() {
        // markId=2 → 楼栋
        val building = gson.fromJson(
            """{"id":2,"projectId":4335,"areaId":1,"areaName":"","buildingId":2,"buildingName":"7栋",
                "floorId":null,"floorName":null,"markId":2,"idleDeviceNum":0,"bookingNumber":0,
                "isBooking":null,"updateTime":"2026-12-17 17:00:33"}""",
            WashArea::class.java
        )
        assertEquals(2L, building.buildingId)
        assertEquals("7栋", building.buildingName)
        assertEquals(2, building.markId)
        assertEquals("7栋", building.label)

        // markId=3 → 该楼栋的楼层
        val floor = gson.fromJson(
            """{"id":12,"areaId":1,"buildingId":2,"buildingName":"7栋",
                "floorId":71,"floorName":"1层","markId":3,"idleDeviceNum":3,"isBooking":1,"bookingNumber":2}""",
            WashArea::class.java
        )
        assertEquals(71L, floor.floorId)
        assertEquals("1层", floor.label)
        assertEquals(3, floor.idleDeviceNum)
        assertEquals(2, floor.bookingNumber)
    }
}

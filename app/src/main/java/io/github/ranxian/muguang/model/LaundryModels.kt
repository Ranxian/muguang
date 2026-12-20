package io.github.ranxian.muguang.model

import com.google.gson.annotations.SerializedName

/**
 * `GET /device/reservation/wash/area/List/v2` 的一条（官方 `PrepaidAreaInfo`）。
 *
 * 同一个接口两种用法，由请求参数 `markId` 区分（官方 `WashingOrderV3Activity`）：
 * - `markId=2` → **楼栋**列表（`buildingId` / `buildingName` 有值，楼层字段为空）；
 * - `markId=3` + `areaId` + `buildingId` → 该楼栋的**楼层**列表（`floorId` / `floorName`）。
 *
 * 字段一律可空 + 默认值：这是纯展示用的清单，缺字段不该让整页解析失败。
 */
data class WashArea(
    val id: Long = 0,
    val areaId: Long = 0,
    val areaName: String? = null,
    val buildingId: Long = 0,
    val buildingName: String? = null,
    val floorId: Long = 0,
    val floorName: String? = null,
    val roomName: String? = null,
    /** 该楼层空闲设备数（服务端给的汇总，可用来在楼栋后标「空闲 n 台」） */
    val idleDeviceNum: Int = 0,
    val isBooking: Int? = null,
    val bookingNumber: Int = 0,
    val markId: Int = 0
) {
    /** 楼层显示名：`1层`；没有楼层名时退回房间名 / 楼栋名 */
    val label: String
        get() = floorName?.takeIf { it.isNotBlank() }
            ?: roomName?.takeIf { it.isNotBlank() }
            ?: buildingName?.takeIf { it.isNotBlank() }
            ?: ""
}

/**
 * `GET /device/reservation/wash/device/List` 的一条（官方 `WashingDeviceBean`）。
 *
 * 这是**设备视角**的清单，不看订单归属：谁在洗、洗到哪一步（洗涤中 / 漂洗中 / 脱水中）、
 * 有没有故障、排了几个人，服务端都直接给。两个订单接口都拿不到这些：
 * - `washer/status` 只给「本机视角」的剩余秒，故障机器直接回空闲（`errorCode 0`）；
 * - `lastOrder/byMac` 的 `liquidOrderStatus` 在故障单上一直是「运行中」，
 *   机器坏了半天，卡片还显示「他人使用中」。
 *
 * ⚠️ 没有 snCode——启动 / 查状态要用 SN，得再走一次 `device/info/mac`。
 */
data class LaundryDevice(
    @SerializedName(value = "deviceId", alternate = ["DevID"])
    val deviceId: Long = 0,
    val deviceName: String = "",
    /** 官方洗衣类子类：1 洗衣机 / 2 烘干机 / 3 洗鞋机 */
    val childTypeId: Int = 0,
    val smallTypeId: Int = 0,
    val macAddress: String? = null,
    /** 0 = 空闲，1 = 有人在用（含故障、收尾） */
    val isUse: Int = 0,
    /** 机器真实阶段：空闲 / 使用中 / 洗涤中 / 漂洗中 / 脱水中 / 异常 …（服务端原话） */
    val workStatusName: String? = null,
    /** 排队 / 预约人数 */
    val rankCount: Int = 0,
    val onlineStatusId: Int = 1,
    val roomName: String? = null,
    val isBookable: Int = 0,
    val isBooking: Int = 0,
    val maxBookingNum: Int = 0,
    val remainBookingNum: Int = 0,
    /**
     * 所在区域 / 楼栋 / 楼层——**响应里没有**，是列表请求自己带的参数，
     * 由调用方回填，这样每台设备都知道自己去哪一层刷新真实阶段。
     */
    val areaId: Long = 0,
    val buildingId: Long = 0,
    val buildingName: String? = null,
    val floorId: Long = 0,
    val floorName: String? = null
) {
    val stageText: String get() = workStatusName?.trim().orEmpty()

    /** 机器忙不忙（故障、收尾也算忙——都不能用） */
    val isBusy: Boolean get() = isUse != 0

    /**
     * 故障 / 离线：服务端阶段文案里带「异常」「故障」「离线」。
     * 实测某校故障机器是 `workStatusName="异常"`、`isUse=1`。
     */
    val isFault: Boolean
        get() {
            val s = stageText
            return s.contains("异常") || s.contains("故障") || s.contains("离线") || s.contains("维修")
        }

    /** 正在执行的洗涤阶段：洗涤中 / 漂洗中 / 脱水中（「使用中」只是有单，还没开洗） */
    val isWashing: Boolean
        get() {
            val s = stageText
            return s.contains("洗涤") || s.contains("漂洗") || s.contains("脱水") || s.contains("甩干") || s.contains("烘干")
        }

    /** 有单但机器还没开始洗（刚下单、等人放衣服按启动） */
    val isWaitingStart: Boolean get() = isBusy && stageText == "使用中"

    /** 洗鞋机：以官方 `childTypeId=3` 为准，个别校区清单不下发子类时看名字前缀 */
    val isShoeWasher: Boolean
        get() = childTypeId == 3 || deviceName.startsWith("洗鞋")

    val isDryer: Boolean
        get() = !isShoeWasher &&
            (childTypeId == 2 || deviceName.startsWith("烘干") || deviceName.startsWith("干衣"))

    /** 展示用设备类型名 */
    val typeName: String
        get() = when {
            isShoeWasher -> "洗鞋机"
            isDryer -> "烘干机"
            else -> "洗衣机"
        }

    /** 图标标识（走 DeviceGlyph 的渲染时映射；烘干机暂时和洗衣机共用一枚） */
    val typeEmoji: String get() = if (isShoeWasher) "👟" else "🧺"

    /**
     * 清单行上的名字。楼层清单里的 `deviceName` 只是编号（实测某校：洗衣机 `101` / `102`，
     * 洗鞋机 `1`），单独一个数字读不出是什么——补成「101 号机」；
     * 洗鞋机 / 烘干机把类型写进名字，和同一层的洗衣机区分开（「1 号洗鞋机」）。
     * 编号不是纯数字的学校原样显示。
     */
    val displayName: String
        get() {
            val raw = deviceName.trim()
            return when {
                raw.isEmpty() -> typeName
                raw.all { it.isDigit() } ->
                    if (typeName == "洗衣机") "$raw 号机" else "$raw 号$typeName"
                isShoeWasher || isDryer -> "$typeName · $raw"
                else -> raw
            }
        }

    /**
     * 机器清单能给的状态小字（这台没绑定、没有订单数据时用）：
     * `空闲` / `洗涤中` / `等待启动` / `故障`，排队时追加「排队 n 人」。
     */
    val statusLine: String
        get() = listOfNotNull(
            when {
                isFault -> "故障"
                !isBusy -> "空闲"
                isWaitingStart -> "等待启动"
                else -> stageText.ifBlank { "使用中" }
            },
            if (rankCount > 0) "排队 ${rankCount} 人" else null
        ).joinToString(" · ")
}

/**
 * 清单里的一条 → 设备信息。清单没有 SN 和预扣金额，这两项要等 `device/info/mac` 回来才有：
 * SN 为空时绑定 / 启动都会被拒绝（界面要把按钮先置灰），面板先用它即时弹出。
 */
fun LaundryDevice.toDeviceInfo(snCode: String = ""): DeviceInfo = DeviceInfo(
    deviceId = deviceId.toInt(),
    deviceName = deviceName,
    snCode = snCode,
    macAddress = macAddress.orEmpty(),
    withholdMoney = 0.0,
    onlineStatusId = onlineStatusId,
    bigTypeId = 6,
    bigTypeName = "洗烘设备",
    smallTypeId = smallTypeId.takeIf { it > 0 },
    childTypeId = childTypeId.takeIf { it > 0 },
    areaId = areaId.takeIf { it > 0 },
    buildingId = buildingId.takeIf { it > 0 },
    buildingName = buildingName,
    floorId = floorId.takeIf { it > 0 },
    floorName = floorName
)

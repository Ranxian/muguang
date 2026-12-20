package io.github.ranxian.muguang.api

object WasherApiContract {
    const val MODE_LIST = "/device/mode/list"
    const val START = "/order/tcpDevice/downRate/modeOrder"
    const val STATUS = "/order/tcpDevice/washer/status"

    /**
     * 设备视角的「最近一单」：**不分归属**，谁在洗都返回。
     *
     * 官方 6.5.29 用它驱动设备页（`BaseDeviceActivity.S4` → `gj.d.g()` →
     * `OrderByMacResponse`/`OrderLastBean`）；而 `washer/status` 对非本人订单
     * 回 `errorCode 0`（实测 + 官方 `WashingNetActivity.Z4` 的 0 分支即空闲 UI），
     * 拿不到别人的订单。
     */
    const val LAST_ORDER_BY_MAC = "/order/query/lastOrder/byMac"

    /**
     * 洗衣房的楼栋 / 楼层清单（官方 `gj.b.n()`，GET）。
     *
     * `markId=2` 回楼栋，`markId=3` + `areaId` + `buildingId` 回该楼栋的楼层——
     * 同一个接口两种粒度（`WashingOrderV3Activity.F1`）。
     */
    const val WASH_AREA_LIST = "/device/reservation/wash/area/List/v2"

    /**
     * 某一层洗衣类设备的清单（官方 `gj.b.o()`，GET）：类型 / 是否在用 / 真实阶段 / 排队人数。
     *
     * 官方「附近设备」页按它出列表（`WashingOrderV3Activity.G1`），参数
     * `markId=3` + `areaId` + `buildingId` + `floorId` + `childTypeId`（0 = 全部类型）+ 分页。
     */
    const val LAUNDRY_DEVICE_LIST = "/device/reservation/wash/device/List"
}

package io.github.ranxian.muguang.data

import io.github.ranxian.muguang.model.LaundryDevice

/**
 * 楼层设备清单的短缓存（纯内存，按楼层一份）。
 *
 * 绑定洗衣机的状态是 5 秒一轮，但机器阶段（洗涤中 / 漂洗中 / 脱水中）没必要每轮重拉：
 * 同一层绑了两台就是两台共用一份清单。有效期内的请求直接复用上一次的结果。
 *
 * 失败也记时间：一次网络抖动不会让下一轮（5 秒后）立刻重试风暴；
 * 上一次成功的清单继续可用（[get] 不看有效期，由调用方决定要不要信）。
 */
class LaundryFloorCache(private val ttlMs: Long = 10_000L) {

    private val fetchedAt = mutableMapOf<String, Long>()
    private val devices = mutableMapOf<String, List<LaundryDevice>>()

    fun key(areaId: Long, buildingId: Long, floorId: Long): String = "$areaId/$buildingId/$floorId"

    /** 这一层的清单还在有效期内（没拉过 / 过期 → false，该重拉了） */
    fun isFresh(key: String, nowMs: Long): Boolean {
        val at = fetchedAt[key] ?: return false
        return nowMs - at in 0 until ttlMs
    }

    fun put(key: String, list: List<LaundryDevice>?, nowMs: Long) {
        fetchedAt[key] = nowMs
        if (list != null) devices[key] = list
    }

    /** 上一次成功的清单；从没成功过返回 null */
    fun get(key: String): List<LaundryDevice>? = devices[key]

    fun clear() {
        fetchedAt.clear()
        devices.clear()
    }
}

package io.github.ranxian.muguang.data

import io.github.ranxian.muguang.api.NetworkModule
import io.github.ranxian.muguang.api.getLastOrderByMacSafe
import io.github.ranxian.muguang.api.getLaundryDevicesSafe
import io.github.ranxian.muguang.api.getWashAreasSafe
import io.github.ranxian.muguang.api.getWasherModesSafe
import io.github.ranxian.muguang.api.queryWasherStatusSafe
import io.github.ranxian.muguang.api.startWasherSafe
import io.github.ranxian.muguang.model.BaseResponse
import io.github.ranxian.muguang.model.DeviceInfo
import io.github.ranxian.muguang.model.LaundryDevice
import io.github.ranxian.muguang.model.OrderLastBean
import io.github.ranxian.muguang.model.WashArea
import io.github.ranxian.muguang.model.WasherMode
import io.github.ranxian.muguang.model.WasherSession
import io.github.ranxian.muguang.model.WasherStatus
import io.github.ranxian.muguang.utils.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

sealed interface WasherStartOutcome {
    data class Started(
        val session: WasherSession,
        val status: WasherStatus?
    ) : WasherStartOutcome

    data class Resumed(
        val session: WasherSession,
        val status: WasherStatus?
    ) : WasherStartOutcome

    data class InUseByOthers(val message: String) : WasherStartOutcome

    data class Failed(
        val message: String,
        val errorCode: Int? = null
    ) : WasherStartOutcome
}

object WasherController {


    suspend fun loadModes(device: DeviceInfo) =
        NetworkModule.apiService.getWasherModesSafe(
            smallTypeId = device.smallTypeId
                ?: throw IllegalArgumentException("设备缺少 smallTypeId，无法读取洗衣模式")
        )


    suspend fun start(
        device: DeviceInfo,
        mode: WasherMode
    ): WasherStartOutcome {
        if (!device.isLaundry) {
            return WasherStartOutcome.Failed("该设备不是已支持的洗衣机")
        }
        if (device.snCode.isBlank()) {
            return WasherStartOutcome.Failed("设备缺少 SN 码，无法启动")
        }
        if (mode.typeId <= 0) {
            return WasherStartOutcome.Failed("所选模式缺少有效编号")
        }

        val resp = try {
            NetworkModule.apiService.startWasherSafe(
                snCode = device.snCode,
                modeTypeId = mode.typeId,
                auth = NetworkModule.authFields(),
                isHaier = device.isHaierDevice
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e("启动洗衣机失败", e)
            return WasherStartOutcome.Failed("网络异常，未能启动设备")
        }

        if (resp.success && resp.errorCode == 0) {
            val orderId = resp.data?.timeIds.orEmpty()
            val status = pollInitialStatus(device)
            val resolvedOrder = orderId.ifBlank { status?.orderKey.orEmpty() }
            if (resolvedOrder.isBlank()) {
                AppLogger.w("洗衣机启动成功，但暂未拿到 timeIds：${device.snCode}")
            }
            return WasherStartOutcome.Started(
                session = WasherSession(
                    device = device,
                    mode = mode,
                    orderId = resolvedOrder,
                    preDeductMilliYuan = resp.data?.perMoney ?: mode.money
                ),
                status = status
            )
        }
        if (resp.errorCode == 307 && resp.data?.isOwner != false) {
            val status = pollInitialStatus(device)
            val orderId = resp.data?.timeIds.orEmpty().ifBlank { status?.orderKey.orEmpty() }
            return WasherStartOutcome.Resumed(
                session = WasherSession(
                    device = device,
                    mode = mode,
                    orderId = orderId,
                    preDeductMilliYuan = resp.data?.perMoney ?: mode.money
                ),
                status = status
            )
        }
        if (resp.errorCode == 307 || resp.data?.isOwner == false) {
            return WasherStartOutcome.InUseByOthers("该设备正在被他人使用")
        }
        return WasherStartOutcome.Failed(
            resp.displayMessage ?: "启动失败",
            resp.errorCode
        )
    }

    /**
     * 查询洗衣机状态。
     *
     * 官方语义（`BaseDeviceActivity.Z4` / `WashingNetActivity.Z4`，6.5.29 反编译确认）：
     * - `errorCode == 0` → **空闲**，`data` 通常为 null（这不是失败）
     * - `errorCode == 307` → 有进行中订单，`data` 携带订单详情；官方在 `isOwner=false`
     *   时同样读 `time`/`timeIds`（他人订单也显示倒计时），所以这里不按归属丢数据
     * - 剩余秒数字段正式名是 `expireTimes`，`time` 只是别名（已补进模型）
     *
     * 返回 null 仅表示**网络/解析失败**；「设备空闲」返回全零标记对象，
     * 让调用方用 `looksActive` 区分两种情况。
     */
    suspend fun status(device: DeviceInfo): WasherStatus? {
        if (device.snCode.isBlank()) return null
        val resp = try {
            NetworkModule.apiService.queryWasherStatusSafe(
                snCode = device.snCode,
                auth = NetworkModule.authFields(),
                isHaier = device.isHaierDevice
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e("查询洗衣机状态失败", e)
            return null
        }

        // 有 data 就交出去（他人订单也带剩余时间）；errorCode 0 且无 data = 明确空闲
        val data = resp.data
        if (data != null) return data
        if (resp.success && resp.errorCode == 0) return WasherStatus(isOwner = true)
        return null
    }


    /**
     * 设备视角的最近一单（`order/query/lastOrder/byMac`）。
     *
     * 用途：`washer/status` 是**本机视角**，有的学校对他人的订单直接回 `errorCode 0`
     * （等同空闲），绑定卡片就会把「别人正在洗」显示成「空闲」。这个接口用 mac
     * 查设备侧订单，不看归属。
     *
     * 返回 null 表示「没有订单」或「查询失败」——两者对上层都是「这条渠道没有信息」，
     * 是否空闲由 [status] 决定。
     */
    suspend fun lastOrder(device: DeviceInfo): OrderLastBean? {
        val mac = device.macAddress.takeIf { it.isNotBlank() }
            ?: device.realMac?.takeIf { it.isNotBlank() }
            ?: return null
        return try {
            val resp = NetworkModule.apiService.getLastOrderByMacSafe(
                macAddress = mac,
                isHaier = device.isHaierDevice
            )
            if (resp.success || resp.errorCode == 0) resp.data else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e("查询设备最近订单失败", e)
            null
        }
    }

    private suspend fun pollInitialStatus(device: DeviceInfo): WasherStatus? {
        repeat(4) { attempt ->
            if (attempt > 0) delay(500)
            status(device)?.let { return it }
        }
        return null
    }

    // ── 洗衣房：楼栋 / 楼层 / 设备清单（官方「附近设备」页的数据源） ──

    /**
     * 楼栋（`markId=2`）或某栋的楼层（`markId=3`）。
     * 空列表 = 服务端确认没有数据；失败见 [LaundryList] 的两种结局。
     */
    suspend fun washAreas(markId: Int, areaId: Long = 0, buildingId: Long = 0): LaundryList<WashArea> =
        when (val result = laundryList<WashArea>("洗衣房清单（markId=$markId building=$buildingId）") {
            NetworkModule.apiService.getWashAreasSafe(markId, areaId, buildingId)
        }) {
            is LaundryList.Ok -> LaundryList.Ok(result.items.filter { it.label.isNotBlank() })
            is LaundryList.Rejected, is LaundryList.Unreachable -> result
        }

    /**
     * 某一层的洗衣类设备（洗衣机 / 烘干机 / 洗鞋机），带机器真实阶段。
     *
     * 同一层只取一页（`pageSize=50`，一层的设备远不到这个数）。按「类型 → 名称」排序，
     * 服务端的顺序是乱的（实测 101、103、洗鞋、102）。
     * 没拿到时调用方要保留上一次的清单，不能当成「没有设备」。
     */
    suspend fun floorDevices(areaId: Long, buildingId: Long, floorId: Long): LaundryList<LaundryDevice> =
        when (val result = laundryList<LaundryDevice>("楼层设备清单（$areaId/$buildingId/$floorId）") {
            NetworkModule.apiService.getLaundryDevicesSafe(areaId, buildingId, floorId)
        }) {
            is LaundryList.Ok -> LaundryList.Ok(sortLaundry(result.items))
            is LaundryList.Rejected, is LaundryList.Unreachable -> result
        }

    /** 一次清单请求：成功交出数据（可能为空），服务端拒绝和网络异常分开报 */
    private suspend inline fun <T> laundryList(
        what: String,
        block: () -> BaseResponse<List<T>>
    ): LaundryList<T> {
        return try {
            val resp = block()
            if (resp.success || resp.errorCode == 0) {
                LaundryList.Ok(resp.data.orEmpty())
            } else {
                AppLogger.w("$what 失败：${resp.errorCode} ${resp.displayMessage}")
                LaundryList.Rejected
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("$what 异常：${e.message}")
            LaundryList.Unreachable
        }
    }

    private fun sortLaundry(devices: List<LaundryDevice>): List<LaundryDevice> =
        devices.sortedWith(compareBy({ laundryTypeOrder(it.childTypeId) }, { it.deviceName }, { it.deviceId }))
}

/**
 * 清单请求的两种失败必须分开处理：
 * - [Rejected]：服务端明确回了错误码（学校没开通这个接口 / 会话失效）。重试没有意义，
 *   先把入口藏起来，过一阵再探一次（万一只是服务端抽风）；
 * - [Unreachable]：网络 / 解析异常。入口要保留，下一次打开照常重试——
 *   启动时断了一下网就整个会话看不到洗衣房，是以前的真实行为。
 */
sealed class LaundryList<out T> {
    data class Ok<T>(val items: List<T>) : LaundryList<T>()
    object Rejected : LaundryList<Nothing>()
    object Unreachable : LaundryList<Nothing>()
}

/** 清单里的类型顺序：洗衣机 → 烘干机 → 洗鞋机（没给子类编号的排最前，和洗衣机同组） */
internal fun laundryTypeOrder(childTypeId: Int): Int = when (childTypeId) {
    2 -> 1
    3 -> 2
    else -> 0
}

package io.github.ranxian.muguang.data

import io.github.ranxian.muguang.model.OrderLastBean
import io.github.ranxian.muguang.model.WasherStatus
import io.github.ranxian.muguang.model.parseRemainingHint
import io.github.ranxian.muguang.model.parseServerTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundWasherStateTest {

    @Test
    fun `active owner shows remaining from server time`() {
        val status = WasherStatus(isOwner = true, modelName = "标准洗", modeTime = 1800, time = 605)
        val view = BoundWasherState.from(status, sessionStartedAtMs = null, nowMs = 1_000L, failed = false)
        assertTrue(view.known)
        assertTrue(view.isActive)
        assertTrue(view.isOwner)
        assertEquals("使用中", view.statusLabel)
        // 模式名进了 modeName 字段（subline 渲染「标准洗 · 剩余 …」），stageText 不再重复它
        assertEquals("标准洗", view.modeName)
        assertEquals("设备运行中", view.stageText)
        assertEquals(605, view.remainingSec)
        assertEquals("标准洗 · 剩余 10:05", BoundWasherState.cardSubline(view, 0, 0))
    }

    @Test
    fun `someone else using still exposes remaining time`() {
        val status = WasherStatus(isOwner = false, modelName = "快洗", modeTime = 1200, time = 300)
        val view = BoundWasherState.from(status, sessionStartedAtMs = null, nowMs = 1_000L, failed = false)
        assertTrue(view.isActive)
        assertFalse(view.isOwner)
        assertEquals("他人使用中", view.statusLabel)
        assertEquals(300, view.remainingSec)
    }

    @Test
    fun `others order without expireTimes shows unknown remaining instead of fake countdown`() {
        // 他人订单：无 time 且没有可信起点 → 不用 modeTime 编造倒计时
        val status = WasherStatus(isOwner = false, modeTime = 1200, timeIds = "T9")
        val view = BoundWasherState.from(status, sessionStartedAtMs = null, nowMs = 1_000L, failed = false)
        assertTrue(view.isActive)
        assertEquals("他人使用中", view.statusLabel)
        assertEquals(0, view.remainingSec)
    }

    @Test
    fun `expireTimes alternate name parses as time`() {
        // Gson 走 alternate 名（v3 接口实际下发 expireTimes），
        // 这里用 Gson 直接反序列化验证别名生效
        val gson = com.google.gson.Gson()
        val status = gson.fromJson(
            """{"isOwner":false,"expireTimes":420,"timeIds":"T1","modelName":"标准洗"}""",
            WasherStatus::class.java
        )
        assertEquals(420, status.time)
        val view = BoundWasherState.from(status, sessionStartedAtMs = null, nowMs = 1_000L, failed = false)
        assertTrue(view.isActive)
        assertEquals("他人使用中", view.statusLabel)
        assertEquals(420, view.remainingSec)
    }

    @Test
    fun `idle device shows idle and no countdown`() {
        val status = WasherStatus(isOwner = true)
        val view = BoundWasherState.from(status, sessionStartedAtMs = null, nowMs = 1_000L, failed = false)
        assertTrue(view.known)
        assertFalse(view.isActive)
        assertEquals("空闲", view.statusLabel)
        assertEquals(0, view.remainingSec)
        assertEquals("等待使用", view.stageText)
    }

    @Test
    fun `failed query is unknown rather than idle`() {
        val view = BoundWasherState.from(null, sessionStartedAtMs = null, nowMs = 1_000L, failed = true)
        assertFalse(view.known)
        assertEquals("状态未知", view.statusLabel)
        assertEquals(0, view.remainingSec)
    }

    @Test
    fun `remaining falls back to modeTime minus own session start`() {
        // looksActive 要求订单存在（timeIds / liquidOrderStatus / time 三者之一），
        // 只有 time>0 之外的"有订单但服务端还没回剩余秒"才会落到 modeTime 回退
        val status = WasherStatus(isOwner = true, modeTime = 1800, timeIds = "T123")
        val view = BoundWasherState.from(
            status,
            sessionStartedAtMs = 1_000_000L,
            nowMs = 1_000_000L + 120_000L,
            failed = false
        )
        assertEquals(1800 - 120, view.remainingSec)
    }

    @Test
    fun `remaining stays unknown for others order without server time`() {
        val status = WasherStatus(isOwner = false, modeTime = 1800, time = 0)
        val view = BoundWasherState.from(status, sessionStartedAtMs = null, nowMs = 1_000L, failed = false)
        assertEquals(0, view.remainingSec)
    }

    @Test
    fun `idle controller marker renders as idle not unknown`() {
        // WasherController 对 errorCode==0 且 data==null 返回全零标记对象；
        // 它必须被投影为「空闲」而不是「状态未知」
        val status = WasherStatus(isOwner = true)
        val view = BoundWasherState.from(status, sessionStartedAtMs = null, nowMs = 1_000L, failed = false)
        assertTrue(view.known)
        assertEquals("空闲", view.statusLabel)
    }

    // ── 双查：设备视角 lastOrder/byMac 补「别人在用却显示空闲」的洞 ──

    @Test
    fun `other users running order from lastOrder beats idle status`() {
        // 现象：别人正在洗，washer/status 却回空闲（errorCode 0）
        val idleStatus = WasherStatus(isOwner = true)
        val startedMs = 1_000_000L
        val lastOrder = OrderLastBean(
            accountId = "someone-else",
            consumeDate = format(startedMs),
            liquidOrderNo = "L2026",
            liquidOrderStatus = 0,
            modeTime = 1800,
            typeName = "标准洗"
        )
        val view = BoundWasherState.from(
            status = idleStatus,
            lastOrder = lastOrder,
            sessionStartedAtMs = null,
            nowMs = startedMs + 600_000L,
            failed = false,
            myAccountId = "me"
        )
        assertTrue(view.isActive)
        assertFalse(view.isOwner)
        assertEquals("他人使用中", view.statusLabel)
        // 1800 - 600 = 1200 秒
        assertEquals(1200, view.remainingSec)
    }

    @Test
    fun `own running order from lastOrder is reported as mine`() {
        val startedMs = 2_000_000L
        val lastOrder = OrderLastBean(
            accountId = "me",
            consumeDate = format(startedMs),
            liquidOrderNo = "L1",
            liquidOrderStatus = 0,
            modeTime = 1200
        )
        val view = BoundWasherState.from(
            status = null,
            lastOrder = lastOrder,
            sessionStartedAtMs = null,
            nowMs = startedMs + 60_000L,
            failed = false,
            myAccountId = "me"
        )
        assertTrue(view.isActive)
        assertTrue(view.isOwner)
        assertEquals("使用中", view.statusLabel)
        assertEquals(1140, view.remainingSec)
    }

    @Test
    fun `finished last order is not treated as running`() {
        val startedMs = 3_000_000L
        val lastOrder = OrderLastBean(
            consumeDate = format(startedMs),
            liquidOrderNo = "L2",
            liquidOrderStatus = 1,
            modeTime = 1200
        )
        val view = BoundWasherState.from(
            status = null,
            lastOrder = lastOrder,
            sessionStartedAtMs = null,
            nowMs = startedMs + 60_000L,
            failed = false,
            myAccountId = "me"
        )
        assertFalse(view.isActive)
        assertEquals("空闲", view.statusLabel)
        assertEquals(0, view.remainingSec)
    }

    @Test
    fun `queued order past its nominal duration stays running`() {
        // 回归用户实测 bug：consumeDate 是**下单**时间，排队的单真正上水比它晚得多。
        // 「排队 40 分钟 + 洗 45 分钟」时 elapsed 早已超过 modeTime+旧宽限，
        // 旧逻辑判成已结束 → 卡片显示「空闲」，明明在洗。服务端 liquidOrderStatus==0
        // 是运行中的权威说法（官方 w7()：0=运行中 / 1=已完成），客户端只做展示。
        val placedMs = 4_000_000L
        val lastOrder = OrderLastBean(
            consumeDate = format(placedMs),
            liquidOrderNo = "L3",
            liquidOrderStatus = 0,
            modeTime = 600
        )
        // 下单后 40 分钟（旧逻辑这里必然判死），设备正在洗
        val nowMs = placedMs + 40 * 60 * 1000L
        val view = BoundWasherState.from(
            status = null,
            lastOrder = lastOrder,
            sessionStartedAtMs = null,
            nowMs = nowMs,
            failed = false
        )
        assertTrue(view.isActive)
        assertEquals("使用中", view.statusLabel)
        // 排队场景的剩余估算是负数被夹成 0 → 显示回退到阶段文案
        assertEquals(0, view.remainingSec)
    }

    @Test
    fun `mode name prefers status then falls back to lastOrder`() {
        val placedMs = 6_000_000L
        val lastOrder = OrderLastBean(
            consumeDate = format(placedMs),
            liquidOrderNo = "L5",
            liquidOrderStatus = 0,
            modeTime = 1800,
            typeName = "快洗"
        )
        // status 没给 modelName（学校对他人订单回空壳）→ 用设备视角的 typeName
        val fromOrder = BoundWasherState.from(
            status = null, lastOrder = lastOrder, nowMs = placedMs + 60_000L, failed = false
        )
        assertEquals("快洗", fromOrder.modeName)
        // status 给了 modelName（307+他人订单带 modelName）→ 优先用它
        val fromStatus = BoundWasherState.from(
            status = WasherStatus(isOwner = false, modelName = "标准洗", time = 900, timeIds = "T9"),
            lastOrder = lastOrder, nowMs = placedMs + 60_000L, failed = false
        )
        assertEquals("标准洗", fromStatus.modeName)
        // 空闲设备不显示模式
        val idle = BoundWasherState.from(
            status = WasherStatus(isOwner = true), lastOrder = null, nowMs = placedMs, failed = false
        )
        assertEquals("", idle.modeName)
    }

    @Test
    fun `server remaining wins over lastOrder estimate`() {
        val startedMs = 5_000_000L
        val status = WasherStatus(isOwner = false, time = 420, timeIds = "T1")
        val lastOrder = OrderLastBean(
            consumeDate = format(startedMs),
            liquidOrderNo = "L4",
            liquidOrderStatus = 0,
            modeTime = 1800
        )
        val view = BoundWasherState.from(
            status = status,
            lastOrder = lastOrder,
            sessionStartedAtMs = null,
            nowMs = startedMs + 60_000L,
            failed = false
        )
        assertEquals(420, view.remainingSec)
    }

    @Test
    fun `both sources failing stays unknown not idle`() {
        val view = BoundWasherState.from(
            status = null,
            lastOrder = null,
            sessionStartedAtMs = null,
            nowMs = 1_000L,
            failed = true
        )
        assertFalse(view.known)
        assertEquals("状态未知", view.statusLabel)
    }

    @Test
    fun `lastOrder json uses official alternate names`() {
        val bean = com.google.gson.Gson().fromJson(
            """{"macAddress":"AA:BB","modeMoney":300,"preDeductMoney":"3.00",
               "xfModel":7,"modeName":"快洗","liquidOrderNo":"L9",
               "liquidOrderStatus":0,"modeTime":900,"consumeDate":"2026-10-24 10:00:00"}""",
            OrderLastBean::class.java
        )
        assertEquals("AA:BB", bean.deviceMac)
        assertEquals(300, bean.money)
        assertEquals("3.00", bean.perMoney)
        assertEquals(7, bean.typeId)
        assertEquals("快洗", bean.typeName)
        assertEquals("L9", bean.orderKey)
        assertEquals(900, bean.modeTime)
        assertTrue(bean.startAtMs > 0L)
    }

    @Test
    fun `parseServerTime accepts common formats and rejects garbage`() {
        assertTrue(parseServerTime("2026-10-24 10:00:00") > 0L)
        assertTrue(parseServerTime("2026-10-24T10:00:00") > 0L)
        assertTrue(parseServerTime("2026/10/24 10:00:00") > 0L)
        assertEquals(0L, parseServerTime(""))
        assertEquals(0L, parseServerTime(null))
        assertEquals(0L, parseServerTime("not-a-time"))
    }

    // ── 剩余时间精度：服务器时钟 / 文案剩余 / 观测启动 / 估算标记 ──

    @Test
    fun `consumeDate only estimate is flagged as estimate`() {
        // 别人在用、只知道下单时间：界面必须标「约」，不能当倒计时
        val startedMs = 6_000_000L
        val lastOrder = OrderLastBean(
            consumeDate = format(startedMs), liquidOrderNo = "L5",
            liquidOrderStatus = 0, modeTime = 2700
        )
        val view = BoundWasherState.from(
            status = null, lastOrder = lastOrder, sessionStartedAtMs = null,
            nowMs = startedMs + 1_020_000L, failed = false, myAccountId = "me"
        )
        assertEquals(1680, view.remainingSec)   // 2700 - 1020
        assertTrue(view.remainingIsEstimate)
    }

    @Test
    fun `observed start overrides late consumeDate`() {
        // 用户实测：机器剩 41 分钟，按下单时间算只有 28 分钟。
        // 差别 13 分钟 = 下单后排队，真正上水晚 13 分钟。
        val orderMs = 7_000_000L
        val actuallyStartedMs = orderMs + 13 * 60_000L
        val lastOrder = OrderLastBean(
            consumeDate = format(orderMs), liquidOrderNo = "L6",
            liquidOrderStatus = 0, modeTime = 2700
        )
        val view = BoundWasherState.from(
            status = null, lastOrder = lastOrder, sessionStartedAtMs = null,
            nowMs = actuallyStartedMs + 4 * 60_000L, failed = false,
            startedAtOverrideMs = actuallyStartedMs, startIsObserved = true
        )
        assertEquals(41 * 60, view.remainingSec)
        assertFalse(view.remainingIsEstimate)
    }

    @Test
    fun `queued prediction is still marked as estimate`() {
        // 上一单还没洗完 → 预测的上水时刻，仍要标「约」
        val orderMs = 8_000_000L
        val predictedStartMs = orderMs + 13 * 60_000L
        val lastOrder = OrderLastBean(
            consumeDate = format(orderMs), liquidOrderNo = "L7",
            liquidOrderStatus = 0, modeTime = 1800
        )
        val view = BoundWasherState.from(
            status = null, lastOrder = lastOrder, sessionStartedAtMs = null,
            nowMs = orderMs + 60_000L, failed = false,
            startedAtOverrideMs = predictedStartMs, startIsObserved = false
        )
        // 还没到预测上水时间：剩余夹在总时长以内
        assertEquals(1800, view.remainingSec)
        assertTrue(view.remainingIsEstimate)
    }

    @Test
    fun `server time is exact for own order and order-based for others`() {
        // 7 轮纵向实测（2026-12-20）：他人订单的 expireTimes == 下单时间 + 模式时长 − 现在，
        // 和 consumeDate 估算是同一个数，不是机器进度。自己的单它就是订单的权威倒计时；
        // 别人的单按估算处理——界面只给「已用」，不把它当精确倒计时。
        val others = WasherStatus(isOwner = false, time = 2460, timeIds = "T2", modeTime = 2700)
        val othersView = BoundWasherState.from(
            status = others, lastOrder = null, sessionStartedAtMs = null,
            nowMs = 9_000_000L, failed = false
        )
        assertEquals(2460, othersView.remainingSec)
        assertTrue(othersView.remainingIsEstimate)
        assertFalse(othersView.showsCountdown)

        val ownView = BoundWasherState.from(
            status = others.copy(isOwner = true), lastOrder = null, sessionStartedAtMs = null,
            nowMs = 9_000_000L, failed = false
        )
        assertFalse(ownView.remainingIsEstimate)
        assertTrue(ownView.showsCountdown)
    }

    @Test
    fun `server time larger than mode duration is capped`() {
        // 个别校区把「已用」塞进 time；超过总时长的值不可信
        val status = WasherStatus(isOwner = false, time = 3600, timeIds = "T3", modeTime = 2700)
        val view = BoundWasherState.from(
            status = status, sessionStartedAtMs = null, nowMs = 9_100_000L, failed = false
        )
        assertEquals(2700, view.remainingSec)
    }

    @Test
    fun `remaining hint in status display text is used`() {
        // 服务端文案里带剩余时间时直接采信，比任何估算都准
        val status = WasherStatus(
            isOwner = false, time = 0, timeIds = "T4", modeTime = 2700,
            liquidOrderStatusDisplay = "剩余41分钟"
        )
        val view = BoundWasherState.from(
            status = status, sessionStartedAtMs = null, nowMs = 9_200_000L, failed = false
        )
        assertEquals(41 * 60, view.remainingSec)
        // 文案和 time 一样按下单时间起算：自己的单是权威值，别人的单仍标估算
        assertTrue(view.remainingIsEstimate)
        val own = BoundWasherState.from(
            status = status.copy(isOwner = true), sessionStartedAtMs = null,
            nowMs = 9_200_000L, failed = false
        )
        assertEquals(41 * 60, own.remainingSec)
        assertFalse(own.remainingIsEstimate)
    }

    @Test
    fun `parseRemainingHint understands server wording and ignores durations`() {
        assertEquals(41 * 60, parseRemainingHint("剩余41分钟"))
        assertEquals(41 * 60, parseRemainingHint("还剩 41 分"))
        assertEquals(60 * 60 + 2 * 60, parseRemainingHint("剩余 1 小时 2 分钟"))
        assertEquals(41 * 60 + 30, parseRemainingHint("剩余41分30秒"))
        assertEquals(30, parseRemainingHint("剩余 30 秒"))
        assertEquals(12 * 60 + 34, parseRemainingHint("剩余 12:34"))
        // 模式名里的「45分钟」是总时长，不是剩余——必须拒绝
        assertEquals(0, parseRemainingHint("标准洗45分钟"))
        assertEquals(0, parseRemainingHint("运行中"))
        assertEquals(0, parseRemainingHint(null))
    }

    @Test
    fun `order placed time is exposed for fallback display`() {
        // 别人在用但只有下单时间时，界面要显示「HH:mm 下单 · 已过 …」，
        // 这个时刻必须原样暴露给 UI（服务器时间，不做本机时区/时钟换算）
        val orderMs = 10_000_000L
        val lastOrder = OrderLastBean(
            consumeDate = format(orderMs), liquidOrderNo = "L8",
            liquidOrderStatus = 0, modeTime = 2700
        )
        val view = BoundWasherState.from(
            status = null, lastOrder = lastOrder, sessionStartedAtMs = null,
            nowMs = orderMs + 17 * 60_000L, failed = false
        )
        assertEquals(orderMs, view.orderPlacedAtMs)
        assertTrue(view.remainingIsEstimate)
        assertEquals("", BoundWasherState.formatHourMinute(0L))
        assertTrue(BoundWasherState.formatHourMinute(orderMs).matches(Regex("""\d{2}:\d{2}""")))
    }

    @Test
    fun `order placed time is zero when idle`() {
        val lastOrder = OrderLastBean(
            consumeDate = format(11_000_000L), liquidOrderNo = "L9",
            liquidOrderStatus = 1, modeTime = 1200
        )
        val view = BoundWasherState.from(
            status = null, lastOrder = lastOrder, sessionStartedAtMs = null,
            nowMs = 11_100_000L, failed = false
        )
        assertFalse(view.isActive)
        assertEquals(0L, view.orderPlacedAtMs)
    }

    // ── 机器视角（楼层设备清单）：真实阶段 / 故障 / 等待启动 / 收尾 / 排队 / 已用 ──

    private fun machine(workStatus: String, isUse: Int = 1) = io.github.ranxian.muguang.model.LaundryDevice(
        deviceId = 7,
        deviceName = "洗衣--7栋-1层-102",
        childTypeId = 1,
        smallTypeId = 2,
        macAddress = "AA:BB:CC:DD:EE:01",
        isUse = isUse,
        workStatusName = workStatus
    )

    private fun othersOrder(key: String, placedMs: Long, modeTimeSec: Int = 2700) = OrderLastBean(
        accountId = "someone-else",
        consumeDate = format(placedMs),
        liquidOrderNo = key,
        liquidOrderStatus = 0,
        modeTime = modeTimeSec,
        typeName = "标准洗"
    )

    @Test
    fun `machine-observed start gives others order a precise countdown and elapsed`() {
        // 用户实测过的场景：下单后排队 13 分钟才真正上水，机器剩 41 分钟而按下单时间只有 28。
        // 轮询看到机器从「没在洗」翻到「洗涤中」→ 启动时刻已知 → 剩余按机器进度算。
        val orderMs = 12_000_000L
        val startedMs = orderMs + 13 * 60_000L
        val nowMs = startedMs + 4 * 60_000L
        // 本机视角的剩余秒按下单时间算：2700 − 17 分钟 = 1680
        val status = WasherStatus(isOwner = false, modelName = "标准洗", modeTime = 2700, time = 1680, timeIds = "L10")
        val view = BoundWasherState.from(
            status = status, lastOrder = othersOrder("L10", orderMs), sessionStartedAtMs = null,
            nowMs = nowMs, failed = false, myAccountId = "me",
            startedAtOverrideMs = startedMs, startIsObserved = true, startByStage = true,
            deviceStage = machine("洗涤中")
        )
        assertFalse(view.isOwner)
        assertEquals("洗涤中", view.stageName)
        assertEquals(41 * 60, view.remainingSec)
        assertTrue(view.remainingIsObserved)
        assertFalse(view.remainingIsEstimate)
        assertEquals(4 * 60, view.elapsedSec)
        assertTrue(view.elapsedIsObserved)
        assertEquals("洗涤中 · 已用 04:00 · 剩余 41:00", BoundWasherState.cardSubline(view, 0L, nowMs))
    }

    @Test
    fun `seeing the machine still idle moves the elapsed start past the order time`() {
        // 下单后第 9 分钟机器还被看到「没在洗」：已用最多 11 分钟，不能从下单起算成 20 分钟
        val orderMs = 13_000_000L
        val seenWaitingMs = orderMs + 9 * 60_000L
        val nowMs = orderMs + 20 * 60_000L
        val seen = BoundWasherState.from(
            status = null, lastOrder = othersOrder("L11", orderMs), sessionStartedAtMs = null,
            nowMs = nowMs, failed = false, myAccountId = "me",
            deviceStage = machine("漂洗中"), notWashingSinceMs = seenWaitingMs
        )
        assertEquals(11 * 60, seen.elapsedSec)
        assertFalse(seen.elapsedIsObserved)
        // 别人的单 + 估算剩余：只给「已用」
        assertEquals("漂洗中 · 已用 11:00", BoundWasherState.cardSubline(seen, 0L, nowMs))
        assertTrue(BoundWasherState.elapsedIsApproximate(seen))

        // 没看到过等待：只能从下单起算
        val blind = BoundWasherState.from(
            status = null, lastOrder = othersOrder("L11", orderMs), sessionStartedAtMs = null,
            nowMs = nowMs, failed = false, myAccountId = "me", deviceStage = machine("漂洗中")
        )
        assertEquals(20 * 60, blind.elapsedSec)
    }

    @Test
    fun `fault machine is never shown as idle`() {
        // 实测：故障机 workStatusName=异常、isUse=1；washer/status 回空闲，
        // lastOrder 一下午都是「运行中」。只看订单接口会把它显示成空闲 / 他人使用中
        val placedMs = 14_000_000L
        val view = BoundWasherState.from(
            status = WasherStatus(isOwner = true),
            lastOrder = othersOrder("L12", placedMs),
            sessionStartedAtMs = null,
            nowMs = placedMs + 3_600_000L,
            failed = false,
            myAccountId = "me",
            deviceStage = machine("异常")
        )
        assertTrue(view.isFault)
        assertTrue(view.isActive)
        assertEquals("故障", view.statusLabel)
        assertEquals(0, view.remainingSec)
        assertEquals(0, view.elapsedSec)
        assertEquals("设备故障 · 暂不可用", BoundWasherState.cardSubline(view, 0L, 0L))
        assertEquals("", BoundWasherState.endHourMinute(view, 0L, 0L, placedMs))
    }

    @Test
    fun `idle machine beats a stale running order`() {
        val placedMs = 15_000_000L
        val view = BoundWasherState.from(
            status = null, lastOrder = othersOrder("L13", placedMs), sessionStartedAtMs = null,
            nowMs = placedMs + 600_000L, failed = false,
            deviceStage = machine("空闲", isUse = 0)
        )
        assertFalse(view.isActive)
        assertEquals("空闲", view.statusLabel)
        assertEquals("空闲", BoundWasherState.cardSubline(view, 0L, 0L))
    }

    @Test
    fun `fresh order waiting for the start key has no countdown`() {
        // 实测：刚下单的机器显示「使用中」（还没开洗），要等人放衣服按启动键
        val placedMs = 16_000_000L
        val view = BoundWasherState.from(
            status = null, lastOrder = othersOrder("L14", placedMs), sessionStartedAtMs = null,
            nowMs = placedMs + 60_000L, failed = false, myAccountId = "me",
            deviceStage = machine("使用中")
        )
        assertTrue(view.isWaitingStart)
        assertEquals("他人使用中", view.statusLabel)
        assertEquals(0, view.remainingSec)
        assertEquals(60, view.elapsedSec)
        assertEquals("等待启动 · 已下单 01:00", BoundWasherState.cardSubline(view, 0L, placedMs + 60_000L))
    }

    @Test
    fun `machine still spinning after the order ended is finishing`() {
        // 实测：下单后 44.8 分钟机器还在「脱水中」，两个订单接口都已经回空闲
        val view = BoundWasherState.from(
            status = WasherStatus(isOwner = true), lastOrder = null, sessionStartedAtMs = null,
            nowMs = 17_000_000L, failed = false, deviceStage = machine("脱水中")
        )
        assertTrue(view.isFinishing)
        assertTrue(view.isActive)
        assertEquals("收尾中", view.statusLabel)
        assertEquals("脱水中 · 即将结束", BoundWasherState.cardSubline(view, 0L, 0L))
        assertEquals(1f, BoundWasherState.progress(view, 0L, 0L), 0f)
    }

    @Test
    fun `machine list alone says busy without inventing an order`() {
        // 只拿到了清单（两个订单接口都没问）：机器在洗就是有人在洗，不能说成「收尾」
        val view = BoundWasherState.from(
            status = null, lastOrder = null, sessionStartedAtMs = null,
            nowMs = 18_000_000L, failed = false, deviceStage = machine("漂洗中")
        )
        assertTrue(view.isActive)
        assertFalse(view.isFinishing)
        assertEquals("使用中", view.statusLabel)
        assertEquals(0, view.elapsedSec)
        assertEquals("漂洗中", BoundWasherState.cardSubline(view, 0L, 0L))
    }

    @Test
    fun `queued order has no elapsed and no countdown`() {
        // 上一单还没洗完就出了新单：机器此刻洗的不是这一单，按它的下单时间算「已用」是假的
        val orderMs = 19_000_000L
        val nowMs = orderMs + 60_000L
        val prevEndMs = orderMs + 1_740_000L
        val view = BoundWasherState.from(
            status = null, lastOrder = othersOrder("L15", orderMs, modeTimeSec = 1800),
            sessionStartedAtMs = null, nowMs = nowMs, failed = false, myAccountId = "me",
            startedAtOverrideMs = prevEndMs, startIsObserved = false,
            deviceStage = machine("洗涤中"), queuedUntilMs = prevEndMs
        )
        assertTrue(view.isQueued)
        assertEquals(prevEndMs, view.queuedUntilMs)
        assertEquals(0, view.elapsedSec)
        assertFalse(view.showsCountdown)
        assertEquals("洗涤中 · 本单排队中", BoundWasherState.cardSubline(view, 0L, nowMs))
        assertEquals(0f, BoundWasherState.progress(view, 0L, nowMs), 0f)
    }

    @Test
    fun `all three sources missing is unknown but machine list alone is enough`() {
        val unknown = BoundWasherState.from(
            status = null, lastOrder = null, sessionStartedAtMs = null,
            nowMs = 20_000_000L, failed = true
        )
        assertFalse(unknown.known)
        val onlyMachine = BoundWasherState.from(
            status = null, lastOrder = null, sessionStartedAtMs = null,
            nowMs = 20_000_000L, failed = false, deviceStage = machine("空闲", isUse = 0)
        )
        assertTrue(onlyMachine.known)
        assertEquals("空闲", onlyMachine.statusLabel)
    }

    private fun format(ms: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
            .apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai") }
            .format(java.util.Date(ms))

    @Test
    fun `countdown ticks down and floors at zero`() {        assertEquals(600, BoundWasherState.countdown(600, 1_000L, 1_000L))
        assertEquals(595, BoundWasherState.countdown(600, 1_000L, 1_000L + 5_000L))
        assertEquals(0, BoundWasherState.countdown(600, 1_000L, 1_000L + 999_000L))
        assertEquals(0, BoundWasherState.countdown(0, 1_000L, 2_000L))
    }

    @Test
    fun `formatClock`() {
        assertEquals("0:00", BoundWasherState.formatClock(0))
        assertEquals("1:05", BoundWasherState.formatClock(65))
        assertEquals("30:00", BoundWasherState.formatClock(1800))
        assertEquals("1:02:05", BoundWasherState.formatClock(3725))
        assertEquals("0:00", BoundWasherState.formatClock(-3))
    }
}

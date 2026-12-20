package io.github.ranxian.muguang.data

import io.github.ranxian.muguang.model.DeviceInfo
import io.github.ranxian.muguang.model.LaundryDevice
import io.github.ranxian.muguang.model.OrderLastBean
import io.github.ranxian.muguang.model.WasherStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 双机绑定的三块新逻辑：
 * - [BoundWasherStore]：1.0 单台 JSON 的迁移与列表序列化
 * - [BoundOrderTracker]：每台设备一份的订单起点观测（重点验「两台互不串台」）
 * - [BoundWasherState.cardSubline]：首页卡片每行小字的分档
 */
class BoundWasherMultiTest {

    // ── BoundWasherStore ──

    private fun washer(sn: String, name: String = "洗衣机-3F-02") = DeviceInfo(
        deviceId = 1,
        deviceName = name,
        snCode = sn,
        macAddress = "AA:BB:CC:DD:EE:01",
        withholdMoney = 3.0,
        onlineStatusId = 1,
        bigTypeId = 6,
        bigTypeName = "洗衣机",
    )

    @Test
    fun `legacy single binding migrates into a one-item list`() {
        val legacy = com.google.gson.Gson().toJson(washer("SN-A"))
        val parsed = BoundWasherStore.parse(arrayJson = "", legacySingleJson = legacy)
        assertEquals(listOf("SN-A"), parsed.map { it.snCode })
    }

    @Test
    fun `legacy blank sn or non-washer is dropped instead of resurrected`() {
        val gson = com.google.gson.Gson()
        // 非洗衣机（bigTypeId 缺失、名字不带洗衣机）不应进入绑定列表
        val notWasher = gson.toJson(washer("SN-A").copy(bigTypeId = null, bigTypeName = null, deviceName = "热水器-3F"))
        assertTrue(BoundWasherStore.parse("", notWasher).isEmpty())
        assertTrue(BoundWasherStore.parse("", "").isEmpty())
        assertTrue(BoundWasherStore.parse("not json", "").isEmpty())
    }

    @Test
    fun `array format wins and legacy is ignored when present`() {
        val gson = com.google.gson.Gson()
        val array = gson.toJson(listOf(washer("SN-A"), washer("SN-B", "洗衣机-3F-05")))
        val legacy = gson.toJson(washer("SN-OLD"))
        val parsed = BoundWasherStore.parse(array, legacy)
        assertEquals(listOf("SN-A", "SN-B"), parsed.map { it.snCode })
    }

    @Test
    fun `toJson keeps binding order for round trip`() {
        val list = listOf(washer("SN-B", "洗衣机-3F-05"), washer("SN-A"))
        val back = BoundWasherStore.parse(BoundWasherStore.toJson(list), "")
        assertEquals(listOf("SN-B", "SN-A"), back.map { it.snCode })
    }

    // ── BoundOrderTracker：两台设备各一份，观测状态不共用 ──

    private fun runningOrder(
        key: String,
        placedAtMs: Long,
        modeTimeSec: Int = 1800
    ): OrderLastBean {
        val placed = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai") }
            .format(Date(placedAtMs))
        return OrderLastBean(
            liquidOrderNo = key,
            consumeDate = placed,
            modeTime = modeTimeSec,
            liquidOrderStatus = 0
        )
    }

    @Test
    fun `order switch observed as midpoint between polls`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        // 第一轮：旧单还剩 5 秒就到时长（没到脏单宽限，仍算在跑）
        t.observe(runningOrder("ORD-1", t0 - 1_795_000), t0)
        // 第二轮：45 秒后换成新单——旧单这 45 秒里自然结束，
        // 切换只能发生在两次轮询之间 → 中点，且算「亲眼观测」
        val (start, observed) = t.observe(runningOrder("ORD-2", t0 + 40_000), t0 + 45_000)
        assertTrue(observed)
        assertTrue(start in (t0 + 1) until (t0 + 45_000))
    }

    @Test
    fun `queued order start predicted at previous order end`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        // 上一单：t0 开始，跑 30 分钟
        t.observe(runningOrder("ORD-1", t0, modeTimeSec = 1800), t0)
        // 下一轮看到新单——上一单还剩 29 分钟没洗完，新单在排队
        val (start, observed) = t.observe(runningOrder("ORD-2", t0 + 60_000, modeTimeSec = 1200), t0 + 60_000)
        assertFalse(observed)
        assertEquals(t0 + 1800_000L, start)
    }

    @Test
    fun `two trackers never share observation state`() {
        val trackerA = BoundOrderTracker()
        val trackerB = BoundOrderTracker()
        val t0 = 1_000_000L

        // A 亲眼看到 ORD-A2 的切换（A1 只剩几秒，45 秒间隙里自然结束）；
        // B 只看到自己的 ORD-B1 一直在跑
        trackerA.observe(runningOrder("ORD-A1", t0 - 1_795_000), t0)
        val (startA, observedA) = trackerA.observe(runningOrder("ORD-A2", t0 + 30_000), t0 + 45_000)
        val (startB, observedB) = trackerB.observe(runningOrder("ORD-B1", t0 - 30_000), t0 + 45_000)

        assertTrue(observedA)
        // B 第一次看到自己的单，没有切换可看 → 交给 consumeDate 估算（不谎称观测）
        assertFalse(observedB)
        assertEquals(0L, startB)
        assertTrue(startA > 0L)
    }

    @Test
    fun `reset forgets previous order`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        t.observe(runningOrder("ORD-1", t0 - 60_000), t0)
        t.reset()
        // reset 后同一单再出现：没有历史可续，只能按新观测走
        val (start, observed) = t.observe(runningOrder("ORD-1", t0 - 120_000), t0 + 45_000)
        assertFalse(observed)
        assertEquals(0L, start)
    }

    @Test
    fun `failed poll keeps last known start`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        // 上一单只剩 5 秒：新单在 45 秒的间隙里出现时它早已自然结束 → 这是亲眼看到的切换
        t.observe(runningOrder("ORD-1", t0 - 1_795_000), t0)
        val (midStart, midObserved) = t.observe(runningOrder("ORD-2", t0 + 30_000), t0 + 45_000)
        assertTrue(midObserved)
        // 下一轮查询失败（null）：不清观测，恢复后还能续上 ORD-2
        val (kept, keptObserved) = t.observe(null, t0 + 90_000)
        assertEquals(midStart, kept)
        assertTrue(keptObserved)
    }

    @Test
    fun `failed poll keeps a queue prediction as a prediction`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        t.observe(runningOrder("ORD-1", t0, modeTimeSec = 1800), t0)
        val predicted = t.observeStage(runningOrder("ORD-2", t0 + 60_000, modeTimeSec = 1200), t0 + 60_000)
        assertFalse(predicted.observed)
        // 查询失败一轮再恢复：启动时刻还在，但仍是预测值（不能因为「还是同一单」就说亲眼观测）
        val (kept, keptObserved) = t.observe(null, t0 + 120_000)
        assertEquals(predicted.startMs, kept)
        assertFalse(keptObserved)
    }

    // ── 机器阶段观测：楼层清单翻到「洗涤中」= 真正开洗；等待启动的那几眼要记下来 ──

    private fun machine(workStatus: String, isUse: Int = 1) = LaundryDevice(
        deviceId = 7,
        deviceName = "洗衣--7栋-1层-102",
        childTypeId = 1,
        smallTypeId = 2,
        macAddress = "AA:BB:CC:DD:EE:01",
        isUse = isUse,
        workStatusName = workStatus
    )

    @Test
    fun `stage flip to washing pins the real start between two polls`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        // 第一轮：单已经下了 30 秒，机器还在等人按启动键
        val waiting = t.observeStage(runningOrder("ORD-1", t0 - 30_000), t0, machine("使用中"))
        assertFalse(waiting.byStage)
        assertEquals(0L, waiting.startMs)
        assertEquals(t0, waiting.notWashingSinceMs)
        // 40 秒后机器开洗：启动就在这两轮之间
        val washing = t.observeStage(runningOrder("ORD-1", t0 - 30_000), t0 + 40_000, machine("洗涤中"))
        assertTrue(washing.byStage)
        assertTrue(washing.observed)
        assertEquals(t0 + 20_000L, washing.startMs)
    }

    @Test
    fun `machine finishing clears the pinned start`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        t.observeStage(runningOrder("ORD-1", t0), t0, machine("空闲", isUse = 0))
        val washing = t.observeStage(runningOrder("ORD-1", t0), t0 + 40_000, machine("洗涤中"))
        assertTrue(washing.byStage)
        // 洗完：下一轮没有单了 → 开洗观测作废，不能留给下一单用
        val done = t.observeStage(null, t0 + 1_800_000, machine("空闲", isUse = 0))
        assertFalse(done.byStage)
        assertEquals(0L, done.startMs)
    }

    @Test
    fun `not-washing sighting only counts for the order it belonged to`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        t.observeStage(runningOrder("ORD-1", t0), t0, machine("使用中"))
        val next = t.observeStage(runningOrder("ORD-2", t0 + 3_600_000), t0 + 3_600_000, machine("洗涤中"))
        assertEquals(0L, next.notWashingSinceMs)
    }

    @Test
    fun `queued prediction stays a prediction on later polls`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        t.observe(runningOrder("ORD-1", t0, modeTimeSec = 1800), t0)
        val first = t.observeStage(runningOrder("ORD-2", t0 + 60_000, modeTimeSec = 1200), t0 + 60_000)
        assertFalse(first.observed)
        assertEquals(t0 + 1_800_000L, first.queuedUntilMs)
        // 再看一眼还是同一单：预测值不能升级成「亲眼观测」
        val later = t.observeStage(runningOrder("ORD-2", t0 + 60_000, modeTimeSec = 1200), t0 + 105_000)
        assertFalse(later.observed)
        assertEquals(t0 + 1_800_000L, later.startMs)
        assertEquals(t0 + 1_800_000L, later.queuedUntilMs)
        // 前一单的时长过完：不再算排队
        val running = t.observeStage(runningOrder("ORD-2", t0 + 60_000, modeTimeSec = 1200), t0 + 1_900_000)
        assertEquals(0L, running.queuedUntilMs)
    }

    @Test
    fun `ordinary order switch never reports a queue`() {
        val t = BoundOrderTracker()
        val t0 = 1_000_000L
        t.observe(runningOrder("ORD-1", t0 - 1_795_000), t0)
        val r = t.observeStage(runningOrder("ORD-2", t0 + 40_000), t0 + 45_000)
        assertEquals(0L, r.queuedUntilMs)
    }

    // ── cardSubline：首页「我的洗衣机」卡片每行的小字 ──

    private fun view(
        known: Boolean = true,
        isActive: Boolean = true,
        isOwner: Boolean = true,
        remainingSec: Int = 0,
        estimated: Boolean = false,
        placedAtMs: Long = 0L,
        stage: String = "脱水",
        stageName: String = "",
        modeName: String = "",
        elapsedSec: Int = 0,
        isFault: Boolean = false,
        isWaitingStart: Boolean = false,
        isFinishing: Boolean = false,
        isQueued: Boolean = false
    ) = BoundWasherView(
        statusLabel = if (!known) "状态未知" else if (isActive) (if (isOwner) "使用中" else "他人使用中") else "空闲",
        stageText = stage,
        remainingSec = remainingSec,
        isActive = isActive,
        isOwner = isOwner,
        known = known,
        remainingIsEstimate = estimated,
        orderPlacedAtMs = placedAtMs,
        stageName = stageName,
        modeName = modeName,
        elapsedSec = elapsedSec,
        isFault = isFault,
        isWaitingStart = isWaitingStart,
        isFinishing = isFinishing,
        isQueued = isQueued
    )

    /** parse 与 format 都走默认时区，这里同样用默认时区造数，机器时区无关 */
    private val placedAt: Long = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        .parse("2026-10-25 14:32:00")!!.time

    @Test
    fun `failed fetch says unknown not idle`() {
        assertEquals("未能获取设备状态", BoundWasherState.cardSubline(view(known = false), 0L, 0L))
    }

    @Test
    fun `fault machine is called out even though order apis say idle`() {
        assertEquals("设备故障 · 暂不可用", BoundWasherState.cardSubline(view(isFault = true), 0L, 0L))
    }

    @Test
    fun `idle machine shows idle`() {
        assertEquals("空闲", BoundWasherState.cardSubline(view(isActive = false), 0L, 0L))
    }

    @Test
    fun `exact remaining ticks down between refreshes`() {
        val v = view(remainingSec = 605)
        assertEquals("剩余 10:05", BoundWasherState.cardSubline(v, updatedAtMs = 1_000L, nowMs = 1_000L))
        // 10 秒过去：本地倒数续走，不用等服务端
        assertEquals("剩余 09:55", BoundWasherState.cardSubline(v, updatedAtMs = 1_000L, nowMs = 11_000L))
    }

    @Test
    fun `others order shows elapsed time instead of estimated countdown`() {
        // 用户：「要么精准预测时间，要么显示对方已使用时间」——别人的单只有按下单时间
        // 推出来的估算时（排队单能差十几分钟），不给倒计时，给「已用」
        val v = view(
            isOwner = false, remainingSec = 800, estimated = true,
            placedAtMs = placedAt, stageName = "脱水", elapsedSec = 1063
        )
        assertEquals("脱水 · 已用 17:43", BoundWasherState.cardSubline(v, placedAt + 60_000, placedAt + 60_000))
        // 10 秒过去：「已用」跟着走
        assertEquals("脱水 · 已用 17:53", BoundWasherState.cardSubline(v, placedAt + 60_000, placedAt + 70_000))
    }

    @Test
    fun `others order without elapsed falls back to placed-at`() {
        // 连下单多久都算不出（两个订单源都没给时长）：只报「几点下单」这个事实
        val v = view(isOwner = false, remainingSec = 800, estimated = true, placedAtMs = placedAt)
        assertEquals(
            SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(placedAt)) + " 下单",
            BoundWasherState.cardSubline(v, 1_000L, placedAt + 60_000)
        )
    }

    @Test
    fun `others order with machine-observed start gets a real countdown`() {
        // 轮询亲眼看到机器开洗：剩余按机器进度算，这才是「精准预测时间」
        val v = view(
            isOwner = false, remainingSec = 766, estimated = false,
            placedAtMs = placedAt, stageName = "漂洗中", elapsedSec = 1634
        )
        assertEquals("漂洗中 · 已用 27:14 · 剩余 12:46", BoundWasherState.cardSubline(v, 1_000L, 1_000L))
    }

    @Test
    fun `own estimated remaining is shown with 约`() {
        val v = view(remainingSec = 725, estimated = true)
        assertEquals("约剩 12:05", BoundWasherState.cardSubline(v, 1_000L, 1_000L))
    }

    @Test
    fun `stage beats mode name as the head`() {
        val both = view(remainingSec = 605, stageName = "漂洗中", modeName = "标准洗")
        assertEquals("漂洗中 · 剩余 10:05", BoundWasherState.cardSubline(both, 1_000L, 1_000L))
        val modeOnly = view(remainingSec = 605, modeName = "标准洗")
        assertEquals("标准洗 · 剩余 10:05", BoundWasherState.cardSubline(modeOnly, 1_000L, 1_000L))
    }

    @Test
    fun `waiting for start has no countdown`() {
        // 刚下单、机器还没动：倒计时没开始，只报已经等了多久
        val v = view(isWaitingStart = true, remainingSec = 0, elapsedSec = 120, stage = "")
        assertEquals("等待启动 · 已下单 02:10", BoundWasherState.cardSubline(v, 1_000L, 11_000L))
    }

    @Test
    fun `finishing machine says it is about to be free`() {
        // 实测：下单后 44.8 分钟机器还在「脱水中」，订单接口已经回空闲
        val v = view(isFinishing = true, remainingSec = 0, stageName = "脱水中", stage = "")
        assertEquals("脱水中 · 即将结束", BoundWasherState.cardSubline(v, 0L, 0L))
    }

    @Test
    fun `queued order does not pretend the machine is washing it`() {
        val v = view(isQueued = true, remainingSec = 3000, stageName = "洗涤中", modeName = "标准洗", stage = "")
        assertEquals("洗涤中 · 本单排队中", BoundWasherState.cardSubline(v, 0L, 0L))
    }

    @Test
    fun `no remaining falls back to stage text`() {
        assertEquals("脱水", BoundWasherState.cardSubline(view(remainingSec = 0), 0L, 0L))
        assertEquals("运行中", BoundWasherState.cardSubline(view(remainingSec = 0, stage = ""), 0L, 0L))
    }

    @Test
    fun `others order with exact server time still shows countdown`() {
        // 状态层说这个数是精确的（机器观测到的开洗时刻）：那就正常显示
        val v = view(isOwner = false, remainingSec = 300, estimated = false, placedAtMs = 1L)
        assertEquals("剩余 05:00", BoundWasherState.cardSubline(v, 1_000L, 1_000L))
    }

    @Test
    fun `paddedClock progress and end-time helpers`() {
        assertEquals("00:05", BoundWasherState.paddedClock(5))
        assertEquals("12:05", BoundWasherState.paddedClock(725))
        assertEquals("1:02:05", BoundWasherState.paddedClock(3725))
        // 进度 = 已用 / 总时长；排队恒为 0，收尾恒为 1
        val v = view(remainingSec = 300, elapsedSec = 900).copy(totalSec = 1800)
        assertEquals(0.5f, BoundWasherState.progress(v, 1_000L, 1_000L), 0.001f)
        assertEquals(0.55f, BoundWasherState.progress(v, 1_000L, 91_000L), 0.001f)
        assertEquals(0f, BoundWasherState.progress(v.copy(isQueued = true), 1_000L, 1_000L), 0f)
        assertEquals(1f, BoundWasherState.progress(v.copy(isFinishing = true), 1_000L, 1_000L), 0f)
        // 预计结束时刻 = 服务器现在 + 剩余；别人的估算倒计时不给结束时刻
        assertEquals(
            SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(placedAt + 300_000L)),
            BoundWasherState.endHourMinute(v, 1_000L, 1_000L, placedAt)
        )
        assertEquals(
            "",
            BoundWasherState.endHourMinute(
                view(isOwner = false, remainingSec = 300, estimated = true), 1_000L, 1_000L, placedAt
            )
        )
    }

    // washer status 冒烟：保证测试里用的 WasherStatus 语义没漂移
    @Test
    fun `washer status fixture still active`() {
        val status = WasherStatus(isOwner = true, modeTime = 1800, time = 605)
        assertTrue(status.looksActive)
    }
}

package io.github.ranxian.muguang.data

import io.github.ranxian.muguang.model.LaundryDevice
import io.github.ranxian.muguang.model.OrderLastBean
import io.github.ranxian.muguang.model.WasherStatus
import io.github.ranxian.muguang.model.parseRemainingHint
import kotlin.math.max

/**
 * 已绑定洗衣机在界面上的投影。
 *
 * 与「正在使用的洗衣机」（[io.github.ranxian.muguang.model.WasherSession]）不同：
 * 绑定只是记住一台设备，**不要求是本机下的单**——别人正在洗也应当能看到
 * 状态与剩余时间。
 *
 * ## 为什么是三个数据源
 *
 * - `order/tcpDevice/washer/status` 是**本机视角**：有的学校对别人的订单直接回
 *   `errorCode 0`（= 空闲），绑定卡片因此把「别人正在洗」显示成「空闲」。
 *   本校实测对他人订单会回 `307 + expireTimes`，但那个数等于
 *   「下单时间 + 模式时长 − 现在」——**不是机器的真实进度**。
 * - `order/query/lastOrder/byMac` 是**设备视角**：只认 mac，谁的单都回，有下单时间
 *   和模式总时长，没有剩余秒。
 * - `device/reservation/wash/device/List` 是**机器视角**：机器自己在哪个阶段
 *   （洗涤中 / 漂洗中 / 脱水中）、是不是故障、排了几个人。故障机器在上两个接口里
 *   长得和「空闲」一模一样。
 *
 * 所以先用机器视角定「机器到底忙不忙、洗到哪」，再用本机视角的剩余秒或
 * `modeTime − 已用时长` 算倒计时。
 */
data class BoundWasherView(
    /** 空闲 / 使用中 / 他人使用中 / 收尾中 / 故障 / 状态未知 */
    val statusLabel: String,
    val stageText: String,
    /** 剩余秒数；0 表示未知或未在使用 */
    val remainingSec: Int,
    val isActive: Boolean,
    val isOwner: Boolean,
    /** 是否真的拿到了服务端状态（false 时其余字段都是占位） */
    val known: Boolean,
    /**
     * 剩余时间是不是「估」出来的。
     *
     * 服务端的剩余秒按**下单时间**起算，排队 / 等人按启动的单会偏小十几分钟。
     * 估算值界面标「约」，并且和「已用」并排给出，不单独冒充精确值。
     */
    val remainingIsEstimate: Boolean = false,
    /** 对方下单时刻（服务器时间 ms）。0 = 未知。 */
    val orderPlacedAtMs: Long = 0L,
    /**
     * 正在用的模式名（标准洗 / 快洗 /…）。
     * 来源：`washer/status.modelName`（服务端对 307+他人订单也可能下发）→
     * `lastOrder.typeName`。空 = 两个源都没给。
     */
    val modeName: String = "",
    // ── 机器视角（楼层设备清单）与「已用多久」 ──
    /** 机器真实阶段：洗涤中 / 漂洗中 / 脱水中。空 = 没拿到，或还没开洗 */
    val stageName: String = "",
    /** 这一单已经用了多久（秒）。0 = 未知 */
    val elapsedSec: Int = 0,
    /** 这一单的模式总时长（秒）。0 = 未知 */
    val totalSec: Int = 0,
    /** 机器故障 / 离线：不能启动，也绝不能显示成「空闲」 */
    val isFault: Boolean = false,
    /** 有单但机器还没开洗（刚下单，等人放衣服按启动键）——倒计时还没真正开始 */
    val isWaitingStart: Boolean = false,
    /** 订单已结束、机器还在转（脱水 / 烘干没收尾）：马上就空 */
    val isFinishing: Boolean = false,
    /** 排队 / 预约人数 */
    val queueCount: Int = 0,
    /** 剩余时间来自亲眼看到的机器开洗时刻（误差 ≤ 一个轮询间隔） */
    val remainingIsObserved: Boolean = false,
    /** 这一单在排队：前一单还没洗完，机器此刻洗的不是这一单（「已用」对它没有意义） */
    val isQueued: Boolean = false,
    /** 排队时前一单的推算结束时刻（服务器时间 ms）；0 = 没在排队 */
    val queuedUntilMs: Long = 0L,
    /** [elapsedSec] 的起点是亲眼看到的机器开洗（或自己按下的开始），不是下单时间 */
    val elapsedIsObserved: Boolean = false
) {
    /**
     * 要不要给这一单显示倒计时。用户要的是「要么精准预测时间，要么显示对方已使用时间」：
     * 自己的单估算值也显示（标「约」）；**别人的单只在拿到精确值时才显示倒计时**——
     * 按下单时间推的数在排队单上能差十几分钟（用户实测：机器剩 41 分钟，卡片说 28），
     * 这时只给「已用」。
     */
    val showsCountdown: Boolean
        get() = remainingSec > 0 && (!remainingIsEstimate || isOwner)

    /** 倒计时前面的字：精确值「剩余」、估算值「约剩」 */
    val countdownLabel: String
        get() = if (remainingIsEstimate) "约剩" else "剩余"
}

/** 剩余秒 + 这个数是怎么来的 */
private data class Remaining(val sec: Int, val estimated: Boolean, val observed: Boolean = false)

object BoundWasherState {

    /**
     * @param status 本机视角状态（`washer/status`；null = 网络/解析失败）
     * @param lastOrder 设备视角最近一单（`lastOrder/byMac`；null = 没有单或查询失败）
     * @param myAccountId 当前登录的 `accountId`，用来判断那单是不是自己的；null = 归因未知
     * @param startedAtOverrideMs 轮询亲眼看到这一单开始跑的时刻（服务器时钟）；null = 没看到
     * @param startIsObserved [startedAtOverrideMs] 是观测值（true）还是预测值（false）。
     *   预测值是「上一单还没洗完，这单在排队」推出来的上水时刻，仍要标「约」。
     * @param startByStage [startedAtOverrideMs] 来自机器阶段切换（机器真的开始洗了），
     *   比服务端按下单时间算的剩余秒更贴真实进度，优先采用
     * @param deviceStage 机器视角（楼层设备清单）；null = 没查到
     * @param notWashingSinceMs 这一单挂着时最近一次看到「机器还没开洗」的时刻（服务器时钟）：
     *   真正开洗不早于它，「已用」的起点不能比它还早。0 = 没看到过
     * @param queuedUntilMs 这一单在排队时前一单的推算结束时刻；0 = 没在排队
     * @param nowMs 当前时刻，**必须用服务器时钟**（见 `NetworkModule.serverNowMs()`）
     */
    @Suppress("LongParameterList") // 三个数据源的原始事实各占几个参数，拆开反而要对齐多个对象
    fun from(
        status: WasherStatus?,
        lastOrder: OrderLastBean? = null,
        sessionStartedAtMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
        failed: Boolean = false,
        myAccountId: String? = null,
        startedAtOverrideMs: Long? = null,
        startIsObserved: Boolean = false,
        startByStage: Boolean = false,
        deviceStage: LaundryDevice? = null,
        notWashingSinceMs: Long = 0L,
        queuedUntilMs: Long = 0L
    ): BoundWasherView {
        if (failed || (status == null && lastOrder == null && deviceStage == null)) {
            return BoundWasherView(
                statusLabel = "状态未知",
                stageText = "未能获取设备状态",
                remainingSec = 0,
                isActive = false,
                isOwner = true,
                known = false
            )
        }

        val statusActive = status?.looksActive == true
        // 机器视角：清单说空闲，lastOrder 上那单即使还挂着「运行中」也不算在用
        // （实测故障单：liquidOrderStatus 一直是 0，机器坏了一下午，卡片显示「他人使用中」）
        val machineBusy = deviceStage?.isBusy == true
        val machineIdle = deviceStage != null && !machineBusy
        val fault = deviceStage?.isFault == true
        val orderActive = lastOrder?.isRunning(nowMs, startedAtOverrideMs) == true && !machineIdle
        // 这一单在排队：前一单还没洗完，机器此刻洗的不是它——给它算「已用」没有意义
        val queued = orderActive && queuedUntilMs > nowMs
        // 订单没了、机器还在转（实测：下单后 44 分钟还在「脱水中」，状态接口已经回空闲）。
        // 必须至少问过一个订单接口才能这么说——两个都没问（只拿到机器清单）时，
        // 机器在洗就是有人在洗，不能说成收尾
        val finishing = machineBusy && !fault && !statusActive && !orderActive &&
            (status != null || lastOrder != null)
        // 只拿到了机器清单：机器忙就是在用（谁的单不知道），既不能说空闲，也不是收尾
        val machineOnly = machineBusy && !fault && !finishing && status == null && lastOrder == null
        val active = fault || statusActive || orderActive || finishing || machineOnly

        val owner = when {
            !active -> true
            // 本机视角接口自己会带 isOwner，优先信它
            statusActive && status != null -> status.isOwner
            // 收尾 / 只知道机器忙：没有归属信息，中性显示
            !orderActive -> true
            else -> {
                val orderAccount = lastOrder?.accountId?.takeIf { it.isNotBlank() }
                val mine = myAccountId?.takeIf { it.isNotBlank() }
                // 归因不明时不说「他人」——宁可中性显示「使用中」
                if (orderAccount != null && mine != null) orderAccount == mine else true
            }
        }

        val label = when {
            fault -> "故障"
            finishing -> "收尾中"
            !active -> "空闲"
            !owner -> "他人使用中"
            else -> "使用中"
        }

        // 正在用的模式名：本机视角的 modelName 优先，设备视角的 typeName 兜底
        val modeName = if (!active) "" else
            status?.modelName?.takeIf { it.isNotBlank() }
                ?: lastOrder?.typeName?.takeIf { it.isNotBlank() }
                ?: ""

        val stageName = deviceStage?.takeIf { it.isWashing }?.stageText.orEmpty()
        // 机器有单但还没开洗：有订单数据时顺带算「已下单多久」，只有清单时只报「等待启动」
        val waitingStart = deviceStage?.isWaitingStart == true && stageName.isEmpty() &&
            (statusActive || orderActive || machineOnly)

        val remaining = if (!active) Remaining(0, false) else remainingDetail(
            status = status,
            lastOrder = lastOrder,
            statusActive = statusActive,
            orderActive = orderActive,
            mine = owner,
            sessionStartedAtMs = sessionStartedAtMs,
            startedAtOverrideMs = startedAtOverrideMs,
            startIsObserved = startIsObserved,
            startByStage = startByStage,
            waitingStart = waitingStart,
            finishing = finishing,
            fault = fault,
            nowMs = nowMs
        )

        // 服务端的 stageText 兜底是「设备运行中」——那是对「真在跑」的兜底；
        // 空闲设备显示这句会误导，这里换成中性文案。
        // 模式名已在 modeName 单独展示时，typeName 兜底的阶段文案会重复（「快洗 · 快洗」）
        val stage = when {
            fault -> "设备故障，暂不可用"
            finishing -> "订单已结束，机器正在收尾"
            !active -> "等待使用"
            statusActive && status != null ->
                status.stageText.takeIf { it.isNotBlank() && it != modeName } ?: "设备运行中"
            orderActive && lastOrder != null ->
                lastOrder.stageText.takeIf { it.isNotBlank() && it != modeName } ?: "设备运行中"
            // 只拿到了机器清单：阶段就是它的全部说法
            else -> stageName.ifBlank { "设备运行中" }
        }

        // 「已用多久」的起点，从准到粗：
        // ① 亲眼看到机器开洗 → 那一刻（真实使用时长）；
        // ② 下单时间，但机器在下单之后还被看到「没在洗」→ 不早于那一眼（把等待启动摘出去）；
        // ③ 只有下单时间 → 从下单起算（排队 / 等启动的单会偏大，面板里注明口径）。
        // 排队单没有「已用」；自己的单、设备视角没给下单时间时从本机按下开始那一刻起算
        // （调用方此时要给本机时钟）。
        val orderAtMs = lastOrder?.startAtMs ?: 0L
        val stageStartMs = startedAtOverrideMs
            ?.takeIf { startByStage && it > 0L && (orderAtMs <= 0L || it >= orderAtMs - 5_000L) }
        val usageStartMs = when {
            queued -> 0L
            stageStartMs != null -> stageStartMs
            orderAtMs > 0L -> max(orderAtMs, notWashingSinceMs)
            else -> sessionStartedAtMs ?: 0L
        }
        val totalSec = listOfNotNull(status?.modeTime, lastOrder?.modeTime).firstOrNull { it > 0 } ?: 0
        val elapsedSec = if (active && !fault && !finishing && usageStartMs > 0L) {
            ((nowMs - usageStartMs) / 1000L).toInt().coerceAtLeast(0)
        } else 0

        return BoundWasherView(
            statusLabel = label,
            stageText = stage,
            remainingSec = remaining.sec,
            isActive = active,
            isOwner = owner,
            known = true,
            remainingIsEstimate = remaining.estimated,
            orderPlacedAtMs = if (active) orderAtMs else 0L,
            modeName = modeName,
            stageName = stageName,
            elapsedSec = elapsedSec,
            totalSec = totalSec,
            isFault = fault,
            isWaitingStart = waitingStart,
            isFinishing = finishing,
            queueCount = deviceStage?.rankCount ?: 0,
            remainingIsObserved = remaining.observed,
            isQueued = queued,
            queuedUntilMs = if (queued) queuedUntilMs else 0L,
            elapsedIsObserved = !queued && usageStartMs > 0L &&
                (stageStartMs != null || (orderAtMs <= 0L && sessionStartedAtMs != null))
        )
    }

    /**
     * 剩余秒数，按可信度排序：
     *
     * 0. 机器还没开洗（等待启动）→ 不给倒计时：这一单还没真正开始计时。
     * 1. 亲眼看到机器开洗：`modeTime − (now − 观测时刻)`，误差最多一个轮询间隔，
     *    最贴机器面板上的数。**别人的单只有这一级算精确**。
     * 2. 本机视角的 `time`（= `expireTimes`）——服务端值；实测它等于
     *    「下单时间 + 模式时长 − 现在」，和下面按下单时间推算是同一个数：
     *    自己的单它就是订单的权威倒计时，别人的单仍按估算处理。
     * 3. 服务端文案里明写「剩余 X 分钟」（`liquidOrderStatusDisplay`）：同样按归属定精确 / 估算。
     * 4. 订单号切换的观测 / 排队预测（比下单时间可靠，但不是机器说的）。
     * 5. 别人在用的兜底估算：`modeTime − (now − consumeDate)`——排队单能偏小十几分钟。
     * 6. 自己的单但服务端还没回剩余秒：`modeTime − 本机已用时长`。
     */
    @Suppress("LongParameterList") // 与 [from] 的三路原始事实一一对应
    private fun remainingDetail(
        status: WasherStatus?,
        lastOrder: OrderLastBean?,
        statusActive: Boolean,
        orderActive: Boolean,
        mine: Boolean,
        sessionStartedAtMs: Long?,
        startedAtOverrideMs: Long?,
        startIsObserved: Boolean,
        startByStage: Boolean,
        waitingStart: Boolean,
        finishing: Boolean,
        fault: Boolean,
        nowMs: Long
    ): Remaining {
        if (fault || finishing || waitingStart) return Remaining(0, false)

        // 1. 机器真的开始洗了（阶段切换那一刻）
        if (startByStage && startedAtOverrideMs != null && startedAtOverrideMs > 0L) {
            val total = listOfNotNull(status?.modeTime, lastOrder?.modeTime).firstOrNull { it > 0 } ?: 0
            val seen = (total - (nowMs - startedAtOverrideMs) / 1000L).toInt()
            if (total > 0 && seen > 0) return Remaining(seen, estimated = false, observed = true)
        }

        // 2. 服务端剩余秒。个别校区会把「已用」塞进 time，超过总时长的值不可信，夹一下
        if (status != null && status.time > 0) {
            val capped = if (status.modeTime > 0) status.time.coerceAtMost(status.modeTime) else status.time
            return Remaining(capped.coerceAtLeast(0), estimated = !mine)
        }

        // 3. 服务端文案里带剩余时间
        parseRemainingHint(status?.liquidOrderStatusDisplay).takeIf { it > 0 }
            ?.let { return Remaining(it, estimated = !mine) }
        parseRemainingHint(lastOrder?.liquidOrderStatusDisplay).takeIf { it > 0 }
            ?.let { return Remaining(it, estimated = !mine) }

        // 4. 看到了这一单的开始（观测或排队预测）——比下单时间可靠得多
        if (orderActive && lastOrder != null && startedAtOverrideMs != null && startedAtOverrideMs > 0L) {
            val seen = lastOrder.estimateRemainingSec(nowMs, startedAtOverrideMs)
            if (seen > 0) return Remaining(seen, !mine || !startIsObserved)
        }

        // 5. 按下单时间估算（唯一的大误差来源）
        if (orderActive && lastOrder != null) {
            val estimated = lastOrder.estimateRemainingSec(nowMs)
            if (estimated > 0) return Remaining(estimated, true)
        }

        // 6. 自己的单：本机按下开始的时刻
        if (statusActive && status != null && status.modeTime > 0 && status.isOwner &&
            sessionStartedAtMs != null && sessionStartedAtMs > 0L
        ) {
            val elapsed = ((nowMs - sessionStartedAtMs) / 1000L).toInt().coerceAtLeast(0)
            return Remaining((status.modeTime - elapsed).coerceAtLeast(0), false)
        }
        return Remaining(0, false)
    }

    /** 剩余秒数（不含「是否估算」标记，测试与旧调用用） */
    fun remainingSeconds(
        status: WasherStatus?,
        lastOrder: OrderLastBean?,
        statusActive: Boolean,
        orderActive: Boolean,
        sessionStartedAtMs: Long?,
        nowMs: Long,
        startedAtOverrideMs: Long? = null
    ): Int = remainingDetail(
        status = status,
        lastOrder = lastOrder,
        statusActive = statusActive,
        orderActive = orderActive,
        // 旧调用没有归属信息：按「没说不是自己的」处理，和旧版行为一致
        mine = status?.isOwner != false,
        sessionStartedAtMs = sessionStartedAtMs,
        startedAtOverrideMs = startedAtOverrideMs,
        startIsObserved = false,
        startByStage = false,
        waitingStart = false,
        finishing = false,
        fault = false,
        nowMs = nowMs
    ).let { it.sec }

    /** 兼容旧调用：只有本机视角状态时的剩余秒数 */
    fun remainingSeconds(status: WasherStatus, sessionStartedAtMs: Long?, nowMs: Long): Int {
        if (status.time > 0) return status.time
        if (status.modeTime > 0 && status.isOwner &&
            sessionStartedAtMs != null && sessionStartedAtMs > 0L
        ) {
            val elapsed = ((nowMs - sessionStartedAtMs) / 1000L).toInt().coerceAtLeast(0)
            return (status.modeTime - elapsed).coerceAtLeast(0)
        }
        return 0
    }

    /**
     * 两次刷新之间的本地倒数：刷新后 [baseSec] 秒，过 [updatedAtMs] 后每秒减一。
     * 刷新失败/未启用倒数（base 或时间戳非正）时原样返回。
     */
    fun countdown(baseSec: Int, updatedAtMs: Long, nowMs: Long): Int {
        if (baseSec <= 0 || updatedAtMs <= 0L) return baseSec.coerceAtLeast(0)
        val elapsed = ((nowMs - updatedAtMs) / 1000L).toInt().coerceAtLeast(0)
        return (baseSec - elapsed).coerceAtLeast(0)
    }

    /** 刷新后走了多少秒（[elapsedSec] 是刷新那一刻的值） */
    fun elapsedSince(elapsedSec: Int, updatedAtMs: Long, nowMs: Long): Int {
        if (elapsedSec <= 0) return 0
        val tick = if (updatedAtMs <= 0L) 0 else ((nowMs - updatedAtMs) / 1000L).toInt().coerceAtLeast(0)
        return elapsedSec + tick
    }

    /**
     * 这一单的进度（0..1）：已用 / 总时长。总时长未知或机器还没开洗时返回 0。
     * 收尾阶段（订单已结束、机器还在转）给 1——条走满，配合「即将结束」的文案。
     */
    fun progress(view: BoundWasherView, updatedAtMs: Long, nowMs: Long): Float {
        if (!view.isActive) return 0f
        if (view.isFinishing) return 1f
        if (view.totalSec <= 0 || view.isWaitingStart || view.isQueued) return 0f
        return (elapsedSince(view.elapsedSec, updatedAtMs, nowMs).toFloat() / view.totalSec).coerceIn(0f, 1f)
    }

    /** `12:05`；超过 1 小时显示 `1:02:05` */
    fun formatClock(sec: Int): String {
        val total = sec.coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%d:%02d".format(m, s)
        }
    }

    /**
     * 首页「我的洗衣机」卡片里每台设备下面那行小字（纯函数，单测覆盖）。
     *
     * 展示优先级——只说服务端能给的事实：
     * 1. 拉取失败 → 「未能获取设备状态」，不能落「空闲」骗人说机器能用
     * 2. 机器故障 → 「设备故障 · 暂不可用」（两个订单接口都把它当空闲）
     * 3. 空闲 → 「空闲」
     * 4. 收尾 → 「脱水中 · 即将结束」
     * 5. 等待启动 → 「等待启动 · 已下单 mm:ss」（机器还没开洗，倒计时没开始）
     * 6. 排队 → 「洗涤中 · 本单排队中」（机器洗的是前一单，这单没有「已用」）
     * 7. 在洗 → 「阶段或模式 · 已用 mm:ss · 剩余 mm:ss」：
     *    阶段优先于模式名（漂洗中比标准洗更能说明还剩多久）；「已用」是用户点名要的数；
     *    倒计时只在 [BoundWasherView.showsCountdown] 时给——精确值写「剩余」，
     *    自己的单的估算值写「约剩」，**别人的单的估算值不给**，只留「已用」
     * 8. 连已用都算不出 → 阶段文案兜底
     */
    fun cardSubline(view: BoundWasherView, updatedAtMs: Long, nowMs: Long): String {
        if (!view.known) return "未能获取设备状态"
        if (view.isFault) return "设备故障 · 暂不可用"
        if (!view.isActive) return "空闲"
        if (view.isFinishing) {
            return listOf(view.stageName.ifBlank { "机器收尾中" }, "即将结束").joinToString(" · ")
        }
        if (view.isWaitingStart) {
            val placed = elapsedSince(view.elapsedSec, updatedAtMs, nowMs)
            return "等待启动" + if (placed > 0) " · 已下单 ${paddedClock(placed)}" else ""
        }
        // 阶段优先，其次模式名：用户最想知道「洗到哪一步 / 对面在用什么洗」
        val head = view.stageName.takeIf { it.isNotBlank() }
            ?: view.modeName.takeIf { it.isNotBlank() }
        if (view.isQueued) {
            // 机器此刻的阶段属于前一单；这一单的模式名配上去会读成「它已经在洗」
            return listOfNotNull(view.stageName.takeIf { it.isNotBlank() }, "本单排队中")
                .joinToString(" · ")
        }
        val parts = mutableListOf<String>()
        head?.let(parts::add)
        var hasTime = false
        if (view.elapsedSec > 0) {
            parts.add("已用 " + paddedClock(elapsedSince(view.elapsedSec, updatedAtMs, nowMs)))
            hasTime = true
        }
        if (view.showsCountdown) {
            parts.add(view.countdownLabel + " " + paddedClock(countdown(view.remainingSec, updatedAtMs, nowMs)))
            hasTime = true
        }
        if (!hasTime) {
            when {
                // 只有下单时间、算不出已用（老数据 / 两个订单源都没给时长）：退回「几点下单」
                !view.isOwner && view.orderPlacedAtMs > 0 ->
                    parts.add(formatHourMinute(view.orderPlacedAtMs) + " 下单")
                // 阶段 / 模式已经写在前面时不再重复一句「设备运行中」
                head == null -> parts.add(view.stageText.ifBlank { "运行中" })
            }
        }
        return parts.joinToString(" · ")
    }

    /**
     * `05:00` / `1:02:05`——卡片 / 面板行内专用：分钟补成两位，行宽稳定，
     * 「剩余 05:00」和「剩余 12:05」在卡片里对得整齐。
     * [formatClock] 不补零且别处共用，这里不改它。
     */
    fun paddedClock(sec: Int): String {
        val total = sec.coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    /** 服务器时间戳 → `21:03`（下单时刻用；服务器时钟已校准，分秒可信） */
    fun formatHourMinute(ms: Long): String =
        if (ms <= 0L) "" else java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
            .format(java.util.Date(ms))

    /**
     * 预计几点结束：`服务器现在 + 剩余秒` → `16:32`。
     * 没有可用的剩余时间（等待启动 / 故障 / 未知）返回空串。
     * @param serverNowMs 服务器时钟的现在（`NetworkModule.serverNowMs()`）
     */
    fun endHourMinute(view: BoundWasherView, updatedAtMs: Long, nowMs: Long, serverNowMs: Long): String {
        if (!view.isActive || view.isFault || view.isWaitingStart) return ""
        if (!view.showsCountdown) return ""
        val remaining = max(countdown(view.remainingSec, updatedAtMs, nowMs), 0)
        return formatHourMinute(serverNowMs + remaining * 1000L)
    }

    /** 「对方 15:52 下单」这类说明用 */
    fun placedLine(view: BoundWasherView): String {
        if (view.orderPlacedAtMs <= 0L) return ""
        val who = if (view.isOwner) "" else "对方 "
        return who + formatHourMinute(view.orderPlacedAtMs) + " 下单"
    }

    /** 「已用」是不是按下单时间起算的近似值：面板里要注明口径（「从下单时刻起算」） */
    fun elapsedIsApproximate(view: BoundWasherView): Boolean =
        view.elapsedSec > 0 && !view.elapsedIsObserved && !view.isOwner
}

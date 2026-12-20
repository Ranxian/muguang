package io.github.ranxian.muguang.data

import io.github.ranxian.muguang.model.LaundryDevice
import io.github.ranxian.muguang.model.OrderLastBean

/**
 * 「绑定洗衣机的订单是什么时候真正开始洗」的观测器，一台设备一个实例。
 *
 * 下单时间 ≠ 上水时间，所以按 `consumeDate` 算会少报十几分钟（用户实测：机器剩 41 分钟，
 * 卡片说 28 分钟）。三条路把它定准，可靠性从高到低：
 * - **机器阶段**：楼层设备清单（[LaundryDevice]）给的是机器自己的状态。上一轮还是
 *   「使用中 / 空闲」、这一轮变成「洗涤中」，中间就是真正开洗的时刻——对别人的单同样有效；
 * - 轮询看到订单号切换 → 启动就在上一轮和这一轮之间，取中点；
 * - 上一单还在跑就出现了新单 → 新单在排队，启动时间 ≈ 上一单的结束时间。
 *
 * 以前这套状态是 [io.github.ranxian.muguang.ui.MainViewModel] 的一组散字段，
 * 只能跟踪一台设备；支持双机绑定后按 snCode 各配一个 tracker，逻辑本身原样搬过来。
 */
class BoundOrderTracker {

    /** 正在盯的那一单的订单号 */
    private var orderKey: String = ""
    /**
     * 已确定的启动时刻（服务器时钟）——订单号切换那条路观测 / 预测出来的。
     * [startedAtObserved] 区分它是亲眼看到的切换还是排队预测：预测值不能因为
     * 「下一轮还是同一单」就升级成观测值。
     */
    private var startedAtMs: Long = 0L
    private var startedAtObserved: Boolean = false
    /** 上一轮轮询看到的订单号与服务器时刻，用来判断「订单号是不是这一轮才换的」 */
    private var lastPollOrderKey: String = ""
    private var lastPollServerMs: Long = 0L
    /** 上一轮正在跑的那单（订单号 / 总时长 / 启动时刻），用来判断新单是不是在排队 */
    private var prevRunningKey: String = ""
    private var prevRunningModeTime: Int = 0
    private var prevRunningStartMs: Long = 0L

    /** 上一轮机器所处的洗涤阶段（洗涤中 / 漂洗中 / 脱水中）；空 = 没在洗 */
    private var prevStage: String = ""
    /** 上一轮有没有拿到阶段信息——没拿到就不能断言「这一轮刚开洗」 */
    private var prevStageKnown: Boolean = false
    /** 亲眼看到机器开洗的时刻（服务器时钟），以及当时挂在机器上的那一单 */
    private var stageStartMs: Long = 0L
    private var stageStartKey: String = ""

    /**
     * 这一单挂着、但机器还没开洗时，最近一次亲眼看到「机器没在洗」的时刻（服务器时钟），
     * 以及当时挂在机器上的那一单。开洗不可能早于它——按下单时间算「已用」会把这个等待
     * 时长也算进去，有这个观测就能把起点往后推。
     */
    private var notWashingSeenMs: Long = 0L
    private var notWashingSeenKey: String = ""

    /**
     * 一轮观测的结论。
     * @param byStage [startMs] 来自机器阶段切换（最贴机器真实进度）；false = 来自订单号切换或排队预测
     * @param notWashingSinceMs 这一单还挂着时最近一次看到「机器没在洗」的时刻；0 = 没看到过
     * @param queuedUntilMs 这一单在排队：前一单按订单时长推算的结束时刻（> now 才算排队）；0 = 没在排队
     */
    data class StageObservation(
        val startMs: Long,
        val observed: Boolean,
        val byStage: Boolean,
        val notWashingSinceMs: Long = 0L,
        val queuedUntilMs: Long = 0L
    )

    /**
     * 喂进这一轮的 `lastOrder/byMac` 响应，返回 (启动时刻毫秒, 是否亲眼观测到)。
     * 第二个值为 false 时那个时刻只是预测，界面仍要标「约」。
     *
     * lastOrder == null 既可能是「没有单」也可能是「这次查询失败」，分不出来，
     * 所以不清状态：真没单的话状态会在下一轮正常收敛，别因为一次抖动把观测到的启动时刻洗掉。
     */
    fun observe(lastOrder: OrderLastBean?, nowMs: Long): Pair<Long, Boolean> {
        val r = observeStage(lastOrder, nowMs, stage = null)
        return r.startMs to r.observed
    }

    /**
     * 同 [observe]，外加这一轮机器的真实阶段（楼层设备清单；没查就传 null）。
     *
     * 阶段从「没在洗」翻到「在洗」且订单号没换过 → 这一单就是在两次轮询之间开洗的，
     * 取中点当启动时刻。这比订单号切换更准：下单后要等人放衣服、按机器上的启动键，
     * 订单号出现的那一刻机器往往还没动。
     */
    fun observeStage(lastOrder: OrderLastBean?, nowMs: Long, stage: LaundryDevice? = null): StageObservation {
        val currentKey = lastOrder?.orderKey.orEmpty()
        val runningNow = lastOrder?.isRunning(nowMs) == true
        val stageNow = stage?.takeIf { it.isWashing }?.stageText.orEmpty()

        // ── 机器阶段：观测这一单真正开洗的时刻 ──
        if (stage != null) {
            val wasWashing = prevStageKnown && prevStage.isNotBlank()
            if (stageNow.isNotBlank()) {
                if (!wasWashing && prevStageKnown && lastPollServerMs > 0L &&
                    nowMs - lastPollServerMs <= 180_000L &&
                    currentKey.isNotEmpty() && currentKey == lastPollOrderKey &&
                    stageStartKey != currentKey
                ) {
                    stageStartMs = (lastPollServerMs + nowMs) / 2
                    stageStartKey = currentKey
                }
            } else if (!runningNow || stage.isWaitingStart || stage.isFault) {
                // 机器明确没在洗（洗完 / 等待启动 / 故障）：上一单的开洗观测作废
                stageStartMs = 0L
                stageStartKey = ""
            }
            // 有单挂着、机器却还没动（等待启动 / 空闲）：记下这一眼，开洗不早于它
            if (stageNow.isBlank() && runningNow && currentKey.isNotEmpty() &&
                !stage.isFault && stageStartKey != currentKey
            ) {
                notWashingSeenMs = nowMs
                notWashingSeenKey = currentKey
            }
            prevStage = stageNow
            prevStageKnown = true
        } else {
            // 这一轮没查到阶段：下一轮看到「洗涤中」不能算亲眼看到开洗
            prevStageKnown = false
        }

        var startMs = 0L
        var observed = false
        if (lastOrder != null && runningNow && currentKey.isNotEmpty()) {
            if (currentKey == orderKey && startedAtMs > 0L) {
                // 之前就盯着这一单，启动时刻已经定下来了（是观测还是预测照旧）
                startMs = startedAtMs
                observed = startedAtObserved
            } else {
                val prevEndMs = if (prevRunningKey.isNotEmpty() && prevRunningKey != currentKey &&
                    prevRunningModeTime > 0 && prevRunningStartMs > 0L
                ) {
                    prevRunningStartMs + prevRunningModeTime * 1000L
                } else {
                    0L
                }
                // 只有上一轮刚看过（3 分钟内）才算「亲眼看到切换」；
                // 放太久的话中点会落在很久以前，反而更离谱
                val sawSwitch = lastPollOrderKey.isNotEmpty() && currentKey != lastPollOrderKey &&
                    lastPollServerMs > 0L && nowMs - lastPollServerMs <= 180_000L
                when {
                    // 上一单还没洗完：这单在排队，真正上水在上一单结束之后
                    prevEndMs > nowMs -> {
                        startMs = prevEndMs
                        observed = false
                    }
                    // 亲眼看到订单号在这一轮切换：启动发生在两次轮询之间
                    sawSwitch -> {
                        startMs = (lastPollServerMs + nowMs) / 2
                        observed = true
                    }
                    // 第一次看到这一单，不知道它什么时候开始的 → 交给 consumeDate 估算
                    else -> startMs = 0L
                }
            }

            orderKey = currentKey
            startedAtMs = startMs
            startedAtObserved = observed
            prevRunningKey = currentKey
            prevRunningModeTime = lastOrder.modeTime
            prevRunningStartMs = startMs.takeIf { it > 0L } ?: lastOrder.startAtMs
            lastPollOrderKey = currentKey
            lastPollServerMs = nowMs
        } else {
            if (lastOrder == null) {
                return finishObservation(
                    currentKey,
                    if (stageStartKey.isNotEmpty()) stageStartMs else startedAtMs,
                    (stageStartKey.isNotEmpty() && stageStartMs > 0L) || startedAtObserved,
                    nowMs
                )
            }
            orderKey = ""
            startedAtMs = 0L
            startedAtObserved = false
            prevRunningKey = ""
            prevRunningModeTime = 0
            prevRunningStartMs = 0L
            stageStartMs = 0L
            stageStartKey = ""
            notWashingSeenMs = 0L
            notWashingSeenKey = ""
            lastPollOrderKey = currentKey
            lastPollServerMs = nowMs
        }

        return finishObservation(currentKey, startMs, observed, nowMs)
    }

    /**
     * 把这一轮的结论拼出来：机器阶段观测到的启动最贴真实进度，优先于订单号切换 / 排队预测；
     * 排队预测（启动时刻还没到）单独报出去，界面不给这种单算「已用」。
     */
    private fun finishObservation(
        currentKey: String,
        orderStartMs: Long,
        orderStartObserved: Boolean,
        nowMs: Long
    ): StageObservation {
        val byStage = stageStartMs > 0L && stageStartKey == currentKey
        val queuedUntilMs = if (!byStage && !orderStartObserved && orderStartMs > nowMs) orderStartMs else 0L
        val notWashingSinceMs = if (notWashingSeenKey == currentKey) notWashingSeenMs else 0L
        return if (byStage) {
            StageObservation(stageStartMs, observed = true, byStage = true, notWashingSinceMs, queuedUntilMs)
        } else {
            StageObservation(orderStartMs, orderStartObserved, byStage = false, notWashingSinceMs, queuedUntilMs)
        }
    }

    /** 解绑 / 切项目时清干净，别把 A 设备的观测串到 B 设备上 */
    fun reset() {
        orderKey = ""
        startedAtMs = 0L
        startedAtObserved = false
        lastPollOrderKey = ""
        lastPollServerMs = 0L
        prevRunningKey = ""
        prevRunningModeTime = 0
        prevRunningStartMs = 0L
        prevStage = ""
        prevStageKnown = false
        stageStartMs = 0L
        stageStartKey = ""
        notWashingSeenMs = 0L
        notWashingSeenKey = ""
    }
}

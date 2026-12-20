package io.github.ranxian.muguang.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ranxian.muguang.api.NetworkModule
import io.github.ranxian.muguang.data.BoundWasherState
import io.github.ranxian.muguang.data.BoundWasherView
import io.github.ranxian.muguang.model.DeviceInfo
import io.github.ranxian.muguang.model.LaundryDevice
import io.github.ranxian.muguang.ui.design.Design
import io.github.ranxian.muguang.ui.design.PressButton
import io.github.ranxian.muguang.ui.design.controlShape
import io.github.ranxian.muguang.ui.theme.inkOnFill
import io.github.ranxian.muguang.utils.MoneyFormat
import kotlinx.coroutines.delay

/** 设备面板要显示的洗衣机状态快照：状态本体 + 本机刷新时刻（给秒级续走用） */
data class WasherPanelState(val view: BoundWasherView, val updatedAtMs: Long)

/** 面板顶部状态标签的语义色 */
enum class PanelStatusTone { NEUTRAL, BUSY, FREE, FAULT }

/**
 * 设备面板（窗口内的底部 sheet）。
 *
 * 以前是居中的 AlertDialog：SN / MAC / 预扣金额占满正文，真正的操作只有一个角落里的小按钮，
 * 拇指够不到、要点两次才看得到重点。改成贴底的 sheet：
 * - 主操作通栏、落在拇指区；
 * - 技术信息默认收起（「设备信息」展开才看 SN / MAC）；
 * - 洗衣设备在用时，正文是时间块（阶段 / 已用 / 剩余 / 预计几点结束）。
 *
 * 不用 `ModalBottomSheet` / `Dialog`：那两个会新开窗口，本 App 隐藏了系统导航条，
 * 新窗口会把三键导航带回来。这个面板画在主页自己的层里，没有这个问题。
 */
@Composable
fun DeviceSheetOverlay(
    visible: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    BackHandler(enabled = visible, onBack = onDismiss)
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                animationSpec = tween(300, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
            ) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(
                animationSpec = tween(200, easing = CubicBezierEasing(0.4f, 0f, 1f, 1f))
            ) { it } + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val p = Design.palette
            Surface(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = p.surface,
                border = if (p.isDark) BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)) else null
            ) {
                // 整张 sheet 可滚动：小屏 / 大字号下展开「设备信息」后内容可能比屏幕高，
                // sheet 贴底对齐，超出的话被裁掉的是顶部的设备名和状态
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 16.dp)
                ) {
                    // 把手
                    Box(
                        Modifier
                            .padding(top = 10.dp, bottom = 16.dp)
                            .size(width = 36.dp, height = 5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(p.hairline)
                            .align(Alignment.CenterHorizontally)
                    )
                    content()
                }
            }
        }
    }
}

/** 洗衣设备在面板上的状态判定：优先用绑定槽位 / 补查快照，只有机器清单时退回清单状态 */
fun laundryPanelStatus(
    washer: WasherPanelState?,
    stage: LaundryDevice?
): Pair<String, PanelStatusTone> {
    val v = washer?.view
    if (v != null && v.known) {
        return when {
            v.isFault -> "故障" to PanelStatusTone.FAULT
            !v.isActive -> "空闲" to PanelStatusTone.FREE
            v.isFinishing -> "收尾中" to PanelStatusTone.BUSY
            v.isWaitingStart -> "等待启动" to PanelStatusTone.BUSY
            v.isOwner -> "使用中" to PanelStatusTone.BUSY
            else -> "他人使用中" to PanelStatusTone.BUSY
        }
    }
    if (stage != null) {
        return when {
            stage.isFault -> "故障" to PanelStatusTone.FAULT
            !stage.isBusy -> "空闲" to PanelStatusTone.FREE
            else -> (if (stage.isWashing) stage.stageText else "使用中") to PanelStatusTone.BUSY
        }
    }
    return "读取中…" to PanelStatusTone.NEUTRAL
}

@Composable
fun toneColor(tone: PanelStatusTone): Color {
    val p = Design.palette
    return when (tone) {
        PanelStatusTone.FREE -> p.positive
        PanelStatusTone.BUSY -> p.warning
        PanelStatusTone.FAULT -> p.danger
        PanelStatusTone.NEUTRAL -> p.inkMuted
    }
}

/**
 * 设备面板的正文。
 *
 * @param washer 洗衣设备的状态快照（绑定槽位或打开时补查的）；非洗衣设备传 null
 * @param stage 机器清单里这台设备的状态（洗衣房列表点进来时立刻可用）
 * @param genericActive 非洗衣设备的「是否在用」（`queryUsing`）
 * @param genericOwner 非洗衣设备的「是否自己的订单」
 * @param myRunningSession 本机正跟踪着这台洗衣机的订单（主按钮变成「查看进度」）
 */
// ColumnScope 扩展：底部的文字按钮要在面板的 Column 里水平居中（Modifier.align）
@Composable
fun ColumnScope.DeviceSheetBody(
    device: DeviceInfo,
    washer: WasherPanelState?,
    stage: LaundryDevice?,
    genericActive: Boolean,
    genericOwner: Boolean,
    isBoundWasher: Boolean,
    bindFull: Boolean,
    isBoundHeater: Boolean,
    myRunningSession: Boolean,
    onConfirm: () -> Unit,
    onBindWasher: () -> Unit,
    onUnbindWasher: () -> Unit,
    onBindHeater: () -> Unit,
    onUnbindHeater: () -> Unit
) {
    val p = Design.palette
    val isLaundry = device.isLaundry
    val washerView = washer?.view
    // 洗衣设备的状态以状态快照为准（三路数据），没有快照时退回机器清单 / 通用查询
    val (statusText, statusTone) = if (isLaundry) {
        laundryPanelStatus(washer, stage)
    } else {
        when {
            genericActive && genericOwner -> "使用中 · 我的订单" to PanelStatusTone.BUSY
            genericActive -> "使用中 · 他人订单" to PanelStatusTone.BUSY
            else -> "空闲" to PanelStatusTone.FREE
        }
    }
    val fault = statusTone == PanelStatusTone.FAULT
    val busy = statusTone == PanelStatusTone.BUSY
    val laundryActive = isLaundry && busy

    // ── 头部：图标 + 名称 + 状态 ──
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (fault) p.danger.copy(alpha = 0.12f) else p.surfaceSunken),
            contentAlignment = Alignment.Center
        ) {
            DeviceGlyph(
                device.typeEmoji, emojiSize = 26.sp, iconSize = 30.dp,
                tint = if (fault) p.danger else p.accent
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            val place = listOfNotNull(device.buildingName, device.floorName).joinToString(" ")
            Text(
                device.typeName + if (place.isNotBlank() && device.displayName != place) " · $place" else "",
                style = Design.type.caption, color = p.inkMuted
            )
            Text(
                // 只写位置：类型已经在上一行了（洗鞋机的 displayName 会再带一遍「洗鞋机」）
                DeviceInfo.formatDeviceName(device.deviceName).ifBlank { device.displayName },
                style = Design.type.title, color = p.ink, maxLines = 2
            )
            Spacer(Modifier.height(6.dp))
            val tone = toneColor(statusTone)
            // 标签底色是语义色的 14% 淡底，字色往 ink 里拉一截：淡黄底上的纯 warning
            // 在浅色风格里不到 4.5:1（和账单页 spendRed 同一个处理）
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(tone.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (busy) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(lerp(tone, p.ink, 0.25f))
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    statusText,
                    style = Design.type.caption,
                    color = lerp(tone, p.ink, 0.25f),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    // ── 洗衣时间块 ──
    if (isLaundry && washerView != null && washerView.known && washerView.isActive && !washerView.isFault) {
        Spacer(Modifier.height(16.dp))
        LaundryTimeBlock(view = washerView, updatedAtMs = washer?.updatedAtMs ?: 0L)
    }

    // ── 说明 ──
    val hint = when {
        fault && isLaundry -> "服务端报告这台设备异常，暂时不能启动；可以先看看同层其它设备。"
        isLaundry && !busy -> "下单后请到机器上按下启动键。订单从下单时刻开始计时，尽快启动更划算。"
        device.needsBluetoothControl && !isLaundry ->
            "此设备通过手机蓝牙直连控制：开启后请留在设备旁，走远会断开连接、无法关闭。"
        !isLaundry && !isBoundHeater -> "绑定寝室后，扫描到同寝室的这台会自动记为「我的热水器」。"
        else -> ""
    }
    if (hint.isNotBlank()) {
        Spacer(Modifier.height(12.dp))
        Text(hint, style = Design.type.caption, color = p.inkMuted)
    }

    Spacer(Modifier.height(18.dp))

    // ── 主操作 ──
    val infoLoading = isLaundry && device.snCode.isBlank()
    val (actionText, actionEnabled) = when {
        infoLoading -> "正在读取设备信息…" to false
        fault -> "设备故障，暂不可用" to false
        laundryActive && washerView?.isOwner == false -> "他人使用中" to false
        laundryActive && myRunningSession -> "查看洗涤进度" to true
        laundryActive -> "查看进行中的订单" to true
        isLaundry -> "选择模式开始" to true
        device.isDrinkingWater -> "开始接水" to true
        else -> "开始用水" to true
    }
    val accent = p.accent
    PressButton(
        onClick = onConfirm,
        enabled = actionEnabled,
        modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = controlShape(),
        colors = ButtonDefaults.buttonColors(
            containerColor = accent,
            contentColor = inkOnFill(accent, p.accentInk),
            disabledContainerColor = p.surfaceSunken,
            disabledContentColor = p.inkMuted
        )
    ) {
        Text(actionText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }

    // ── 绑定 ──
    val bindLabel: String? = when {
        isLaundry && isBoundWasher -> "解除绑定"
        isLaundry && !bindFull -> "绑定到首页，随时看状态"
        !isLaundry && isBoundHeater -> "不再作为我的热水器"
        !isLaundry -> "设为我的热水器"
        else -> null
    }
    if (bindLabel != null) {
        TextButton(
            onClick = { if (isLaundry) (if (isBoundWasher) onUnbindWasher() else onBindWasher()) else (if (isBoundHeater) onUnbindHeater() else onBindHeater()) },
            modifier = Modifier.align(Alignment.CenterHorizontally),
            enabled = !infoLoading
        ) {
            Text(bindLabel, color = if (isBoundWasher || isBoundHeater) p.inkMuted else p.accent)
        }
    } else if (isLaundry && bindFull) {
        Text(
            "已绑定 2 台 · 解绑一台后可再绑定",
            modifier = Modifier.align(Alignment.CenterHorizontally),
            style = Design.type.caption, color = p.inkMuted
        )
    }

    // ── 技术信息（默认收起） ──
    var showInfo by rememberSaveable(device.snCode.ifBlank { device.macAddress }) { mutableStateOf(false) }
    TextButton(
        onClick = { showInfo = !showInfo },
        modifier = Modifier.align(Alignment.CenterHorizontally),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Text(
            (if (showInfo) "收起设备信息" else "设备信息") + "  " + (if (showInfo) "▴" else "▾"),
            style = Design.type.caption, color = p.inkSubtle
        )
    }
    if (showInfo) {
        InfoRow("类型", device.typeName)
        InfoRow("SN 码", device.snCode.ifBlank { "—" })
        InfoRow("MAC 地址", device.macAddress)
        if (device.floorName != null) {
            InfoRow("所在位置", listOfNotNull(device.buildingName, device.floorName).joinToString(" "))
        }
        InfoRow("预扣金额", MoneyFormat.withSymbol(device.withholdMoney))
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = Design.type.caption, color = Design.palette.inkMuted)
        Text(value, style = Design.type.caption, color = Design.palette.ink, textAlign = TextAlign.End)
    }
}

/**
 * 洗衣时间块：阶段带 + 已用 / 剩余 + 进度条 + 说明行。
 *
 * 两个数都是用户点名要的：「对方已使用时间」和「什么时候洗完」。
 * 已用、剩余各自续走（两次刷新之间每秒跳）；剩余是估算时标「约」。
 * 首页卡片、设备面板、运行页共用这一个组件，三处口径一致。
 *
 * @param compact 运行页用：数字更大、说明行不重复模式名
 */
@Composable
fun LaundryTimeBlock(
    view: BoundWasherView,
    updatedAtMs: Long,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val p = Design.palette
    Column(
        modifier
            .fillMaxWidth()
            .clip(controlShape())
            .background(p.surfaceSunken)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        if (view.isFinishing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    view.stageName.ifBlank { "机器收尾中" },
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.ink
                )
                Spacer(Modifier.width(8.dp))
                Text("马上空闲", style = Design.type.caption, color = p.inkMuted)
            }
            if (!compact) {
                Spacer(Modifier.height(4.dp))
                Text("订单已结束，机器还在转；等它停下来就可以用。", style = Design.type.caption, color = p.inkMuted)
            }
            return@Column
        }

        val currentStage = view.stageName.ifBlank { view.stageText }
        StageStrip(stages = listOf("洗涤", "漂洗", "脱水"), current = currentStage)
        Spacer(Modifier.height(14.dp))

        val elapsed = BoundWasherState.elapsedSince(view.elapsedSec, updatedAtMs, nowMs)
        val remaining = BoundWasherState.countdown(view.remainingSec, updatedAtMs, nowMs)
        // 排队单：机器洗的是前一单，这一单的「已用」还不存在
        val showElapsed = elapsed > 0 && !view.isQueued
        if (view.isWaitingStart) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("等待启动", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = p.accent)
                Spacer(Modifier.width(10.dp))
                if (elapsed > 0) {
                    Text(
                        "已下单 " + BoundWasherState.paddedClock(elapsed),
                        style = Design.type.caption, color = p.inkMuted
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "机器还没开始洗。放好衣物、按下机器上的启动键后才开始走这一单的进度。",
                style = Design.type.caption, color = p.inkMuted
            )
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (showElapsed) {
                    TimeStat("已用", BoundWasherState.paddedClock(elapsed), compact)
                }
                // 倒计时的给法与首页卡片同一口径（showsCountdown）：
                // 别人的单只在拿到机器观测的精确值时才显示
                if (view.showsCountdown) {
                    TimeStat(view.countdownLabel, BoundWasherState.paddedClock(remaining), compact)
                }
            }
            if (view.isQueued) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "这一单在排队，前面的订单洗完才开始计时。",
                    style = Design.type.caption, color = p.inkMuted
                )
            } else if (showElapsed && view.totalSec > 0) {
                Spacer(Modifier.height(12.dp))
                val fraction = BoundWasherState.progress(view, updatedAtMs, nowMs)
                ProgressTrack(fraction)
            }
        }

        // 说明行：模式 / 谁下的单 / 预计几点结束 / 已用口径 / 排队
        val notes = mutableListOf<String>()
        if (!compact && !view.isQueued) {
            view.modeName.takeIf { it.isNotBlank() && it != view.stageName }?.let(notes::add)
        }
        BoundWasherState.placedLine(view).takeIf { it.isNotBlank() }?.let(notes::add)
        if (view.isQueued) {
            BoundWasherState.formatHourMinute(view.queuedUntilMs).takeIf { it.isNotBlank() }
                ?.let { notes.add("前面的订单约 $it 结束") }
        } else if (!view.isWaitingStart && view.showsCountdown) {
            BoundWasherState.endHourMinute(view, updatedAtMs, nowMs, NetworkModule.serverNowMs())
                .takeIf { it.isNotBlank() }
                ?.let { notes.add((if (view.remainingIsEstimate) "约 " else "预计 ") + it + " 结束") }
        }
        if (BoundWasherState.elapsedIsApproximate(view) && view.elapsedSec > 0) {
            notes.add("已用时长从下单时刻起算")
        }
        if (view.queueCount > 0) notes.add("排队 ${view.queueCount} 人")
        if (notes.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(notes.joinToString(" · "), style = Design.type.caption, color = p.inkMuted)
        }
    }
}

/** 「洗涤 → 漂洗 → 脱水」阶段带：当前阶段高亮。服务端没给阶段时一个都不点亮 */
@Composable
fun StageStrip(stages: List<String>, current: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        stages.forEach { stage ->
            val active = current.isNotBlank() && current.contains(stage)
            Surface(
                modifier = Modifier.weight(1f).heightIn(min = 34.dp),
                shape = controlShape(radius = 10.dp),
                color = if (active) Design.palette.accent.copy(alpha = 0.16f) else Design.palette.canvas.copy(alpha = 0.55f)
            ) {
                Text(
                    stage,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) Design.palette.accent else Design.palette.inkMuted,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun TimeStat(label: String, value: String, big: Boolean) {
    val size = if (big) 44.sp else 30.sp
    Column {
        Text(label, style = Design.type.caption, color = Design.palette.inkMuted)
        Text(
            value,
            // 等宽数位（number 令牌自带 tnum）：倒计时每秒跳，宽度不抖
            style = Design.type.number.copy(fontSize = size, lineHeight = size * 1.12f),
            fontWeight = FontWeight.Bold,
            color = Design.palette.ink
        )
    }
}

/** 细进度条（已用 / 总时长） */
@Composable
fun ProgressTrack(fraction: Float, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(400), label = "progress")
    val p = Design.palette
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(p.hairline)
    ) {
        Box(
            Modifier
                .fillMaxWidth(animated.coerceIn(0.004f, 1f))
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(p.accent)
        )
    }
}

/** 首页卡片 / 抽屉行里，洗衣机那一行下面的小状态点 + 文案用的颜色 */
@Composable
fun laundryStatusColor(stage: LaundryDevice?): Color {
    val p = Design.palette
    val raw = when {
        stage == null -> p.inkMuted
        stage.isFault -> p.danger
        !stage.isBusy -> p.positive
        else -> p.warning
    }
    return lerp(raw, p.ink, 0.25f)
}

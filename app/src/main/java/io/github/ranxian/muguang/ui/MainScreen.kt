package io.github.ranxian.muguang.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.Font
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import io.github.ranxian.muguang.ui.design.CubeSpinner
import io.github.ranxian.muguang.ui.design.Design
import io.github.ranxian.muguang.ui.design.RadarProbe
import io.github.ranxian.muguang.ui.design.WashingMachineLoader
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.ui.res.painterResource
import io.github.ranxian.muguang.QrScanActivity
import io.github.ranxian.muguang.R
import io.github.ranxian.muguang.data.BalanceEstimator
import io.github.ranxian.muguang.data.BoundHeaterView
import io.github.ranxian.muguang.data.BoundWasherState
import io.github.ranxian.muguang.data.BoundWasherView
import io.github.ranxian.muguang.model.DeviceInfo
import io.github.ranxian.muguang.model.NearbyDevice
import io.github.ranxian.muguang.ui.theme.AppColors
import io.github.ranxian.muguang.ui.theme.inkOnFill
import io.github.ranxian.muguang.utils.BackgroundManager
import io.github.ranxian.muguang.utils.BackgroundState
import io.github.ranxian.muguang.utils.PrefsHelper
import io.github.ranxian.muguang.utils.ScanPermission
import io.github.ranxian.muguang.data.MacFormat
import io.github.ranxian.muguang.utils.MoneyFormat

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterialApi::class)
@Composable
fun MainScreen(phone: String, viewModel: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var showProjectPicker by remember { mutableStateOf(false) }
    // 是否已获得扫描权限。做成状态：用户授权后要立刻反映到界面上
    var hasScanPerm by remember { mutableStateOf(ScanPermission.granted(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val ok = perms.entries.all { it.value }
        hasScanPerm = ok
        if (ok) viewModel.startScan() else viewModel.toastMessage = ScanPermission.deniedMessage()
    }

    // 扫描前才要权限：已授权直接扫，没授权才弹系统对话框。
    // 这样 Android 12+ 的用户全程只会看到「附近的设备」，不会看到定位
    fun scanWithPermission() {
        if (ScanPermission.granted(context)) viewModel.startScan()
        else permissionLauncher.launch(ScanPermission.required)
    }

    // 扫码绑定设备
    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val sn = result.data?.getStringExtra(QrScanActivity.EXTRA_SN_CODE)
            if (!sn.isNullOrEmpty()) {
                viewModel.scanBind(sn)
            } else {
                viewModel.toastMessage = "未识别到有效二维码"
            }
        } else {
            // 扫码页自己弹的说明（没相机权限、相机起不来）挂在 error extra 上。
            // 以前这里只看 RESULT_OK，这些消息全被丢掉了——用户看到的就是
            // 点了扫码、黑屏一闪、回到主页，什么提示都没有。
            result.data?.getStringExtra(QrScanActivity.EXTRA_ERROR)
                ?.takeIf { it.isNotEmpty() }
                ?.let { viewModel.toastMessage = it }
        }
    }

    // 绑定设备（自动检测的热水器 + 绑定的洗衣机）的状态轮询：
    // 有设备在跑 5 秒一次（洗衣机的剩余倒计时要靠它走），全空闲 15 秒一次。
    // key 用设备集合：增删绑定 / 检测到新热水器都会重启循环
    LaunchedEffect(viewModel.boundWashers, viewModel.boundHeater) {
        if (viewModel.boundWashers.isEmpty() && viewModel.boundHeater == null) return@LaunchedEffect
        while (true) {
            viewModel.refreshBoundWashers()
            viewModel.refreshBoundHeater()
            val anyActive = viewModel.boundWashers.any {
                viewModel.boundWasherViews[it.snCode]?.isActive == true
            } || viewModel.boundHeaterView?.isActive == true
            delay(if (anyActive) 5_000L else 15_000L)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshWallet()
        viewModel.loadBills()
        // 余额和学校名是账号级的，跟哪个页面无关。以前只在「我的」页面拉，
        // 结果先进主页/钱包页的时候 `campusBalance` 还是 null——界面就当拿不到
        // 真实余额，继续显示「手动填写」和「并非真实余额」。三个入口都拉一次。
        viewModel.loadCampusBalance()
        viewModel.loadSchoolName()
        // 未支付账单也要在这里拉一次：开阀失败弹窗的「立即补扣」靠它。
        // 只在钱包页拉的话，冷启动直接开阀失败时列表是空的，
        // 弹窗会退化成只有「知道了」——正好把这个功能的主要场景漏掉
        viewModel.loadUnpaidBills()
        viewModel.loadAvailableProjects()
        // 洗衣房清单（楼栋 → 我所在楼层）：一次 3 个请求。既决定抽屉里要不要出现「洗衣房」
        // 页签（学校没开通就不显示），也顺手把这一层设备的真实阶段预热进缓存——
        // 绑定洗衣机的状态轮询第一轮就能带上「洗涤中 / 故障」
        viewModel.loadLaundryRoom()
        viewModel.initManagers(context)
        // ⚠️ 不再进入首页就自动扫描：扫描改由「探测雷达」点按显式触发
        // （用户要求 + 平台对无操作 BLE 扫描的限制）。刷新按钮仍保留手动触发。
        visible = true
    }

    LaunchedEffect(viewModel.projectRevision) {
        if (viewModel.projectRevision > 0) scanWithPermission()
    }

    var pullRefreshing by remember { mutableStateOf(false) }
    val pullState = rememberPullRefreshState(
        refreshing = pullRefreshing,
        onRefresh = {
            pullRefreshing = true
            viewModel.pullRefresh()
            scanWithPermission()
            // 1秒后隐藏顶部指示器
            scope.launch {
                kotlinx.coroutines.delay(1000)
                pullRefreshing = false
            }
        }
    )

    // 按寝室筛选设备：用 remember 缓存，仅当设备列表或绑定寝室变化时才重新过滤
    val filteredDevices = remember(
        viewModel.nearbyDevices.toList(),
        // ⚠️ 用 ViewModel 里的状态，不是 PrefsHelper.boundRoom。
        // 读 pref 不会触发重组，取消绑定后列表不会立刻更新（要等下一次扫描）。
        viewModel.boundRoom
    ) {
        viewModel.nearbyDevices.filter {
            val n = it.deviceInfo?.deviceName ?: it.name
            viewModel.matchesBoundRoom(n)
        }
    }

    // 余额：接口拿得到就用真实的，拿不到才回退估算。含日期解析，开销较大，
    // 所以放在 LazyColumn 之外并用 remember 缓存，避免滚动时 item 反复组合/销毁
    // 导致重新解析日期而掉帧。
    // 账单没到位时返回 null：那时候减数为 0，算出来的就是用户填的初始余额，
    // 直接显示出来会先亮一个错数字再跳变。宁可先显示「—」——
    // 但真实余额不用等账单，它是现成的数字。
    val displayBalance = remember(
        viewModel.billList, viewModel.billsLoaded, viewModel.campusBalance,
        viewModel.walletBalance,
        PrefsHelper.manualBalance, PrefsHelper.manualBalanceTime
    ) {
        // 真实余额（一卡通或钱包）不用等账单，是现成的数字；
        // 只有要走估算时才必须等账单到位，否则减数为 0 会先亮一个错数字。
        if (viewModel.campusBalance != null || viewModel.walletBalance != null || viewModel.billsLoaded)
            BalanceEstimator.estimate(viewModel.billList)
        else null
    }

    // ── 新一版主页（P1）：照片背景 + Rocksteady 眉题 + 行书 hero + 玻璃余额卡 + 推拉抽屉 ──
    // 正文 LXGW WenKai（子集化打包），标题行书 Zhi Mang Xing；照片背景走默认首页背景，
    // 用户套用自定义背景时退回透明（沿用 BackgroundManager 通道）。
    val homeBody = FontFamily(Font(R.font.lxgw_wen_kai_regular))
    val homeHero = FontFamily(Font(R.font.zhi_mang_xing_regular))
    val rocksteadyFamily = FontFamily(Font(R.font.rocksteady_regular))
    val heroInk = Color(0xFFF5F5F7)
    // 70% 白在雪山亮部只剩 ~3.2:1，提到 80%：暗部观感不变，亮部小字达标
    val heroSub = Color(0xCCF5F5F7)
    // 玻璃卡材质分两套：浅色模式「白霜玻璃 + 深墨」——白 72% 的卡面在照片上
    // 最暗也只到 ~#7A7A7A，白字压上去只有 1.4:1，深墨两个极端都有 ≥9:1；
    // 深色模式换「暗玻璃 + 浅墨」——白霜卡在暗色抽屉旁边就是一块灰白厚板，
    // 和整页深色材质接不上，暗玻璃仍透一点照片，与抽屉深色面板同一语言
    val frostDark = Design.palette.isDark
    val frostBg = if (frostDark) Color(0x9E000000) else Color.White.copy(alpha = 0.72f)
    val frostBorder = if (frostDark) Color(0x33FFFFFF) else Color.White.copy(alpha = 0.55f)
    val cardInk = if (frostDark) Color(0xFFF5F5F7) else Color(0xFF1D1D1F)
    val cardInkSub = if (frostDark) Color(0xFFB9BDC5) else Color(0xFF4A4A4F)
    val useCustomBg = BackgroundState.config(BackgroundManager.SCOPE_HOME).enabled
    // 余额卡底部那行设备摘要：热水器（自动检测）+ 洗衣机合起来算。
    // 一台给状态；多台给「几台在用」的合计——逐台明细在「我的设备」卡片，
    // 这一行只做一眼扫读。状态没拿全时不断言「均空闲」。
    val boundHeater = viewModel.boundHeater
    val boundHeaterView = viewModel.boundHeaterView
    val deviceTotal = viewModel.boundWashers.size + if (boundHeater != null) 1 else 0
    val deviceStatusLine = when {
        viewModel.activeWasherSession != null -> "运行中 · ${viewModel.washerStageText.ifBlank { "进行中" }}"
        deviceTotal == 0 -> "未绑定"
        deviceTotal == 1 -> when {
            boundHeater != null -> boundHeaterView?.statusLabel ?: "状态未知"
            else -> viewModel.boundWasherViews[viewModel.boundWashers.first().snCode]?.statusLabel
                ?: "状态未知"
        }
        else -> {
            val activeCount = viewModel.boundWashers.count {
                viewModel.boundWasherViews[it.snCode]?.isActive == true
            } + if (boundHeaterView?.isActive == true) 1 else 0
            // 状态还没拿到就不说「均空闲」——那等于替服务端担保机器能用
            val allKnown = viewModel.boundWashers.all {
                viewModel.boundWasherViews[it.snCode]?.known == true
            } && (boundHeater == null || boundHeaterView?.known == true)
            "$deviceTotal 台" + when {
                activeCount > 0 -> " · $activeCount 台使用中"
                allKnown -> " · 均空闲"
                else -> ""
            }
        }
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier
                .fillMaxSize()
                // 抽屉靠 translationY 收起，而 graphicsLayer 不会裁剪：
                // 没有这层裁剪，收起后把手以下的抽屉内容会溢到容器外（导航条那一条），
                // 看上去就是「抽屉没拉开也能看到内部」
                .clipToBounds()
                .background(if (useCustomBg) Color.Transparent else Color.Black)
        ) {
            if (!useCustomBg) {
                Image(
                    painter = painterResource(R.drawable.bg_home_road),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                // 上半程的遮罩要压到雪山高光也撑得住白字：
                                // 旧版 0.30f/0x57 下，副标题高度上的雪面仍有 ~#F0，
                                // 70% 白字只剩 ~2.6:1。0x8F 拉到 0.40f 后副标题 ≥4.5:1，
                                // 中段（0.62f 起）恢复透亮，照片下半部不受影响
                                0f to Color(0xC2000000),
                                0.40f to Color(0x8F000000),
                                0.62f to Color(0x24000000),
                                1f to Color(0x8C000000)
                            )
                        )
                )
            }
            if (viewModel.isShowering) {
                val washer = viewModel.activeWasherSession
                if (washer != null) {
                    WasherScreen(
                        device = washer.device,
                        mode = washer.mode,
                        stageText = viewModel.washerStageText,
                        elapsedSec = viewModel.showerElapsedSec,
                        remainingSec = viewModel.washerRemainingSec,
                        onMinimizeClick = { viewModel.minimizeShower() },
                        stageName = viewModel.washerStageName,
                        panel = viewModel.runningWasherPanel()
                    )
                } else {
                    ShowerScreen(
                        emoji = viewModel.selectedDevice?.typeEmoji ?: "🚿",
                        statusText = viewModel.selectedDevice?.statusText ?: "正在沐浴中",
                        location = viewModel.selectedDevice?.locationOnly ?: "",
                        remaining = viewModel.showerRemaining,
                        elapsedSec = viewModel.showerElapsedSec,
                        autoDisConSec = viewModel.autoDisConSec,
                        isStopping = viewModel.isStopping,
                        onStopClick = { viewModel.stopShower() },
                        onMinimizeClick = { viewModel.minimizeShower() }
                    )
                }
            } else {
                // 抽屉必须是滚动内容之外的兄弟节点：塞进 verticalScroll 的 Column 里时，
                // 它的 height(440.dp) 会被「剩余高度」压缩（实测只剩 355dp），
                // 而收起位移是按 440dp 常量算的 —— 两者对不上，收起后会露出半截内容。
                // 钉在 Box 底部后高度就是确定的 440dp，位移与高度一一对应。
                Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .statusBarsPadding()
                ) {
                    Spacer(Modifier.height(8.dp))
                    // ── 品牌行：Rocksteady 眉题 + 扫码 ──
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "沐光 · MUGUANG",
                            modifier = Modifier.weight(1f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Normal,
                            letterSpacing = 2.5.sp,
                            fontFamily = rocksteadyFamily,
                            color = heroInk
                        )
                        RoundNavBtn(
                            contentDescription = "扫码绑定设备",
                            iconRes = R.drawable.ic_qr_code_scanner,
                            tint = heroInk,
                        ) {
                            scanLauncher.launch(Intent(context, QrScanActivity::class.java))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // ── 行书 hero ──
                    Text(
                        "校园热水，",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        fontSize = 42.sp,
                        lineHeight = 50.sp,
                        fontFamily = homeHero,
                        color = heroInk
                    )
                    Text(
                        "一切尽在掌握。",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        fontSize = 42.sp,
                        lineHeight = 50.sp,
                        fontFamily = homeHero,
                        color = heroInk
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${viewModel.currentProjectName} · 已连接",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        fontSize = 13.sp,
                        fontFamily = homeBody,
                        color = heroSub
                    )
                    Spacer(Modifier.height(18.dp))
                    // ── 玻璃余额卡 ──
                    Box(
                        Modifier
                            .padding(horizontal = 16.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(frostBg)
                            .border(1.dp, frostBorder, RoundedCornerShape(20.dp))
                            .padding(16.dp)
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF34C759))
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "我的资产 · 趣智校园实时余额",
                                    fontSize = 10.sp,
                                    fontFamily = homeBody,
                                    color = cardInkSub
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                displayBalance?.let { MoneyFormat.withSymbol(it) } ?: "¥ —",
                                fontSize = 34.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = cardInk
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                            Text(
                                "设备 · $deviceStatusLine", fontSize = 11.sp, fontFamily = homeBody, color = cardInkSub)
                            // 「进行中订单 0」是没有信息量的噪声：只有真有自己的单在跑才占位
                            val myOrders = viewModel.activeOrders.size
                            if (myOrders > 0) {
                                Text("我的订单 $myOrders", fontSize = 11.sp, fontFamily = homeBody, color = cardInkSub)
                            }
                            }
                        }
                    }
                    // ── 我的设备卡片：热水器（自动检测）+ 绑定的洗衣机，一台一行 ──
                    // 和余额卡同一套霜玻璃材质；每行点开对应的设备详情，
                    // 绑定/解绑都在详情弹窗里，这张卡不另设按钮
                    if (viewModel.boundWashers.isNotEmpty() || boundHeater != null) {
                        Spacer(Modifier.height(10.dp))
                        P1BoundDevicesCard(
                            heater = boundHeater,
                            heaterView = boundHeaterView,
                            devices = viewModel.boundWashers,
                            viewFor = { sn -> viewModel.boundWasherViews[sn] },
                            updatedFor = { sn -> viewModel.boundWasherUpdatedAtMs[sn] ?: 0L },
                            cardInk = cardInk,
                            cardInkSub = cardInkSub,
                            homeBody = homeBody,
                            onOpenDevice = { device ->
                                viewModel.selectedDevice = device
                                viewModel.showDeviceDetail = true
                            }
                        )
                    }
                    // 扫码绑定入口统一收敛到右上角扫码钮（按钮已移除，避免重复入口）
                    // ── 寝室筛选状态 ──
                    if (viewModel.hasBoundRoom) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(frostBg)
                                .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "已筛选 · ${DeviceInfo.roomKey(viewModel.boundRoom) ?: viewModel.boundRoom}",
                                color = cardInk, fontSize = 12.sp, fontFamily = homeBody,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(Modifier.width(4.dp))
                            // 触控下限 48dp：字仍是 12sp，靠外层让可点高度够
                            Box(
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 8.dp)
                                    .clickable {
                                        viewModel.applyBoundRoom("")
                                        viewModel.toastMessage = "已取消寝室筛选"
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "取消筛选",
                                    fontSize = 12.sp, fontFamily = homeBody, color = cardInkSub
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(120.dp))
                }

                // ── 推拉抽屉：附近设备（真实数据 + 搜索过滤） ──
                P1HomeDrawer(
                    viewModel = viewModel,
                    devices = filteredDevices,
                    hasScanPerm = hasScanPerm,
                    balanceText = displayBalance?.let { MoneyFormat.withSymbol(it) } ?: "¥ —",
                    onScanStart = { scanWithPermission() },
                    onScanQr = { scanLauncher.launch(Intent(context, QrScanActivity::class.java)) },
                    onOpenDevice = { device -> viewModel.fetchDeviceInfo(device.mac) },
                    onOpenProject = {
                        viewModel.loadAvailableProjects()
                        showProjectPicker = true
                    },
                    lastDeviceLine = viewModel.lastDeviceName.takeIf { it.isNotEmpty() },
                )
                }
            }
        }
    }

    // 设备面板：贴底 sheet，主操作在拇指区、技术信息默认收起（见 DeviceSheetOverlay 的说明）。
    // 面板开着时底部导航栏会隐藏（MainActivity），面板自己贴到底。
    DeviceSheetOverlay(
        visible = viewModel.showDeviceDetail && viewModel.selectedDevice != null,
        onDismiss = { viewModel.showDeviceDetail = false }
    ) {
        val device = viewModel.selectedDevice ?: return@DeviceSheetOverlay
        // 洗衣设备：绑定槽位（一直在轮询）或打开时补查的快照；都没有就只剩机器清单的状态
        val washerPanel = if (device.isLaundry) {
            viewModel.washerViewFor(device)?.let { (view, updatedAt) -> WasherPanelState(view, updatedAt) }
        } else null
        val machineStage = if (device.isLaundry) {
            val key = MacFormat.normalize(device.macAddress) ?: device.macAddress
            viewModel.laundryStageByMac[key]
        } else null
        DeviceSheetBody(
            device = device,
            washer = washerPanel,
            stage = machineStage,
            genericActive = viewModel.isDeviceActive(device.snCode),
            genericOwner = viewModel.isOwner,
            isBoundWasher = viewModel.isBoundWasher(device.snCode) ||
                viewModel.boundWasherForMac(device.macAddress) != null,
            // 只有「没绑过这台 且 两个名额都满了」才需要提示满员；已绑定的那台要能解绑
            bindFull = !viewModel.isBoundWasher(device.snCode) && !viewModel.canBindMoreWashers,
            isBoundHeater = viewModel.isBoundHeater(device.snCode),
            myRunningSession = device.snCode.isNotBlank() &&
                viewModel.activeWasherSession?.device?.snCode == device.snCode,
            onConfirm = {
                // 面板先收起：选模式 / 开阀 loading / 运行页都是面板之上的下一层
                viewModel.showDeviceDetail = false
                viewModel.startShower(phone)
            },
            onBindWasher = { viewModel.bindWasher(device) },
            onUnbindWasher = { viewModel.unbindWasher(device) },
            onBindHeater = { viewModel.bindHeater(device) },
            onUnbindHeater = { viewModel.unbindHeater() }
        )
    }

    // 选模式：和设备面板同一个贴底 sheet（见 WasherModeSheet 的说明）
    viewModel.washerModePickerDevice?.let { device ->
        WasherModeSheet(
            visible = true,
            device = device,
            modes = viewModel.washerModes,
            loading = viewModel.isLoadingWasherModes || viewModel.isStartingShower,
            busyText = if (viewModel.isStartingShower) {
                "正在启动${device.laundryTypeName}…"
            } else "正在读取可用模式…",
            onStart = { mode -> viewModel.startWasherMode(mode) },
            onDismiss = { viewModel.dismissWasherModes() }
        )
    }

    if (showProjectPicker) {
        ProjectPickerDialog(
            projects = viewModel.availableProjects,
            currentProjectId = viewModel.currentProjectId,
            loading = viewModel.projectsLoading,
            switching = viewModel.projectSwitching,
            onRetry = { viewModel.loadAvailableProjects() },
            onSelect = { project ->
                viewModel.switchProject(project)
                showProjectPicker = false
            },
            onDismiss = { showProjectPicker = false }
        )
    }

    // ── 开阀失败 ──
    //
    // 以前 `showerError` 是**只写不读**的：失败时用户只看到「正在开启热水器…」消失，
    // 然后什么都不发生，完全不知道是失败了还是没点上。
    viewModel.showerError?.let { err ->
        // ⚠️ **只有服务端明确拒绝**才可能和欠费有关。网络异常、设备被占用、结果未知
        // 都跟账单无关——把它们也引导到「补扣」，用户会因为一次 WiFi 掉线去白扣钱
        val bills = if (err.kind == ShowerErrorKind.SERVER_REJECTED) viewModel.deductibleBills
                    else emptyList()

        // 金额是服务端给的**字符串**，解析不出来时**不能悄悄按 0 算**：
        // 这张弹窗存在的唯一目的就是「会动钱，再停一下」，数字失真就失去意义了
        val amounts = bills.map { it.consumeMoney?.toDoubleOrNull() }
        val total = amounts.sumOf { it ?: 0.0 }
        val amountKnown = amounts.all { it != null }

        // key 带上 err：错误换了一条时确认态要跟着复位，不然「确认扣款」会
        // 叠在一条新错误上
        var confirming by remember(err) { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { viewModel.clearShowerError() },
            title = {
                Text(
                    when {
                        err.kind == ShowerErrorKind.WASHER_REJECTED ||
                            viewModel.washerModePickerDevice != null -> "洗衣机启动失败"
                        bills.isEmpty() -> "开阀失败"
                        else -> "开阀失败 · 有未扣账单"
                    },
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(err.message, color = AppColors.TextPrimary, fontSize = 14.sp)
                    if (bills.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("检测到 ${bills.size} 笔没扣成功的账单：",
                            color = AppColors.Warning, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        bills.forEach { bill ->
                            Text(
                                "· ¥${bill.consumeMoney ?: "?"}   ${bill.consumeDate?.take(16) ?: ""}",
                                color = AppColors.TextSecondary, fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("账户有欠费时服务端会拒绝开阀",
                            color = AppColors.TextSecondary, fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                if (bills.isNotEmpty()) {
                    Button(
                        onClick = { confirming = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.Warning)
                    ) { Text("立即补扣") }
                } else {
                    TextButton(onClick = { viewModel.clearShowerError() }) { Text("知道了") }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.clearShowerError() }) { Text("关闭") }
            }
        )

        // 扣钱前的二次确认（和钱包页单笔代扣共用同一个组件，文案不会各写一份）
        if (confirming) {
            DeductConfirmDialog(
                amount = if (amountKnown) total else null,
                detail = "共 ${bills.size} 笔",
                onConfirm = {
                    confirming = false
                    viewModel.clearShowerError()
                    viewModel.deductAllUnpaid { s ->
                        viewModel.toastMessage = when {
                            // null = 一笔都没发出去（没有可补的，或被另一个代扣挡住）
                            s == null -> "没有可补扣的账单，或正在处理另一笔代扣"
                            s.unknown > 0 && s.ok == 0 && s.failed == 0 ->
                                "补扣结果未知，请下拉刷新确认后再操作"
                            s.unknown > 0 ->
                                "成功 ${s.ok} 笔、失败 ${s.failed} 笔、${s.unknown} 笔结果未知"
                            s.failed == 0 -> "补扣成功，再试一次开阀"
                            s.ok == 0 -> s.firstFailReason ?: "补扣失败，请到「钱包」页重试"
                            else -> "成功 ${s.ok} 笔、失败 ${s.failed} 笔"
                        }
                    }
                },
                onDismiss = { confirming = false }
            )
        }
    }

    // 开始使用中的加载提示（开阀确认需要几秒）
    if (viewModel.isStartingShower && viewModel.washerModePickerDevice == null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(
                if (viewModel.washerModePickerDevice != null) "正在启动洗衣机..." else "正在开启热水器...",
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()) },
            text = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = AppColors.Accent)
                    Spacer(Modifier.width(12.dp))
                    // 蓝牙表那条链路要好几步（连接设备 → 读状态帧 → 下费率 → 写费率包），
                    // 比 4G 表慢得多；给具体进度，别让用户以为卡死了
                    Text(
                        viewModel.bleProgress ?: "正在确认设备是否开启，请稍候",
                        color = AppColors.TextSecondary
                    )
                }
            },
            confirmButton = {},
            dismissButton = {}
        )
    }

    // 云端开阀回了「设备不在线」——问用户要不要改用手机蓝牙。
    //
    // 为什么必须问用户：服务端**不提供**任何能区分「云端表 / 蓝牙表」的字段
    // （`smallTypeId` 两校的 4G 表也都是 1；`isBle` 压根不返回），
    // 参考项目也没做这个判断。只有站在设备旁的人才知道答案。
    viewModel.bleRetryDevice?.let { dev ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissBleRetry() },
            title = {
                Text(
                    "要用蓝牙方式开启吗？",
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    "「${dev.displayName}」无法通过云端开启。\n\n" +
                        "如果这台设备需要手机蓝牙直连（开启时必须待在设备旁边），" +
                        "可以改用蓝牙方式。\n\n" +
                        "不确定的话：用官方「趣智校园」试一下——" +
                        "需要站到设备旁才能开的就是这一类。",
                    color = AppColors.TextSecondary,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.confirmBleRetry() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("用蓝牙开启") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissBleRetry() }) { Text("取消") }
            }
        )
    }

    // 自动关停确认弹窗
    if (viewModel.showAutoCloseDialog) {
        AlertDialog(
            onDismissRequest = {},
            title = {
                Text("⚠️ 热水器已自动关闭", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth())
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🚿 ", fontSize = 16.sp)
                        Text(viewModel.autoCloseDeviceName, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary)
                    }
                    Spacer(Modifier.height(6.dp))
                    val sec = viewModel.autoCloseElapsed
                    val t = if (sec / 60 > 0) "${sec / 60}分${sec % 60}秒" else "${sec}秒"
                    Text("⏱ 已用 $t", color = AppColors.TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    if (viewModel.autoCloseLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = AppColors.Accent)
                            Spacer(Modifier.width(6.dp))
                            Text("结算中...", color = AppColors.TextSecondary)
                        }
                    } else {
                        // 金额可能是 null（结算没拿到）——那是「还不知道」，
                        // 不能显示成 ¥0.00，否则用户以为没花钱
                        Text(
                            viewModel.autoCloseConsumed?.let { "本次消费：${MoneyFormat.withSymbol(it)}" }
                                ?: "消费金额稍后可在账单中查看",
                            fontWeight = FontWeight.Bold, color = AppColors.Accent
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.confirmAutoClose() },
                    modifier = Modifier.fillMaxWidth()) {
                    Text("确 认")
                }
            },
            dismissButton = {}
        )
    }
}

// ─────────────────────────────────────────────────────────────
// P1 主页私有组件
// ─────────────────────────────────────────────────────────────

/**
 * 圆形玻璃图标钮（品牌行右侧：扫码 / 刷新）。
 *
 * 可点区域 48dp（触控下限），玻璃圆面仍是 40dp——视觉尺寸不变，只把热区撑到规范值。
 */
@Composable
private fun RoundNavBtn(
    contentDescription: String,
    iconRes: Int? = null,
    iconVector: androidx.compose.ui.graphics.vector.ImageVector? = null,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (iconRes != null) {
                Icon(
                    painterResource(iconRes), contentDescription,
                    tint = tint, modifier = Modifier.size(18.dp)
                )
            } else if (iconVector != null) {
                Icon(
                    iconVector, contentDescription,
                    tint = tint, modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * 推拉抽屉：附近设备（真实数据 + 搜索过滤 + 洗衣机状态行）。
 * 收起 = 只露把手；展开 = 560dp 光感毛玻璃面板。拖拽把手或点按均可。
 */
@Composable
private fun P1HomeDrawer(
    viewModel: MainViewModel,
    devices: List<NearbyDevice>,
    hasScanPerm: Boolean,
    balanceText: String,
    onScanStart: () -> Unit,
    onScanQr: () -> Unit,
    onOpenDevice: (NearbyDevice) -> Unit,
    onOpenProject: () -> Unit,
    lastDeviceLine: String?,
) {
    val homeBody = FontFamily(Font(R.font.lxgw_wen_kai_regular))
    // 收起深度 = 抽屉高度 − 把手高度。
    // ⚠️ 用已知的 dp 常量直接换算，不再靠 onSizeChanged 实测：实测值在首帧
    // 约束未稳定时会偏小，导致「收起」只移了一半，抽屉内容露在导航栏后面。
    val drawerH = 440.dp
    val handleH = 52.dp
    // 收起后的把手必须浮在底部导航胶囊之上，否则根本抓不住：
    // 胶囊是 fillMaxWidth + navigationBarsPadding()（MainActivity 已隐藏系统三键，实测为 0）
    // + padding(bottom = 22.dp)，内部 42dp 滑块加 8dp 内边距 = 50dp 高，
    // 也就是它占住屏幕底部 22…72dp 这一段 —— 正好压在 0…52dp 的把手上，
    // 连 38×5dp 的抓握条都被遮住了。抬 84dp（胶囊顶端 72 + 12 间隙）后
    // 把手落在 84…136dp，胶囊完整露在下方。
    val navLift = 84.dp
    val collapsedOffset = with(LocalDensity.current) { (drawerH - handleH).toPx() }
    var offsetPx by remember(collapsedOffset) { mutableFloatStateOf(collapsedOffset) }
    // 抽屉面板：浅色=白纸、深色=深色面板。
    // 以前面板和把手把白色写死，深色模式底部是一条白得发光的板压在近黑导航带上，
    // 一白一黑很难看；现在文字/图形色跟着面板一起翻（各档对比度按各自底色验收：
    // 浅色仍是原来的 13.75/7.20/3.39/4.55，深色走 ink / inkMuted / inkSubtle / accent）。
    val sheetPalette = Design.palette
    val darkSheet = sheetPalette.isDark
    val sheetBg = if (darkSheet) sheetPalette.surface else Color.White
    val sheetInk = if (darkSheet) sheetPalette.ink else Color(0xFF1D1D1F)
    val sheetInkSecondary = if (darkSheet) sheetPalette.inkMuted else Color(0xFF4A4A4F)
    val sheetChevron = if (darkSheet) sheetPalette.inkSubtle else Color(0xFF7C7C82)
    val sheetLink = if (darkSheet) sheetPalette.accent else Color(0xFF0066CC)
    val sheetIcon = if (darkSheet) sheetPalette.accent else Color(0xFF0071E3)
    // 收起深度 = sheet 实测高度 − 把手高度：收起只露把手，内部内容不可见
    val scope = rememberCoroutineScope()
    // 必须是 State：抽屉拖动时 offsetPx 每帧变化 → 每帧重组，
    // 普通局部变量会在重组时重新初始化成 false，onDragStopped 就永远认为
    // 「没拖动过」而不吸附，松手后停在半开位置（实测停在 110dp）
    var dragged by remember { mutableStateOf(false) }
    // 抽屉从「收」跨到「开」时 +1：驱动雷达自动转三圈并触发一次真实扫描
    var openCount by remember { mutableStateOf(0) }
    var wasOpen by remember { mutableStateOf(false) }

    fun animateTo(target: Float) {
        scope.launch {
            val anim = Animatable(offsetPx)
            anim.animateTo(
                target,
                tween(420, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)),
                block = { offsetPx = this.value }
            )
        }
    }

    val isOpen = offsetPx < collapsedOffset / 2
    LaunchedEffect(isOpen, collapsedOffset) {
        if (collapsedOffset <= 0f) return@LaunchedEffect
        if (isOpen && !wasOpen) openCount++
        wasOpen = isOpen
    }

    Box(Modifier.fillMaxSize()) {
        if (isOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { animateTo(collapsedOffset) }
            )
        }
        // 给底部胶囊让位的裁切窗口：sheet 只能出现在 u ≥ 84dp 的区域。
        // 只把面板整体上浮还不够——面板下沿低于让位线时，那一截仍会露出内部行；
        // 裁掉之后收起态就只剩把手上沿，正好停在胶囊上方 12dp。
        Box(
            Modifier
                .fillMaxSize()
                .padding(bottom = navLift)
                .clipToBounds()
        ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(drawerH)
                .align(Alignment.BottomCenter)
                .graphicsLayer { translationY = offsetPx }
                // 四角同半径：底部不再贴边，下方要露出胶囊，做成悬浮面板才不会像被切掉
                .clip(RoundedCornerShape(26.dp))
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        dragged = true
                        offsetPx = (offsetPx + delta).coerceIn(0f, collapsedOffset)
                    },
                    onDragStarted = { dragged = false },
                    onDragStopped = {
                        // 整面可拖：上拉开 / 下拉近；松手按过半判定归位。
                        // 结束后必须把 dragged 复位——纯点按不会触发 onDragStarted，
                        // 不复位的话第一次拖拽之后把手的点按开合就永久失效
                        if (dragged) animateTo(if (offsetPx < collapsedOffset / 2) 0f else collapsedOffset)
                        dragged = false
                    }
                )
        ) {
            // 把手与底部玻璃底座同一材质：收起时它是唯一露出来的部分，
            // 纯白一块浮在照片上很突兀。但一旦拉开就不能再透 —— 32% 的遮罩压不住
            // 主页的「¥52.30」，半透明把手会把那行字映出来（实测可见）。
            // 所以透明度只在贴近收起阈值时才生效，6 次方让它很快收敛回实心白。
            val closedness =
                if (collapsedOffset > 0f) (offsetPx / collapsedOffset).coerceIn(0f, 1f) else 0f
            val handleAlpha = 1f - 0.16f * Math.pow(closedness.toDouble(), 6.0).toFloat()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(handleH)
                    // 跟着面板翻：深色下是一块深色把手，不再是一条白色发光的板
                    .background(
                        if (darkSheet) sheetPalette.surface.copy(alpha = handleAlpha)
                        else Color.White.copy(alpha = handleAlpha)
                    )
                    .clickable { if (!dragged) animateTo(if (isOpen) collapsedOffset else 0f) },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .width(38.dp)
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (darkSheet) Color(0x4DFFFFFF) else Color(0xFFC7C7CC))
                )
            }
            // 把手留在滚动区外：拖拽手势始终从把手起手，内容区只负责滚动
            Column(
                Modifier
                    .fillMaxWidth()
                    // weight 撑满把手以下的全部高度：verticalScroll 的容器高度是
                    // 跟着内容走的，内容不满时不会占满，白底就盖不到抽屉底部，
                    // 会从面板下沿漏出一条照片（180px 左右）
                    .weight(1f)
                    // 实色只留给内容区：半透明（试过 0.80 / 0.96）拉开时会透出
                    // 主页余额卡，「¥52.30」「已筛选…」和自己的行叠在一起，两套字互相干扰。
                    // 深色模式换成深色面板（见 sheetBg 的说明）
                    .background(sheetBg)
                    .verticalScroll(rememberScrollState())
            ) {
                // 探测行：雷达 + 「探测」标题左对齐一行；展开抽屉自动转三圈并触发扫描。
                // 触控热区给整行（48dp 下限）：雷达本体只有 22dp，瞄准它点太费眼——
                // 这条横带里点哪儿都算探测，雷达只是视觉锚点。
                // 行点击要同时 bump spinSignal：扫描由 onScanStart 发起，
                // 球的动画由 spinSignal 驱动——只发扫描不转球，就是「探测中了球不转」
                var bandSpinSignal by remember { mutableStateOf(0) }
                if (collapsedOffset - offsetPx > 120f) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                bandSpinSignal++
                                onScanStart()
                            }
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadarProbe(
                            scanning = viewModel.isScanning,
                            onProbeStart = onScanStart,
                            size = 22.dp,
                            autoSpinKey = openCount,
                            spinRequest = bandSpinSignal,
                            // 右边这行标题已经写了状态，雷达底下再挂一行会重复
                            showCaption = false,
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            if (viewModel.isScanning) "探测中…" else "探测附近设备",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Normal,
                            fontFamily = homeBody,
                            color = sheetInk
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        // 触控下限 48dp：文字仍是 12sp，只把可点高度撑够
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onOpenProject)
                        .padding(horizontal = 22.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("当前项目", fontSize = 12.sp, fontFamily = homeBody, color = sheetInkSecondary)
                    Text(viewModel.currentProjectName, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = sheetInk)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 22.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("趣智校园余额", fontSize = 12.sp, fontFamily = homeBody, color = sheetInkSecondary)
                    Text(balanceText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = sheetInk)
                }
                // 「我的设备」区：meta 汇总行 + 逐台行（热水器 + 最多两台洗衣机）。
                // 汇总行只在未绑定时是入口（点按去扫码）；只绑一台时点按直接开那台；
                // 多台时汇总行退化为说明，逐台入口在下面各行——
                // 每台都得一键点得到，不能只开「正在跑的那台」
                val heaterDevice = viewModel.boundHeater
                val heaterDeviceView = viewModel.boundHeaterView
                val washerBoundList = viewModel.boundWashers
                val deviceCount = washerBoundList.size + if (heaterDevice != null) 1 else 0
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(
                            enabled = deviceCount <= 1 ||
                                viewModel.activeWasherSession != null
                        ) {
                            // 正在跑：优先打开在跑的那台；否则开唯一的设备；都没有就去扫码
                            val target = viewModel.activeWasherSession?.device
                                ?: heaterDevice
                                ?: washerBoundList.firstOrNull()
                            if (target != null) {
                                viewModel.selectedDevice = target
                                viewModel.showDeviceDetail = true
                            } else {
                                onScanQr()
                            }
                        }
                        .padding(horizontal = 22.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 用户提供的洗衣机图标（Shoh2008 loader 改绘）：有进行中订单才转
                    WashingMachineLoader(
                        running = viewModel.activeWasherSession != null,
                        size = 34.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("我的设备", fontSize = 12.sp, fontFamily = homeBody, color = sheetInkSecondary, modifier = Modifier.weight(1f))
                    Text(
                        when {
                            viewModel.activeWasherSession != null -> "使用中 · ${viewModel.washerStageText.ifBlank { "运行中" }}"
                            deviceCount == 0 -> "未绑定 · 点按绑定"
                            deviceCount == 1 -> heaterDevice?.deviceName
                                ?: washerBoundList.first().deviceName
                            else -> {
                                val activeCount = washerBoundList.count {
                                    viewModel.boundWasherViews[it.snCode]?.isActive == true
                                } + if (heaterDeviceView?.isActive == true) 1 else 0
                                // 与余额卡摘要同一规矩：状态未知时不断言「均空闲」
                                val allKnown = washerBoundList.all {
                                    viewModel.boundWasherViews[it.snCode]?.known == true
                                } && (heaterDevice == null || heaterDeviceView?.known == true)
                                "已绑 $deviceCount 台" + when {
                                    activeCount > 0 -> " · $activeCount 台使用中"
                                    allKnown -> " · 均空闲"
                                    else -> ""
                                }
                            }
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = homeBody,
                        color = if (deviceCount == 0) sheetLink else sheetInk
                    )
                }
                // 多台时的逐台行：热水器在前、洗衣机在后，同一套列表语法。
                // 洗衣机状态小字复用首页卡片同一分档，两个入口说法一致
                if (deviceCount > 1) {
                    if (heaterDevice != null) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    viewModel.selectedDevice = heaterDevice
                                    viewModel.showDeviceDetail = true
                                }
                                .padding(start = 30.dp, top = 6.dp, end = 22.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_shower_line),
                                contentDescription = null,
                                tint = sheetInkSecondary,
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    heaterDevice.displayName,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = homeBody,
                                    color = sheetInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    heaterDeviceView?.statusLabel ?: "读取中…",
                                    fontSize = 11.sp,
                                    fontFamily = homeBody,
                                    color = sheetInkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text("›", fontSize = 15.sp, color = sheetChevron)
                        }
                    }
                    DrawerWasherRows(
                        devices = washerBoundList,
                        viewFor = { viewModel.boundWasherViews[it] },
                        updatedFor = { viewModel.boundWasherUpdatedAtMs[it] ?: 0L },
                        homeBody = homeBody,
                        ink = sheetInk,
                        inkSecondary = sheetInkSecondary,
                        chevron = sheetChevron,
                        onOpen = {
                            viewModel.selectedDevice = it
                            viewModel.showDeviceDetail = true
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .padding(horizontal = 22.dp)
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(if (darkSheet) Color(0x1FFFFFFF) else Color(0x14000000))
                )
                // ── 设备来源切换：「附近设备」（蓝牙扫描）/「洗衣房」（服务端楼层清单） ──
                // 学校没开通洗衣房接口时整段不出现；debug 预览不联网，同样不出现
                val showLaundry = !viewModel.previewFreezeBoundRefresh &&
                    (viewModel.laundryDevices.isNotEmpty() || !viewModel.laundryUnavailable)
                var listTab by rememberSaveable { mutableStateOf(0) }
                if (showLaundry) {
                    ListSegment(
                        labels = listOf("附近设备", "洗衣房"),
                        selected = listTab.coerceAtMost(1),
                        onSelect = { listTab = it },
                        inkSecondary = sheetInkSecondary,
                        homeBody = homeBody
                    )
                }
                if (showLaundry && listTab == 1) {
                    LaundryRoomSection(
                        viewModel = viewModel,
                        // 抽屉收着的时候不刷新、不走秒（页签选中状态保留，拉开即恢复）
                        active = isOpen,
                        homeBody = homeBody,
                        ink = sheetInk,
                        inkSecondary = sheetInkSecondary,
                        icon = sheetIcon,
                        chevron = sheetChevron,
                        onOpenDevice = { viewModel.openLaundryDevice(it) }
                    )
                } else {
                if (!hasScanPerm) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onScanStart)
                            .padding(horizontal = 22.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("🔍", fontSize = 15.sp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("开启扫描，发现附近设备", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = sheetInk)
                            Text("授予「附近的设备」权限即可开始", fontSize = 11.sp, color = sheetInkSecondary)
                        }
                    }
                }
                if (viewModel.isScanning) {
                    Row(
                        Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CubeSpinner(size = 15.dp)
                        Spacer(Modifier.width(9.dp))
                        Text("扫描中…", fontSize = 12.sp, fontFamily = homeBody, color = sheetInkSecondary)
                    }
                }
                if (hasScanPerm && devices.isEmpty() && !viewModel.isScanning) {
                    Text(
                        if (viewModel.hasBoundRoom) "未找到寝室内的热水器" else "未发现热水器",
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                        fontSize = 12.sp, color = sheetInkSecondary
                    )
                }
                devices.forEach { device ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenDevice(device) }
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(sheetPalette.surfaceTonal),
                            contentAlignment = Alignment.Center
                        ) {
                            DeviceGlyph(device.typeEmoji, emojiSize = 14.sp, iconSize = 18.dp, tint = sheetIcon)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.displayName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = sheetInk)
                            Text(device.signalText, fontSize = 10.sp, color = sheetInkSecondary)
                        }
                        Text("›", fontSize = 15.sp, color = sheetChevron)
                    }
                }
                if (lastDeviceLine != null && !viewModel.isScanning) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("↻", fontSize = 14.sp, color = sheetIcon)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("上次使用", fontSize = 12.sp, color = sheetInkSecondary)
                            Text(lastDeviceLine, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = sheetInk)
                        }
                    }
                }
                }
                // 底部呼吸位：84dp 的胶囊让位由外层裁切窗口处理，
                // 这里留一点就够，留多了会在可滚动后变成一屏空白
                Spacer(Modifier.height(20.dp))
            }
        }
        }
    }
}

/**
 * 「附近设备 / 洗衣房」分段控件：等宽两段，选中段强调色实底。
 * 外层 48dp 触控下限，段本体 36dp 高。
 */
@Composable
private fun ListSegment(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    inkSecondary: Color,
    homeBody: FontFamily
) {
    val palette = Design.palette
    Row(
        Modifier
            .padding(horizontal = 22.dp, vertical = 2.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceTonal)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) palette.accent else Color.Transparent)
                    .clickable { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    fontSize = 12.sp,
                    fontFamily = homeBody,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) inkOnFill(palette.accent, palette.accentInk) else inkSecondary
                )
            }
        }
    }
}

/**
 * 抽屉「我的设备」里绑定的洗衣机逐台行。图标 / 状态小字 / 进度条和首页卡片
 * （[P1BoundDevicesCard]）是同一套：洗鞋机画运动鞋、其余画滚筒（在洗才转），
 * 小字走 [BoundWasherState.cardSubline]，在洗时下面带一条已用进度——
 * 两个入口对同一台设备说法一致。
 *
 * 秒级时钟放在这一小段里：只有这段每秒重组，抽屉其余部分不动；
 * 全部空闲时不走秒。
 */
@Composable
private fun DrawerWasherRows(
    devices: List<DeviceInfo>,
    viewFor: (String) -> BoundWasherView?,
    updatedFor: (String) -> Long,
    homeBody: FontFamily,
    ink: Color,
    inkSecondary: Color,
    chevron: Color,
    onOpen: (DeviceInfo) -> Unit
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(devices.any { viewFor(it.snCode)?.isActive == true }) {
        if (devices.none { viewFor(it.snCode)?.isActive == true }) return@LaunchedEffect
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }
    devices.forEach { device ->
        val view = viewFor(device.snCode)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onOpen(device) }
                .padding(start = 30.dp, top = 6.dp, end = 22.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (device.isShoeWasher) {
                Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                    DeviceGlyph(device.typeEmoji, emojiSize = 15.sp, iconSize = 22.dp, tint = inkSecondary)
                }
            } else {
                WashingMachineLoader(
                    running = view?.isActive == true,
                    size = 26.dp,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    device.displayName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = homeBody,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    view?.let { BoundWasherState.cardSubline(it, updatedFor(device.snCode), nowMs) }
                        ?: "读取中…",
                    fontSize = 11.sp,
                    fontFamily = homeBody,
                    // 故障用固定的浅红：明暗两套抽屉上都读得出来（与首页卡片同一个值）
                    color = if (view?.isFault == true) Color(0xFFFF8A80) else inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val v = view
                if (v != null && v.isActive) {
                    val fraction = BoundWasherState.progress(v, updatedFor(device.snCode), nowMs)
                    if (fraction > 0.01f) {
                        ProgressTrack(fraction = fraction, modifier = Modifier.padding(top = 5.dp))
                    }
                }
            }
            Text("›", fontSize = 15.sp, color = chevron)
        }
    }
}

/**
 * 首页「我的设备」卡片：自动检测的热水器一行 + 绑定的洗衣机逐行（最多两台）。
 *
 * 热水器不设绑定入口——绑定寝室后扫描到同寝室那台会自动认领（见
 * `MainViewModel.detectBoundHeater`）；洗衣机仍是手动绑定。两者共用一行
 * 「图标 + 名称/状态 + ›」的列表语法，用户不用学第二种读法。
 *
 * 材质与余额卡同一套霜玻璃（0.72 白 + 0.55 白描边 + 20dp 圆角）。
 * 洗衣机的状态在两次服务端刷新之间用本地倒数续走：卡片层每秒跳一次时钟，
 * 每行用 [BoundWasherState.cardSubline] 现算文案；热水器只展示服务端事实
 * （空闲 / 使用中 · 他人订单 / 使用中 · 我的订单），没有剩余秒就不编。
 */
@Composable
private fun P1BoundDevicesCard(
    heater: DeviceInfo?,
    heaterView: BoundHeaterView?,
    devices: List<DeviceInfo>,
    viewFor: (String) -> BoundWasherView?,
    updatedFor: (String) -> Long,
    cardInk: Color,
    cardInkSub: Color,
    homeBody: FontFamily,
    onOpenDevice: (DeviceInfo) -> Unit
) {
    val total = devices.size + if (heater != null) 1 else 0
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }
    // 与余额卡同一套玻璃材质：暗色模式换暗玻璃（frostBg 的说明见 MainScreen 顶部）
    val frostDark = Design.palette.isDark
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (frostDark) Color(0x9E000000) else Color.White.copy(alpha = 0.72f))
            .border(1.dp, if (frostDark) Color(0x33FFFFFF) else Color.White.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF34C759))
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "我的设备 · $total 台",
                    fontSize = 10.sp,
                    fontFamily = homeBody,
                    color = cardInkSub
                )
            }
            // 热水器行：矢量花洒图标 + 服务端状态（空闲/使用中·他人/使用中·我的）。
            // 没有剩余秒数可给——queryUsing 不返回剩余时间，就不编倒计时
            if (heater != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onOpenDevice(heater) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 线稿花洒（ic_shower_line）：填充插画版缩到行内尺寸会糊成一团黑，
                    // 线稿在 28dp 和右侧两行文字的灰度/粗细都合得上
                    Icon(
                        painter = painterResource(R.drawable.ic_shower_line),
                        contentDescription = null,
                        tint = cardInk,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            heater.displayName,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = homeBody,
                            color = cardInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            heaterView?.statusLabel ?: "读取中…",
                            fontSize = 11.sp,
                            fontFamily = homeBody,
                            color = cardInkSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        "›",
                        fontSize = 16.sp,
                        color = if (frostDark) Color(0x80F5F5F7) else Color(0x661D1D1F)
                    )
                }
            }
            devices.forEachIndexed { index, device ->
                if (index > 0 || heater != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(if (frostDark) Color(0x1FFFFFFF) else Color(0x14000000))
                    )
                }
                val view = viewFor(device.snCode)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onOpenDevice(device) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 正在洗的那台才转：动画本身就是「在跑」的信号，不用再加色点。
                    // 洗鞋机不画滚筒——用运动鞋图标，和洗衣机区分开
                    if (device.isShoeWasher) {
                        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                            DeviceGlyph(device.typeEmoji, emojiSize = 16.sp, iconSize = 24.dp, tint = cardInk)
                        }
                    } else {
                        WashingMachineLoader(running = view?.isActive == true, size = 28.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            device.displayName,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = homeBody,
                            color = cardInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            view?.let {
                                BoundWasherState.cardSubline(it, updatedFor(device.snCode), nowMs)
                            } ?: "读取中…",
                            fontSize = 11.sp,
                            fontFamily = homeBody,
                            // 故障用固定的浅红：两种玻璃卡面（白霜 / 暗玻璃）上都读得出来
                            color = if (view?.isFault == true) Color(0xFFFF8A80) else cardInkSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // 进度条：已用 / 模式总时长。在洗的时候才画，空闲行高度不变
                        val v = view
                        if (v != null && v.isActive) {
                            val fraction = BoundWasherState.progress(v, updatedFor(device.snCode), nowMs)
                            if (fraction > 0.01f) {
                                ProgressTrack(fraction = fraction, modifier = Modifier.padding(top = 5.dp))
                            }
                        }
                    }
                    Text("›", fontSize = 16.sp, color = if (frostDark) Color(0x80F5F5F7) else Color(0x661D1D1F))
                }
            }
        }
    }
}

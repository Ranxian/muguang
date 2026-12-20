package io.github.ranxian.muguang.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ranxian.muguang.data.BoundWasherState
import io.github.ranxian.muguang.model.LaundryDevice
import io.github.ranxian.muguang.ui.design.CubeSpinner
import io.github.ranxian.muguang.ui.design.Design
import io.github.ranxian.muguang.ui.theme.inkOnFill
import kotlinx.coroutines.delay

/**
 * 抽屉里的「洗衣房」：按楼栋 / 楼层列出全部洗衣类设备。
 *
 * 「附近设备」靠蓝牙扫描，只能发现站在旁边、还得过了寝室筛选的那几台；洗鞋机在楼层
 * 公共区、隔壁层的洗衣机更扫不到。这里是服务端清单，不看距离，新装的设备服务端
 * 一登记就能看到，每台都带机器自己的状态（空闲 / 洗涤中 / 漂洗中 / 脱水中 / 故障 / 排队）。
 *
 * 只在页签选中**且抽屉拉开**时工作：15 秒一轮的刷新和秒级时钟都跟着可见性走，
 * 切回「附近设备」或把抽屉收起来就停——不然抽屉收着的时候还在后台一直打接口。
 */
@Composable
fun LaundryRoomSection(
    viewModel: MainViewModel,
    active: Boolean,
    homeBody: FontFamily,
    ink: Color,
    inkSecondary: Color,
    icon: Color,
    chevron: Color,
    onOpenDevice: (LaundryDevice) -> Unit
) {
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        viewModel.loadLaundryRoom()
        while (true) {
            delay(15_000)
            viewModel.loadLaundryRoom()
        }
    }
    // 一个秒级时钟给所有绑定行续走「已用 / 剩余」，顺便刷新「N 秒前更新」
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }

    val buildings = viewModel.washBuildings
    val floors = viewModel.selectedWashBuildingId?.let { viewModel.washFloors[it] }.orEmpty()
    val devices = viewModel.laundryDevices
    val floorLabel = floors.firstOrNull { it.floorId == viewModel.selectedWashFloorId }?.label.orEmpty()

    if (buildings.size > 1) {
        ChipRow(
            items = buildings.map { it.buildingId to (it.buildingName ?: "") },
            selected = viewModel.selectedWashBuildingId,
            onSelect = { viewModel.selectWashBuilding(it) },
            inkSecondary = inkSecondary,
            homeBody = homeBody
        )
    }
    if (floors.size > 1) {
        ChipRow(
            items = floors.map { it.floorId to it.label },
            selected = viewModel.selectedWashFloorId,
            onSelect = { viewModel.selectWashFloor(it) },
            inkSecondary = inkSecondary,
            homeBody = homeBody
        )
    }

    // 汇总行：几台 / 几台空闲，一眼判断这层值不值得去
    val freeCount = devices.count { !it.isBusy && !it.isFault }
    val faultCount = devices.count { it.isFault }
    if (devices.isNotEmpty()) {
        val ageSec = ((nowMs - viewModel.laundryUpdatedAtMs) / 1000L).coerceAtLeast(0L)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                buildString {
                    if (floorLabel.isNotBlank()) append("$floorLabel · ")
                    append("${devices.size} 台 · $freeCount 台空闲")
                    if (faultCount > 0) append(" · $faultCount 台故障")
                },
                fontSize = 11.sp, fontFamily = homeBody, color = inkSecondary
            )
            Text("${ageSec}s 前更新", fontSize = 10.sp, fontFamily = homeBody, color = inkSecondary)
        }
    } else if (viewModel.laundryLoading) {
        Row(
            Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CubeSpinner(size = 15.dp)
            Spacer(Modifier.width(9.dp))
            Text("读取洗衣房…", fontSize = 12.sp, fontFamily = homeBody, color = inkSecondary)
        }
    } else if (viewModel.laundryLoadFailed) {
        // 没拉到不等于「没有设备」：说清楚是没拿到，抽屉开着每 15 秒会自动重试
        Text(
            "洗衣房清单没拉到，稍后自动重试",
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
            fontSize = 12.sp, fontFamily = homeBody, color = inkSecondary
        )
    } else if (!viewModel.laundryUnavailable) {
        Text(
            "这一层没有登记洗衣设备",
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
            fontSize = 12.sp, fontFamily = homeBody, color = inkSecondary
        )
    }

    devices.forEach { item ->
        // 绑定关系按 SN 认；清单里没有 SN（设备信息还没查过）时按 MAC 再对一次
        val boundDevice = viewModel.boundWasherForMac(item.macAddress)
        val boundView = boundDevice?.let { viewModel.boundWasherViews[it.snCode] }
        val updatedAt = boundDevice?.let { viewModel.boundWasherUpdatedAtMs[it.snCode] ?: 0L } ?: 0L
        LaundryDeviceRow(
            item = item,
            name = item.displayName,
            subline = boundView
                ?.let { BoundWasherState.cardSubline(it, updatedAt, nowMs) }
                ?: item.statusLine,
            sublineColor = if (boundView != null) inkSecondary else laundryStatusColor(item),
            progress = boundView?.let { BoundWasherState.progress(it, updatedAt, nowMs) },
            bound = boundDevice != null,
            ink = ink,
            inkSecondary = inkSecondary,
            icon = icon,
            chevron = chevron,
            homeBody = homeBody,
            onClick = { onOpenDevice(item) }
        )
    }
}

/** 楼栋 / 楼层切换的胶囊行：横向可滚动，选中的那颗用强调色实底 */
@Composable
private fun ChipRow(
    items: List<Pair<Long, String>>,
    selected: Long?,
    onSelect: (Long) -> Unit,
    inkSecondary: Color,
    homeBody: FontFamily
) {
    val palette = Design.palette
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items.forEach { (id, label) ->
            val active = id == selected
            // 外层撑到 48dp 触控下限，胶囊本体 32dp 高
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clickable { onSelect(id) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    fontSize = 12.sp,
                    fontFamily = homeBody,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) inkOnFill(palette.accent, palette.accentInk) else inkSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) palette.accent else palette.surfaceTonal)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun LaundryDeviceRow(
    item: LaundryDevice,
    name: String,
    subline: String,
    sublineColor: Color,
    progress: Float?,
    bound: Boolean,
    ink: Color,
    inkSecondary: Color,
    icon: Color,
    chevron: Color,
    homeBody: FontFamily,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Design.palette.surfaceTonal),
            contentAlignment = Alignment.Center
        ) {
            DeviceGlyph(item.typeEmoji, emojiSize = 14.sp, iconSize = 18.dp, tint = icon)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = homeBody,
                color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                subline, fontSize = 11.sp, fontFamily = homeBody, color = sublineColor,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            val f = progress
            if (f != null && f > 0.01f) {
                ProgressTrack(fraction = f, modifier = Modifier.padding(top = 5.dp))
            }
        }
        if (bound) {
            Spacer(Modifier.width(8.dp))
            Text("已绑定", fontSize = 10.sp, fontFamily = homeBody, color = inkSecondary)
        }
        Spacer(Modifier.width(4.dp))
        Text("›", fontSize = 15.sp, color = chevron)
    }
}

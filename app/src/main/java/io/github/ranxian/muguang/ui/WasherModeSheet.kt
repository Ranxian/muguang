package io.github.ranxian.muguang.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ranxian.muguang.model.DeviceInfo
import io.github.ranxian.muguang.model.WasherMode
import io.github.ranxian.muguang.ui.design.Design
import io.github.ranxian.muguang.ui.design.PressButton
import io.github.ranxian.muguang.ui.design.controlShape
import io.github.ranxian.muguang.ui.theme.inkOnFill
import io.github.ranxian.muguang.utils.MoneyFormat

/**
 * 选洗衣模式：贴底 sheet，和设备面板是同一层、同一套写法。
 *
 * 以前是居中的 AlertDialog：点「选择模式开始」后面板收起、正中间再弹一个框，确认按钮
 * 是右下角一颗小字——每启动一次洗衣机都要在两种容器之间跳，主操作还够不着拇指。
 * 现在是从底部升起来的列表 + 通栏「启动」按钮，按钮上直接写着这一档多少钱、洗多久，
 * 按下去之前就知道会扣多少。AlertDialog 会新开窗口，把本 App 藏起来的系统导航条带回来；
 * 窗口内的 sheet 没有这个问题（同 [DeviceSheetOverlay]）。
 */
@Composable
fun WasherModeSheet(
    visible: Boolean,
    device: DeviceInfo,
    modes: List<WasherMode>,
    loading: Boolean,
    busyText: String,
    onStart: (WasherMode) -> Unit,
    onDismiss: () -> Unit
) {
    // 选中项按 typeId 记：模式表换了一批（重新拉取 / 换了设备）时，不在表里的旧选择要清掉
    var selectedType by remember(device.snCode) { mutableStateOf<Int?>(null) }
    val selected = modes.firstOrNull { it.typeId == selectedType } ?: modes.firstOrNull()
    LaunchedEffect(modes) {
        if (selectedType == null || modes.none { it.typeId == selectedType }) {
            selectedType = modes.firstOrNull()?.typeId
        }
    }

    DeviceSheetOverlay(visible = visible, onDismiss = { if (!loading) onDismiss() }) {
        val p = Design.palette
        // 启动请求已经发出去时不让再点：重复下单就是重复扣预扣
        val locked = loading

        Column(Modifier.fillMaxWidth()) {
            // 类型词跟设备走：洗鞋机不写「洗衣」
            Text(
                "选择${device.laundryTypeName}模式",
                style = Design.type.title, color = p.ink
            )
            Spacer(Modifier.height(2.dp))
            Text(device.displayName, style = Design.type.caption, color = p.inkMuted)
        }
        Spacer(Modifier.height(14.dp))

        if (modes.isEmpty()) {
            // 模式表还没回来（或这所学校没配模式）：给按钮上方留一块稳定的占位，
            // 表回来时列表从同一个位置展开，sheet 不会先矮一下再长高
            Row(
                Modifier.fillMaxWidth().heightIn(min = 96.dp).padding(vertical = 20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = p.accent)
                Spacer(Modifier.width(12.dp))
                Text(busyText, style = Design.type.body, color = p.inkMuted)
            }
        } else {
            // 模式表就几档，普通 Column 即可——sheet 整体可滚动，里面不能再嵌 LazyColumn
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                modes.forEach { mode ->
                    ModeRow(
                        mode = mode,
                        checked = mode.typeId == selected?.typeId,
                        enabled = !locked,
                        onSelect = { selectedType = mode.typeId }
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        val accent = p.accent
        PressButton(
            onClick = { selected?.takeIf { !locked }?.let(onStart) },
            enabled = !locked && selected != null,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = controlShape(),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = inkOnFill(accent, p.accentInk),
                disabledContainerColor = p.surfaceSunken,
                disabledContentColor = p.inkMuted
            )
        ) {
            if (locked) {
                CircularProgressIndicator(
                    Modifier.size(18.dp), strokeWidth = 2.dp, color = p.inkMuted
                )
                Spacer(Modifier.width(10.dp))
                Text(busyText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            } else {
                Text(
                    buildString {
                        append("启动")
                        selected?.let { mode ->
                            append(" · " + MoneyFormat.withSymbol(mode.priceYuan))
                            if (mode.durationMinutes > 0) append(" · 约 ${mode.durationMinutes} 分钟")
                        }
                    },
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "启动后请到机器上按下启动键，订单从下单时刻开始计时",
            modifier = Modifier.fillMaxWidth(),
            style = Design.type.caption, color = p.inkMuted, textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ModeRow(
    mode: WasherMode,
    checked: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit
) {
    val p = Design.palette
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(controlShape())
            .clickable(enabled = enabled, onClick = onSelect),
        shape = controlShape(),
        color = if (checked) p.accent.copy(alpha = 0.10f) else p.surfaceSunken,
        border = if (checked) BorderStroke(1.dp, p.accent) else null
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (checked) p.accent else Color.Transparent)
                    .border(1.5.dp, if (checked) p.accent else p.inkMuted, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (checked) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(inkOnFill(p.accent, p.accentInk))
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    mode.displayName,
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.ink
                )
                val detail = buildList {
                    if (mode.durationMinutes > 0) add("约 ${mode.durationMinutes} 分钟")
                    mode.descname?.takeIf { it.isNotBlank() }?.let { add(it.trim()) }
                }
                if (detail.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(detail.joinToString(" · "), fontSize = 12.sp, color = p.inkMuted)
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                MoneyFormat.withSymbol(mode.priceYuan),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.ink,
                textAlign = TextAlign.End
            )
        }
    }
}

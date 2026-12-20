package io.github.ranxian.muguang.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ranxian.muguang.data.BoundWasherView
import io.github.ranxian.muguang.model.DeviceInfo
import io.github.ranxian.muguang.model.WasherMode
import io.github.ranxian.muguang.ui.design.AmbientGlow
import io.github.ranxian.muguang.ui.design.Design
import io.github.ranxian.muguang.ui.design.GlowAlignment
import io.github.ranxian.muguang.ui.design.SurfaceCard
import io.github.ranxian.muguang.ui.theme.AppColors
import io.github.ranxian.muguang.utils.MoneyFormat

/**
 * 洗衣机 / 洗鞋机运行页（本机下的单）。
 *
 * 重心是时间块（阶段 / 已用 / 剩余 / 预计几点结束），和首页卡片、设备面板共用
 * [LaundryTimeBlock]——三处口径一致，在哪个入口看到的都是同一组数。
 * 图标、标题、状态词按设备类型走（洗鞋机不写「洗衣机 · 运行中」）。
 *
 * @param stageName 机器自己的阶段（洗涤中 / 漂洗中 / 脱水中；来自楼层设备清单），空 = 没拿到。
 *   只在没有 [panel] 时用来点亮阶段带
 * @param panel 本单的状态快照（带机器阶段 / 等待启动，两次刷新之间每秒续走）。
 *   null = 还没有，用本机计时的两个秒数
 */
@Composable
fun WasherScreen(
    device: DeviceInfo,
    mode: WasherMode,
    stageText: String,
    elapsedSec: Int,
    remainingSec: Int,
    onMinimizeClick: () -> Unit,
    stageName: String = "",
    panel: WasherPanelState? = null
) {
    BackHandler(onBack = onMinimizeClick)

    // 洗衣机原来是紫色渐变，换成令牌底色后由光晕提供氛围；
    // 运行中给一张带 glow 的卡片，让「正在跑」这件事在视觉上比首页更亮一档
    Box(Modifier.fillMaxSize().background(Design.palette.canvas)) {
        AmbientGlow(
            tokens = Design.motion.glow,
            modifier = Modifier.fillMaxWidth().height(340.dp),
            alignment = GlowAlignment.Top
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 设备头像：单色矢量（有图的类型）压在 sunken 圆底上，和首页 / 使用页同一套画法；
            // 没有矢量图的类型仍然回退画原 emoji
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .clip(CircleShape)
                    .background(Design.palette.surfaceSunken),
                contentAlignment = Alignment.Center
            ) {
                DeviceGlyph(device.typeEmoji, emojiSize = 56.sp, iconSize = 58.dp, tint = Design.palette.accent)
            }
            Spacer(Modifier.height(10.dp))
            // 类型词跟设备走：洗鞋机不写「洗衣机」
            Text(
                "${device.typeName} · 运行中",
                fontSize = 15.sp,
                color = AppColors.TextSecondary
            )
            Spacer(Modifier.height(6.dp))
            // ⚠️ 必须显式给颜色：外层只是普通 Box，没有 Material 的 Surface 提供
            // LocalContentColor，默认是纯黑；终端风格画布 #0B1013 上黑字只有 1.1:1。
            Text(device.displayName, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                color = Design.palette.ink, textAlign = TextAlign.Center)

            Spacer(Modifier.height(20.dp))

            SurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                glow = true,
                contentPadding = 18.dp
            ) {
                Text(mode.displayName, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Design.palette.ink)
                Spacer(Modifier.height(12.dp))
                // 有三路状态就用它（带机器阶段 / 等待启动）；没有就用本机每秒数出来的两个秒数
                val snapshot = panel
                if (snapshot != null) {
                    LaundryTimeBlock(view = snapshot.view, updatedAtMs = snapshot.updatedAtMs, compact = true)
                } else {
                    LaundryTimeBlock(
                        view = BoundWasherView(
                            statusLabel = "使用中",
                            stageText = stageText,
                            remainingSec = remainingSec,
                            isActive = true,
                            isOwner = true,
                            known = true,
                            modeName = mode.displayName,
                            stageName = stageName,
                            elapsedSec = elapsedSec,
                            totalSec = elapsedSec + remainingSec
                        ),
                        updatedAtMs = 0L,
                        compact = true
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "预扣 ${MoneyFormat.withSymbol(device.withholdMoney)}",
                    fontSize = 13.sp,
                    color = Design.palette.inkMuted
                )
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "返回首页不会结束订单",
                fontSize = 12.sp,
                color = AppColors.TextSecondary,
                textAlign = TextAlign.Center
            )
        }

        IconButton(
            onClick = onMinimizeClick,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回首页（不停止设备）",
                tint = AppColors.TextPrimary
            )
        }
    }
}

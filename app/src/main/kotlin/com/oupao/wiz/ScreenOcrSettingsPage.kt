package com.oupao.wiz

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.Footer
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind

/** 自创识屏子页的 page id（功能根页底部「识屏设置」入口 / CouiShell.isSubPage 都认它）。 */
internal const val SCREEN_OCR_PAGE = 17

/**
 * 自创识屏设置子页：长按手势（单指弹胶囊 / 双指直接识屏）与精确图片框（无障碍）。
 * 总开关仍在功能根页底部「欧泡自创识屏」；本轮按用户要求把这两个选项从根页移到这里。
 */
@Composable
internal fun ScreenOcrSettingsPage(onBack: () -> Unit) {
    val colors = rememberPageColors()
    val scroll = PageScroll.of("screenocr")
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(Cfg.ownScreenOcr()) }
    var single by remember { mutableStateOf(Cfg.ocrSingleFinger()) }

    // 无障碍服务开关在系统设置里，用户去开完返回本页（ON_RESUME）时刷新一次状态摘要
    val owner = LocalLifecycleOwner.current
    var rev by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) rev++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val a11yOn = remember(rev) { AccessibilityImageBounds.isEnabled(ctx) }

    PageScaffold(
        title = "识屏",
        scroll = scroll,
        onBack = onBack,
        intro = "长按手势与精确图片框（无障碍）",
    ) {
        CouiCard(title = "识屏") {
            CouiSwitchRow(
                title = "欧泡识屏",
                summary = "抓屏识别当前页面的文字、链接与二维码",
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    Cfg.save(Cfg.K_OWN_SCREEN_OCR, it)
                    Cfg.push()
                },
            )
        }
        CouiCard(title = "长按手势") {
            CouiSwitchRow(
                title = "单指长按弹识别胶囊",
                summary = if (single) {
                    "当前：单指长按 → 弹出 识屏 / 识曲 / 识图 / 识视频 胶囊"
                } else {
                    "当前：双指长按 → 直接识屏；打开本项切换为单指长按弹胶囊"
                },
                checked = single,
                onCheckedChange = {
                    single = it
                    Cfg.save(Cfg.K_OCR_ONE_FINGER, it)
                    Cfg.push()
                },
            )
        }
        CouiCard(title = "图片框") {
            Item(
                icon = { CouiIcon(CouiIcons.Filled.Accessibility, colors.accent, 26.dp) },
                iconSize = 30.dp,
                summary = {
                    CouiText(
                        if (a11yOn) "已开启：按 ImageView 真坐标框选"
                        else "未开启：点此去系统无障碍开启，未开时用像素检测",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary,
                        maxLines = 2,
                    )
                },
                trailing = { CouiIcon(CouiIcons.Filled.Next, colors.disabled, 18.dp) },
                onClick = { AccessibilityImageBounds.openSettings(ctx) },
            ) {
                CouiText("精确图片框（无障碍）", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }
        Footer(text = "两项都受功能根页底部「欧泡识屏」总开关控制；单指与双指长按二选一生效。")
    }
}

package com.oupao.wiz

import android.graphics.Color
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import kotlin.math.roundToInt

/**
 * 「气泡颜色」子页（从功能页「通知气泡」下方进入；只有入口选项，无开关）。
 *
 * 存储：
 *  - [Cfg.K_BUB_COLOR]："default"（原粉玻璃）或 "#RRGGBB"
 *  - [Cfg.K_BUB_TEXT_COLOR]："auto" / "black" / "white"
 * 两个键都在 Cfg.STR_KEYS 里，保存后会同步到 system_server 的气泡绘制。
 */
private val PRESET_BUB_COLORS = listOf(
    Triple("樱花粉", 0xFFFFD8DD.toInt(), "default"),
    Triple("冰川蓝", 0xFFBFE3FF.toInt(), "#BFE3FF"),
    Triple("薄荷绿", 0xFFC4F2D8.toInt(), "#C4F2D8"),
    Triple("柠檬黄", 0xFFFFF0B8.toInt(), "#FFF0B8"),
    Triple("丁香紫", 0xFFE4D5FF.toInt(), "#E4D5FF"),
    Triple("蜜桃橙", 0xFFFFD8BE.toInt(), "#FFD8BE"),
    Triple("晴空青", 0xFFC2F0F2.toInt(), "#C2F0F2"),
    Triple("奶白瓷", 0xFFF2F2F0.toInt(), "#F2F2F0"),
    Triple("曜石黑", 0xFF3A3D46.toInt(), "#3A3D46"),
    Triple("深海蓝", 0xFF2C5C99.toInt(), "#2C5C99"),
    Triple("翡翠绿", 0xFF2E8B6E.toInt(), "#2E8B6E"),
    Triple("胭脂红", 0xFFC94A5A.toInt(), "#C94A5A"),
)

/** 文字颜色预设（「自动」单独放在列表上方） */
private val PRESET_TEXT_COLORS = listOf(
    Triple("纯黑", 0xFF000000.toInt(), "#000000"),
    Triple("纯白", 0xFFFFFFFF.toInt(), "#FFFFFF"),
    Triple("深灰", 0xFF333333.toInt(), "#333333"),
    Triple("墨蓝", 0xFF1E5AA8.toInt(), "#1E5AA8"),
    Triple("深粉", 0xFFC23550.toInt(), "#C23550"),
    Triple("酒红", 0xFF8E2430.toInt(), "#8E2430"),
    Triple("焦糖", 0xFFA85B1E.toInt(), "#A85B1E"),
    Triple("墨绿", 0xFF1F7A52.toInt(), "#1F7A52"),
    Triple("藏青", 0xFF2B3E6E.toInt(), "#2B3E6E"),
    Triple("薰紫", 0xFF6B3FA0.toInt(), "#6B3FA0"),
    Triple("奶白", 0xFFF5F5F0.toInt(), "#F5F5F0"),
    Triple("浅金", 0xFFF2C97A.toInt(), "#F2C97A"),
)

@Composable
internal fun BubColorPage(onBack: () -> Unit) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val scroll = rememberScrollState()
    var tab by remember { mutableStateOf(0) }   // 0=气泡颜色，1=文字颜色
    var customHex by remember {
        mutableStateOf(
            Cfg.bubCustomColorInt()?.let { String.format("#%06X", it and 0xFFFFFF) } ?: "default"
        )
    }
    var textRaw by remember {
        mutableStateOf(Cfg.bubTextColorRaw().let { r -> when (r.lowercase()) { "black" -> "#000000"; "white" -> "#FFFFFF"; else -> r } })
    }

    fun saveColor(value: String) {
        customHex = value
        // saveStr 已同步写远程 prefs 并发单键 STR 广播，无需全量 push()
        Cfg.saveStr(Cfg.K_BUB_COLOR, value)
    }

    fun saveTextColor(value: String) {
        textRaw = value
        Cfg.saveStr(Cfg.K_BUB_TEXT_COLOR, value)
    }

    val previewCustom = customHex.takeIf { it.matches(Regex("^#[0-9A-Fa-f]{6}$")) }
        ?.let { runCatching { Color.parseColor(it) }.getOrNull() }
    val previewRgb = previewCustom ?: 0xFFFFDEE1.toInt()
    val lum = 0.299f * Color.red(previewRgb) / 255f +
        0.587f * Color.green(previewRgb) / 255f +
        0.114f * Color.blue(previewRgb) / 255f
    val autoTextRgb = if (previewCustom != null && lum < 0.52f) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    val textCustom = if (textRaw.equals("auto", true)) null
        else textRaw.takeIf { it.matches(Regex("^#[0-9A-Fa-f]{6}$")) }?.let { runCatching { Color.parseColor(it) }.getOrNull() }
    val previewTextColor = textCustom ?: autoTextRgb

    PageScaffold(
        title = "气泡颜色",
        scroll = scroll,
        onBack = onBack,
        intro = "顶部切换要调整的部分，修改后立即作用于新显示的气泡。",
    ) {
        // 顶部切换：气泡颜色 / 文字颜色
        CouiCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                SegmentedControl(
                    modifier = Modifier.fillMaxWidth(),
                    labels = listOf("气泡颜色", "文字颜色"),
                    selectedIndex = tab,
                    onSelected = { tab = it },
                    dark = dark,
                    commitOnRelease = true,
                )
            }
        }

        CouiCard(title = "预览") {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BubPreviewBubble(previewRgb, previewCustom != null, previewTextColor)
            }
        }

        if (tab == 0) {
            CouiCard(title = "推荐配色", footer = "「樱花粉」为默认配色，恢复原来的粉玻璃效果。") {
                PresetGrid(
                    items = PRESET_BUB_COLORS,
                    selectedCode = if (previewCustom != null) String.format("#%06X", previewCustom and 0xFFFFFF) else "default",
                    onPick = { saveColor(it) },
                )
            }
            CouiCard(title = "自定义玻璃颜色") {
                key(0) {
                    ColorPaletteEditor(
                        currentArgb = previewCustom ?: 0xFFFFDEE1.toInt(),
                        isDefaultActive = previewCustom == null,
                        defaultTip = "当前使用默认樱花粉，调色板任意改动后即切换为自定义色。",
                        resetLabel = "恢复默认",
                        onCommit = { argb -> saveColor(String.format("#%06X", argb and 0xFFFFFF)) },
                        onReset = { saveColor("default") },
                    )
                }
            }
        } else {
            CouiCard(
                title = "文字配色",
                footer = "「自动」会按玻璃底色深浅自动选黑字或白字。",
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                    val autoSel = textRaw.equals("auto", true)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (autoSel) colors.accent.copy(alpha = 0.12f)
                                else colors.summary.copy(alpha = 0.06f)
                            )
                            .clickable { saveTextColor("auto") }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CouiText(
                            "自动适配（按底色深浅自动黑 / 白字）",
                            kind = CouiTextKind.ItemSummary,
                            color = if (autoSel) colors.accent else colors.title,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    PresetGrid(
                        items = PRESET_TEXT_COLORS,
                        selectedCode = textCustom?.let { String.format("#%06X", it and 0xFFFFFF) } ?: "",
                        onPick = { saveTextColor(it) },
                    )
                }
            }
            CouiCard(title = "自定义文字颜色") {
                key(1) {
                    ColorPaletteEditor(
                        currentArgb = previewTextColor,
                        isDefaultActive = textCustom == null,
                        defaultTip = "当前为「自动」文字色；调色板任意改动即固定为你选的颜色。",
                        resetLabel = "恢复自动",
                        onCommit = { argb -> saveTextColor(String.format("#%06X", argb and 0xFFFFFF)) },
                        onReset = { saveTextColor("auto") },
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetGrid(
    items: List<Triple<String, Int, String>>,
    selectedCode: String,
    onPick: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        items.chunked(4).forEachIndexed { rowIdx, rowItems ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { (name, argb, code) ->
                    val selected = code.equals(selectedCode, ignoreCase = true)
                    PresetSwatch(
                        label = name,
                        argb = argb,
                        selected = selected,
                        modifier = Modifier.weight(1f),
                        onClick = { onPick(code) },
                    )
                }
                repeat(4 - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
            if (rowIdx < items.chunked(4).lastIndex) Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun PresetSwatch(
    label: String,
    argb: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = rememberPageColors()
    val darkDot = 0.299 * Color.red(argb) + 0.587 * Color.green(argb) + 0.114 * Color.blue(argb) < 130
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(ComposeColor(argb).copy(alpha = 0.94f))
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) colors.accent else colors.divider,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier.size(10.dp).clip(CircleShape)
                        .background(if (darkDot) ComposeColor.White else ComposeColor(0xFF333333))
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        CouiText(
            label,
            kind = CouiTextKind.ItemSummary,
            color = if (selected) colors.accent else colors.title,
            maxLines = 1,
        )
    }
}

/** 与 Bub.kt 的玻璃泡三层结构同口径的预览：标准胶囊（两端正圆+两直边），尺寸按 dp/sp 换算 */
@Composable
private fun BubPreviewBubble(baseArgb: Int, isCustom: Boolean, textColor: Int) {
    fun mixRgb(a: Int, b: Int, f: Float): Int {
        val ch = { x: Int, y: Int -> (x + (y - x) * f).roundToInt().coerceIn(0, 255) }
        return Color.rgb(
            ch(Color.red(a), Color.red(b)),
            ch(Color.green(a), Color.green(b)),
            ch(Color.blue(a), Color.blue(b)),
        )
    }
    val topRgb = if (isCustom) mixRgb(baseArgb, 0xFFFFFF.toInt(), 0.20f) else 0xFFFFDEE1.toInt()
    val botRgb = if (isCustom) mixRgb(baseArgb, 0xFFFFFF.toInt(), 0.05f) else 0xFFFFC3C9.toInt()
    val fillTop = ComposeColor(topRgb).copy(alpha = 0xEE / 255f)
    val fillBot = ComposeColor(botRgb).copy(alpha = 0xE8 / 255f)
    val iconBg = ComposeColor(0xFF62B5F0)
    val textPx = with(LocalDensity.current) { 14.sp.toPx() }
    val label = if (isCustom) String.format("#%06X", baseArgb and 0xFFFFFF) else "默认粉"

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.width(230.dp).height(56.dp)) {
            val rPx = 22.dp.toPx()
            val barR = 21.dp.toPx()      // 展开后上下略收 1dp（与 Bub.kt barInset=2dp 口径一致，两端圆盖同半径）
            val iconRPx = 15.dp.toPx()
            val iconGapPx = 6.dp.toPx()
            val padEndPx = 10.dp.toPx()
            val iconStartX = barR        // 圆盖内圆心（距左缘 barR）
            val textX = iconStartX + iconRPx + iconGapPx
            val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = textColor
                textSize = textPx
                isFakeBoldText = true
            }
            val tw = tp.measureText("预览气泡文字")
            // 胶囊总宽刚好包住图标 + 间距 + 文字 + 右内边距，右端圆心到图标圆心 = textW + iconRPx + gap + padEnd - iconRPx
            val capsuleW = iconStartX * 2 + iconRPx * 2 + iconGapPx + tw + padEndPx - iconRPx
            val left = (size.width - capsuleW) / 2f
            val top = (size.height - barR * 2) / 2f
            val corner = androidx.compose.ui.geometry.CornerRadius(barR, barR)

            drawRoundRect(
                brush = Brush.verticalGradient(listOf(fillTop, fillBot), startY = top, endY = top + barR * 2),
                topLeft = Offset(left, top),
                size = Size(capsuleW, barR * 2),
                cornerRadius = corner,
            )

            // 玻璃里的图标（30dp 比例）
            val ic = Offset(left + iconStartX + iconRPx * 0f, size.height / 2f)
            drawCircle(iconBg.copy(alpha = 0.94f), radius = iconRPx, center = ic)
            drawCircle(ComposeColor.White.copy(alpha = 0.88f), radius = iconRPx * 0.32f, center = Offset(ic.x, ic.y - iconRPx * 0.25f))
            drawCircle(ComposeColor.White.copy(alpha = 0.88f), radius = iconRPx * 0.50f, center = Offset(ic.x, ic.y + iconRPx * 0.46f))

            // 表层釉光 + 斜向镜面反光 + rim（全部在同一个胶囊轮廓上）
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(
                    ComposeColor.White.copy(alpha = 0.36f),
                    ComposeColor.White.copy(alpha = 0.14f),
                    ComposeColor.Transparent,
                ), startY = top, endY = top + barR * 2),
                topLeft = Offset(left, top),
                size = Size(capsuleW, barR * 2),
                cornerRadius = corner,
            )
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(
                        ComposeColor.Transparent,
                        ComposeColor.White.copy(alpha = 0.22f),
                        ComposeColor.Transparent,
                    ),
                    start = Offset(left, top),
                    end = Offset(left + barR * 4f, top + barR * 2),
                ),
                topLeft = Offset(left, top),
                size = Size(capsuleW, barR * 2),
                cornerRadius = corner,
            )
            drawRoundRect(
                color = ComposeColor.White.copy(alpha = 0.58f),
                topLeft = Offset(left, top),
                size = Size(capsuleW, barR * 2),
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx()),
            )

            drawContext.canvas.nativeCanvas.drawText("预览气泡文字", textX + left, size.height / 2f + textPx * 0.35f, tp)
        }
        Spacer(Modifier.height(8.dp))
        CouiText(label, kind = CouiTextKind.ItemSummary, color = rememberPageColors().summary, maxLines = 1)
    }
}

@Composable
private fun ColorPaletteEditor(
    currentArgb: Int,
    isDefaultActive: Boolean,
    defaultTip: String,
    resetLabel: String,
    onCommit: (Int) -> Unit,
    onReset: () -> Unit,
) {
    val colors = rememberPageColors()
    val initHsv = remember {
        val a = FloatArray(3)
        Color.colorToHSV(currentArgb, a)
        a
    }
    var h by remember { mutableStateOf(initHsv[0]) }
    var s by remember { mutableStateOf(initHsv[1]) }
    var v by remember { mutableStateOf(initHsv[2]) }
    var hexText by remember { mutableStateOf(String.format("#%06X", currentArgb and 0xFFFFFF)) }
    var hexError by remember { mutableStateOf(false) }
    var editingHex by remember { mutableStateOf(false) }

    // 外部（点推荐色 / 恢复默认）改了颜色时，同步回调色板与输入框
    LaunchedEffect(currentArgb) {
        val cur = Color.HSVToColor(floatArrayOf(h, s, v)) and 0xFFFFFF
        if ((currentArgb and 0xFFFFFF) != cur) {
            val a = FloatArray(3)
            Color.colorToHSV(currentArgb, a)
            h = a[0]; s = a[1]; v = a[2]
            hexText = String.format("#%06X", currentArgb and 0xFFFFFF)
            hexError = false
        }
    }

    fun commitHsv(nh: Float, ns: Float, nv: Float) {
        h = nh.coerceIn(0f, 360f)
        s = ns.coerceIn(0f, 1f)
        v = nv.coerceIn(0f, 1f)
        val c = Color.HSVToColor(floatArrayOf(h, s, v))
        hexText = String.format("#%06X", c and 0xFFFFFF)
        hexError = false
        onCommit(c)
    }

    val pureHueColor = ComposeColor(Color.HSVToColor(floatArrayOf(h, 1f, 1f)))

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        // 二维取色板：横轴饱和度 S，纵轴明度 V（上亮下暗），单手势流统一处理点按与拖动
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(156.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(pureHueColor)
                .background(Brush.horizontalGradient(listOf(ComposeColor.White, pureHueColor)))
                .background(Brush.verticalGradient(listOf(ComposeColor.Transparent, ComposeColor.Black)))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val hh = size.height.toFloat().coerceAtLeast(1f)
                        commitHsv(h, (down.position.x / w).coerceIn(0f, 1f), 1f - (down.position.y / hh).coerceIn(0f, 1f))
                        down.consume()
                        drag(down.id) { change ->
                            change.consume()
                            commitHsv(
                                h,
                                (change.position.x / w).coerceIn(0f, 1f),
                                1f - (change.position.y / hh).coerceIn(0f, 1f),
                            )
                        }
                    }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val pos = Offset(size.width * s, size.height * (1f - v))
                drawCircle(ComposeColor.Black.copy(alpha = 0.35f), radius = 12f, center = pos)
                drawCircle(ComposeColor.White, radius = 10f, center = pos, style = Stroke(width = 4f))
                drawCircle(ComposeColor(Color.HSVToColor(floatArrayOf(h, s, v))), radius = 7f, center = pos)
            }
        }
        Spacer(Modifier.height(14.dp))

        // 色相滑条
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.horizontalGradient(
                        (0..12).map { ComposeColor(Color.HSVToColor(floatArrayOf(it * 30f, 1f, 1f))) }
                    )
                )
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        commitHsv((down.position.x / w).coerceIn(0f, 1f) * 360f, s, v)
                        down.consume()
                        drag(down.id) { change ->
                            change.consume()
                            commitHsv((change.position.x / w).coerceIn(0f, 1f) * 360f, s, v)
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val x = (size.width - 20f) * (h / 360f) + 10f
                drawCircle(ComposeColor.Black.copy(alpha = 0.28f), radius = 10f, center = Offset(x, size.height / 2f))
                drawCircle(ComposeColor.White, radius = 8.5f, center = Offset(x, size.height / 2f))
            }
        }
        Spacer(Modifier.height(14.dp))

        // Hex 输入行
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .background(ComposeColor(currentArgb))
                    .border(1.dp, colors.divider, CircleShape)
            )
            Spacer(Modifier.width(12.dp))
            BasicTextField(
                value = hexText,
                onValueChange = { raw ->
                    editingHex = true
                    val trimmed = raw.trim().uppercase()
                    val t = (if (trimmed.startsWith("#")) trimmed else "#$trimmed").take(7)
                    hexText = t
                    hexError = false
                    if (t.matches(Regex("^#[0-9A-F]{6}$"))) {
                        runCatching { Color.parseColor(t) }.getOrNull()?.let { c ->
                            val a = FloatArray(3)
                            Color.colorToHSV(c, a)
                            h = a[0]; s = a[1]; v = a[2]
                            onCommit(c)
                        }
                    } else if (t != "#") {
                        hexError = true
                    }
                },
                singleLine = true,
                textStyle = TextStyle(color = colors.title, fontSize = 16.sp),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .onFocusChanged { state ->
                        editingHex = state.isFocused
                        if (!state.isFocused) {
                            // 失焦时规范化回合法 Hex（若用户删了一半没输完）
                            if (!hexText.matches(Regex("^#[0-9A-F]{6}$"))) {
                                hexText = String.format("#%06X", currentArgb and 0xFFFFFF)
                                hexError = false
                            }
                        }
                    }
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (hexError) ComposeColor(0x22FF4444) else colors.summary.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
            Spacer(Modifier.width(10.dp))
            CouiText(
                resetLabel,
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        editingHex = false
                        onReset()
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                kind = CouiTextKind.ItemSummary,
                color = colors.accent,
            )
        }
        if (isDefaultActive) {
            Spacer(Modifier.height(6.dp))
            CouiText(defaultTip, kind = CouiTextKind.ItemSummary, color = colors.summary)
        }
    }
}

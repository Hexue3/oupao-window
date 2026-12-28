package com.oupao.wiz

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageColors
import com.itos.coui.text.CouiTextKind

/**
 * 名称：OcrOverlayActivity —— 自创识屏的全屏透明浮层（识别胶囊 → 全屏结果）
 *
 * 进程/调用方：模块 App 进程；由 system_server / 侧边栏里的工具入口
 *   Tools.fire("oupao_screen_ocr") → OupaoScreenOcr.fire() 拉起（FLAG_ACTIVITY_NEW_TASK）。
 * 关键点：
 *  - 窗口全透明、不压暗背后内容：抓屏时 screencap 拍到的是底层 App 的真实画面；
 *  - 总开关 `Cfg.ownScreenOcr()`（「功能」根页底部「欧泡自创识屏」）关着 → Toast 提示后直接 finish，
 *    一次抓屏都不做；
 *  - 抓屏时序：先 `decorView.alpha = 0f` 再抓帧（否则「正在识别..」胶囊会被一起识别进正文），
 *    拿到结果后 alpha = 1f；
 *  - 抓屏/OCR/二维码在后台线程（OupaoScreenOcr.scan），完成后切回主线程更新 Compose 状态；
 *  - 结果页：抓到的那一帧 PNG 做全屏背景（冻结当前页面），上面盖一层轻遮罩，识别结果
 *    （文字/链接/电话/二维码/复制/关闭）直接铺满屏幕，不再有悬浮卡片外框；
 *    帧在 onDestroy 时才清（OupaoScreenOcr.cleanup）；
 *  - 配色/文字/图标全部走 COUI：CouiShellTheme + CouiTextKind + CouiIcons.Filled.ScanDocument；
 *    遮罩上的文字用固定浅色（背景是任意截图，不能跟日/夜主题走）。
 */
class OcrOverlayActivity : ComponentActivity() {

    /** 0 = 抓屏/识别中（胶囊），1 = 结果面板，2 = 失败提示 */
    private val phase = mutableStateOf(0)
    private val result = mutableStateOf<OupaoScreenOcr.Result?>(null)
    private val failure = mutableStateOf("")
    /** 抓到的那一帧：结果页拿它当全屏背景（冻结当前页面）；onDestroy 时释放 */
    private val frame = mutableStateOf<Bitmap?>(null)

    private val main = Handler(Looper.getMainLooper())

    /** 每次 scan() +1；旧线程回到主线程发现 token 变了就丢弃（重试 / 重复触发时不打架）。 */
    private var scanToken = 0

    /** 启动后这段时间内忽略点外关闭，避免两指长按抬指误触把浮层直接关掉。 */
    private var createdAt = 0L
    private var armedAt = 0L
    private fun closeAllowed(): Boolean =
        SystemClock.uptimeMillis() - createdAt > 900L && SystemClock.uptimeMillis() > armedAt

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createdAt = SystemClock.uptimeMillis()
        armedAt = createdAt + 900L
        setupWindow()
        // 冷启动时 App 进程可能还没人在 MainActivity 里设过 Cfg.ctx；补上后 Cfg 会惰性挂 prefs/文件兜底
        runCatching { if (Cfg.ctx == null) Cfg.ctx = applicationContext }
        if (!Cfg.ownScreenOcr()) {
            // 总开关关闭：只弹提示，不抓屏
            Toast.makeText(this, "请先开启欧泡自创识屏", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        // 先抓屏再显示胶囊：窗口亮出来后 Compose 的「正在识别..」会被 screencap 一起拍进去。
        // 抓屏/识别期间保留空白透明窗口，等拿到帧后再切 phase=0 显示胶囊。
        window.decorView.alpha = 0f
        setContent {
            OcrOverlayScreen(
                phase = phase.value,
                result = result.value,
                failure = failure.value,
                frame = frame.value,
                onClose = { if (closeAllowed()) finish() },
                onCopy = { copyText(it) },
                onShare = { shareText(it) },
                onSearch = { searchText(it) },
                onOpenUrl = { openUrl(it) },
                onDial = { dial(it) },
                onRetry = { scan() },
            )
        }
        scan()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Cfg.ownScreenOcr()) {
            window.decorView.alpha = 0f
            scan()
        } else finish()
    }

    override fun onDestroy() {
        scanToken++
        main.removeCallbacksAndMessages(null)
        runCatching { frame.value?.let { if (!it.isRecycled) it.recycle() } }
        frame.value = null
        OupaoScreenOcr.cleanup(this)
        super.onDestroy()
    }

    /** 全屏透明 + 不压暗 + 状态栏/导航栏透明（颜色跟随背后页面）。 */
    private fun setupWindow() {
        runCatching {
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0f)
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false)
            }
        }.onFailure { SLog.i("OcrOverlay: 窗口设置失败 " + it) }
    }

    private fun scan() {
        val token = ++scanToken
        phase.value = 0
        result.value = null
        failure.value = ""
        runCatching { frame.value?.let { if (!it.isRecycled) it.recycle() } }
        frame.value = null
        // 抓屏期间保持透明空白窗口：先抓帧，再显示「正在识别..」胶囊，避免胶囊被一起识别进正文。
        window.decorView.alpha = 0f
        Thread({
            val out = try {
                OupaoScreenOcr.scan(applicationContext)
            } catch (t: Throwable) {
                SLog.e("OcrOverlay: 识屏异常", t)
                OupaoScreenOcr.ScanOutcome.Failed("识屏失败：" + (t.message ?: t.toString()))
            }
            // 结果页全屏背景：抓到的这一帧（PNG 一直留到 Activity onDestroy）
            val shot: Bitmap? = runCatching { OupaoScreenOcr.frameBitmap(applicationContext) }.getOrNull()
            main.post {
                if (isDestroyed || isFinishing || token != scanToken) {
                    runCatching { shot?.let { if (!it.isRecycled) it.recycle() } }
                    return@post
                }
                window.decorView.alpha = 1f
                frame.value = shot
                phase.value = 0
                when (out) {
                    is OupaoScreenOcr.ScanOutcome.Ok -> {
                        val r = out.result
                        if (r.text.isEmpty() && r.qrCodes.isEmpty()) {
                            failure.value = "没有识别到文字或二维码，换个页面再试"
                            phase.value = 2
                        } else {
                            result.value = r
                            phase.value = 1
                        }
                    }
                    is OupaoScreenOcr.ScanOutcome.Failed -> {
                        failure.value = out.message
                        phase.value = 2
                    }
                }
            }
        }, "OupaoScreenOcr-scan").start()
    }

    private fun copyText(text: String) {
        if (text.isEmpty()) return
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("欧泡识屏", text))
        }
        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
    }

    private fun openUrl(url: String) {
        runCatching {
            val u = if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                url
            } else {
                "https://$url"
            }
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
            finish()
        }.onFailure { Toast.makeText(this, "打不开这个链接", Toast.LENGTH_SHORT).show() }
    }

    private fun shareText(text: String) {
        if (text.isEmpty()) return
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(send, "分享识屏文字"))
        }.onFailure { Toast.makeText(this, "分享失败", Toast.LENGTH_SHORT).show() }
    }

    private fun searchText(text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        if (isWebUrl(q)) {
            openUrl(q)
            return
        }
        runCatching {
            startActivity(
                Intent(Intent.ACTION_WEB_SEARCH)
                    .putExtra(android.app.SearchManager.QUERY, q)
            )
        }.onFailure { Toast.makeText(this, "无法搜索", Toast.LENGTH_SHORT).show() }
    }

    private fun dial(phone: String) {
        runCatching {
            val number = phone.filter { it.isDigit() || it == '+' }
            if (number.isEmpty()) return
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
        }.onFailure { Toast.makeText(this, "打不开拨号盘", Toast.LENGTH_SHORT).show() }
    }
}

// ---------------------------------------------------------------- 自绘界面（全屏：冻结的那一帧做背景 + COUI 主题面板承载结果）

@Composable
private fun OcrOverlayScreen(
    phase: Int,
    result: OupaoScreenOcr.Result?,
    failure: String,
    frame: Bitmap?,
    onClose: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onSearch: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDial: (String) -> Unit,
    onRetry: () -> Unit,
) {
    // 浮层不是页面、没有 Scaffold，但配色/文字样式仍然走同一套 COUI 主题（日夜一致）
    CouiShellTheme(dark = Dark.isNight()) {
        val colors = rememberPageColors()
        Box(Modifier.fillMaxSize()) {
            // 背景：抓屏时留下的那一帧（冻结当前页面，不是实时画面）
            if (frame != null && !frame.isRecycled) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val scale = maxWidth.value / frame.width.coerceAtLeast(1).toFloat()
                    val scaleDp = scale
                    Image(
                        bitmap = frame.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    if (phase == 1 && result != null) {
                        // 原地选择：文字平时不画任何底色/描边（保留原画面）；拖过的文字才高亮，
                        // 松手弹操作条（复制/分享/全选/搜索）。图片区域按原帧坐标画框。
                        val ox = (maxWidth.value - frame.width * scale) / 2f
                        val oy = (maxHeight.value - frame.height * scale) / 2f
                        OcrSelectionOverlay(result, frame, onCopy, onShare, onSearch, onOpenUrl)
                        result.imageRects.forEach { rect ->
                            Box(
                                Modifier
                                    .offset(
                                        (ox + rect.left * scaleDp).dp,
                                        (oy + rect.top * scaleDp).dp,
                                    )
                                    .width((rect.width() * scaleDp).dp)
                                    .height((rect.height() * scaleDp).dp)
                                    .border(2.dp, colors.accent, RoundedCornerShape(10.dp))
                                    .clickable { onCopy("图片区域 (" + rect.width() + "x" + rect.height() + ")") }
                            )
                        }
                    }
                }
            }
            when (phase) {
                1 -> if (result != null) OcrInPlaceScreen(result, frame, onClose, onCopy, onOpenUrl, onDial)
                2 -> OcrMessageScreen(failure, onClose, onRetry)
                else -> {
                    val outside = remember { MutableInteractionSource() }
                    Box(
                        // 识别中：点空白处 = 关闭
                        Modifier.fillMaxSize()
                            .clickable(interactionSource = outside, indication = null) { onClose() },
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Box(Modifier.padding(end = 8.dp)) { RecognizeCapsule(colors) }
                    }
                }
            }
        }
    }
}

/**
 * 冻结帧上的文字拖选层：平时完全透明（不改变文字颜色/底色）；
 * 手指按下拖动时，选框覆盖到的文字高亮；松手弹 COUI 风格操作条（复制/分享/全选/搜索/打开），
 * 点操作条才复制，不会拖完就自动复制。单击某一行选中整行。按抓屏帧原像素坐标计算，与画面缩放对齐。
 */
@Composable
private fun OcrSelectionOverlay(
    result: OupaoScreenOcr.Result,
    frame: Bitmap,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onSearch: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    var selection by remember(result, frame) { mutableStateOf<Pair<List<Rect>, String>?>(null) }
    val colors = rememberPageColors()
    val boxes = selection?.first.orEmpty()
    val selectedText = selection?.second.orEmpty()
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(result, frame) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = down.position
                        var dragging = false
                        var current = start
                        while (true) {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            if (!dragging && (ch.position - start).getDistance() > viewConfiguration.touchSlop) {
                                dragging = true
                            }
                            if (dragging) {
                                current = ch.position
                                val fw = size.width.toFloat()
                                val fh = size.height.toFloat()
                                val sc = fw / frame.width.coerceAtLeast(1)
                                val ox = (fw - frame.width * sc) / 2f
                                val oy = (fh - frame.height * sc) / 2f
                                selection = selectOcrChars(
                                    result,
                                    (start.x - ox) / sc, (start.y - oy) / sc,
                                    (current.x - ox) / sc, (current.y - oy) / sc,
                                )
                            }
                            ch.consume()
                        }
                        // 拖动结束后只保留选中高亮，不自动复制；用户点「复制选中」再复制。
                        if (!dragging) {
                            val fw = size.width.toFloat()
                            val fh = size.height.toFloat()
                            val sc = fw / frame.width.coerceAtLeast(1)
                            val ox = (fw - frame.width * sc) / 2f
                            val oy = (fh - frame.height * sc) / 2f
                            val fx = ((start.x - ox) / sc).toInt()
                            val fy = ((start.y - oy) / sc).toInt()
                            val line = result.ocrLines.firstOrNull {
                                it.text.isNotBlank() && it.rect.contains(fx, fy)
                            }
                            if (line != null) {
                                val rects = if (line.charBoxes.size == line.text.length) {
                                    line.charBoxes.map { charRect(it) }
                                } else listOf(line.rect)
                                selection = rects to line.text
                            } else {
                                selection = null
                            }
                        }
                    }
                }
        ) {
            val fw = size.width
            val fh = size.height
            val sc = fw / frame.width.coerceAtLeast(1)
            val ox = (fw - frame.width * sc) / 2f
            val oy = (fh - frame.height * sc) / 2f
            boxes.forEach { r ->
                // 只有被选中的文字才显示高亮
                drawRect(
                    color = colors.accent.copy(alpha = 0.42f),
                    topLeft = Offset(ox + r.left * sc, oy + r.top * sc),
                    size = Size(r.width() * sc, r.height() * sc),
                )
            }
        }
        if (selectedText.isNotEmpty()) {
            // 选中后的浮动操作条（COUI 风格：主题卡片底 + 主题色文字按钮）
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 96.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(colors.card)
                    .border(1.dp, colors.divider, RoundedCornerShape(26.dp))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                OcrActionText("复制", colors.accent) {
                    onCopy(selectedText)
                    selection = null
                }
                OcrActionText("分享", colors.accent) { onShare(selectedText) }
                OcrActionText("全选", colors.accent) { selection = selectAllOcr(result) }
                OcrActionText("搜索", colors.accent) { onSearch(selectedText) }
                if (isWebUrl(selectedText)) {
                    OcrActionText("打开", colors.accent) { onOpenUrl(selectedText) }
                }
            }
        }
    }
}

/** 选中后的文字操作按钮（COUI 主题色、胶囊点击区）。 */
@Composable
private fun OcrActionText(text: String, color: Color, onClick: () -> Unit) {
    CouiText(
        text,
        Modifier
            .clip(RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        kind = CouiTextKind.ItemValue,
        color = color,
        maxLines = 1,
    )
}

/** 全选：整屏识别文字的高亮框 + 文本。 */
private fun selectAllOcr(result: OupaoScreenOcr.Result): Pair<List<Rect>, String> {
    val boxes = ArrayList<Rect>()
    val sb = StringBuilder()
    for (line in result.ocrLines) {
        if (line.text.isBlank()) continue
        if (line.charBoxes.size == line.text.length) {
            line.charBoxes.forEach { boxes.add(charRect(it)) }
        } else {
            boxes.add(line.rect)
        }
        if (sb.isNotEmpty()) sb.append('\n')
        sb.append(line.text)
    }
    return boxes.toList() to sb.toString()
}

/** 单个字符的四边形（[x0,y0,x1,y1,x2,y2,x3,y3]）转外接矩形。 */
private fun charRect(q: IntArray): Rect {
    if (q.size < 8) return Rect()
    val xs = intArrayOf(q[0], q[2], q[4], q[6]).sorted()
    val ys = intArrayOf(q[1], q[3], q[5], q[7]).sorted()
    return Rect(xs[0], ys[0], xs[3], ys[3])
}

/**
 * 按抓屏帧像素坐标的矩形选区，选中与选区相交的字符；返回（高亮框列表，选中文本）。
 * 有逐字框时按字符级选（文字可只选一小段）；没有逐字框时回落到整行。
 */
private fun selectOcrChars(
    result: OupaoScreenOcr.Result,
    x0: Float, y0: Float, x1: Float, y1: Float,
): Pair<List<Rect>, String> {
    val l = minOf(x0, x1).toInt()
    val r = maxOf(x0, x1).toInt()
    val t = minOf(y0, y1).toInt()
    val b = maxOf(y0, y1).toInt()
    val outBoxes = ArrayList<Rect>()
    val sb = StringBuilder()
    for (line in result.ocrLines) {
        if (line.text.isBlank()) continue
        val lineSb = StringBuilder()
        if (line.charBoxes.size == line.text.length) {
            line.charBoxes.forEachIndexed { i, q ->
                val rc = charRect(q)
                if (rc.right > l && rc.left < r && rc.bottom > t && rc.top < b) {
                    outBoxes.add(rc)
                    lineSb.append(line.text[i])
                }
            }
        } else {
            val rc = line.rect
            if (rc.right > l && rc.left < r && rc.bottom > t && rc.top < b) {
                outBoxes.add(rc)
                lineSb.append(line.text)
            }
        }
        if (lineSb.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(lineSb)
        }
    }
    return outBoxes.toList() to sb.toString()
}

/** 识别中的胶囊（COUI 风格：主题卡片底 + 主题色图标/文字）。 */
@Composable
private fun RecognizeCapsule(colors: CouiPageColors) {
    val shape = RoundedCornerShape(50)
    val swallow = remember { MutableInteractionSource() }
    Row(
        Modifier
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.divider, shape)
            .clickable(interactionSource = swallow, indication = null) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CouiIcon(CouiIcons.Filled.ScanDocument, colors.accent, 20.dp)
        Spacer(Modifier.width(8.dp))
        Column {
            CouiText("欧泡识屏", kind = CouiTextKind.ItemTitle, color = colors.title, maxLines = 1)
            CouiText("正在识别…", kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 1)
        }
    }
}

/** 顶部一行（COUI 风格：主题背景 + 标题 + 原生 TopAppBarButton 关闭）。 */
@Composable
private fun OcrTitleBar(onClose: () -> Unit) {
    val colors = rememberPageColors()
    Column(Modifier.fillMaxWidth().background(colors.background)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CouiIcon(CouiIcons.Filled.ScanDocument, colors.accent, 22.dp)
            Spacer(Modifier.width(8.dp))
            CouiText("欧泡识屏", kind = CouiTextKind.ItemTitle, color = colors.title, maxLines = 1)
            Spacer(Modifier.weight(1f))
            OcrActionText("关闭", colors.title, onClose)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider))
    }
}

/**
 * 原地识屏：冻结帧上直接按原坐标显示文字行/图片区域；底部可展开「文字与资料」面板
 * （COUI 风格：主题背景 + CouiCard 分组 + CouiRow 行，默认折叠不遮挡画面主体）。
 */
@Composable
private fun OcrInPlaceScreen(
    r: OupaoScreenOcr.Result,
    frame: Bitmap?,
    onClose: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDial: (String) -> Unit,
) {
    var showDetails by remember { mutableStateOf(false) }
    val drawer = rememberScrollState()
    val ctx = LocalContext.current
    val colors = rememberPageColors()
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        OcrTitleBar(onClose)
        Spacer(Modifier.weight(1f))
        if (showDetails) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.56f)
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(colors.background)
                    .verticalScroll(drawer)
                    .padding(top = 8.dp, bottom = 12.dp),
            ) {
                if (r.text.isNotEmpty()) {
                    // 原生 TextView：支持长按/拖动滑选文字 + 系统复制/分享菜单
                    CouiCard(title = "识别文字") {
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            factory = { c ->
                                TextView(c).apply {
                                    setTextColor(colors.title.toArgb())
                                    textSize = 16f
                                    setLineSpacing(4f, 1.15f)
                                    setTextIsSelectable(true)
                                    setSelectAllOnFocus(false)
                                    setMovementMethod(android.text.method.ArrowKeyMovementMethod.getInstance())
                                    highlightColor = 0x559CC8FF.toInt()
                                    text = r.text
                                }
                            },
                            update = { v -> if (v.text?.toString() != r.text) v.text = r.text },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (r.entities.isNotEmpty()) {
                    // 结构化资料：快捷链接/电话/文字复制
                    val priority = setOf(
                        com.oupao.wiz.ocrkit.Type.URL, com.oupao.wiz.ocrkit.Type.PHONE,
                        com.oupao.wiz.ocrkit.Type.EXPRESS, com.oupao.wiz.ocrkit.Type.FLIGHT,
                        com.oupao.wiz.ocrkit.Type.TRAIN, com.oupao.wiz.ocrkit.Type.ID_CARD,
                        com.oupao.wiz.ocrkit.Type.BANK_CARD, com.oupao.wiz.ocrkit.Type.ADDRESS,
                        com.oupao.wiz.ocrkit.Type.MONEY, com.oupao.wiz.ocrkit.Type.TOKEN,
                        com.oupao.wiz.ocrkit.Type.DATETIME, com.oupao.wiz.ocrkit.Type.LIVE,
                        com.oupao.wiz.ocrkit.Type.CHANNEL,
                    )
                    val shown = r.entities.sortedByDescending { it.type in priority }.take(12)
                    CouiCard(title = "识别到的资料") {
                        shown.forEachIndexed { idx, e ->
                            CouiRow(
                                title = e.text,
                                summary = e.label,
                                onClick = {
                                    when (e.type) {
                                        com.oupao.wiz.ocrkit.Type.URL -> onOpenUrl(e.text)
                                        com.oupao.wiz.ocrkit.Type.PHONE -> onDial(e.text)
                                        else -> onCopy(e.text)
                                    }
                                },
                            )
                            if (idx < shown.lastIndex) CouiDivider()
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (r.links.isNotEmpty()) {
                    CouiCard(title = "链接") {
                        r.links.forEachIndexed { idx, link ->
                            CouiRow(title = link, summary = "点击打开", onClick = { onOpenUrl(link) })
                            if (idx < r.links.lastIndex) CouiDivider()
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (r.phones.isNotEmpty()) {
                    CouiCard(title = "电话") {
                        r.phones.forEachIndexed { idx, phone ->
                            CouiRow(title = phone, summary = "点击拨号", onClick = { onDial(phone) })
                            if (idx < r.phones.lastIndex) CouiDivider()
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (r.qrCodes.isNotEmpty()) {
                    CouiCard(title = "二维码") {
                        r.qrCodes.forEachIndexed { idx, code ->
                            CouiRow(
                                title = code,
                                summary = "点击复制",
                                onClick = { onCopy(code) },
                                trailing = if (isWebUrl(code)) {
                                    { CouiIcon(CouiIcons.Filled.Next, colors.disabled, 18.dp) }
                                } else null,
                            )
                            if (idx < r.qrCodes.lastIndex) CouiDivider()
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                val music = OcrMusicBridge.current(ctx)
                val media = OcrMediaInfo.current(ctx)
                if (media != null) {
                    val kind = if (OcrMediaInfo.isVideoApp(media.pkg)) "视频画面" else "正在播放"
                    CouiCard(title = kind) {
                        CouiRow(
                            title = media.title,
                            summary = (if (media.artist.isNotEmpty()) media.artist else "") +
                                (if (media.durationMs > 0) " · " + (media.durationMs / 60000) + " 分钟" else ""),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                } else if (music != null) {
                    CouiCard(title = "正在播放") {
                        CouiRow(title = music.title, summary = music.artist)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                val musicApps = OcrMusicBridge.recognizeTargets(ctx)
                if (musicApps.isNotEmpty()) {
                    CouiCard(title = "听歌识曲") {
                        musicApps.take(3).forEachIndexed { idx, app ->
                            CouiRow(
                                title = "用" + app.label + "识曲",
                                onClick = { OcrMusicBridge.launch(ctx, app) },
                            )
                            if (idx < minOf(3, musicApps.size) - 1) CouiDivider()
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OcrButton(if (showDetails) "收起面板" else "文字与资料", false, Modifier.weight(1f)) { showDetails = !showDetails }
            OcrButton("关闭", false, Modifier.weight(1f), onClose)
        }
    }
}


/** 失败页（COUI 主题背景 + 卡片提示 + 重试/关闭）。 */
@Composable
private fun OcrMessageScreen(
    message: String,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = rememberPageColors()
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .systemBarsPadding(),
    ) {
        OcrTitleBar(onClose)
        CouiCard(title = "识屏失败", modifier = Modifier.padding(top = 12.dp)) {
            CouiText(
                message.ifBlank { "识屏失败，请稍后再试" },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                kind = CouiTextKind.ItemSummary,
                color = colors.summary,
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OcrButton("重试", true, Modifier.weight(1f), onRetry)
            OcrButton("关闭", false, Modifier.weight(1f), onClose)
        }
    }
}

/** COUI 主题胶囊按钮：主按钮用主题 accent 填充，次按钮用主题卡片色 + 分隔线描边。 */
@Composable
private fun OcrButton(
    text: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = rememberPageColors()
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .background(if (primary) colors.accent else colors.card)
            .border(1.dp, if (primary) colors.accent else colors.divider, shape)
            .clickable { onClick() }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        CouiText(
            text,
            kind = CouiTextKind.ItemTitle,
            color = if (primary) Color.White else colors.title,
            maxLines = 1,
        )
    }
}

private fun isWebUrl(text: String): Boolean {
    val t = text.trim()
    return t.startsWith("http://", true) || t.startsWith("https://", true) || t.startsWith("www.", true)
}

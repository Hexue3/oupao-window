package com.oupao.wiz

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageColors
import com.itos.coui.text.CouiTextKind

/**
 * 名称：OcrOverlayActivity —— 自创识屏的全屏透明浮层（识别胶囊 + 结果面板）
 *
 * 进程/调用方：模块 App 进程；由 system_server / 侧边栏里的工具入口
 *   Tools.fire("oupao_screen_ocr") → OupaoScreenOcr.fire() 拉起（FLAG_ACTIVITY_NEW_TASK）。
 * 关键点：
 *  - 窗口全透明、不压暗背后内容：抓屏时 screencap 拍到的是底层 App 的真实画面；
 *  - 总开关 `Cfg.ownScreenOcr()`（「功能」根页底部「欧泡自创识屏」）关着 → Toast 提示后直接 finish，
 *    一次抓屏都不做；
 *  - 抓屏/OCR/二维码在后台线程（OupaoScreenOcr.scan），完成后切回主线程更新 Compose 状态；
 *  - 面板是 Compose 自绘（玻璃胶囊 + 圆角卡片），配色/文字/图标全部走 COUI：
 *    CouiShellTheme + rememberPageColors() + CouiTextKind + CouiIcons.Filled.ScanDocument；
 *    不依赖任何外部识屏 App / picker。
 */
class OcrOverlayActivity : ComponentActivity() {

    /** 0 = 抓屏/识别中（胶囊），1 = 结果面板，2 = 失败提示 */
    private val phase = mutableStateOf(0)
    private val result = mutableStateOf<OupaoScreenOcr.Result?>(null)
    private val failure = mutableStateOf("")

    private val main = Handler(Looper.getMainLooper())

    /** 每次 scan() +1；旧线程回到主线程发现 token 变了就丢弃（重试 / 重复触发时不打架）。 */
    private var scanToken = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupWindow()
        // 冷启动时 App 进程可能还没人在 MainActivity 里设过 Cfg.ctx；补上后 Cfg 会惰性挂 prefs/文件兜底
        runCatching { if (Cfg.ctx == null) Cfg.ctx = applicationContext }
        if (!Cfg.ownScreenOcr()) {
            // 总开关关闭：只弹提示，不抓屏
            Toast.makeText(this, "请先开启欧泡自创识屏", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setContent {
            OcrOverlayScreen(
                phase = phase.value,
                result = result.value,
                failure = failure.value,
                onClose = { finish() },
                onCopy = { copyText(it) },
                onOpenUrl = { openUrl(it) },
                onDial = { dial(it) },
                onRetry = { scan() },
            )
        }
        scan()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Cfg.ownScreenOcr()) scan() else finish()
    }

    override fun onDestroy() {
        scanToken++
        main.removeCallbacksAndMessages(null)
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
        Thread({
            // 等呼出菜单彻底收起、本页窗口画好再抓屏（Tools.fire 已经等过 220ms，这里再让一点）
            runCatching { Thread.sleep(160L) }
            val out = try {
                OupaoScreenOcr.scan(applicationContext)
            } catch (t: Throwable) {
                SLog.e("OcrOverlay: 识屏异常", t)
                OupaoScreenOcr.ScanOutcome.Failed("识屏失败：" + (t.message ?: t.toString()))
            }
            main.post {
                if (isDestroyed || isFinishing || token != scanToken) return@post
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

    private fun dial(phone: String) {
        runCatching {
            val number = phone.filter { it.isDigit() || it == '+' }
            if (number.isEmpty()) return
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
        }.onFailure { Toast.makeText(this, "打不开拨号盘", Toast.LENGTH_SHORT).show() }
    }
}

// ---------------------------------------------------------------- 自绘界面（COUI 主题 + 自绘玻璃外框）

@Composable
private fun OcrOverlayScreen(
    phase: Int,
    result: OupaoScreenOcr.Result?,
    failure: String,
    onClose: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDial: (String) -> Unit,
    onRetry: () -> Unit,
) {
    // 浮层不是页面、没有 Scaffold，但配色/文字样式仍然走同一套 COUI 主题（日夜一致）
    CouiShellTheme(dark = Dark.isNight()) {
        val colors = rememberPageColors()
        val outside = remember { MutableInteractionSource() }
        Box(
            // 点卡片外面空白处 = 关闭
            Modifier.fillMaxSize().clickable(interactionSource = outside, indication = null) { onClose() },
            contentAlignment = Alignment.Center,
        ) {
            when (phase) {
                1 -> if (result != null) {
                    OcrResultPanel(result, colors, onClose, onCopy, onOpenUrl, onDial)
                }
                2 -> OcrMessagePanel(failure, colors, onClose, onRetry)
                else -> Box(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)) { RecognizeCapsule(colors) }
            }
        }
    }
}

/** 识别中的玻璃胶囊（贴右中；竖向渐变 + 高光描边，玻璃质感照 Aicy 的 GlassBackground）。 */
@Composable
private fun RecognizeCapsule(colors: CouiPageColors) {
    val shape = RoundedCornerShape(50)
    val swallow = remember { MutableInteractionSource() }
    Row(
        Modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0x9CFFFFFF), Color(0x5CFFFFFF))))
            .border(1.dp, Color(0xE6FFFFFF), shape)
            .clickable(interactionSource = swallow, indication = null) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CouiIcon(CouiIcons.Filled.ScanDocument, Color(0xE6000000), 20.dp)
        Spacer(Modifier.width(8.dp))
        Column {
            CouiText("欧泡识屏", kind = CouiTextKind.ItemTitle, color = Color(0xE6000000), maxLines = 1)
            CouiText("正在识别…", kind = CouiTextKind.ItemSummary, color = Color(0x99000000), maxLines = 1)
        }
    }
}

@Composable
private fun OcrResultPanel(
    r: OupaoScreenOcr.Result,
    colors: CouiPageColors,
    onClose: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDial: (String) -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    val swallow = remember { MutableInteractionSource() }
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.divider, shape)
            .clickable(interactionSource = swallow, indication = null) {}
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CouiIcon(CouiIcons.Filled.ScanDocument, colors.accent, 22.dp)
            Spacer(Modifier.width(8.dp))
            CouiText("欧泡识屏", kind = CouiTextKind.ItemTitle, color = colors.title, maxLines = 1)
            Spacer(Modifier.weight(1f))
            ActionText("关闭", colors.summary, onClose)
        }
        CouiDivider(0.dp)

        Column(
            Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
        ) {
            // 识别文本
            if (r.text.isNotEmpty()) {
                CouiText(
                    r.text,
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    kind = CouiTextKind.ItemTitle,
                    color = colors.title,
                )
            } else {
                CouiText(
                    "没有识别到文字",
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                )
            }

            // 链接：点一下用系统浏览器打开
            if (r.links.isNotEmpty()) {
                SectionLabel("链接", colors)
                r.links.forEach { link ->
                    CouiText(
                        link,
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenUrl(link) }
                            .padding(vertical = 6.dp),
                        kind = CouiTextKind.ItemSummary,
                        color = colors.accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 电话：点一下打开拨号盘
            if (r.phones.isNotEmpty()) {
                SectionLabel("电话", colors)
                r.phones.forEach { phone ->
                    CouiText(
                        phone,
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onDial(phone) }
                            .padding(vertical = 6.dp),
                        kind = CouiTextKind.ItemTitle,
                        color = colors.accent,
                        maxLines = 1,
                    )
                }
            }

            // 二维码结果：内容 + 复制（是网址时还能直接打开）
            if (r.qrCodes.isNotEmpty()) {
                SectionLabel("二维码", colors)
                r.qrCodes.forEach { code ->
                    CouiText(
                        code,
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        kind = CouiTextKind.ItemSummary,
                        color = colors.title,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ActionText("复制", colors.accent) { onCopy(code) }
                        if (isWebUrl(code)) {
                            ActionText("打开", colors.accent) { onOpenUrl(code) }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OcrButton("复制全部", true, colors, Modifier.weight(1f)) { onCopy(r.text) }
            OcrButton("关闭", false, colors, Modifier.weight(1f), onClose)
        }
    }
}

@Composable
private fun OcrMessagePanel(
    message: String,
    colors: CouiPageColors,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    val swallow = remember { MutableInteractionSource() }
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.divider, shape)
            .clickable(interactionSource = swallow, indication = null) {}
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CouiIcon(CouiIcons.Filled.ScanDocument, colors.accent, 22.dp)
            Spacer(Modifier.width(8.dp))
            CouiText("欧泡识屏", kind = CouiTextKind.ItemTitle, color = colors.title, maxLines = 1)
            Spacer(Modifier.weight(1f))
            ActionText("关闭", colors.summary, onClose)
        }
        CouiDivider(0.dp)
        CouiText(
            message.ifBlank { "识屏失败，请稍后再试" },
            Modifier.fillMaxWidth().padding(top = 12.dp),
            kind = CouiTextKind.ItemSummary,
            color = colors.summary,
        )
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OcrButton("重试", true, colors, Modifier.weight(1f), onRetry)
            OcrButton("关闭", false, colors, Modifier.weight(1f), onClose)
        }
    }
}

@Composable
private fun SectionLabel(text: String, colors: CouiPageColors) {
    CouiText(
        text,
        Modifier.padding(top = 12.dp, bottom = 2.dp),
        kind = CouiTextKind.GroupTitle,
        color = colors.summary,
        maxLines = 1,
    )
}

@Composable
private fun ActionText(text: String, color: Color, onClick: () -> Unit) {
    CouiText(
        text,
        Modifier
            .clip(RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        kind = CouiTextKind.ItemValue,
        color = color,
        maxLines = 1,
    )
}

@Composable
private fun OcrButton(
    text: String,
    primary: Boolean,
    colors: CouiPageColors,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .background(if (primary) colors.accent else Color.Transparent)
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

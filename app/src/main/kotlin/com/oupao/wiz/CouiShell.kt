package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig
import com.oupao.wiz.ocr.R

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.launch

/**
 * COUI 版设置界面外壳。
 *
 * 只持有三个根页面 —— 功能 (14) / 主页 (0) / 日志 (5)；其余功能子页由 [MIGRATED_PAGES] 描述、
 * 由 Pages.kt 渲染。MainActivity 决定当前页并调用 [sync]；三个根页由 Compose 持有，
 * 不再走旧 View 的 pageShow()。
 *
 * 页面转场沿用旧版口径：前进时新页从右侧滑入；返回时当前页向右滑走，
 * 下层露出返回目标页（跟手时按手势进度，松手走 260ms 完成）。
 */
object CouiShell {
    @JvmStatic val selectedTab = mutableIntStateOf(1)

    /** The legacy page id currently shown; the shell renders the migrated Compose version of it. */
    @JvmStatic val currentPage = mutableIntStateOf(1)

    /** 深链：别的进程（如 ColorOS 通知设置里的「通知收纳」）直接打开某一页。 */
    @JvmStatic
    fun openPage(id: Int) {
        if (id <= 0) return
        if (isSubPage(id)) {
            openSubPage(id)
            return
        }
        selectedTab.intValue = 0          // 0 = 「功能」tab
        currentPage.intValue = id
        forwardNav.value = true
    }

    /** True while the next page change is a forward navigation (slide the new page in). */
    @JvmStatic val forwardNav = mutableStateOf(true)

    /** 当前打开的模块内弹窗数量：弹窗打开时 shell 的返回手势必须让位。 */
    @JvmStatic val popupDepth = mutableIntStateOf(0)

    /** 弹窗正在播放收回动画（窗口已不可触摸/聚焦，返回交给宿主）。 */
    @JvmStatic val popupClosing = mutableStateOf(false)

    /** 弹窗刚关闭的时间戳（uptimeMillis）：同一次侧滑手势不能再带走整页。 */
    @JvmStatic var popupClosedAt: Long = 0L

    @JvmStatic val popupGuardEpoch = mutableIntStateOf(0)
    private val popupGuardHandler = android.os.Handler(android.os.Looper.getMainLooper())

    @JvmStatic
    fun schedulePopupGuardExpiry() {
        popupGuardHandler.removeCallbacksAndMessages(null)
        popupGuardHandler.postDelayed({ popupGuardEpoch.intValue++ }, 450L)
    }

    @JvmStatic
    fun popupConsumesBack(): Boolean =
        popupDepth.intValue > 0 ||
            android.os.SystemClock.uptimeMillis() - popupClosedAt < 350L

    @JvmStatic
    fun popupBlocksPageBack(): Boolean = popupDepth.intValue > 0 && !popupClosing.value

    internal const val FEATURES_PAGE = 14
    internal const val HOME_PAGE = 0
    internal const val LOG_PAGE = 5

    @JvmStatic fun ownsPage(page: Int): Boolean =
        page == HOME_PAGE || page == LOG_PAGE || page == FEATURES_PAGE

    /** 子页（每个都是独立的 PageActivity）：功能页下的设置页 + 两个自绘列表页。 */
    @JvmStatic fun isSubPage(page: Int): Boolean =
        MIGRATED_PAGES.containsKey(page) || CUSTOM_PAGES.contains(page)

    /**
     * 打开一个子页：起一个独立的 PageActivity，返回＝finish，由系统做跟手返回动画。
     * 用 MainActivity 的 context 启动，新页会压在当前任务栈顶（子页里再点子页也对）。
     */
    @JvmStatic
    fun openSubPage(page: Int): Boolean {
        if (!isSubPage(page)) return false
        val act = MainActivity.inst ?: return false
        return runCatching {
            val intent = android.content.Intent(act, PageActivity::class.java)
            intent.putExtra(PageActivity.EXTRA_PAGE, page)
            act.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * 打开模块界面时申请「修改系统设置」权限。
     * 只要还没授权，每次冷启动都会再弹一次；同一进程只弹一次，避免配置变化时反复跳系统设置。
     */
    @JvmStatic
    fun requestWriteSettings(activity: android.app.Activity) {
        runCatching {
            if (android.provider.Settings.System.canWrite(activity)) return
            if (permAskedThisProcess) return
            permAskedThisProcess = true
            val intent = android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS)
            intent.data = android.net.Uri.parse("package:" + activity.packageName)
            activity.startActivity(intent)
        }
    }

    @JvmStatic
    var permAskedThisProcess = false

    @JvmStatic fun sync() {
        val legacyPage = MainActivity.cur
        val previous = currentPage.intValue
        if (previous != legacyPage) forwardNav.value = legacyPage != FEATURES_PAGE
        currentPage.intValue = legacyPage
        selectedTab.intValue = when {
            legacyPage == HOME_PAGE -> 1
            legacyPage == FEATURES_PAGE -> 0
            legacyPage == LOG_PAGE -> 2
            else -> 1
        }
        val shell = ownsPage(legacyPage)
        val host = MainActivity.pageBox?.findViewById<android.view.View>(COUI_HOST_ID)
        if (host != null) {
            host.visibility = if (shell) android.view.View.VISIBLE else android.view.View.GONE
            if (shell) host.bringToFront()
        }
        // 根页由 Compose 承载时，旧 View 的 raw OnBackInvokedCallback 必须保持未注册，
        // 让系统走默认的「返回＝退出」可预测返回；其它页仍由旧逻辑接管。
        val act = MainActivity.inst
        if (act != null) {
            runCatching {
                if (shell) MainActivity.unregBack(act) else MainActivity.regBack(act)
            }
        }
    }

    private const val COUI_HOST_ID = 0x4f555041

    @JvmStatic fun create(activity: MainActivity): android.view.View =
        ComposeView(activity).apply {
            id = COUI_HOST_ID
            layoutParams = android.widget.FrameLayout.LayoutParams(-1, -1)
            setContent { CouiApp(activity) }
        }

    /**
     * 进入日志页时 attach；**不在这里 detach**。
     * 进入界面时 CouiApp 的 LaunchedEffect(Unit) 已经 attach() + runDiagnostic() 跑过一次诊断，
     * 若 onResume / show() 在非日志页 detach，会把 DIAG 广播接收器注销 → 诊断回包丢失
     * （首次安装弹通知权限框回来时必现）。注销统一走 MainActivity.onDestroy → logCenter.detach()。
     */
    @JvmStatic fun onLogVisibility(visible: Boolean, center: LogCenter?) {
        if (center == null) return
        if (visible) center.attach()
    }

    @JvmStatic fun selectTab(tab: Int) {
        when (tab) {
            0 -> MainActivity.navTo(FEATURES_PAGE)
            1 -> MainActivity.navTo(HOME_PAGE)
            2 -> MainActivity.navTo(LOG_PAGE)
        }
    }
}

@Composable
private fun CouiApp(activity: MainActivity) {
    // 三档暗色（ui_night_mode 0 自动 / 1 关 / 2 开）统一由 rememberSystemDark() 解析，
    // 系统切档或定时切换时整棵界面跟着换色。
    val dark = rememberSystemDark()
    CompositionLocalProvider(
        androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides activity,
    ) {
        CouiShellTheme(dark) {
            // 没授权就弹「修改系统设置」；授权前每次冷启动都会弹一次。
            LaunchedEffect(Unit) {
                CouiShell.requestWriteSettings(activity)
                // 每次进入模块界面自动跑一次诊断，日志页不再需要手动点。
                runCatching {
                    MainActivity.logCenter?.let {
                        it.attach()
                        it.runDiagnostic()
                    }
                }
            }
            val pager = rememberPagerState(
                initialPage = CouiShell.selectedTab.intValue,
                pageCount = { 3 },
            )
            // 三个根页用 pager 承载，但**不滑动**：ColorOS 设置页的底栏切换就是整块换内容，
            // 而且每个根页自带同一颗 COUI NavigationBar，滑动会看到两条底栏交错。
            LaunchedEffect(CouiShell.selectedTab.intValue, CouiShell.currentPage.intValue) {
                val tab = CouiShell.selectedTab.intValue
                if (pager.currentPage != tab || pager.currentPageOffsetFraction != 0f) {
                    pager.scrollToPage(tab)
                }
            }

            Box(Modifier.fillMaxSize().background(CouiTheme.colorScheme.background)) {
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize(),
                    userScrollEnabled = false,
                ) { tab ->
                    when (tab) {
                        0 -> FeatureDirectory()
                        1 -> HomePage()
                        else -> LogPage()
                    }
                }
                // 4439：更新面板（首次升级的日志 / 检测到的新版本）统一从这里弹
                UpdatePanel()
            }
        }
    }
}

// ---------------------------------------------------------------- 底栏

@Composable
internal fun ShellTabBar(selected: Int) {
    if (Build.VERSION.SDK_INT < 34) {
        // API 34 以下没有 COUI 浮动底栏：给一条可点的普通栏，保证三页仍可达。
        val colors = rememberPageColors()
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("功能" to 0, "主页" to 1, "日志" to 2).forEach { (label, tab) ->
                CouiText(
                    label,
                    Modifier.clickable { CouiShell.selectTab(tab) }.padding(horizontal = 18.dp, vertical = 10.dp),
                    kind = CouiTextKind.ItemTitle,
                    color = if (selected == tab) colors.accent else colors.summary,
                )
            }
        }
        return
    }
    NavigationBar(
        items = listOf(
            CouiNavigationItem(title = "功能", icon = CouiIcons.Filled.Grid),
            CouiNavigationItem(title = "主页", icon = CouiIcons.Filled.Rings),
            CouiNavigationItem(title = "日志", icon = CouiIcons.Outlined.Info, selectedIcon = CouiIcons.Filled.Info),
        ),
        selectedIndex = selected,
        onSelection = { CouiShell.selectTab(it) },
    )
}

// ---------------------------------------------------------------- 检查更新

/** 更新面板：检测到新版本 / 升级后首次打开时自动弹出；正文 + 进度条 + 更新/暂停/继续/安装/关闭。 */
@Composable
private fun UpdatePanel() {
    val colors = rememberPageColors()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val visible = Update.panelVisible
    var legacyNotes by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        // 新版本的日志在 check() 里已经取好，不用再拉
        if (Update.phase == Update.Phase.AVAILABLE || Update.phase == Update.Phase.DOWNLOADING ||
            Update.phase == Update.Phase.PAUSED || Update.phase == Update.Phase.READY
        ) return@LaunchedEffect
        if (Update.shouldShowChangelog()) {
            Update.markChangelogShown()
            // 内容在 App 启动时已经预取；没拉完就等它（最多 4s），保证弹出瞬间正文已在
            Update.prefetchChangelog()
            val t0 = android.os.SystemClock.uptimeMillis()
            var notes = Update.cachedChangelog()
            while (notes == null && android.os.SystemClock.uptimeMillis() - t0 < 4000L) {
                kotlinx.coroutines.delay(80)
                notes = Update.cachedChangelog()
            }
            legacyNotes = (notes ?: "").ifBlank { "暂无更新日志" }
            return@LaunchedEffect
        }
        // 手动检查且已是最新：按需取当前版本的日志
        var notes = Update.cachedChangelog()
        if (notes == null) {
            notes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Update.notesForCurrent() }
        }
        legacyNotes = notes.ifBlank { "暂无更新日志" }
    }

    if (!visible) return

    val isNew = Update.phase == Update.Phase.AVAILABLE ||
        Update.phase == Update.Phase.DOWNLOADING ||
        Update.phase == Update.Phase.PAUSED ||
        Update.phase == Update.Phase.READY
    val body = when {
        isNew -> Update.latestNotes.ifBlank { "暂无更新日志" }
        legacyNotes == null -> "正在获取更新日志…"
        else -> legacyNotes ?: ""
    }
    val title = if (isNew) "发现新版本 " + Update.latestName else "更新日志 · " + BuildConfig.VERSION_NAME
    val phase = Update.phase
    val confirm = when {
        !isNew -> com.itos.coui.dialog.CouiDialogAction(text = "知道了", onClick = { Update.closePanel() })
        phase == Update.Phase.DOWNLOADING -> com.itos.coui.dialog.CouiDialogAction(text = "暂停", onClick = { Update.pause() })
        phase == Update.Phase.PAUSED -> com.itos.coui.dialog.CouiDialogAction(text = "继续", onClick = { Update.resume() })
        phase == Update.Phase.READY -> com.itos.coui.dialog.CouiDialogAction(text = "安装", onClick = { Update.install(ctx) })
        else -> com.itos.coui.dialog.CouiDialogAction(text = "立即更新", onClick = { Update.download() })
    }
    com.itos.coui.dialog.Dialog(
        onDismissRequest = { Update.closePanel() },
        confirmAction = confirm,
        dismissAction = com.itos.coui.dialog.CouiDialogAction(text = "关闭", onClick = { Update.closePanel() }),
        title = title,
        visible = visible,
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 4.dp)
        ) {
            if (isNew && (phase == Update.Phase.DOWNLOADING || phase == Update.Phase.PAUSED || phase == Update.Phase.READY)) {
                CouiText(
                    when (phase) {
                        Update.Phase.READY -> "已下载完成，点「安装」继续"
                        Update.Phase.PAUSED -> "已暂停 " + Update.progress + "%"
                        else -> "正在下载 " + Update.progress + "%"
                    },
                    kind = CouiTextKind.ItemSummary,
                    color = colors.accent,
                )
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.divider)) {
                    val frac = (Update.progress / 100f).coerceIn(0.01f, 1f)
                    Box(Modifier.fillMaxWidth(if (Update.progress > 0) frac else 0.01f).height(4.dp)
                        .clip(CircleShape).background(colors.accent))
                }
                Spacer(Modifier.height(12.dp))
            }
            CouiText(body, kind = CouiTextKind.ItemSummary, color = colors.summary)
        }
    }
}

/** 主页「更新」卡：点击 = 检查并弹日志面板 / 下载 / 暂停 / 继续 / 安装（按状态切换）。 */
@Composable
private fun UpdateCard() {
    val colors = rememberPageColors()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val phase = Update.phase
    val status = when (phase) {
        Update.Phase.CHECKING -> "检查中"
        Update.Phase.UP_TO_DATE -> "已是最新"
        Update.Phase.AVAILABLE -> Update.latestName
        Update.Phase.DOWNLOADING -> Update.progress.toString() + "%"
        Update.Phase.PAUSED -> "已暂停"
        Update.Phase.READY -> "待安装"
        Update.Phase.ERROR -> "失败"
        else -> "—"
    }
    val ok = phase == Update.Phase.UP_TO_DATE || phase == Update.Phase.READY
    CouiCard(title = "更新") {
        Item(
            onClick = {
                when (Update.phase) {
                    Update.Phase.AVAILABLE -> Update.download()
                    Update.Phase.DOWNLOADING -> Update.pause()
                    Update.Phase.PAUSED -> Update.resume()
                    Update.Phase.READY -> Update.install(ctx)
                    Update.Phase.CHECKING -> Unit
                    else -> {
                        // 没检查 / 已是最新：检查一次并弹日志面板
                        Update.attach(ctx)
                        Update.checkAndShow()
                    }
                }
            },
            summary = {
                CouiText(
                    Update.message.ifBlank { "当前版本 " + BuildConfig.VERSION_NAME },
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                    maxLines = 2,
                )
            },
            trailing = { StatusPill(status, ok) },
        ) {
            CouiText(
                when (Update.phase) {
                    Update.Phase.AVAILABLE -> "下载新版本"
                    Update.Phase.DOWNLOADING -> "下载中 · 点击暂停"
                    Update.Phase.PAUSED -> "已暂停 · 点击继续"
                    Update.Phase.READY -> "安装新版本"
                    else -> "检查更新"
                },
                kind = CouiTextKind.ItemTitle,
                color = colors.title,
            )
        }
    }
}

// ---------------------------------------------------------------- 主页

/** 主页的「关于」链接行：点一下用系统浏览器打开。 */
@Composable
private fun LinkRow(title: String, url: String, subtitle: String? = null) {
    val colors = rememberPageColors()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Item(
        onClick = {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(url),
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        },
        summary = subtitle?.takeIf { it.isNotBlank() }?.let { s ->
            { CouiText(s, kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 1) }
        },
        trailing = { CouiIcon(CouiIcons.Filled.Next, colors.disabled, 18.dp) },
    ) {
        CouiText(title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

@Composable
private fun HomePage() {
    val colors = rememberPageColors()
    val scroll = PageScroll.of("home")
    var hideIcon by remember { mutableStateOf(Cfg.hideIcon()) }
    var powerSoftReboot by remember { mutableStateOf(Cfg.powerSoftReboot()) }
    val hideCap = remember { Caps.capOf(Cfg.K_HIDE_ICON) }
    val hideSupported = remember(hideCap) {
        if (hideCap == null) true else Caps.supported(hideCap) == true
    }
    val powerCap = remember { Caps.capOf(Cfg.K_POWER_SOFT_REBOOT) }
    val powerSupported = remember(powerCap) {
        if (powerCap == null) true else Caps.supported(powerCap) == true
    }
    val diagRev = MainActivity.logCenter?.revision?.intValue ?: 0
    var lspInfo by remember { mutableStateOf(true to "检测中…") }
    var rootInfo by remember { mutableStateOf(false to "检测中…") }
    LaunchedEffect(diagRev) {
        lspInfo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { EnvCheck.lsp() }
        rootInfo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { EnvCheck.root() }
    }

    PageScaffold(
        title = "主页",
        scroll = scroll,
        bottomBar = { ShellTabBar(1) },
    ) {
        // ---- 封面：图标 + 名字 + 版本，下面一句 slogan ----
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painterResource(R.mipmap.ic_launcher),
                "模块图标",
                Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                CouiText("欧泡 · 小窗优化", kind = CouiTextKind.ItemTitle, color = colors.title)
                Spacer(Modifier.height(3.dp))
                CouiText("喛雪", kind = CouiTextKind.ItemSummary, color = colors.summary)
            }
            StatusPill("v" + BuildConfig.VERSION_NAME, true)
        }
        Spacer(Modifier.height(24.dp))
        CouiText(
            "把 Flyme 的顺手\n带进 ColorOS",
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            kind = CouiTextKind.ItemTitle,
            color = colors.title,
        )

        CouiCard(title = "运行环境") {
            Item(
                summary = {
                    CouiText(lspInfo.second, kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 2)
                },
                trailing = { StatusPill(if (lspInfo.first) "已启用" else "未启用", lspInfo.first) },
            ) {
                CouiText("LSP 框架", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
            Item(
                summary = {
                    CouiText(rootInfo.second, kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 2)
                },
                trailing = { StatusPill(if (rootInfo.first) "已授权" else "未授权", rootInfo.first) },
            ) {
                CouiText("Root 权限", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }

        // 4420：检查更新（开源仓库 Releases）
        UpdateCard()

        CouiCard(title = "关于") {
            LinkRow("开源仓库", "https://github.com/Hexue3/oupao-window", "github.com/Hexue3/oupao-window")
            Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
            LinkRow("问题反馈", "https://github.com/Hexue3/oupao-window/issues", "提交 Bug 或建议")
            Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
            LinkRow("版本日志", "https://github.com/Hexue3/oupao-window/releases", "查看每个版本的更新内容")
        }

        CouiCard(title = "系统集成") {
            CouiSwitchRow(
                title = "隐藏桌面图标",
                summary = if (!hideSupported) Caps.NO_SUPPORT else "从桌面隐藏本模块入口，长按桌面搜索仍可打开",
                checked = hideIcon && hideSupported,
                enabled = hideSupported,
                onCheckedChange = {
                    hideIcon = it
                    Cfg.applyHideIcon(it)
                },
            )
            Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
            CouiSwitchRow(
                title = "电源菜单软重启",
                summary = if (!powerSupported) Caps.NO_SUPPORT else "长按电源键的关机界面显示「软重启」按钮",
                checked = powerSoftReboot && powerSupported,
                enabled = powerSupported,
                onCheckedChange = {
                    powerSoftReboot = it
                    Cfg.save(Cfg.K_POWER_SOFT_REBOOT, it)
                },
            )
        }

        // 4517：配置备份 / 恢复（主页底部）
        CouiCard(
            title = "配置备份",
            footer = "备份文件是 JSON，只包含本模块的设置项；恢复会覆盖当前全部设置并重建界面",
        ) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val scope = rememberCoroutineScope()
            val exportDoc = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
            ) { uri -> if (uri != null) scope.launch { exportTo(ctx, uri) } }
            val importDoc = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
            ) { uri -> if (uri != null) scope.launch { importFrom(ctx, uri) } }
            Item(
                onClick = { exportDoc.launch("oupao-config-" + BuildConfig.VERSION_NAME + ".json") },
                summary = {
                    CouiText(
                        "把当前所有开关、固定应用、名单导出成 JSON 文件",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary,
                        maxLines = 2,
                    )
                },
                trailing = { CouiIcon(CouiIcons.Filled.Next, colors.disabled, 18.dp) },
            ) {
                CouiText("备份配置", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
            Item(
                onClick = {
                    importDoc.launch(
                        arrayOf("application/json", "text/plain", "application/octet-stream")
                    )
                },
                summary = {
                    CouiText(
                        "从备份文件恢复，会覆盖当前全部设置",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary,
                        maxLines = 2,
                    )
                },
                trailing = { CouiIcon(CouiIcons.Filled.Next, colors.disabled, 18.dp) },
            ) {
                CouiText("恢复配置", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }
    }
}

// ---------------------------------------------------------------- 配置备份

/** 4517：SAF 选好文件后，读写都放后台线程；完成回主线程 Toast。 */
private suspend fun exportTo(ctx: android.content.Context, uri: android.net.Uri) {
    val msg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { "已备份 " + Backup.write(ctx.applicationContext, uri) + " 项配置" }
            .getOrElse { "备份失败：" + (it.message ?: it.toString()) }
    }
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
}

private suspend fun importFrom(ctx: android.content.Context, uri: android.net.Uri) {
    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { true to Backup.read(ctx.applicationContext, uri) }
            .getOrElse { false to ("恢复失败：" + (it.message ?: it.toString())) }
    }
    android.widget.Toast.makeText(ctx, r.second, android.widget.Toast.LENGTH_SHORT).show()
    // 恢复后重建界面：各页的开关状态都在 remember 里，不重建不会刷新
    if (r.first) runCatching { actOf(ctx)?.recreate() }
}

private tailrec fun actOf(c: android.content.Context?): android.app.Activity? = when (c) {
    null -> null
    is android.app.Activity -> c
    is android.content.ContextWrapper -> actOf(c.baseContext)
    else -> null
}

// ---------------------------------------------------------------- 功能目录

private data class Feature(val title: String, val subtitle: String, val page: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector)

// ---------------------------------------------------------------- 小窗操作演示（首页顶部）

private data class WinDemo(val title: String, val caption: String, val icon: Int)
private data class WinTab(val title: String, val demos: List<WinDemo>)

/**
 * 动图由 Flyme 的 PAG 逐帧转成 WebP（日/夜各一套，res/drawable[-night]-nodpi）。
 * 4416：按用户要求只保留三个示例（打开 / 自由 / 关闭），每组一张。
 */
private val WIN_TABS = listOf(
    WinTab(
        "打开", listOf(
            WinDemo(
                "边角手势打开小窗",
                "从屏幕底部边角向内滑动，可展开应用列表，点击应用以小窗方式打开",
                R.drawable.win_demo_open1,
            ),
        )
    ),
    WinTab(
        "自由", listOf(
            WinDemo(
                "自由小窗",
                "可自由调整小窗大小与移动位置，背景应用与小窗应用可同时操作",
                R.drawable.win_demo_free1,
            ),
        )
    ),
    WinTab(
        "关闭", listOf(
            WinDemo(
                "关闭轻量小窗",
                "点击轻量小窗以外的区域可关闭小窗",
                R.drawable.win_demo_close1,
            ),
        )
    ),
)

/** 不加卡片包裹：直接铺在页面背景上；每个 tab 内左右滑动看多个动图，底部小圆点指示。 */
@Composable
private fun WinDemoSection() {
    val colors = rememberPageColors()
    var tabIdx by remember { mutableIntStateOf(0) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = CouiPageDefaults.horizontalMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(4.dp))
        CouiText("小窗操作演示", kind = CouiTextKind.ItemTitle, color = colors.title)
        Spacer(Modifier.height(12.dp))
        SegmentedControl(
            modifier = Modifier.fillMaxWidth(),
            labels = WIN_TABS.map { it.title },
            selectedIndex = tabIdx,
            onSelected = { tabIdx = it },
            dark = CouiTheme.isDark,
            commitOnRelease = true,
        )
        Spacer(Modifier.height(8.dp))
        Crossfade(targetState = tabIdx, animationSpec = tween(200)) { t ->
            // key(t) 由 Crossfade 保证：每个 tab 一个独立的 pager（切 tab 从第一张开始）
            val tab = WIN_TABS[t]
            // 不用 rememberPagerState：它走 rememberSaveable，会把上一个 tab 的页码带过来。
            val pager = remember(t) { PagerState(0) { tab.demos.size } }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxWidth().height(276.dp),
                ) { page ->
                    Box(
                        Modifier.fillMaxSize().background(colors.background),
                        contentAlignment = Alignment.Center,
                    ) {
                        // key(page)：AndroidView 换 drawable 必须重建，否则停在上一段动画
                        key(page) {
                            AnimatedWebP(tab.demos[page].icon, Modifier.fillMaxWidth().height(272.dp))
                        }
                    }
                }
                if (tab.demos.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(tab.demos.size) { i ->
                            val on = i == pager.currentPage
                            Box(
                                Modifier.size(if (on) 7.dp else 6.dp).clip(CircleShape)
                                    .background(if (on) colors.accent else colors.divider)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                CouiText(
                    tab.demos[pager.currentPage].title,
                    modifier = Modifier.fillMaxWidth(),
                    kind = CouiTextKind.ItemTitle,
                    color = colors.title,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                CouiText(
                    tab.demos[pager.currentPage].caption,
                    modifier = Modifier.fillMaxWidth(),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

/** 播放动画 WebP（ImageDecoder → AnimatedImageDrawable；离开组合时停止，省电）。 */
@Composable
private fun AnimatedWebP(id: Int, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { c ->
            android.widget.ImageView(c).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                val src = android.graphics.ImageDecoder.createSource(c.resources, id)
                val d = android.graphics.ImageDecoder.decodeDrawable(src) { _, _, _ -> }
                setImageDrawable(d)
                (d as? android.graphics.drawable.AnimatedImageDrawable)?.apply {
                    repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                    start()
                }
            }
        },
        onRelease = { v -> (v.drawable as? android.graphics.drawable.AnimatedImageDrawable)?.stop() },
    )
}

@Composable
private fun FeatureDirectory() {
    val colors = rememberPageColors()
    val scroll = PageScroll.of("features")
    // 自创识屏总开关（页面最底部）：本地 state + Cfg.save + push，写法同主页「系统集成」
    var ownScreenOcr by remember { mutableStateOf(Cfg.ownScreenOcr()) }
    var ocrSingleFinger by remember { mutableStateOf(Cfg.ocrSingleFinger()) }
    // 精确图片框（无障碍）状态：服务开关在系统「无障碍」设置里，用户从设置返回本页（ON_RESUME）时重读一次
    val a11yCtx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var a11yRev by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) a11yRev++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val a11yOn = remember(a11yRev) { AccessibilityImageBounds.isEnabled(a11yCtx) }
    // 四个分组（沿用用户指定的分组）：呼出菜单相关设置不放进模块界面。
    // COUI 图标是 @Composable getter，只能在组合期取，不能放进 remember。
    val groups = listOf(
        "小窗与手势" to listOf(
            Feature("Flyme 小窗", "手势、缩放、跳转与联系人卡片", 1, CouiIcons.Outlined.LayoutSpliced),
            Feature("Flyme 菜单", "扇形菜单、呼出位置与触感", 8, CouiIcons.Filled.Fan),
            Feature("FlymeUI", "界面细节、侧边栏与多任务", 11, CouiIcons.Filled.Grid),
        ),
        "提醒与建议" to listOf(
            Feature("Aicy 建议", "链接、音乐与场景建议", 2, CouiIcons.Filled.WandSpark),
            Feature("通知气泡", "气泡、通知与应用名单", 12, CouiIcons.Filled.Bell),
        ),
        "输入与检索" to listOf(
            Feature("字母引索", "边缘字母与快速定位", 13, CouiIcons.Filled.ListFilter),
        ),
        "游戏" to listOf(
            Feature("游戏模式", "横屏体验与快捷操作", 10, CouiIcons.Filled.Gamepad),
        ),
    )
    PageScaffold(
        title = "功能",
        scroll = scroll,
        intro = "每一种增强，都恰到好处。",
        bottomBar = { ShellTabBar(0) },
    ) {
        WinDemoSection()
        groups.forEach { (title, features) ->
            CouiCard(title = title) {
                features.forEachIndexed { index, feature ->
                    Item(
                        icon = { CouiIcon(feature.icon, colors.accent, 26.dp) },
                        iconSize = 30.dp,
                        summary = {
                            CouiText(feature.subtitle, kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 1)
                        },
                        trailing = { CouiIcon(CouiIcons.Filled.Next, colors.disabled, 18.dp) },
                        onClick = { MainActivity.navTo(feature.page) },
                    ) {
                        CouiText(feature.title, kind = CouiTextKind.ItemTitle, color = colors.title)
                    }
                    if (index < features.lastIndex) {
                        Divider(startIndent = 16.dp + 30.dp + 16.dp, endIndent = 0.dp, color = colors.divider)
                    }
                }
            }
        }

        // 自创识屏：功能根页最底部总开关（不属于任何 PageSpec 子页，关了入口只提示不抓屏）
        CouiCard(
            title = "自创识屏",
            footer = "开启后，「更多应用」面板里的「欧泡识屏」会抓取当前屏幕，识别文字、链接与二维码并给出结果面板。",
        ) {
            CouiSwitchRow(
                title = "欧泡自创识屏",
                summary = "抓屏识别当前页面的文字、链接与二维码",
                checked = ownScreenOcr,
                onCheckedChange = {
                    ownScreenOcr = it
                    Cfg.save(Cfg.K_OWN_SCREEN_OCR, it)
                    Cfg.push()
                },
            )
            // 单指长按弹识别胶囊（和 Aicy 识屏一样）：总开关开着才显示
            if (ownScreenOcr) {
                Divider(startIndent = 16.dp + 30.dp + 16.dp, endIndent = 0.dp, color = colors.divider)
                CouiSwitchRow(
                    title = "长按识别手势：单指 / 双指",
                    summary = if (ocrSingleFinger) {
                        "当前：单指长按 → 弹出 识屏 / 识曲 / 识图 / 识视频 胶囊"
                    } else {
                        "当前：双指长按 → 直接识屏；打开本项切换为单指长按弹胶囊"
                    },
                    checked = ocrSingleFinger,
                    onCheckedChange = {
                        ocrSingleFinger = it
                        Cfg.save(Cfg.K_OCR_ONE_FINGER, it)
                        Cfg.push()
                    },
                )
            }
            // 精确图片框：总开关开着才显示（关着时这行没有意义）。整行点击 → 系统「无障碍」设置页，
            // 用户在那里打开「欧泡识屏图片坐标」后返回，ON_RESUME 让摘要里的状态跟着变。
            if (ownScreenOcr) {
                Divider(startIndent = 16.dp + 30.dp + 16.dp, endIndent = 0.dp, color = colors.divider)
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
                    onClick = { AccessibilityImageBounds.openSettings(a11yCtx) },
                ) {
                    CouiText("精确图片框（无障碍）", kind = CouiTextKind.ItemTitle, color = colors.title)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 日志

@Composable
private fun LogPage() {
    val colors = rememberPageColors()
    val scroll = PageScroll.of("log")
    val center = MainActivity.logCenter
    // setMode 后 revision.intValue++ 触发本页重组；不读它的话 level（普通值）
    // 停在组合期快照，菜单选完不刷新，要重开页面才生效（用户 2026-11-26 报告）。
    androidx.compose.runtime.mutableIntStateOf(center?.revision?.intValue ?: 0).intValue
    val diag = center?.diagnostic?.value ?: "尚未运行诊断"
    val running = center?.running?.value == true
    var levelMenu by remember { mutableStateOf(false) }
    var exportMsg by remember { mutableStateOf("打包 oupao_ocr.log + LSPosed 日志并分享") }
    var exporting by remember { mutableStateOf(false) }
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val level = center?.mode ?: 0
    // 3278：两档 —— 详细（默认）/ 关闭
    val levelNames = listOf("详细", "关闭")
    val levelSummaries = listOf("记录全部过程日志（默认）", "不记录任何日志")
    val levelIdx = if (level == 2) 1 else 0
    val anchor = rememberCouiMenuAnchor()

    PageScaffold(
        title = "诊断与日志",
        scroll = scroll,
        intro = "让每一次运行，都清晰可见。",
        bottomBar = { ShellTabBar(2) },
    ) {
        CouiCard(title = "诊断") {
            Item(
                summary = {
                    CouiText(
                        if (running) "正在读取运行状态…" else "进入模块时已自动运行",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary,
                    )
                },
                trailing = {
                    CouiText(
                        if (running) "诊断中…" else "已完成",
                        kind = CouiTextKind.ItemValue,
                        color = if (running) colors.summary else colors.accent,
                    )
                },
            ) {
                CouiText("运行诊断", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
            CouiText(
                diag,
                Modifier.fillMaxWidth().padding(horizontal = CouiPageDefaults.rowPadding, vertical = 14.dp),
                kind = CouiTextKind.ItemSummary,
                color = colors.summary,
            )
        }

        CouiCard(title = "日志级别") {
            Item(
                modifier = Modifier.couiMenuAnchor(anchor),
                onClick = { anchor.open { levelMenu = true } },
                summary = {
                    CouiText(levelSummaries[levelIdx], kind = CouiTextKind.ItemSummary, color = colors.summary)
                },
                trailing = { ValueWithPopup(levelNames[levelIdx], colors.accent) },
            ) {
                CouiText("记录方式", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }
        Menu(
            expanded = levelMenu,
            onDismissRequest = { levelMenu = false },
            items = levelNames.mapIndexed { index, name ->
                CouiMenuItem(value = index, text = name, checked = levelIdx == index)
            },
            onItemClick = { item ->
                center?.setMode(if (item.value == 0) 0 else 2)
                levelMenu = false
            },
            anchor = anchor,
            headerText = "日志级别",
        )

        CouiCard(title = "导出", footer = "导出会一并打包 LSPosed 模块日志，方便定位问题。") {
            Item(
                summary = { CouiText(exportMsg, kind = CouiTextKind.ItemSummary, color = colors.summary) },
                trailing = {
                    CouiText(
                        if (exporting) "导出中…" else "分享",
                        kind = CouiTextKind.ItemValue,
                        color = colors.accent,
                    )
                },
                onClick = {
                    if (!exporting) {
                        exporting = true
                        exportMsg = "正在导出并打包…"
                        Thread {
                            val r = LogExport.exportAndShare(appCtx)
                            exportMsg = r
                            exporting = false
                        }.start()
                    }
                },
            ) {
                CouiText("一键导出日志", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }

        LoadingDialog(
            visible = exporting,
            message = "正在打包日志…",
        )
    }
}

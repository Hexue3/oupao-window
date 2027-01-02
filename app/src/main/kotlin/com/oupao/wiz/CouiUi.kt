package com.oupao.wiz

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiSingleChoiceItem
import com.itos.coui.dialog.SingleChoiceDialog
import com.itos.coui.layout.CouiPageColors
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider as CouiDividerLine
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.scroll.rememberCouiOverscrollEffect
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.slider.CouiSliderDefaults
import com.itos.coui.slider.Slider as CouiSliderBase
import com.itos.coui.switch.CouiSwitchDefaults
import com.itos.coui.switch.Switch as CouiSwitchBase
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiTextBase
import com.itos.coui.text.rememberCouiTextStyle
import com.itos.coui.theme.CouiColorScheme
import com.itos.coui.theme.CouiTheme
import com.itos.coui.theme.LocalCouiTextStyle
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.LargeTopAppBar
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.icons.CouiIcons

/**
 * COUI（ColorOS 17 凝光视效）落地层。
 *
 * 这一层只做两件事：
 *  1) 把系统「显示与亮度 → 暗色模式」的三档（ui_night_mode 0 自动 / 1 关 / 2 开）同步成
 *     Compose 状态，切档、定时切换、改强度时整棵界面立即换色；
 *  2) 给页面提供统一外观的 COUI 组件封装（页面壳 / 卡片 / 行 / 开关 / 滑条 / 分段 / 单选弹窗）。
 *     业务逻辑与开关读写路径全部留在 Pages.kt，这里不碰 Cfg。
 */
internal object CouiDark {
    /** 每次系统暗色设置/配置变化 +1，用来触发整棵 Compose 树重新取色。 */
    val revision = mutableIntStateOf(0)
    private var installed = false

    fun watch(ctx: Context) {
        if (installed) return
        installed = true
        runCatching {
            val app = ctx.applicationContext
            val handler = Handler(Looper.getMainLooper())
            app.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor("ui_night_mode"), false,
                object : ContentObserver(handler) {
                    override fun onChange(selfChange: Boolean) {
                        revision.intValue++
                    }
                },
            )
            app.contentResolver.registerContentObserver(
                Settings.System.getUriFor("DarkMode_style_key"), false,
                object : ContentObserver(handler) {
                    override fun onChange(selfChange: Boolean) {
                        revision.intValue++
                    }
                },
            )
            // ColorOS 三档暗色的实际亮度阈值（页面/卡片）也挂在 Global 上，改档位时同步刷新。
            val levelObserver = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    revision.intValue++
                }
            }
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor("DarkMode_BackgroundMaxL"), false, levelObserver
            )
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor("DarkMode_DialogBgMaxL"), false, levelObserver
            )
            app.registerComponentCallbacks(object : ComponentCallbacks {
                override fun onConfigurationChanged(newConfig: Configuration) {
                    revision.intValue++
                }

                override fun onLowMemory() = Unit
            })
        }
    }
}

/** 当前系统是否暗色：三档优先，自动档跟系统实际配置。 */
@Composable
internal fun rememberSystemDark(): Boolean {
    val ctx = LocalContext.current
    val cfg = LocalConfiguration.current
    val rev = CouiDark.revision.intValue
    LaunchedEffect(Unit) { CouiDark.watch(ctx) }
    return remember(cfg.uiMode, rev) { Dark.isNight() }
}

/**
 * 整棵设置界面的 COUI 主题。
 *
 * 底色/卡片色跟 ColorOS 三档暗色的系统亮度阈值走（与 MainActivity / Ui.pageBg() 页面一致），
 * 避免模块界面和「更多应用」这类 View 页切来切去时出现色差。
 */
@Composable
internal fun CouiShellTheme(dark: Boolean, content: @Composable () -> Unit) {
    val bgL = if (dark) Ui.sysL("DarkMode_BackgroundMaxL", 0) else 0
    val cardL = if (dark) {
        var l = Ui.sysL("DarkMode_DialogBgMaxL", 14)
        val cap = bgL + 14
        if (l > cap) l = cap
        if (l < 8) l = 8
        l
    } else 0
    val pageColor = if (dark) Color(Ui.lGray(bgL)) else Color(0xFFF5F5F7.toInt())
    val cardColor = if (dark) Color(Ui.lGray(cardL)) else Color.White
    val scheme = remember(dark, bgL, cardL) {
        if (dark) {
            CouiColorScheme(
                accent = Color(0xFF5C9DFF),
                onAccent = Color.White,
                surface = cardColor,
                container = cardColor,
                onSurface = Color(0xE6FFFFFF.toInt()),
                onSurfaceVariant = Color(0x99FFFFFF.toInt()),
                outlineVariant = Color(0x1FFFFFFF),
                background = pageColor,
                card = cardColor,
            )
        } else {
            CouiColorScheme(
                accent = Color(0xFF3482FF),
                onAccent = Color.White,
                surface = cardColor,
                container = cardColor,
                onSurface = Color(0xE6000000.toInt()),
                onSurfaceVariant = Color(0x99000000.toInt()),
                outlineVariant = Color(0x14000000),
                background = pageColor,
                card = cardColor,
            )
        }
    }
    CouiTheme(darkTheme = dark, colorScheme = scheme, content = content)
}

@Composable
internal fun rememberPageColors(): CouiPageColors = CouiPageDefaults.themeColors()

// ---------------------------------------------------------------- 文本与图标

/** COUI 文本的薄封装：原入口第一个参数是 Modifier，这里统一成 (text, ...) 方便页面调用。 */
@Composable
internal fun CouiText(
    text: String,
    modifier: Modifier = Modifier,
    kind: CouiTextKind,
    color: Color,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    CouiTextBase(
        text = text,
        modifier = modifier,
        kind = kind,
        color = color,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 设置行说明：默认折叠成一行（超出省略），超过一行时左侧给一个箭头（收起=向下，展开=向上），
 * 点箭头原地展开/收起。一行放得下就完全不显示箭头。
 */
@Composable
internal fun ExpandableSummary(text: String, color: Color, modifier: Modifier = Modifier) {
    val style = rememberCouiTextStyle(CouiTextKind.ItemSummary)
    var expanded by remember(text) { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val maxW = constraints.maxWidth
        val measurer = rememberTextMeasurer()
        val fitsOneLine = remember(text, maxW, style) {
            maxW <= 0 || measurer.measure(
                text = AnnotatedString(text),
                style = style,
                maxLines = 2,
                constraints = Constraints(maxWidth = maxW),
            ).lineCount == 1
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            if (!fitsOneLine) {
                ChevronArrow(
                    color,
                    up = expanded,
                    Modifier.padding(top = 3.dp).clickable { expanded = !expanded },
                )
                Spacer(Modifier.width(4.dp))
            }
            CouiText(
                text,
                Modifier.weight(1f),
                kind = CouiTextKind.ItemSummary,
                color = color,
                maxLines = if (expanded || fitsOneLine) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 单个折线箭头：up=false 向下（收起态），up=true 向上（展开态）。 */
@Composable
private fun ChevronArrow(color: Color, up: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val x0 = w * 0.20f
        val x1 = w - x0
        val yEdge = if (up) h * 0.66f else h * 0.34f
        val yTip = if (up) h * 0.34f else h * 0.66f
        val stroke = w * 0.11f
        drawLine(color, Offset(x0, yEdge), Offset(w / 2f, yTip), stroke, StrokeCap.Round)
        drawLine(color, Offset(w / 2f, yTip), Offset(x1, yEdge), stroke, StrokeCap.Round)
    }
}

/** COUI 图标：统一按内容色 tint；矢量图标本身带日夜色。 */
@Composable
internal fun CouiIcon(
    vector: ImageVector,
    tint: Color,
    size: Dp = 24.dp,
    description: String? = null,
    modifier: Modifier = Modifier,
) {
    Image(
        imageVector = vector,
        contentDescription = description,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint),
    )
}

// ---------------------------------------------------------------- 页面壳

/**
 * 本窗口真实的顶部安全区（px）。
 *
 * 这台机上 MainActivity 是 edge-to-edge，但它自己的根布局把系统栏 inset 消费掉了，
 * 于是 Compose 的 `WindowInsets.statusBars` 恒为 0（实测 sbPx=0）。顶栏需要真正的
 * 状态栏高度，所以直接读 View 的 rootWindowInsets；拿不到再退回 MainActivity.sbH。
 */
@Composable
internal fun statusBarTopPx(): Int {
    val view = androidx.compose.ui.platform.LocalView.current
    return remember(view) {
        runCatching {
            view.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.statusBars())?.top
        }.getOrNull()?.takeIf { it > 0 } ?: MainActivity.sbH
    }
}

@Composable
internal fun statusBarTop(): Dp = with(LocalDensity.current) { statusBarTopPx().toDp() }

/**
 * 一页设置的标准壳：折叠大标题顶栏 + COUI 正文滚动（带原厂回弹）+ 可选底栏。
 *
 * 顶栏与底栏都放在 COUI Scaffold 的栏位里，因此正文会被自动录制为背景源 ——
 * 顶栏的渐进模糊和底栏的凝光玻璃都是真采样，不是手绘仿玻璃。
 */
@Composable
internal fun PageScaffold(
    title: String,
    scroll: ScrollState,
    onBack: (() -> Unit)? = null,
    intro: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    /** 吸顶插槽：固定在顶栏下方、不随页面滚动（Flyme菜单页的实时预览用） */
    sticky: (@Composable () -> Unit)? = null,
    /** 吸顶插槽在正文首屏预留的占位高度（dp），避免上方卡片被悬浮面板盖住 */
    stickyHeightDp: Int = 196,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val density = LocalDensity.current
    val topInsetPx = statusBarTopPx()
    val behavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(
        canScroll = { scroll.maxValue > 0 },
    )
    val overscroll = rememberCouiOverscrollEffect()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(behavior.nestedScrollConnection),
        containerColor = colors.background,
        bottomBar = bottomBar,
        topBar = {
            LargeTopAppBar(
                title = { BasicText(title, style = LocalCouiTextStyle.current) },
                navigationIcon = { if (onBack != null) BackButton(onBack) },
                actions = actions,
                scrollBehavior = behavior,
                dark = dark,
                colors = CouiTopAppBarDefaults.colors(titleColor = colors.title, dark = dark),
                // Compose 在本窗口读不到系统栏 inset（被 Activity 根布局消费成 0），
                // 这里显式把状态栏高度交给顶栏，标题/返回钮才不会压到状态栏上。
                windowInsets = if (topInsetPx > 0) WindowInsets(0, topInsetPx, 0, 0) else WindowInsets(0, 0, 0, 0),
            )
        },
    ) { padding ->
        val contentPadding = remember(behavior, padding, density) {
            behavior.state.contentPadding(padding, density)
        }
        if (sticky == null) {
            Column(
                Modifier
                    .fillMaxSize()
                    .couiVerticalScroll(scroll, overscrollEffect = overscroll)
                    .padding(contentPadding)
                    .consumeWindowInsets(padding),
            ) {
                if (!intro.isNullOrBlank()) PageIntro(intro)
                content()
                Spacer(Modifier.height(CouiPageDefaults.groupSpacing))
            }
        } else {
            // 独立悬浮：滚动列保持与普通页面一致（顶栏背景取样不受影响），
            // 悬浮面板作为同层兄弟按 top padding 定位在顶栏下方。
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .couiVerticalScroll(scroll, overscrollEffect = overscroll)
                        .padding(contentPadding)
                        .consumeWindowInsets(padding),
                ) {
                    // 首屏给悬浮面板留出高度，避免下面的内容一进来就被盖住
                    Spacer(Modifier.height(stickyHeightDp.dp))
                    if (!intro.isNullOrBlank()) PageIntro(intro)
                    content()
                    Spacer(Modifier.height(CouiPageDefaults.groupSpacing))
                }
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(
                            start = 24.dp,
                            end = 24.dp,
                            top = contentPadding.calculateTopPadding() + 8.dp,
                        )
                        .shadow(5.dp, androidx.compose.foundation.shape.RoundedCornerShape(26.dp)),
                ) {
                    sticky()
                }
            }
        }
    }
}

/** 顶栏返回钮：API 34+ 用 COUI 浮动按钮，低版本退回普通点击区。 */
@Composable
internal fun BackButton(onBack: () -> Unit) {
    val colors = rememberPageColors()
    if (Build.VERSION.SDK_INT >= 34) {
        TopAppBarButton(onClick = onBack) {
            CouiIcon(CouiIcons.Filled.Back, colors.title, 24.dp, "返回")
        }
    } else {
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            CouiIcon(CouiIcons.Filled.Back, colors.title, 24.dp, "返回")
        }
    }
}

/** 页面说明：与 Group 标题同一条 32dp 基线。 */
@Composable
internal fun PageIntro(text: String) {
    val colors = rememberPageColors()
    CouiText(
        text,
        Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 4.dp),
        kind = CouiTextKind.ItemSummary,
        color = colors.summary,
    )
}

// ---------------------------------------------------------------- 列表件

/** COUI 分组卡片（自带 16dp 页边距与 squircle 圆角）。 */
@Composable
internal fun CouiCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = rememberPageColors()
    Group(modifier = modifier, title = title, footer = footer, colors = colors, content = content)
}

/** 一行设置：图标 + 标题 + 说明 + 右侧内容，整行可点。 */
@Composable
internal fun CouiRow(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = rememberPageColors()
    Item(
        icon = icon?.let { vector -> { CouiIcon(vector, colors.accent) } },
        iconSize = 28.dp,
        summary = summary?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
        trailing = trailing ?: {},
        onClick = onClick,
    ) {
        CouiText(title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

@Composable
internal fun CouiDivider(startIndent: Dp = CouiPageDefaults.rowPadding) {
    val colors = rememberPageColors()
    CouiDividerLine(startIndent = startIndent, endIndent = 0.dp, color = colors.divider)
}

/** 整行开关：Item 只负责排版，toggleable 承担整行点击与无障碍，Switch 不再接点击。 */
@Composable
internal fun CouiSwitchRow(
    title: String,
    summary: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Item(
        modifier = Modifier.toggleable(
            value = checked,
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        summary = summary?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
        trailing = {
            CouiSwitchBase(
                checked = checked,
                onCheckedChange = null,
                interactionSource = source,
                onDragCheckedChange = if (enabled) onCheckedChange else null,
                enabled = enabled,
                dark = dark,
                colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
            )
        },
    ) {
        CouiText(title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

/** 开关控件本身（用于行尾、不与整行点击共享状态的自定义行）。 */
@Composable
internal fun CouiSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val dark = CouiTheme.isDark
    CouiSwitchBase(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        dark = dark,
        colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
    )
}

@Composable
internal fun CouiSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val dark = CouiTheme.isDark
    CouiSliderBase(
        modifier = Modifier.fillMaxWidth(),
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        dark = dark,
        colors = CouiSliderDefaults.colors(CouiTheme.colorScheme.accent, dark),
        onValueChangeFinished = onValueChangeFinished,
    )
}

/** 带「默认值蓝色小圆点」的滑条：蓝点位置按 sliderDefault 在 [min,max] 中的比例叠加（与其它页一致） */
@Composable
internal fun SliderWithDefaultDot(
    value: Float,
    min: Int,
    max: Int,
    sliderDefault: Int,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Box(Modifier.fillMaxWidth()) {
        CouiSlider(value, min.toFloat()..max.toFloat(), steps, onValueChange, onValueChangeFinished)
        val dotColor = CouiTheme.colorScheme.accent
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            if (max > min && sliderDefault in min..max) {
                val f = (sliderDefault - min).toFloat() / (max - min).toFloat()
                val inset = 10.dp.toPx()
                val x = inset + (size.width - inset * 2f) * f
                drawCircle(
                    color = Color.White.copy(alpha = 0.95f),
                    radius = 3.4.dp.toPx(),
                    center = androidx.compose.ui.geometry.Offset(x, size.height / 2f),
                )
                drawCircle(
                    color = dotColor,
                    radius = 2.1.dp.toPx(),
                    center = androidx.compose.ui.geometry.Offset(x, size.height / 2f),
                )
            }
        }
    }
}

/**
 * 通用数值输入弹窗（COUI InputDialog）：点滑条上的数值胶囊即可输入精确数字。
 * 超范围时显示错误提示并禁用确认；支持回车直接确认（onDone 里自行处理）。
 */
@Composable
internal fun NumberInputDialog(
    visible: Boolean,
    title: String,
    current: Int,
    min: Int,
    max: Int,
    unit: String = "",
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(visible, current) { mutableStateOf(TextFieldValue(if (visible) current.toString() else "", selection = TextRange(if (visible) current.toString().length else 0))) }
    val parsed = text.text.trim().toIntOrNull()
    val error = text.text.isNotEmpty() && (parsed == null || parsed !in min..max)
    val counterText = "范围 $min ~ $max" + if (unit.isNotBlank()) " $unit" else ""
    com.itos.coui.dialog.InputDialog(
        visible = visible,
        value = text,
        onValueChange = { v: TextFieldValue -> text = v },
        onDismissRequest = onDismiss,
        clearContentDescription = "清空",
        accent = CouiTheme.colorScheme.accent,
        title = title,
        message = "当前 $current$unit，输入精确数值（$min~$max）",
        placeholder = current.toString(),
        counter = if (error) "请输入 $min ~ $max 之间的整数" else counterText,
        counterIsError = error,
        confirmAction = com.itos.coui.dialog.CouiDialogAction(
            text = "确定",
            enabled = !error && parsed != null,
            onClick = {
                val v = parsed?.coerceIn(min, max)
                if (v != null && !error) { onConfirm(v); onDismiss() }
            },
        ),
        dismissAction = com.itos.coui.dialog.CouiDialogAction(text = "取消", onClick = onDismiss),
        dark = CouiTheme.isDark,
    )
}

/**
 * 行内分段选择：标题/说明一行，下面一颗 COUI SegmentedControl（普通填色版，适合放在 Group 里）。
 * 只用于 2~3 个短选项；长选项走 [ChoiceDialog]。
 */
@Composable
internal fun CouiSegmentedRow(
    title: String,
    summary: String?,
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val safe = selectedIndex.coerceIn(0, labels.lastIndex)
    Column(Modifier.fillMaxWidth().padding(horizontal = CouiPageDefaults.rowPadding, vertical = 12.dp)) {
        CouiText(title, kind = CouiTextKind.ItemTitle, color = colors.title)
        if (!summary.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            ExpandableSummary(summary, colors.summary)
        }
        Spacer(Modifier.height(10.dp))
        SegmentedControl(
            modifier = Modifier.fillMaxWidth(),
            labels = labels,
            selectedIndex = safe,
            onSelected = onSelected,
            dark = dark,
            commitOnRelease = true,
        )
    }
}

/**
 * 单选弹窗：标题固定在顶部、选项列表独立滚动、点选即提交（与旧版弹窗一致）。
 * 第三参数 [current] 不在候选项里（例如斜滑位置历史上的「关闭」态）时不做任何高亮。
 */
@Composable
internal fun ChoiceDialog(
    show: Boolean,
    title: String,
    labels: List<String>,
    codes: List<String>,
    current: String,
    enabledOf: (String) -> String? = { null },
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleChoiceDialog(
        visible = show,
        title = title,
        items = labels.mapIndexed { index, label ->
            val code = codes[index]
            val hint = enabledOf(code)
            CouiSingleChoiceItem(
                value = code,
                text = if (hint.isNullOrBlank()) label else "$label（$hint）",
                enabled = hint.isNullOrBlank(),
            )
        },
        selectedValue = current.takeIf { codes.contains(it) },
        onItemSelected = { onPick(it) },
        onDismissRequest = onDismiss,
        actionRows = listOf(listOf(CouiDialogAction(text = "取消", onClick = onDismiss))),
    )
}

// ---------------------------------------------------------------- 滚动位置

/** 每个设置页独立的滚动状态：弹窗开关、重组或短暂离开组合都不丢位置。 */
internal object PageScroll {
    private val states = mutableMapOf<String, ScrollState>()
    fun of(key: String): ScrollState = states.getOrPut(key) { ScrollState(0) }
}

/** 功能目录等 LazyColumn 的列表位置同样跨子页进出保持。 */
internal object PageListScroll {
    private val states = mutableMapOf<String, LazyListState>()
    fun of(key: String): LazyListState = states.getOrPut(key) { LazyListState() }
}

// ---------------------------------------------------------------- 小件

/** 小圆点状态徽标（运行环境用）。 */
@Composable
internal fun StatusPill(text: String, ok: Boolean) {
    val colors = rememberPageColors()
    val bg = if (ok) colors.accent.copy(alpha = 0.14f) else colors.summary.copy(alpha = 0.12f)
    val fg = if (ok) colors.accent else colors.summary
    Box(
        Modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        CouiText(text, kind = CouiTextKind.ItemValue, color = fg, maxLines = 1)
    }
}

/** 行尾的「当前值 + 选择箭头」：COUI 设置页选择行的标准样式。 */
@Composable
internal fun ValueWithPopup(value: String, color: Color = rememberPageColors().accent) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CouiText(value, kind = CouiTextKind.ItemValue, color = color, textAlign = TextAlign.End, maxLines = 1)
        CouiIcon(CouiIcons.Filled.Popup, color, 16.dp)
    }
}

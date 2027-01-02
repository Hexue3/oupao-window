package com.oupao.wiz

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.Scaffold
import com.itos.coui.text.CouiTextKind
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 扇形菜单「高级设置」面板（page 19）。
 *
 * 单屏一体面板：画布 + 内置底部控制区全部封装在同一张面板卡片里，页面本身不滚动。
 * 松手收起、聚合支付、斜滑呼出位置均不接管，仍由 Flyme菜单页控制。
 */
@Composable
internal fun FanAdvPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val colors = rememberPageColors()
    var enabled by remember { mutableStateOf(Cfg.fanAdvOn()) }
    var previewOn by remember { mutableStateOf(false) }
    // 离开高级设置页时自动收起屏幕上的试看窗，避免残留
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                val i = android.content.Intent("io.github.hexue3.oupao.FAN_PREV")
                    .setPackage("android").putExtra("hide", true)
                ctx.sendBroadcast(i)
            }
        }
    }
    var rev by remember { mutableIntStateOf(0) }
    var side by remember { mutableIntStateOf(2) }
    var tab by remember { mutableIntStateOf(0) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    // 面板内拖动滑条时的实时快照（松手落盘后清空）
    var liveSnap by remember { mutableStateOf<FanAdv.Snapshot?>(null) }

    fun reload() {
        FanAdv.invalidate()
        liveSnap = null
        FanAdv.livePreview = null
        rev++
        fanAdvRev.value++
    }

    fun commitStr(key: String, value: String) {
        Cfg.saveStr(key, value)
        reload()
    }

    val snap = liveSnap ?: remember(rev) { FanAdv.loadSnapshot() }
    // 只在影响环数量/内容来源的参数变化时重算三环列表（避免拖动尺寸/间距时每帧读 prefs 掉帧）
    val items = remember(rev, side, snap.contentIn, snap.contentOut, snap.angleDeg) { FlyFanH.menuListsFor(ctx, side) }
    val (inList, mainList, outList) = items

    val topInset = with(LocalDensity.current) { WindowInsets.statusBars.getTop(LocalDensity.current).toDp() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.background,
        topBar = {
            Row(
                Modifier.fillMaxWidth().padding(top = topInset).height(56.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.width(44.dp).height(40.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.foundation.Canvas(Modifier.width(20.dp).height(20.dp)) {
                        val w = size.width; val h = size.height
                        drawLine(colors.title, androidx.compose.ui.geometry.Offset(w * 0.15f, h * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.85f, h * 0.5f), strokeWidth = 4f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        drawLine(colors.title, androidx.compose.ui.geometry.Offset(w * 0.15f, h * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.55f, h * 0.15f), strokeWidth = 4f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        drawLine(colors.title, androidx.compose.ui.geometry.Offset(w * 0.15f, h * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.55f, h * 0.85f), strokeWidth = 4f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
                CouiText("扇形高级设置", kind = CouiTextKind.TopBar, color = colors.title)
            }
        },
    ) { padding ->
        // 单屏一体面板：唯一一张大卡片，里面顶部工具条 → 画布 → 底部内置选项区，全部在面板里完成
        Box(Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 4.dp)) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.card)
                    .border(1.dp, colors.divider, RoundedCornerShape(22.dp))
                    .padding(12.dp),
            ) {
                // ① 顶部开关行：高级总开关 + 左/右角 + 屏幕试看 + 复位
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        CouiText("启用高级扇形设置", kind = CouiTextKind.ItemTitle, color = colors.title)
                        CouiText(if (enabled) "已接管（收起/支付/位置除外）" else "当前关闭，启用后生效",
                            kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 1)
                    }
                    CouiSwitch(
                        checked = enabled,
                        onCheckedChange = { on -> enabled = on; Cfg.save(Cfg.K_FAN_ADV_ON, on); reload() },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("左角" to 1, "右角" to 2).forEach { (label, sd) ->
                        PanelChip(label, side == sd, Modifier.weight(1f)) { side = sd; selectedKey = null }
                    }
                    PanelChip(if (previewOn) "关闭试看" else "屏幕试看", previewOn, Modifier.weight(1.3f), accentBg = !previewOn) {
                        previewOn = !previewOn
                        val intent = android.content.Intent("io.github.hexue3.oupao.FAN_PREV")
                            .setPackage("android")
                            .putExtra("side", side)
                            .putExtra("hide", !previewOn)
                        (ctx as? android.app.Activity)?.sendBroadcast(intent)
                    }
                    PanelChip("复位", false, Modifier.weight(0.9f)) {
                        FanAdv.clearSlotPoses(); selectedKey = null; reload()
                    }
                }
                Spacer(Modifier.height(8.dp))

                // ② 拖拽画布（自适应高度：给底部选项区留足 250~320dp）
                FanDragCanvas(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 170.dp, max = 300.dp),
                    ctx = ctx, side = side, snap = snap,
                    inList = inList, mainList = mainList, outList = outList,
                    selectedKey = selectedKey, rev = rev,
                    onSelect = { selectedKey = it },
                    onMovePose = { key, pose ->
                        FanAdv.saveSlotPose(key, pose)
                        FanAdv.invalidate()
                        liveSnap = null
                        rev++
                    },
                    onPreviewLive = { key, pose ->
                        // 只在面板内内存预览（与底部滑条 p1/p2 同一 liveSnap 机制）
                        val cur = liveSnap ?: FanAdv.loadSnapshot()
                        val m = LinkedHashMap(cur.poses)
                        m[key] = pose
                        liveSnap = cur.copy(poses = m)
                    },
                )
                Spacer(Modifier.height(8.dp))

                // ③ 面板内置选项区：6 个分类标签切换（点「选中」自动跳到当前选中气泡精调）
                val tabs = listOf("精调", "尺寸", "扇形", "内环", "外环", "模板")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tabs.forEachIndexed { i, name ->
                        val on = if (i == 0) (tab == 0 || selectedKey != null && tab == -1) else tab == i
                        val realOn = tab == i
                        PanelChip(name, realOn, Modifier.weight(1f)) {
                            tab = i
                            if (i == 0) selectedKey = selectedKey
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                // 选项内容区：固定高度无滚动 Column（所有分类最多 5 行，240dp 一屏全放下）。
                // 不用 verticalScroll：避免纵向滚动手势与横向滑条争夺 touch slop（Pages.kt 好滑的滑条同样不在 verticalScroll 里）。
                Column(
                    Modifier.fillMaxWidth().height(248.dp),
                ) {
                    when (tab) {
                        0 -> {
                            val sk = selectedKey
                            if (sk != null) {
                                SlotPanelContent(sk, snap, rev, onPreview = { p ->
                                    val cur = liveSnap ?: FanAdv.loadSnapshot()
                                    val m = LinkedHashMap(cur.poses)
                                    m[sk] = p
                                    liveSnap = cur.copy(poses = m)
                                }, onCommit = { p ->
                                    if (p == null) {
                                        // 吸附回环：立即重读以显示环默认位置
                                        FanAdv.saveSlotPose(sk, null); reload()
                                    } else {
                                        FanAdv.saveSlotPose(sk, p); reload()
                                    }
                                })
                            } else {
                                HintLine("在上方画布点一下任意气泡（或虚线空槽），即可在这里精调它的角度、半径和大小；也可直接按住拖动。")
                            }
                        }
                        1 -> {
                            val p1: (String, Int) -> Unit = { k, v -> liveSnap = FanAdv.withField(liveSnap ?: FanAdv.loadSnapshot(), k, v) }
                            val c1: (String, Int) -> Unit = { k, v -> commitStr(k, v.toString()) }
                            PanelSlider("扇区大小", Cfg.K_FAN_ADV_SCALE, snap.scalePct, 60, 160, "%", rev, p1, c1)
                            PanelSlider("图标大小", Cfg.K_FAN_ADV_ICON, snap.iconPct, 50, 200, "%", rev, p1, c1)
                            PanelSlider("触发范围", Cfg.K_FAN_ADV_RANGE, snap.rangeDp, 24, 120, "dp", rev, p1, c1)
                            PanelSlider("选中放大", Cfg.K_FAN_ADV_SEL_BOOST, snap.selBoostPct, 100, 160, "%", rev, p1, c1)
                            PanelSlider("背景压暗", Cfg.K_FAN_ADV_DIM, snap.dimPct, 0, 60, "%", rev, p1, c1)
                        }
                        2 -> {
                            val p2: (String, Int) -> Unit = { k, v -> liveSnap = FanAdv.withField(liveSnap ?: FanAdv.loadSnapshot(), k, v) }
                            val c2: (String, Int) -> Unit = { k, v -> commitStr(k, v.toString()) }
                            PanelSlider("扇形张角", Cfg.K_FAN_ADV_ANGLE, snap.angleDeg, 20, 110, "°", rev, p2, c2)
                            PanelSlider("展开朝向", Cfg.K_FAN_ADV_DIR, snap.dirDeg, -25, 25, "°", rev, p2, c2)
                            PanelSlider("圆心内缩", Cfg.K_FAN_ADV_ORIGIN_IN, snap.originInDp, -40, 120, "dp", rev, p2, c2)
                            PanelSlider("圆心抬高", Cfg.K_FAN_ADV_ORIGIN_UP, snap.originUpDp, -40, 120, "dp", rev, p2, c2)
                        }
                        3 -> {
                            val p3: (String, Int) -> Unit = { k, v -> liveSnap = FanAdv.withField(liveSnap ?: FanAdv.loadSnapshot(), k, v) }
                            val c3: (String, Int) -> Unit = { k, v -> commitStr(k, v.toString()) }
                            PanelChoice("内容来源", listOf("面板" to "pins", "最近" to "recent", "隐藏" to "off"), snap.contentIn) { v -> commitStr(Cfg.K_FAN_ADV_CONTENT_IN, v) }
                            PanelSlider("内环间距", Cfg.K_FAN_ADV_GAP_IN, snap.gapInPct, 0, 80, "%", rev, p3, c3)
                            PanelSlider("角度偏转", Cfg.K_FAN_ADV_SHIFT_IN, snap.shiftInDeg.toInt(), -30, 30, "°", rev, p3, c3)
                            PanelSlider("张角系数", Cfg.K_FAN_ADV_FACTOR_IN, snap.factorInPct, 40, 160, "%", rev, p3, c3)
                            PanelSlider("图标倍率", Cfg.K_FAN_ADV_ISIZE_IN, snap.iconMulInPct, 40, 200, "%", rev, p3, c3)
                        }
                        4 -> {
                            val p4: (String, Int) -> Unit = { k, v -> liveSnap = FanAdv.withField(liveSnap ?: FanAdv.loadSnapshot(), k, v) }
                            val c4: (String, Int) -> Unit = { k, v -> commitStr(k, v.toString()) }
                            PanelChoice("内容来源", listOf("面板" to "pins", "最近" to "recent", "隐藏" to "off"), snap.contentOut) { v -> commitStr(Cfg.K_FAN_ADV_CONTENT_OUT, v) }
                            PanelSlider("外环间距", Cfg.K_FAN_ADV_GAP_OUT, snap.gapOutPct, 0, 80, "%", rev, p4, c4)
                            PanelSlider("角度偏转", Cfg.K_FAN_ADV_SHIFT_OUT, snap.shiftOutDeg.toInt(), -30, 30, "°", rev, p4, c4)
                            PanelSlider("张角系数", Cfg.K_FAN_ADV_FACTOR_OUT, snap.factorOutPct, 40, 160, "%", rev, p4, c4)
                            PanelSlider("图标倍率", Cfg.K_FAN_ADV_ISIZE_OUT, snap.iconMulOutPct, 40, 200, "%", rev, p4, c4)
                        }
                        5 -> {
                            val tpls = listOf("classic" to "经典", "compact" to "紧凑", "wide" to "宽屏", "ladder" to "阶梯", "trumpet" to "喇叭")
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                tpls.forEach { (id, name) ->
                                    PanelChip(name, false, Modifier.weight(1f)) {
                                        FanAdv.applyTemplate(id); reload()
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            HintLine("点上方模板会应用该套比例并清空手拖的单颗位置。松手收起、聚合支付、斜滑呼出位置仍在 Flyme菜单页调整。")
                            Spacer(Modifier.height(8.dp))
                            PanelChip("恢复高级设置全部默认参数", false, Modifier.fillMaxWidth()) {
                                FanAdv.clearSlotPoses()
                                listOf(
                                    Cfg.K_FAN_ADV_SCALE to "100", Cfg.K_FAN_ADV_ICON to "100", Cfg.K_FAN_ADV_RANGE to "40",
                                    Cfg.K_FAN_ADV_ANGLE to "74", Cfg.K_FAN_ADV_DIR to "0",
                                    Cfg.K_FAN_ADV_GAP_IN to "24", Cfg.K_FAN_ADV_GAP_OUT to "24",
                                    Cfg.K_FAN_ADV_SHIFT_IN to "0", Cfg.K_FAN_ADV_SHIFT_OUT to "0",
                                    Cfg.K_FAN_ADV_FACTOR_IN to "100", Cfg.K_FAN_ADV_FACTOR_OUT to "100",
                                    Cfg.K_FAN_ADV_ISIZE_IN to "115", Cfg.K_FAN_ADV_ISIZE_OUT to "118",
                                    Cfg.K_FAN_ADV_ORIGIN_IN to "0", Cfg.K_FAN_ADV_ORIGIN_UP to "0",
                                    Cfg.K_FAN_ADV_SEL_BOOST to "128", Cfg.K_FAN_ADV_DIM to "25",
                                    Cfg.K_FAN_ADV_CONTENT_IN to "pins", Cfg.K_FAN_ADV_CONTENT_OUT to "pins",
                                ).forEach { (k, v) -> Cfg.saveStr(k, v) }
                                reload()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallText(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    sp: Float = 12f,
    maxLines: Int = 1,
) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        modifier = modifier,
        style = androidx.compose.ui.text.TextStyle(color = color, fontSize = sp.sp),
        maxLines = maxLines,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
}

@Composable
private fun PanelChip(label: String, selected: Boolean, modifier: Modifier = Modifier, accentBg: Boolean = false, onClick: () -> Unit) {
    val colors = rememberPageColors()
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    selected -> colors.accent.copy(alpha = 0.18f)
                    accentBg -> colors.accent.copy(alpha = 0.11f)
                    else -> colors.summary.copy(alpha = 0.07f)
                }
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        SmallText(label, color = if (selected || accentBg) colors.accent else colors.title, sp = 12f)
    }
}

@Composable
private fun PanelSlider(
    label: String,
    key: String,
    value: Int,
    min: Int,
    max: Int,
    unit: String,
    rev: Int,
    onPreview: (String, Int) -> Unit,
    onCommit: (String, Int) -> Unit,
) {
    val colors = rememberPageColors()
    // 与 Pages.kt 好滑的 SliderRow 一致：记住本地状态只跟 key/rev 走。
    // 绝不用 remember(key, value)：拖动 onValueChange 会改外部 value（四舍五入整数），
    // 若 value 作 key 重建 cur，COUI Slider 内部浮点拖动值每帧被外部整数拽回 → 滑不动/弹回。
    var cur by remember(key, rev) { mutableStateOf(value.toFloat()) }
    var showInput by remember { mutableStateOf(false) }
    val def = ADV_DEFAULTS[key] ?: min
    // 行高必须 >= 48.dp：COUI Slider 内置 defaultMinSize(minHeight = 48.dp)，行高 < 48 会挤压触发 resize() → cancelGesture()
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallText(label, color = colors.title, modifier = Modifier.width(66.dp), sp = 12f)
        Box(Modifier.weight(1f)) {
            SliderWithDefaultDot(
                value = cur,
                min = min, max = max, sliderDefault = def,
                steps = 0,
                onValueChange = {
                    cur = it
                    onPreview(key, it.roundToInt())
                },
                onValueChangeFinished = { onCommit(key, cur.roundToInt()) },
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.width(50.dp).clip(RoundedCornerShape(12.dp)).background(colors.accent.copy(alpha = 0.10f))
                .clickable { showInput = true }.padding(vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            SmallText("${cur.roundToInt()}$unit", color = colors.accent, sp = 11f)
        }
    }
    NumberInputDialog(
        visible = showInput,
        title = label,
        current = cur.roundToInt(),
        min = min, max = max, unit = unit,
        onConfirm = { v -> cur = v.toFloat(); onCommit(key, v) },
        onDismiss = { showInput = false },
    )
}

private val ADV_DEFAULTS = mapOf(
    Cfg.K_FAN_ADV_SCALE to 100, Cfg.K_FAN_ADV_ICON to 100, Cfg.K_FAN_ADV_RANGE to 40,
    Cfg.K_FAN_ADV_SEL_BOOST to 128, Cfg.K_FAN_ADV_DIM to 25,
    Cfg.K_FAN_ADV_ANGLE to 74, Cfg.K_FAN_ADV_DIR to 0,
    Cfg.K_FAN_ADV_ORIGIN_IN to 0, Cfg.K_FAN_ADV_ORIGIN_UP to 0,
    Cfg.K_FAN_ADV_GAP_IN to 24, Cfg.K_FAN_ADV_SHIFT_IN to 0,
    Cfg.K_FAN_ADV_FACTOR_IN to 100, Cfg.K_FAN_ADV_ISIZE_IN to 115,
    Cfg.K_FAN_ADV_GAP_OUT to 24, Cfg.K_FAN_ADV_SHIFT_OUT to 0,
    Cfg.K_FAN_ADV_FACTOR_OUT to 100, Cfg.K_FAN_ADV_ISIZE_OUT to 118,
)

@Composable
private fun PanelChoice(label: String, options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
    val colors = rememberPageColors()
    Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallText(label, color = colors.title, modifier = Modifier.width(66.dp), sp = 12f)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            options.forEach { (text, code) ->
                PanelChip(text, current == code, Modifier.weight(1f)) { onPick(code) }
            }
        }
    }
}

@Composable
private fun SlotPanelContent(
    poseKey: String,
    snap: FanAdv.Snapshot,
    rev: Int,
    onPreview: (FanAdv.SlotPose) -> Unit,
    onCommit: (FanAdv.SlotPose?) -> Unit,
) {
    val colors = rememberPageColors()
    val parts = poseKey.split(":")
    val ring = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val idx = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val cap = FanAdv.ringCap(ring, snap.angleDeg).coerceAtLeast(1)
    val title = when (ring) {
        1 -> "内环第 ${idx + 1} 颗"
        2 -> "外环第 ${idx + 1} 颗"
        else -> if (idx == 0) "主环「更多」" else "主环第 $idx 个应用"
    }
    val curPose = snap.poses[poseKey]
    val defaultAng = FanAdv.ringAngle(ring, idx, cap, snap)
    val defaultR = when (ring) {
        1 -> (100 - snap.gapInPct).toFloat()
        2 -> (100 + snap.gapOutPct).toFloat()
        else -> 100f
    }
    val defaultS = if (ring == 1) snap.iconMulInPct else if (ring == 2) snap.iconMulOutPct else 100
    val effA = (curPose?.angDeg ?: defaultAng).roundToInt()
    val effR = (curPose?.rPct ?: defaultR).roundToInt()
    val effS = curPose?.sizeMul ?: defaultS

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SmallText(title + (if (curPose != null) "（已固定）" else "（跟随环）"), color = colors.accent, modifier = Modifier.weight(1f), sp = 12f)
            PanelChip("吸附回环", false, Modifier.width(80.dp)) { onCommit(null) }
        }
        SlotMiniSlider("方向角度", effA, -40, 130, defaultAng.roundToInt(), "°", rev, { onPreview(FanAdv.SlotPose(it.toFloat(), effR.toFloat(), effS)) }) { onCommit(FanAdv.SlotPose(it.toFloat(), effR.toFloat(), effS)) }
        SlotMiniSlider("半径距离", effR, 15, 200, defaultR.roundToInt(), "%", rev, { onPreview(FanAdv.SlotPose(effA.toFloat(), it.toFloat(), effS)) }) { onCommit(FanAdv.SlotPose(effA.toFloat(), it.toFloat(), effS)) }
        SlotMiniSlider("独立大小", effS, 40, 200, defaultS, "%", rev, { onPreview(FanAdv.SlotPose(effA.toFloat(), effR.toFloat(), it)) }) { onCommit(FanAdv.SlotPose(effA.toFloat(), effR.toFloat(), it)) }
    }
}

@Composable
private fun SlotMiniSlider(label: String, value: Int, min: Int, max: Int, def: Int, unit: String, rev: Int, onPreview: (Int) -> Unit, onDone: (Int) -> Unit) {
    val colors = rememberPageColors()
    var v by remember(label, rev) { mutableStateOf(value.toFloat()) }
    var showInput by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallText(label, color = colors.title, modifier = Modifier.width(66.dp), sp = 12f)
        Box(Modifier.weight(1f)) {
            SliderWithDefaultDot(v, min, max, def, 0, { v = it; onPreview(it.roundToInt()) }, { onDone(v.roundToInt()) })
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier.width(48.dp).clip(RoundedCornerShape(12.dp)).background(colors.accent.copy(alpha = 0.10f))
                .clickable { showInput = true }.padding(vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            SmallText("${v.roundToInt()}$unit", color = colors.accent, sp = 11f)
        }
    }
    NumberInputDialog(
        visible = showInput, title = label, current = v.roundToInt(),
        min = min, max = max, unit = unit,
        onConfirm = { n -> v = n.toFloat(); onDone(n) },
        onDismiss = { showInput = false },
    )
}

@Composable
private fun HintLine(text: String) {
    SmallText(text, color = rememberPageColors().summary, sp = 11.5f, maxLines = 3, modifier = Modifier.padding(vertical = 4.dp))
}

/** 拖拽画布（AndroidView + NativeFanPad；update 里读 rev/liveSnap 确保参数一改画布立刻重绘） */
@Composable
private fun FanDragCanvas(
    modifier: Modifier = Modifier,
    ctx: android.content.Context,
    side: Int,
    snap: FanAdv.Snapshot,
    inList: List<String>,
    mainList: List<String>,
    outList: List<String>,
    selectedKey: String?,
    rev: Int,
    onSelect: (String) -> Unit,
    onMovePose: (String, FanAdv.SlotPose) -> Unit,
    onPreviewLive: (String, FanAdv.SlotPose) -> Unit = { _, _ -> },
) {
    val accent = rememberPageColors().accent.value.toInt()
    val padRef = remember { arrayOf<NativeFanPad?>(null) }
    // 在组合期就把最新数据推给 pad（不依赖 update 是否被跳过），同时保留 rev 作 key 强制更新
    val curPad = padRef[0]
    if (curPad != null) {
        curPad.accentColor = accent
        curPad.snapData = snap
        curPad.sideData = side
        curPad.inData = inList
        curPad.mainData = mainList
        curPad.outData = outList
        curPad.selData = selectedKey
        curPad.onPoseCommit = onMovePose
        curPad.onPosePreview = onPreviewLive
        curPad.onSelectCommit = onSelect
    }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier.pointerInteropFilter { ev ->
            val pad = padRef[0]
            if (pad == null) false
            else {
                // 未命中气泡时把 MOVE/UP 还给外层页面（不误吞纵向滚动）；正在拖拽或按住气泡时全部拦截
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        val downHit = pad.handleDown(ev)
                        if (downHit) true else false
                    }
                    android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        pad.handleMoveUp(ev)
                    }
                    else -> false
                }
            }
        },
        factory = { c ->
            NativeFanPad(c).also { pad ->
                pad.accentColor = accent
                pad.snapData = snap
                pad.sideData = side
                pad.inData = inList
                pad.mainData = mainList
                pad.outData = outList
                pad.selData = selectedKey
                pad.onPoseCommit = onMovePose
                pad.onPosePreview = onPreviewLive
                pad.onSelectCommit = onSelect
                padRef[0] = pad
            }
        },
        update = { v ->
            // 显式读取 rev 与 snap，让 Compose 每次 rev++ 重组都执行 update → invalidate()
            rev
            v.accentColor = accent
            v.snapData = snap
            v.sideData = side
            v.inData = inList
            v.mainData = mainList
            v.outData = outList
            v.selData = selectedKey
            v.onPosePreview = onPreviewLive
            v.invalidate()
        },
    )
}

/** 原生拖拽画板 */
private class NativeFanPad(c: android.content.Context) : android.view.View(c) {
    var accentColor: Int = 0xFF1D8CF8.toInt()
    var snapData: FanAdv.Snapshot = FanAdv.loadSnapshot()
    var sideData: Int = 2
    var inData: List<String> = emptyList()
    var mainData: List<String> = emptyList()
    var outData: List<String> = emptyList()
    var selData: String? = null
    var onPoseCommit: (String, FanAdv.SlotPose) -> Unit = { _, _ -> }
    var onPosePreview: (String, FanAdv.SlotPose) -> Unit = { _, _ -> }
    var onSelectCommit: (String) -> Unit = {}

    private data class Node(val key: String, val ring: Int, val entry: String?, val cx: Float, val cy: Float, val rad: Float)

    private val bgP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A1C22.toInt() }
    private val gridP = android.graphics.Paint().apply { color = 0x12FFFFFF; strokeWidth = 1.5f }
    private val arcP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f
    }
    private val dashP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 2.5f
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(7f, 7f), 0f)
    }
    private val ringP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 2.5f
    }
    private val haloP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val bmpP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val tmpRect = android.graphics.RectF()
    private val tmpPt = FloatArray(2)
    private val bmpCache = HashMap<String, android.graphics.Bitmap?>()
    private var dragKey: String? = null
    private var isDragging = false
    private var downX = 0f
    private var downY = 0f
    private var anchorScreenX = 0f
    private var anchorScreenY = 0f
    private var curKk = 0f

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    /** 画布内安全边距：所有气泡圆心连同外圈都收在这条边线以内 */
    private fun safeMarginPx(): Float = dp(24f)

    /**
     * 半屏取景固定比例 kk（用户指定「屏幕一半就行了」）：
     * 画布垂直方向对应「从屏幕底向上 0.52×屏幕高度」的取景范围，水平方向对应「0.62×屏幕宽度」，
     * 按两者较小值取固定缩放 —— 不随拖动跳动、几何比例与屏幕完全一致，且图标在画布上饱满够大。
     * 圆心越界保护交给 computeNodes 的安全框：任何点都被收在画布内边沿内，永远能点到拖回来。
     */
    private fun displayScale(w: Float, h: Float): Float {
        val scrW = resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f)
        val scrH = resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(1f)
        val viewH = scrH * 0.52f
        val viewW = scrW * 0.62f
        val pad = dp(16f)
        val fitY = (h - 2f * pad).coerceAtLeast(dp(40f)) / viewH
        val fitX = (w - 2f * pad).coerceAtLeast(dp(40f)) / viewW
        return minOf(fitX, fitY)
    }

    private fun computeNodes(w: Float, h: Float): List<Node> {
        val snap = snapData
        val side = sideData
        val den = resources.displayMetrics.density
        val kk = displayScale(w, h)
        curKk = kk
        val rMaxFullPx = (176f * snap.scalePct / 100f) * den
        val out = ArrayList<Node>()
        val all = ArrayList<Triple<String, Triple<Int, Int, Int>, String?>>()
        val capIn = FanAdv.ringCap(1, snap.angleDeg)
        val capMain = FanAdv.ringCap(0, snap.angleDeg)
        val capOut = FanAdv.ringCap(2, snap.angleDeg)
        for (j in 0 until capIn) all.add(Triple("1:$j", Triple(1, j, capIn), inData.getOrNull(j)))
        for (j in 0 until capMain) all.add(Triple("0:$j", Triple(0, j, capMain), mainData.getOrNull(j)))
        for (j in 0 until capOut) all.add(Triple("2:$j", Triple(2, j, capOut), outData.getOrNull(j)))
        val cornerScreenX = if (side == 1) 0f else resources.displayMetrics.widthPixels.toFloat()
        val cornerScreenY = resources.displayMetrics.heightPixels.toFloat()
        val cxPad = dp(14f)
        val cornerCanvasX = if (side == 1) cxPad else w - cxPad
        val cornerCanvasY = h - cxPad
        val marginX = (safeMarginPx() + dp(14f)).coerceAtMost(w * 0.45f)
        val marginY = (safeMarginPx() + dp(14f)).coerceAtMost(h * 0.45f)
        val cMinX = marginX
        val cMaxX = (w - marginX).coerceAtLeast(cMinX)
        val cMinY = marginY
        val cMaxY = (h - marginY).coerceAtLeast(cMinY)
        for ((key, info, entry) in all) {
            val (rk, idx, n) = info
            val tFull = when (rk) {
                1 -> rMaxFullPx * (1f - snap.gapInPct / 100f)
                2 -> rMaxFullPx * (1f + snap.gapOutPct / 100f)
                else -> rMaxFullPx
            }.coerceAtLeast(1f)
            FanAdv.computePos(c = context, side = side, poseKey = key, ring = rk, idx = idx, n = n,
                rInstant = tFull, targetFullR = tFull, rMaxFull = rMaxFullPx, s = snap, out = tmpPt)
            val dx = (tmpPt[0] - cornerScreenX) * kk
            val dy = (tmpPt[1] - cornerScreenY) * kk
            val baseIconPx = FlyFanH.fanIconPx(context, snap.iconPct)
            val rad = (baseIconPx * 0.5f * FanAdv.sizeMultiplier(rk, key, snap) * kk).coerceIn(dp(14f), dp(26f))
            val nx = (cornerCanvasX + dx).coerceIn(cMinX, cMaxX)
            val ny = (cornerCanvasY + dy).coerceIn(cMinY, cMaxY)
            out.add(Node(key, rk, entry, nx, ny, rad))
        }
        return out
    }

    /** 处理 DOWN：返回 true 表示按住了气泡（消费后续手势），false 表示点在空白处（交给外层滚动/按钮） */
    fun handleDown(event: android.view.MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return false
        dragKey = null
        isDragging = false
        val nodes = computeNodes(w, h)
        var hit: Node? = null
        var best = Float.MAX_VALUE
        for (nd in nodes) {
            val d = hypot((event.x - nd.cx).toDouble(), (event.y - nd.cy).toDouble()).toFloat()
            val tr = (nd.rad * 1.45f).coerceAtLeast(dp(24f))
            if (d <= tr && d < best) { best = d; hit = nd }
        }
        val p = hit ?: return false
        val kk = curKk.coerceAtLeast(0.01f)
        val cxC = if (sideData == 1) dp(14f) else w - dp(14f)
        val cyC = h - dp(14f)
        val scrW = resources.displayMetrics.widthPixels.toFloat()
        val scrH = resources.displayMetrics.heightPixels.toFloat()
        // 记住该气泡当前对应的「未夹紧前理论屏幕圆心」（即从画布位置反算出的屏幕坐标）作为增量锚点：
        // 松手未拖动时绝不重算位置（哪怕手指点在气泡边缘，圆心也不会吸到手指点上）
        anchorScreenX = (p.cx - cxC) / kk + (if (sideData == 1) 0f else scrW)
        anchorScreenY = (p.cy - cyC) / kk + scrH
        downX = event.x
        downY = event.y
        dragKey = p.key
        parent?.requestDisallowInterceptTouchEvent(true)
        onSelectCommit(p.key)
        invalidate()
        return true
    }

    fun handleMoveUp(event: android.view.MotionEvent): Boolean {
        val k = dragKey ?: return false
        val w = width.toFloat()
        val h = height.toFloat()
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!isDragging) {
                    // 触摸滑动阈值：小于 10dp 一律视为「点选」，图标纹丝不动、也不写入位置固定
                    if (hypot(dx.toDouble(), dy.toDouble()) < dp(10f).toDouble()) return true
                    isDragging = true
                }
                if (w > 0f && h > 0f) {
                    applyDeltaTo(k, dx / kkSafe(w), dy / kkSafe(w))
                }
                return true
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    // 拖动结束才把最后位置落盘一次；纯点击 isDragging=false 完全不写覆盖
                    val last = pendingPose[k]
                    if (last != null) onPoseCommit(k, last)
                }
                dragKey = null
                isDragging = false
                pendingPose.clear()
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                dragKey = null
                isDragging = false
                pendingPose.clear()
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return true
    }

    private val pendingPose = HashMap<String, FanAdv.SlotPose>()

    private fun kkSafe(w: Float): Float = curKk.takeIf { it > 0.001f } ?: displayScale(w, height.toFloat())

    /** 按手指位移增量移动（跟手不跳位），纯预览阶段只更新内存，不落盘 */
    private fun applyDeltaTo(key: String, dScreenX: Float, dScreenY: Float) {
        val snap = snapData
        val side = sideData
        val den = resources.displayMetrics.density
        val scrW = resources.displayMetrics.widthPixels.toFloat()
        val scrH = resources.displayMetrics.heightPixels.toFloat()
        val originScreenX = if (side == 1) (12f + snap.originInDp) * den else scrW - (12f + snap.originInDp) * den
        val originScreenY = scrH - (12f + snap.originUpDp) * den
        val targetX = anchorScreenX + dScreenX
        val targetY = anchorScreenY + dScreenY
        val vx = if (side == 1) (targetX - originScreenX) else (originScreenX - targetX)
        val vy = originScreenY - targetY
        val rMaxFullPx = (176f * snap.scalePct / 100f) * den
        val rPct = (hypot(vx.toDouble(), vy.toDouble()).toFloat() / rMaxFullPx.coerceAtLeast(1f) * 100f).coerceIn(15f, 200f)
        val deg = Math.toDegrees(atan2(vy.toDouble(), vx.toDouble())).toFloat().coerceIn(-40f, 130f)
        val rk = key.substringBefore(':').toIntOrNull() ?: 0
        val prevMul = snap.poses[key]?.sizeMul ?: (FanAdv.sizeMultiplier(rk, key, snap) * 100f).roundToInt()
        val pose = FanAdv.SlotPose(deg.roundToInt().toFloat(), rPct.roundToInt().toFloat(), prevMul)
        pendingPose[key] = pose
        onPosePreview(key, pose)
        invalidate()
    }

    override fun onDraw(cv: android.graphics.Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // 圆角裁剪到画布自身范围：弧线/网格/光晕绝不画到「屏幕试看/复位」按钮上
        val clipP = android.graphics.Path()
        clipP.addRoundRect(0f, 0f, w, h, dp(16f), dp(16f), android.graphics.Path.Direction.CW)
        cv.save()
        cv.clipPath(clipP)
        cv.drawRoundRect(0f, 0f, w, h, dp(16f), dp(16f), bgP)
        val snap = snapData
        val side = sideData
        computeNodes(w, h)   // 先触发 curKk 计算/平滑同步
        val kk = curKk
        val den = resources.displayMetrics.density
        val cxPad = dp(14f)
        val cornerX = if (side == 1) cxPad else w - cxPad
        val cornerY = h - cxPad
        val oxCanvas = if (side == 1) cornerX + (12f + snap.originInDp) * den * kk else cornerX - (12f + snap.originInDp) * den * kk
        val oyCanvas = cornerY - (12f + snap.originUpDp) * den * kk
        val step = dp(26f)
        var gx = oxCanvas
        while (gx in 0f..w) { cv.drawLine(gx, 0f, gx, h, gridP); gx += step }
        var gy = oyCanvas
        while (gy in 0f..h) { cv.drawLine(0f, gy, w, gy, gridP); gy -= step }
        val rMaxFullPx = 176f * snap.scalePct / 100f * den
        for (rr in intArrayOf(1, 0, 2)) {
            if (rr == 1 && snap.contentIn == "off") continue
            if (rr == 2 && snap.contentOut == "off") continue
            val ringR = (when (rr) {
                1 -> rMaxFullPx * (1f - snap.gapInPct / 100f)
                2 -> rMaxFullPx * (1f + snap.gapOutPct / 100f)
                else -> rMaxFullPx
            } * kk).coerceAtLeast(0f)
            if (ringR <= 4f) continue
            val span = snap.angleDeg * (if (rr == 1) snap.factorInPct / 100f else if (rr == 2) snap.factorOutPct / 100f else 1f)
            val start = 45f - snap.angleDeg / 2f + snap.dirDeg + (if (rr == 1) snap.shiftInDeg else if (rr == 2) snap.shiftOutDeg else 0f)
            val cStart = if (side == 1) 180f + start else -start
            val sweep = if (side == 1) span else -span
            arcP.color = accentColor
            arcP.alpha = if (rr == 0) 80 else 40
            cv.drawArc(oxCanvas - ringR, oyCanvas - ringR, oxCanvas + ringR, oyCanvas + ringR, cStart, sweep, false, arcP)
        }
        val selKey = selData ?: dragKey
        val nodes = computeNodes(w, h).sortedWith(compareBy({ if (it.entry != null) 1 else 0 }, { if (it.key == selKey) 1 else 0 }))
        for (nd in nodes) {
            val isSel = nd.key == selKey
            if (nd.entry == null) {
                dashP.color = if (isSel) accentColor else 0x55FFFFFF
                cv.drawCircle(nd.cx, nd.cy, nd.rad, dashP)
            } else {
                haloP.color = if (isSel) 0x40FFFFFF else 0x24FFFFFF
                cv.drawCircle(nd.cx, nd.cy, nd.rad * 1.1f, haloP)
                val bmpKey = "${nd.entry}@${nd.rad.toInt()}@$side"
                val bmp = bmpCache.getOrPut(bmpKey) {
                    runCatching { if (nd.entry == "@more") null else FlyFan.ensureBmp(context, nd.entry, side, (nd.rad * 2.2f).toInt().coerceAtLeast(48)) }.getOrNull()
                }
                if (bmp != null) {
                    tmpRect.set(nd.cx - nd.rad, nd.cy - nd.rad, nd.cx + nd.rad, nd.cy + nd.rad)
                    cv.drawBitmap(bmp, null, tmpRect, bmpP)
                } else {
                    haloP.color = if (Dark.isNight()) 0xFF3A3D46.toInt() else 0xFF1D8CF8.toInt()
                    cv.drawCircle(nd.cx, nd.cy, nd.rad, haloP)
                    haloP.color = 0xFFFFFFFF.toInt()
                    for (i in -1..1) cv.drawCircle(nd.cx + i * nd.rad * 0.36f, nd.cy, nd.rad * 0.11f, haloP)
                }
                ringP.color = if (isSel) accentColor else 0x88FFFFFF.toInt()
                ringP.strokeWidth = if (isSel) dp(2.5f) else dp(1f)
                cv.drawCircle(nd.cx, nd.cy, nd.rad + (if (isSel) dp(2.5f) else 0f), ringP)
            }
        }
        haloP.color = accentColor
        cv.drawCircle(oxCanvas, oyCanvas, dp(3.5f), haloP)
        cv.restore()
    }
}

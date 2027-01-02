package com.oupao.wiz

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Footer
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.radiobutton.CouiRadioButtonDefaults
import com.itos.coui.radiobutton.RadioButton as CouiRadioButton
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.switch.CouiSwitchDefaults
import com.itos.coui.switch.Switch as CouiSwitchBase
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.topappbar.TopAppBarButtonGroup
import com.itos.coui.topappbar.TopAppBarSearch
import com.itos.coui.topappbar.TopAppBarSearchButton
import com.itos.coui.topappbar.TopAppBarSurface
import com.itos.coui.topappbar.rememberCouiTopAppBarSearchState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 设置页的数据模型。
 *
 * 旧版 View 构建器（`Ui.card` / `Ui.row` / `mkMaster` / `Sl.*`）的形状一直是：
 * 可选的页面总开关 + 若干张「有键的行」卡片。这里把同样的形状做成数据，
 * 一个页面就是一份 [PageSpec]，由 [SettingsPageScreen] 统一渲染成 COUI 列表。
 *
 * 行为契约与旧 UI 1:1：
 * - 读：同一个 `Cfg` getter、同一个默认值；
 * - 布尔写：`Cfg.save(key, value)`；数值写：`Cfg.saveStr` → `Ev.send(CFG)` → `Cfg.push()`。
 *   只写文件不走 push，system_server 侧永远收不到，界面就会「看着开了其实没生效」。
 */
internal enum class RowKind { SWITCH, NAV_SWITCH, NAV, SLIDER, CHOICE, ACTION }

/** 旧弹窗选择器的选项表（右侧/左侧/两侧、关闭此功能/单击/双击 …）。 */
internal class ChoiceSpec(
    val labels: List<String>,
    val codes: List<String>,
    /** 当前 code；"" 表示这个键从未写过（旧 UI 会显示兜底文案）。 */
    val current: () -> String,
    val write: (String) -> Unit,
    /** code -> 行尾显示的文案。 */
    val display: (String) -> String,
    /** code -> 非空时该项置灰不可选，文案作为提示。 */
    val disabledHint: (String) -> String? = { null },
    /** 2~3 个短选项：直接做成行内 COUI SegmentedControl，不再弹窗。 */
    val inline: Boolean = false,
)

/** 双模式开关的版本号：让同页其它行（默认最大 / 窗外点击关闭）立即刷新锁定态。 */
private val dualModeRev = mutableStateOf(0)

/** 扇形高级设置开关的版本号：开启/关闭后 Flyme菜单页常规项的锁定态与吸顶预览立即刷新 */
internal val fanAdvRev = mutableStateOf(0)

internal data class RowSpec(
    val title: String,
    val summary: String? = null,
    val kind: RowKind = RowKind.SWITCH,
    val key: String? = null,
    /** 可选第二个布尔键，与主键一起读写（合并开关用）。 */
    val key2: String? = null,
    val def: Int = 0,
    val to: Int = -1,
    val sugFrom: Int = -1,
    val min: Int = 0,
    val max: Int = 100,
    val step: Int = 1,
    val unit: String = "",
    val sliderDefault: Int = 0,
    val choice: ChoiceSpec? = null,
    /** 拖动即时预览（旧 FlyArea.setLive / FlyPrev.setLive）。 */
    val onLive: ((Int) -> Unit)? = null,
    /** 松手后清理预览（旧 FlyArea.clear / FlyPrev.clear）。 */
    val onRelease: (() -> Unit)? = null,
    val afterSave: ((Boolean) -> Unit)? = null,
    /** ACTION 行的自定义点击（如 气泡位置 → MainActivity.openPosEditor()）。 */
    val onAction: (() -> Unit)? = null,
    /** SLIDER：拖到最右时写入的布尔键（如气泡常驻）。 */
    val persistKey: String? = null,
    /** SLIDER：最右端的文案（如「常驻」）。 */
    val endLabel: String? = null,
    val lockedHint: (() -> String?)? = null,
    /**
     * 非按键行：自定义开关状态与写入。
     * 例如「按应用设置」入口行 —— 开关要同时读写三份名单，没有单个布尔键可挂。
     */
    val checkedOf: (() -> Boolean)? = null,
    val onToggle: ((Boolean) -> Unit)? = null,
)

internal data class CardSpec(val rows: List<RowSpec>)

internal data class PageSpec(
    val title: String,
    val subtitle: String? = null,
    val masterKey: String? = null,
    val masterHidden: Boolean = false,
    val masterLabel: String = "启用功能",
    val masterSummary: String? = null,
    val cards: List<CardSpec>,
    /** 是否在页顶显示「扇形布局」实时预览（page 8 · Flyme菜单） */
    val fanPreview: Boolean = false,
    /** 4.0-4310：聚合支付页用「左右两列 + 动态分身卡片」渲染（忽略 cards） */
    val payTwoColumn: Boolean = false,
    /** 4406：轻量打开页用「双列插图卡片」渲染（忽略 cards） */
    val lightCards: Boolean = false,
    val footer: String? = null,
)

// ---------------------------------------------------------------- 页面注册表

/** 消息提醒三份名单的「全部关闭」哨兵（与 [AppWhitelistPage] 共用）。 */
private const val NONE_PKG = Cfg.NONE_PKG

/** 气泡手势开关（双击/下滑）互斥改写时自增，让另一行的开关立即刷新（observable） */
private val revBubGestures = mutableIntStateOf(0)

private val APP_LIST_KEYS = listOf(Cfg.K_BUBBLE_APPS, Cfg.K_SUG_INFO_APPS, Cfg.K_NOHU_APPS)

/** 三个功能都处于「全部关闭」时，入口行的合一开关显示为关。 */
private fun appListsAllOff(): Boolean = APP_LIST_KEYS.all {
    val l = Cfg.pkgList(it)
    l.size == 1 && l[0] == NONE_PKG
}

/** 入口行合一开关：开 → 三份名单恢复「全部应用」；关 → 三份名单全部关闭。 */
private fun setAppLists(on: Boolean) {
    val saved = if (on) emptyList() else listOf(NONE_PKG)
    APP_LIST_KEYS.forEach { Cfg.saveList(it, saved) }
}

internal val MIGRATED_PAGES: Map<Int, PageSpec> = mapOf(
    // ---- page 11 · FlymeUI ------------------------------------------------------------
    11 to PageSpec(
        title = "Flyme式UI",
        masterKey = "oupao_fly_ui",
        cards = listOf(
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_status_lyrics",
                        title = "状态栏音乐歌词",
                        summary = "播放支持 Flyme 状态栏歌词的音乐时，用当前歌词替换状态栏时钟区域；" +
                            "需要先在 LSPosed 作用域里勾选音乐应用，开启本项后重启音乐应用，" +
                            "再到音乐 App 里打开它的「状态栏歌词」开关",
                        def = 0,
                    ),
                    RowSpec(
                        key = "oupao_status_lyrics_size",
                        title = "歌词字号",
                        kind = RowKind.SLIDER,
                        min = 10, max = 20, unit = " dp", sliderDefault = 14,
                        summary = "状态栏歌词的字号，范围 10~20 dp",
                    ),
                    RowSpec(
                        key = "oupao_status_lyrics_fade",
                        title = "边缘淡出宽度",
                        kind = RowKind.SLIDER,
                        min = 0, max = 12, unit = " dp", sliderDefault = 3,
                        summary = "滚动时左右两侧同步淡出，设为 0 可关闭",
                    ),
                    RowSpec(
                        key = "oupao_status_lyrics_weight",
                        title = "歌词字重",
                        kind = RowKind.SLIDER,
                        min = 100, max = 900, step = 50, sliderDefault = 500,
                        summary = "调整整行歌词的粗细（100 最细 ~ 900 最粗），松手立即生效",
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_fly_ui_bar",
                        title = "贴边小窗图标改竖线",
                        summary = "小窗贴边时，侧边图标显示为细竖线，刚贴边为白色、随后半透明",
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_fly_border_off",
                        title = "隐藏小窗边框",
                        summary = "去掉小窗和迷你窗四周的半透明描边",
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_no_splash",
                        title = "移除应用启动遮罩（非必要不建议）",
                        summary = "不再显示预览遮罩；代价是启动瞬间没有过渡画面，慢应用会像卡一下",
                        def = 0,
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_sidebar_noswipe",
                        title = "屏蔽侧边栏滑动",
                        summary = "从屏幕边缘滑动不再呼出侧边栏；「更多应用→工具→中转站」照常可用",
                        def = 0,
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_recents_hide_freeform",
                        title = "多任务隐藏迷你窗应用",
                        summary = "多任务界面里不显示正在以迷你窗运行的应用；普通小窗的卡片保留",
                        def = 0,
                    ),
                    RowSpec(
                        key = "oupao_recents_clear_boot",
                        title = "重启后清空多任务列表",
                        summary = "开机后首次打开多任务时清空最近任务列表（应用数据不受影响）；开关只影响下次重启",
                        def = 0,
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_rapid_wide",
                        title = "上滑转浮窗加宽",
                        summary = "全屏应用上滑不松手时，右上角的「浮窗」热区按选中时的加宽尺寸常驻显示，" +
                            "并去掉左上角的「分屏」；任意位置松手都直接进浮窗",
                        def = 0,
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_zoom_max_on",
                        title = "限制小窗数量",
                        summary = "数量为 1 时用 Flyme 逻辑：不再自动贴边，超过就直接关最早的小窗；" +
                            "数量为 2 及以上恢复原生逻辑（到上限自动贴边），模块只解除数量上限",
                        def = 0,
                    ),
                    RowSpec(
                        key = "oupao_zoom_max",
                        title = "小窗数量上限",
                        kind = RowKind.SLIDER,
                        min = 1, max = 10, unit = " 个", sliderDefault = 3,
                        summary = "1 = Flyme 逻辑（不自动贴边）；2 及以上 = 原生逻辑",
                    ),
                    RowSpec(
                        key = "oupao_zoom_cascade",
                        title = "小窗叠放自动错开",
                        summary = "上限调大后，后来的小窗依次往下错开，不会全叠在一处；" +
                            "只在上面「限制小窗数量」开着时才生效，觉得位置怪可以关掉",
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_keyguard_slide",
                        title = "锁屏密码滑动输入",
                        summary = "锁屏输密码时可以像滑字母键盘一样，手指划过哪些数字就输入哪些；" +
                            "删除/确认键照旧点按",
                        def = 0,
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        title = "通知收纳",
                        summary = "长按通知即可收纳、可设置自动收纳静默通知；" +
                            "开关在「设置 → 通知与控制中心 → 通知收纳」，点这里直接跳过去",
                        kind = RowKind.ACTION,
                        onAction = { NotifBoxLauncher.openNotificationSettings() },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_power_no_xiaobu",
                        title = "长按电源键关闭小布助手",
                        summary = "仅在系统「长按电源键唤醒小布」已关闭时生效：长按电源键不再等 2.5 秒，" +
                            "直接弹出关机面板（也不会再拉起小布服务）；关闭本项则沿用系统行为",
                        def = 1,
                    )
                )
            ),
        )
    ),

    // ---- page 10 · 游戏模式 ------------------------------------------------------------
    10 to PageSpec(
        title = "游戏模式",
        masterKey = "oupao_game_master",
        cards = listOf(
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_game_block",
                        title = "屏蔽左右下角呼出菜单",
                        summary = "游戏模式下不再从屏幕左右下角呼出扇形菜单",
                    ),
                    RowSpec(
                        key = "oupao_idx_game",
                        title = "游戏中屏蔽引索条",
                        summary = "游戏模式下不响应字母引索呼出",
                    ),
                    RowSpec(
                        key = "oupao_game_block_sug",
                        title = "屏蔽 aicy 建议气泡",
                        summary = "游戏模式下不再弹出建议气泡",
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        title = "应用黑名单",
                        summary = "选中的应用：模块所有功能都不生效（和游戏模式一样）",
                        kind = RowKind.NAV,
                        to = 20,
                    )
                )
            )
        )
    ),

    // ---- page 13 · 字母引索 ------------------------------------------------------------
    13 to PageSpec(
        title = "字母引索",
        masterKey = "oupao_idx_master",
        masterLabel = "启用字母引索",
        cards = listOf(
            CardSpec(
                listOf(
                    RowSpec(
                        title = "引索条呼出位置",
                        summary = "从屏幕哪一侧边缘竖滑呼出引索条",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("右侧", "左侧", "两侧"),
                            codes = listOf("R", "L", "B"),
                            current = { Cfg.idxSide() },
                            write = { Cfg.setIdxSide(it) },
                            display = { code ->
                                when (code) {
                                    "L" -> "左侧"
                                    "B" -> "两侧"
                                    else -> "右侧"
                                }
                            },
                            inline = true,
                        ),
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_idx_global",
                        title = "全局生效",
                        summary = "关闭后仅在桌面生效",
                    )
                )
            ),
        ),
        footer = "滑动引索条时，手指停留在 ★ 上 2 秒，即可呼出固定应用面板",
    ),

    // ---- page 12 · 消息提醒 -----------------------------------------------------------
    12 to PageSpec(
        title = "通知气泡",
        masterKey = "oupao_bub_v2",
        masterSummary = "通知气泡、信息显示与屏蔽悬浮通知的总开关",
        cards = listOf(
            CardSpec(
                listOf(
                    RowSpec(
                        title = "按应用设置",
                        summary = "为每个应用分别开关通知气泡 / 信息显示 / 屏蔽悬浮通知；右侧开关一键全开/全关",
                        kind = RowKind.NAV_SWITCH,
                        to = 6,
                        checkedOf = { !appListsAllOff() },
                        onToggle = { on -> setAppLists(on) },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_bub_dbl_close",
                        title = "气泡双击关闭",
                        summary = "开：双击气泡关闭（单击要等 0.2 秒确认没有第二下才打开）；关：单击立刻打开",
                        afterSave = { on ->
                            if (on && Cfg.bubSwipeMode() != 0) {
                                Cfg.saveStr(Cfg.K_BUB_SWIPE_CLOSE, "0")
                                Cfg.push()
                                revBubGestures.intValue++
                            }
                        },
                    ),
                    RowSpec(
                        title = "上下滑手势",
                        summary = "与「气泡双击关闭」互斥",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("关闭", "上滑关闭", "下滑关闭", "上下滑都关闭"),
                            codes = listOf("0", "2", "1", "3"),
                            current = {
                                revBubGestures.intValue
                                Cfg.bubSwipeMode().toString()
                            },
                            write = { code ->
                                Cfg.saveStr(Cfg.K_BUB_SWIPE_CLOSE, code)
                                Cfg.push()
                                if (code != "0" && Cfg.bubDblClose()) {
                                    Cfg.save(Cfg.K_BUB_DBL_CLOSE, false)
                                    revBubGestures.intValue++
                                }
                            },
                            display = { code ->
                                when (code) {
                                    "2" -> "上滑关闭"
                                    "1" -> "下滑关闭"
                                    "3" -> "上下滑都关闭"
                                    else -> "关闭（切换消息）"
                                }
                            },
                        ),
                    ),
                    RowSpec(
                        key = "oupao_bub_info_sec",
                        title = "信息显示时间",
                        kind = RowKind.SLIDER,
                        min = 1, max = 15, unit = " 秒", sliderDefault = 5,
                    ),
                    RowSpec(
                        key = "oupao_bub_sec",
                        title = "气泡停留时间",
                        summary = "拖动调节停留时长；拖到最右为常驻，点一下才关闭",
                        kind = RowKind.SLIDER,
                        min = 1, max = 16, unit = " 秒", sliderDefault = 4,
                        persistKey = "oupao_bub_persist",
                        endLabel = "常驻",
                    ),
                )
            )
        ),
        footer = "总开关关闭后，通知气泡、信息显示与屏蔽悬浮通知全部失效",
    ),

    // ---- page 1 · Flyme 小窗 ----------------------------------------------------------
    1 to PageSpec(
        title = "Flyme小窗",
        masterKey = "oupao_flyop_master",
        cards = listOf(
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_dual_mode",
                        title = "便捷/自由小窗双模式",
                        summary = "开窗默认尺寸=便捷，慢拖小白条缩小=自由；便捷禁拖顶部且强制窗外单击关闭，自由恢复系统默认" +
                            "（同时开启「新开小窗默认最大」时，转轻便会自动归位到开窗位置）",
                        def = 0,
                        afterSave = { _ ->
                            dualModeRev.value++
                        },
                    ),
                    RowSpec(
                        key = "oupao_open_max",
                        title = "新开小窗默认最大",
                        summary = "新打开的小窗直接使用系统允许的最大小窗尺寸（不影响已打开/迷你/全屏）",
                        def = 0,
                    ),
                    RowSpec(
                        key = "oupao_flyme_win",
                        title = "Flyme小窗",
                        summary = "小窗内容向上铺到三个点下方、底部铺到窗口底（底部只在开启独立小白条时下移）" +
                            "；双模式开启时便捷隐藏三个点，自由恢复系统默认；" +
                            "开启「隐藏小窗顶部三个点」后两种模式都隐藏，且顶部完全不留位置",
                        def = 0,
                    ),
                    RowSpec(
                        key = "oupao_contact_bar",
                        title = "小窗底部联系人头像",
                        summary = "仅 QQ/微信/TIM 小窗；在窗口下方显示最近联系人，点头像切换会话",
                        def = 0,
                    ),
                    RowSpec(
                        title = "窗外点击关闭",
                        summary = "点小窗外部时怎么处理｜点击此行选择（默认双击）",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("关闭此功能", "单击关闭", "双击关闭"),
                            codes = listOf("0", "1", "2"),
                            current = {
                                dualModeRev.value
                                val v = Cfg.flyClose()
                                if (Cfg.dualMode() && v == 0) "1" else v.toString()
                            },
                            write = { code ->
                                if (!(Cfg.dualMode() && code == "0")) {
                                    Cfg.saveStr("oupao_fly_close", code)
                                    Cfg.push()
                                }
                            },
                            display = { code -> listOf("关闭此功能", "单击关闭", "双击关闭")[code.toIntOrNull()?.coerceIn(0, 2) ?: 0] },
                            disabledHint = { code ->
                                dualModeRev.value
                                if (code == "0" && Cfg.dualMode()) "请先关闭便捷/自由小窗双模式" else null
                            },
                        ),
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        title = "双击小窗小白条操作逻辑",
                        summary = "选择双击小窗底部小白条时执行的操作",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("关闭", "竖屏双击关闭小窗", "横屏双击转为全屏", "全部开启"),
                            codes = listOf("0", "1", "2", "3"),
                            current = {
                                val close = Cfg.getInt("oupao_double_tap_close", 0) == 1
                                val full = Cfg.getInt("oupao_landscape_fullscreen", 0) == 1
                                when {
                                    close && full -> "3"
                                    close -> "1"
                                    full -> "2"
                                    else -> "0"
                                }
                            },
                            write = { code ->
                                Cfg.save("oupao_double_tap_close", code == "1" || code == "3")
                                Cfg.save("oupao_landscape_fullscreen", code == "2" || code == "3")
                            },
                            display = { code ->
                                when (code) {
                                    "0" -> "关闭"
                                    "1" -> "竖屏双击关闭"
                                    "2" -> "横屏双击全屏"
                                    else -> "全部开启"
                                }
                            },
                        ),
                    ),
                    RowSpec(
                        key = "oupao_hand_bar",
                        title = "独立小白条",
                        summary = "藏掉原生底部小白条，换一条每帧跟随、可随窗口缩放、横屏贴左右两侧的独立手柄",
                        def = 0,
                    ),
                    RowSpec(
                        title = "上滑横条转迷你窗",
                        summary = "选择触发迷你窗需要多大的上滑幅度",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("关闭", "快速上滑转迷你窗", "一点点滑动转迷你窗"),
                            codes = listOf("0", "1", "2"),
                            current = {
                                val on = Cfg.getInt("oupao_fly_mini", 0) == 1
                                val easy = Cfg.getInt("oupao_fly_mini_easy", 0) == 1
                                when {
                                    !on -> "0"
                                    easy -> "2"
                                    else -> "1"
                                }
                            },
                            write = { code ->
                                Cfg.save("oupao_fly_mini", code != "0")
                                Cfg.save("oupao_fly_mini_easy", code == "2")
                            },
                            display = { code ->
                                when (code) {
                                    "0" -> "关闭"
                                    "2" -> "一点点滑动"
                                    else -> "快速上滑"
                                }
                            },
                        ),
                    ),
                    RowSpec(
                        key = "oupao_zoom_forget_size",
                        title = "横屏关闭小窗后恢复默认大小",
                        summary = "横屏把窗口缩小后再关闭，下次打开恢复系统默认尺寸（原生会沿用关闭前的尺寸）；" +
                            "关掉则完全保持原生行为",
                        def = 0,
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_light_open",
                        title = "轻量打开",
                        summary = "通知点击、应用间跳转、设置页跳转都以小窗打开",
                        kind = RowKind.NAV_SWITCH,
                        to = 15,
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_split_win",
                        title = "平行小窗（二级页保留）",
                        summary = "应用全屏停在二级页（朋友圈/公众号等）时，扇形菜单打开同一应用会另开一扇" +
                            "显示主界面的小窗；在二级页按返回会回到主界面，而不是掉到桌面。默认关闭",
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_mini_big",
                        key2 = "oupao_longpress_mute",
                        title = "长按迷你窗放大与静音",
                        summary = "长按迷你小窗放大到 135%，长按超小窗静音/恢复声音",
                    ),
                    RowSpec(
                        key = "oupao_mini_keep_pos",
                        title = "记住迷你窗位置",
                        summary = "拖走迷你窗后缩回会回到拖到的位置（优先于停靠位置）；关闭窗口后复原",
                    ),
                    RowSpec(
                        title = "迷你窗停靠位置",
                        summary = "转迷你窗时落在屏幕哪个角（关闭 = 跟随系统默认；拖动过的位置优先）",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("关闭", "左上", "左下", "右下"),
                            codes = listOf("RT", "LT", "LB", "RB"),
                            current = {
                                when (Cfg.miniCorner()) {
                                    1 -> "LT"
                                    2 -> "LB"
                                    3 -> "RB"
                                    else -> "RT"
                                }
                            },
                            write = { code ->
                                Cfg.saveStr(
                                    Cfg.K_MINI_CORNER,
                                    when (code) {
                                        "LT" -> "1"
                                        "LB" -> "2"
                                        "RB" -> "3"
                                        else -> "0"
                                    }
                                )
                            },
                            display = { code ->
                                when (code) {
                                    "LT" -> "左上"
                                    "LB" -> "左下"
                                    "RB" -> "右下"
                                    else -> "关闭"
                                }
                            },
                        ),
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(key = "oupao_video_no_pause", title = "上滑手势时不暂停播放"),
                    RowSpec(
                        title = "贴边继续播放",
                        summary = "小窗贴边时 / 贴边息屏后是否继续播放｜点击此行选择",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("关闭", "仅贴边时继续", "仅息屏后继续", "全部开启"),
                            codes = listOf("0", "1", "2", "3"),
                            current = {
                                val dock = Cfg.getInt("oupao_dock_keep_alive", 0) == 1
                                val screen = Cfg.getInt("oupao_screen_keep", 0) == 1
                                when {
                                    dock && screen -> "3"
                                    dock -> "1"
                                    screen -> "2"
                                    else -> "0"
                                }
                            },
                            write = { code ->
                                Cfg.save("oupao_dock_keep_alive", code == "1" || code == "3")
                                Cfg.save("oupao_screen_keep", code == "2" || code == "3")
                            },
                            display = { code ->
                                when (code) {
                                    "0" -> "关闭"
                                    "1" -> "仅贴边时继续"
                                    "2" -> "仅息屏后继续"
                                    else -> "全部开启"
                                }
                            },
                        ),
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(key = "oupao_cap_clean", title = "隐藏小窗顶部三个点", summary = "点击不再弹菜单"),
                    RowSpec(key = "oupao_corner_off", title = "隐藏小窗左右下角缩放手柄", summary = "角上不再能拖大拖小"),
                    RowSpec(
                        key = "oupao_no_side_drag",
                        title = "屏蔽小窗两侧拖动",
                        summary = "C17 给小窗左右两边加了边缘缩放，实际没什么用还很容易误触；" +
                            "开启后从左右边缘拖动不再改变窗口大小（顶部/底部/角上的手柄照常）",
                        def = 0,
                    ),
                )
            ),
        ),
    ),

    // ---- page 15 · 轻量打开 ------------------------------------------------------------
    15 to PageSpec(
        masterKey = "oupao_light_open",
        masterHidden = true,
        title = "轻量打开",
        subtitle = "在下列场景中，跳转至其他应用时使用小窗打开",
        // 4406：双列插图卡片（Flyme 同款布局），由 LightOpenCards() 渲染
        cards = emptyList(),
        lightCards = true,
    ),
    // ---- page 16 · 聚合支付子页 ---------------------------------------------------------
    16 to PageSpec(
        masterKey = "oupao_pay_on",
        masterHidden = true,
        title = "聚合支付",
        subtitle = "选择扇形二级页里显示的动作（最多 4 项）",
        // 4.0-4310：左右两列 + 动态分身卡片，由 PayTwoColumnCards() 渲染
        cards = emptyList(),
        payTwoColumn = true,
    ),
    // ---- page 8 · Flyme 菜单 -----------------------------------------------------------
    8 to PageSpec(
        title = "Flyme菜单",
        masterKey = "oupao_fly_master",
        cards = listOf(
            CardSpec(
                listOf(
                    RowSpec(
                        title = "斜滑呼出位置",
                        summary = "从屏幕哪个下角斜滑呼出扇形菜单",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("右侧", "左侧", "两侧", "独立两侧"),
                            codes = listOf("R", "L", "B", "X"),
                            current = {
                                if (Cfg.flySideSplit()) {
                                    "X"
                                } else {
                                    val l = Cfg.flyLeft()
                                    val r = Cfg.flyRight()
                                    when {
                                        l && r -> "B"
                                        l -> "L"
                                        r -> "R"
                                        else -> "N"
                                    }
                                }
                            },
                            write = { code ->
                                if (code == "X") {
                                    // 独立两侧：左右都开、强制面板模式。
                                    // 左右各自独立一套数据（从空开始），切换只改标志，
                                    // 不删除任何已有的共用/左侧/右侧数据 —— 切回其它选项数据仍在。
                                    Cfg.save("oupao_fly_left", true)
                                    Cfg.save("oupao_fly_right", true)
                                    Cfg.setFlySideSplit(true)
                                } else {
                                    Cfg.setFlySideSplit(false)
                                    Cfg.save("oupao_fly_left", code != "R")
                                    Cfg.save("oupao_fly_right", code != "L")
                                }
                            },
                            display = { code ->
                                when (code) {
                                    "L" -> "左侧"
                                    "B" -> "两侧"
                                    "X" -> "独立两侧"
                                    "N" -> "关闭"
                                    else -> "右侧"
                                }
                            },
                        ),
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_fly_range",
                        title = "触发范围",
                        kind = RowKind.SLIDER,
                        min = 40, max = 80, unit = " dp", sliderDefault = 40,
                        onLive = { FanPrev.range = it },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_icon_size",
                        title = "图标大小",
                        kind = RowKind.SLIDER,
                        min = 80, max = 120, unit = "%", sliderDefault = 100,
                        onLive = { FanPrev.icon = it },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_fly_scale",
                        title = "扇区大小",
                        kind = RowKind.SLIDER,
                        min = 80, max = 120, unit = "%", sliderDefault = 100,
                        onLive = { FanPrev.scale = it },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = Cfg.K_FLY_RING_CONTENT_OUT,
                        title = "外环显示内容",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("面板数据", "最近应用"),
                            codes = listOf("pins", "recent"),
                            current = { Cfg.flyRingContentOut() },
                            write = { code ->
                                Cfg.saveStr(Cfg.K_FLY_RING_CONTENT_OUT, code)
                                Cfg.push()
                            },
                            display = { code -> if (code == "recent") "最近应用" else "面板数据" },
                        ),
                    ),
                    RowSpec(
                        key = Cfg.K_FLY_GAP_OUT,
                        title = "外环间距",
                        kind = RowKind.SLIDER,
                        min = 0, max = 60, unit = "%", sliderDefault = 24,
                        onLive = { FanPrev.gapOut = it },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = Cfg.K_FLY_RING_CONTENT_IN,
                        title = "内环显示内容",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("面板数据", "最近应用"),
                            codes = listOf("pins", "recent"),
                            current = { Cfg.flyRingContentIn() },
                            write = { code ->
                                Cfg.saveStr(Cfg.K_FLY_RING_CONTENT_IN, code)
                                Cfg.push()
                            },
                            display = { code -> if (code == "recent") "最近应用" else "面板数据" },
                        ),
                    ),
                    RowSpec(
                        key = Cfg.K_FLY_GAP_IN,
                        title = "内环间距",
                        kind = RowKind.SLIDER,
                        min = 0, max = 60, unit = "%", sliderDefault = 24,
                        onLive = { FanPrev.gapIn = it },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = Cfg.K_FLY_ANGLE,
                        title = "扇形张角",
                        kind = RowKind.SLIDER,
                        min = 48, max = 84, unit = "°", sliderDefault = 74,
                        onLive = { FanPrev.angle = it },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = Cfg.K_FLY_DIR,
                        title = "展开朝向",
                        kind = RowKind.SLIDER,
                        min = -5, max = 5, unit = "°", sliderDefault = 0,
                        onLive = { FanPrev.dir = it },
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_fly_stay_off",
                        title = "松手自动收起",
                        // 旧 UI 因嵌套 if 的 bug 永远显示为开，但真实配置默认是关（Cfg.flyStayOff 默认 false）。
                        def = 0,
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_pay_on",
                        title = "聚合支付",
                        summary = "开启后，扇形菜单里点聚合支付进入二级页；点这里进入子页选择显示的 4 个动作",
                        def = 1,
                        kind = RowKind.NAV_SWITCH,
                        to = 16,
                    )
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        title = "高级设置",
                        summary = "更多自定义布局、每颗气泡自由拖动摆放（开启后接管上方菜单参数）",
                        kind = RowKind.NAV,
                        to = 19,
                    )
                )
            ),
        ),
        fanPreview = true,
        footer = "更多应用面板：内外环面板靠菜单滑动停留在三个点 0.7 秒呼出",
    ),

    // ---- page 2 · Aicy 建议 ------------------------------------------------------------
    2 to PageSpec(
        title = "Aicy建议",
        masterKey = "oupao_sug_master",
        cards = listOf(
            CardSpec(
                listOf(
                    RowSpec(key = "oupao_sug_torch", title = "手电筒", summary = "手电筒开启后，建议关闭"),
                    RowSpec(
                        title = "临时开启屏幕常亮",
                        summary = "屏幕半暗时点建议气泡，临时保持屏幕常亮",
                        kind = RowKind.CHOICE,
                        choice = ChoiceSpec(
                            labels = listOf("关闭", "退出应用恢复", "息屏后恢复"),
                            codes = listOf("0", "1", "2"),
                            current = {
                                val appOn = Cfg.getInt("oupao_app_keep", 0) == 1
                                val global = Cfg.getInt("oupao_sug_keep", 0) == 1
                                when {
                                    !appOn -> "0"
                                    global -> "2"
                                    else -> "1"
                                }
                            },
                            write = { code ->
                                Cfg.save("oupao_app_keep", code != "0")
                                Cfg.save("oupao_sug_keep", code == "2")
                            },
                            display = { code ->
                                when (code) {
                                    "0" -> "关闭"
                                    "2" -> "息屏后恢复"
                                    else -> "退出应用恢复"
                                }
                            },
                        ),
                    ),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        key = "oupao_sug_music",
                        title = "打开音乐应用",
                        summary = "连接耳机时，建议音乐应用",
                        kind = RowKind.NAV_SWITCH,
                        to = 3,
                    ),
                    RowSpec(key = "oupao_sug_install", title = "打开新应用", summary = "安装新应用后，建议打开"),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(key = "oupao_sug_link", title = "打开链接", summary = "复制链接时，建议打开链接"),
                    RowSpec(key = "oupao_sug_word", title = "打开口令", summary = "复制口令时，建议打开口令"),
                    RowSpec(
                        key = "oupao_sug_browser",
                        title = "浏览器打开链接",
                        summary = "复制的链接没有对应 App 时，建议用浏览器打开",
                    ),
                    RowSpec(key = "oupao_sug_web", title = "打开原应用", summary = "浏览网页时，建议在原应用内打开"),
                )
            ),
            CardSpec(
                listOf(
                    RowSpec(
                        title = "气泡位置",
                        summary = "点这里编辑气泡位置（拖动预览气泡）",
                        kind = RowKind.ACTION,
                        onAction = { MainActivity.openPosEditor() },
                    )
                )
            ),
        ),
        footer = "点击执行建议，下滑暂时隐藏。",
    ),
)

/** 需要专门 Composable 的页面（应用名单 / 选择音乐 App / 气泡颜色 / 轻量打开黑名单 / 扇形高级设置）。 */
internal val CUSTOM_PAGES: Set<Int> = setOf(3, 6, 17, 18, 19, 20)

// ---------------------------------------------------------------- 选择音乐 App（page 3）

internal data class AppEntry(val label: String, val pkg: String)

/** Launcher 可见应用，按名称排序 —— 统一走 `AppList.current()`（隐藏应用在那里过滤）。 */
internal fun loadLauncherApps(ctx: Context): List<AppEntry> = runCatching {
    AppList.current(ctx)
        .distinctBy { it.pkg }
        .map { AppEntry(it.label, it.pkg) }
        .sortedBy { it.label }
}.getOrDefault(emptyList())

/** 4.0-4795：「按应用设置」名单页——桌面应用 + 系统应用 + 最近发过通知的服务包（含通话服务）。 */
internal fun loadWhitelistApps(ctx: Context, includeAllSystem: Boolean = false): List<AppEntry> = runCatching {
    val base = ArrayList<AppEntry>()
    val seen = HashSet<String>()
    for (e in AppList.withSystem(ctx)) {
        if (seen.add(e.pkg)) base.add(AppEntry(e.label, e.pkg))
    }
    // 并入最近发过通知的未知包 + 通话服务候选（解决「全局气泡开了但找不到通话服务」）
    NotifPkgs.appendMissingToEntries(ctx, base) { p -> NotifPkgs.friendlyLabel(ctx, p) }
    if (includeAllSystem) {
        // 打开「显示全部系统包」时：全量系统应用（含纯后台服务）也列出来供搜索
        val pm = ctx.packageManager
        val flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM or
            android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        for (ai in (pm.getInstalledApplications(0) ?: emptyList())) {
            val pkg = ai.packageName ?: continue
            if ((ai.flags and flags) == 0) continue
            if (!seen.add(pkg)) continue
            if (!AppVis.avail(pkg)) continue
            base.add(AppEntry(NotifPkgs.friendlyLabel(ctx, pkg), pkg))
        }
    }
    base.sortedBy { it.label }
}.getOrDefault(emptyList())

/**
 * 「选择音乐 App」。
 *
 * 列表来源仍是 `MainActivity.scanMusic()`（内置候选 + 名字含音乐 + 自定义），
 * 用 COUI SegmentedControl 在「内置应用 / 自定义应用」之间切换；长按自定义行可移除，
 * 长按「添加自定义应用」恢复内置列表。
 */
@Composable
internal fun MusicPickerPage(onBack: () -> Unit) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val scroll = PageScroll.of("music")
    var tick by remember { mutableIntStateOf(0) }
    var current by remember { mutableStateOf(Cfg.getStr("oupao_music_pkg", "")) }
    var tab by remember { mutableIntStateOf(0) }
    val sheet = remember { mutableStateOf(false) }

    val entries = remember(tick) {
        MainActivity.scanMusic()?.toList().orEmpty().mapNotNull { raw ->
            val r = raw ?: return@mapNotNull null
            val cut = r.indexOf('|')
            if (cut <= 0) null else AppEntry(r.substring(cut + 1), r.substring(0, cut))
        }
    }
    val customPkgs = remember(tick) {
        Cfg.getStr("oupao_music_custom", "")
            .split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }
    val customEntries = entries.filter { it.pkg in customPkgs }
    val builtinEntries = entries.filterNot { it.pkg in customPkgs }

    fun refresh() {
        MainActivity.sMus = null
        tick++
    }

    fun select(pkg: String) {
        Cfg.saveStr("oupao_music_pkg", pkg)
        Cfg.push()
        current = pkg
    }

    fun addCustom(pkg: String) {
        if (pkg.isBlank()) return
        val custom = Cfg.getStr("oupao_music_custom", "")
        if (!MusTxt.has(custom, pkg)) {
            Cfg.saveStr("oupao_music_custom", MusTxt.add(custom, pkg))
        }
        // 之前若被隐藏过，必须两个 hidden 键都清掉，否则刚添加也看不到。
        listOf("oupao_music_hidden", "oupao_music_custom_hid").forEach { key ->
            val hid = Cfg.getStr(key, "")
            if (MusTxt.has(hid, pkg)) {
                val next = MusTxt.remove(hid, pkg)
                if (next.isEmpty()) Cfg.clearKey(key) else Cfg.saveStr(key, next)
            }
        }
        Cfg.saveStr("oupao_music_pkg", pkg)
        Cfg.push()
        current = pkg
        sheet.value = false
        tab = 1
        refresh()
    }

    fun hideMusic(pkg: String) {
        val custom = Cfg.getStr("oupao_music_custom", "")
        if (!MusTxt.has(custom, pkg)) {
            val hidden = Cfg.getStr("oupao_music_hidden", "")
            if (!MusTxt.has(hidden, pkg)) Cfg.saveStr("oupao_music_hidden", MusTxt.add(hidden, pkg))
        } else {
            Cfg.saveStr("oupao_music_custom", MusTxt.remove(custom, pkg))
            val ch = Cfg.getStr("oupao_music_custom_hid", "")
            if (!MusTxt.has(ch, pkg)) Cfg.saveStr("oupao_music_custom_hid", MusTxt.add(ch, pkg))
        }
        Cfg.push()
        refresh()
    }

    fun restoreBuiltin() {
        val hidden = Cfg.getStr("oupao_music_hidden", "")
        val custom = Cfg.getStr("oupao_music_custom", "")
        if (hidden.isNotEmpty() && custom.isNotEmpty()) {
            hidden.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { item ->
                if (MusTxt.has(custom, item)) {
                    val old = Cfg.getStr("oupao_music_custom_hid", "")
                    if (!MusTxt.has(old, item)) Cfg.saveStr("oupao_music_custom_hid", old + item + "\n")
                }
            }
        }
        Cfg.clearKey("oupao_music_hidden")
        Cfg.push()
        refresh()
    }

    val shown = if (tab == 0) builtinEntries else customEntries

    PageScaffold(
        title = "选择音乐 App",
        scroll = scroll,
        onBack = onBack,
        intro = if (current.isEmpty()) "连接耳机后建议打开的应用" else "当前已选：$current",
    ) {
        CouiCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                SegmentedControl(
                    modifier = Modifier.fillMaxWidth(),
                    labels = listOf("内置应用", "自定义应用"),
                    selectedIndex = tab,
                    onSelected = { tab = it },
                    dark = dark,
                    commitOnRelease = true,
                )
            }
        }
        CouiCard {
            if (tab == 1) {
                Box(
                    Modifier.fillMaxWidth().combinedClickable(
                        onClick = { sheet.value = true },
                        onLongClick = { restoreBuiltin() },
                    )
                ) {
                    Item(
                        summary = { CouiText("从已安装应用中选择", kind = CouiTextKind.ItemSummary, color = colors.summary) },
                        trailing = { CouiIcon(CouiIcons.Filled.Add, colors.accent, 20.dp) },
                    ) {
                        CouiText("添加自定义应用", kind = CouiTextKind.ItemTitle, color = colors.title)
                    }
                }
                if (customEntries.isNotEmpty()) {
                    Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
                }
            }
            shown.forEachIndexed { index, app ->
                MusicEntryRow(
                    app = app,
                    selected = current == app.pkg,
                    onSelect = { select(app.pkg) },
                    onLongSelect = { hideMusic(app.pkg) },
                )
                if (index < shown.lastIndex) {
                    Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
                }
            }
            if (shown.isEmpty()) {
                CouiText(
                    if (tab == 0) "没有可用的内置音乐应用" else "还没有自定义应用，点上面的「添加自定义应用」",
                    Modifier.padding(horizontal = CouiPageDefaults.rowPadding, vertical = 14.dp),
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                )
            }
        }
        Footer(
            text = "点按选择；长按自定义应用可移除，长按「添加自定义应用」恢复内置列表。",
            color = colors.summary,
        )
    }

    MusicAppPickerSheet(sheet, onPick = { addCustom(it) })
}

@Composable
private fun MusicEntryRow(
    app: AppEntry,
    selected: Boolean,
    onSelect: () -> Unit,
    onLongSelect: () -> Unit,
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    Item(
        modifier = Modifier.combinedClickable(onClick = onSelect, onLongClick = onLongSelect),
        summary = { CouiText(app.pkg, kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 1) },
        trailing = {
            CouiRadioButton(
                selected = selected,
                enabled = true,
                colors = CouiRadioButtonDefaults.colors(CouiTheme.colorScheme.accent, dark),
            )
        },
    ) {
        CouiText(app.label, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

/** 「添加自定义应用」选择器：COUI 底部面板 + 搜索。 */
@Composable
private fun MusicAppPickerSheet(
    visible: MutableState<Boolean>,
    onPick: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val colors = rememberPageColors()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(visible.value) { if (visible.value) query = "" }
    val apps = remember { loadLauncherApps(ctx) }
    val shown = remember(apps, query) {
        val q = query.trim()
        if (q.isEmpty()) apps
        else apps.filter { it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }
    }

    BottomSheet(
        visible = visible,
        onDismissRequest = { visible.value = false },
        leadingButton = CouiSheetButton(onClick = { visible.value = false }, label = "取消"),
        titleContent = {
            CouiText("添加自定义应用", kind = CouiTextKind.SheetTitle, color = colors.title)
        },
        scrollableContent = false,
    ) {
        SearchField(query, { query = it }, "搜索应用", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            items(shown.size) { index ->
                val app = shown[index]
                Item(
                    onClick = { onPick(app.pkg) },
                    summary = { CouiText(app.pkg, kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 1) },
                    trailing = { CouiText("添加", kind = CouiTextKind.ItemValue, color = colors.accent) },
                ) {
                    CouiText(app.label, kind = CouiTextKind.ItemTitle, color = colors.title)
                }
                if (index < shown.lastIndex) {
                    Divider(startIndent = 0.dp, endIndent = 0.dp, color = colors.divider)
                }
            }
            if (shown.isEmpty()) {
                item {
                    CouiText(
                        "没有匹配的应用",
                        Modifier.padding(vertical = 14.dp),
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary,
                    )
                }
            }
        }
    }
}

/** COUI 风格的搜索输入框（卡片底 + 大圆角 + 细描边）。 */
@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val scheme = CouiTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = scheme.onSurface, fontSize = 16.sp),
        cursorBrush = SolidColor(scheme.accent),
        modifier = modifier
            .clip(shape)
            .background(scheme.onSurface.copy(alpha = 0.06f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                CouiText(placeholder, kind = CouiTextKind.ItemSummary, color = scheme.onSurfaceVariant)
            }
            inner()
        },
    )
}

// ---------------------------------------------------------------- 应用名单（page 6）

/**
 * 「消息提醒 → 按应用设置」统一名单页。
 *
 * 每个应用下面三个开关：消息气泡 / 信息气泡 / 屏蔽悬浮通知，分别写三份名单。
 * 名单语义沿用旧版：**空 = 全部应用**；另有内部哨兵 [NONE_PKG] 表示「全部关闭」
 * （空名单无法表达"一个都不选"，否则关掉最后一个会变回全部）。
 *
 * 顶栏用 COUI 的展开式搜索（TopAppBarSearch）；右侧引索条沿用 4068 的位置口径。
 */
@Composable
internal fun AppWhitelistPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val colors = rememberPageColors()
    val features = remember {
        listOf(
            "通知气泡" to Cfg.K_BUBBLE_APPS,
            "信息显示" to Cfg.K_SUG_INFO_APPS,
            "屏蔽悬浮通知" to Cfg.K_NOHU_APPS,
        )
    }
    val lists = remember {
        mutableStateMapOf<String, List<String>>().apply {
            features.forEach { put(it.second, Cfg.pkgList(it.second)) }
        }
    }
    var query by remember { mutableStateOf("") }
    var showAllSystem by remember { mutableStateOf(false) }
    var listMode by remember { mutableStateOf(Cfg.appListMode()) }
    val black = listMode == Cfg.APP_LIST_MODE_BLACK
    val apps = remember(showAllSystem) { loadWhitelistApps(ctx, showAllSystem) }
    fun letterOf(label: String): String = runCatching {
        val l = PinUI.firstLetter(label).uppercase()
        if (l.length == 1 && l[0] in 'A'..'Z') l else "#"
    }.getOrDefault("#")
    fun letterRank(l: String): Int = if (l == "#") 26 else (l[0] - 'A').coerceIn(0, 25)
    val shown = remember(apps, query) {
        val base = if (query.isBlank()) apps
        else apps.filter { it.label.contains(query, ignoreCase = true) || it.pkg.contains(query, ignoreCase = true) }
        base.sortedWith(compareBy({ letterRank(letterOf(it.label)) }, { it.label }))
    }
    // 置顶：微信、QQ 固定排在最前（点击顺序就是这两家），字母分组里不再重复
    val pinnedPkgs = remember { listOf("com.tencent.mm", "com.tencent.mobileqq") }
    val pinned = remember(shown) {
        pinnedPkgs.mapNotNull { p -> shown.firstOrNull { it.pkg == p } }
    }
    val sections = remember(shown) {
        val map = LinkedHashMap<String, MutableList<AppEntry>>()
        shown.filter { it.pkg !in pinnedPkgs }
            .forEach { map.getOrPut(letterOf(it.label)) { mutableListOf() }.add(it) }
        map.map { it.key to it.value }
    }
    val letters = remember { ('A'..'Z').map { it.toString() } + "#" }

    fun enabled(key: String, pkg: String): Boolean {
        val list = lists[key].orEmpty()
        if (list.size == 1 && list[0] == NONE_PKG) return false
        // 开关 = 是否在名单里：白名单=选中生效；黑名单=选中拉黑不生效。
        // 空名单两种模式都是「全部应用生效」，界面同样显示全关（旧版观感）。
        return list.contains(pkg)
    }

    fun toggle(key: String, pkg: String, on: Boolean) {
        // 空名单是"默认全部生效"的状态，不做展开；用户勾选某个 App 才把它加进名单。
        // 取消到空 = 回到默认全部生效（不写哨兵，哨兵只留给整体开关的"全部关闭"）。
        val base = lists[key].orEmpty().filter { it != NONE_PKG }
        val next = if (on) (base + pkg).distinct() else base.filter { it != pkg }
        Cfg.saveList(key, next)
        lists[key] = next
    }

    /** 整体开关：只要不是「全部关闭（哨兵）」就为开 —— 勾选单个 App 不会把它灭掉 */
    fun overallOn(key: String): Boolean {
        val list = lists[key].orEmpty()
        return !(list.size == 1 && list[0] == NONE_PKG)
    }

    /** 整体开关落盘：开 = 空名单（全部应用），关 = 哨兵（全部关闭） */
    fun switchAll(key: String, on: Boolean) {
        val saved = if (on) emptyList() else listOf(NONE_PKG)
        Cfg.saveList(key, saved)
        lists[key] = saved
    }

    fun overallText(key: String): String {
        val list = lists[key].orEmpty()
        return when {
            list.isEmpty() -> "整体开关 · 全部应用"
            list.size == 1 && list[0] == NONE_PKG -> "整体开关 · 全部关闭"
            else -> if (black) "整体开关 · 已屏蔽 " + list.size + " 个应用" else "整体开关 · 已选 " + list.size + " 个应用"
        }
    }

    /** 某个 App 的一键全开/全关：复用单开关的 toggle，保持同一套名单语义 */
    fun setAllForApp(pkg: String, on: Boolean) {
        features.forEach { toggle(it.second, pkg, on) }
    }

    fun countText(key: String): String {
        val list = lists[key].orEmpty()
        return when {
            list.isEmpty() -> "全部"
            list.size == 1 && list[0] == NONE_PKG -> "0"
            else -> list.size.toString()
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val indexView = remember { mutableStateOf<android.view.View?>(null) }
    LaunchedEffect(query) { listState.scrollToItem(0) }
    // 引索跳转的偏移：前面固定有「三个整体开关」「恢复默认」「显示全部系统包」「名单模式」，有置顶应用时再多一组
    val resetOffset = 4 + if (pinned.isEmpty()) 0 else 1

    fun jumpToLetter(letter: String) {
        val idx = sections.indexOfFirst { it.first == letter }
        if (idx < 0) return
        runCatching {
            val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            vib?.vibrate(
                android.os.VibrationEffect.createOneShot(
                    14L, android.os.VibrationEffect.DEFAULT_AMPLITUDE
                )
            )
        }
        scope.launch { listState.scrollToItem(resetOffset + idx) }
    }

    // 顶栏用 Scaffold 的 topBar 槽位：TopAppBarSurface 会自动拿到正文背景源，
    // 搜索展开时才有真正的渐进模糊（自己拼一个 Box 会直接抛「顶栏需要 backdrop」）。
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.background,
        topBar = {
            WhitelistTopBar(
                title = "按应用设置",
                onBack = onBack,
                query = query,
                onQueryChange = { query = it },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            CouiText(
                "名单模式：${if (black) "黑名单" else "白名单"} · 消息 ${countText(Cfg.K_BUBBLE_APPS)} · 信息 ${countText(Cfg.K_SUG_INFO_APPS)} · 屏蔽 ${countText(Cfg.K_NOHU_APPS)}",
                Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp),
                kind = CouiTextKind.ItemSummary,
                color = colors.summary,
            )
            // 列表整体左移 4dp，让右侧引索条正好落在卡片边缘之外（4068 口径：贴屏幕右缘 4dp）。
            Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                ) {
                    item(key = "overall") {
                        CouiCard {
                            features.forEachIndexed { index, (label, key) ->
                                GatedSwitchRow(
                                    title = label,
                                    summary = overallText(key),
                                    checked = overallOn(key),
                                    supported = true,
                                    onToggle = { on -> switchAll(key, on) },
                                )
                                if (index < features.lastIndex) {
                                    Divider(
                                        startIndent = CouiPageDefaults.rowPadding,
                                        endIndent = 0.dp,
                                        color = colors.divider,
                                    )
                                }
                            }
                        }
                    }
                    item(key = "reset_default") {
                        CouiCard {
                            Item(
                                summary = {
                                    CouiText(
                                        "清空三份名单，恢复所有 App 的默认状态（全部应用生效）",
                                        kind = CouiTextKind.ItemSummary,
                                        color = colors.summary,
                                    )
                                },
                                trailing = { CouiText("恢复", kind = CouiTextKind.ItemValue, color = colors.accent) },
                                onClick = { features.forEach { switchAll(it.second, true) } },
                            ) {
                                CouiText("恢复默认", kind = CouiTextKind.ItemTitle, color = colors.title)
                            }
                        }
                    }
                    item(key = "show_sys_pkgs") {
                        CouiCard {
                            GatedSwitchRow(
                                title = "显示全部系统包",
                                summary = "包含通话服务(com.android.server.telecom)等无桌面图标的后台服务；最近弹过通知的服务已自动列出",
                                checked = showAllSystem,
                                supported = true,
                                onToggle = { on -> showAllSystem = on },
                            )
                        }
                    }
                    item(key = "list_mode") {
                        CouiCard {
                            CouiSegmentedRow(
                                title = "名单模式",
                                summary = if (black)
                                    "黑名单：名单里的应用不生效（其余应用正常生效）"
                                else
                                    "白名单：只有名单里的应用生效（空名单 = 全部应用）",
                                labels = listOf("白名单", "黑名单"),
                                selectedIndex = if (black) 1 else 0,
                                onSelected = { i ->
                                    val next = if (i == 1) Cfg.APP_LIST_MODE_BLACK else Cfg.APP_LIST_MODE_WHITE
                                    if (next != listMode) {
                                        Cfg.saveStr(Cfg.K_APP_LIST_MODE, next)
                                        Cfg.push()
                                        listMode = next
                                    }
                                },
                            )
                        }
                    }
                    if (pinned.isNotEmpty()) {
                        item(key = "pin_sec") {
                            CouiText(
                                "置顶",
                                Modifier.padding(start = 28.dp, top = 12.dp, bottom = 4.dp),
                                kind = CouiTextKind.GroupTitle,
                                color = colors.summary,
                            )
                            CouiCard {
                                pinned.forEachIndexed { index, app ->
                                    AppTripleSwitchRow(
                                        app = app,
                                        features = features,
                                        enabledOf = { key -> enabled(key, app.pkg) },
                                        onToggle = { key, on -> toggle(key, app.pkg, on) },
                                        onToggleAll = { on -> setAllForApp(app.pkg, on) },
                                    )
                                    if (index < pinned.lastIndex) {
                                        Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
                                    }
                                }
                            }
                        }
                    }
                    sections.forEach { (letter, list) ->
                        item(key = "sec_" + letter) {
                            CouiText(
                                letter,
                                Modifier.padding(start = 28.dp, top = 12.dp, bottom = 4.dp),
                                kind = CouiTextKind.GroupTitle,
                                color = colors.summary,
                            )
                            CouiCard {
                                list.forEachIndexed { index, app ->
                                    AppTripleSwitchRow(
                                        app = app,
                                        features = features,
                                        enabledOf = { key -> enabled(key, app.pkg) },
                                        onToggle = { key, on -> toggle(key, app.pkg, on) },
                                        onToggleAll = { on -> setAllForApp(app.pkg, on) },
                                    )
                                    if (index < list.lastIndex) {
                                        Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
                                    }
                                }
                            }
                        }
                    }
                    if (sections.isEmpty()) {
                        item {
                            CouiText(
                                "没有匹配的应用",
                                Modifier.padding(20.dp),
                                kind = CouiTextKind.ItemSummary,
                                color = colors.summary,
                            )
                        }
                    }
                }
                // 4065：复用「更多应用」那条引索条的 BarView 绘制（IdxBar.BarView），
                // 宽度/字号/高度按 MorePanel 的比例：16dp、12dp 字、列表区域 90% 高；贴屏幕右缘 4dp。
                // 这里父容器已经留了 4dp 边距，所以直接贴右对齐就是 4068 的位置，不再额外 offset。
                Box(
                    Modifier.align(Alignment.CenterEnd)
                        .width(16.dp).fillMaxHeight(0.9f)
                ) {
                    AndroidView(
                        factory = { c ->
                            IdxBar.newPageStrip(c).also {
                                IdxBar.initPageStrip(
                                    ArrayList<String>().apply { addAll(letters) },
                                    Ui.dp(c, 12).toFloat(),
                                )
                                indexView.value = it
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                            .pointerInput(sections, letters) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var last: String? = null
                                    fun pick(y: Float) {
                                        val i = (y / size.height * letters.size).toInt()
                                            .coerceIn(0, letters.lastIndex)
                                        val l = letters[i]
                                        if (l != last) {
                                            last = l
                                            IdxBar.setPageStripCur(i)
                                            indexView.value?.invalidate()
                                            jumpToLetter(l)
                                        }
                                    }
                                    pick(down.position.y)
                                    down.consume()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        pick(ch.position.y)
                                        ch.consume()
                                    }
                                    IdxBar.setPageStripCur(-1)
                                    indexView.value?.invalidate()
                                }
                            },
                    )
                }
            }
        }
    }
}

/** 名单页顶栏：COUI 展开式顶栏搜索（API 34+），低版本退回普通搜索框。 */
@Composable
internal fun WhitelistTopBar(
    title: String,
    onBack: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val colors = rememberPageColors()
    if (Build.VERSION.SDK_INT >= 34) {
        var expanded by remember { mutableStateOf(false) }
        var focusPending by remember { mutableStateOf(false) }
        val state = rememberCouiTopAppBarSearchState(expanded)
        val keyboard = LocalSoftwareKeyboardController.current
        val close = {
            expanded = false
            focusPending = false
            keyboard?.hide()
            Unit
        }
        BackHandler(enabled = expanded) { close() }
        TopAppBarSurface(modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(top = statusBarTop())
                    .heightIn(min = 64.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TopAppBarButton(onClick = { if (expanded) close() else onBack() }) {
                    CouiIcon(CouiIcons.Filled.Back, colors.title, 24.dp, "返回")
                }
                TopAppBarSearch(
                    modifier = Modifier.weight(1f),
                    state = state,
                    query = query,
                    onQueryChange = onQueryChange,
                    onSearch = { close() },
                    placeholder = "搜索应用",
                    focusPending = focusPending,
                    onFocused = { focusPending = false },
                    trailingIcon = {
                        if (expanded) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).clickable { close() },
                                contentAlignment = Alignment.Center,
                            ) {
                                CouiIcon(CouiIcons.Filled.Close, colors.summary, 18.dp, "关闭搜索")
                            }
                        }
                    },
                ) {
                    CouiText(title, kind = CouiTextKind.TopBar, color = colors.title)
                }
                TopAppBarButtonGroup {
                    TopAppBarSearchButton(
                        state = state,
                        onClick = {
                            expanded = true
                            focusPending = true
                        },
                        contentDescription = "搜索应用",
                    )
                }
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(top = statusBarTop()).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                CouiIcon(CouiIcons.Filled.Back, colors.title, 24.dp, "返回")
            }
            Box(Modifier.weight(1f)) {
                SearchField(query, onQueryChange, "搜索应用", Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * 缩小子选项开关，并把 COUI 开关自带的透明触摸区裁掉：
 * 布局高度只按「可见轨道」算（[rowH]），开关在行内垂直居中。
 * 只用 scale 的话，48dp 的触摸区仍占布局，行与行之间会留着大块空白。
 */
private fun Modifier.compactSwitch(s: Float, rowH: Dp): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val w = (p.width * s).roundToInt().coerceAtLeast(1)
    val h = rowH.roundToPx().coerceAtLeast(1)
    layout(w, h) {
        val dy = (h - (p.height * s)) / 2f
        p.placeWithLayer(0, dy.roundToInt()) {
            scaleX = s
            scaleY = s
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

/** 一个应用 + 三个功能开关（文字居中、开关在下，三列等宽）。 */
@Composable
private fun AppTripleSwitchRow(
    app: AppEntry,
    features: List<Pair<String, String>>,
    enabledOf: (String) -> Boolean,
    onToggle: (String, Boolean) -> Unit,
    onToggleAll: (Boolean) -> Unit,
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val allOn = features.all { enabledOf(it.second) }
    Column(Modifier.fillMaxWidth().padding(horizontal = CouiPageDefaults.rowPadding, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CouiText(
                app.label,
                Modifier.weight(1f),
                kind = CouiTextKind.ItemTitle,
                color = colors.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 一键全开/全关：和下面三颗同款 COUI 开关（默认大小）；三颗都开时它为开
            CouiSwitchBase(
                checked = allOn,
                onCheckedChange = { on -> onToggleAll(on) },
                dark = dark,
                colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
            )
        }
        Spacer(Modifier.height(2.dp))
        // 三个子选项：文字在左、开关在右
        features.forEachIndexed { index, (label, key) ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    label,
                    Modifier.weight(1f),
                    style = TextStyle(color = colors.summary, fontSize = 11.sp),
                    maxLines = 1,
                )
                CouiSwitchBase(
                    modifier = Modifier.compactSwitch(0.75f, 24.dp),
                    checked = enabledOf(key),
                    onCheckedChange = { on -> onToggle(key, on) },
                    dark = dark,
                    colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
                )
            }
            if (index < features.lastIndex) {
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- 轻量打开（双列插图卡片）

private data class LightCard(val title: String, val key: String, val icon: Int)

/** 顺序/名称对齐 Flyme 轻量打开页（插图沿用其资源，日/夜各一套）。 */
private val LIGHT_CARDS = listOf(
    LightCard("竖屏打开通知", Cfg.K_LIGHT_NOTIF_PORT, R.drawable.lightweight_open_vertical_notification),
    LightCard("横屏打开通知", Cfg.K_LIGHT_NOTIF_LAND, R.drawable.lightweight_open_horizontal_notification),
    LightCard("控制中心", Cfg.K_LIGHT_QS, R.drawable.lightweight_open_center_control),
    LightCard("跳转到设置", Cfg.K_LIGHT_JUMP_SETTINGS, R.drawable.lightweight_open_jump_setting),
    LightCard("应用间跳转", Cfg.K_LIGHT_JUMP_THIRD, R.drawable.lightweight_open_jump_to_other),
    LightCard("分享至应用", Cfg.K_LIGHT_SHARE, R.drawable.lightweight_open_share_to),
    LightCard("文本操作", Cfg.K_LIGHT_TEXT, R.drawable.lightweight_open_text),
    LightCard("游戏内跳转", Cfg.K_LIGHT_GAME, R.drawable.lightweight_open_game_inner),
)

/** 轻量打开页顶部的「应用黑名单」入口卡片（左右边距与下方双列卡片完全一致） */
@Composable
private fun LightBlacklistEntry() {
    val colors = rememberPageColors()
    val owner = LocalLifecycleOwner.current
    var rev by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) rev++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val count = remember(rev) { Cfg.lightBlackList().size }
    CouiCard(
        title = "应用限制",
        footer = "黑名单中的应用：它发来的通知、从它跳出的应用/分享，以及跳到它的操作都不会被轻量打开接管。",
    ) {
        Item(
            icon = { CouiIcon(CouiIcons.Outlined.SliderCustom, colors.accent, 26.dp) },
            iconSize = 30.dp,
            summary = {
                CouiText(
                    "选中的应用不生效轻量打开（按默认全屏方式打开）",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                )
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CouiText(
                        if (count == 0) "未添加" else "已拉黑 $count 个",
                        kind = CouiTextKind.ItemValue,
                        color = if (count == 0) colors.summary else colors.accent,
                    )
                    CouiIcon(CouiIcons.Filled.Next, colors.summary, 18.dp)
                }
            },
            onClick = { MainActivity.navTo(18) },
        ) {
            CouiText("应用黑名单", kind = CouiTextKind.ItemTitle, color = colors.title)
        }
    }
}

@Composable
private fun LightOpenCards(masterKey: String?, masterOn: Boolean, setMaster: (Boolean) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = CouiPageDefaults.horizontalMargin),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LIGHT_CARDS.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { c ->
                    LightCardItem(c, masterKey, masterOn, setMaster, Modifier.weight(1f))
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LightCardItem(
    card: LightCard,
    masterKey: String?,
    masterOn: Boolean,
    setMaster: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = rememberPageColors()
    val cap = remember(card.key) { Caps.capOf(card.key) }
    val supported = remember(card.key, cap) { if (cap == null) true else Caps.supported(cap) == true }
    var checked by remember(card.key) { mutableStateOf(Cfg.getInt(card.key, 0) == 1) }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .clip(shape)
            .background(colors.card)
            .clickable {
                if (!supported) {
                    toast(CAP_NO_SUPPORT)
                    return@clickable
                }
                val next = !checked
                // 打开子项时若总开关关着，先开总开关（与列表行同一套行为）
                if (next && masterKey != null && !masterOn) {
                    Cfg.save(masterKey, true)
                    setMaster(true)
                }
                saveToggle(card.key, next) { ok -> if (ok) checked = next }
            }
            .padding(horizontal = 10.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(card.icon),
            contentDescription = null,
            modifier = Modifier.height(118.dp),
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.height(10.dp))
        CouiText(card.title, kind = CouiTextKind.ItemTitle, color = colors.title, maxLines = 1)
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(7.dp))
                .background(if (checked) colors.accent else Color.Transparent)
                .border(1.5.dp, if (checked) colors.accent else colors.divider, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
                    val p = androidx.compose.ui.graphics.Path()
                    p.moveTo(size.width * 0.12f, size.height * 0.55f)
                    p.lineTo(size.width * 0.42f, size.height * 0.82f)
                    p.lineTo(size.width * 0.9f, size.height * 0.2f)
                    drawPath(
                        p,
                        Color.White,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 2.2.dp.toPx(),
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round,
                        ),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 渲染器

/** 一页设置：折叠大标题 + 可选总开关 + 分组卡片 + 页脚。 */
@Composable
internal fun SettingsPageScreen(spec: PageSpec, onBack: (() -> Unit)?) {
    val colors = rememberPageColors()
    val scroll = PageScroll.of(spec.title)
    val owner = LocalLifecycleOwner.current
    // 子页（如扇形高级设置）里改了开关后返回本页：ON_RESUME 自增 rev 让锁定行和预览立即重读配置
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) fanAdvRev.value++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    // 页面总开关状态提到这一层：子开关打开时可以把它一起打开（见 SwitchRow）。
    var pageMasterOn by remember(spec.masterKey) {
        mutableStateOf(spec.masterKey?.let { Cfg.masterChecked(it) } ?: true)
    }
    PageScaffold(
        title = spec.title,
        scroll = scroll,
        onBack = onBack,
        intro = spec.subtitle,
        sticky = if (spec.fanPreview) ({ FanPreviewCard() }) else null,
    ) {
        if (spec.lightCards) {
            // 轻量打开页最顶部：应用黑名单入口（无开关，右侧显示当前拉黑数量）
            LightBlacklistEntry()
        }
        if (spec.masterKey != null && !spec.masterHidden) {
            val mCap = remember(spec.masterKey) { Caps.capOf(spec.masterKey) }
            val mOk = remember(spec.masterKey, mCap) { if (mCap == null) true else Caps.supported(mCap) == true }
            CouiCard {
                GatedSwitchRow(
                    title = spec.masterLabel,
                    summary = spec.masterSummary,
                    checked = pageMasterOn,
                    supported = mOk,
                    onToggle = { on ->
                        saveToggle(spec.masterKey, on) { ok -> if (ok) pageMasterOn = on }
                    },
                )
            }
        }
        if (spec.payTwoColumn) {
            PayTwoColumnCards()
        }
        if (spec.lightCards) {
            LightOpenCards(spec.masterKey, pageMasterOn) { pageMasterOn = it }
        } else spec.cards.forEach { card ->
            CouiCard {
                card.rows.forEachIndexed { index, row ->
                    // 扇形高级设置开启时：Flyme菜单页的常规菜单参数全部锁定（松手收起/聚合支付/高级入口除外）
                    val advLocked = if (spec.title == "Flyme菜单") {
                        fanAdvRev.value
                        // 松手收起、聚合支付、斜滑呼出位置、高级设置入口都不接管，保持可用
                        val notOwned = setOf("oupao_fly_stay_off", "oupao_pay_on")
                        Cfg.fanAdvOn() && row.key !in notOwned && row.title != "斜滑呼出位置" && row.to != 19
                    } else false
                    val effRow = if (advLocked) row.copy(
                        lockedHint = { "已由高级扇形设置接管，点此或到「高级设置」调整" },
                        // 顺手让锁定行的 summary 显示锁定提示（对 Choice/Slider/Switch 统一）
                        summary = "已由高级扇形设置接管（原设置已保留）",
                    ) else row
                    when (row.kind) {
                        RowKind.SWITCH, RowKind.NAV_SWITCH -> SwitchRow(
                            effRow, spec.masterKey, pageMasterOn,
                            { pageMasterOn = it }
                        )
                        RowKind.NAV -> NavRow(effRow) { openTarget(row) }
                        RowKind.SLIDER -> SliderRow(effRow)
                        RowKind.CHOICE -> ChoiceRow(effRow)
                        RowKind.ACTION -> ActionRow(effRow) { openTarget(row) }
                    }
                    if (index < card.rows.lastIndex) {
                        Divider(startIndent = CouiPageDefaults.rowPadding, endIndent = 0.dp, color = colors.divider)
                    }
                }
            }
        }
        if (!spec.footer.isNullOrBlank()) {
            Footer(text = spec.footer, color = colors.summary)
        }
    }
}

private fun openTarget(row: RowSpec) {
    row.onAction?.let { it(); return }
    when {
        row.sugFrom >= 0 -> MainActivity.navToSug(row.sugFrom)
        row.to >= 0 -> MainActivity.navTo(row.to)
    }
}

private val ROOT_NEEDED = emptySet<String>()

/**
 * 这些键「配置文件写进去」不等于「功能生效」，必须回读功能真正看的那一路。
 *
 * 实测踩坑：`oupao_notif_fly` 的判定方在 SystemUI，原来读的是系统属性（只有 root 能写）；
 * 用户把模块的 root 关掉后，开关能拨、配置文件也改了，但属性没变 → 功能照旧。
 */
private val EFFECT_READ: Map<String, () -> Boolean?> = mapOf(
    "oupao_light_open" to ({ Cfg.getBoolRaw("oupao_light_open", false) }),
    "oupao_sidebar_noswipe" to ({ Cfg.getBoolRaw("oupao_sidebar_noswipe", false) }),
)

/** 能力位判定为「不支持」时统一用这句话。 */
internal val CAP_NO_SUPPORT: String = Caps.NO_SUPPORT

private fun toast(msg: String) {
    runCatching {
        val ctx = Ui.appCtx ?: return@runCatching
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }
}

/**
 * 开关落盘 + **先确认系统采纳，再动 UI**。
 *
 * 1) 写配置并回读配置文件；写不进去 → 立刻失败，UI 一动不动。
 * 2) 关键键（[EFFECT_READ]）等 ~0.9s 从功能真正读的通道回读确认；没采纳就退回原值。
 * 3) 其余键：回读文件后就翻（读写同一条文件通道）。
 */
private fun saveToggle(key: String, value: Boolean, onResult: ((Boolean) -> Unit)? = null): Boolean {
    if (key in ROOT_NEEDED) {
        val ok = runCatching { EnvCheck.root().first }.getOrDefault(false)
        if (!ok) {
            toast("写入失败：该选项需要 root 权限")
            return false
        }
    }
    Cfg.save(key, value)
    val want = if (value) "1" else "0"
    val got = runCatching { Cfg.getStrFresh(key, "") }.getOrDefault("").trim()
    if (got != want) {
        toast("写入失败：配置未落盘（$key=$got）")
        return false
    }
    val readEffect = EFFECT_READ[key]
    if (readEffect != null) {
        val rootOk = runCatching { EnvCheck.root().first }.getOrDefault(false)
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                val real = runCatching { readEffect() }.getOrNull()
                if (real == value) {
                    onResult?.invoke(true)
                    toast("立即生效")
                } else {
                    runCatching { Cfg.save(key, !value) }
                    onResult?.invoke(false)
                    toast(
                        if (!rootOk) "写入失败：该选项需要 root 权限，已保持原状态"
                        else "写入失败：系统未采纳（仍是「" + (if (real == true) "开" else "关") +
                            "」），已保持原状态"
                    )
                }
            }, 900)
        }
        return true
    }
    onResult?.invoke(true)
    toast("立即生效")
    return true
}

/** 旧滑条松手路径（SlCb.onStopTrackingTouch）：saveStr → CFG intent → push。 */
private fun saveSlider(key: String, value: Int) {
    runCatching {
        val v = value.toString()
        Cfg.saveStr(key, v)
        Ev.send(Ev.it("io.github.hexue3.oupao.CFG").putExtra(key, v))
        Cfg.push()
    }
}

/** 带能力位闸门的整行开关（页面总开关用）：不支持时点击只提示，开关保持关闭。 */
@Composable
private fun GatedSwitchRow(
    title: String,
    summary: String?,
    checked: Boolean,
    supported: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val source = remember { MutableInteractionSource() }
    Item(
        modifier = Modifier.toggleable(
            value = checked && supported,
            interactionSource = source,
            indication = null,
            role = Role.Switch,
            onValueChange = { on ->
                if (supported) onToggle(on) else toast(CAP_NO_SUPPORT)
            },
        ),
        summary = (if (!supported) CAP_NO_SUPPORT else summary)?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
        trailing = {
            CouiSwitchBase(
                checked = checked && supported,
                onCheckedChange = null,
                interactionSource = source,
                onDragCheckedChange = if (supported) onToggle else null,
                enabled = supported,
                dark = dark,
                colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
            )
        },
    ) {
        CouiText(title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

@Composable
internal fun SwitchRow(
    spec: RowSpec,
    pageMasterKey: String? = null,
    pageMasterOn: Boolean = true,
    setPageMaster: (Boolean) -> Unit = {},
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val customChecked = spec.checkedOf
    val customToggle = spec.onToggle
    if (customChecked != null && customToggle != null) {
        CustomSwitchRow(spec, customChecked, customToggle)
        return
    }
    val key = spec.key ?: return
    val key2 = spec.key2
    // 系统不支持这个钩子时，整行置灰、开关点不动。
    val cap = remember(key) { Caps.capOf(key) }
    val supported = remember(key, cap) { if (cap == null) true else Caps.supported(cap) == true }
    val lockHint = spec.lockedHint?.invoke()
    val locked = lockHint != null
    // 4121：必须在组合期读出 .intValue（订阅该状态）再作 remember 键——
    // 直接把 State 对象当键是按对象同一性比较的，intValue++ 不会触发重置。
    val gestRev = revBubGestures.intValue
    val advRev = fanAdvRev.value
    var checked by remember(key, key2, locked, gestRev, advRev) {
        mutableStateOf(
            Cfg.getInt(key, spec.def) == 1 &&
                (key2 == null || Cfg.getInt(key2, spec.def) == 1)
        )
    }
    var busy by remember(key) { mutableStateOf(false) }
    val source = remember(key) { MutableInteractionSource() }

    fun doSave(next: Boolean) {
        val accepted = saveToggle(key, next) { ok ->
            busy = false
            if (ok) {
                checked = next
                if (key2 != null) Cfg.save(key2, next)
                spec.afterSave?.invoke(next)
            }
        }
        if (!accepted) busy = false
    }

    fun persist(next: Boolean) {
        if (!supported) {
            toast(CAP_NO_SUPPORT)
            return
        }
        if (locked) return
        if (busy) return
        busy = true
        // 打开子开关时，如果页面总开关还关着，先把总开关打开；否则子开关写进去也被挡。
        if (next && pageMasterKey != null && !pageMasterOn) {
            val okMaster = saveToggle(pageMasterKey, true) { ok ->
                if (ok) {
                    setPageMaster(true)
                    busy = false
                    doSave(next)
                } else {
                    busy = false
                }
            }
            if (!okMaster) busy = false
            return
        }
        doSave(next)
    }

    val summaryText = when {
        !supported ->
            if (key == Cfg.K_VIDEO_NO_PAUSE && Cfg.isC17()) {
                "ColorOS 17 系统默认上滑不暂停，无需开启"
            } else {
                CAP_NO_SUPPORT
            }
        locked -> lockHint
        else -> spec.summary
    }

    if (spec.kind == RowKind.NAV_SWITCH) {
        // 箭头行：点整行进子页；开关单独负责自己的开与关。
        Item(
            onClick = {
                if (!locked) openTarget(spec)
            },
            summary = summaryText?.takeIf { it.isNotBlank() }?.let { text ->
                { ExpandableSummary(text, colors.summary) }
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CouiIcon(CouiIcons.Filled.Next, colors.summary, 18.dp)
                    CouiSwitchBase(
                        checked = (checked && supported) || locked,
                        onCheckedChange = { persist(it) },
                        enabled = supported && !busy && !locked,
                        dark = dark,
                        colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
                    )
                }
            },
        ) {
            CouiText(spec.title, kind = CouiTextKind.ItemTitle, color = colors.title)
        }
        return
    }

    Item(
        modifier = Modifier.toggleable(
            value = (checked && supported) || locked,
            interactionSource = source,
            indication = null,
            enabled = !locked,
            role = Role.Switch,
            onValueChange = { persist(it) },
        ),
        summary = summaryText?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
        trailing = {
            CouiSwitchBase(
                checked = (checked && supported) || locked,
                onCheckedChange = null,
                interactionSource = source,
                onDragCheckedChange = if (supported && !busy && !locked) ({ persist(it) }) else null,
                enabled = supported && !busy && !locked,
                dark = dark,
                colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
            )
        },
    ) {
        CouiText(spec.title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

/**
 * 入口行的「合一开关」：状态来自三份名单（不是单个布尔键）。
 * 用户可能在子页里改完再返回，所以 ON_RESUME 时重新取一次，避免显示旧状态。
 */
@Composable
private fun CustomSwitchRow(
    spec: RowSpec,
    checkedOf: () -> Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val owner = LocalLifecycleOwner.current
    var rev by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) rev++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val checked = remember(rev) { checkedOf() }
    Item(
        onClick = { openTarget(spec) },
        summary = spec.summary?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CouiIcon(CouiIcons.Filled.Next, colors.summary, 18.dp)
                CouiSwitchBase(
                    checked = checked,
                    onCheckedChange = { on -> onToggle(on); rev++ },
                    dark = dark,
                    colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
                )
            }
        },
    ) {
        CouiText(spec.title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

@Composable
private fun NavRow(spec: RowSpec, onClick: () -> Unit) {
    val colors = rememberPageColors()
    val lockHint = spec.lockedHint?.invoke()
    Item(
        onClick = { if (lockHint == null) onClick() },
        summary = (lockHint ?: spec.summary)?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
        trailing = { CouiIcon(CouiIcons.Filled.Next, colors.summary, 18.dp) },
    ) {
        CouiText(spec.title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

@Composable
private fun ActionRow(spec: RowSpec, onClick: () -> Unit) {
    val colors = rememberPageColors()
    val lockHint = spec.lockedHint?.invoke()
    Item(
        onClick = { if (lockHint == null) onClick() },
        summary = spec.summary?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
        trailing = { CouiIcon(CouiIcons.Filled.Next, colors.accent, 18.dp) },
    ) {
        CouiText(spec.title, kind = CouiTextKind.ItemTitle, color = colors.title)
    }
}

/** 整数滑条行：标题 + 实时值 + COUI Slider（保留旧 min/max/step）。 */
@Composable
private fun SliderRow(spec: RowSpec) {
    val colors = rememberPageColors()
    val key = spec.key ?: return
    val lockHint = spec.lockedHint?.invoke()
    val locked = lockHint != null
    // ⚠️ Cfg.getInt 只读一个字节（'0'→0，其它→1），它是布尔读取器。
    // 数值必须走 getNumber（= intOf(rawStr)），否则 100 会显示成 1。
    val persistOn = spec.persistKey?.let { Cfg.getInt(it, 0) == 1 } ?: false
    val initial = if (persistOn) spec.max else
        Cfg.getNumber(key, spec.sliderDefault).coerceIn(spec.min, spec.max)
    var value by remember(key, locked, fanAdvRev.value) { mutableStateOf(initial.toFloat()) }
    var showNumInput by remember { mutableStateOf(false) }
    val isEnd = spec.endLabel != null && value.toInt() >= spec.max
    Column(Modifier.fillMaxWidth().padding(horizontal = CouiPageDefaults.rowPadding, vertical = 12.dp).then(if (locked) Modifier.alpha(0.55f) else Modifier)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CouiText(spec.title, kind = CouiTextKind.ItemTitle, color = colors.title)
                val sumText = lockHint ?: spec.summary
                if (!sumText.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    ExpandableSummary(sumText, if (locked) colors.accent else colors.summary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier.clip(CircleShape).background(colors.accent.copy(alpha = 0.12f))
                    .then(if (!locked) Modifier.clickable { showNumInput = true } else Modifier)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                CouiText(
                    if (isEnd) spec.endLabel!! else "${value.toInt()}${spec.unit}",
                    kind = CouiTextKind.ItemValue,
                    color = if (locked) colors.disabled else colors.accent,
                    textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().then(if (locked) Modifier.alpha(0.4f) else Modifier)) {
            SliderWithDefaultDot(
                value = value,
                min = spec.min, max = spec.max, sliderDefault = spec.sliderDefault,
                steps = if (spec.step <= 1) 0 else ((spec.max - spec.min) / spec.step - 1).coerceAtLeast(0),
                onValueChange = {
                    if (!locked) {
                        value = it
                        spec.onLive?.invoke(it.toInt())
                    }
                },
                onValueChangeFinished = {
                    if (locked) return@SliderWithDefaultDot
                    val v = value.toInt()
                    val persistKey = spec.persistKey
                    if (persistKey != null) {
                        val persist = v >= spec.max
                        Cfg.save(persistKey, persist)
                        // 常驻时把秒数收回到最大值前一档，避免下次取消常驻直接又落在端点。
                        saveSlider(key, if (persist) (spec.max - 1) else v)
                    } else {
                        saveSlider(key, v)
                    }
                    spec.onRelease?.invoke()
                },
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            CouiText("${spec.min}${spec.unit}", kind = CouiTextKind.GroupFooter, color = colors.summary)
            CouiText(spec.endLabel ?: "${spec.max}${spec.unit}", kind = CouiTextKind.GroupFooter, color = colors.summary)
        }
    }
    NumberInputDialog(
        visible = showNumInput,
        title = spec.title,
        current = value.toInt(),
        min = spec.min,
        max = spec.max,
        unit = spec.unit.trim(),
        onConfirm = { v ->
            val aligned = if (spec.step > 1) ((v - spec.min) / spec.step) * spec.step + spec.min else v
            val iv = aligned.coerceIn(spec.min, spec.max)
            value = iv.toFloat()
            spec.onLive?.invoke(iv)
            val persistKey = spec.persistKey
            if (persistKey != null) {
                val persist = iv >= spec.max
                Cfg.save(persistKey, persist)
                saveSlider(key, if (persist) (spec.max - 1) else iv)
            } else {
                saveSlider(key, iv)
            }
            spec.onRelease?.invoke()
        },
        onDismiss = { showNumInput = false },
    )
}

/** 「扇形布局」实时预览的共享状态（滑条拖动时即时更新，不落盘） */
private object FanPrev {
    var range by mutableStateOf(40)
    var icon by mutableStateOf(100)
    var scale by mutableStateOf(100)
    var gapIn by mutableStateOf(24)
    var gapOut by mutableStateOf(24)
    var angle by mutableStateOf(74)
    var dir by mutableStateOf(0)
}

/**
 * 页顶「扇形布局」预览：三环 + 角上触发范围 + 张角/展开朝向/间距，全部随滑条实时变化。
 * 取代旧的 FlyPrev/FlyArea 浮层（那套贴在 MainActivity 上，设置页搬到 PageActivity 后就看不到）。
 */
@Composable
private fun FanPreviewCard() {
    val colors = rememberPageColors()
    val accent = colors.accent
    fanAdvRev.value
    val advOn = remember(fanAdvRev.value) { Cfg.fanAdvOn() }
    val advSnap = remember(fanAdvRev.value, advOn) { if (advOn) FanAdv.loadSnapshot() else null }
    if (advOn && advSnap != null) {
        // 高级模式开启：Flyme菜单页的常规滑条不再控制菜单，吸顶预览改为展示高级布局缩略图
        androidx.compose.runtime.LaunchedEffect(Unit) { FanAdv.invalidate() }
    }
    androidx.compose.runtime.LaunchedEffect(advOn) {
        runCatching {
            FanPrev.range = Cfg.flyRange()
            FanPrev.icon = Cfg.iconSize()
            FanPrev.scale = Cfg.flyScale()
            FanPrev.gapIn = Cfg.flyGapInPct()
            FanPrev.gapOut = Cfg.flyGapOutPct()
            FanPrev.angle = Cfg.flyAngleDeg()
            FanPrev.dir = Cfg.flyDirDeg()
        }
    }
    CouiCard {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(if (advOn) 140.dp else 170.dp)) {
            if (advOn && advSnap != null) {
                // 按比例画高级布局缩略图（与高级设置页同一套 FanAdv.computePos 口径）
                val w = size.width
                val h = size.height
                val cx = w - 12.dp.toPx()
                val cy = h - 12.dp.toPx()
                // 1 dp 在缩略图里占的像素（手机高 2640px≈754dp，缩略图高 h 像素 → 比例 = h / 754）
                val dpScale = h / 754f
                val rMaxPx = (176f * advSnap.scalePct / 100f) * dpScale
                drawArc(
                    color = accent.copy(alpha = 0.06f),
                    startAngle = 180f, sweepAngle = 90f, useCenter = true,
                    topLeft = androidx.compose.ui.geometry.Offset(cx - rMaxPx * 1.35f, cy - rMaxPx * 1.35f),
                    size = androidx.compose.ui.geometry.Size(rMaxPx * 2.7f, rMaxPx * 2.7f),
                )
                val ringsInfo = listOf(
                    Triple(1, advSnap.contentIn, advSnap.gapInPct),
                    Triple(0, "pins", 0),
                    Triple(2, advSnap.contentOut, advSnap.gapOutPct),
                )
                for ((rk, content, gapPct) in ringsInfo) {
                    if (content == "off") continue
                    val cap = FanAdv.ringCap(rk, advSnap.angleDeg)
                    val rRing = when (rk) {
                        1 -> (rMaxPx - rMaxPx * gapPct / 100f).coerceAtLeast(8.dp.toPx())
                        2 -> rMaxPx + rMaxPx * gapPct / 100f
                        else -> rMaxPx
                    }
                    drawArc(
                        color = accent.copy(alpha = if (rk == 0) 0.18f else 0.10f),
                        startAngle = 180f + (45f - advSnap.angleDeg / 2f * (if (rk == 1) advSnap.factorInPct / 100f else if (rk == 2) advSnap.factorOutPct / 100f else 1f)),
                        sweepAngle = (advSnap.angleDeg * (if (rk == 1) advSnap.factorInPct / 100f else if (rk == 2) advSnap.factorOutPct / 100f else 1f)).coerceAtMost(120f),
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(cx - rRing, cy - rRing),
                        size = androidx.compose.ui.geometry.Size(rRing * 2f, rRing * 2f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                    )
                    val baseIconR = (5.5f.dp.toPx() * advSnap.iconPct / 100f)
                    for (j in 0 until cap) {
                        val pk = "$rk:$j"
                        val pose = advSnap.poses[pk]
                        val deg = pose?.angDeg ?: FanAdv.ringAngle(rk, j, cap, advSnap)
                        val rr = if (pose != null) rMaxPx * pose.rPct / 100f else rRing
                        val rad = baseIconR * (if (pose != null) pose.sizeMul / 100f else if (rk == 1) advSnap.iconMulInPct / 100f else if (rk == 2) advSnap.iconMulOutPct / 100f else 1f)
                        val a = Math.toRadians(deg.toDouble())
                        val ox = -advSnap.originInDp * dpScale
                        val oy = -advSnap.originUpDp * dpScale
                        val px = cx + ox - (Math.cos(a) * rr).toFloat()
                        val py = cy + oy - (Math.sin(a) * rr).toFloat()
                        drawCircle(accent.copy(alpha = 0.2f), radius = rad, center = androidx.compose.ui.geometry.Offset(px, py))
                        drawCircle(accent.copy(alpha = 0.55f), radius = rad, center = androidx.compose.ui.geometry.Offset(px, py), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f.dp.toPx()))
                    }
                }
                return@Canvas
            }
            val w = size.width
            val h = size.height
            val padPx = 10.dp.toPx()
            val cx = w - padPx
            val cy = h - padPx
            val baseR = minOf(w, h) * 0.60f * (FanPrev.scale / 100f)
            val innerR = baseR * (1f - FanPrev.gapIn / 100f)
            val outerR = baseR * (1f + FanPrev.gapOut / 100f)
            val span = FanPrev.angle.toFloat()
            val startA = 45f - span / 2f + FanPrev.dir
            fun pos(r: Float, deg: Float): androidx.compose.ui.geometry.Offset {
                val a = Math.toRadians(deg.toDouble())
                return androidx.compose.ui.geometry.Offset(
                    cx - (Math.cos(a) * r).toFloat(),
                    cy - (Math.sin(a) * r).toFloat()
                )
            }
            // 角上触发范围（热区）：真实菜单是按 176dp×扇区% 定半径，这里按同一比例缩到预览里
            val rMaxDp = 176.0f * (FanPrev.scale / 100f)
            val rangePx = baseR * (FanPrev.range.toFloat() / Math.max(1.0f, rMaxDp))
            drawArc(
                color = accent.copy(alpha = 0.10f),
                startAngle = 180f, sweepAngle = 90f, useCenter = true,
                topLeft = androidx.compose.ui.geometry.Offset(cx - rangePx, cy - rangePx),
                size = androidx.compose.ui.geometry.Size(rangePx * 2f, rangePx * 2f)
            )
            // 三环（由外到内画，主环在最上）
            fun ring(r: Float, n: Int, alpha: Float) {
                if (r <= 1f) return
                drawArc(
                    color = accent.copy(alpha = 0.14f * alpha),
                    startAngle = 180f + startA, sweepAngle = span, useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(cx - r, cy - r),
                    size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
                )
                val iconBase = 10.dp.toPx() * (FanPrev.icon / 100f)
                val rad = iconBase * (0.72f + 0.28f * (r / baseR))
                for (j in 0 until n) {
                    val deg = if (n <= 1) startA + span / 2f else startA + j * span / (n - 1)
                    val p = pos(r, deg)
                    drawCircle(color = accent.copy(alpha = 0.16f * alpha), radius = rad, center = p)
                    drawCircle(
                        color = accent.copy(alpha = 0.38f * alpha), radius = rad, center = p,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
                    )
                }
            }
            // 张角越小，每环能显示的图标越少（与真菜单同口径）
            ring(outerR, Cfg.fanRingCap(2, FanPrev.angle), 0.55f)
            ring(baseR, Cfg.fanRingCap(0, FanPrev.angle), 1.0f)
            ring(innerR, Cfg.fanRingCap(1, FanPrev.angle), 0.7f)
            drawCircle(accent, 3.5.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, cy))
        }
    }
}

/** 选择行：短选项直接行内分段，长选项弹 COUI 单选弹窗。 */
@Composable
private fun ChoiceRow(spec: RowSpec) {
    val colors = rememberPageColors()
    val choice = spec.choice ?: return
    val lockHint = spec.lockedHint?.invoke()
    val locked = lockHint != null
    // 跟随 revBubGestures 刷新（双击关闭会联动改写本行选项）
    var code by remember(choice, revBubGestures.intValue, locked, fanAdvRev.value) { mutableStateOf(choice.current()) }

    if (choice.inline) {
        CouiSegmentedRow(
            title = spec.title,
            summary = lockHint ?: spec.summary,
            labels = choice.labels,
            selectedIndex = choice.codes.indexOf(code).coerceAtLeast(0),
            onSelected = { index ->
                if (!locked) {
                    val next = choice.codes[index]
                    code = next
                    choice.write(next)
                }
            },
        )
        return
    }

    var open by remember { mutableStateOf(false) }
    Item(
        onClick = { if (!locked) open = true },
        summary = (lockHint ?: spec.summary)?.takeIf { it.isNotBlank() }?.let { text ->
            { ExpandableSummary(text, colors.summary) }
        },
    ) {
        // 当前值跟标题同一行（不再作为 trailing 垂直居中，说明文字会把行撑高）
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CouiText(
                spec.title,
                modifier = Modifier.weight(1f),
                kind = CouiTextKind.ItemTitle,
                color = colors.title,
            )
            Spacer(Modifier.width(8.dp))
            ValueWithPopup(choice.display(code), if (locked) colors.disabled else colors.accent)
        }
    }
    ChoiceDialog(
        show = open,
        title = spec.title,
        labels = choice.labels,
        codes = choice.codes,
        current = code,
        enabledOf = { choice.disabledHint(it) },
        onPick = { picked ->
            code = picked
            choice.write(picked)
            open = false
        },
        onDismiss = { open = false },
    )
}

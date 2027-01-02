package com.oupao.wiz

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.switch.CouiSwitchDefaults
import com.itos.coui.switch.Switch as CouiSwitchBase
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.launch

/**
 * 「游戏模式 → 应用黑名单」名单子页（page 20）。
 *
 * 语义：名单里的应用，模块所有功能都不生效（和游戏模式一样）。
 * 存储：[Cfg.K_GAME_BLACKLIST]，走 [Cfg.saveList]（`v1:` 前缀避免空串不落盘，空列表表示无黑名单）。
 */
@Composable
internal fun GameBlacklistPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val colors = rememberPageColors()
    val dark = CouiTheme.isDark
    val key = Cfg.K_GAME_BLACKLIST
    var blocked by remember { mutableStateOf(Cfg.gameBlacklist().toSet()) }
    var query by remember { mutableStateOf("") }
    val apps = remember { loadWhitelistApps(ctx) }

    fun persist(next: Set<String>) {
        blocked = next
        Cfg.saveList(key, next.toList())
    }

    fun toggle(pkg: String, on: Boolean) {
        persist(if (on) blocked + pkg else blocked - pkg)
    }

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
    val sections = remember(shown) {
        val map = LinkedHashMap<String, MutableList<AppEntry>>()
        shown.forEach { map.getOrPut(letterOf(it.label)) { mutableListOf() }.add(it) }
        map.map { it.key to it.value }
    }
    val letters = remember { ('A'..'Z').map { it.toString() } + "#" }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val indexView = remember { mutableStateOf<android.view.View?>(null) }
    androidx.compose.runtime.LaunchedEffect(query) { listState.scrollToItem(0) }
    // 前面固定 1 个卡片 item（黑名单说明 + 生效规则）
    fun jumpToLetter(letter: String) {
        val idx = sections.indexOfFirst { it.first == letter }
        if (idx < 0) return
        runCatching {
            val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            vib?.vibrate(android.os.VibrationEffect.createOneShot(14L, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        }
        scope.launch { listState.scrollToItem(1 + idx) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.background,
        topBar = {
            WhitelistTopBar(
                title = "游戏模式黑名单",
                onBack = onBack,
                query = query,
                onQueryChange = { query = it },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            CouiText(
                if (blocked.isEmpty()) "未添加黑名单应用 · 所有应用模块功能正常"
                else "已拉黑 ${blocked.size} 个应用 · 这些应用内模块所有功能不生效",
                Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp),
                kind = CouiTextKind.ItemSummary,
                color = colors.summary,
            )
            Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                ) {
                    item(key = "clear") {
                        CouiCard {
                            Item(
                                summary = {
                                    CouiText(
                                        if (blocked.isEmpty()) "当前没有黑名单应用" else "一键移除全部 ${blocked.size} 个黑名单应用",
                                        kind = CouiTextKind.ItemSummary,
                                        color = colors.summary,
                                    )
                                },
                                trailing = {
                                    CouiText(
                                        "清空",
                                        kind = CouiTextKind.ItemValue,
                                        color = if (blocked.isEmpty()) colors.disabled else colors.accent,
                                    )
                                },
                                onClick = { if (blocked.isNotEmpty()) persist(emptySet()) },
                            ) {
                                CouiText("黑名单说明", kind = CouiTextKind.ItemTitle, color = colors.title)
                            }
                            Item(
                                summary = {
                                    CouiText(
                                        "开启右侧开关即加入黑名单：该应用内模块所有功能都不生效（和游戏模式一样）",
                                        kind = CouiTextKind.ItemSummary,
                                        color = colors.summary,
                                    )
                                },
                            ) {
                                CouiText("生效规则", kind = CouiTextKind.ItemTitle, color = colors.title)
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
                                    val on = app.pkg in blocked
                                    Item(
                                        modifier = Modifier.fillMaxWidth(),
                                        summary = { CouiText(app.pkg, kind = CouiTextKind.ItemSummary, color = colors.summary, maxLines = 1) },
                                        trailing = {
                                            CouiSwitchBase(
                                                checked = on,
                                                onCheckedChange = { v -> toggle(app.pkg, v) },
                                                dark = dark,
                                                colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
                                            )
                                        },
                                    ) {
                                        CouiText(
                                            app.label + if (on) "（已拉黑）" else "",
                                            kind = CouiTextKind.ItemTitle,
                                            color = if (on) colors.accent else colors.title,
                                            maxLines = 1,
                                        )
                                    }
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
                Box(
                    Modifier.align(Alignment.CenterEnd).width(16.dp).fillMaxHeight(0.9f)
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
                            }
                    )
                }
            }
        }
    }
}

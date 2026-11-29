package com.oupao.wiz

import android.widget.Toast
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.Divider
import com.itos.coui.switch.CouiSwitchDefaults
import com.itos.coui.switch.Switch as CouiSwitchBase
import com.itos.coui.theme.CouiTheme

/**
 * 4.0-4311：聚合支付设置页
 *
 * 左列 = 微信 + 各微信分身；右列 = 支付宝 + 各支付宝分身。
 * 每个"账号"一张紧凑卡片（一行一项、标题单行、开关在右），
 * 分身数量由 [Pay.groups] 动态生成（系统里装了几个就有几张卡）。
 */
@Composable
internal fun PayTwoColumnCards() {
    var rev by remember { mutableIntStateOf(0) }
    val groups = remember(rev) { Pay.groups() }
    val left = groups.filter { (it[2] as Int) == 0 }
    val right = groups.filter { (it[2] as Int) == 1 }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            PayColumn("微信", left) { rev++ }
        }
        Column(Modifier.weight(1f)) {
            PayColumn("支付宝", right) { rev++ }
        }
    }
}

@Composable
private fun PayColumn(header: String, groups: List<Array<Any>>, onChanged: () -> Unit) {
    val dark = CouiTheme.isDark
    BasicText(
        header,
        style = TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (dark) Color(0xFFE8E8E8) else Color(0xFF333333)
        ),
        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp)
    )
    groups.forEach { g ->
        PayGroupCard(g, dark, onChanged)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PayGroupCard(g: Array<Any>, dark: Boolean, onChanged: () -> Unit) {
    val title = g[0] as String
    @Suppress("UNCHECKED_CAST")
    val aliases = g[1] as Array<String>
    val ctx = LocalContext.current
    CouiCard {
        Column(Modifier.fillMaxWidth()) {
            if (title.isNotEmpty()) {
                BasicText(
                    title,
                    style = TextStyle(
                        fontSize = 11.sp,
                        color = if (dark) Color(0xFF9A9A9A) else Color(0xFF8A8A8E)
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 14.dp, top = 10.dp, end = 14.dp)
                )
            }
            aliases.forEachIndexed { i, alias ->
                PaySwitchRow(
                    title = Pay.shortLabel(alias),
                    checked = Pay.isEnabled(alias),
                    dark = dark,
                    onToggle = { on ->
                        if (on && Pay.enabledCount() >= Pay.limit()) {
                            Toast.makeText(
                                ctx,
                                "二级页最多 " + Pay.limit() + " 项",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Pay.setEnabled(alias, on)
                        }
                        onChanged()
                    }
                )
                if (i < aliases.lastIndex) {
                    Divider(startIndent = 14.dp, endIndent = 0.dp)
                }
            }
        }
    }
}

@Composable
private fun PaySwitchRow(
    title: String,
    checked: Boolean,
    dark: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                interactionSource = source,
                indication = null,
                role = androidx.compose.ui.semantics.Role.Switch,
                onValueChange = onToggle
            )
            .padding(start = 14.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicText(
            title,
            style = TextStyle(
                fontSize = 14.sp,
                color = if (dark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        CouiSwitchBase(
            checked = checked,
            onCheckedChange = { v -> onToggle(v) },
            interactionSource = source,
            onDragCheckedChange = onToggle,
            enabled = true,
            dark = dark,
            colors = CouiSwitchDefaults.colors(CouiTheme.colorScheme.accent, dark),
        )
    }
}

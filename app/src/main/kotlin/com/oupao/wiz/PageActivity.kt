package com.oupao.wiz

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.itos.coui.theme.CouiTheme

/**
 * 名称：PageActivity —— 单个设置子页的宿主 Activity（为了拿到系统的跟手返回转场）
 *
 * 进程/调用方：模块App（MainActivity / CouiShell 打开子页时启动）
 * 关键点：页号从 Intent 的 EXTRA_PAGE 取，不是合法子页直接 finish；
 *         故意**不注册任何返回回调** —— 没有回调时系统走默认 finish，才有跟手动画；
 *         窗口按 edge-to-edge + 状态栏透明处理，与 MainActivity 保持一致，避免进出页闪一下。
 */
class PageActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PAGE = "oupao_subpage"

        /** 当前最上层的子页：气泡位置编辑器等浮层要挂到它上面才看得见 */
        @JvmField var top: PageActivity? = null
    }

    override fun onResume() {
        super.onResume()
        top = this
    }

    override fun onPause() {
        if (top === this) top = null
        super.onPause()
    }

    override fun onDestroy() {
        if (top === this) top = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = intent?.getIntExtra(EXTRA_PAGE, -1) ?: -1
        if (!CouiShell.isSubPage(page)) {
            finish()
            return
        }
        setupWindow()
        setContent { PageRoot(page) }
        // 编辑器里切过方向导致本页重建：等布局量好再自动把编辑器打开
        if (com.oupao.wiz.MainActivity.posEditWanted) {
            window.decorView.postDelayed(
                { runCatching { com.oupao.wiz.MainActivity.openPosEditor() } },
                200L
            )
        }
    }

    /** 与 MainActivity 一致的 edge-to-edge / 状态栏处理，避免进出页时状态栏闪一下。 */
    private fun setupWindow() {
        runCatching {
            val w = window
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
            } else {
                w.decorView.systemUiVisibility =
                    9472 or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
            w.statusBarColor = 0
            w.decorView.systemUiVisibility = if (Dark.isNight()) 1280 else 9472
            w.decorView.setBackgroundColor(Ui.pageBg())
            if (Build.VERSION.SDK_INT >= 28) {
                val lp = w.attributes
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                w.attributes = lp
            }
        }
    }

    @Composable
    private fun PageRoot(page: Int) {
        val dark = rememberSystemDark()
        CouiShellTheme(dark) {
            Box(Modifier.fillMaxSize().background(CouiTheme.colorScheme.background)) {
                val back: () -> Unit = { finish() }
                when {
                    MIGRATED_PAGES.containsKey(page) ->
                        SettingsPageScreen(MIGRATED_PAGES.getValue(page), onBack = back)

                    page == 3 -> MusicPickerPage(onBack = back)
                    page == 6 -> AppWhitelistPage(onBack = back)
                    page == 17 -> BubColorPage(onBack = back)
                    page == 18 -> LightBlacklistPage(onBack = back)
                    page == 19 -> FanAdvPage(onBack = back)
                    page == 20 -> GameBlacklistPage(onBack = back)
                    else -> Unit
                }
            }
        }
    }
}

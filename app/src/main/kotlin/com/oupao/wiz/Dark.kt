package com.oupao.wiz

import android.content.res.Configuration
import android.provider.Settings

/**
 * 名称：暗色判断与配色的统一入口
 *
 * 进程/调用方：模块 App 与 system_server（设置页、自绘面板共用）
 * 关键点：是否暗色优先看 Cfg.sysContext() 的 Configuration（随全局配置刷新），
 *   再回退 Resources.getSystem()；ColorOS 三档暗色以 ui_night_mode 当前生效值为准。
 *
 * 之前散在四处、判断源还各不相同（`Resources.getSystem()` 在 system_server 里不随夜间刷新，
 * 是「切了暗色不生效」的根因）。这里统一：
 *  - 是否暗色：优先 `Cfg.sysContext()` 的 Configuration（会随全局配置更新），再回退 getSystem；
 *  - 样式档位：ColorOS 的 `Settings.System.DarkMode_style_key`（0/1/2，对应不同强度的暗色），
 *    卡片/菜单底色按档位微调，别一律纯黑。
 */
object Dark {

    private fun ctx(): android.content.Context? = Ui.appCtx ?: Cfg.sysContext()

    /** 夜间三档/样式档位的短缓存：onDraw 每帧都会问，读 Settings 是 IPC。
     *  500ms 足够跟手（切主题本来就有系统动画），但省掉每帧一次 binder。 */
    @Volatile private var modeAt = 0L
    @Volatile private var modeVal = -1
    @Volatile private var styleAt = 0L
    @Volatile private var styleVal = 0

    /**
     * ColorOS 系统暗色三档：`Settings.Secure.ui_night_mode`
     * 0 = 自动（定时/日出日落），1 = 关闭，2 = 开启；读不到返回 -1。
     *
     * 这是用户说的「系统设置的 3 档暗色模式同步条件」：模块界面不再自己判断，
     * 三档的最终亮暗都以系统当前生效值为准（自动档跟着系统定时切换）。
     */
    @JvmStatic
    fun mode(): Int {
        val now = android.os.SystemClock.elapsedRealtime()
        if ((now - modeAt) < 500L) {
            return modeVal
        }
        val v = runCatching {
            val c = ctx()
            if (c == null) -1 else Settings.Secure.getInt(c.contentResolver, "ui_night_mode", -1)
        }.getOrDefault(-1)
        modeVal = v
        modeAt = now
        return v
    }

    /** 系统当前是否暗色（三档优先：关闭=浅色、开启=深色、自动=跟 Configuration） */
    @JvmStatic
    fun isNight(): Boolean {
        when (mode()) {
            1 -> return false
            2 -> return true
        }
        return runCatching {
            val ui = ctx()?.resources?.configuration?.uiMode
                ?: android.content.res.Resources.getSystem().configuration.uiMode
            (ui and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }.getOrDefault(false)
    }

    /** ColorOS 暗色样式档位（0/1/2）；读不到就按 0 处理 */
    @JvmStatic
    fun style(): Int {
        val now = android.os.SystemClock.elapsedRealtime()
        if ((now - styleAt) < 1000L) {
            return styleVal
        }
        val v = runCatching {
            val c = ctx()
            if (c == null) 0 else Settings.System.getInt(c.contentResolver, "DarkMode_style_key", 0)
        }.getOrDefault(0)
        styleVal = v
        styleAt = now
        return v
    }

    /** 暗色卡片底：档位越高底越浅一点，避免和纯黑背景糊在一起 */
    @JvmStatic
    fun cardColor(): Int = when (style()) {
        0 -> 0xFF1F1F1F.toInt()
        1 -> 0xFF262628.toInt()
        else -> 0xFF2E2E30.toInt()
    }

    /** 扇形菜单的暗色底（径向渐变中心色，带 alpha） */
    @JvmStatic
    fun menuColor(): Int {
        val base = cardColor()
        return (0xC0 shl 24) or (base and 0x00FFFFFF)
    }

    /**
     * 暗色图标：`AdaptiveIconDrawable` 只保留前景层，底下垫暗色圆；
     * 其它 Drawable（位图、矢量）原样返回。
     *
     * 4246：从 FlyFan 挪到这里 —— 分身图标是位图（`cloneIconCircle` 合成好的），
     * 以前只给自适应图标做暗色处理，分身就一直是亮色底。
     */
    @JvmStatic
    fun icon(d: android.graphics.drawable.Drawable?): android.graphics.drawable.Drawable? {
        if (d == null) {
            return null
        }
        return try {
            if (d !is android.graphics.drawable.AdaptiveIconDrawable) {
                d
            } else {
                val fg = try {
                    d.javaClass.getMethod("getForeground").invoke(d) as? android.graphics.drawable.Drawable
                } catch (t: Throwable) {
                    null
                }
                if (fg == null) d else NightIcon(fg)
            }
        } catch (t: Throwable) {
            d
        }
    }

    /** 深色圆底 + 只画前景层（原 FlyFan.DarkIcon） */
    class NightIcon(private val fg: android.graphics.drawable.Drawable) : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val rf = android.graphics.RectF()

        init {
            p.color = cardColor()
        }

        override fun draw(c: android.graphics.Canvas) {
            val b = bounds
            rf.set(b)
            val r = Math.min(b.width(), b.height()) * 0.5f
            c.drawRoundRect(rf, r, r, p)
            fg.bounds = b
            fg.draw(c)
        }

        override fun setAlpha(a: Int) {
            fg.alpha = a
        }

        override fun setColorFilter(cf: android.graphics.ColorFilter?) {
            fg.colorFilter = cf
        }

        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }
}

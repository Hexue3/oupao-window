package com.oupao.wiz

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Executors

/**
 * 小窗底部联系人头像的数据层（system_server）。
 *
 * 只收 QQ / 微信 / TIM 的通知，按「包名 + 会话」记最近的联系人：
 * 名字取 android.title，头像取 largeIcon → MessagingStyle sender icon。
 */
object NotifContacts {
    @JvmField
    val PKGS = arrayOf("com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim")

    // 4786：不限数量（删掉 MAX_PER_PKG=5 的 trimLocked 裁剪；只按 TTL 7 天清理）
    const val TTL_MS = 7L * 24L * 60L * 60L * 1000L
    const val AVATAR_DP = 52
    const val DIR = "/data/system/oupao_ocr_contacts"
    const val LIST = DIR + "/list.tsv"

    class Rec(
        @JvmField val user: Int,
        @JvmField val pkg: String,
        @JvmField val chat: String,
        @JvmField var name: String,
        @JvmField var pi: PendingIntent?,
        @JvmField var at: Long,
        @JvmField var avatar: Bitmap?,
        @JvmField var placeholder: Boolean,
        /** contentIntent 的 URI 形式；重启后 PendingIntent 失效，用它恢复会话入口 */
        @JvmField var intentUri: String?
    ) {
        // 构造器 Rec(int, String, String, String, PendingIntent, long)
        constructor(user: Int, pkg: String, chat: String, name: String, pi: PendingIntent?, at: Long) :
                this(user, pkg, chat, name, pi, at, null, false, null)
    }

    private val RECS = LinkedHashMap<String, Rec>()
    private val UI = Handler(Looper.getMainLooper())
    private val EX = Executors.newSingleThreadExecutor { r ->
        val t = Thread(r, "OupaoContacts")
        t.isDaemon = true
        t
    }
    @JvmField var listener: Runnable? = null
    @JvmField var loaded = false
    @JvmField var seeded = false

    private val SAVE = Runnable { EX.execute { saveNow() } }

    @JvmStatic
    fun setListener(r: Runnable?) {
        listener = r
    }

    /** 读上次开机落盘的最近联系人；ContactBar.install 里调用一次 */
    @JvmStatic
    fun load() {
        synchronized(RECS) {
            if (loaded) return
            loaded = true
            val dir = File(DIR)
            val iso = File(DIR, ".iso2")
            if (dir.exists() && !iso.exists()) {
                val fs = dir.listFiles()
                if (fs != null) {
                    for (f in fs) {
                        if (f.name.endsWith(".png") || f.name == "list.tsv") f.delete()
                    }
                }
                try {
                    iso.createNewFile()
                } catch (ignore: Throwable) {
                }
            }
            val f = File(LIST)
            if (!f.exists()) return
            val now = System.currentTimeMillis()
            try {
                BufferedReader(InputStreamReader(FileInputStream(f), "UTF-8")).use { r ->
                    var line: String?
                    while (r.readLine().also { line = it } != null) {
                        val p = line!!.split("\t")
                        if (p.size < 5) continue
                        val user: Int
                        val at: Long
                        try {
                            user = Integer.parseInt(p[0])
                            at = java.lang.Long.parseLong(p[4])
                        } catch (ignore: Throwable) {
                            continue
                        }
                        if (now - at > TTL_MS) continue
                        var chat = p[2]
                        var iu = if (p.size >= 6 && p[5].isNotEmpty()) p[5] else null
                        if (iu != null) {
                            try {
                                val di = Intent.parseUri(iu, Intent.URI_INTENT_SCHEME)
                                if (isLauncherOnlyIntent(di)) continue
                                if (isMiniProgramPush(di)) continue
                                // 4786：旧记录里的 QQ ACTION_MSG_PUSH 群通知不能 startActivity，
                                //   用 uin/uintype 还原成 "uin:key_chat_type" 并换成标准聊天页 URI。
                                val pc = chatFromPush(p[1], di)
                                if (pc != null) {
                                    chat = pc
                                    iu = defaultIntentUri(p[1], chat)
                                }
                            } catch (ignore: Throwable) {
                            }
                        }
                        if (isNonChatUri(chat)) continue
                        val rec = Rec(user, p[1], chat, p[3], null, at)
                        rec.intentUri = iu ?: defaultIntentUri(p[1], chat)
                        rec.avatar = loadAvatarFile(user, p[1], p[2]) ?: loadAvatarFile(user, p[1], chat)
                        rec.placeholder = rec.avatar == null
                        RECS[keyOf(user, p[1], chat)] = rec
                    }
                }
            } catch (t: Throwable) {
                SLog.e("OupaoContacts: 读取最近联系人失败", t)
            }
            dedupeByNameLocked()
        }
    }

    /** 3980：按 (user, pkg, 归一化标题) 只留最新一条 */
    private fun dedupeByNameLocked() {
        val best = java.util.HashMap<String, Rec>()
        for (r in java.util.ArrayList(RECS.values)) {
            val n = normName(r.name) ?: continue
            val k = r.user.toString() + "|" + r.pkg + "|" + n
            val cur = best[k]
            if (cur == null || r.at > cur.at) best[k] = r
        }
        val it = RECS.entries.iterator()
        while (it.hasNext()) {
            val r = it.next().value
            val n = normName(r.name) ?: continue
            val k = r.user.toString() + "|" + r.pkg + "|" + n
            if (best[k] !== r) it.remove()
        }
    }

    /** Hook 入口：按用户 + 包名 + 会话收集 */
    @JvmStatic
    fun onNotify(pkg: String?, n: Notification?, user: Int) {
        if (pkg == null || n == null || !wanted(pkg)) return
        try {
            var name = charSeq(n.extras, "android.title")
            if (name == null || name.isEmpty()) return
            val pi = n.contentIntent ?: return
            val `in` = intentOf(pi)
            if (isLauncherOnlyIntent(`in`)) {
                SLog.r("OupaoContacts", "跳过无会话信息的通知 " + name, 2000L)
                return
            }
            if (isMiniProgramPush(`in`)) {
                SLog.r("OupaoContacts", "跳过小程序推送 " + name, 2000L)
                return
            }
            var chat = chatOf(pkg, `in`, name)
            if (chat != null && isNonChatUri(chat)) {
                SLog.r("OupaoContacts", "跳过小程序/网页通知 " + name, 2000L)
                return
            }
            // 4786：QQ ACTION_MSG_PUSH 的原始 URI 不是 Activity Intent（startActivity →
            //   ActivityNotFoundException），改用 uin/uintype 生成的标准聊天页 URI。
            var iu = if (`in`?.action == "com.tencent.mobileqq.ACTION_MSG_PUSH") null else uriOf(`in`)
            if (iu == null) iu = defaultIntentUri(pkg, chat)
            var key = keyOf(user, pkg, chat)
            val now = System.currentTimeMillis()
            val r: Rec
            val needAvatar: Boolean
            synchronized(RECS) {
                cleanupLocked(now)
                if (!RECS.containsKey(key)) {
                    val norm = normName(nice(name))
                    if (norm != null) {
                        for (en in RECS.entries) {
                            val o = en.value
                            if (o.user == user && pkg == o.pkg && norm == normName(o.name)) {
                                key = en.key
                                break
                            }
                        }
                    }
                }
                var cur = RECS.remove(key)
                if (cur == null) {
                    cur = Rec(user, pkg, chat!!, nice(name), pi, now)
                    needAvatar = true
                } else {
                    cur.name = nice(name)
                    cur.pi = pi
                    cur.at = now
                    needAvatar = cur.avatar == null || cur.placeholder
                }
                cur.intentUri = iu
                RECS[key] = cur
                r = cur
            }
            postSave()
            if (!needAvatar) {
                postRefresh()
                return
            }
            val icons = iconsOf(pkg, n)
            val fname = name
            SLog.i("OupaoContacts: new u=" + user + " " + pkg + " " + fname +
                    " icons=" + icons.size)
            val size = dp(AVATAR_DP)
            val fkey = key
            EX.execute {
                // 大图标可能是空的/全透明：继续试发送者头像，直到拿到有效像素。
                var real: Bitmap? = null
                for (ic in icons) {
                    val b = loadRealAvatar(ic, size, user)
                    if (b != null && Sug.opaque(b) >= 4) { real = b; break }
                }
                val bmp = real ?: placeholder(size)
                if (real == null && icons.isNotEmpty()) {
                    SLog.r("OupaoContacts", "头像解析失败 " + fname, 2000L)
                }
                synchronized(RECS) {
                    val cur = RECS[fkey] ?: return@execute
                    if (real == null && cur.avatar != null && !cur.placeholder) return@execute
                    cur.avatar = bmp
                    cur.placeholder = real == null
                }
                postSave()
                postRefresh()
            }
        } catch (t: Throwable) {
            SLog.r("OupaoContacts", "onNotify fail " + t.javaClass.simpleName, 2000L)
        }
    }

    /** 首次收到通知时，把 NMS 里已经存在的通知也灌进来 */
    @JvmStatic
    fun seedActive(nms: Any?) {
        if (seeded || nms == null) return
        seeded = true
        seedUser(nms, 0)
    }

    /** 开机时把所有用户（含微信/QQ 分身）当前还活着的通知灌进来 */
    @JvmStatic
    fun seedAllUsers() {
        val nms = nmsService() ?: return
        val users = LinkedHashSet<Int>()
        users.add(0)
        try {
            val um = Cfg.sysContext()?.getSystemService(Context.USER_SERVICE)
            val list = if (um == null) null else Rt.callNoArgQ(um, "getUserList")
            if (list is Iterable<*>) {
                for (ui in list) {
                    val id = if (ui == null) null else Rt.get(ui, "id")
                    if (id is Number) users.add(id.toInt())
                }
            }
        } catch (ignore: Throwable) {
        }
        for (u in users) seedUser(nms, u)
        seeded = true
    }

    private fun nmsService(): Any? {
        try {
            val sm = Class.forName("android.os.ServiceManager")
            return sm.getMethod("getService", String::class.java).invoke(null, "notification")
        } catch (t: Throwable) {
            SLog.r("OupaoContacts", "nms " + t.javaClass.simpleName, 5000L)
            return null
        }
    }

    private fun seedUser(nms: Any, userId: Int) {
        for (pkg in PKGS) {
            try {
                val slice = Rt.callLoose(nms, "getAppActiveNotifications", arrayOf<Any?>(pkg, userId))
                val list = if (slice == null) null else Rt.callNoArgQ(slice, "getList")
                if (list !is Iterable<*>) continue
                var n = 0
                for (sbn in list) {
                    val notif = Rt.callNoArgQ(sbn, "getNotification")
                    if (notif is Notification) {
                        onNotify(pkg, notif, userId)
                        n++
                    }
                }
                if (n > 0) SLog.i("OupaoContacts: seedActive " + pkg + " u=" + userId + " n=" + n)
            } catch (t: Throwable) {
                SLog.r("OupaoContacts", "seed " + pkg + " u=" + userId + " " + t.javaClass.simpleName, 5000L)
            }
        }
    }

    /** 最新在前，最多 max 条 */
    @JvmStatic
    fun recent(pkg: String, user: Int, max: Int): List<Rec> {
        val out = ArrayList<Rec>()
        synchronized(RECS) {
            cleanupLocked(System.currentTimeMillis())
            for (r in RECS.values) {
                if (r.user == user && r.pkg == pkg) out.add(r)
            }
        }
        out.sortWith(compareByDescending { it.at })
        val n = Math.min(max, out.size)
        return ArrayList(out.subList(0, n))
    }

    /** 会话集合签名 */
    @JvmStatic
    fun signature(pkg: String, user: Int, max: Int): String {
        val sb = StringBuilder()
        for (r in recent(pkg, user, max)) {
            val a = r.avatar
            sb.append(r.user).append('\u0001').append(r.chat).append('\u0001').append(r.name)
                .append('\u0001').append(if (a == null) 0 else System.identityHashCode(a))
                .append('\u0001').append(if (r.placeholder) 1 else 0)
                .append('\n')
        }
        return sb.toString()
    }

    private fun wanted(pkg: String): Boolean {
        for (p in PKGS) if (p == pkg) return true
        return false
    }

    private fun cleanupLocked(now: Long) {
        val it = RECS.entries.iterator()
        while (it.hasNext()) {
            val r = it.next().value
            if (now - r.at > TTL_MS) it.remove()
        }
    }

    private fun keyOf(user: Int, pkg: String, chat: String?): String =
        user.toString() + "|" + pkg + "|" + chat

    private fun postRefresh() {
        listener?.let { UI.post(it) }
    }

    private fun postSave() {
        UI.removeCallbacks(SAVE)
        UI.postDelayed(SAVE, 800L)
    }

    private fun charSeq(b: Bundle?, key: String): String? {
        if (b == null) return null
        val cs = b.getCharSequence(key) ?: return null
        return cs.toString()
    }

    private fun nice(name: String?): String =
        name?.replace('\t', ' ')?.replace('\n', ' ')?.replace('\r', ' ') ?: ""

    private fun intentOf(pi: PendingIntent): Intent? {
        val tok = Binder.clearCallingIdentity()
        try {
            return FrameworkExt.pendingIntentGetIntent(pi)
        } catch (ignore: Throwable) {
            return null
        } finally {
            Binder.restoreCallingIdentity(tok)
        }
    }

    private fun uriOf(`in`: Intent?): String? {
        try {
            return if (`in` == null) null else `in`.toUri(Intent.URI_INTENT_SCHEME)
        } catch (ignore: Throwable) {
            return null
        }
    }

    /** 旧记录没有 contentIntent URI 时，按通知的真实入口补一条 */
    private fun defaultIntentUri(pkg: String, chat: String?): String? {
        try {
            val `in`: Intent
            if ("com.tencent.mm" == pkg) {
                `in` = Intent()
                    .setClassName(pkg, "com.tencent.mm.ui.chatting.variants.ChattingMainUI")
                    .putExtra("Chat_User", chat)
                    .putExtra("Main_User", chat)
                    .putExtra("talkerCount", 1)
                    .addFlags(0x04000000)
            } else if ("com.tencent.tim" == pkg) {
                `in` = Intent()
                    .setClassName(pkg, "com.tencent.tim.ui.chatting.variants.ChattingMainUI")
                    .putExtra("Chat_User", chat)
                    .putExtra("Main_User", chat)
                    .putExtra("talkerCount", 1)
                    .addFlags(0x04000000)
            } else if ("com.tencent.mobileqq" == pkg) {
                var u = chat
                val cut = chat!!.lastIndexOf(':')
                if (cut > 0) u = chat.substring(0, cut)
                val uin = try { java.lang.Long.parseLong(u) } catch (ignore: Throwable) { 0L }
                var type = 0
                if (cut > 0) {
                    try { type = Integer.parseInt(chat.substring(cut + 1)) } catch (ignore: Throwable) {
                    }
                }
                `in` = Intent("com.tencent.mobileqq.action.MAINACTIVITY")
                    .setClassName(pkg, "com.tencent.mobileqq.activity.SplashActivity")
                    .putExtra("key_peerId", u)
                    .putExtra("key_peerUin", uin)
                    .putExtra("key_chat_type", type)
                    .putExtra("key_notification_click_action", true)
                    .putExtra("open_chatfragment", true)
                    .putExtra("entrance", 6)
                    .addFlags(0x04000000)
            } else {
                return null
            }
            return `in`.toUri(Intent.URI_INTENT_SCHEME)
        } catch (ignore: Throwable) {
            return null
        }
    }

    /**
     * 4786：QQ 的 ACTION_MSG_PUSH（NTTroopNotificationProcessor 群通知）没有 key_peerUin，
     * contentIntent 也不是 Activity Intent（startActivity → ActivityNotFoundException）。
     * 用 S.uin + i.uintype 还原成 "uin:key_chat_type"：uintype 0=好友→1、1=群→2。
     */
    private fun chatFromPush(pkg: String, `in`: Intent?): String? {
        if (pkg != "com.tencent.mobileqq" || `in` == null) return null
        if (`in`.action != "com.tencent.mobileqq.ACTION_MSG_PUSH") return null
        val ex = `in`.extras ?: return null
        val uin = (ex.get("uin") ?: ex.get("key_peerUin"))?.toString()
        if (uin.isNullOrEmpty() || uin == "0") return null
        val type = when (val ut = ex.get("uintype")) {
            is Number -> (ut.toInt() + 1).toString()
            null -> ex.get("key_chat_type")?.toString() ?: "0"
            else -> ut.toString()
        }
        return uin + ":" + type
    }

    private fun chatOf(pkg: String, `in`: Intent?, name: String): String {
        try {
            if ("com.tencent.mm" == pkg) {
                val u = if (`in` == null) null else `in`.getStringExtra("Chat_User")
                if (u != null && u.isNotEmpty()) return u
            } else {
                chatFromPush(pkg, `in`)?.let { return it }
                val ex = if (`in` == null) null else `in`.extras
                if (ex != null) {
                    val uin = ex.get("key_peerUin")
                    val type = ex.get("key_chat_type")
                    if (uin != null && uin.toString().isNotEmpty()) {
                        return uin.toString() + ":" + (type?.toString() ?: "0")
                    }
                }
            }
            if (`in` != null && `in`.data != null) {
                val s = `in`.data.toString()
                if (s.isNotEmpty()) return s
            }
        } catch (ignore: Throwable) {
        }
        return name
    }

    /** 3983：chat 是跳转链接 → 这是小程序/网页推送，不是会话 */
    private fun isNonChatUri(chat: String?): Boolean {
        if (chat == null) return false
        val c = chat.trim()
        return c.startsWith("mqqapi://") || c.startsWith("mqqopenapp://") ||
                c.startsWith("weixin://") || c.startsWith("http://") || c.startsWith("https://")
    }

    /** 3979：去掉 "[特别关心]" 之类前缀、"(7条新消息)" 之类尾巴 */
    private fun normName(s: String?): String? {
        if (s == null) return null
        var t = s.trim()
        var guard = 0
        while (guard < 4 && t.startsWith("[")) {
            val e = t.indexOf(']')
            if (e <= 0) break
            t = t.substring(e + 1).trim()
            guard++
        }
        val p1 = t.indexOf('(')
        if (p1 > 0) t = t.substring(0, p1).trim()
        val p2 = t.indexOf('（')
        if (p2 > 0) t = t.substring(0, p2).trim()
        return if (t.isEmpty()) null else t
    }

    /** 4019：QQ 小程序/服务号推送 */
    private fun isMiniProgramPush(`in`: Intent?): Boolean {
        if (`in` == null) return false
        try {
            val act = `in`.action
            if (act == null || !act.contains("third.push")) return false
            val ex = `in`.extras ?: return true
            val ap = ex.get("action_param")
            if (ap != null && ap.toString().contains("fromuin")) return false
            return true
        } catch (t: Throwable) {
            return false
        }
    }

    /** 3979：contentIntent 只有"启动主界面" → 不含会话信息 */
    private fun isLauncherOnlyIntent(`in`: Intent?): Boolean {
        if (`in` == null) return false
        try {
            if (Intent.ACTION_MAIN != `in`.action) return false
            val cats = `in`.categories ?: return false
            if (!cats.contains(Intent.CATEGORY_LAUNCHER)) return false
            val ex = `in`.extras
            return ex == null || ex.size() == 0
        } catch (t: Throwable) {
            return false
        }
    }

    /** 头像候选：大图标可能透明/空，后面继续尝试发送者头像。 */
    private fun iconsOf(pkg: String, n: Notification): List<Icon> {
        val out = ArrayList<Icon>()
        fun add(i: Icon?) {
            if (i != null && !out.contains(i)) out.add(i)
        }
        try {
            add(n.getLargeIcon())
            val ex = n.extras
            val raw = if (ex == null) null else ex.get("android.largeIcon")
            if (raw is Icon) add(raw)
            if (raw is Bitmap) add(Icon.createWithBitmap(raw))
            val legacy = Rt.get(n, "largeIcon")
            if (legacy is Bitmap) add(Icon.createWithBitmap(legacy))
            val arr = if (ex == null) null else ex.getParcelableArray("android.messages")
            if (arr != null && arr.isNotEmpty()) {
                val msgs = Notification.MessagingStyle.Message.getMessagesFromBundleArray(arr)
                val last = if (msgs.isNullOrEmpty()) null else msgs[msgs.size - 1]
                add(last?.senderPerson?.icon)
            }
            if ("com.tencent.mm" == pkg) {
                SLog.r("OupaoContacts", "mm icons=" + out.size +
                        " msgs=" + (arr?.size ?: -1) +
                        " raw=" + (raw?.javaClass?.simpleName ?: "null") +
                        " field=" + (legacy?.javaClass?.simpleName ?: "null") +
                        " keys=" + (ex?.keySet() ?: "null"), 1000L)
            }
        } catch (t: Throwable) {
            if ("com.tencent.mm" == pkg) {
                SLog.r("OupaoContacts", "iconOf mm " + t.javaClass.simpleName, 1000L)
            }
        }
        return out
    }

    private fun loadRealAvatar(icon: Icon, size: Int, user: Int): Bitmap? {
        try {
            val sys = Cfg.sysContext() ?: return null
            val type = icon.type
            if (type == Icon.TYPE_BITMAP || type == Icon.TYPE_ADAPTIVE_BITMAP) {
                val b0 = Rt.callNoArgQ(icon, "getBitmap")
                val src = if (b0 is Bitmap) b0 else null
                if (src != null) {
                    val sq = Bitmap.createScaledBitmap(src, size, size, true)
                    return circle(sq, size)
                }
            }
            if (type == Icon.TYPE_URI) {
                // 分身应用的头像 URI 属于分身用户，必须用对应用户的 resolver 打开。
                val resolver = if (user > 0) runCatching {
                    val m = sys.javaClass.getMethod(
                        "createContextAsUser", android.os.UserHandle::class.java,
                        Int::class.javaPrimitiveType
                    )
                    val uc = m.invoke(
                        sys, android.os.UserHandle.getUserHandleForUid(user * 100000), 0
                    ) as android.content.Context
                    uc.contentResolver
                }.getOrDefault(sys.contentResolver) else sys.contentResolver
                val stream = runCatching { resolver.openInputStream(icon.uri) }.getOrNull()
                if (stream != null) {
                    stream.use { input ->
                        val src = BitmapFactory.decodeStream(input)
                        if (src != null) {
                            val sq = Bitmap.createScaledBitmap(src, size, size, true)
                            return circle(sq, size)
                        }
                    }
                }
            }
            if (type == Icon.TYPE_RESOURCE) {
                try {
                    val pc = sys.createPackageContext(
                        icon.resPackage,
                        Context.CONTEXT_IGNORE_SECURITY or Context.CONTEXT_INCLUDE_CODE
                    )
                    val d = pc.getDrawable(icon.resId)
                    if (d != null) {
                        val b = Sug.circleFitIcon(d, size)
                        if (b != null) return b
                    }
                } catch (ignore: Throwable) {
                }
            }
            val d = icon.loadDrawable(sys) ?: return null
            val b = Sug.circleFitIcon(d, size)
            if (b != null) return b
            val src = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(src)
            d.setBounds(0, 0, size, size)
            d.draw(c)
            return circle(src, size)
        } catch (ignore: Throwable) {
            return null
        }
    }

    private fun circle(src: Bitmap, size: Int): Bitmap? {
        try {
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val sh = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = Matrix()
            val k = size / Math.max(1, Math.max(src.width, src.height)).toFloat()
            m.setScale(k, k)
            sh.setLocalMatrix(m)
            p.shader = sh
            c.drawCircle(size / 2f, size / 2f, size / 2f, p)
            return out
        } catch (ignore: Throwable) {
            return null
        }
    }

    /** 没有头像时的中性人形 */
    private fun placeholder(size: Int): Bitmap? {
        try {
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = -0x272728.toInt()
            c.drawCircle(size / 2f, size / 2f, size / 2f, p)
            p.color = -0x1.toInt()
            c.drawCircle(size / 2f, size * 0.38f, size * 0.17f, p)
            c.drawCircle(size / 2f, size * 0.78f, size * 0.30f, p)
            return b
        } catch (ignore: Throwable) {
            return null
        }
    }

    private fun avatarFile(user: Int, pkg: String, chat: String): File =
        File(DIR, Integer.toHexString((user.toString() + "|" + pkg + "|" + chat).hashCode()) + ".png")

    private fun loadAvatarFile(user: Int, pkg: String, chat: String): Bitmap? {
        try {
            val f = avatarFile(user, pkg, chat)
            return if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
        } catch (ignore: Throwable) {
            return null
        }
    }

    private fun saveNow() {
        if (UninstallClean.dead) return
        try {
            val dir = File(DIR)
            if (!dir.exists() && !dir.mkdirs()) return
            val list: ArrayList<Rec>
            synchronized(RECS) { list = ArrayList(RECS.values) }
            val tmp = File(DIR + "/list.tsv.tmp")
            BufferedWriter(OutputStreamWriter(FileOutputStream(tmp), "UTF-8")).use { w ->
                for (r in list) {
                    w.write(Integer.toString(r.user))
                    w.write("\t")
                    w.write(r.pkg)
                    w.write("\t")
                    w.write(r.chat)
                    w.write("\t")
                    w.write(nice(r.name))
                    w.write("\t")
                    w.write(java.lang.Long.toString(r.at))
                    w.write("\t")
                    w.write(r.intentUri ?: "")
                    w.write("\n")
                    val b = r.avatar
                    if (b != null && !r.placeholder) {
                        val f = avatarFile(r.user, r.pkg, r.chat)
                        if (!f.exists()) {
                            try {
                                FileOutputStream(f).use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) }
                            } catch (ignore: Throwable) {
                            }
                        }
                    }
                }
            }
            val dst = File(LIST)
            if (!tmp.renameTo(dst)) {
                dst.delete()
                tmp.renameTo(dst)
            }
        } catch (t: Throwable) {
            SLog.e("OupaoContacts: 保存失败", t)
        }
    }

    private fun dp(v: Int): Int {
        try {
            val d = Cfg.sysContext()!!.resources.displayMetrics.density
            return Math.max(1, Math.round(v * d))
        } catch (ignore: Throwable) {
            return v * 3
        }
    }
}

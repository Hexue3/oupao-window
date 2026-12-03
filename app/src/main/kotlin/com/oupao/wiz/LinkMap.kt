package com.oupao.wiz

import java.util.Locale

/**
 * 链接 → 应用 的识别表。
 *
 * 来源：本机 98 个第三方 App 的 `dumpsys package` 里真实的 `VIEW http/https` 声明
 * （304 个 host），按「注册域」归并后保留能代表一个 App 入口的那几条，
 * 系统应用、浏览器、工具类（Git 客户端、相机、投屏、WiFi 工具、数字钥匙、银行）一律不收录。
 *
 * 匹配规则：host 等于 key 或以 `.<key>` 结尾，**最长 key 优先**
 * （所以 `2.taobao.com` 归闲鱼，其余 `*.taobao.com` 归淘宝）。
 * 不在这里的域名一律不弹气泡，交给浏览器。
 *
 * 红果（com.phoenix.read）、番茄（com.dragon.read）故意不收录：
 * 它们的分享链接是网页播放页，真实目标要页面 JS 生成 v745 extras 才成立，
 * 直接投给 App 只会落到别的内容（4.0-3853/3854 实测）。
 */
object LinkMap {

    private val HOST_APPS: Map<String, String> = linkedMapOf(
        // ---------- 淘宝系 ----------
        "2.taobao.com" to "com.taobao.idlefish",
        "goofish.com" to "com.taobao.idlefish",
        "taobao.com" to "com.taobao.taobao",
        "tmall.com" to "com.taobao.taobao",
        "tmall.hk" to "com.taobao.taobao",
        "taobao.hk" to "com.taobao.taobao",
        "tb.cn" to "com.taobao.taobao",
        "tn.cn" to "com.taobao.taobao",
        "diantao.cn" to "com.taobao.taobao",
        "1688.com" to "com.alibaba.wireless",
        "ltao.com" to "com.alibaba.wireless",

        // ---------- 京东 ----------
        "jd.com" to "com.jingdong.app.mall",
        "jd.cn" to "com.jingdong.app.mall",
        "3.cn" to "com.jingdong.app.mall",

        // ---------- 拼多多 ----------
        "pinduoduo.com" to "com.xunmeng.pinduoduo",
        "yangkeduo.com" to "com.xunmeng.pinduoduo",
        "u7x.cn" to "com.xunmeng.pinduoduo",
        "3p4.cn" to "com.xunmeng.pinduoduo",
        "4a9.cn" to "com.xunmeng.pinduoduo",
        "4pn.cn" to "com.xunmeng.pinduoduo",
        "y4n.cn" to "com.xunmeng.pinduoduo",
        "srgnmsrg.com" to "com.xunmeng.pinduoduo",

        // ---------- 内容 / 社区 ----------
        "bilibili.com" to "tv.danmaku.bili",
        "b23.tv" to "tv.danmaku.bili",
        "bili22.cn" to "tv.danmaku.bili",
        "bili23.cn" to "tv.danmaku.bili",
        "bili33.cn" to "tv.danmaku.bili",
        "bili2233.cn" to "tv.danmaku.bili",
        "bilibili.cn" to "tv.danmaku.bili",
        "bilibili.tv" to "tv.danmaku.bili",
        "acg.tv" to "tv.danmaku.bili",
        "douyin.com" to "com.ss.android.ugc.aweme",
        "iesdouyin.com" to "com.ss.android.ugc.aweme",
        "activity-wbsj.com" to "com.ss.android.ugc.aweme",
        "xiaohongshu.com" to "com.xingin.xhs",
        "xhslink.com" to "com.xingin.xhs",
        "rednote.com" to "com.xingin.xhs",
        "rnote.com" to "com.xingin.xhs",
        "weibo.com" to "com.sina.weibo",
        "weibo.cn" to "com.sina.weibo",
        "coolapk.com" to "com.coolapk.market",

        // ---------- 生活服务 ----------
        "meituan.com" to "com.sankuai.meituan",
        "dpurl.cn" to "com.sankuai.meituan",
        "sankuai.com" to "com.sankuai.meituan",
        "mobike.com" to "com.sankuai.meituan",
        "qunar.com" to "com.Qunar",
        "b17.cn" to "com.Qunar",
        "qnr.io" to "com.Qunar",
        "b9.cn" to "com.Qunar",

        // ---------- 地图 ----------
        "amap.com" to "com.autonavi.minimap",
        "amap.onelink.me" to "com.autonavi.minimap",
        "map.baidu.com" to "com.baidu.BaiduMap",

        // ---------- 云盘 / 运营商 / 支付 ----------
        "139.com" to "com.chinamobile.mcloud",
        "10086.cn" to "com.chinamobile.mcloud",
        "u.10010.cn" to "com.sinovatech.unicom.ui",
        "snsyun.baidu.com" to "com.baidu.netdisk",
        "alipay.com" to "com.eg.android.AlipayGphone",
        "alipay.cn" to "com.eg.android.AlipayGphone",
        "alipayplus.com" to "com.eg.android.AlipayGphone",
        "macaupass.com" to "com.eg.android.AlipayGphone",

        // ---------- 社交 ----------
        "weixin.qq.com" to "com.tencent.mm",
        "qm.qq.com" to "com.tencent.mobileqq",
        "clientui.3g.qq.com" to "com.tencent.mobileqq",
        "mail.qq.com" to "com.tencent.androidqqmail",

        // ---------- 智能家居 ----------
        "home.mi.com" to "com.xiaomi.smarthome",
        "g.home.mi.com" to "com.xiaomi.smarthome",
    )

    /** 按 key 长度从长到短排好的 (域名, 包名)，用来实现「最长后缀优先」。 */
    private val SORTED: List<Pair<String, String>> =
        HOST_APPS.entries.sortedByDescending { it.key.length }.map { it.key to it.value }

    /**
     * URL 的 host：小写，去掉 scheme、userinfo、端口、路径与查询串。
     * 不用 [android.net.Uri] 是因为传进来的常是从分享文案里抠出来的片段。
     */
    @JvmStatic
    fun hostOf(url: String?): String? {
        if (url == null) return null
        var v = url.trim()
        if (v.isEmpty()) return null
        val scheme = v.indexOf("://")
        if (scheme >= 0) v = v.substring(scheme + 3)
        var end = v.length
        for (c in charArrayOf('/', '?', '#')) {
            val i = v.indexOf(c)
            if (i in 0 until end) end = i
        }
        v = v.substring(0, end)
        val at = v.lastIndexOf('@')
        if (at >= 0) v = v.substring(at + 1)
        val colon = v.indexOf(':')
        if (colon >= 0) v = v.substring(0, colon)
        v = v.lowercase(Locale.ROOT)
        return if (v.isEmpty()) null else v
    }

    /**
     * 链接 → 应用包名（可能未安装，调用方自行判断）。
     *
     * `h5.m.goofish.com` 先试全名，再逐段去掉左边的标签，最后落到 `goofish.com`。
     * 因为表按 key 长度降序，`2.taobao.com` 会先于 `taobao.com` 命中。
     */
    @JvmStatic
    fun pkgOf(url: String?): String? {
        val host = hostOf(url) ?: return null
        for ((key, pkg) in SORTED) {
            if (host == key || host.endsWith(".$key")) return pkg
        }
        return null
    }
}

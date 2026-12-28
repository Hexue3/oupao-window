package com.oupao.wiz.ocrkit

/**
 * 本地规则实体识别（资料 / 结构化信息）——纯 Kotlin，无 Android / 宿主依赖，不联网。
 *
 * 思路沿用 oupao-screenocr 的 EntityRules：按置信度从高到低扫描，命中后用字符区间占位，
 * 防止长实体（地址、订单号）被短规则（金额、时间）重复切走；最后按出现位置排序、去重。
 *
 * 与现有识别层的边界：
 *  - URL 先吃 [LinkClassifier] 认出的完整链接（和链接卡片同一套规则），再补裸域名；
 *  - PHONE 第一条正则与 OupaoScreenOcr.PHONE 完全一致（电话列表与实体列表不会互相打架），
 *    另补一条「138 0013 8000」这种分段写法；
 *  - 独立文件，不改 LinkClassifier / OupaoScreenOcr。
 *
 * 严谨性：手机号 / 身份证（18 位校验码 + 地区码 + 生日）/ 银行卡（Luhn，或「银行卡」语境）/
 * 快递单号（带快递语境）/ 航班车次（带航班、车次语境）/ 金额（必须带币种或单位）/ 日期（校验月日）。
 *
 * 2026-12-28 增补（全部带语境或校验，且不动原有 21 类的判定）：
 *  - 快递单号：SF / YT / JD 前缀 + 12 位以上纯数字，无语境也认；其余仍必须带快递语境；
 *  - 航班号：语境词补「航班号 / 乘机 / 登机口 / 舱位 / 行程单」等；
 *  - 直播间号 [Type.LIVE]、视频号 [Type.CHANNEL]：必须带字段名（「直播间号：」/「房间号：」/「视频号：」）；
 *  - 日期时间连写 [Type.DATETIME]：2026年12月28日 19:47 合成一条，不再拆成 DATE + TIME；
 *  - 地址：补小区 + 楼栋（xx小区3栋2单元501室）、纯楼栋房号（5号楼302室）、乡镇村组（xx镇xx村1组）；
 *  - 金额：币种符号补 HK$ / US$ / NT$ / AU$ / C$ / € / £（¥99.9 这种小数原本就认）。
 */
enum class Type(val label: String) {
    URL("网址"),
    PHONE("电话"),
    EMAIL("邮箱"),
    EXPRESS("快递"),
    FLIGHT("航班"),
    TRAIN("车次"),
    ID_CARD("身份证"),
    BANK_CARD("银行卡"),
    TIME("时间"),
    DATE("日期"),
    MONEY("金额"),
    ADDRESS("地址"),
    TOKEN("口令"),
    VEHICLE("车牌"),
    CODE("验证码"),
    ORDER("订单号"),
    NAME("姓名"),
    POSTCODE("邮编"),
    QQ("QQ号"),
    WECHAT("微信号"),
    IP("IP地址"),
    DATETIME("日期时间"),
    LIVE("直播间"),
    CHANNEL("视频号"),
}

/** 识别出的一个实体；label 默认取 [Type.label]，可直接给面板/卡片显示。 */
data class Entity(val type: Type, val text: String, val label: String = type.label)

object EntityRules {

    private class Hit(val type: Type, val text: String, val start: Int, val order: Int)

    // ───────────────────────── 正则 ─────────────────────────

    /** 与 OupaoScreenOcr.PHONE 逐字一致（同样三段，顺序也一样）。 */
    private val PHONE = Regex(
        "(?<!\\d)(?:\\+?86[-\\s]?)?1[3-9]\\d{9}(?!\\d)" +
            "|(?<!\\d)400[-\\s]?\\d{3}[-\\s]?\\d{4}(?!\\d)" +
            "|(?<!\\d)0\\d{2,3}[-\\s]?\\d{7,8}(?!\\d)"
    )

    /** 分段写的手机号（138 0013 8000 / 138-0013-8000）。 */
    private val MOBILE_SPACED = Regex("(?<!\\d)(?:\\+?86[-\\s]?)?1[3-9]\\d[- ]?\\d{4}[- ]?\\d{4}(?!\\d)")

    private val EMAIL = Regex(
        "(?<![A-Za-z0-9._%+\\-])[A-Za-z0-9._%+\\-]+@" +
            "[A-Za-z0-9](?:[A-Za-z0-9\\-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z]{2,})+(?![A-Za-z0-9\\-])"
    )

    /** 裸域名（没有 http:// / www. 前缀时兜底；www. 开头的归 LinkClassifier）。 */
    private val BARE_URL = Regex(
        "(?<![A-Za-z0-9@._\\-])" +
            "(?:[A-Za-z0-9](?:[A-Za-z0-9\\-]{0,61}[A-Za-z0-9])?\\.)+" +
            "(?:com|cn|net|org|io|gov|edu|cc|me|top|xyz|info|biz|tv|co|app|dev|link|shop|vip|club|" +
            "site|online|tech|pro|fun|ink|wiki|mobi|asia|hk|tw|jp|uk|ru|de|us|fr|au|ca|sg|kr|in|nl|it|es|eu|ai)" +
            "(?![A-Za-z0-9\\-])" +
            "(?::\\d{2,5})?" +
            "(?:/[A-Za-z0-9\\-._~:/?#\\[\\]@!\\$&'()*+,;=%]*)?",
        RegexOption.IGNORE_CASE
    )

    /** 18 位身份证：地区 6 + 生日 8 + 顺序 3 + 校验 1。 */
    private val ID18 = Regex(
        "(?<![0-9A-Za-z])[1-9]\\d{5}(?:18|19|20)\\d{2}" +
            "(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[0-9Xx](?![0-9A-Za-z])"
    )

    /** 15 位老身份证（只在「身份证」语境里认）。 */
    private val ID15 = Regex(
        "(?<![0-9A-Za-z])[1-9]\\d{5}\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}(?![0-9A-Za-z])"
    )

    /** 16–19 位卡号（可带空格/短横分组），是否成立由 Luhn / 语境决定。 */
    private val BANK_CARD = Regex("(?<![0-9])(?:[0-9][ -]?){15,18}[0-9](?![0-9])")

    /** 带承运商前缀的快递单号。 */
    private val EXPRESS_CODE = Regex(
        "(?<![A-Za-z0-9])(?:JTSD|BEST|EMS|STO|YTO|ZTO|DBL|SF|YT|YD|ZT|JT|JD|HT|KY)[A-Z0-9]{8,15}(?![A-Za-z0-9])",
        RegexOption.IGNORE_CASE
    )

    /** 无语境也认的强前缀（顺丰 / 圆通 / 京东）；还要求后面全是数字且 ≥ 12 位，见 [expressStrongCode]。 */
    private val EXPRESS_STRONG = listOf("SF", "YT", "JD")

    /** 纯数字快递单号（仅在快递语境里认）。 */
    private val EXPRESS_NUM = Regex("(?<!\\d)\\d{10,18}(?!\\d)")

    /** 航班号：两字母航司码，外加 3U/9C/8L/G5/U2 这类字母数字混合码。 */
    private val FLIGHT = Regex(
        "(?<![A-Za-z0-9])(?:[A-Z]{2}|3U|9C|8L|G5|U2)\\d{3,4}(?![A-Za-z0-9])",
        RegexOption.IGNORE_CASE
    )

    /** 车次：G/D/C/Z/T/K/S/Y/L/N + 1~4 位数字（仅在车次语境里认）。 */
    private val TRAIN = Regex("(?<![A-Za-z0-9])[GDCZTKSYLN]\\d{1,4}(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)

    /** 车牌（普通 7 位 / 新能源 8 位）。 */
    private val VEHICLE = Regex(
        "(?<![A-Za-z0-9])" +
            "[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼]" +
            "[A-HJ-NP-Z][A-HJ-NP-Z0-9]{5,6}(?![A-Za-z0-9])"
    )

    private val POSTCODE = Regex("(?<![0-9A-Za-z])\\d{6}(?![0-9A-Za-z])")

    private val DATE_YMD = Regex(
        "(?<!\\d)((?:19|20)\\d{2})[ \\t]*[-/.年][ \\t]*(\\d{1,2})[ \\t]*[-/.月][ \\t]*(\\d{1,2})[ \\t]*[日号]?(?!\\d)"
    )
    private val DATE_MD = Regex("(?<!\\d)(\\d{1,2})月(\\d{1,2})[日号]")

    /** 日期 + 时间连写（紧挨着同一行）：2026年12月28日 19:47 / 2026-12-28 下午3点 / 2026/12/28 19:47:30。 */
    private val DATETIME = Regex(
        "(?<!\\d)((?:19|20)\\d{2})[ \\t]*[-/.年][ \\t]*(\\d{1,2})[ \\t]*[-/.月][ \\t]*(\\d{1,2})[ \\t]*[日号]?" +
            "[ \\t]*(?:[（(]?(?:星期|周)[一二三四五六日天][）)]?)?" +
            "[ \\t]*(?:凌晨|早上|早晨|上午|中午|下午|傍晚|晚上)?" +
            "[ \\t]*(?:([01]?\\d|2[0-3])[:：]([0-5]\\d)(?:[:：][0-5]\\d)?" +
            "|([01]?\\d|2[0-3])[ \\t]*[点时](?:([0-5]?\\d)[ \\t]*分|半|整)?)"
    )

    private val TIME_HM = Regex("(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d(?::[0-5]\\d)?(?!\\d)")
    private val TIME_CN = Regex(
        "(?:凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|今晚|明早|明晚)[ \\t]*([01]?\\d|2[0-3])[ \\t]*(?:点|时)" +
            "(?:[ \\t]*(?:([0-5]?\\d)[ \\t]*分|半|整))?"
    )
    private val TIME_CN2 = Regex(
        "(?<!\\d)([01]?\\d|2[0-3])[ \\t]*(?:点|时)[ \\t]*(?:([0-5]?\\d)[ \\t]*分|半|整)"
    )

    private val MONEY_PREFIX = Regex(
        "(?:人民币|RMB|CNY|USD|EUR|HKD|GBP|HK\\$|US\\$|NT\\$|AU\\$|C\\$|[¥￥\\$€£])[ \\t]*" +
            "(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?",
        RegexOption.IGNORE_CASE
    )
    private val MONEY_SUFFIX = Regex(
        "(?<![\\d.,])(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?[ \\t]*" +
            "(?:万元|亿元|万美元|港元|港币|美元|欧元|英镑|日元|韩元|元整|块钱|元|块)"
    )

    /** 验证码（4~8 位字母数字，必须带「验证码」等语境且至少含一位数字）。 */
    private val CODE = Regex("(?<![0-9A-Za-z])(?:\\d{4,6}|[A-Za-z0-9]{4,8})(?![0-9A-Za-z])")

    /** 淘口令：￥xxxx￥ / (xxxx)（括号形式需「淘口令」等语境）。 */
    private val TAO_CODE = Regex("[¥￥][A-Za-z0-9]{8,16}[¥￥]")
    private val TAO_CODE_PAREN = Regex("\\([A-Za-z0-9]{8,16}\\)")

    /** 驿站取件码：12-3-4567（需取件语境）。 */
    private val PICKUP_CODE = Regex("(?<![0-9A-Za-z])\\d{1,2}-\\d{1,2}-\\d{3,5}(?![0-9A-Za-z])")

    private val ORDER = Regex("(?:订单号|订单编号|交易号|流水号|商户单号|付款单号|订单)[：:\\s]*([A-Za-z0-9\\-]{6,24})")

    private val NAME = Regex(
        "(?:姓名|收货人|收件人|联系人|寄件人|发货人)[：:\\s]*" +
            "([\\u4e00-\\u9fa5]{2,4}(?![\\u4e00-\\u9fa5])|[A-Za-z][A-Za-z.· ]{1,24})"
    )

    private val QQ = Regex("(?<![A-Za-z])(?:QQ号码|QQ号|Q号|QQ)[：:\\s]*([1-9]\\d{4,11})(?!\\d)", RegexOption.IGNORE_CASE)
    private val WECHAT = Regex(
        "(?<![A-Za-z])(?:微信号|微信|WeChat|VX|V信)[：:\\s]*([A-Za-z][A-Za-z0-9_\\-]{5,19})",
        RegexOption.IGNORE_CASE
    )

    /** 直播间号 / 房间号：必须带字段名 + 6~12 位数字（「房间号：8302」这种酒店房号不会中）。 */
    private val LIVE_ROOM = Regex(
        "(?:直播间号码|直播间号|直播间ID|直播间id|直播间|房间号|房间ID|房间id)[ \\t]*[：:#＃]?[ \\t]*(\\d{6,12})(?!\\d)"
    )

    /** 视频号：必须带「视频号」字段名（微信视频号：xxx / 视频号：xxx）。 */
    private val CHANNEL_ID = Regex(
        "(?:视频号名称|视频号ID|视频号id|视频号)[：:\\s]*([\\u4e00-\\u9fa5A-Za-z0-9_\\-]{2,20})"
    )

    private val ADDR_START = "(?:^|(?<=[\\s:：,，。;；、|｜/（(\\[]))"
    private val ADDR_ROAD = "(?:大道|大街|路|街|巷|弄|胡同)"
    private val ADDR_TAIL = "(?:[\\u4e00-\\u9fa5A-Za-z0-9\\-]{0,16}(?:号|栋|幢|单元|楼|室|层|院|大厦|广场|花园|公寓|小区|中心|城))?"

    private val ADDRESS_KEY = Regex(
        "(?:地址|住址|收货地址|详细地址|发货地址|收件地址|公司地址|家庭地址|寄件地址)[：:]\\s*([^\\n]{2,60})"
    )

    /** 带「xx 市」的完整地址：北京市海淀区中关村大街 27 号。 */
    private val ADDRESS_CITY = Regex(
        ADDR_START +
            "(?:[\\u4e00-\\u9fa5]{2,8}(?:省|自治区))?" +
            "[\\u4e00-\\u9fa5]{2,8}(?:市|自治州|地区|盟)" +
            "[\\u4e00-\\u9fa5]{0,8}(?:区|县|旗)?" +
            "[\\u4e00-\\u9fa5A-Za-z]{1,12}" + ADDR_ROAD +
            "(?:[东西南北中]{1,2}段?)?" +
            "\\d{1,5}(?:号|弄)" +
            ADDR_TAIL
    )

    /** 没写市、但有区县：朝阳区建国路 88 号。 */
    private val ADDRESS_DISTRICT = Regex(
        ADDR_START +
            "[\\u4e00-\\u9fa5]{2,8}(?:区|县|旗|镇|街道)" +
            "[\\u4e00-\\u9fa5A-Za-z]{1,12}" + ADDR_ROAD +
            "(?:[东西南北中]{1,2}段?)?" +
            "\\d{1,5}(?:号|弄)" +
            ADDR_TAIL
    )

    /** 只有路 + 门牌：建国路 88 号。 */
    private val ADDRESS_STREET = Regex(
        ADDR_START +
            "[\\u4e00-\\u9fa5]{2,10}" + ADDR_ROAD +
            "(?:[东西南北中]{1,2}段?)?" +
            "\\d{1,5}(?:号|弄)" +
            ADDR_TAIL
    )

    /** 小区 + 楼栋 + 房号（不写路名）：万科城市花园3期2栋1单元501室。 */
    private val ADDRESS_COMMUNITY = Regex(
        ADDR_START +
            "[\\u4e00-\\u9fa5A-Za-z0-9]{2,12}(?:小区|花园|家园|新村|公寓|大厦|广场|山庄|公馆|名邸|苑)" +
            "(?:[一二三四五六七八九十\\d]{1,3}期)?" +
            "[A-Za-z0-9]{1,4}(?:栋|幢|座|号楼)" +
            "(?:[A-Za-z0-9]{1,4}(?:单元|栋|幢|座|号楼|层))?" +
            "(?:[A-Za-z0-9]{1,5}(?:室|房|户))?" +
            ADDR_TAIL
    )

    /** 只有楼栋 + 单元/房号：3栋2单元501室 / 5号楼302室（没写小区、路名也认）。 */
    private val ADDRESS_UNIT = Regex(
        ADDR_START +
            "[A-Za-z0-9]{1,4}(?:栋|幢|座|号楼)" +
            "(?:[A-Za-z0-9]{1,4}(?:单元|栋|幢|座))?" +
            "(?:[A-Za-z0-9]{1,5}(?:室|房|户)|[A-Za-z0-9]{1,4}单元)"
    )

    /** 乡镇 + 村组/门牌：杨汛桥镇展望村1号 / 白马镇幸福村三组。 */
    private val ADDRESS_TOWN = Regex(
        ADDR_START +
            "[\\u4e00-\\u9fa5]{2,8}(?:镇|乡|街道)" +
            "[\\u4e00-\\u9fa5]{1,8}(?:村|社区)" +
            "(?:[\\u4e00-\\u9fa5]{0,4}(?:组|队)|[\\u4e00-\\u9fa5A-Za-z0-9]{0,6}\\d{1,5}号)?"
    )

    /** 「地址：xxx 电话：yyy」——地址后面紧跟的别的字段要截掉，不能把电话吞进地址。 */
    private val ADDR_NEXT_FIELD = Regex("(?:[ \\t]{2,}|[,，;；]\\s*)?(?:电话|手机|联系电话|收件人|联系人|收货人|邮编|姓名)[：:]")

    private val IPV4 = Regex(
        "(?<![0-9.])(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?![0-9.])"
    )

    // ───────────────────────── 语境词 ─────────────────────────

    private val BANK_WORDS = listOf("银行卡", "卡号", "信用卡", "储蓄卡", "借记卡", "开户行", "银行")
    private val ID_WORDS = listOf("身份证", "公民身份号码", "证件号", "身份号")
    private val EXPRESS_WORDS = listOf(
        "快递", "单号", "物流", "运单", "包裹", "快件", "签收", "寄件", "收件",
        "菜鸟", "驿站", "丰巢", "顺丰", "中通", "圆通", "申通", "韵达", "极兔", "邮政", "ems"
    )
    private val FLIGHT_WORDS = listOf(
        "航班", "航班号", "机票", "起飞", "降落", "登机", "登机口", "值机", "航站楼",
        "航空", "航司", "乘机", "舱位", "经济舱", "公务舱", "行程单"
    )
    private val TRAIN_WORDS = listOf("车次", "高铁", "火车", "列车", "动车", "候车", "检票", "站台", "车票", "改签", "乘车")
    private val CODE_WORDS = listOf("验证码", "校验码", "动态码", "短信码", "确认码", "安全码")
    private val PICKUP_WORDS = listOf("取件码", "取件", "驿站", "快递柜", "丰巢", "菜鸟")
    private val TAO_WORDS = listOf("淘口令", "手淘", "淘宝", "复制")
    private val POSTCODE_WORDS = listOf("邮编", "邮政编码")
    private val IP_WORDS = listOf("ip", "地址", "网关", "dns", "子网", "掩码", "服务器", "网络")

    private val NAME_STOP = setOf(
        "电话", "手机", "地址", "联系", "未知", "暂无", "无", "本人", "自己",
        "收件", "寄件", "发货", "收货", "公司", "家庭", "详细", "号码", "信息"
    )

    /** 「视频号：视频号」「视频号：ID」这种字段名本身不是视频号名字。 */
    private val CHANNEL_STOP = setOf("视频号", "视频号名称", "视频号ID", "名称", "账号", "ID", "id")

    /** 口语里的「这条路 / 那条街」不是路名地址。 */
    private val ADDRESS_STOP = listOf("条路", "条街", "条巷", "条弄")

    private const val URL_TRAILING = ".,;:!?'\")]}。，；：！？）】》」』”’"

    // ───────────────────────── 入口 ─────────────────────────

    /**
     * 从 OCR 文本里抽出实体：去重（同 type + 同 text 只留第一次）、按出现位置排序。
     * 不联网、纯正则本地计算。
     */
    fun extract(text: String): List<Entity> {
        if (text.isBlank()) return emptyList()
        val n = text.length
        val claimed = BooleanArray(n)
        val hits = ArrayList<Hit>()
        var order = 0

        fun add(type: Type, start: Int, end: Int, value: String) {
            val s = start.coerceAtLeast(0)
            val e = end.coerceAtMost(n)
            if (s >= e) return
            val v = value.trim()
            if (v.isEmpty()) return
            for (i in s until e) if (claimed[i]) return
            for (i in s until e) claimed[i] = true
            hits.add(Hit(type, v, s, order++))
        }

        fun near(range: IntRange, words: List<String>, radius: Int = 40): Boolean {
            val from = maxOf(0, range.first - radius)
            val to = minOf(n, range.last + 1 + radius)
            val window = text.substring(from, to)
            return words.any { window.contains(it, ignoreCase = true) }
        }

        fun scan(
            type: Type,
            regex: Regex,
            trim: String = "",
            gate: (MatchResult) -> Boolean = { true }
        ) {
            for (m in regex.findAll(text)) {
                if (!gate(m)) continue
                val start = m.range.first
                val value = if (trim.isEmpty()) m.value else m.value.trimEnd { it in trim }
                if (value.isEmpty()) continue
                add(type, start, start + value.length, value)
            }
        }

        fun scanGroup(
            type: Type,
            regex: Regex,
            validate: (String) -> Boolean = { true }
        ) {
            for (m in regex.findAll(text)) {
                val g = m.groups[1] ?: continue
                val value = g.value.trimEnd(' ', '\t', '-', '。', '，', ',', ';', '；')
                if (value.isEmpty() || !validate(value)) continue
                add(type, g.range.first, g.range.first + value.length, value)
            }
        }

        // 1. 邮箱（先占位，裸域名规则就不会切走 @ 后面的域名）
        scan(Type.EMAIL, EMAIL)

        // 2. URL：LinkClassifier 认出的链接（与链接卡片同一套规则），再补裸域名
        run {
            var cursor = 0
            for (g in LinkClassifier.findLinkPieces(text)) {
                val first = g.pieces.firstOrNull() ?: continue
                var start = text.indexOf(first, cursor)
                if (start < 0) continue
                var end = start + first.length
                var ok = true
                for (i in 1 until g.pieces.size) {
                    val at = text.indexOf(g.pieces[i], end)
                    if (at < 0) {
                        ok = false
                        break
                    }
                    end = at + g.pieces[i].length
                }
                if (!ok) continue
                add(Type.URL, start, end, g.url)
                cursor = end
            }
        }
        scan(Type.URL, BARE_URL, trim = URL_TRAILING)

        // 3. 电话（与 OupaoScreenOcr.PHONE 同一条正则 + 分段写法）
        scan(Type.PHONE, PHONE)
        scan(Type.PHONE, MOBILE_SPACED)

        // 4. 身份证
        scan(Type.ID_CARD, ID18) { m ->
            val s = m.value
            idCardShape(s) && (idCardChecksum(s) || near(m.range, ID_WORDS))
        }
        scan(Type.ID_CARD, ID15) { m -> near(m.range, ID_WORDS) && id15Valid(m.value) }

        // 5. 银行卡：分组写法必须过 Luhn；连着写必须有「银行卡」语境（或语境兜底 Luhn 失败）
        scan(Type.BANK_CARD, BANK_CARD) { m ->
            val digits = m.value.filter { it.isDigit() }
            if (digits.length !in 16..19) return@scan false
            val grouped = m.value.any { it == ' ' || it == '-' }
            val ctx = near(m.range, BANK_WORDS)
            (grouped || ctx) && (luhn(digits) || ctx)
        }

        // 6. 订单号（关键字锚定，先于快递数字，免得订单号被快递规则抢走）
        scanGroup(Type.ORDER, ORDER) { v -> v.count { it.isDigit() } >= 4 }

        // 7. 快递单号：带语境，或 SF/YT/JD 前缀 + 12 位以上纯数字（无语境也认）
        scan(Type.EXPRESS, EXPRESS_CODE) { m -> near(m.range, EXPRESS_WORDS) || expressStrongCode(m.value) }
        scan(Type.EXPRESS, EXPRESS_NUM) { m -> near(m.range, EXPRESS_WORDS) }

        // 8. 航班号 / 车次（必须带语境）
        scan(Type.FLIGHT, FLIGHT) { m -> near(m.range, FLIGHT_WORDS) }
        scan(Type.TRAIN, TRAIN) { m -> near(m.range, TRAIN_WORDS) }

        // 9. 车牌
        scan(Type.VEHICLE, VEHICLE) { m ->
            val v = m.value
            v.any { it.isDigit() } && (v.last().isDigit() || v.last() in "DF挂学警港澳")
        }

        // 10. 邮编
        scan(Type.POSTCODE, POSTCODE) { m -> near(m.range, POSTCODE_WORDS) }

        // 11. 日期（校验月日）：先认「日期 + 时间」连写，再认单独日期/时间
        scan(Type.DATETIME, DATETIME) { m -> datetimeOk(m) }
        scan(Type.DATE, DATE_YMD) { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return@scan false
            val mo = m.groupValues[2].toIntOrNull() ?: return@scan false
            val d = m.groupValues[3].toIntOrNull() ?: return@scan false
            mo in 1..12 && d in 1..daysInMonth(y, mo)
        }
        scan(Type.DATE, DATE_MD) { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return@scan false
            val d = m.groupValues[2].toIntOrNull() ?: return@scan false
            mo in 1..12 && d in 1..31
        }

        // 12. 时间
        scan(Type.TIME, TIME_HM)
        scan(Type.TIME, TIME_CN) { m -> cnTimeOk(m) }
        scan(Type.TIME, TIME_CN2) { m -> cnTimeOk(m) }

        // 13. 金额（必须带币种符号 / 币种英文 / 元块等单位）
        scan(Type.MONEY, MONEY_PREFIX)
        scan(Type.MONEY, MONEY_SUFFIX)

        // 14. 验证码
        scan(Type.CODE, CODE) { m ->
            m.value.any { it.isDigit() } && near(m.range, CODE_WORDS)
        }

        // 15. 口令：淘口令 / 取件码
        scan(Type.TOKEN, TAO_CODE)
        scan(Type.TOKEN, TAO_CODE_PAREN) { m -> near(m.range, TAO_WORDS) }
        scan(Type.TOKEN, PICKUP_CODE) { m -> near(m.range, PICKUP_WORDS) }

        // 16. 社交账号
        scanGroup(Type.QQ, QQ)
        scanGroup(Type.WECHAT, WECHAT)
        scanGroup(Type.LIVE, LIVE_ROOM)
        scanGroup(Type.CHANNEL, CHANNEL_ID) { v -> v.length >= 2 && v !in CHANNEL_STOP }
        scanGroup(Type.NAME, NAME) { v ->
            v.length >= 2 && v !in NAME_STOP && v.none { it in "：:0123456789" }
        }

        // 17. 地址：先认「地址：…」整行，再认带市/区县/路名的结构
        for (m in ADDRESS_KEY.findAll(text)) {
            val g = m.groups[1] ?: continue
            // 「IP地址 / MAC地址 / 网址 / 邮箱地址」里的「地址」不是收货地址
            val before = text.substring(maxOf(0, m.range.first - 2), m.range.first).lowercase()
            if (before == "ip" || before == "mac" || before == "网址" || before == "邮箱") continue
            var raw = g.value
            val cut = ADDR_NEXT_FIELD.find(raw)?.range?.first
            if (cut != null && cut > 0) raw = raw.substring(0, cut)
            val value = raw.trim().trimEnd('。', '，', '；', '.', ',', ';', '、')
            if (value.length < 3) continue
            val looksAddress = value.any { it.isDigit() } ||
                value.any { it in "省市区县镇路街巷弄号栋楼室村苑园" }
            if (!looksAddress) continue
            add(Type.ADDRESS, g.range.first, g.range.first + value.length, value)
        }
        val addressOk = { m: MatchResult ->
            ADDRESS_STOP.none { m.value.contains(it) }
        }
        scan(Type.ADDRESS, ADDRESS_CITY, gate = addressOk)
        scan(Type.ADDRESS, ADDRESS_DISTRICT, gate = addressOk)
        scan(Type.ADDRESS, ADDRESS_STREET, gate = addressOk)
        // 小区/楼栋/乡镇村组：必须带 楼栋/单元/室 或 组/队/门牌，避免把「花园」「小区」这类普通词当地址
        scan(Type.ADDRESS, ADDRESS_COMMUNITY, gate = addressOk)
        scan(Type.ADDRESS, ADDRESS_UNIT) { m -> m.value.any { it.isDigit() } }
        scan(Type.ADDRESS, ADDRESS_TOWN) { m ->
            m.value.length >= 6 &&
                (m.value.any { it.isDigit() } || m.value.contains('组') || m.value.contains('队') || m.value.endsWith("社区"))
        }

        // 18. IP（带网络语境）
        scan(Type.IP, IPV4) { m -> near(m.range, IP_WORDS) }

        return hits
            .sortedWith(compareBy({ it.start }, { it.order }))
            .distinctBy { it.type to it.text }
            .map { Entity(it.type, it.text) }
    }

    // ───────────────────────── 展示摘要 ─────────────────────────

    /** [summary] 的优先顺序：越靠前越是面板上值得先看的实体。 */
    private val SUMMARY_ORDER = listOf(
        Type.CODE, Type.URL, Type.PHONE, Type.EXPRESS, Type.FLIGHT, Type.TRAIN,
        Type.DATETIME, Type.ADDRESS, Type.ID_CARD, Type.BANK_CARD, Type.MONEY, Type.ORDER,
        Type.VEHICLE, Type.TOKEN, Type.EMAIL, Type.DATE, Type.TIME,
        Type.QQ, Type.WECHAT, Type.CHANNEL, Type.LIVE, Type.NAME, Type.POSTCODE, Type.IP,
    )

    /**
     * 面板顶部用的简短展示串：按 [SUMMARY_ORDER] 取前 3 个高价值实体，
     * 形如「电话 13800138000 · 航班 CZ3101 · 金额 ¥99.9」；没有实体返回空串。
     * 只做展示（单个文本超过 24 字符截断并加 …），完整列表仍用 [extract]。
     */
    fun summary(text: String): String {
        val es = extract(text)
        if (es.isEmpty()) return ""
        return es.sortedBy { e ->
            SUMMARY_ORDER.indexOf(e.type).let { if (it < 0) SUMMARY_ORDER.size else it }
        }
            .take(3)
            .joinToString(" · ") { e ->
                e.label + " " + (if (e.text.length > 24) e.text.take(23) + "…" else e.text)
            }
    }

    // ───────────────────────── 校验 ─────────────────────────

    /**
     * 无语境的快递单号：只有 SF / YT / JD 前缀 + 后面 12 位以上纯数字才认
     * （顺丰 / 圆通 / 京东单号长度够，不会和手机号、卡号、订单号撞）；带字母或不足 12 位仍必须带快递语境。
     */
    private fun expressStrongCode(code: String): Boolean {
        val s = code.uppercase()
        val prefix = EXPRESS_STRONG.firstOrNull { s.startsWith(it) } ?: return false
        if (s.length - prefix.length < 12) return false
        return s.substring(prefix.length).all { it in '0'..'9' }
    }

    /** 日期 + 时间的月日 / 时分校验（格式由 [DATETIME] 保证；g4/g5 是冒号写法，g6/g7 是「x点x分」写法）。 */
    private fun datetimeOk(m: MatchResult): Boolean {
        val y = m.groupValues[1].toIntOrNull() ?: return false
        val mo = m.groupValues[2].toIntOrNull() ?: return false
        val d = m.groupValues[3].toIntOrNull() ?: return false
        if (mo !in 1..12 || d !in 1..daysInMonth(y, mo)) return false
        val hour = m.groupValues[4].ifEmpty { m.groupValues[6] }.toIntOrNull() ?: return false
        if (hour !in 0..23) return false
        val min = m.groupValues[5].ifEmpty { m.groupValues[7] }
        return min.isEmpty() || (min.toIntOrNull() ?: 99) in 0..59
    }

    private fun cnTimeOk(m: MatchResult): Boolean {
        val hour = m.groupValues[1].toIntOrNull() ?: return false
        if (hour !in 0..23) return false
        val minRaw = if (m.groupValues.size > 2) m.groupValues[2] else ""
        if (minRaw.isNotEmpty()) {
            val minute = minRaw.toIntOrNull() ?: return false
            if (minute !in 0..59) return false
        }
        return true
    }

    private fun daysInMonth(y: Int, m: Int): Int = when (m) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0) 29 else 28
        else -> 0
    }

    private val ID_WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    private const val ID_CHECK = "10X98765432"
    private val ID_REGIONS = setOf(
        11, 12, 13, 14, 15, 21, 22, 23, 31, 32, 33, 34, 35, 36, 37,
        41, 42, 43, 44, 45, 46, 50, 51, 52, 53, 54, 61, 62, 63, 64, 65, 71, 81, 82, 91
    )

    private fun idCardShape(s: String): Boolean {
        if (s.length != 18) return false
        val region = s.substring(0, 2).toIntOrNull() ?: return false
        if (region !in ID_REGIONS) return false
        val year = s.substring(6, 10).toIntOrNull() ?: return false
        val month = s.substring(10, 12).toIntOrNull() ?: return false
        val day = s.substring(12, 14).toIntOrNull() ?: return false
        if (year !in 1900..2099) return false
        if (month !in 1..12) return false
        return day in 1..daysInMonth(year, month)
    }

    private fun idCardChecksum(s: String): Boolean {
        if (s.length != 18) return false
        var sum = 0
        for (i in 0 until 17) {
            val c = s[i]
            if (c !in '0'..'9') return false
            sum += (c - '0') * ID_WEIGHTS[i]
        }
        return ID_CHECK[sum % 11] == s[17].uppercaseChar()
    }

    private fun id15Valid(s: String): Boolean {
        if (s.length != 15) return false
        val yy = s.substring(6, 8).toIntOrNull() ?: return false
        val month = s.substring(8, 10).toIntOrNull() ?: return false
        val day = s.substring(10, 12).toIntOrNull() ?: return false
        if (month !in 1..12) return false
        val year = if (yy >= 30) 1900 + yy else 2000 + yy
        return day in 1..daysInMonth(year, month)
    }

    private fun luhn(digits: String): Boolean {
        if (digits.length < 12) return false
        var sum = 0
        var alt = false
        for (i in digits.length - 1 downTo 0) {
            val c = digits[i]
            if (c !in '0'..'9') return false
            var n = c - '0'
            if (alt) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alt = !alt
        }
        return sum % 10 == 0
    }
}

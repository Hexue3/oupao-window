package com.oupao.wiz

import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin

/**
 * 扇形菜单「高级设置」配置与几何计算（system_server 真菜单 与 App 设置页画布共用）。
 *
 * 约定：
 *  - 高级设置开启（[enabled]）后，Flyme菜单页的常规调节项对扇形菜单不再生效（UI 置灰锁定 + 这里 override 读取），
 *    原配置值完整保留，关闭高级设置立即恢复原状。
 *  - 单个气泡位置覆盖存 [Cfg.K_FAN_ADV_SLOTS]（JSON）：
 *      key = "0:i"(主环) / "1:i"(内环) / "2:i"(外环) / "moreIn" / "moreOut"
 *      value = {"a": 角度(0=水平内侧,90=正上), "r": 半径占主环满展开半径 rMax 的百分比(0.5f 倍率存储见下), "s": 独立大小倍率(100=100%)}
 *  - 未写进覆盖表的气泡按该环的角度/间距公式计算，结果与经典扇形完全一致。
 */
object FanAdv {

    /** 面板内滑条拖动中的临时预览快照（不落盘、不广播；松手 commit 后清空），供画布即时重绘 */
    @Volatile
    var livePreview: Snapshot? = null

    fun currentPreview(): Snapshot = livePreview ?: snapshot()

    fun clearLivePreview() { livePreview = null }

    data class SlotPose(val angDeg: Float, val rPct: Float, val sizeMul: Int)

    data class Snapshot(
        val scalePct: Int,
        val iconPct: Int,
        val rangeDp: Int,
        val angleDeg: Int,
        val dirDeg: Int,
        val gapInPct: Int,
        val gapOutPct: Int,
        val contentIn: String,
        val contentOut: String,
        val shiftInDeg: Float,
        val shiftOutDeg: Float,
        val factorInPct: Int,
        val factorOutPct: Int,
        val iconMulInPct: Int,
        val iconMulOutPct: Int,
        val originInDp: Int,
        val originUpDp: Int,
        val selBoostPct: Int,
        val dimPct: Int,
        val poses: Map<String, SlotPose>,
    ) {
        val jsonStr: String
            get() {
                val root = JSONObject()
                root.put("scale", scalePct).put("icon", iconPct).put("range", rangeDp)
                    .put("angle", angleDeg).put("dir", dirDeg)
                    .put("gapIn", gapInPct).put("gapOut", gapOutPct)
                    .put("contentIn", contentIn).put("contentOut", contentOut)
                    .put("shiftIn", shiftInDeg.toDouble()).put("shiftOut", shiftOutDeg.toDouble())
                    .put("factorIn", factorInPct).put("factorOut", factorOutPct)
                    .put("isizeIn", iconMulInPct).put("isizeOut", iconMulOutPct)
                    .put("originIn", originInDp).put("originUp", originUpDp)
                    .put("selBoost", selBoostPct).put("dim", dimPct)
                val po = JSONObject()
                for ((k, p) in poses) {
                    po.put(k, JSONObject().put("a", p.angDeg.toDouble()).put("r", p.rPct.toDouble()).put("s", p.sizeMul))
                }
                root.put("poses", po)
                return root.toString()
            }
    }

    fun enabled(): Boolean = Cfg.fanAdvOn()

    /**
     * 读取当前快照（给动画/试看循环用）：最多 120ms 缓存一次，保证改完设置 0.12 秒内必生效，
     * 同时避免每帧跨进程 Binder 读取 prefs。
     */
    @Volatile private var shortCache: Snapshot? = null
    @Volatile private var shortAt: Long = 0L

    fun snapshot(): Snapshot {
        val now = android.os.SystemClock.uptimeMillis()
        val c = shortCache
        if (c != null && now - shortAt < 120L) return c
        val s = loadSnapshot()
        shortCache = s
        shortAt = now
        return s
    }

    @JvmStatic
    fun invalidate() {
        shortCache = null
        shortAt = 0L
    }

    private fun sNum(key: String, def: Int, min: Int, max: Int): Int {
        val s = runCatching { Cfg.getStrFresh(key, def.toString()) }.getOrDefault(def.toString())
        return (s.trim().toIntOrNull() ?: def).coerceIn(min, max)
    }

    private fun sFloat(key: String, def: Float, min: Float, max: Float): Float {
        val s = runCatching { Cfg.getStrFresh(key, def.toString()) }.getOrDefault(def.toString())
        return (s.toFloatOrNull() ?: def).coerceIn(min, max)
    }

    private fun sStr(key: String, def: String): String =
        runCatching { Cfg.getStrFresh(key, def) }.getOrDefault(def)

    fun snapshotNow(): Snapshot = loadSnapshot()

    fun withField(s: Snapshot, key: String, v: Int): Snapshot {
        leaveBaseLayoutMode()
        return when (key) {
            Cfg.K_FAN_ADV_SCALE -> s.copy(scalePct = v)
            Cfg.K_FAN_ADV_ICON -> s.copy(iconPct = v)
            Cfg.K_FAN_ADV_RANGE -> s.copy(rangeDp = v)
            Cfg.K_FAN_ADV_ANGLE -> s.copy(angleDeg = v)
            Cfg.K_FAN_ADV_DIR -> s.copy(dirDeg = v)
            Cfg.K_FAN_ADV_GAP_IN -> s.copy(gapInPct = v)
            Cfg.K_FAN_ADV_GAP_OUT -> s.copy(gapOutPct = v)
            Cfg.K_FAN_ADV_SHIFT_IN -> s.copy(shiftInDeg = v.toFloat())
            Cfg.K_FAN_ADV_SHIFT_OUT -> s.copy(shiftOutDeg = v.toFloat())
            Cfg.K_FAN_ADV_FACTOR_IN -> s.copy(factorInPct = v)
            Cfg.K_FAN_ADV_FACTOR_OUT -> s.copy(factorOutPct = v)
            Cfg.K_FAN_ADV_ISIZE_IN -> s.copy(iconMulInPct = v)
            Cfg.K_FAN_ADV_ISIZE_OUT -> s.copy(iconMulOutPct = v)
            Cfg.K_FAN_ADV_ORIGIN_IN -> s.copy(originInDp = v)
            Cfg.K_FAN_ADV_ORIGIN_UP -> s.copy(originUpDp = v)
            Cfg.K_FAN_ADV_SEL_BOOST -> s.copy(selBoostPct = v)
            Cfg.K_FAN_ADV_DIM -> s.copy(dimPct = v)
            else -> s
        }
    }

    fun withContent(s: Snapshot, ring: Int, content: String): Snapshot {
        leaveBaseLayoutMode()
        return if (ring == 1) s.copy(contentIn = content) else s.copy(contentOut = content)
    }

    fun loadSnapshot(basePoses: Map<String, SlotPose>? = null): Snapshot {
        // 「恢复默认（以未开启高级为准）」状态：直接按当前 Flyme菜单页常规项实时生成，保证滑条与排布同非高级完全一致
        if (isBaseLayoutMode()) return baseConfigSnapshot()
        val poses = if (basePoses != null) LinkedHashMap(basePoses) else LinkedHashMap()
        if (basePoses == null) {
            runCatching {
                val raw = sStr(Cfg.K_FAN_ADV_SLOTS, "")
                if (raw.isNotBlank()) {
                    val root = JSONObject(raw)
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val o = root.optJSONObject(k) ?: continue
                        poses[k] = SlotPose(
                            o.optDouble("a", 45.0).toFloat(),
                            o.optDouble("r", 100.0).toFloat(),
                            o.optInt("s", 100).coerceIn(40, 250),
                        )
                    }
                }
            }
        }
        return Snapshot(
            scalePct = sNum(Cfg.K_FAN_ADV_SCALE, 100, 60, 160),
            iconPct = sNum(Cfg.K_FAN_ADV_ICON, 100, 50, 200),
            rangeDp = sNum(Cfg.K_FAN_ADV_RANGE, 40, 24, 120),
            angleDeg = sNum(Cfg.K_FAN_ADV_ANGLE, 74, 20, 110),
            dirDeg = sNum(Cfg.K_FAN_ADV_DIR, 0, -25, 25),
            gapInPct = sNum(Cfg.K_FAN_ADV_GAP_IN, 24, 0, 80),
            gapOutPct = sNum(Cfg.K_FAN_ADV_GAP_OUT, 24, 0, 80),
            contentIn = runCatching { Cfg.getStrFresh(Cfg.K_FAN_ADV_CONTENT_IN, "pins") }.getOrDefault("pins").let { if (it == "off" || it == "recent") it else "pins" },
            contentOut = runCatching { Cfg.getStrFresh(Cfg.K_FAN_ADV_CONTENT_OUT, "pins") }.getOrDefault("pins").let { if (it == "off" || it == "recent") it else "pins" },
            shiftInDeg = sFloat(Cfg.K_FAN_ADV_SHIFT_IN, 0f, -30f, 30f),
            shiftOutDeg = sFloat(Cfg.K_FAN_ADV_SHIFT_OUT, 0f, -30f, 30f),
            factorInPct = sNum(Cfg.K_FAN_ADV_FACTOR_IN, 100, 40, 160),
            factorOutPct = sNum(Cfg.K_FAN_ADV_FACTOR_OUT, 100, 40, 160),
            iconMulInPct = sNum(Cfg.K_FAN_ADV_ISIZE_IN, 115, 40, 200),
            iconMulOutPct = sNum(Cfg.K_FAN_ADV_ISIZE_OUT, 118, 40, 200),
            originInDp = sNum(Cfg.K_FAN_ADV_ORIGIN_IN, 0, -40, 120),
            originUpDp = sNum(Cfg.K_FAN_ADV_ORIGIN_UP, 0, -40, 120),
            selBoostPct = sNum(Cfg.K_FAN_ADV_SEL_BOOST, 128, 100, 160),
            dimPct = sNum(Cfg.K_FAN_ADV_DIM, 25, 0, 60),
            poses = poses,
        )
    }

    // ---------- 真菜单入口：高级开启时 override Flyme菜单页 的对应参数 ----------

    fun scalePct(): Int = if (enabled()) snapshot().scalePct else Cfg.flyScale()
    fun iconPct(): Int = if (enabled()) snapshot().iconPct else Cfg.iconSize()
    fun rangeDp(): Int = if (enabled()) snapshot().rangeDp else Cfg.flyRange()
    fun angleDeg(): Int = if (enabled()) snapshot().angleDeg else Cfg.flyAngleDeg()
    fun dirDeg(): Int = if (enabled()) snapshot().dirDeg else Cfg.flyDirDeg()
    fun gapInPct(): Int = if (enabled()) snapshot().gapInPct else Cfg.flyGapInPct()
    fun gapOutPct(): Int = if (enabled()) snapshot().gapOutPct else Cfg.flyGapOutPct()
    fun ringContentIn(): String = if (enabled()) snapshot().contentIn else Cfg.flyRingContentIn()
    fun ringContentOut(): String = if (enabled()) snapshot().contentOut else Cfg.flyRingContentOut()

    /** 高级模式下每环槽位数上限：主环最多 8，内最多 6，外最多 8（仍可受用户隐藏限制） */
    fun ringCap(ring: Int, spanDeg: Int): Int {
        if (!enabled()) return Cfg.fanRingCap(ring, spanDeg)
        return ringCap(ring, spanDeg, snapshot(), true)
    }

    /** 当前是否处于「对齐未开启高级」的恢复默认排布模式（使用非高级的环容量与主环列表规则） */
    fun isBaseLayoutMode(): Boolean = Cfg.getInt(K_BASE_LAYOUT, 0) == 1
    const val K_BASE_LAYOUT = "oupao_fan_adv_base_layout"

    fun leaveBaseLayoutModePublic() { leaveBaseLayoutMode() }

    private fun leaveBaseLayoutMode() {
        if (isBaseLayoutMode()) {
            Cfg.save(K_BASE_LAYOUT, false)
        }
    }

    fun ringCap(ring: Int, spanDeg: Int, s: Snapshot, forceAdv: Boolean = true): Int {
        if (!forceAdv || isBaseLayoutMode()) return Cfg.fanRingCap(ring, spanDeg)
        val content = when (ring) {
            1 -> s.contentIn
            2 -> s.contentOut
            else -> "pins"
        }
        if (content == "off") return 0
        return when (ring) {
            1 -> 6
            2 -> 8
            else -> if (spanDeg >= 40) 8 else 6
        }
    }

    /**
     * 单个菜单气泡的统一描述（真机菜单、屏幕试看、高级设置画布三方共用）。
     * key: "0:idx"(主环) / "1:idx"(内环) / "2:idx"(外环)，idx 为该环内序号，n 为该环**实际气泡数量**。
     */
    data class MenuItem(val key: String, val entry: String, val ring: Int, val idx: Int, val n: Int, val fullR: Float)

    /**
     * 唯一菜单排布数据源：根据给定 [s] 快照构建所有真实存在的气泡列表。
     * 三方（真菜单 FlyFanH.show、试看 applyPreviewContent、画布 NativeFanPad）必须全部用这里的结果，
     * 保证每颗图标的 key / ring / idx / n / fullR 一模一样，绝不出现画布与真机位置不符。
     */
    fun buildMenuItems(c: android.content.Context, side: Int, s: Snapshot, forceAdv: Boolean = true): List<MenuItem> {
        val prevSide = Pins.curSide
        if (side == 1 || side == 2) Pins.curSide = side
        try {
            val density = c.resources.displayMetrics.density
            val rMin = FlyFanH.R_MIN_DP * density * (s.scalePct / 100f)
            val rMax = FlyFanH.fanRadiusPx(c, s.scalePct)
            val spanDyn = s.angleDeg
            var mainCap = ringCap(0, spanDyn, s, forceAdv)
            val mainList0 = if (!forceAdv || isBaseLayoutMode()) {
                // 非高级模式（或恢复默认对齐非高级模式）：与 FlyFanH.menuListsFor 非高级分支完全一致
                FlyFanH.pins(c).toMutableList()
            } else {
                val payForFan = Cfg.getBoolRaw(Cfg.K_PAY_ON, true)
                val raw = java.util.ArrayList<String>(Pins.parse(Cfg.fanPins()))
                if (!payForFan) raw.remove("tool#aggregate_payment")
                val hasAgg = raw.contains("tool#aggregate_payment")
                val l = raw.take(7).toMutableList()
                if (hasAgg && !l.contains("tool#aggregate_payment") && l.isNotEmpty()) {
                    l[l.size - 1] = "tool#aggregate_payment"
                }
                val ml = ArrayList<String>()
                ml.add("@more")
                ml.addAll(l)
                ml
            }
            if (spanDyn >= 70 && mainList0.contains("tool#aggregate_payment")) {
                mainCap = maxOf(mainCap, 7)
            }
            val mainList = mainList0.take(mainCap)

            val effInContent: String = if (!forceAdv || isBaseLayoutMode()) Cfg.flyRingContentIn() else s.contentIn
            val effOutContent: String = if (!forceAdv || isBaseLayoutMode()) Cfg.flyRingContentOut() else s.contentOut
            val inSrc = when (effInContent) {
                "off" -> emptyList()
                "recent" -> Pins.recents(c)
                else -> Pins.parse(Cfg.ringPins(1, side))
            }
            val outSrc = when (effOutContent) {
                "off" -> emptyList()
                "recent" -> Pins.recents(c)
                else -> Pins.parse(Cfg.ringPins(2, side))
            }
            val inList = inSrc.take(ringCap(1, spanDyn, s, forceAdv))
            val outList = outSrc.take(ringCap(2, spanDyn, s, forceAdv))

            val out = ArrayList<MenuItem>(inList.size + mainList.size + outList.size)
            for (j in inList.indices) {
                out.add(MenuItem("1:$j", inList[j], 1, j, inList.size, ringBaseRadius(1, rMin, rMax, s)))
            }
            for (j in mainList.indices) {
                out.add(MenuItem("0:$j", mainList[j], 0, j, mainList.size, rMax))
            }
            for (j in outList.indices) {
                out.add(MenuItem("2:$j", outList[j], 2, j, outList.size, ringBaseRadius(2, rMin, rMax, s)))
            }
            return out
        } finally {
            Pins.curSide = prevSide
        }
    }

    /** 环基准满展开半径（未含单个覆盖）：ring 0/1/2 */
    fun ringBaseRadius(ring: Int, rMin: Float, rMax: Float, s: Snapshot): Float {
        return when (ring) {
            1 -> (rMax - rMax * (s.gapInPct / 100f)).coerceAtLeast(rMin)
            2 -> rMax + rMax * (s.gapOutPct / 100f)
            else -> rMax
        }
    }

    /** 环默认起始角（供未覆盖的气泡与画布绘制） */
    fun ringAngle(ring: Int, idx: Int, n: Int, s: Snapshot): Float {
        val factor = when (ring) {
            1 -> s.factorInPct / 100f
            2 -> s.factorOutPct / 100f
            else -> 1f
        }
        val shift = when (ring) {
            1 -> s.shiftInDeg
            2 -> s.shiftOutDeg
            else -> 0f
        }
        val span = s.angleDeg * factor
        val start = 45f - span / 2f + s.dirDeg + shift
        return if (n <= 1) start + span / 2f else start + idx.toFloat() * (span / (n - 1).toFloat())
    }

    /**
     * 计算单个气泡在屏幕上的圆心坐标（真菜单绘制/命中、预览共用）。
     *
     * @param rInstant 动画引擎当前算出的该气泡瞬时半径（未展开完毕时 < targetFullR，用于让手摆气泡也从角里长出来）
     * @param targetFullR 该气泡动画目标满展开半径
     */
    fun computePos(
        c: android.content.Context,
        side: Int,
        poseKey: String,
        ring: Int,
        idx: Int,
        n: Int,
        rInstant: Float,
        targetFullR: Float,
        rMaxFull: Float,
        s: Snapshot,
        out: FloatArray,
    ) {
        val pose = s.poses[poseKey]
        val dm = c.resources.displayMetrics
        val den = dm.density
        val originIn = s.originInDp * den
        val originUp = s.originUpDp * den
        val cx = (if (side == 1) 12f * den + originIn else dm.widthPixels.toFloat() - 12f * den - originIn)
        val cy = dm.heightPixels.toFloat() - 12f * den - originUp

        val curAng: Float
        val curR: Float
        if (pose != null) {
            curAng = pose.angDeg
            // 按动画瞬时半径相对目标满半径的比例缩放 rPct，保证从角落长出来的动画跟手
            val ratio = if (targetFullR > 1f) (rInstant / targetFullR) else 1f
            curR = rMaxFull * (pose.rPct / 100f) * ratio.coerceIn(0f, 1.6f)
        } else {
            curAng = ringAngle(ring, idx, n, s)
            curR = rInstant
        }
        val a = Math.toRadians(curAng.toDouble())
        val dx = (cos(a) * curR).toFloat()
        val dy = (sin(a) * curR).toFloat()
        val rawX = if (side == 1) cx + dx else cx - dx
        val rawY = cy - dy
        // 屏幕可见安全区夹紧：任何角度/半径/圆心偏移组合都不让气泡中心跑出屏幕外（否则既看不见也点不到、画布外也拖不回）
        val margin = FlyFanH.fanIconPx(c, s.iconPct) * 0.5f * sizeMultiplier(ring, poseKey, s) + 6f * den
        val minX = margin
        val maxX = (dm.widthPixels.toFloat() - margin).coerceAtLeast(minX + 1f)
        val minY = margin
        val maxY = (dm.heightPixels.toFloat() - margin).coerceAtLeast(minY + 1f)
        out[0] = rawX.coerceIn(minX, maxX)
        out[1] = rawY.coerceIn(minY, maxY)
    }

    /** 计算某槽位的气泡独立大小倍率（相对 iconPx 的缩放） */
    fun sizeMultiplier(ring: Int, poseKey: String, s: Snapshot): Float {
        s.poses[poseKey]?.let { return it.sizeMul / 100f }
        return when (ring) {
            1 -> s.iconMulInPct / 100f
            2 -> s.iconMulOutPct / 100f
            else -> 1f
        }
    }

    // ---------- 覆盖表读写 ----------

    fun saveSlotPose(poseKey: String, pose: SlotPose?) {
        if (pose != null) leaveBaseLayoutMode()
        val raw = sStr(Cfg.K_FAN_ADV_SLOTS, "")
        val root = runCatching { if (raw.isBlank()) JSONObject() else JSONObject(raw) }.getOrElse { JSONObject() }
        if (pose == null) root.remove(poseKey)
        else root.put(poseKey, JSONObject().put("a", pose.angDeg.toDouble()).put("r", pose.rPct.toDouble()).put("s", pose.sizeMul))
        Cfg.saveStr(Cfg.K_FAN_ADV_SLOTS, root.toString())
        invalidate()
    }

    fun clearSlotPoses() {
        Cfg.saveStr(Cfg.K_FAN_ADV_SLOTS, "{}")
        invalidate()
    }

    /**
     * 以「未开启高级设置」时的实际生效参数生成高级快照：
     * 所有参数直接读取 Flyme菜单页常规项（flyScale / iconSize / flyRange / flyAngleDeg / flyDirDeg /
     * flyGapInPct / flyGapOutPct / flyRingContentIn / flyRingContentOut），关闭高级的内/外环倍率与偏转，
     * 并清空全部单颗位置覆盖 —— 排布、半径、角度、图标大小与不开高级时完全一致。
     */
    fun baseConfigSnapshot(): Snapshot {
        val prevPinsSide = Pins.curSide
        return Snapshot(
            scalePct = Cfg.flyScale(),
            iconPct = Cfg.iconSize(),
            rangeDp = Cfg.flyRange(),
            angleDeg = Cfg.flyAngleDeg(),
            dirDeg = Cfg.flyDirDeg(),
            gapInPct = Cfg.flyGapInPct(),
            gapOutPct = Cfg.flyGapOutPct(),
            contentIn = Cfg.flyRingContentIn(),
            contentOut = Cfg.flyRingContentOut(),
            shiftInDeg = 0f,
            shiftOutDeg = 0f,
            factorInPct = 100,
            factorOutPct = 100,
            // 非高级绘制已用 iconScaleOf 按半径缩放图标（内环小外环大），高级在此基础上不再额外乘倍率
            iconMulInPct = 100,
            iconMulOutPct = 100,
            originInDp = 0,
            originUpDp = 0,
            selBoostPct = 128,
            dimPct = 25,
            poses = emptyMap(),
        )
    }

    /** 恢复为「未开启高级设置」时的状态（写入全部高级参数并清空单颗位置覆盖） */
    fun resetToCurrentBaseConfig() {
        val s = baseConfigSnapshot()
        fun setNum(k: String, v: Any) { Cfg.saveStr(k, v.toString()) }
        setNum(Cfg.K_FAN_ADV_SCALE, s.scalePct)
        setNum(Cfg.K_FAN_ADV_ICON, s.iconPct)
        setNum(Cfg.K_FAN_ADV_RANGE, s.rangeDp)
        setNum(Cfg.K_FAN_ADV_ANGLE, s.angleDeg)
        setNum(Cfg.K_FAN_ADV_DIR, s.dirDeg)
        setNum(Cfg.K_FAN_ADV_GAP_IN, s.gapInPct)
        setNum(Cfg.K_FAN_ADV_GAP_OUT, s.gapOutPct)
        setNum(Cfg.K_FAN_ADV_CONTENT_IN, s.contentIn)
        setNum(Cfg.K_FAN_ADV_CONTENT_OUT, s.contentOut)
        setNum(Cfg.K_FAN_ADV_SHIFT_IN, 0)
        setNum(Cfg.K_FAN_ADV_SHIFT_OUT, 0)
        setNum(Cfg.K_FAN_ADV_FACTOR_IN, 100)
        setNum(Cfg.K_FAN_ADV_FACTOR_OUT, 100)
        setNum(Cfg.K_FAN_ADV_ISIZE_IN, 100)
        setNum(Cfg.K_FAN_ADV_ISIZE_OUT, 100)
        setNum(Cfg.K_FAN_ADV_ORIGIN_IN, 0)
        setNum(Cfg.K_FAN_ADV_ORIGIN_UP, 0)
        setNum(Cfg.K_FAN_ADV_SEL_BOOST, 128)
        setNum(Cfg.K_FAN_ADV_DIM, 25)
        Cfg.saveStr(Cfg.K_FAN_ADV_SLOTS, "{}")
        Cfg.save(K_BASE_LAYOUT, true)
        invalidate()
    }
}

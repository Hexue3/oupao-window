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

    fun withField(s: Snapshot, key: String, v: Int): Snapshot = when (key) {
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

    fun withContent(s: Snapshot, ring: Int, content: String): Snapshot =
        if (ring == 1) s.copy(contentIn = content) else s.copy(contentOut = content)

    fun loadSnapshot(basePoses: Map<String, SlotPose>? = null): Snapshot {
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

    /** 高级模式下每环槽位数上限：主环最多 8，内/外最多 8（仍可受摆不下或用户隐藏限制） */
    fun ringCap(ring: Int, spanDeg: Int): Int {
        if (!enabled()) return Cfg.fanRingCap(ring, spanDeg)
        val content = when (ring) {
            1 -> ringContentIn()
            2 -> ringContentOut()
            else -> "pins"
        }
        if (content == "off") return 0
        return when (ring) {
            1 -> 6
            2 -> 8
            else -> if (spanDeg >= 40) 8 else 6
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

    // ---------- 布局模板 ----------

    /** 应用布局模板：写入高级参数并清空单气泡覆盖（模板本身就是一套完整起点） */
    fun applyTemplate(name: String) {
        fun setNum(k: String, v: Any) { Cfg.saveStr(k, v.toString()) }
        when (name) {
            "compact" -> {
                // 拇指紧凑：半径缩小，气泡聚在拇指最容易够到的地方，张角收窄
                setNum(Cfg.K_FAN_ADV_SCALE, 82); setNum(Cfg.K_FAN_ADV_ICON, 92)
                setNum(Cfg.K_FAN_ADV_ANGLE, 52); setNum(Cfg.K_FAN_ADV_DIR, -4)
                setNum(Cfg.K_FAN_ADV_GAP_IN, 26); setNum(Cfg.K_FAN_ADV_GAP_OUT, 24)
                setNum(Cfg.K_FAN_ADV_ORIGIN_IN, 14); setNum(Cfg.K_FAN_ADV_ORIGIN_UP, 18)
                setNum(Cfg.K_FAN_ADV_SHIFT_IN, 0); setNum(Cfg.K_FAN_ADV_SHIFT_OUT, 0)
                setNum(Cfg.K_FAN_ADV_FACTOR_IN, 100); setNum(Cfg.K_FAN_ADV_FACTOR_OUT, 100)
            }
            "wide" -> {
                // 大屏环抱：大半径宽弧，内缩让出屏幕边缘，适合大屏双手
                setNum(Cfg.K_FAN_ADV_SCALE, 132); setNum(Cfg.K_FAN_ADV_ICON, 100)
                setNum(Cfg.K_FAN_ADV_ANGLE, 92); setNum(Cfg.K_FAN_ADV_DIR, 0)
                setNum(Cfg.K_FAN_ADV_GAP_IN, 26); setNum(Cfg.K_FAN_ADV_GAP_OUT, 22)
                setNum(Cfg.K_FAN_ADV_ORIGIN_IN, 24); setNum(Cfg.K_FAN_ADV_ORIGIN_UP, 10)
                setNum(Cfg.K_FAN_ADV_SHIFT_IN, 0); setNum(Cfg.K_FAN_ADV_SHIFT_OUT, 0)
                setNum(Cfg.K_FAN_ADV_FACTOR_IN, 100); setNum(Cfg.K_FAN_ADV_FACTOR_OUT, 100)
            }
            "ladder" -> {
                // 阶梯错层：内/外环各自偏转形成错落阶梯，常用 App 分散互不遮挡
                setNum(Cfg.K_FAN_ADV_SCALE, 110); setNum(Cfg.K_FAN_ADV_ICON, 100)
                setNum(Cfg.K_FAN_ADV_ANGLE, 80); setNum(Cfg.K_FAN_ADV_DIR, 0)
                setNum(Cfg.K_FAN_ADV_GAP_IN, 30); setNum(Cfg.K_FAN_ADV_GAP_OUT, 28)
                setNum(Cfg.K_FAN_ADV_ORIGIN_IN, 0); setNum(Cfg.K_FAN_ADV_ORIGIN_UP, 0)
                setNum(Cfg.K_FAN_ADV_SHIFT_IN, 10); setNum(Cfg.K_FAN_ADV_SHIFT_OUT, -8)
                setNum(Cfg.K_FAN_ADV_FACTOR_IN, 75); setNum(Cfg.K_FAN_ADV_FACTOR_OUT, 125)
            }
            "trumpet" -> {
                // 喇叭外扩：越往外越张开，外环广撒网、内环集中，适合高频放内环
                setNum(Cfg.K_FAN_ADV_SCALE, 108); setNum(Cfg.K_FAN_ADV_ICON, 96)
                setNum(Cfg.K_FAN_ADV_ANGLE, 68); setNum(Cfg.K_FAN_ADV_DIR, 0)
                setNum(Cfg.K_FAN_ADV_GAP_IN, 28); setNum(Cfg.K_FAN_ADV_GAP_OUT, 30)
                setNum(Cfg.K_FAN_ADV_ORIGIN_IN, 0); setNum(Cfg.K_FAN_ADV_ORIGIN_UP, 0)
                setNum(Cfg.K_FAN_ADV_SHIFT_IN, -4); setNum(Cfg.K_FAN_ADV_SHIFT_OUT, 4)
                setNum(Cfg.K_FAN_ADV_FACTOR_IN, 65); setNum(Cfg.K_FAN_ADV_FACTOR_OUT, 135)
            }
            else -> {
                // classic：经典默认（仍走高级面板管理）
                setNum(Cfg.K_FAN_ADV_SCALE, 100); setNum(Cfg.K_FAN_ADV_ICON, 100)
                setNum(Cfg.K_FAN_ADV_ANGLE, 74); setNum(Cfg.K_FAN_ADV_DIR, 0)
                setNum(Cfg.K_FAN_ADV_GAP_IN, 24); setNum(Cfg.K_FAN_ADV_GAP_OUT, 24)
                setNum(Cfg.K_FAN_ADV_ORIGIN_IN, 0); setNum(Cfg.K_FAN_ADV_ORIGIN_UP, 0)
                setNum(Cfg.K_FAN_ADV_SHIFT_IN, 0); setNum(Cfg.K_FAN_ADV_SHIFT_OUT, 0)
                setNum(Cfg.K_FAN_ADV_FACTOR_IN, 100); setNum(Cfg.K_FAN_ADV_FACTOR_OUT, 100)
                setNum(Cfg.K_FAN_ADV_ISIZE_IN, 115); setNum(Cfg.K_FAN_ADV_ISIZE_OUT, 118)
            }
        }
        clearSlotPoses()
    }
}

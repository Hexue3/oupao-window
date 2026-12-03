package com.oupao.wiz

/** CapR（截图/任务缓存，环形 8 槽） */
class CapR {
    companion object {
        const val N: Int = 8

        @JvmField
        var sCap: Array<Any?>? = null

        @JvmField
        var sLast: Int = 0

        @JvmField
        var sRect: Array<android.graphics.Rect?>? = null

        @JvmField
        var sTask: Array<Any?>? = null

        @JvmStatic
        fun byTid(p4: Int): Any? {
            init()
            var v0_0 = 0
            while (v0_0 < 8) {
                val v1_2 = sCap!![v0_0]
                if (v1_2 != null) {
                    val v2_0 = sTask!![v0_0]
                    if (v2_0 != null && Win.taskId(v2_0) == p4) {
                        return v1_2
                    }
                }
                v0_0++
            }
            return null
        }

        @JvmStatic
        private fun idx(p3: Any?): Int {
            init()
            var v0_0 = 0
            while (v0_0 < 8) {
                if (sCap!![v0_0] !== p3) {
                    v0_0++
                } else {
                    return v0_0
                }
            }
            return -1
        }

        @JvmStatic
        private fun init() {
            if (sCap == null) {
                val v0_3 = arrayOfNulls<Any>(8)
                sCap = v0_3
                val v0_5 = arrayOfNulls<Any>(8)
                sTask = v0_5
                val v0_7 = arrayOfNulls<android.graphics.Rect>(8)
                sRect = v0_7
                sLast = -1
            }
            return
        }

        @JvmStatic
        fun newestCap(): Any? {
            val v0_0 = newestIdx()
            return if (v0_0 < 0) null else sCap!![v0_0]
        }

        @JvmStatic
        fun newestIdx(): Int {
            init()
            var v0_0 = sLast
            var v1 = 0
            while (v1 < 8) {
                if (v0_0 < 0) {
                    v0_0 = 7
                }
                if (sCap!![v0_0] == null) {
                    v0_0--
                    v1++
                } else {
                    return v0_0
                }
            }
            return -1
        }

        @JvmStatic
        fun newestRect(): android.graphics.Rect? {
            val v0_0 = newestIdx()
            if (v0_0 >= 0) {
                val v1_1 = sRect!![v0_0]
                if (v1_1 is android.graphics.Rect) {
                    return v1_1
                }
            }
            return null
        }

        @JvmStatic
        fun newestTask(): Any? {
            val v0_0 = newestIdx()
            return if (v0_0 < 0) null else sTask!![v0_0]
        }

        @JvmStatic
        fun put(p3: Any?, p4: Any?, p5: Any?) {
            if (p3 != null) {
                init()
                var v0_0 = idx(p3)
                if (v0_0 < 0) {
                    v0_0 = (sLast + 1) and 7
                }
                sLast = v0_0
                sCap!![v0_0] = p3
                sTask!![v0_0] = p4
                sRect!![v0_0] = p5 as? android.graphics.Rect
            }
            return
        }

        @JvmStatic
        fun rect(p2: Any?): android.graphics.Rect? {
            val v0_0 = idx(p2)
            if (v0_0 >= 0) {
                val v1_1 = sRect!![v0_0]
                if (v1_1 is android.graphics.Rect) {
                    return v1_1
                }
            }
            return null
        }

        @JvmStatic
        fun remove(p3: Any?) {
            val v0 = idx(p3)
            if (v0 >= 0) {
                sCap!![v0] = null
                sTask!![v0] = null
                sRect!![v0] = null
            }
            return
        }

        @JvmStatic
        fun task(p2: Any?): Any? {
            val v0_0 = idx(p2)
            return if (v0_0 < 0) null else sTask!![v0_0]
        }
    }
}

package com.oupao.wiz.ocrkit

/**
 * Actions offered by the long-press capsule for one captured frame.
 * Each action is either always available (recognize the screen again) or offered only
 * when the local probe actually found that kind of content in the screenshot.
 */
internal enum class BubbleAction(val glyph: String, val label: String, val color: Int,
                                val icon: String) {
    CAPTURE("屏", "识屏", 0xFF2F7BF6.toInt(), "ic_ocr_screen"),
    IMAGE("图", "保存图片", 0xFFFF6B8A.toInt(), "ic_ocr_pic"),
    QR("码", "二维码", 0xFFFFB020.toInt(), "ic_ocr_code"),
    TEXT("文", "分词文本", 0xFF4A90E2.toInt(), "ic_ocr_participle"),
    VIDEO("▶", "视频", 0xFF0FB5A0.toInt(), "ic_ocr_movie"),
    MUSIC("♪", "听歌识曲", 0xFF7C5CFF.toInt(), "ic_ocr_music"),
}

/** What the local probe found in the current frame; drives the visible buttons. */
internal data class BubbleActions(
    val images: Int = 0,
    val codes: Int = 0,
    val text: Int = 0,
    val video: Boolean = false,
    val music: Boolean = false,
    /** The stock picker only offers its picture entry when a picture itself is pressed. */
    val imageAtPress: Boolean = false,
    /** The participle entry belongs to the pressed text segment, not any text on screen. */
    val textAtPress: Boolean = false,
) {
    fun offers(action: BubbleAction): Boolean = when (action) {
        BubbleAction.CAPTURE -> true
        BubbleAction.IMAGE -> images > 0 && imageAtPress
        BubbleAction.QR -> codes > 0
        BubbleAction.TEXT -> text > 0 && textAtPress
        BubbleAction.VIDEO -> video
        BubbleAction.MUSIC -> music
    }
}

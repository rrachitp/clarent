package dev.rrachitp.mtl.ml.typeset

import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.ocr.TextBlock

/** What a text is on the page. */
enum class TextRole { DIALOGUE, CAPTION, SOUND_EFFECT }

/**
 * Tells sound effects from captions. The detector puts both in one class (text outside bubbles, ADR 0009), so the words decide:
 * Japanese effects are short and written in kana only; Chinese ones are a few characters made for sounds. When in doubt it is a
 * caption, because a caption that stays untranslated is the worse mistake.
 */
object SoundEffects {
    private const val MAX_KANA = 8
    private const val MAX_HAN = 6

    /** Ends of kana-only sentences that are speech, not sound. */
    private val speech = listOf("です", "ます", "ない", "たい", "だよ", "だね", "かな", "よね", "って", "から", "まで", "ください", "した", "して", "なの", "のに")
    private val sounds =
        "砰轰嘭咚哗啪嗖唰咔嚓嗒哒吱嘎咣当啷哐噗呼嗡隆咕噜滴答叮铃咯吧嗤刷飕嘶轟嘩噠噹鏘噗嚕鈴錚颯淅沥瀝啦啪嘣鏗鏘喵汪咩哞哔嗶咻乓乒扑撲啵喀砸蹦噔锵嘀铛鐺隆".toSet()

    fun roleOf(block: TextBlock): TextRole = when {
        block.kind == TextKind.DIALOGUE -> TextRole.DIALOGUE
        isSoundEffect(block.text) -> TextRole.SOUND_EFFECT
        else -> TextRole.CAPTION
    }

    fun isSoundEffect(text: String): Boolean {
        val s = text.filter { it.isLetter() || it == 'ー' || it == '々' }
        if (s.isEmpty()) return false
        val kana = s.all { it in '\u3041'..'\u309F' || it in '\u30A0'..'\u30FF' || it in '\uFF66'..'\uFF9F' }
        if (kana) return s.length <= MAX_KANA && (s.any { it in '\u30A1'..'\u30FA' } || s.length <= 5) && speech.none { s.endsWith(it) }
        return s.length <= MAX_HAN && s.all { it in sounds || it == '々' }
    }
}

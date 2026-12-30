// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai.gector

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import android.widget.TextView
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.translation.canTranslate
import helium314.keyboard.latin.utils.prefs
import java.util.Locale

class LiveGrammar(private val ime: LatinIME) {
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0L
    private var chip: TextView? = null
    private var running = false
    private fun enabled() = ime.prefs().getBoolean(GectorModels.LIVE, false) &&
        GectorModels.enabled(ime) && ime.isInputViewShown &&
        canTranslate(ime.currentInputEditorInfo, Settings.getValues().mIncognitoModeEnabled)

    fun clear() {
        generation++
        handler.removeCallbacksAndMessages(null)
        chip?.let { (it.parent as? LinearLayout)?.removeView(it) }
        chip = null
        if (running) GectorEngine.cancelLive()
        running = false
    }

    private data class Snapshot(val connection: InputConnection, val end: Int, val text: String)
    private fun snapshot(): Snapshot? {
        if (!enabled()) return null
        val ic = ime.currentInputConnection ?: return null
        val value = ic.getExtractedText(ExtractedTextRequest().apply {
            hintMaxChars = 256
            hintMaxLines = 2
        }, 0) ?: return null
        val end = value.selectionEnd
        if (end < 0 || end != value.selectionStart || value.startOffset < 0) return null
        val before = ic.getTextBeforeCursor(181, 0)?.toString() ?: return null
        val line = before.substringAfterLast('\n').substringAfterLast('\r')
        if (line.length !in 5..180 || line.count { it.isLetter() } < 4 ||
            line.none { it.isWhitespace() } || ic.getTextAfterCursor(1, 0)?.isEmpty() != true) return null
        if (end < line.length || value.text?.length != end ||
            value.text?.subSequence(end - line.length, end)?.toString() != line) return null
        return Snapshot(ic, value.startOffset + end, line)
    }

    fun changed(strip: SuggestionStripView?, locale: Locale) {
        clear()
        if (strip == null || !enabled()) return
        val ticket = generation
        handler.postDelayed({
            if (ticket != generation || !strip.isShown) return@postDelayed
            val original = snapshot() ?: return@postDelayed
            val source = original.text.trimEnd()
            if (source.none { it.isWhitespace() }) return@postDelayed
            running = true
            GectorEngine.generate(ime, source, locale, live = true) { result, _ ->
                if (ticket != generation) return@generate
                running = false
                if (result.isNullOrBlank() || result == source || !strip.isShown ||
                    snapshot() != original) return@generate
                val wrapper = strip.findViewById<LinearLayout>(R.id.suggestions_strip_wrapper) ?: return@generate
                val middle = strip.findViewById<View>(R.id.suggestions_middle_container) ?: return@generate
                if (middle.parent !== wrapper) return@generate
                val corrected = result + original.text.substring(source.length)
                val at = source.commonPrefixWith(result).length
                val start = result.lastIndexOf(' ', (at - 1).coerceAtLeast(0)) + 1
                val button = TextView(strip.context).apply {
                    text = "✓ " + result.substring(start).ifBlank { result }
                    contentDescription = result
                    setSingleLine()
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = android.view.Gravity.CENTER
                    setTextColor(Settings.getValues().mColors.get(ColorType.KEY_TEXT))
                    setOnClickListener {
                        if (ticket != generation || !isShown || snapshot() != original) {
                            clear()
                            return@setOnClickListener
                        }
                        val ic = original.connection
                        val from = original.end - original.text.length
                        // Compose editors may defer selection changes until endBatchEdit.
                        // Validate the original before selecting, then queue both edits together.
                        ime.finishInputForTranslation()
                        if (ticket != generation || snapshot() != original) {
                            clear()
                            return@setOnClickListener
                        }
                        ic.beginBatchEdit()
                        val applied = try {
                            if (!ic.finishComposingText() || !ic.setSelection(from, original.end)) {
                                false
                            } else if (!ic.commitText(corrected, 1)) {
                                ic.setSelection(original.end, original.end)
                                false
                            } else true
                        } finally {
                            ic.endBatchEdit()
                        }
                        if (applied) {
                            clear()
                            if (ime.currentInputConnection === ic) {
                                ime.resetAfterGrammar(from + corrected.length)
                            }
                        } else {
                            android.widget.Toast.makeText(ime, R.string.gector_failed,
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                chip = button
                wrapper.addView(button, wrapper.indexOfChild(middle),
                    LinearLayout.LayoutParams((wrapper.width / 3).coerceAtLeast(1), LinearLayout.LayoutParams.MATCH_PARENT))
            }
        }, 850L)
    }
}

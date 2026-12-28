// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.ClipDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.dpToPx
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A separate, optional sticker row that never replaces the normal suggestion strip. */
class TextStickerStrip(
    context: Context, private val ime: LatinIME, private val suggestionStrip: SuggestionStripView?
) : LinearLayout(context) {
    private data class Snapshot(
        val connection: InputConnection, val editor: EditorInfo,
        val before: String, val phrase: TextStickerPhrase
    )
    private data class Undo(
        val connection: InputConnection, val editor: EditorInfo,
        val before: String, val suffix: String
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var refresh: Job? = null
    private var render: Job? = null
    private var generation = 0
    private var pendingTrigger = false
    private var selectionCollapsed = true
    private var current: Snapshot? = null
    private var dismissed: String? = null
    private var undo: Undo? = null
    private var sending = false
    private var galleryOpen = false
    private var previousSpace = false

    private val colors get() = Settings.getValues().mColors
    private val items = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(items, android.widget.FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val close = TextView(context).apply {
        text = "×"
        textSize = 24f
        gravity = Gravity.CENTER
        contentDescription = context.getString(R.string.text_stickers_close)
        isClickable = true
        isFocusable = true
        setOnClickListener { dismiss() }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(4.dpToPx(resources), 2.dpToPx(resources), 4.dpToPx(resources), 2.dpToPx(resources))
        addView(close, LayoutParams(40.dpToPx(resources), 40.dpToPx(resources)))
        addView(scroll, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        visibility = GONE
    }

    private fun enabled(): Boolean =
        context.prefs().getBoolean(Settings.PREF_TEXT_STICKERS, Defaults.PREF_TEXT_STICKERS)

    private fun permitted(): Boolean {
        if (!enabled() || !isAttachedToWindow || !ime.isInputViewShown || suggestionStrip?.isShown != true ||
            !KeyboardSwitcher.getInstance().canShowTextStickerStrip() ||
            Settings.getValues().mIncognitoModeEnabled ||
            context.prefs().getBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false)) return false
        val info = ime.currentInputEditorInfo ?: return false
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0 ||
            (info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0 ||
            (info.imeOptions and EditorInfo.IME_MASK_ACTION) in setOf(EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_GO)) return false
        return (info.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (info.inputType and InputType.TYPE_MASK_VARIATION) in setOf(
                InputType.TYPE_TEXT_VARIATION_NORMAL, InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE, InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
            ) && supportedMime(info) != null
    }

    private fun supportedMime(info: EditorInfo): String? {
        val types = EditorInfoCompat.getContentMimeTypes(info)
        return listOf("image/webp.wasticker", "image/webp", "image/png")
            .firstOrNull { mime -> types.any { ClipDescription.compareMimeTypes(mime, it) } }
    }

    /** Called after input has actually been applied. No editor read on ordinary idle keystrokes. */
    fun onCodeInput(codePoint: Int) {
        val space = codePoint == ' '.code
        val trigger = isStickerPunctuation(codePoint) || (space && (previousSpace || current != null || pendingTrigger))
        previousSpace = space
        requestRefresh(trigger)
    }

    fun onTextInput(text: String?) {
        previousSpace = false
        requestRefresh(text?.trimEnd(' ', '\t')?.lastOrNull()?.let {
            isStickerPunctuation(it.code)
        } == true)
    }

    fun onSelectionChanged(collapsed: Boolean) {
        selectionCollapsed = collapsed
        if (!collapsed) reset() else requestRefresh(false)
    }

    private fun requestRefresh(trigger: Boolean) {
        if (!trigger && !pendingTrigger && current == null && undo == null) return
        if (!selectionCollapsed || !permitted()) {
            reset()
            return
        }
        if (sending) return
        pendingTrigger = pendingTrigger || trigger
        refresh?.cancel()
        refresh = scope.launch {
            delay(160)
            val allowNew = pendingTrigger
            pendingTrigger = false
            update(allowNew)
        }
    }

    private fun readBefore(connection: InputConnection): String? = runCatching {
        if (!connection.getSelectedText(0).isNullOrEmpty() ||
            connection.getTextAfterCursor(1, 0)?.isEmpty() != true) null
        else connection.getTextBeforeCursor(TEXT_STICKER_CONTEXT_LIMIT, 0)?.toString()
    }.getOrNull()

    private fun capture(): Snapshot? {
        if (!selectionCollapsed || !permitted()) return null
        val connection = ime.currentInputConnection ?: return null
        val editor = ime.currentInputEditorInfo ?: return null
        val before = readBefore(connection) ?: return null
        val phrase = textStickerPhrase(before) ?: return null
        return Snapshot(connection, editor, before, phrase)
    }

    private fun same(a: Snapshot, b: Snapshot?): Boolean =
        b != null && a.connection === b.connection && a.editor === b.editor && a.before == b.before

    private fun matches(snapshot: Snapshot): Boolean =
        selectionCollapsed && permitted() && ime.currentInputConnection === snapshot.connection &&
            ime.currentInputEditorInfo === snapshot.editor && readBefore(snapshot.connection) == snapshot.before

    private fun undoMatches(value: Undo): Boolean =
        permitted() && selectionCollapsed && ime.currentInputConnection === value.connection &&
            ime.currentInputEditorInfo === value.editor && readBefore(value.connection) == value.before

    private fun update(allowNew: Boolean) {
        if (sending) return
        undo?.let {
            if (undoMatches(it)) return
            undo = null
            hide()
        }
        val snapshot = capture()
        if (snapshot == null) {
            dismissed = null
            hide()
            return
        }
        if (current?.let { same(it, snapshot) } == true) return
        if (!allowNew || dismissed == snapshot.phrase.text) {
            hide()
            return
        }

        hide()
        dismissed = null
        current = snapshot
        updateStickerButton()
    }

    private fun updateStickerButton() {
        val action: (() -> Unit)? = if (current != null) ({ toggleGallery() }) else null
        suggestionStrip?.setTextStickerAction(action, galleryOpen)
    }

    private fun toggleGallery() {
        val snapshot = current ?: return
        if (!matches(snapshot)) {
            hide()
            return
        }
        if (galleryOpen) {
            dismiss()
            return
        }
        // Nothing is rendered until the user taps the action in the suggestion strip.
        galleryOpen = true
        updateStickerButton()
        styleClose()
        val loading = TextView(context).apply {
            text = context.getString(R.string.text_stickers_loading)
            setTextColor(colors.get(ColorType.KEY_TEXT))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8.dpToPx(resources), 0, 8.dpToPx(resources), 0)
        }
        items.addView(loading, LayoutParams(LayoutParams.WRAP_CONTENT, 82.dpToPx(resources)))
        visibility = VISIBLE
        val token = generation
        render = scope.launch {
            try {
                for (style in 0 until TEXT_STICKER_STYLE_COUNT) {
                    val bitmap = withContext(Dispatchers.Default) {
                        TextStickerRenderer.render(context, snapshot.phrase.text, style, 256)
                    }
                    if (token != generation || !galleryOpen || !matches(snapshot)) {
                        bitmap.recycle()
                        if (token == generation) hide()
                        return@launch
                    }
                    if (style == 0) items.removeView(loading)
                    items.addView(ImageView(context).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageBitmap(bitmap)
                        contentDescription = context.getString(R.string.text_stickers_send, style + 1)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { send(snapshot, token, style) }
                    }, LayoutParams(82.dpToPx(resources), 82.dpToPx(resources)).apply { marginEnd = 4.dpToPx(resources) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (token == generation) {
                    collapseGallery()
                    updateStickerButton()
                    Toast.makeText(context, R.string.emoji_kitchen_load_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun styleClose() {
        close.setTextColor(colors.get(ColorType.KEY_TEXT))
        close.background = GradientDrawable().apply {
            setColor(this@TextStickerStrip.colors.get(ColorType.ACTION_KEY_BACKGROUND))
            alpha = 110
            cornerRadius = 14.dpToPx(resources).toFloat()
        }
    }

    private fun collapseGallery() {
        generation++
        render?.cancel()
        render = null
        galleryOpen = false
        sending = false
        items.removeAllViews()
        scroll.scrollTo(0, 0)
        visibility = GONE
    }

    private fun hide() {
        current = null
        collapseGallery()
        updateStickerButton()
    }

    fun dismiss() {
        undo = null
        refresh?.cancel()
        pendingTrigger = false
        val snapshot = current
        if (snapshot != null && matches(snapshot)) {
            // Close the gallery but keep the button available for the same sentence.
            collapseGallery()
            updateStickerButton()
        } else {
            hide()
        }
    }

    fun reset() {
        previousSpace = false
        refresh?.cancel()
        pendingTrigger = false
        dismissed = null
        undo = null
        hide()
    }

    fun startEditor() {
        reset()
        selectionCollapsed = true
    }

    fun dispose() {
        reset()
        scope.cancel()
    }

    private fun send(snapshot: Snapshot, token: Int, style: Int) {
        if (sending || token != generation || !matches(snapshot)) return
        val mime = supportedMime(snapshot.editor) ?: return
        sending = true
        refresh?.cancel()
        render?.cancel()
        pendingTrigger = false
        scope.launch {
            var file: File? = null
            var committed = false
            try {
                withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "text_stickers").apply { mkdirs() }
                    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                    dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
                    val png = mime == "image/png"
                    val out = File.createTempFile("text_sticker_", if (png) ".png" else ".webp", dir)
                    file = out
                    val bitmap = TextStickerRenderer.render(context, snapshot.phrase.text, style)
                    try {
                        out.outputStream().use {
                            @Suppress("DEPRECATION")
                            val format = if (png) Bitmap.CompressFormat.PNG
                            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSLESS
                            else Bitmap.CompressFormat.WEBP
                            check(bitmap.compress(format, 100, it))
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                val out = file ?: return@launch
                if (token != generation || !matches(snapshot)) return@launch
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
                committed = ime.commitKlipyContent(uri, context.getString(R.string.text_stickers_title), mime)
                if (!committed || token != generation) return@launch
                // Do not touch text unless this exact editor and suffix are still unchanged.
                var restore: Undo? = null
                if (matches(snapshot) &&
                    snapshot.connection.deleteSurroundingText(snapshot.phrase.suffix.length, 0)) {
                    val expected = snapshot.before.dropLast(snapshot.phrase.suffix.length)
                    val after = readBefore(snapshot.connection)
                    if (after != null && (after == expected ||
                            (snapshot.before.length == TEXT_STICKER_CONTEXT_LIMIT && after.endsWith(expected)))) {
                        restore = Undo(snapshot.connection, snapshot.editor, after, snapshot.phrase.suffix)
                    }
                }
                hide()
                if (restore != null && undoMatches(restore)) showUndo(restore)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (token == generation) Toast.makeText(context, R.string.emoji_kitchen_load_error, Toast.LENGTH_SHORT).show()
            } finally {
                if (!committed) file?.delete()
                if (token == generation) {
                    sending = false
                    requestRefresh(false)
                }
            }
        }
    }

    private fun showUndo(value: Undo) {
        undo = value
        styleClose()
        items.addView(TextView(context).apply {
            text = context.getString(R.string.text_stickers_undo)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(colors.get(ColorType.KEY_TEXT))
            setPadding(12.dpToPx(resources), 0, 12.dpToPx(resources), 0)
            minHeight = 40.dpToPx(resources)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (undo === value && undoMatches(value)) {
                    reset()
                    dismissed = textStickerPhrase(value.suffix)?.text
                    value.connection.commitText(value.suffix, 1)
                } else reset()
            }
        })
        visibility = VISIBLE
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }
}

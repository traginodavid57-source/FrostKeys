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
import helium314.keyboard.latin.utils.dpToPx
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Automatic sticker suggestions above the existing emoji grid. Emoji keys always type normally. */
class LocalEmojiMixerView(context: Context, private val ime: LatinIME) : LinearLayout(context) {
    private data class Snapshot(
        val connection: InputConnection,
        val editor: EditorInfo,
        val suffix: EmojiKitchenSuffix,
        val mode: String
    )

    private data class Preview(val bitmap: Bitmap, val online: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var refreshJob: Job? = null
    private var renderJob: Job? = null
    private var generation = 0
    private var current: Snapshot? = null
    private var sending = false
    private var selectionCollapsed = true
    private var disposed = false
    private var mode = readMode()
    private val colors get() = Settings.getValues().mColors
    private val previews = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val previewScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        visibility = GONE
        addView(previews, android.widget.FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    init {
        orientation = VERTICAL
        buildPanel()
    }

    private fun readMode(): String = runCatching {
        context.prefs().getString(Settings.PREF_EMOJI_KITCHEN_MODE, Defaults.PREF_EMOJI_KITCHEN_MODE)
    }.getOrNull()?.takeIf { it == "online" || it == "offline" || it == "off" } ?: Defaults.PREF_EMOJI_KITCHEN_MODE

    private fun permitted(): Boolean {
        val info = ime.currentInputEditorInfo ?: return false
        if (Settings.getValues().mIncognitoModeEnabled ||
            info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return false
        val type = info.inputType
        return (type and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (type and InputType.TYPE_MASK_VARIATION) in setOf(
                InputType.TYPE_TEXT_VARIATION_NORMAL,
                InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
            )
    }

    private fun supportedMime(): String? {
        val info = ime.currentInputEditorInfo ?: return null
        val supported = EditorInfoCompat.getContentMimeTypes(info)
        fun accepts(mime: String) = supported.any { ClipDescription.compareMimeTypes(mime, it) }
        return when {
            accepts("image/webp.wasticker") -> "image/webp.wasticker"
            accepts("image/webp") -> "image/webp"
            accepts("image/png") -> "image/png"
            else -> null
        }
    }

    private fun button(label: CharSequence, checked: Boolean = false, action: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(colors.get(ColorType.KEY_TEXT))
        setPadding(5.dpToPx(resources), 0, 5.dpToPx(resources), 0)
        minHeight = 36.dpToPx(resources)
        background = GradientDrawable().apply {
            setColor(this@LocalEmojiMixerView.colors.get(ColorType.ACTION_KEY_BACKGROUND))
            cornerRadius = 14.dpToPx(resources).toFloat()
            alpha = if (checked) 170 else 60
        }
        isSelected = checked
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun note(label: CharSequence) = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(colors.get(ColorType.KEY_TEXT))
        setPadding(6.dpToPx(resources), 3.dpToPx(resources), 6.dpToPx(resources), 3.dpToPx(resources))
    }

    private fun buildPanel() {
        removeAllViews()
        if (!permitted() || supportedMime() == null) {
            visibility = GONE
            return
        }
        visibility = VISIBLE
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(note(context.getString(R.string.emoji_kitchen_title)),
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        for ((key, label) in listOf(
            "offline" to R.string.emoji_kitchen_mode_offline,
            "online" to R.string.emoji_kitchen_mode_online,
            "off" to R.string.emoji_kitchen_mode_off
        )) {
            header.addView(button(context.getString(label), key == mode) { changeMode(key) },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = 3.dpToPx(resources)
                })
        }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(previewScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun changeMode(value: String) {
        if (!permitted() || mode == value) return
        // Choosing Online explicitly enables requests for catalog images related to the typed emojis.
        context.prefs().edit().putString(Settings.PREF_EMOJI_KITCHEN_MODE, value).apply()
        mode = value
        clearSuggestions()
        buildPanel()
        requestRefresh()
    }

    private fun clearSuggestions() {
        generation++
        renderJob?.cancel()
        renderJob = null
        current = null
        sending = false
        previews.removeAllViews()
        previewScroll.scrollTo(0, 0)
        previewScroll.visibility = GONE
    }

    fun dispose() {
        disposed = true
        refreshJob?.cancel()
        clearSuggestions()
    }

    /** Called after typing, deletion and cursor changes, not on key press before the edit. */
    fun onSelectionChanged(collapsed: Boolean) {
        selectionCollapsed = collapsed
        if (!collapsed) {
            refreshJob?.cancel()
            clearSuggestions()
        } else requestRefresh()
    }

    fun requestRefresh() {
        if (disposed) return
        refreshJob?.cancel()
        refreshJob = scope.launch {
            // Debounce rapid emoji taps so we don't request intermediate combinations.
            delay(180)
            refreshNow()
        }
    }

    private fun capture(): Snapshot? {
        if (disposed || mode == "off" || !selectionCollapsed || !isAttachedToWindow ||
            !ime.isInputViewShown || !KeyboardSwitcher.getInstance().isShowingEmojiPalettes ||
            !permitted() || supportedMime() == null) return null
        val connection = ime.currentInputConnection ?: return null
        val editor = ime.currentInputEditorInfo ?: return null
        val suffix = runCatching {
            if (!connection.getSelectedText(0).isNullOrEmpty()) null
            else trailingEmojiSuffix(connection.getTextBeforeCursor(64, 0)?.toString().orEmpty())
        }.getOrNull() ?: return null
        return Snapshot(connection, editor, suffix, mode)
    }

    private fun matches(expected: Snapshot): Boolean {
        val actual = capture() ?: return false
        return actual.connection === expected.connection && actual.editor === expected.editor &&
            actual.suffix == expected.suffix && actual.mode == expected.mode
    }

    private fun refreshNow(force: Boolean = false) {
        val storedMode = readMode()
        if (storedMode != mode) {
            mode = storedMode
            clearSuggestions()
            buildPanel()
        }
        if (!permitted() || supportedMime() == null) {
            clearSuggestions()
            visibility = GONE
            return
        }
        if (visibility != VISIBLE) buildPanel()
        val snapshot = capture()
        if (snapshot == null) {
            if (current != null) clearSuggestions()
            return
        }
        if (!force && current?.let {
                it.connection === snapshot.connection && it.editor === snapshot.editor &&
                    it.suffix == snapshot.suffix && it.mode == snapshot.mode
            } == true) return
        clearSuggestions()
        current = snapshot
        val token = generation
        previews.addView(note(context.getString(R.string.emoji_kitchen_loading)))
        previewScroll.visibility = VISIBLE
        renderJob = scope.launch {
            try {
                val left = snapshot.suffix.first
                val right = snapshot.suffix.second
                if (snapshot.mode == "online") {
                    val choices = withContext(Dispatchers.IO) { onlineEmojiSuggestions(context, left, right) }
                    if (token != generation || !matches(snapshot)) return@launch
                    // Reserve positions so faster downloads never reorder the exact match.
                    previews.removeAllViews()
                    val slots = choices.map { addPreviewSlot() }
                    val loading = note(context.getString(R.string.emoji_kitchen_loading))
                    previews.addView(loading)
                    var loaded = 0
                    val permits = Semaphore(3)
                    coroutineScope {
                        choices.forEachIndexed { index, combo ->
                            launch {
                                val bitmap = permits.withPermit {
                                    try {
                                        withTimeoutOrNull(8000L) { EmojiKitchenImageCache.load(context, combo) }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                                if (bitmap != null && token == generation && matches(snapshot)) {
                                    showPreview(slots[index], Preview(bitmap, true), snapshot, token, index)
                                    loaded++
                                } else {
                                    bitmap?.recycle()
                                }
                            }
                        }
                    }
                    if (token != generation || !matches(snapshot)) return@launch
                    previews.removeView(loading)
                    if (loaded > 0) {
                        previews.addView(note(context.getString(R.string.emoji_kitchen_auto_source)))
                        if (loaded < choices.size) {
                            previews.addView(button(context.getString(R.string.emoji_kitchen_retry)) { refreshNow(force = true) })
                        }
                        return@launch
                    }
                }

                val choices = offlineEmojiSuggestions(left, right)
                if (token != generation || !matches(snapshot)) return@launch
                previews.removeAllViews()
                if (choices.isEmpty()) {
                    previews.addView(note(context.getString(R.string.emoji_kitchen_pair_unavailable)))
                    if (snapshot.mode == "online") {
                        previews.addView(button(context.getString(R.string.emoji_kitchen_retry)) { refreshNow(force = true) })
                    }
                    return@launch
                }
                if (snapshot.mode == "online") {
                    previews.addView(note(context.getString(R.string.emoji_kitchen_offline_fallback)))
                    previews.addView(button(context.getString(R.string.emoji_kitchen_retry)) { refreshNow(force = true) })
                }
                choices.forEachIndexed { index, choice ->
                    val bitmap = withContext(Dispatchers.IO) {
                        LocalEmojiMixer.render(context, choice.left, choice.right, choice.variant)
                    }
                    if (token != generation || !matches(snapshot)) {
                        bitmap.recycle()
                        return@launch
                    }
                    showPreview(addPreviewSlot(), Preview(bitmap, false), snapshot, token, index)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (token == generation) {
                    previews.removeAllViews()
                    previews.addView(button(context.getString(R.string.emoji_kitchen_retry)) { refreshNow(force = true) })
                }
            }
        }
    }

    private fun addPreviewSlot(): ImageView = ImageView(context).apply {
        visibility = GONE
        scaleType = ImageView.ScaleType.FIT_CENTER
        previews.addView(this, LayoutParams(54.dpToPx(resources), 54.dpToPx(resources)).apply {
            marginEnd = 5.dpToPx(resources)
        })
    }

    private fun showPreview(slot: ImageView, preview: Preview, snapshot: Snapshot, token: Int, index: Int) {
        slot.apply {
            setImageBitmap(preview.bitmap)
            contentDescription = context.getString(R.string.local_emoji_mix_send, index + 1)
            isClickable = true
            isFocusable = true
            setOnClickListener { send(preview, snapshot, token) }
            visibility = VISIBLE
        }
    }

    private fun send(preview: Preview, snapshot: Snapshot, token: Int) {
        if (sending || token != generation || !matches(snapshot)) return
        val mime = supportedMime() ?: return
        sending = true
        scope.launch {
            var file: File? = null
            var committed = false
            try {
                val outputFile = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "local_emoji_mixer").apply { mkdirs() }
                    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                    dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
                    val png = mime == "image/png"
                    val output = File.createTempFile("mix_", if (png) ".png" else ".webp", dir)
                    try {
                        output.outputStream().use {
                            @Suppress("DEPRECATION")
                            val format = if (png) Bitmap.CompressFormat.PNG
                            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSLESS
                            else Bitmap.CompressFormat.WEBP
                            check(preview.bitmap.compress(format, 100, it))
                        }
                        output
                    } catch (e: Exception) {
                        output.delete()
                        throw e
                    }
                }
                file = outputFile
                if (token != generation || !matches(snapshot)) return@launch
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outputFile)
                val description = context.getString(if (preview.online) R.string.emoji_kitchen_credit else R.string.local_emoji_mix)
                committed = ime.commitKlipyContent(uri, description, mime)
                // Never delete guessed text or delete before the target has accepted the sticker.
                // Some apps clear/move the input when committing media; leave that alone.
                if (committed) {
                    if (matches(snapshot)) {
                        snapshot.connection.deleteSurroundingText(snapshot.suffix.text.length, 0)
                    }
                    clearSuggestions()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (token == generation) Toast.makeText(context, R.string.emoji_kitchen_load_error, Toast.LENGTH_SHORT).show()
            } finally {
                if (!committed) file?.delete()
                if (token == generation) sending = false
            }
        }
    }

    override fun onDetachedFromWindow() {
        dispose()
        super.onDetachedFromWindow()
    }
}

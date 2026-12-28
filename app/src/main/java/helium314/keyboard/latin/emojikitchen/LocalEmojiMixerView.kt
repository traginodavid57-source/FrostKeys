// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.ClipDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.inputmethod.EditorInfo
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
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.dpToPx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Explicit local mixing mode; selecting an emoji here never edits the app's text. */
class LocalEmojiMixerView(context: Context, private val ime: LatinIME) : LinearLayout(context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var renderJob: Job? = null
    private var active = false
    private var first: String? = null
    private var second: String? = null
    private var generation = 0
    private var sending = false
    private val colors get() = Settings.getValues().mColors

    init {
        orientation = VERTICAL
        reset()
    }

    private fun permitted(): Boolean {
        val info = ime.currentInputEditorInfo ?: return false
        if (Settings.getValues().mIncognitoModeEnabled ||
            info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return false
        val type = info.inputType
        return (type and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT &&
            (type and android.text.InputType.TYPE_MASK_VARIATION) in setOf(
                android.text.InputType.TYPE_TEXT_VARIATION_NORMAL,
                android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
                android.text.InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
                android.text.InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
            )
    }

    private fun supportedMime(): String? {
        val info = ime.currentInputEditorInfo ?: return null
        val supported = EditorInfoCompat.getContentMimeTypes(info)
        fun accepts(mime: String) = supported.any { ClipDescription.compareMimeTypes(mime, it) }
        return when {
            accepts("image/webp.wasticker") || accepts("image/webp") -> "image/webp.wasticker"
            accepts("image/png") -> "image/png"
            else -> null
        }
    }

    private fun button(label: CharSequence, action: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(colors.get(ColorType.KEY_TEXT))
        setPadding(10.dpToPx(resources), 0, 10.dpToPx(resources), 0)
        minHeight = 44.dpToPx(resources)
        background = GradientDrawable().apply {
            setColor(colors.get(ColorType.ACTION_KEY_BACKGROUND))
            cornerRadius = 14.dpToPx(resources).toFloat()
            alpha = 110
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun scrollRow(): LinearLayout {
        val strip = row()
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip, android.widget.FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return strip
    }

    fun dispose() {
        generation++
        renderJob?.cancel()
        renderJob = null
        sending = false
        active = false
        first = null
        second = null
    }

    fun reset() {
        dispose()
        removeAllViews()
        if (permitted()) addView(button(context.getString(R.string.local_emoji_mix)) {
            if (!permitted()) return@button
            if (supportedMime() == null) {
                Toast.makeText(context, R.string.local_emoji_mix_unsupported, Toast.LENGTH_SHORT).show()
                return@button
            }
            active = true
            showPicker()
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** Returns true while the explicit picker owns emoji taps (including unsupported picks). */
    fun select(emoji: String): Boolean {
        if (!active) return false
        if (!permitted()) {
            reset()
            return true
        }
        if (sending) return true
        val supported = LocalEmojiMixer.supported(emoji)
        if (supported == null) {
            Toast.makeText(context, R.string.local_emoji_mix_not_available, Toast.LENGTH_SHORT).show()
            return true
        }
        if (first == null || second != null) {
            first = supported
            second = null
        } else second = supported
        showPicker()
        return true
    }

    private fun showPicker() {
        val token = ++generation
        renderJob?.cancel()
        removeAllViews()
        val header = row()
        header.addView(button("×") { reset() }.apply {
            contentDescription = context.getString(R.string.dialog_close)
        }, LayoutParams(44.dpToPx(resources), LayoutParams.WRAP_CONTENT))
        val left = first
        val right = second
        val title = TextView(context).apply {
            text = when {
                left == null -> context.getString(R.string.local_emoji_mix_choose_first)
                right == null -> context.getString(R.string.local_emoji_mix_choose_second, left)
                else -> "$left + $right"
            }
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(colors.get(ColorType.KEY_TEXT))
        }
        header.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (left != null) header.addView(button(context.getString(R.string.local_emoji_mix_reset)) {
            if (!sending) {
                first = null
                second = null
                showPicker()
            }
        })
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (left == null || right == null) {
            val strip = scrollRow()
            LocalEmojiMixer.emojis.forEach { emoji ->
                strip.addView(button(emoji) { select(emoji) }.apply { textSize = 23f },
                    LayoutParams(44.dpToPx(resources), 46.dpToPx(resources)).apply { marginEnd = 3.dpToPx(resources) })
            }
            return
        }

        val previews = scrollRow()
        renderJob = scope.launch {
            try {
                val bitmaps = withContext(Dispatchers.IO) {
                    (0 until LocalEmojiMixer.VARIANTS).map { LocalEmojiMixer.render(context, left, right, it) }
                }
                if (token != generation || !active) return@launch
                bitmaps.forEachIndexed { index, bitmap ->
                    previews.addView(ImageView(context).apply {
                        setImageBitmap(bitmap)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = context.getString(R.string.local_emoji_mix_send, index + 1)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { send(bitmap, token) }
                    }, LayoutParams(54.dpToPx(resources), 54.dpToPx(resources)).apply { marginEnd = 5.dpToPx(resources) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (token == generation) Toast.makeText(context, R.string.emoji_kitchen_load_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun send(bitmap: Bitmap, token: Int) {
        if (sending || token != generation || !active || !permitted()) return
        val mime = supportedMime() ?: return
        val connection = ime.currentInputConnection ?: return
        val editor = ime.currentInputEditorInfo ?: return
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
                            check(bitmap.compress(format, 100, it))
                        }
                        output
                    } catch (e: Exception) {
                        output.delete()
                        throw e
                    }
                }
                file = outputFile
                if (token != generation || !active || !isAttachedToWindow || !permitted() ||
                    !KeyboardSwitcher.getInstance().isShowingEmojiPalettes ||
                    ime.currentInputConnection !== connection || ime.currentInputEditorInfo !== editor) return@launch
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outputFile)
                committed = ime.commitKlipyContent(uri, context.getString(R.string.local_emoji_mix), mime)
                if (committed) reset()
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

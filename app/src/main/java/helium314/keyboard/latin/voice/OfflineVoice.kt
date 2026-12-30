// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.annotation.SuppressLint
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.translation.canTranslate
import kotlinx.coroutines.*
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class OfflineVoice(private val ime: LatinIME) {
    private companion object {
        val ids = AtomicLong()
        const val RATE = 16000
    }
    private var popup: PopupWindow? = null
    private var job: Job? = null
    private var session = 0L
    @Volatile private var stop = false

    fun close() {
        val p = popup
        popup = null
        if (session != 0L) VoiceNative.cancel(session)
        session = 0
        job?.cancel()
        job = null
        p?.dismiss()
    }

    private fun allowed() = ime.isInputViewShown && VoicePack.enabled(ime) &&
        Settings.getValues().mShowsVoiceInputKey &&
        canTranslate(ime.currentInputEditorInfo, Settings.getValues().mIncognitoModeEnabled)

    private fun message(id: Int) = Toast.makeText(ime, id, Toast.LENGTH_LONG).show()

    fun start(locale: Locale) {
        if (popup != null) { close(); return }
        if (!allowed()) return message(R.string.local_ai_private)
        if (!VoicePack.permitted(ime)) return message(R.string.voice_permission)
        if (!VoiceNative.available || !VoicePack.installed(ime)) return message(R.string.voice_setup)
        val memory = android.app.ActivityManager.MemoryInfo()
        ime.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(memory)
        if (memory.lowMemory || memory.availMem < 800L * 1024 * 1024) return message(R.string.local_ai_memory)
        val ic = ime.currentInputConnection ?: return
        val anchor = ime.window?.window?.decorView ?: return
        ime.finishInputForTranslation()
        val before = ic.getTextBeforeCursor(100, 0)?.toString()
        val after = ic.getTextAfterCursor(100, 0)?.toString()
        if (!ic.getSelectedText(0).isNullOrEmpty()) return message(R.string.local_ai_changed)
        val id = ids.incrementAndGet()
        val dp = ime.resources.displayMetrics.density
        val pad = (12 * dp).toInt()
        val box = LinearLayout(ime).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(31, 34, 46))
            setPadding(pad, pad, pad, pad)
        }
        val label = TextView(ime).apply {
            setTextColor(Color.WHITE)
            textSize = 17f
            setText(R.string.voice_starting)
        }
        box.addView(ScrollView(ime).apply { addView(label) }, -1, (108 * dp).toInt())
        val actions = LinearLayout(ime).apply { gravity = Gravity.END }
        box.addView(actions)
        actions.addView(Button(ime).apply {
            setText(android.R.string.cancel)
            setOnClickListener { close() }
        })
        val action = Button(ime).apply {
            setText(R.string.voice_stop)
            isEnabled = false
            setOnClickListener { stop = true; isEnabled = false }
        }
        actions.addView(action)
        val panel = PopupWindow(box, anchor.width, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        panel.isTouchable = true
        panel.setOnDismissListener { if (session == id) close() }
        popup = panel
        session = id
        stop = false
        try {
            panel.showAtLocation(anchor, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 0)
        } catch (_: RuntimeException) { close(); return message(R.string.voice_failed) }
        job = CoroutineScope(Dispatchers.Main).launch {
            val pcm = ShortArray(RATE * 30)
            try {
                val count = withContext(Dispatchers.IO) {
                    record(pcm) { seconds ->
                        withContext(Dispatchers.Main) {
                            if (session == id) {
                                label.text = ime.getString(R.string.voice_listening, locale.displayLanguage, seconds)
                                action.isEnabled = !stop
                            }
                        }
                    }
                }
                action.isEnabled = false
                label.setText(R.string.voice_processing)
                val result = withContext(Dispatchers.Default) {
                    if (count < 6400) "" else checkNotNull(VoiceNative.decode(
                        VoicePack.file(ime).path.toByteArray(), locale.language.toByteArray(), pcm, count, id
                    )).decodeToString().trim()
                }
                if (session != id || !allowed() || ime.currentInputConnection !== ic) {
                    close()
                    return@launch
                }
                if (result.isBlank()) {
                    label.setText(R.string.voice_empty)
                    return@launch
                }
                label.text = result
                action.setText(R.string.voice_insert)
                action.isEnabled = true
                action.setOnClickListener {
                    if (session == id && allowed() && ime.currentInputConnection === ic &&
                        ic.getSelectedText(0).isNullOrEmpty() &&
                        ic.getTextBeforeCursor(100, 0)?.toString() == before &&
                        ic.getTextAfterCursor(100, 0)?.toString() == after) {
                        close()
                        ime.onTextInput(result)
                    } else {
                        close()
                        message(R.string.local_ai_changed)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (session == id) {
                    label.setText(R.string.voice_error)
                    action.isEnabled = false
                }
            } finally { pcm.fill(0) }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(data: ShortArray, update: suspend (Int) -> Unit): Int {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioRecord.getMinBufferSize(RATE, channel, format)
        check(min > 0)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, channel, format, maxOf(min, RATE))
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            var count = 0
            var last = -1
            var active = 0
            while (!stop && count < data.size) {
                currentCoroutineContext().ensureActive()
                if (count / RATE != last) {
                    last = count / RATE
                    update(last)
                }
                val n = recorder.read(data, count, minOf(1600, data.size - count))
                check(n > 0)
                for (i in count until count + n) if (abs(data[i].toInt()) > 100) active++
                count += n
            }
            return if (active > 200) count else 0
        } finally {
            try { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
            finally { recorder.release() }
        }
    }
}

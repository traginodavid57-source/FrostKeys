// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.optimaize.langdetect.LanguageDetector
import com.optimaize.langdetect.LanguageDetectorBuilder
import com.optimaize.langdetect.ngram.NgramExtractors
import com.optimaize.langdetect.profiles.LanguageProfileReader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.settings.SettingsDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun canTranslate(info: EditorInfo?, incognito: Boolean): Boolean {
    if (info == null || incognito || info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return false
    val type = info.inputType
    if (type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0) return false
    return when (type and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)) {
        InputType.TYPE_CLASS_TEXT,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT -> true
        else -> false
    }
}

class TranslationStrip(
    private val ime: LatinIME,
    private val close: Runnable,
    private val onFocusChanged: Runnable,
) {
    val view = ComposeView(ime)
    private var colors by mutableStateOf(Settings.getValues().mColors)
    private var preview by mutableStateOf("")
    private var detected by mutableStateOf<String?>(null)
    private var draft by mutableStateOf(TranslationDraft())
    private var rendered = ""
    private var expectedEditor: Triple<String, Int, Int>? = null
    private var publishing = false
    private var sourceFocused by mutableStateOf(true)
    private var choiceDialog: Dialog? = null
    private var publishedDraftText: String? = null
    private var finishRequested = false
    private var confirmationAttempt by mutableIntStateOf(0)
    private var sourceRevision by mutableIntStateOf(0)
    private var outsideTouchWindow: Window? = null
    private var originalWindowCallback: Window.Callback? = null
    private var outsideTouchCallback: Window.Callback? = null
    private var addedWindowFlags = 0

    fun isSourceFocused(): Boolean = active && sourceFocused

    // On Android 12+, tell the receiving editor which field is receiving typing.
    // Editors that support this API hide their cursor while the IME consumes input.
    private fun setEditorCursorConsumption(consumes: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { connection?.setImeConsumesInput(consumes) }
        }
    }

    private fun notifyFocusChanged() {
        setEditorCursorConsumption(sourceFocused)
        watchOutsideTouches(sourceFocused)
        view.post { if (active) onFocusChanged.run() }
    }

    /** An editor click is intentional even when the selection has not changed. */
    fun onEditorTapped(): Boolean {
        if (!isSourceFocused() || !view.isAttachedToWindow || publishing || choiceDialog?.isShowing == true) return false
        focusApp()
        return true
    }

    /**
     * Some custom editors don't report clicks. While the source is active, observe the
     * keyboard window's ACTION_OUTSIDE notification as a fallback. It is a notification
     * only: the original touch still reaches the app, and no coordinates are used.
     */
    private fun watchOutsideTouches(enable: Boolean) {
        if (!enable) {
            val window = outsideTouchWindow
            if (window != null) {
                if (window.callback === outsideTouchCallback) window.callback = originalWindowCallback
                if (addedWindowFlags != 0) window.clearFlags(addedWindowFlags)
            }
            outsideTouchWindow = null
            originalWindowCallback = null
            outsideTouchCallback = null
            addedWindowFlags = 0
            return
        }
        if (outsideTouchWindow != null) return
        val window = ime.window?.window ?: return
        val original = window.callback ?: return
        val flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        addedWindowFlags = flags and window.attributes.flags.inv()
        val listener = object : Window.Callback by original {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && onEditorTapped()) {
                    // Consume only this auxiliary notification, not the recipient's touch.
                    return true
                }
                return original.dispatchTouchEvent(event)
            }
        }
        outsideTouchWindow = window
        originalWindowCallback = original
        outsideTouchCallback = listener
        window.callback = listener
        if (addedWindowFlags != 0) window.addFlags(addedWindowFlags)
    }

    private fun updateDraft(value: TranslationDraft) {
        if (draft.text != value.text) {
            finishRequested = false
            sourceRevision++
        }
        draft = value
    }

    private fun invalidateTranslation() {
        publishedDraftText = null
        finishRequested = false
        sourceRevision++
    }

    private fun confirmTranslation() {
        if (!prepareEditor()) return
        if (canFinishTranslation(draft.text, rendered, publishedDraftText)) {
            focusApp()
            return
        }
        // The last keystroke may still be in the debounce window. Wait for that
        // exact revision instead of clearing a draft whose output is still stale.
        if (!finishRequested) {
            finishRequested = true
            confirmationAttempt++
        }
    }

    // Leaving the source field finalizes any already-published output without
    // letting a delayed translation overwrite a new app selection.
    private fun focusApp() {
        sourceFocused = false
        resetDraft()
        notifyFocusChanged()
    }

    private fun focusSource() {
        if (!active || sourceFocused) return
        sourceFocused = true
        startWithSelection()
        if (sourceFocused) notifyFocusChanged()
    }

    private fun editorSnapshot(): Triple<String, Int, Int>? {
        if (!active || connection == null || ime.currentInputConnection !== connection ||
            !canTranslate(ime.currentInputEditorInfo, Settings.getValues().mIncognitoModeEnabled)) return null
        val extracted = connection.getExtractedText(ExtractedTextRequest(), 0) ?: return null
        return Triple(extracted.text?.toString() ?: return null,
            extracted.startOffset + extracted.selectionStart, extracted.startOffset + extracted.selectionEnd)
    }

    private fun prepareEditor(): Boolean {
        val snapshot = editorSnapshot() ?: run { focusApp(); return false }
        if (expectedEditor == snapshot) return true
        if (expectedEditor != null) {
            // An external edit/cursor move belongs to the app, not the source field.
            focusApp()
            return false
        }
        ime.finishInputForTranslation()
        connection?.finishComposingText()
        expectedEditor = editorSnapshot()
        if (expectedEditor == null) focusApp()
        return expectedEditor != null
    }

    fun acceptText(text: String): Boolean {
        if (!isSourceFocused() || !canTranslate(ime.currentInputEditorInfo, Settings.getValues().mIncognitoModeEnabled)) return false
        if (!prepareEditor()) return false
        updateDraft(draft.insert(text))
        return true
    }

    fun acceptCode(code: Int): Boolean {
        if (!isSourceFocused() || !canTranslate(ime.currentInputEditorInfo, Settings.getValues().mIncognitoModeEnabled)) return false
        when (code) {
            KeyCode.DELETE, KeyCode.ARROW_LEFT, KeyCode.ARROW_RIGHT, KeyCode.ARROW_UP, KeyCode.ARROW_DOWN,
            KeyCode.CLIPBOARD_SELECT_ALL, KeyCode.MOVE_START_OF_LINE, KeyCode.MOVE_END_OF_LINE -> {
                if (!prepareEditor()) return false
                updateDraft(when (code) {
                    KeyCode.DELETE -> draft.deleteBackward()
                    KeyCode.CLIPBOARD_SELECT_ALL -> draft.select(0, draft.text.length)
                    KeyCode.ARROW_UP -> draft.moveLine(-1)
                    KeyCode.ARROW_DOWN -> draft.moveLine(1)
                    KeyCode.MOVE_START_OF_LINE -> draft.moveLineEdge(false)
                    KeyCode.MOVE_END_OF_LINE -> draft.moveLineEdge(true)
                    else -> draft.moveByCodePoint(if (code == KeyCode.ARROW_LEFT) -1 else 1)
                })
                return true
            }
            10 -> {
                confirmTranslation()
                return true
            }
            KeyCode.SHIFT_ENTER -> return acceptText("\n")
        }
        if (code in 32..0x10ffff && Character.isValidCodePoint(code) && code !in 0xd800..0xdfff)
            return acceptText(String(Character.toChars(code)))
        return false
    }

    private fun resetDraft() {
        draft = TranslationDraft()
        invalidateTranslation()
        rendered = ""
        expectedEditor = null
        preview = ""
        detected = null
    }

    // If the user opens translation with text selected, translate just that selection.
    private fun startWithSelection() {
        ime.finishInputForTranslation()
        connection?.finishComposingText()
        val snapshot = editorSnapshot() ?: run { focusApp(); return }
        expectedEditor = snapshot
        if (snapshot.second == snapshot.third) return
        val text = connection?.getSelectedText(0)?.toString() ?: return
        if (text.isEmpty() || text.length > TRANSLATION_DRAFT_LIMIT) return
        if (editorSnapshot() != snapshot) { focusApp(); return }
        updateDraft(TranslationDraft(text))
    }

    private fun publish(text: String): Boolean {
        if (!isSourceFocused()) return false
        val expected = expectedEditor ?: return false
        if (editorSnapshot() != expected) { focusApp(); return false }
        val ic = connection ?: return false
        publishing = true
        ic.beginBatchEdit()
        try {
            if (rendered.isNotEmpty()) {
                val end = expected.third
                val start = end - rendered.length
                if (expected.second != end || start < 0 ||
                    ic.getTextBeforeCursor(rendered.length, 0)?.toString() != rendered) {
                    resetDraft()
                    return false
                }
                if (!ic.finishComposingText() || !ic.setSelection(start, end)) {
                    resetDraft()
                    return false
                }
            }
            if (!ic.commitText(text, 1)) {
                resetDraft()
                return false
            }
            rendered = text
            return true
        } finally {
            ic.endBatchEdit()
            if (expectedEditor != null) {
                expectedEditor = editorSnapshot()
                if (expectedEditor == null) resetDraft()
            }
            publishing = false
        }
    }

    private var active = true
    private val connection = ime.currentInputConnection
    private val prefs = ime.prefs()
    private val detector by lazy {
        val codes = TranslationModels.allPackages(ime).map { it.source }.distinct()
        val supported = LanguageProfileReader().readAllBuiltIn()
        val profiles = supported.filter { profile ->
            profile.locale.language in codes.map { if (it == "nb") "no" else it }
        }
        LanguageDetectorBuilder.create(NgramExtractors.standard())
            .withProfiles(profiles)
            .minimalConfidence(0.7)
            .build()
    }

    private suspend fun detect(text: String): String? = withContext(Dispatchers.Default) {
        detectTranslationLanguage(detector, text)
    }

    init {
        startWithSelection()
        if (sourceFocused) notifyFocusChanged()
        view.setContent {
            val palette = lightColorScheme(
                onSurface = Color(colors.get(ColorType.KEY_TEXT)),
                primary = Color(colors.get(ColorType.ACTION_KEY_BACKGROUND)),
                onPrimary = Color(colors.get(ColorType.ACTION_KEY_ICON)),
            )
            MaterialTheme(colorScheme = palette) { Panel() }
        }
    }

    fun updateColors(value: Colors) {
        colors = value
    }

    fun changed() {
        // The editor sends selection callbacks for our own commits too. Keep the draft
        // when its snapshot still matches, but abandon it if the user changes the app text.
        if (!publishing && sourceFocused && expectedEditor != null && editorSnapshot() != expectedEditor) focusApp()
    }

    fun dispose() {
        watchOutsideTouches(false)
        setEditorCursorConsumption(false)
        active = false
        choiceDialog?.dismiss()
        choiceDialog = null
        resetDraft()
        view.disposeComposition()
        OfflineTranslator.release()
    }

    @Composable
    private fun Panel() {
        val locale = LocalConfiguration.current.locales[0]
        val packages = remember { TranslationModels.allPackages(ime) }
        val sourceLanguages = remember(locale, packages) {
            packages.map { it.source }.distinct().sortedBy { languageName(it, locale) }
        }
        val targetLanguages = remember(locale, packages) {
            packages.map { it.target }.distinct().sortedBy { languageName(it, locale) }
        }
        var source by remember { mutableStateOf(prefs.getString("translation_source", "en")?.takeIf { it == "auto" || it in sourceLanguages } ?: "en") }
        var target by remember { mutableStateOf(prefs.getString("translation_target", "pt")?.takeIf { it in targetLanguages } ?: "pt") }
        val hasOnnx = packages.any { it.engine === OnnxTranslationEngine }
        var preference by remember {
            mutableStateOf(if (hasOnnx) EnginePreference.entries.firstOrNull {
                it.name == prefs.getString("translation_engine", "AUTO")
            } ?: EnginePreference.AUTO else EnginePreference.AUTO)
        }
        val installedIds = packages.filter { it.status.collectAsState().value.installed }.map { it.id }.toSet()
        LaunchedEffect(source, target, preference) {
            prefs.edit().putString("translation_source", source).putString("translation_target", target)
                .putString("translation_engine", preference.name).apply()
        }
        val automatic = source == "auto"
        val origin = if (automatic) detected else source
        val steps = chooseTranslationRoute(packages, origin.orEmpty(), target, preference, installedIds)
        val states = steps.map { it.status.collectAsState().value }
        val missing = steps.zip(states).firstOrNull { !it.second.installed }?.first
        var message by remember { mutableIntStateOf(R.string.translation_prompt) }

        val ready = states.all { it.installed }
        LaunchedEffect(source, target, preference, ready, installedIds, sourceFocused, sourceRevision, confirmationAttempt) {
            if (!sourceFocused) return@LaunchedEffect
            val revision = sourceRevision
            preview = ""
            message = R.string.translation_prompt
            if (!finishRequested) delay(400)
            if (revision != sourceRevision) return@LaunchedEffect
            val text = draft.text
            if (text.isBlank()) {
                if (automatic) detected = null
                if (rendered.isEmpty() || publish("")) {
                    publishedDraftText = text
                    if (finishRequested) focusApp()
                } else finishRequested = false
                return@LaunchedEffect
            }
            if (!automatic && !ready) {
                finishRequested = false
                return@LaunchedEffect
            }
            message = R.string.translation_wait
            try {
                val from = if (automatic) detect(text) else source
                if (revision != sourceRevision || !sourceFocused) return@LaunchedEffect
                if (from == null) {
                    detected = null
                    message = R.string.translation_uncertain
                    finishRequested = false
                    return@LaunchedEffect
                }
                detected = from
                val path = chooseTranslationRoute(packages, from, target, preference, installedIds)
                // Identical languages need no model; keep the original text.
                if (from != target && (path.isEmpty() || path.any { !it.status.value.installed })) {
                    finishRequested = false
                    return@LaunchedEffect
                }
                val translated = if (from == target) text
                    else OfflineTranslator.translate(normalizeTranslationInput(text, from), path)
                if (revision != sourceRevision || !sourceFocused) return@LaunchedEffect
                if (translated.isBlank()) {
                    message = R.string.translation_error
                    finishRequested = false
                } else if (sourceFocused && draft.text == text && publish(translated)) {
                    publishedDraftText = text
                    preview = translated
                    if (finishRequested) focusApp()
                } else {
                    finishRequested = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                finishRequested = false
                message = R.string.translation_error
            }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val description = stringResource(R.string.translation_close)
                TextButton(onClick = close::run, modifier = Modifier.semantics { contentDescription = description }) {
                    Text("×", style = MaterialTheme.typography.titleLarge)
                }
                Language(source, listOf("auto") + sourceLanguages, locale, R.string.translation_source, Modifier.weight(1f)) {
                    if (source != it) invalidateTranslation()
                    source = it
                }
                val swap = stringResource(R.string.translation_swap)
                TextButton(onClick = {
                    val oldTarget = target
                    target = origin ?: return@TextButton
                    source = oldTarget
                    invalidateTranslation()
                }, enabled = origin != null && chooseTranslationRoute(packages, target, origin, preference, installedIds).isNotEmpty(),
                    modifier = Modifier.semantics { contentDescription = swap }) { Text("⇄") }
                Language(target, targetLanguages,
                    locale, R.string.translation_target, Modifier.weight(1f)) {
                    if (target != it) invalidateTranslation()
                    target = it
                }
            }
            if (hasOnnx) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.translation_engine), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(6.dp))
                    EngineSelector(preference) {
                        if (preference != it) invalidateTranslation()
                        preference = it
                    }
                    if (steps.isNotEmpty()) {
                        Text(steps.map { it.engineName }.distinct().joinToString(" + "),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            DraftField()
            Row(verticalAlignment = Alignment.CenterVertically) {
                val missingState = missing?.status?.value
                val text = when {
                    origin != null && origin != target && steps.isEmpty() -> stringResource(R.string.translation_no_pair)
                    missingState?.busy == true -> missingState.progress?.let { "$it%" } ?: "…"
                    missing != null -> stringResource(R.string.translation_missing, missing.label(locale) + " · " + missing.engineName)
                    preview.isNotEmpty() -> preview
                    else -> stringResource(message)
                }
                Column(Modifier.weight(1f).heightIn(max = 74.dp).verticalScroll(rememberScrollState())) {
                    if (sourceFocused && automatic && origin != null && preview.isEmpty()) {
                        Text(languageName(origin, locale), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    if (sourceFocused && steps.size == 2 && preview.isEmpty()) {
                        Text(stringResource(R.string.translation_via), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    if (missing != null || (sourceFocused && draft.text.isNotBlank() && preview.isEmpty()))
                        Text(text, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                }
                if (missing != null) {
                    FilledTonalButton(onClick = {
                        val destination = SettingsDestination.TranslationPackages
                        ime.startActivity(Intent(ime, SettingsActivity::class.java)
                            .putExtra(destination, destination)
                            .putExtra("translation_pairs", steps.map { it.id }.toTypedArray())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text(stringResource(R.string.translation_packages)) }
                }
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun DraftField() {
        val color = MaterialTheme.colorScheme.onSurface
        val accent = MaterialTheme.colorScheme.primary
        val hint = stringResource(R.string.translation_input_hint)
        val requester = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current
        LaunchedEffect(sourceFocused) {
            if (sourceFocused) requester.requestFocus()
            else focusManager.clearFocus(force = true)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // A real editable text field with selection handles, but no nested IME session.
            InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
                BasicTextField(
                    value = TextFieldValue(draft.text, TextRange(draft.selectionStart, draft.cursor)),
                    onValueChange = { value ->
                        if (sourceFocused && value.text.length <= TRANSLATION_DRAFT_LIMIT && prepareEditor())
                            updateDraft(TranslationDraft(value.text).select(value.selection.start, value.selection.end))
                    },
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp)
                        .focusRequester(requester)
                        .onFocusChanged { if (it.isFocused && !sourceFocused) focusSource() }
                        .background(color.copy(alpha = 0.07f), RoundedCornerShape(10.dp))
                        .border(1.dp, if (sourceFocused) accent else Color.Transparent, RoundedCornerShape(10.dp))
                        .semantics { contentDescription = hint },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = color),
                    cursorBrush = SolidColor(if (sourceFocused) accent else Color.Transparent),
                    minLines = 1,
                    maxLines = 3,
                    decorationBox = { inner ->
                        Box(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
                            if (draft.text.isEmpty())
                                Text(hint, color = color.copy(alpha = 0.65f), style = MaterialTheme.typography.bodyLarge)
                            inner()
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun EngineSelector(preference: EnginePreference, select: (EnginePreference) -> Unit) {
        val auto = stringResource(R.string.translation_engine_auto)
        val title = stringResource(R.string.translation_engine)
        fun label(engine: EnginePreference) = if (engine == EnginePreference.AUTO) auto else engine.label
        TextButton(onClick = {
            val entries = EnginePreference.entries
            showChoiceDialog(title, entries.map(::label), entries.indexOf(preference)) { select(entries[it]) }
        }) { Text(label(preference) + " ▾") }
    }

    @Composable
    private fun Language(
        code: String,
        languages: List<String>,
        locale: Locale,
        description: Int,
        modifier: Modifier,
        select: (String) -> Unit,
    ) {
        val label = stringResource(description)
        val auto = stringResource(R.string.translation_auto)
        TextButton(
            onClick = {
                val recentKey = "translation_recent_" + description
                val recent = prefs.getString(recentKey, "").orEmpty().split(",")
                val pinned = (listOf("auto", code) + recent).distinct().filter { it in languages }
                val ordered = (pinned + languages).distinct()
                showChoiceDialog(label, ordered.map { if (it == "auto") auto else languageName(it, locale) },
                    ordered.indexOf(code), pinned.size) { index ->
                    val language = ordered[index]
                    prefs.edit().putString(recentKey, (listOf(language) + recent)
                        .filter { it in languages && it != "auto" }.distinct().take(3).joinToString(",")).apply()
                    select(language)
                }
            },
            modifier = modifier.semantics { contentDescription = label }
        ) {
            Text(if (code == "auto") auto else languageName(code, locale), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    /**
     * Use the IME window token (like the built-in input method picker). Unlike a Compose Popup
     * anchored to the keyboard, this attached dialog is centered in the available display.
     */
    private fun showChoiceDialog(
        title: String, labels: List<String>, selected: Int, pinnedCount: Int = 0, select: (Int) -> Unit,
    ) {
        val token = view.windowToken ?: return
        if (!active || labels.isEmpty()) return
        choiceDialog?.dismiss()
        val metrics = view.resources.displayMetrics
        fun dp(value: Int) = (value * metrics.density + 0.5f).toInt()
        val textColor = Color(colors.get(ColorType.KEY_TEXT)).copy(alpha = 1f)
        val dark = textColor.luminance() > 0.5f
        val palette = if (dark) darkColorScheme() else lightColorScheme()
        val accent = Color(colors.get(ColorType.ACTION_KEY_BACKGROUND)).copy(alpha = 1f)
        val selectedText = if (accent.luminance() > 0.5f) Color.Black else Color.White
        fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
        val dialog = Dialog(helium314.keyboard.latin.utils.getPlatformDialogThemeContext(ime))
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val body = LinearLayout(dialog.context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(palette.surface.toArgb(), 18)
            setPadding(dp(14), dp(16), dp(14), dp(14))
        }
        body.addView(TextView(dialog.context).apply {
            text = title
            setTextColor(palette.onSurface.toArgb())
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), dp(12))
        })
        val list = LinearLayout(dialog.context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(dialog.context).apply {
            isFillViewport = false
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        labels.forEachIndexed { index, label ->
            if (index == pinnedCount && pinnedCount > 0) {
                list.addView(View(dialog.context).apply {
                    setBackgroundColor(palette.outlineVariant.toArgb())
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    setMargins(dp(10), dp(8), dp(10), dp(8))
                })
            }
            val checked = index == selected
            list.addView(TextView(dialog.context).apply {
                text = if (checked) "✓   $label" else label
                setTextColor(if (checked) selectedText.toArgb() else palette.onSurface.toArgb())
                textSize = 17f
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                minHeight = dp(48)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                if (checked) background = rounded(accent.toArgb(), 12)
                isSelected = checked
                setOnClickListener {
                    dialog.dismiss()
                    if (active) select(index)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        body.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            minOf(dp(labels.size * 50 + if (pinnedCount in 1 until labels.size) 17 else 0),
                (metrics.heightPixels * 0.62f).toInt().coerceAtLeast(dp(96)))))
        dialog.setContentView(body)
        dialog.setCanceledOnTouchOutside(true)
        val window = dialog.window ?: return
        window.attributes = window.attributes.apply {
            this.token = token
            type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
            gravity = Gravity.CENTER
            dimAmount = 0.32f
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.setOnDismissListener { if (choiceDialog === dialog) choiceDialog = null }
        try {
            dialog.show()
            window.setLayout(minOf(dp(420), (metrics.widthPixels * 0.86f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT)
            choiceDialog = dialog
        } catch (_: WindowManager.BadTokenException) {
            // The input window may have disappeared between the tap and showing the dialog.
        }
    }

}

internal fun detectTranslationLanguage(detector: LanguageDetector, text: String): String? {
    if (text.count { it.isLetter() } < 4) return null
    val raw = detector.detect(text).orNull()?.language
    if (raw != null) return if (raw == "no") "nb" else raw
    // Informal PT-BR abbreviations can lower confidence below the detector's
    // threshold. Retry only if a known abbreviation was expanded and the
    // detector independently identifies Portuguese after normalization.
    val normalized = normalizeTranslationInput(text, "pt")
    if (normalized != text && detector.detect(normalized).orNull()?.language == "pt") return "pt"
    return null
}

private fun normalizeTranslationInput(text: String, language: String): String {
    if (language != "pt") return text
    val abbreviations = mapOf(
        "vc" to "você", "vcs" to "vocês", "tbm" to "também",
        "hj" to "hoje", "agr" to "agora", "msg" to "mensagem",
        "vdd" to "verdade", "blz" to "beleza"
    )
    return Regex("(?<![\\p{L}\\p{N}_])(?:vc|vcs|tbm|hj|agr|msg|vdd|blz)(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)
        .replace(text) { match ->
            val replacement = abbreviations.getValue(match.value.lowercase(Locale.ROOT))
            if (match.value.first().isUpperCase()) replacement.replaceFirstChar { it.uppercaseChar() }
            else replacement
        }
}

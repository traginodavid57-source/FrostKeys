// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import android.content.Intent
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.window.Popup
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import helium314.keyboard.latin.FrostedGlassHelper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import com.optimaize.langdetect.LanguageDetector
import com.optimaize.langdetect.LanguageDetectorBuilder
import com.optimaize.langdetect.i18n.LdLocale
import com.optimaize.langdetect.ngram.NgramExtractors
import com.optimaize.langdetect.profiles.LanguageProfileReader
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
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

class TranslationStrip(private val ime: LatinIME, private val close: Runnable) {
    val view = ComposeView(ime)
    private var colors by mutableStateOf(Settings.getValues().mColors)
    private var revision by mutableIntStateOf(0)
    private var requested by mutableStateOf(true)
    private var preview by mutableStateOf("")
    private var detected by mutableStateOf<String?>(null)
    private var original = ""
    private var live by mutableStateOf(false)
    private var draft by mutableStateOf("")
    private var rendered = ""
    private var expectedEditor: Triple<String, Int, Int>? = null

    private fun editorSnapshot(): Triple<String, Int, Int>? {
        if (!active || connection == null || ime.currentInputConnection !== connection ||
            !canTranslate(ime.currentInputEditorInfo, Settings.getValues().mIncognitoModeEnabled)) return null
        val extracted = connection.getExtractedText(ExtractedTextRequest(), 0) ?: return null
        return Triple(extracted.text?.toString() ?: return null,
            extracted.startOffset + extracted.selectionStart, extracted.startOffset + extracted.selectionEnd)
    }

    fun acceptText(text: String): Boolean {
        if (!live || editorSnapshot() == null) return false
        if (expectedEditor == null) {
            connection?.finishComposingText()
            expectedEditor = editorSnapshot()
        }
        if (editorSnapshot() != expectedEditor) {
            stopLive()
            return false
        }
        if (draft.length + text.length <= 2000) draft += text
        return true
    }

    fun acceptCode(code: Int): Boolean {
        if (!live) return false
        if (code == -7) {
            if (draft.isEmpty()) return true
            draft = draft.substring(0, draft.offsetByCodePoints(draft.length, -1))
            return true
        }
        if (code in 32..0x10ffff && Character.isValidCodePoint(code) && code !in 0xd800..0xdfff)
            return acceptText(String(Character.toChars(code)))
        return false
    }

    private fun stopLive() {
        if (rendered.isNotEmpty() && editorSnapshot() == expectedEditor) connection?.finishComposingText()
        live = false
        draft = ""
        rendered = ""
        expectedEditor = null
    }

    private fun publish(text: String) {
        val expected = expectedEditor ?: return
        if (editorSnapshot() != expected) { stopLive(); return }
        val ic = connection ?: return
        ic.beginBatchEdit()
        try {
            if (rendered.isNotEmpty()) {
                val end = expected.third
                val start = end - rendered.length
                if (expected.second != end || start < 0 ||
                    ic.getTextBeforeCursor(rendered.length, 0)?.toString() != rendered) {
                    stopLive()
                    return
                }
                if (!ic.finishComposingText() || !ic.setSelection(start, end)) {
                    stopLive()
                    return
                }
            }
            if (ic.commitText(text, 1)) {
                rendered = text
            } else {
                stopLive()
                return
            }
        } finally {
            ic.endBatchEdit()
        }
        expectedEditor = editorSnapshot()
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
        if (live) return
        preview = ""
        original = ""
        detected = null
        requested = false
        revision++
    }

    fun dispose() {
        stopLive()
        active = false
        changed()
        view.disposeComposition()
        OfflineTranslator.release()
    }

    private fun readText(): String? {
        if (!active || connection == null || ime.currentInputConnection !== connection ||
            !canTranslate(ime.currentInputEditorInfo, Settings.getValues().mIncognitoModeEnabled)) return null
        val selection = connection.getSelectedText(0)
        if (!selection.isNullOrEmpty()) return selection.toString()
        val request = ExtractedTextRequest().apply { hintMaxChars = 2001 }
        return connection.getExtractedText(request, 0)?.text?.toString()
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
        LaunchedEffect(revision, source, target, preference, live, requested, ready, draft, installedIds) {
            preview = ""
            original = ""
            message = R.string.translation_prompt
            if ((!automatic && !ready) || (!live && !requested)) return@LaunchedEffect
            delay(400)
            if (live && draft.isEmpty()) {
                if (automatic) detected = null
                if (rendered.isNotEmpty()) publish("")
                return@LaunchedEffect
            }
            val text = if (live) draft else readText()
            if (text.isNullOrBlank()) return@LaunchedEffect
            if (text.length > 2000) {
                message = R.string.translation_limit
                return@LaunchedEffect
            }
            message = R.string.translation_wait
            try {
                val from = if (automatic) detect(text) else source
                if (from == null) {
                    detected = null
                    message = R.string.translation_uncertain
                    return@LaunchedEffect
                }
                detected = from
                val path = chooseTranslationRoute(packages, from, target, preference, installedIds)
                if (path.isEmpty() || path.any { !it.status.value.installed }) return@LaunchedEffect
                val translated = OfflineTranslator.translate(normalizeTranslationInput(text, from), path)
                if (translated.isBlank()) {
                    message = R.string.translation_error
                } else if (live && draft == text) {
                    publish(translated)
                    preview = translated
                } else if (!live && readText() == text) {
                    original = text
                    preview = translated
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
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
                    source = it
                    changed()
                    requested = true
                }
                val swap = stringResource(R.string.translation_swap)
                TextButton(onClick = {
                    val oldTarget = target
                    target = origin ?: return@TextButton
                    source = oldTarget
                    changed()
                    requested = true
                }, enabled = origin != null && chooseTranslationRoute(packages, target, origin, preference, installedIds).isNotEmpty(),
                    modifier = Modifier.semantics { contentDescription = swap }) { Text("⇄") }
                Language(target, targetLanguages,
                    locale, R.string.translation_target, Modifier.weight(1f)) {
                    target = it
                    changed()
                    requested = true
                }
            }
            if (hasOnnx) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.translation_engine), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(6.dp))
                    EngineSelector(preference) {
                        preference = it
                        changed()
                        requested = true
                    }
                    if (steps.isNotEmpty()) {
                        Text(steps.map { it.engineName }.distinct().joinToString(" + "),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (live) {
                Text(
                    draft.ifEmpty { "…" },
                    modifier = Modifier.fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .heightIn(min = 24.dp, max = 60.dp)
                        .verticalScroll(rememberScrollState()),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val missingState = missing?.status?.value
                val text = when {
                    origin != null && steps.isEmpty() -> stringResource(R.string.translation_no_pair)
                    missingState?.busy == true -> missingState.progress?.let { "$it%" } ?: "…"
                    missing != null -> stringResource(R.string.translation_missing, missing.label(locale) + " · " + missing.engineName)
                    preview.isNotEmpty() -> preview
                    else -> stringResource(message)
                }
                Column(Modifier.weight(1f).heightIn(max = 74.dp).verticalScroll(rememberScrollState())) {
                    if (automatic && origin != null) {
                        Text(languageName(origin, locale), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    if (steps.size == 2) {
                        Text(stringResource(R.string.translation_via), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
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
                } else {
                    FilterChip(selected = live, onClick = {
                        if (live) stopLive() else { live = true; expectedEditor = null }
                    }, label = { Text(stringResource(R.string.translation_live)) })
                    Spacer(Modifier.width(4.dp))
                    if (live) {
                        // Live output is inserted automatically.
                    } else if (preview.isEmpty()) {
                        Button(enabled = automatic || steps.isNotEmpty(), onClick = {
                            changed()
                            requested = true
                        }) { Text(stringResource(R.string.translate)) }
                    } else {
                        Button(onClick = {
                            val result = preview
                            if (result.isNotEmpty() && readText() == original && connection != null) {
                                connection.finishComposingText()
                                if (connection.commitText(result, 1)) close.run() else changed()
                            } else changed()
                        }) { Text(stringResource(R.string.translation_insert)) }
                    }
                }
            }
        }
    }

    @Composable
    private fun EngineSelector(preference: EnginePreference, select: (EnginePreference) -> Unit) {
        var expanded by remember { mutableStateOf(false) }
        val auto = stringResource(R.string.translation_engine_auto)
        fun label(engine: EnginePreference) = if (engine == EnginePreference.AUTO) auto else engine.label
        Box {
            TextButton(onClick = { expanded = true }) { Text(label(preference) + " ▾") }
            val palette = if (Color(colors.get(ColorType.KEY_TEXT)).luminance() > 0.5f)
                darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = palette) {
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
                    properties = PopupProperties(focusable = false)) {
                    EnginePreference.entries.forEach { engine ->
                        DropdownMenuItem(text = { Text((if (preference == engine) "✓  " else "") + label(engine)) },
                            onClick = { expanded = false; select(engine) })
                    }
                }
            }
        }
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
        var expanded by remember { mutableStateOf(false) }
        val label = stringResource(description)
        val auto = stringResource(R.string.translation_auto)
        Box(modifier) {
            TextButton(onClick = { expanded = true }, modifier = Modifier.semantics { contentDescription = label }) {
                Text(if (code == "auto") auto else languageName(code, locale), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (expanded) {
                val textColor = Color(colors.get(ColorType.KEY_TEXT))
                val dark = textColor.luminance() > 0.5f
                val palette = if (dark) darkColorScheme() else lightColorScheme()
                val frosted = FrostedGlassHelper.isFrostedTheme(ime)
                DisposableEffect(frosted) {
                    val blur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        frosted && view.isHardwareAccelerated
                    if (blur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val radius = 8f * view.resources.displayMetrics.density
                        view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
                    }
                    onDispose {
                        if (blur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) view.setRenderEffect(null)
                    }
                }
                val recentKey = "translation_recent_" + description
                val recent = remember { prefs.getString(recentKey, "").orEmpty().split(",") }
                val ordered = (listOf("auto").filter { it in languages } +
                    listOf(code) + recent + languages).distinct().filter { it in languages }
                Popup(popupPositionProvider = remember {
                    object : PopupPositionProvider {
                        override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                            layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                            return IntOffset(
                                ((windowSize.width - popupContentSize.width) / 2).coerceAtLeast(0),
                                ((windowSize.height - popupContentSize.height) / 2).coerceAtLeast(0)
                            )
                        }
                    }
                },
                    onDismissRequest = { expanded = false },
                    properties = PopupProperties(focusable = false)) {
                    MaterialTheme(colorScheme = palette) {
                        Surface(
                            modifier = Modifier.width(280.dp).heightIn(max = 340.dp),
                            shape = RoundedCornerShape(24.dp),
                            color = palette.surface.copy(alpha = if (frosted) 0.94f else 1f),
                            shadowElevation = 8.dp
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(label, modifier = Modifier.align(Alignment.CenterHorizontally),
                                    style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(8.dp))
                                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                                    ordered.forEach { language ->
                                        Surface(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                                .clickable {
                                                    prefs.edit().putString(recentKey,
                                                        (listOf(language) + recent).filter { it in languages }
                                                            .distinct().take(3).joinToString(",")).apply()
                                                    expanded = false
                                                    select(language)
                                                },
                                            shape = RoundedCornerShape(24.dp),
                                            color = if (language == code) palette.secondaryContainer else Color.Transparent
                                        ) {
                                            Text(
                                                (if (language == code) "✓  " else "") +
                                                    (if (language == "auto") "✦  " + auto else languageName(language, locale)),
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                                color = if (language == code) palette.onSecondaryContainer else palette.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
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

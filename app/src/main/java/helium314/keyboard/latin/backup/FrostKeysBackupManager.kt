// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.backup

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.UserDictionary
import helium314.keyboard.latin.common.LocaleUtils.constructLocale
import helium314.keyboard.latin.translation.TranslationModels
import androidx.core.content.FileProvider
import androidx.core.content.edit
import helium314.keyboard.dictionarypack.DictionaryPackConstants
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.latin.R
import helium314.keyboard.latin.checkVersionUpgrade
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.LayoutUtilsCustom
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.PreferenceUtils
import helium314.keyboard.latin.utils.PrefType
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.getActivity
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.protectedPrefs
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class BackupCategory(
    val id: String,
    val titleResId: Int,
    val descriptionResId: Int
) {
    THEME_APPEARANCE(
        "theme_appearance",
        R.string.backup_cat_theme_title,
        R.string.backup_cat_theme_desc
    ),
    TOOLBAR_SHORTCUTS(
        "toolbar_shortcuts",
        R.string.backup_cat_toolbar_title,
        R.string.backup_cat_toolbar_desc
    ),
    LAYOUT_FLOATING(
        "layout_floating",
        R.string.backup_cat_layout_title,
        R.string.backup_cat_layout_desc
    ),
    TYPING_PREFERENCES(
        "typing_preferences",
        R.string.backup_cat_typing_title,
        R.string.backup_cat_typing_desc
    ),
    DICTIONARIES_DATA(
        "dictionaries_data",
        R.string.backup_cat_dictionaries_title,
        R.string.backup_cat_dictionaries_desc
    ),
    TRANSLATION("translation", R.string.backup_cat_translation_title, R.string.backup_cat_translation_desc)
}

data class BackupInspectionResult(
    val isValid: Boolean,
    val isLegacyZip: Boolean = false,
    val appVersion: String = "",
    val createdAt: String = "",
    val availableCategories: Set<BackupCategory> = emptySet(),
    val modelIds: List<String> = emptyList(),
    val errorMessage: String? = null
)

object FrostKeysBackupManager {

    const val FILE_EXTENSION = ".fsk"
    const val MANIFEST_FILE_NAME = "frostkeys_manifest.json"
    const val PREFS_FILE_NAME = "preferences.json"
    const val PROTECTED_PREFS_FILE_NAME = "protected_preferences.json"
    private const val PERSONAL_WORDS = "personal_dictionary.json"
    private const val TAG = "FrostKeysBackupManager"

    private val themePrefKeys = setOf(
        Settings.PREF_THEME_COLORS,
        Settings.PREF_THEME_COLORS_NIGHT,
        Settings.PREF_THEME_STYLE,
        Settings.PREF_THEME_DAY_NIGHT,
        Settings.PREF_THEME_KEY_BORDERS,
        Settings.PREF_NAVBAR_COLOR,
        Settings.PREF_KEYBOARD_CORNER_RADIUS,
        Settings.PREF_NARROW_KEY_GAPS,
        Settings.PREF_FROSTED_BLUR_RADIUS,
        Settings.PREF_FROSTED_KEY_TRANSPARENCY,
        Settings.PREF_FROSTED_COLOR_BLEND,
        Settings.PREF_FROSTED_SATURATION,
        Settings.PREF_FROSTED_BG_TRANSPARENCY,
        Settings.PREF_FROSTED_SPECIAL_VIBRANCY,
        Settings.PREF_FROSTED_ALPHABET_VIBRANCY,
        Settings.PREF_FROSTED_BLUR_RADIUS_NIGHT,
        Settings.PREF_FROSTED_KEY_TRANSPARENCY_NIGHT,
        Settings.PREF_FROSTED_COLOR_BLEND_NIGHT,
        Settings.PREF_FROSTED_SATURATION_NIGHT,
        Settings.PREF_FROSTED_BG_TRANSPARENCY_NIGHT,
        Settings.PREF_FROSTED_SPECIAL_VIBRANCY_NIGHT,
        Settings.PREF_FROSTED_ALPHABET_VIBRANCY_NIGHT,
        Settings.PREF_FROSTED_DUST_ENABLED,
        Settings.PREF_FROSTED_DUST_ALPHA,
        Settings.PREF_FROSTED_DUST_ALPHA_NIGHT,
        Settings.PREF_CUSTOM_ICON_NAMES,
        Settings.PREF_ICON_STYLE,
        Settings.PREF_SPACE_BAR_TEXT,
        Settings.PREF_FONT_SCALE,
        Settings.PREF_EMOJI_FONT_SCALE
    )

    private val toolbarPrefKeys = setOf(
        Settings.PREF_TOOLBAR_KEYS,
        Settings.PREF_PINNED_TOOLBAR_KEYS,
        Settings.PREF_QUICK_PIN_TOOLBAR_KEYS,
        Settings.PREF_PERSISTENT_TOOLBAR_KEY,
        Settings.PREF_TOOLBAR_MODE,
        Settings.PREF_TOOLBAR_CUSTOM_KEY_CODES,
        Settings.PREF_POPUP_KEYS_ORDER,
        Settings.PREF_POPUP_KEYS_HINT_ORDER,
        Settings.PREF_SHOW_POPUP_HINTS,
        Settings.PREF_SHOW_HINTS,
        Settings.PREF_MORE_POPUP_KEYS,
        Settings.PREF_TOOLBAR_SWIPE_DOWN_TO_HIDE
    )

    private val layoutPrefPrefixes = listOf(
        "floating_keyboard_",
        "one_handed_mode_",
        "split_keyboard",
        "enable_split_keyboard",
        "split_spacer_scale",
        "keyboard_height_scale",
        "bottom_row_scale",
        "bottom_padding_scale",
        "side_padding_scale"
    )

    // Never import or export secrets, private history, app-specific usage or device-specific grants.
    internal fun isSensitivePreference(key: String): Boolean {
        val name = key.lowercase(Locale.ROOT)
        return listOf("api_key", "apikey", "token", "password", "secret", "credential", "pinned_clips",
            "saved_app_subtype_", "gesture_data", "cached_gemini", "last_fetch", "screenshots_folder",
            "default_backup_restored", "version_code", "pref_enable_cloud_features").any { name.contains(it) }
    }

    internal fun fileCategory(path: String): BackupCategory? {
        if (path.isEmpty() || path.startsWith("/") || path.contains('\\') ||
            path.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        return when {
            path.matches(Regex("custom_background_image(_landscape)?(_night)?|custom_font|custom_emoji_font")) ->
                BackupCategory.THEME_APPEARANCE
            path.startsWith("layouts/") && path.substringAfterLast('/').startsWith(LayoutUtilsCustom.CUSTOM_LAYOUT_PREFIX) ->
                BackupCategory.LAYOUT_FLOATING
            path.matches(Regex("blacklists/.*\\.txt|dicts/.+/.+user\\.dict")) ->
                BackupCategory.DICTIONARIES_DATA
            // Do not include learned typing history, clipboard or gesture databases.
            else -> null
        }
    }

    internal fun categoryForKey(key: String): BackupCategory? {
        if (isSensitivePreference(key)) return null
        return when {
            key.startsWith("translation_") -> BackupCategory.TRANSLATION
            themePrefKeys.contains(key) || key.startsWith("pref_frosted_") ||
                key == Settings.PREF_NATIVE_BACKGROUND_BLUR_ONLY || key == Settings.PREF_BLUR_RENDER_OVERRIDE ||
                key.startsWith(Settings.PREF_USER_COLORS_PREFIX) ||
                key.startsWith(Settings.PREF_USER_ALL_COLORS_PREFIX) ||
                key.startsWith(Settings.PREF_USER_MORE_COLORS_PREFIX) ->
                BackupCategory.THEME_APPEARANCE
            toolbarPrefKeys.contains(key) -> BackupCategory.TOOLBAR_SHORTCUTS
            layoutPrefPrefixes.any { key.startsWith(it) } ||
                key.startsWith(Settings.PREF_LAYOUT_PREFIX) ||
                key in setOf(Settings.PREF_ENABLED_SUBTYPES, Settings.PREF_ADDITIONAL_SUBTYPES, Settings.PREF_SELECTED_SUBTYPE) ->
                BackupCategory.LAYOUT_FLOATING
            else -> BackupCategory.TYPING_PREFERENCES
        }
    }

    private fun isKeyMatchingCategory(key: String, category: BackupCategory) = categoryForKey(key) == category

    private fun installedModelIds(context: Context): List<String> =
        TranslationModels.allPackages(context).filter { it.isInstalledOnDisk() }.map { it.id }.sorted()

    fun generateDefaultFileName(): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Calendar.getInstance().time)
        return "FrostKeys_Customization_$date$FILE_EXTENSION"
    }

    fun exportBackup(context: Context, outputStream: OutputStream, selectedCategories: Set<BackupCategory>) {
        ZipOutputStream(outputStream).use { zip ->
            // 1. Write Manifest
            val manifestJson = JSONObject().apply {
                put("app", "com.orion.frostkeys")
                put("format_version", 2)
                if (BackupCategory.TRANSLATION in selectedCategories)
                    put("translation_models", JSONArray(installedModelIds(context)))
                put("extension", FILE_EXTENSION)
                put("created_at", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Calendar.getInstance().time))
                put("app_version", context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0")
                val catArray = JSONArray()
                selectedCategories.forEach { catArray.put(it.id) }
                put("categories", catArray)
            }
            zip.putNextEntry(ZipEntry(MANIFEST_FILE_NAME))
            zip.write(manifestJson.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 2. Filter and write Main Preferences
            val allPrefs = context.prefs().all
            val filteredPrefs = allPrefs.filter { entry ->
                val key = entry.key ?: return@filter false
                selectedCategories.any { cat -> isKeyMatchingCategory(key, cat) }
            }
            val prefsJson = mapToTypedJsonObject(filteredPrefs)
            zip.putNextEntry(ZipEntry(PREFS_FILE_NAME))
            zip.write(prefsJson.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 3. Filter and write Protected Preferences
            val allProtected = context.protectedPrefs().all
            val filteredProtected = allProtected.filter { entry ->
                val key = entry.key ?: return@filter false
                selectedCategories.any { cat -> isKeyMatchingCategory(key, cat) }
            }
            val protectedJson = mapToTypedJsonObject(filteredProtected)
            zip.putNextEntry(ZipEntry(PROTECTED_PREFS_FILE_NAME))
            zip.write(protectedJson.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // Preserve the directory convention of the original ZIP backup.
            val filesDir = context.filesDir
            val deviceDir = DeviceProtectedUtils.getFilesDir(context)
            val roots = if (filesDir.canonicalFile == deviceDir.canonicalFile) listOf(filesDir to "")
                else listOf(filesDir to "", deviceDir to "unprotected/")
            for ((dir, prefix) in roots) {
                dir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val path = file.relativeTo(dir).invariantSeparatorsPath
                    if (fileCategory(path)?.let { it in selectedCategories } == true &&
                        file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
                        zip.putNextEntry(ZipEntry(prefix + path))
                        file.inputStream().buffered().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
            if (BackupCategory.DICTIONARIES_DATA in selectedCategories) {
                zip.putNextEntry(ZipEntry(PERSONAL_WORDS))
                zip.write(exportPersonalWords(context).toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    fun createShareIntent(context: Context, selectedCategories: Set<BackupCategory>): Intent? {
        return try {
            val fileName = generateDefaultFileName()
            val cacheFile = File.createTempFile(fileName.removeSuffix(FILE_EXTENSION) + "_", FILE_EXTENSION, context.cacheDir)
            FileOutputStream(cacheFile).use { fos ->
                exportBackup(context, fos, selectedCategories)
            }

            val contentUri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                cacheFile
            )

            Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.share_backup_subject))
                putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_backup_text))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create share intent", t)
            null
        }
    }

    private fun readText(zip: ZipInputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = zip.read(buffer)
            if (count < 0) break
            require(out.size() + count <= 16 * 1024 * 1024) { "Backup metadata too large" }
            out.write(buffer, 0, count)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun prefEntry(name: String) = name in setOf(
        PREFS_FILE_NAME, PROTECTED_PREFS_FILE_NAME, "settings.json", "protected_settings.json"
    )

    // Both the old grouped JSON-lines ZIP and previous flat/typed .fsk are accepted.
    internal fun normalizePreferences(text: String): JSONObject {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return JSONObject()
        val direct = runCatching {
            val tokener = JSONTokener(trimmed)
            val obj = tokener.nextValue() as JSONObject
            require(tokener.nextClean() == '\u0000')
            obj
        }.getOrNull()
        if (direct != null) {
            if (direct.optString("__format__") == "typed_v2") return direct.getJSONObject("entries")
            if (direct.has("key") && direct.has("type") && direct.has("value"))
                return JSONObject().put(direct.getString("key"), direct)
            return direct
        }
        val lines = trimmed.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val result = JSONObject()
        val groups = mapOf("boolean settings" to "boolean", "int settings" to "int",
            "long settings" to "long", "float settings" to "float", "string settings" to "string",
            "string set settings" to "string_set")
        var i = 0
        while (i < lines.size) {
            val line = lines[i++]
            val type = groups[line]
            if (type != null) {
                val entries = JSONObject(lines[i++])
                entries.keys().forEach { key ->
                    result.put(key, JSONObject().put("type", type).put("value", entries.get(key)))
                }
            } else {
                val item = JSONObject(line)
                require(item.has("key") && item.has("type") && item.has("value"))
                result.put(item.getString("key"), item)
            }
        }
        return result
    }

    fun inspectBackup(context: Context, uri: Uri): BackupInspectionResult = try {
        context.contentResolver.openInputStream(uri)?.use { inspectStream(context, it) }
            ?: BackupInspectionResult(false, errorMessage = context.getString(R.string.backup_cannot_open))
    } catch (t: Exception) {
        Log.w(TAG, "Inspection error", t)
        BackupInspectionResult(false, errorMessage = context.getString(R.string.backup_invalid_format))
    }

    private fun inspectStream(context: Context, input: InputStream): BackupInspectionResult {
        var manifest: JSONObject? = null
        var hasPrefs = false
        val categories = mutableSetOf<BackupCategory>()
        val names = mutableSetOf<String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(names.add(entry.name) && names.size <= 10000)
                if (entry.isDirectory) continue
                when {
                    entry.name == MANIFEST_FILE_NAME -> manifest = JSONObject(readText(zip)).also {
                        require(it.optString("app") == "com.orion.frostkeys")
                        require(it.optInt("format_version") in 1..2)
                    }
                    prefEntry(entry.name) -> {
                        hasPrefs = true
                        normalizePreferences(readText(zip)).keys().forEach { key ->
                            categoryForKey(key)?.let(categories::add)
                        }
                    }
                    entry.name == PERSONAL_WORDS -> {
                        JSONArray(readText(zip))
                        categories.add(BackupCategory.DICTIONARIES_DATA)
                    }
                    else -> fileCategory(entry.name.removePrefix("unprotected/"))?.let(categories::add)
                }
                zip.closeEntry()
            }
        }
        val meta = manifest
        val models = meta?.optJSONArray("translation_models")?.let { arr ->
            (0 until arr.length()).map { arr.getString(it) }.distinct()
                .filter { it.matches(Regex("(onnx:)?[a-z]{4}")) }
        }.orEmpty()
        if (models.isNotEmpty()) categories.add(BackupCategory.TRANSLATION)
        return BackupInspectionResult(
            isValid = (hasPrefs || meta != null) && categories.isNotEmpty(),
            isLegacyZip = meta == null,
            appVersion = meta?.optString("app_version").orEmpty(),
            createdAt = meta?.optString("created_at").orEmpty(),
            availableCategories = categories,
            modelIds = models,
            errorMessage = if (categories.isEmpty()) context.getString(R.string.backup_invalid_format) else null
        )
    }

    fun restoreBackup(context: Context, uri: Uri, categoriesToRestore: Set<BackupCategory>) {
        val result = inspectBackup(context, uri)
        require(result.isValid && categoriesToRestore.isNotEmpty() &&
            result.availableCategories.containsAll(categoriesToRestore))
        val stream = context.contentResolver.openInputStream(uri) ?: error(context.getString(R.string.backup_cannot_open))
        runCatching { Settings.getInstance().stopListener() }
        try {
            stream.use { restoreStream(context, it, categoriesToRestore) }
        } finally {
            runCatching { Settings.getInstance().startListener() }
        }
        refreshAfterRestore(context, true)
    }

    internal fun restoreStream(context: Context, input: InputStream, categories: Set<BackupCategory>) {
        val filesDir = context.filesDir
        val deviceDir = DeviceProtectedUtils.getFilesDir(context)
        // Only restore selected, recognized entries. Never delete complete directories or clear preferences.
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                when {
                    prefEntry(entry.name) -> {
                        val prefs = if (entry.name.startsWith("protected_")) context.protectedPrefs() else context.prefs()
                        restorePreferencesJson(prefs, readText(zip), categories)
                    }
                    entry.name == PERSONAL_WORDS && BackupCategory.DICTIONARIES_DATA in categories ->
                        importPersonalWords(context, JSONArray(readText(zip)))
                    else -> {
                        val path = entry.name.removePrefix("unprotected/")
                        if (fileCategory(path)?.let { it in categories } == true) {
                            val dir = if (entry.name.startsWith("unprotected/")) deviceDir else filesDir
                            require(restoreEntryToDir(zip, dir, path))
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        PreferenceUtils.sanitizePreferences(context.prefs())
        PreferenceUtils.sanitizePreferences(context.protectedPrefs())
    }

    internal fun refreshAfterRestore(context: Context, upgrade: Boolean) {
        if (upgrade) checkVersionUpgrade(context)
        runCatching { SubtypeSettings.reloadEnabledSubtypes(context) }
        runCatching { context.sendBroadcast(Intent(DictionaryPackConstants.NEW_DICTIONARY_INTENT_ACTION)) }
        runCatching { LayoutUtilsCustom.onLayoutFileChanged() }
        runCatching { LayoutUtilsCustom.removeMissingLayouts(context) }
        runCatching { SupportedEmojis.load(context) }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching {
                KeyboardSwitcher.getInstance().setThemeNeedsReload()
                KeyboardSwitcher.getInstance().reloadKeyboard()
                (context.getActivity() as? helium314.keyboard.settings.SettingsActivity)?.prefChanged()
            }
        }
    }

    private fun exportPersonalWords(context: Context): JSONArray {
        val result = JSONArray()
        val columns = arrayOf(UserDictionary.Words.WORD, UserDictionary.Words.FREQUENCY,
            UserDictionary.Words.SHORTCUT, UserDictionary.Words.LOCALE)
        context.contentResolver.query(UserDictionary.Words.CONTENT_URI, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                result.put(JSONObject().put("word", cursor.getString(0)).put("frequency", cursor.getInt(1))
                    .put("shortcut", cursor.getString(2) ?: JSONObject.NULL).put("locale", cursor.getString(3) ?: JSONObject.NULL))
            }
        } ?: error(context.getString(R.string.backup_personal_dictionary_unavailable))
        return result
    }

    private fun importPersonalWords(context: Context, words: JSONArray) {
        for (i in 0 until words.length()) {
            val item = words.getJSONObject(i)
            val word = item.getString("word")
            if (word.isBlank()) continue
            val shortcut = if (item.isNull("shortcut")) null else item.getString("shortcut")
            val locale = if (item.isNull("locale")) null else item.getString("locale").constructLocale()
            UserDictionary.Words.addWord(context, word, item.getInt("frequency").coerceIn(1, 255), shortcut, locale)
        }
    }

    private fun restorePreferencesJson(
        prefs: SharedPreferences,
        jsonString: String,
        categoriesToRestore: Set<BackupCategory>
    ) {
        val targetObject = normalizePreferences(jsonString)
        prefs.edit {
            val keys = targetObject.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key == "__format__" || key == "entries") continue
                if (categoriesToRestore.any { isKeyMatchingCategory(key, it) }) {
                    val rawValue = targetObject.get(key)
                    if (rawValue is JSONObject && rawValue.has("type") && rawValue.has("value")) {
                        val type = rawValue.getString("type")
                        when (type) {
                            "boolean" -> putBoolean(key, rawValue.getBoolean("value"))
                            "int" -> putInt(key, rawValue.getInt("value"))
                            "long" -> putLong(key, rawValue.getLong("value"))
                            "float" -> putFloat(key, rawValue.getDouble("value").toFloat())
                            "string" -> putString(key, rawValue.getString("value"))
                            "string_set", "stringSet" -> {
                                val arr = rawValue.getJSONArray("value")
                                val set = mutableSetOf<String>()
                                for (i in 0 until arr.length()) set.add(arr.getString(i))
                                putStringSet(key, set)
                            }
                        }
                    } else {
                        // Flat JSON without explicit wrapper (e.g. from older .fsk backups)
                        val expectedType = PreferenceUtils.getExpectedPrefType(key)
                        when (expectedType) {
                            PrefType.FLOAT -> {
                                val f = when (rawValue) {
                                    is Number -> rawValue.toFloat()
                                    is String -> rawValue.toFloatOrNull()
                                    else -> null
                                }
                                if (f != null) putFloat(key, f)
                            }
                            PrefType.INT -> {
                                val i = when (rawValue) {
                                    is Number -> rawValue.toInt()
                                    is String -> rawValue.toIntOrNull()
                                    else -> null
                                }
                                if (i != null) putInt(key, i)
                            }
                            PrefType.LONG -> {
                                val l = when (rawValue) {
                                    is Number -> rawValue.toLong()
                                    is String -> rawValue.toLongOrNull()
                                    else -> null
                                }
                                if (l != null) putLong(key, l)
                            }
                            PrefType.BOOLEAN -> {
                                val b = when (rawValue) {
                                    is Boolean -> rawValue
                                    is String -> rawValue.toBooleanStrictOrNull()
                                    is Number -> rawValue.toInt() != 0
                                    else -> null
                                }
                                if (b != null) putBoolean(key, b)
                            }
                            PrefType.STRING -> {
                                if (rawValue !is JSONArray && rawValue !is JSONObject) {
                                    putString(key, rawValue.toString())
                                }
                            }
                            PrefType.STRING_SET -> {
                                if (rawValue is JSONArray) {
                                    val set = mutableSetOf<String>()
                                    for (i in 0 until rawValue.length()) {
                                        set.add(rawValue.getString(i))
                                    }
                                    putStringSet(key, set)
                                }
                            }
                            PrefType.UNKNOWN -> {
                                when (rawValue) {
                                    is Boolean -> putBoolean(key, rawValue)
                                    is Int -> putInt(key, rawValue)
                                    is Long -> putLong(key, rawValue)
                                    is Double -> putFloat(key, rawValue.toFloat())
                                    is Float -> putFloat(key, rawValue)
                                    is String -> putString(key, rawValue)
                                    is JSONArray -> {
                                        val set = mutableSetOf<String>()
                                        for (i in 0 until rawValue.length()) {
                                            set.add(rawValue.getString(i))
                                        }
                                        putStringSet(key, set)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        PreferenceUtils.sanitizePreferences(prefs)
    }

    private fun mapToTypedJsonObject(map: Map<String, Any?>): JSONObject {
        val root = JSONObject()
        val entries = JSONObject()
        map.forEach { (k, v) ->
            if (k != null && v != null) {
                val item = JSONObject()
                when (v) {
                    is Boolean -> {
                        item.put("type", "boolean")
                        item.put("value", v)
                    }
                    is Float -> {
                        item.put("type", "float")
                        item.put("value", v.toDouble())
                    }
                    is Int -> {
                        item.put("type", "int")
                        item.put("value", v)
                    }
                    is Long -> {
                        item.put("type", "long")
                        item.put("value", v)
                    }
                    is String -> {
                        item.put("type", "string")
                        item.put("value", v)
                    }
                    is Set<*> -> {
                        item.put("type", "string_set")
                        val arr = JSONArray()
                        v.forEach { if (it is String) arr.put(it) }
                        item.put("value", arr)
                    }
                    else -> {
                        item.put("type", "string")
                        item.put("value", v.toString())
                    }
                }
                entries.put(k, item)
            }
        }
        root.put("__format__", "typed_v2")
        root.put("entries", entries)
        return root
    }

    private fun restoreEntryToDir(zip: ZipInputStream, targetDir: File, relativePath: String): Boolean {
        val targetFile = File(targetDir, relativePath)
        val canonicalDir = targetDir.canonicalPath
        val canonicalFile = targetFile.canonicalPath
        if (!canonicalFile.startsWith(canonicalDir + File.separator)) {
            return false
        }
        targetFile.parentFile?.mkdirs()
        val temp = File.createTempFile("restore-", ".tmp", targetFile.parentFile)
        try {
            temp.outputStream().use { out ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 256L * 1024 * 1024) { "Backup entry too large" }
                    out.write(buffer, 0, count)
                }
            }
            check(temp.renameTo(targetFile))
            return true
        } finally {
            temp.delete()
        }
    }
}

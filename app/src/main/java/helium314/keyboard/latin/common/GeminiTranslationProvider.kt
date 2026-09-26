/*
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package helium314.keyboard.latin.common

import android.content.Context
import androidx.core.util.Preconditions
import helium314.keyboard.latin.cloud.CloudManager
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONObject
import java.util.Locale

/**
 * Provider de tradução usando Google Gemini API.
 * 
 * **Importante: Esta tradução envia o texto para os servidores do Google.**
 * O usuário deve fornecer sua própria chave API da Gemini em Configurações.
 * nenhum dado é armazenado ou logado pelo FrostKeys.
 */
class GeminiTranslationProvider : TranslationProvider {

    override val supportedLanguages: List<String>
        get() = listOf(
            "Portuguese (Brazil)", "English", "Spanish", "French", "German",
            "Italian", "Japanese", "Korean", "Chinese (Simplified)", "Russian", "Arabic"
        )

    override fun getLanguageDisplayName(languageCode: String): String {
        return languageCode
    }

    override fun isLanguageSupported(languageCode: String): Boolean {
        return languageCode.isNotBlank() && languageCode.length <= 10
    }

    /** Mapeia nome de exibição para código de modelo Gemini */
    private fun languageCodeFromDisplay(displayName: String): String {
        val lower = displayName.lowercase(Locale.US)
        return when (lower) {
            "portuguese (brazil)", "portuguese" -> "pt"
            "english", "en" -> "en"
            "spanish", "es" -> "es"
            "french", "fr" -> "fr"
            "german", "de" -> "de"
            "italian", "it" -> "it"
            "japanese", "ja" -> "ja"
            "korean", "ko" -> "ko"
            "chinese (simplified)", "chinese" -> "zh"
            "russian", "ru" -> "ru"
            "arabic", "ar" -> "ar"
            else -> "auto"
        }
    }

    override fun translate(
        text: String?,
        sourceLanguage: String?,
        targetLanguage: String,
        context: Context,
        callback: (String?) -> Unit,
        coroutineContext: CoroutineContext = kotlinx.coroutines.CoroutineContext.Empty
    ) {
        Preconditions.checkNotNull(context, "Context must not be null")
        Preconditions.checkNotNull(callback, "Callback must not be null")

        if (text?.isNotBlank() != true) {
            callback(null)
            return
        }

        val apiKey = context.prefs().getString(Settings.PREF_GEMINI_API_KEY, "") ?: ""
        if (apiKey.isBlank()) {
            callback(Exception("Gemini API key is missing. Please enter it in settings (Cloud screen)."))
            return
        }

        val targetCode = languageCodeFromDisplay(targetLanguage)
        val sourceCode = sourceLanguage?.let { languageCodeFromDisplay(it) } ?: "auto"

        coroutineScope(Dispatchers.IO) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$targetCode:generateContent?key=$apiKey"

            val prompt = """Translate the following text into $targetLanguage.
Keep the meaning, tone and formatting as close to the original as possible.

Text to translate:
${text}"""

            val payload = JSONObject().apply {
                put("contents", JSONObject().apply {
                    put("parts", JSONObject().apply {
                        put("text", prompt)
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.7)
                    put("maxOutputTokens", 1024)
                })
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val requestBody = payload.toString().toRequestBody(mediaType)
            val request = Request.Builder().url(url).post(requestBody).build()

            try {
                val response = CloudManager.executeRequest(context, CloudManager.CloudFeature.AI_WRITING_TOOLS, request)
                if (response.isSuccessful && response.body() != null) {
                    val json = JSONObject(response.body?.string() ?: "{}")
                    val candidates = json.getJSONArray("candidates")
                    if (candidates.length() > 0) {
                        val candidate = candidates.getJSONObject(0)
                        val content = candidate.getJSONObject("content")
                        val parts = content.getJSONArray("parts")
                        if (parts.length() > 0) {
                            val generatedText = parts.getJSONObject(0).getString("text")
                            callback(generatedText)
                            return@coroutineScope
                        }
                    }
                    callback("Empty response from translation service")
                } else {
                    val errorBody = response.body?.string() ?: "Unknown error"
                    callback("Translation failed: ${response.code} $errorBody")
                }
            } catch (e: Exception) {
                // Não registra o texto digitado em logs
                callback("Translation error: ${e.message}")
            }
        }
    }

    /** Retorna true se a chave API Gemini estiver configurada */
    fun hasApiKey(context: Context): Boolean {
        return context.prefs().getString(Settings.PREF_GEMINI_API_KEY, "").isNotBlank()
    }
}
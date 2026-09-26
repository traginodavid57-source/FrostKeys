/*
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package helium314.keyboard.latin.common

import kotlin.coroutines.CoroutineContext

interface TranslationProvider {

    /** Languages supported by this provider */
    val supportedLanguages: List<String>

    /** Translate the given text asynchronously.
     *  @param text text to translate (null or empty = cancel/clear)
     *  @param sourceLanguage source language code or null for auto-detect
     *  @param targetLanguage target language code
     *  @param context Android context
     *  @param callback called with translated text or error message
     *  @param coroutineContext optional coroutine context for the async operation
     */
    fun translate(
        text: String?,
        sourceLanguage: String?,
        targetLanguage: String,
        context: Context,
        callback: (String?) -> Unit,
        coroutineContext: CoroutineContext = CoroutineContext.Empty
    )

    /** Get display name for a language code */
    fun getLanguageDisplayName(languageCode: String): String

    /** Check if a language code is supported */
    fun isLanguageSupported(languageCode: String): Boolean
}
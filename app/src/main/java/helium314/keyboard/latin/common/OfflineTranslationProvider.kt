/*
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package helium314.keyboard.latin.common

import android.content.Context
import androidx.core.util.Preconditions
import helium314.keyboard.latin.common.TranslationEngine
import helium314.keyboard.latin.common.TranslationEngineFactory
import helium314.keyboard.latin.common.TranslationProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.Path
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Provedor de tradução offline que usa modelos TensorFlow Lite baixados localmente.
 * 
 * Esta é a implementação principal que substitui provedores online.
 * Funcionalidades:
 * - Download de modelos sob demanda em pacote completo
 * - Cache local persistente em app_files/translation_models/
 * - Pipeline de inferência TensorFlow Lite CPU
 * - Gestão de integridade com SHA-256 e metadados
 * - Idiomas suportados dinamicamente
 * - Configuração de download automático vs confirmado
 */
class OfflineTranslationProvider {

    // Constants for model storage
    private const val MODEL_DIR_NAME = "translation_models"
    private const val MIN_MODEL_SIZE = 1_000_000 // 1MB mínimo

    // Model package file names
    private const val MODEL_FILE = "model.tflite"
    private const val VOCAB_FILE = "vocab.txt"
    private const val MERGES_FILE = "merges.txt"
    private const val CONFIG_FILE = "config.json"

    // Supported language pairs information
    private val supportedPairs = mapOf(
        "en->pt" to "English → Portuguese",
        "pt->en" to "Português → Inglês",
        "en->es" to "English → Spanish",
        "es->en" to "Spanish → English",
        "en->fr" to "English → French",
        "fr->en" to "French → English",
        "en->de" to "English → German",
        "de->en" to "German → English",
        "en->it" to "English → Italian",
        "it->en" to "Italian → English",
        "en->ja" to "English → Japanese",
        "ja->en" to "Japanese → English",
        "en->ko" to "English → Korean",
        "ko->en" to "Korean → English",
        "en->zh" to "English → Chinese",
        "zh->en" to "Chinese → English",
        "en->ar" to "English → Arabic",
        "ar->en" to "Arabic → English"
    )

    // Supported language display names
    private val pairDisplayNames = mapOf(
        "en->pt" to "English → Portuguese",
        "pt->en" to "Português → Inglês",
        "en->es" to "English → Spanish",
        "es->en" to "Spanish → English",
        "en->fr" to "English → French",
        "fr->en" to "French → English",
        "en->de" to "English → German",
        "de->en" to "German → English",
        "en->it" to "English → Italian",
        "it->en" to "Italian → English",
        "en->ja" to "English → Japanese",
        "ja->en" to "Japanese → English",
        "en->ko" to "English → Korean",
        "ko->en" to "Korean → English",
        "en->zh" to "English → Chinese",
        "zh->en" to "Chinese → English",
        "en->ar" to "English → Arabic",
        "ar->en" to "Arabic → English"
    )

    // Constants for integrity verification
    private const val EXPECTED_MODEL_MIN_SIZE = 1_000_000 // 1MB mínimo
    private const val EXPECTED_CONFIG_VERSION = "1.0"

    // Context and providers
    private val context: Context?
    private val modelRepository: ModelRepository
    private val modelManager: ModelManager
    private val modelDownloader: ModelDownloader

    // State tracking
    private var currentPair: String? = null
    private var currentCallback: ((String?) -> Unit)? = null
    private var downloadAutoEnabled: Boolean = false

    // Callbacks for UI updates
    private var onStatusChange: ((String, String?) -> Unit)? = null
    private var onProgress: ((String, Float?) -> Unit)? = null

    /** Builder para facilitar a injeção de dependências */
    data class Builder(
        val appContext: Context,
        val modelDownloadEnabled: Boolean = true,
        val onStatusChange: ((String, String?) -> Unit)? = null,
        val onProgress: ((String, Float?) -> Unit)? = null
    )

    /** Inicializar provider com builder */
    private fun init(builder: Builder) {
        this.context = builder.appContext
        this.onStatusChange = builder.onStatusChange
        this.onProgress = builder.onProgress

        // Initialize repository with app's files directory
        val modelDir = File(builder.appContext.getFilesDir(), MODEL_DIR_NAME)
        this.modelRepository = ModelRepository(modelDir)

        // Initialize manager
        this.modelManager = ModelManager(
            repository = modelRepository,
            downloader = ModelDownloader(
                repository = modelRepository,
                downloadUrlProvider = { languagePair ->
                    // URLs para modelos - em produção seriam URLs reais
                    // apontando para um serviço de download de modelos
                    "https://models.frostkeys.example/translation/${languagePair}.pkg"
                }
            ),
            engine = TranslationEngine()
        )

        this.downloadAutoEnabled = false // Será sobrescrito pelas preferências
    }

    /** Builder para facilitar a injeção de dependências */
    companion object {
        /** Criar instância do provider */
        fun create(builder: Builder): OfflineTranslationProvider {
            val instance = OfflineTranslationProvider()
            instance.init(builder)
            return instance
        }
    }

    // TranslationProvider interface methods

    override val supportedLanguages: List<String>
        get() = supportedPairs.values.toList()

    override fun getLanguageDisplayName(languageCode: String): String {
        return languageCode
    }

    override fun isLanguageSupported(languageCode: String): Boolean {
        return supportedPairs.keys.any { it.startsWith(languageCode) || languageCode == it } ||
               supportedPairs.values.any { it == languageCode }
    }

    /** Obtém informações sobre um par de idiomas */
    fun getPairInfo(languagePair: String): String? {
        return supportedPairs[languagePair]
    }

    /** Lista todos os pares de idiomas com status */
    fun getAllPairStatus(): List<String> {
        return supportedPairs.entries.map { " ${it.value} - ${if (modelRepository.isModelInstalled(it.key)) "instalado" : "não instalado"} " }.toList()
    }

    /** Traduzir texto usando modelo offline */
    suspend fun translate(
        languagePair: String,
        text: String,
        callback: (String?) -> Unit
    ) {
        Preconditions.checkNotNull(text, "Text must not be null")
        Preconditions.checkNotNull(callback, "Callback must not be null")

        currentPair = languagePair
        currentText = text
        currentCallback = callback

        try {
            // Verificar se modelo está instalado
            if (!modelRepository.isModelInstalled(languagePair)) {
                currentPair = null
                currentText = null
                currentCallback = null
                // Solicitar download
                downloadModel(languagePair) { success ->
                    if (success && currentCallback != null) {
                        // Modelo baixado, tentar traduzir
                        translate(languagePair, text, callback)
                    } else if (currentCallback != null) {
                        callback("Falha ao baixar modelo. Verifique a conexão.")
                    }
                }
                return
            }

            // Modelo instalado - tentar traduzir
            currentCallback = callback

            // Obtain engine and attempt translation
            val engine = TranslationEngineFactory.getEngine(languagePair, context!!)

            // Se engine não estiver inicializado com modelo, tentar inicializar
            if (!engine.isModelLoaded) {
                // Caminho do modelo - baseado no par de idiomas
                val modelDir = context!.filesDir
                val modelPath = File(modelDir, "translation_${languagePair}.tflite")

                if (modelPath.exists()) {
                    engine.loadModel(modelPath, context, languagePair)
                } else {
                    callback("Arquivo de modelo não encontrado: ${modelPath.path}")
                    currentCallback = null
                    currentPair = null
                    currentText = null
                    return
                }
            }

            // Executar tradução usando o pipeline real
            currentText = text
            engine.translateReal(text) { result ->
                // Atualizar estado
                currentCallback = null
                currentText = null
                currentPair = null
                callback(result)
            }
        } catch (e: Exception) {
            currentCallback = null
            currentText = null
            currentPair = null
            callback("Erro: ${e.message}")
        }
    }

    /** Baixar modelo para um par de idiomas */
    suspend fun downloadModel(
        languagePair: String,
        onProgress: (Float?) -> Unit = null,
        onCancellable: () -> Boolean = { false }
    ): Boolean {
        currentPair = languagePair

        // Verificar se já está instalado
        if (modelRepository.isModelInstalled(languagePair)) {
            currentPair = null
            return true
        }

        // Verificar configuração de download automático
        if (downloadAutoEnabled) {
            return modelManager.download(languagePair) { progress ->
                onProgress?.invoke(progress)
            }
        } else {
            // Solicitar permissão ao usuário
            onStatusChange?.invoke(
                "download_prompt",
                "Modelo para $languagePair não instalado. Deseja baixar?"
            )
            currentPair = null
            return false
        }
    }

    /** Cancelar download em andamento */
    fun cancelDownload(): Boolean {
        currentPair = null
        return false // Implementação dependente
    }

    /** Remover modelo instalado */
    fun removeInstalledModel(languagePair: String) {
        modelManager.removeInstalledModel(languagePair)
        onStatusChange?.invoke("model_removed", languagePair)
    }

    /** Atualizar modelo */
    fun updateModel(languagePair: String, onProgress: (Float?) -> Unit) {
        modelManager.updateModel(languagePair) { progress ->
            onProgress?.invoke(progress)
        }
    }

    /** Obtém tamanho aproximado do modelo instalado */
    fun getModelSize(languagePair: String): Long? {
        return modelRepository.modelSize(languagePair)
    }

    /** Verificar se modelo pode ser instalado (espaco disponível) */
    fun canInstallModel(languagePair: String, modelEstimatedSize: Long): Boolean {
        val availableSpace = context?.filesDir?.totalSpace ?: 0
        return modelRepository.hasSpaceFor(modelEstimatedSize, availableSpace)
    }

    /** Obtém display name para par de idiomas */
    fun getPairDisplayName(languagePair: String): String {
        return supportedPairs[languagePair] ?: languagePair
    }

    /** Verificar se todos os arquivos do pacote de modelo existem */
    private fun areModelFilesPresent(languagePair: String): Boolean {
        val modelDir = File(context!.filesDir, MODEL_DIR_NAME)
        val modelFile = File(modelDir, MODEL_FILE)
        val vocabFile = File(modelDir, VOCAB_FILE)
        val mergesFile = File(modelDir, MERGES_FILE)
        val configFile = File(modelDir, CONFIG_FILE)

        return modelFile.exists() && modelFile.length() > 0 &&
               (vocabFile.exists() || mergesFile.exists() || vocabFile.length() > 0)
    }

    /** Calcular SHA-256 de um arquivo */
    private fun fileSha256(file: File): String? {
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val fos = FileInputStream(file)
            val digestOutput = digest.digest(fos.bufferedReader().readBytes())
            fos.close()
            return digestOutput.joinToString("") { "%02it".format(it) }
        } catch (e: Exception) {
            null
        }
    }
}
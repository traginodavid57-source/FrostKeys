// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.optimaize.langdetect.LanguageDetectorBuilder
import com.optimaize.langdetect.ngram.NgramExtractors
import com.optimaize.langdetect.profiles.LanguageProfileReader
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.cloud.CloudManager
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TranslationModelsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun packageLifecycleKeepsVerifiedFilesAfterFailureOrCancellation() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val prefs = app.prefs()
        val key = CloudManager.PREF_ENABLE_CLOUD_FEATURES
        val original = prefs.getBoolean(key, false)
        val file = ModelFile("lex", "test", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        var data = "abd"
        var cancel = false
        lateinit var model: TranslationModels.ModelPackage
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (cancel) model.cancel()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(data.toResponseBody()).build()
        }.build()
        model = TranslationModels.ModelPackage(app, folder.root, "enpt", listOf(file), client)
        suspend fun idle() = withTimeout(5000) { model.status.first { !it.busy } }
        try {
            idle()
            prefs.edit().putBoolean(key, false).commit()
            model.download()
            assertFalse(model.status.value.busy)
            prefs.edit().putBoolean(key, true).commit()
            model.download()
            assertTrue(idle().failed)
            assertFalse(model.directory.exists())
            data = "abc"
            model.download()
            assertTrue(idle().installed)
            model.verify()
            data = "abd"
            model.download()
            assertTrue(idle().failed)
            model.verify()
            cancel = true
            model.download()
            assertTrue(idle().installed)
            model.verify()
            model.delete()
            assertEquals(0L, idle().bytes)
            assertFalse(model.directory.exists())
        } finally {
            prefs.edit().putBoolean(key, original).commit()
        }
    }

    @Test
    fun routesUseOnlyAvailableDirections() {
        val models = TranslationModels.catalog(ApplicationProvider.getApplicationContext())
        assertEquals(listOf("enpt"), route(models.keys, "en", "pt"))
        assertEquals(listOf("pten"), route(models.keys, "pt", "en"))
        assertEquals(listOf("pten", "enes"), route(models.keys, "pt", "es"))
        assertEquals(listOf("esen", "enpt"), route(models.keys, "es", "pt"))
        assertTrue(route(models.keys, "en", "en").isEmpty())
        if (!BergamotBridge.supportsExtendedModels) assertTrue(route(models.keys, "en", "nb").isEmpty())
        assertEquals(listOf("ennl"), route(models.keys, "en", "nl"))
        assertEquals(listOf("nlen", "enpt"), route(models.keys, "nl", "pt"))
        assertEquals(listOf("pten", "enhi"), route(models.keys, "pt", "hi"))
        assertEquals(listOf("ruen", "enpt"), route(models.keys, "ru", "pt"))
        if (BergamotBridge.supportsExtendedModels) {
            assertEquals(listOf("enru"), route(models.keys, "en", "ru"))
            assertEquals(110, models.size)
        } else {
            assertTrue(route(models.keys, "en", "ru").isEmpty())
            assertEquals(70, models.size)
        }
    }

    @Test
    fun extendedCatalogPreservesLegacyAndSupportsSplitVocabularies() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val previous = readModelDefinitions(app, false)
        val extended = readModelDefinitions(app, true)
        assertEquals(70, previous.size)
        assertEquals(110, extended.size)
        previous.forEach { (pair, files) -> assertEquals(files, extended[pair]) }
        assertEquals(listOf("model.bin", "lex.bin", "srcvocab.spm", "trgvocab.spm"),
            extended.getValue("enja").map { it.localName })
        assertEquals(listOf("model.bin", "lex.bin", "vocab.spm"),
            extended.getValue("jaen").map { it.localName })
        assertEquals(listOf("pten", "enja"), route(extended.keys, "pt", "ja"))
        assertEquals(listOf("koen", "enpt"), route(extended.keys, "ko", "pt"))
        assertEquals(listOf("enru"), route(extended.keys, "en", "ru"))
    }

    @Test
    fun coordinatorCanSwitchBackendsBetweenSteps() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val file = ModelFile("model", "test", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        class FakeEngine : TranslationEngine {
            var releases = 0
            override fun init(directory: File, direction: String) = true
            override fun translate(text: String, direction: String) = "$text|$direction"
            override fun cancel() {}
            override fun release() { releases++ }
        }
        val first = FakeEngine()
        val second = FakeEngine()
        fun makePackage(pair: String, engine: TranslationEngine): TranslationModels.ModelPackage {
            val dir = File(folder.root, pair)
            check(dir.mkdir())
            File(dir, file.localName).writeText("abc")
            return TranslationModels.ModelPackage(app, folder.root, pair, listOf(file), engine = engine)
        }
        val a = makePackage("pten", first)
        val b = makePackage("enhi", second)
        try {
            withTimeout(5000) {
                a.status.first { !it.busy }
                b.status.first { !it.busy }
            }
            assertEquals("hello|pt->en|en->hi", OfflineTranslator.translate("hello", listOf(a, b)))
            assertEquals(1, first.releases)
            assertEquals(0, second.releases)
        } finally {
            TranslationModels.engineLock.withLock {
                OfflineTranslator.unload(a.directory)
                OfflineTranslator.unload(b.directory)
            }
        }
        assertEquals(1, second.releases)
    }

    @Test
    fun onnxCatalogUsesPinnedQuantizedModelsAndUniquePaths() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val definitions = readOnnxDefinitions(app)
        assertEquals(66, definitions.size)
        assertTrue(definitions.keys.containsAll(setOf("enzh", "zhen", "enes", "esen",
            "ende", "ruen", "enhi", "koen", "enxh", "node")))
        assertTrue(definitions.values.all { it.license in setOf("apache-2.0", "cc-by-4.0") })
        assertEquals("cc-by-4.0", definitions.getValue("zhen").license)
        definitions.forEach { (pair, definition) ->
            assertEquals(setOf("config.json", "generation.json", "tokenmap.json", "srcvocab.spm",
                "trgvocab.spm", "encoder.onnx", "decoder.onnx"), definition.files.map { it.localName }.toSet())
            definition.files.forEach {
                assertTrue(it.downloadUrl(pair).matches(Regex("https://huggingface.co/Xenova/opus-mt-[a-z-]+/resolve/[a-f0-9]{40}/.+")))
                assertTrue(it.hash.matches(Regex("[a-f0-9]{64}")))
                assertTrue(it.size > 0)
            }
            assertTrue(definition.files.single { it.key == "decoder" }.name.contains("merged_quantized"))
        }
    }

    @Test
    fun automaticRoutingPrefersInstalledPackagesAndCanMixEngines() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        fun model(pair: String, onnx: Boolean = false) = TranslationModels.ModelPackage(
            app, File(folder.root, if (onnx) "onnx" else "bergamot"), pair, emptyList(),
            engine = if (onnx) OnnxTranslationEngine else BergamotTranslationEngine,
            id = if (onnx) "onnx:$pair" else pair,
        )
        val models = listOf(model("pten"), model("enes"), model("enes", true), model("enzh", true))
        fun select(source: String, target: String, pref: EnginePreference, vararg installed: String) =
            chooseTranslationRoute(models, source, target, pref, installed.toSet()).map { it.id }
        assertEquals(listOf("enes"), select("en", "es", EnginePreference.AUTO))
        assertEquals(listOf("onnx:enes"), select("en", "es", EnginePreference.AUTO, "onnx:enes"))
        assertEquals(listOf("onnx:enes"), select("en", "es", EnginePreference.ONNX, "enes"))
        assertEquals(listOf("pten", "onnx:enzh"),
            select("pt", "zh", EnginePreference.AUTO, "pten", "onnx:enzh"))
        assertTrue(select("pt", "zh", EnginePreference.ONNX, "pten", "onnx:enzh").isEmpty())
    }

    @Test
    fun downloadsUsePinnedOrigins() {
        val classic = ModelFile("vocab", "vocab.enpt.spm", 1, "hash")
        assertEquals(
            "https://storage.googleapis.com/bergamot-models-sandbox/0.3.3/enpt/vocab.enpt.spm",
            classic.downloadUrl("enpt"),
        )
        val additional = classic.copy(attachmentLocation = "main-workspace/translations-models/test.spm")
        assertEquals(
            "https://firefox-settings-attachments.cdn.mozilla.net/main-workspace/translations-models/test.spm",
            additional.downloadUrl("ennl"),
        )
    }

    @Test
    fun verificationRejectsCorruptionAndWrongSize() {
        val file = ModelFile("lex", "test", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        file.verify("abc".byteInputStream())
        for (bad in listOf("ab", "abd", "abcd")) {
            assertFailsWith<IOException> { file.verify(bad.byteInputStream()) }
        }
    }

    @Test
    fun autoDetectionHandlesPortugueseChatAbbreviations() {
        val detector = LanguageDetectorBuilder.create(NgramExtractors.standard())
            .withProfiles(LanguageProfileReader().readAllBuiltIn())
            .minimalConfidence(0.7)
            .build()
        assertEquals("pt", detectTranslationLanguage(detector, "Oi como vc está?"))
        assertEquals("pt", detectTranslationLanguage(detector, "Olá, como você está?"))
        assertEquals("en", detectTranslationLanguage(detector, "Hey how are you?"))
        assertEquals("es", detectTranslationLanguage(detector, "Buenos días"))
        assertEquals(null, detectTranslationLanguage(detector, "vc"))
    }

    @Test
    fun sensitiveFieldsAreBlockedBeforeReading() {
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        assertTrue(canTranslate(info, false))
        assertFalse(canTranslate(info, true))
        assertFalse(canTranslate(null, false))
        info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        assertFalse(canTranslate(info, false))
        info.imeOptions = 0
        for (variation in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
        )) {
            info.inputType = InputType.TYPE_CLASS_TEXT or variation
            assertFalse(canTranslate(info, false))
        }
        info.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        assertFalse(canTranslate(info, false))
    }
}

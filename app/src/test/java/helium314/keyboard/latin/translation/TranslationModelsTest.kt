// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TranslationModelsTest {
    @Test
    fun routesUseOnlyAvailableDirections() {
        val models = TranslationModels.catalog(ApplicationProvider.getApplicationContext())
        assertEquals(listOf("enpt"), route(models.keys, "en", "pt"))
        assertEquals(listOf("pten"), route(models.keys, "pt", "en"))
        assertEquals(listOf("pten", "enes"), route(models.keys, "pt", "es"))
        assertEquals(listOf("esen", "enpt"), route(models.keys, "es", "pt"))
        assertTrue(route(models.keys, "en", "en").isEmpty())
        assertTrue(route(models.keys, "en", "nb").isEmpty())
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

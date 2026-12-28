// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.backup

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class FrostKeysBackupManagerTest {
    @Test fun legacyGroupedPreferencesKeepTypes() {
        val data = """
            boolean settings
            {"auto_correct":true}
            int settings
            {"integer":42}
            long settings
            {"long":5000000000}
            float settings
            {"float":0.5}
            string settings
            {"translation_source":"pt","pref_gemini_api_key":"example"}
            string set settings
            {"set":["a","b"]}
        """.trimIndent()
        val parsed = FrostKeysBackupManager.normalizePreferences(data)
        assertEquals("boolean", parsed.getJSONObject("auto_correct").getString("type"))
        assertEquals(5000000000L, parsed.getJSONObject("long").getLong("value"))
        assertEquals("pt", parsed.getJSONObject("translation_source").getString("value"))
        assertEquals("string_set", parsed.getJSONObject("set").getString("type"))
    }

    @Test fun oldTypedAndFlatFormats() {
        val typed = FrostKeysBackupManager.normalizePreferences(
            """{"__format__":"typed_v2","entries":{"translation_target":{"type":"string","value":"en"}}}"""
        )
        assertEquals("en", typed.getJSONObject("translation_target").getString("value"))
        val flat = FrostKeysBackupManager.normalizePreferences("""{"translation_engine":"AUTO"}""")
        assertEquals("AUTO", flat.getString("translation_engine"))
        val lines = FrostKeysBackupManager.normalizePreferences(
            """{"key":"first","type":"int","value":1}""" + "\n" +
                """{"key":"second","type":"int","value":2}"""
        )
        assertEquals(2, lines.getJSONObject("second").getInt("value"))
    }

    @Test fun categoryIsolationAndPrivacy() {
        with(FrostKeysBackupManager) {
            assertEquals(BackupCategory.TRANSLATION, categoryForKey("translation_source"))
            assertEquals(BackupCategory.LAYOUT_FLOATING, categoryForKey("enabled_subtypes"))
            assertEquals(BackupCategory.THEME_APPEARANCE, categoryForKey("theme_colors"))
            listOf("pref_gemini_api_key", "pref_klipy_api_key", "pinned_clips",
                "pref_enable_cloud_features", "saved_app_subtype_sample", "change_screenshots_folder").forEach {
                assertNull(categoryForKey(it))
            }
            assertEquals(BackupCategory.THEME_APPEARANCE, fileCategory("custom_font"))
            assertEquals(BackupCategory.LAYOUT_FLOATING, fileCategory("layouts/main/custom.test."))
            assertEquals(BackupCategory.DICTIONARIES_DATA, fileCategory("dicts/pt/mainuser.dict"))
            assertNull(fileCategory("heliboard.db"))
            assertNull(fileCategory("layouts/../custom.test."))
            assertNull(fileCategory("UserHistoryDictionary/words.body"))
        }
    }
}

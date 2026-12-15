package dev.digitalcloset.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AppLanguageTest {
    @Test
    fun systemLanguageUsesSpanishVariantsAndFallsBackToEnglish() {
        assertEquals(AppLanguage.SPANISH, LanguagePreference.SYSTEM.resolve("es-MX"))
        assertEquals(AppLanguage.SPANISH, LanguagePreference.SYSTEM.resolve("ES_ar"))
        assertEquals(AppLanguage.ENGLISH, LanguagePreference.SYSTEM.resolve("en-US"))
        assertEquals(AppLanguage.ENGLISH, LanguagePreference.SYSTEM.resolve("fr-FR"))
        assertEquals(AppLanguage.ENGLISH, LanguagePreference.SYSTEM.resolve(""))
    }

    @Test
    fun explicitChoiceOverridesSystemAndCanReturnToAutomatic() {
        var saved: String? = null
        fun store() = LanguagePreferenceStore({ saved }, { saved = it })
        assertEquals(LanguagePreference.SYSTEM, store().load())
        store().save(LanguagePreference.SPANISH)
        assertEquals("es", saved)
        assertEquals(AppLanguage.SPANISH, store().load().resolve("en"))
        store().save(LanguagePreference.ENGLISH)
        assertEquals(AppLanguage.ENGLISH, store().load().resolve("es"))
        store().save(LanguagePreference.SYSTEM)
        assertEquals(AppLanguage.SPANISH, store().load().resolve("es"))
        assertEquals(AppLanguage.ENGLISH, store().load().resolve("en"))
        saved = "unknown"
        assertEquals(LanguagePreference.SYSTEM, store().load())
    }

    @Test
    fun everyMessageHasAnEnglishAndSpanishTranslation() {
        UiText.entries.forEach { key ->
            assertTrue(AppStrings(AppLanguage.ENGLISH)[key].isNotBlank(), key.name)
            assertTrue(AppStrings(AppLanguage.SPANISH)[key].isNotBlank(), key.name)
            assertNotEquals(AppStrings(AppLanguage.ENGLISH)[key], AppStrings(AppLanguage.SPANISH)[key], key.name)
        }
        assertEquals("1 prenda en esta demo", AppStrings(AppLanguage.SPANISH).demoCount(1))
        assertEquals("2 garments in this demo", AppStrings(AppLanguage.ENGLISH).demoCount(2))
        assertEquals("Prenda superior", AppStrings(AppLanguage.SPANISH).category("top"))
    }

    @Test
    fun changingLanguageTranslatesPresentationWithoutChangingGarmentData() {
        val spanish = AppStrings(AppLanguage.SPANISH)
        val english = AppStrings(AppLanguage.ENGLISH)
        assertEquals("Camisa azul de lino", spanish.garmentName(sampleGarments.first()))
        assertEquals("Blue linen shirt", sampleGarments.first().name)
        val userGarment = Garment("local-1", "My blue shirt", Category.TOP)
        assertEquals("My blue shirt", spanish.garmentName(userGarment))
        assertEquals("Tops", english.demoCategory(userGarment.category))
        assertEquals("Prenda superior", spanish.demoCategory(userGarment.category))
        assertEquals(Category.TOP, userGarment.category)
        assertEquals("Prenda superior + Prenda inferior", spanish.missingItem("top + bottom"))
        assertEquals("Prenda de una pieza", spanish.missingItem("one_piece"))
        assertEquals("Un conjunto completo con las prendas disponibles en tu clóset.",
            spanish.outfitExplanation("A complete outfit from available closet pieces."))
        assertEquals("A complete outfit from available closet pieces.",
            english.outfitExplanation("A complete outfit from available closet pieces."))
        assertEquals("Tu clóset (2)", spanish.closetCount(2))
        assertEquals("Your closet (2)", english.closetCount(2))
    }
}

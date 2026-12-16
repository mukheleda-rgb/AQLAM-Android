package com.aqlam.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSearchTest {
    @Test fun blankOrWhitespacePreservesAllSettingsInSidebarOrder() {
        assertEquals(SettingsSectionKey.entries, SettingsSearch.matches("   ").toList())
    }

    @Test fun englishSearchFindsControlsEvenWithoutExactHeading() {
        assertEquals(setOf(SettingsSectionKey.TYPOGRAPHY), SettingsSearch.matches("OTF license"))
        assertEquals(setOf(SettingsSectionKey.LIBRARY), SettingsSearch.matches("cover size"))
        assertEquals(setOf(SettingsSectionKey.APPEARANCE), SettingsSearch.matches("PANORAMIC BL"))
        assertEquals(setOf(SettingsSectionKey.HOME), SettingsSearch.matches("tab transition"))
    }

    @Test fun arabicDecorationAndSpellingVariantsMatchAndBothLanguagesCanBeMixed() {
        assertEquals(setOf(SettingsSectionKey.ERROR_LOG), SettingsSearch.matches("سِجِلّ الأَخْطَـاءِ"))
        assertEquals(setOf(SettingsSectionKey.BOOK_ACCESS), SettingsSearch.matches("فـَحْص الذاكره"))
        assertEquals(setOf(SettingsSectionKey.BACKUP), SettingsSearch.matches("اسْتِعادَة zip"))
        assertEquals(setOf(SettingsSectionKey.READER), SettingsSearch.matches("هوامش تذكيرات"))
    }

    @Test fun removedBrandOptionsNoLongerAppearInSettingsSearch() {
        assertEquals(emptySet<SettingsSectionKey>(), SettingsSearch.matches("title effect"))
        assertEquals(emptySet<SettingsSectionKey>(), SettingsSearch.matches("تأثير الاسم"))
    }

    @Test fun allTokensMustMatchTheSameSection() {
        assertEquals(emptySet<SettingsSectionKey>(), SettingsSearch.matches("panoramic OTF"))
        assertEquals(emptySet<SettingsSectionKey>(), SettingsSearch.matches("nonexistent tool"))
    }
}

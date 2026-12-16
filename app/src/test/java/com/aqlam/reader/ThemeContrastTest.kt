package com.aqlam.reader

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun passes(foreground: Color, background: Color, minimum: Double, name: String) {
        val actual = aqlamContrastRatio(foreground, background)
        assertTrue("$name contrast $actual is below $minimum", actual >= minimum)
    }

    @Test fun allTenThemesHaveReadableLightAndDarkSchemes() {
        val names = listOf(
            "Midnight Mint", "Ocean Blue", "Royal Purple", "Sunset", "Emerald",
            "Rose", "Graphite", "Amber", "Arctic", "Neon",
        )
        assertEquals(names, aqlamThemeNames)
        assertEquals(10, aqlamThemeSeeds.size)
        for (dark in listOf(false, true)) {
            val colors = aqlamThemeSeeds.map { aqlamColorScheme(dark, it) }
            assertEquals(10, colors.map { it.primary }.toSet().size)
            colors.forEachIndexed { i, scheme ->
                val theme = "${names[i]}/${if (dark) "dark" else "light"}"
                val textPairs = listOf(
                    Triple("primary", scheme.onPrimary, scheme.primary),
                    Triple("primary container", scheme.onPrimaryContainer, scheme.primaryContainer),
                    Triple("secondary", scheme.onSecondary, scheme.secondary),
                    Triple("secondary container", scheme.onSecondaryContainer, scheme.secondaryContainer),
                    Triple("tertiary", scheme.onTertiary, scheme.tertiary),
                    Triple("tertiary container", scheme.onTertiaryContainer, scheme.tertiaryContainer),
                    Triple("error", scheme.onError, scheme.error),
                    Triple("error container", scheme.onErrorContainer, scheme.errorContainer),
                    Triple("background", scheme.onBackground, scheme.background),
                    Triple("inverse surface", scheme.inverseOnSurface, scheme.inverseSurface),
                    Triple("inverse primary", scheme.inversePrimary, scheme.inverseSurface),
                )
                textPairs.forEach { (role, fg, bg) -> passes(fg, bg, 4.5, "$theme $role") }
                val surfaces = listOf(
                    scheme.surface, scheme.surfaceVariant, scheme.surfaceDim, scheme.surfaceBright,
                    scheme.surfaceContainerLowest, scheme.surfaceContainerLow, scheme.surfaceContainer,
                    scheme.surfaceContainerHigh, scheme.surfaceContainerHighest,
                )
                surfaces.forEachIndexed { n, background ->
                    passes(scheme.onSurface, background, 4.5, "$theme surface $n")
                    passes(scheme.onSurfaceVariant, background, 4.5, "$theme surface variant $n")
                    passes(scheme.primary, background, 4.5, "$theme primary on surface $n")
                    passes(scheme.secondary, background, 4.5, "$theme secondary on surface $n")
                    passes(scheme.tertiary, background, 4.5, "$theme tertiary on surface $n")
                    passes(scheme.outline, background, 3.0, "$theme outline $n")
                    passes(scheme.outlineVariant, background, 3.0, "$theme subtle outline $n")
                }
            }
        }
    }

    @Test fun paperInkWorksForExistingPaperAndOverlayVariants() {
        val papers = listOf(
            Color(0xFFF5E8CD), Color(0xFF16191D), Color(0xFFDFE9D9), Color(0xFF777777),
        )
        for (paper in papers) {
            passes(aqlamPaperInk(paper), paper, 4.5, "paper")
            passes(aqlamReadableColor(Color.White.copy(alpha = .35f), paper), paper, 4.5, "overlay")
        }
        assertEquals(21.0, aqlamContrastRatio(Color.Black, Color.White), .000001)
        assertEquals(1.0, aqlamContrastRatio(Color.Black.copy(alpha = 0f), Color.White), .000001)
        assertEquals(Color.Black, aqlamReadableColor(Color.Black, Color.White))
    }

    @Test fun typographyAppliesChosenFamilyWithoutChangingMaterialSizesOrWeights() {
        fun slots(t: Typography) = listOf(
            t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall,
            t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall,
            t.labelLarge, t.labelMedium, t.labelSmall,
        )
        val original = slots(Typography())
        val chosen = slots(aqlamTypography(FontFamily.Serif))
        assertEquals(15, chosen.size)
        original.zip(chosen).forEach { (before, after) ->
            assertEquals(FontFamily.Serif, after.fontFamily)
            assertEquals(before.fontSize, after.fontSize)
            assertEquals(before.fontWeight, after.fontWeight)
            assertEquals(before.lineHeight, after.lineHeight)
        }
    }
}

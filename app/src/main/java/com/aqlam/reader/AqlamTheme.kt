package com.aqlam.reader

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.text.font.FontFamily
import kotlin.math.pow

internal val aqlamThemeNames = listOf(
    "Midnight Mint", "Ocean Blue", "Royal Purple", "Sunset", "Emerald",
    "Rose", "Graphite", "Amber", "Arctic", "Neon",
)

internal val aqlamThemeSeeds = listOf(
    Color(0xFF70D6B4), Color(0xFF70B9FF), Color(0xFFB89AFF), Color(0xFFFF9966), Color(0xFF50C878),
    Color(0xFFFF8FA3), Color(0xFFAAAAAA), Color(0xFFFFC04D), Color(0xFF9EE7FF), Color(0xFFD4FF55),
)

private fun srgb(color: Color): Color =
    if (color.colorSpace == ColorSpaces.Srgb) color else color.convert(ColorSpaces.Srgb)

private fun mix(from: Color, to: Color, fraction: Float): Color {
    val a = srgb(from)
    val b = srgb(to)
    fun component(x: Float, y: Float) = x + (y - x) * fraction
    return Color(
        red = component(a.red, b.red),
        green = component(a.green, b.green),
        blue = component(a.blue, b.blue),
        alpha = component(a.alpha, b.alpha),
    )
}

private fun overOpaque(ink: Color, backdrop: Color): Color {
    val foreground = srgb(ink)
    return if (foreground.alpha == 1f) foreground
    else mix(backdrop, foreground.copy(alpha = 1f), foreground.alpha)
}

private fun luminance(color: Color): Double {
    fun linear(value: Float): Double {
        val v = value.toDouble().coerceIn(0.0, 1.0)
        return if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
    }
    return .2126 * linear(color.red) + .7152 * linear(color.green) + .0722 * linear(color.blue)
}

/** First is the foreground; translucent backgrounds are evaluated over white unless precomposited by the caller. */
internal fun aqlamContrastRatio(first: Color, second: Color): Double {
    val backdrop = overOpaque(second, Color.White)
    val foregroundLuma = luminance(overOpaque(first, backdrop))
    val backgroundLuma = luminance(backdrop)
    return (maxOf(foregroundLuma, backgroundLuma) + .05) / (minOf(foregroundLuma, backgroundLuma) + .05)
}

private fun readableFor(preferred: Color, surfaces: List<Color>, minRatio: Double): Color {
    fun worstContrast(color: Color): Double = surfaces.minOf { aqlamContrastRatio(color, it) }
    if (worstContrast(preferred) >= minRatio) return preferred
    val ends = listOf(Color.Black, Color.White)
    val closest = ends.mapNotNull { neutral ->
        if (worstContrast(neutral) < minRatio) return@mapNotNull null
        var low = 0f
        var high = 1f
        repeat(16) {
            val mid = (low + high) * .5f
            if (worstContrast(mix(preferred, neutral, mid)) >= minRatio) high = mid else low = mid
        }
        high to mix(preferred, neutral, high)
    }.minByOrNull { it.first }
    return closest?.second ?: ends.maxBy(::worstContrast)
}

internal fun aqlamReadableColor(preferred: Color, background: Color, minRatio: Double = 4.5): Color =
    readableFor(preferred, listOf(background), minRatio)

internal fun aqlamPaperInk(paper: Color): Color {
    val dark = Color(0xFF25231F)
    val light = Color(0xFFF0EEE8)
    val preferred = if (aqlamContrastRatio(dark, paper) >= aqlamContrastRatio(light, paper)) dark else light
    return aqlamReadableColor(preferred, paper, 7.0)
}

internal fun aqlamColorScheme(dark: Boolean, seed: Color): ColorScheme {
    val accent = srgb(seed).copy(alpha = 1f)
    val background = if (dark) mix(Color(0xFF101216), accent, .025f)
        else mix(Color(0xFFFAF9F7), accent, .035f)
    val surface = if (dark) mix(Color(0xFF14171B), accent, .035f)
        else mix(Color(0xFFFFFEFC), accent, .03f)
    val surfaceVariant = if (dark) mix(Color(0xFF242831), accent, .085f)
        else mix(Color(0xFFEAEAF0), accent, .10f)
    val surfaceDim = if (dark) mix(Color(0xFF0E1014), accent, .025f)
        else mix(Color(0xFFDCDDE2), accent, .09f)
    val surfaceBright = if (dark) mix(Color(0xFF313540), accent, .065f)
        else mix(Color(0xFFFFFEFC), accent, .02f)
    val lowest = if (dark) Color(0xFF0B0D10) else Color.White
    val low = mix(surface, surfaceVariant, .30f)
    val container = mix(surface, surfaceVariant, .50f)
    val high = mix(surface, surfaceVariant, .74f)
    val highest = surfaceVariant
    val surfaces = listOf(background, surface, surfaceVariant, surfaceDim, surfaceBright, lowest, low, container, high)
    val mainInk = if (dark) Color(0xFFF3F1ED) else Color(0xFF23252A)
    val variantInk = if (dark) Color(0xFFCCC9CE) else Color(0xFF474A51)
    val onSurface = readableFor(mainInk, surfaces, 7.0)
    val onSurfaceVariant = readableFor(variantInk, surfaces, 5.0)

    val primary = readableFor(accent, surfaces, 4.65)
    val complement = if (dark) Color(0xFFBEC7EB) else Color(0xFF525D7C)
    val secondarySeed = mix(accent, complement, .54f)
    val tertiarySeed = mix(accent, if (dark) Color(0xFFE5AAAE) else Color(0xFF814451), .63f)
    val secondary = readableFor(secondarySeed, surfaces, 4.65)
    val tertiary = readableFor(tertiarySeed, surfaces, 4.65)
    val errorSeed = if (dark) Color(0xFFFFB4AB) else Color(0xFF9F302B)
    val error = readableFor(errorSeed, surfaces, 4.65)

    fun filled(seedColor: Color): Color = mix(surfaceVariant, seedColor, if (dark) .28f else .22f)
    fun label(fill: Color): Color = aqlamReadableColor(mainInk, fill, 4.65)
    val primaryContainer = filled(accent)
    val secondaryContainer = filled(secondarySeed)
    val tertiaryContainer = filled(tertiarySeed)
    val errorContainer = filled(errorSeed)
    val outline = readableFor(variantInk, surfaces, 3.85)
    val outlineVariant = readableFor(mix(variantInk, surfaceVariant, .27f), surfaces, 3.12)
    val inverseSurface = if (dark) Color(0xFFE8E7ED) else Color(0xFF272A31)
    val inverseOnSurface = aqlamPaperInk(inverseSurface)
    val inversePrimary = aqlamReadableColor(accent, inverseSurface, 4.65)

    return if (dark) darkColorScheme(
        primary = primary, onPrimary = label(primary),
        primaryContainer = primaryContainer, onPrimaryContainer = label(primaryContainer),
        secondary = secondary, onSecondary = label(secondary),
        secondaryContainer = secondaryContainer, onSecondaryContainer = label(secondaryContainer),
        tertiary = tertiary, onTertiary = label(tertiary),
        tertiaryContainer = tertiaryContainer, onTertiaryContainer = label(tertiaryContainer),
        error = error, onError = label(error),
        errorContainer = errorContainer, onErrorContainer = label(errorContainer),
        background = background, onBackground = onSurface, surface = surface, onSurface = onSurface,
        surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary, outline = outline, outlineVariant = outlineVariant,
        inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, inversePrimary = inversePrimary,
        surfaceDim = surfaceDim, surfaceBright = surfaceBright, surfaceContainerLowest = lowest,
        surfaceContainerLow = low, surfaceContainer = container, surfaceContainerHigh = high,
        surfaceContainerHighest = highest,
    ) else lightColorScheme(
        primary = primary, onPrimary = label(primary),
        primaryContainer = primaryContainer, onPrimaryContainer = label(primaryContainer),
        secondary = secondary, onSecondary = label(secondary),
        secondaryContainer = secondaryContainer, onSecondaryContainer = label(secondaryContainer),
        tertiary = tertiary, onTertiary = label(tertiary),
        tertiaryContainer = tertiaryContainer, onTertiaryContainer = label(tertiaryContainer),
        error = error, onError = label(error),
        errorContainer = errorContainer, onErrorContainer = label(errorContainer),
        background = background, onBackground = onSurface, surface = surface, onSurface = onSurface,
        surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary, outline = outline, outlineVariant = outlineVariant,
        inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, inversePrimary = inversePrimary,
        surfaceDim = surfaceDim, surfaceBright = surfaceBright, surfaceContainerLowest = lowest,
        surfaceContainerLow = low, surfaceContainer = container, surfaceContainerHigh = high,
        surfaceContainerHighest = highest,
    )
}

internal fun aqlamTypography(fontFamily: FontFamily): Typography {
    val base = Typography()
    return base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = fontFamily),
        displayMedium = base.displayMedium.copy(fontFamily = fontFamily),
        displaySmall = base.displaySmall.copy(fontFamily = fontFamily),
        headlineLarge = base.headlineLarge.copy(fontFamily = fontFamily),
        headlineMedium = base.headlineMedium.copy(fontFamily = fontFamily),
        headlineSmall = base.headlineSmall.copy(fontFamily = fontFamily),
        titleLarge = base.titleLarge.copy(fontFamily = fontFamily),
        titleMedium = base.titleMedium.copy(fontFamily = fontFamily),
        titleSmall = base.titleSmall.copy(fontFamily = fontFamily),
        bodyLarge = base.bodyLarge.copy(fontFamily = fontFamily),
        bodyMedium = base.bodyMedium.copy(fontFamily = fontFamily),
        bodySmall = base.bodySmall.copy(fontFamily = fontFamily),
        labelLarge = base.labelLarge.copy(fontFamily = fontFamily),
        labelMedium = base.labelMedium.copy(fontFamily = fontFamily),
        labelSmall = base.labelSmall.copy(fontFamily = fontFamily),
    )
}

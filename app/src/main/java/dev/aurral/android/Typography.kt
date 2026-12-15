package dev.aurral.android

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalTextApi::class)
private fun family(id: Int) = FontFamily(
    listOf(400, 500, 600, 700, 800).map { weight ->
        Font(id, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
    }
)

internal val displayFont = family(R.font.monasans)
private val readingFont = family(R.font.plusjakartasans)

private fun reading(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = readingFont, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

internal fun headingStyle(size: Int) = TextStyle(fontFamily = displayFont, fontWeight = FontWeight.Bold,
    fontSize = size.sp, lineHeight = (size * 1.12f).sp, letterSpacing = (-size * .035f).sp)

internal val appType = Typography(
    headlineLarge = headingStyle(32), headlineMedium = headingStyle(28), headlineSmall = headingStyle(24),
    titleLarge = headingStyle(21), titleMedium = reading(16, 22, FontWeight.SemiBold),
    titleSmall = reading(14, 20, FontWeight.SemiBold), bodyLarge = reading(16, 22),
    bodyMedium = reading(14, 20), bodySmall = reading(13, 18),
    labelLarge = reading(14, 19, FontWeight.SemiBold), labelMedium = reading(12, 16, FontWeight.Medium),
    labelSmall = reading(11, 15, FontWeight.SemiBold)
)

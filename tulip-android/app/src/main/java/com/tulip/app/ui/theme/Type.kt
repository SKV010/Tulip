package com.tulip.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.tulip.app.R

val ComfortaaFontFamily = FontFamily(
    Font(R.font.comfortaa_light, FontWeight.Light),
    Font(R.font.comfortaa_regular, FontWeight.Normal),
    Font(R.font.comfortaa_medium, FontWeight.Medium),
    Font(R.font.comfortaa_semibold, FontWeight.SemiBold),
    Font(R.font.comfortaa_bold, FontWeight.Bold)
)

private val BaseTypography = Typography()

val Typography = Typography(
    displayLarge = BaseTypography.displayLarge.copy(fontFamily = ComfortaaFontFamily),
    displayMedium = BaseTypography.displayMedium.copy(fontFamily = ComfortaaFontFamily),
    displaySmall = BaseTypography.displaySmall.copy(fontFamily = ComfortaaFontFamily),
    headlineLarge = BaseTypography.headlineLarge.copy(fontFamily = ComfortaaFontFamily),
    headlineMedium = BaseTypography.headlineMedium.copy(fontFamily = ComfortaaFontFamily),
    headlineSmall = BaseTypography.headlineSmall.copy(fontFamily = ComfortaaFontFamily),
    titleLarge = TextStyle(
        fontFamily = ComfortaaFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 28.sp
    ),
    titleMedium = BaseTypography.titleMedium.copy(fontFamily = ComfortaaFontFamily),
    titleSmall = BaseTypography.titleSmall.copy(fontFamily = ComfortaaFontFamily),
    bodyLarge = TextStyle(
        fontFamily = ComfortaaFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = ComfortaaFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = BaseTypography.bodySmall.copy(fontFamily = ComfortaaFontFamily),
    labelLarge = BaseTypography.labelLarge.copy(fontFamily = ComfortaaFontFamily),
    labelMedium = BaseTypography.labelMedium.copy(fontFamily = ComfortaaFontFamily),
    labelSmall = TextStyle(
        fontFamily = ComfortaaFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
)

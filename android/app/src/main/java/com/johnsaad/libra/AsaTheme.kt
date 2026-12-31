// Libra 1.4: the look of Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko, GPL-3.0-or-later),
// re-implemented in Compose: Karla type, warm dark / paper palette, soft cards and pill buttons.
// Copyright (C) 2026 John Saad. Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.
package com.johnsaad.libra

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar

/** Karla, under the SIL Open Font License. One variable file gives each weight. */
@OptIn(ExperimentalTextApi::class)
val KarlaFamily = FontFamily(
    listOf(300, 400, 500, 600, 700, 800).map { w ->
        Font(R.font.karla, weight = FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    }
)

val KarlaTypography: Typography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = KarlaFamily), displayMedium = t.displayMedium.copy(fontFamily = KarlaFamily),
        displaySmall = t.displaySmall.copy(fontFamily = KarlaFamily), headlineLarge = t.headlineLarge.copy(fontFamily = KarlaFamily),
        headlineMedium = t.headlineMedium.copy(fontFamily = KarlaFamily), headlineSmall = t.headlineSmall.copy(fontFamily = KarlaFamily),
        titleLarge = t.titleLarge.copy(fontFamily = KarlaFamily, fontWeight = FontWeight.Bold), titleMedium = t.titleMedium.copy(fontFamily = KarlaFamily),
        titleSmall = t.titleSmall.copy(fontFamily = KarlaFamily), bodyLarge = t.bodyLarge.copy(fontFamily = KarlaFamily),
        bodyMedium = t.bodyMedium.copy(fontFamily = KarlaFamily), bodySmall = t.bodySmall.copy(fontFamily = KarlaFamily),
        labelLarge = t.labelLarge.copy(fontFamily = KarlaFamily, fontWeight = FontWeight.Bold), labelMedium = t.labelMedium.copy(fontFamily = KarlaFamily),
        labelSmall = t.labelSmall.copy(fontFamily = KarlaFamily),
    )
}

val AsaCorner = RoundedCornerShape(14.dp)

/** A card with a soft fill and a thin outline. */
fun Modifier.asaCard(): Modifier = this.clip(AsaCorner).background(Card).border(0.5.dp, Outline, AsaCorner).padding(16.dp)

/** The main button: a soft pill in the accent colour. */
@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier, enabled = enabled, shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp)) {
        Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

object Greeting {
    fun text(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        in 18..22 -> "Good evening"
        else -> "A quiet night for reading"
    }
}

/** The art and a message of an empty screen: a book on a soft glow of the accent colour. */
@Composable
fun EmptyArt(title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(180.dp).background(Brush.radialGradient(listOf(Accent.copy(alpha = 0.28f), Accent.copy(alpha = 0f)))), contentAlignment = Alignment.Center) {
            Box(Modifier.size(110.dp).clip(RoundedCornerShape(27.dp)).background(Card), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MenuBook, null, tint = Accent, modifier = Modifier.size(54.dp))
            }
        }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink, textAlign = TextAlign.Center)
        Text(text, fontSize = 15.sp, color = Dim, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

/** A thin bar that shows the part of a book that the user read. */
@Composable
fun ProgressLine(value: Double, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Outline)) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0.0, 1.0).toFloat()).fillMaxHeight().clip(CircleShape).background(Accent))
    }
}

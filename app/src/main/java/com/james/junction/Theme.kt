package com.james.junction

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class Accent(val name: String, val color: Color, val onColor: Color)

val Accents = listOf(
    Accent("Ember", Color(0xFFB4461A), Color.White),
    Accent("Mint", Color(0xFF1A7A5A), Color.White),
    Accent("Ice", Color(0xFF2B6CB0), Color.White),
    Accent("Gold", Color(0xFF9A6B12), Color.Black),
)

fun accentByName(name: String): Accent = Accents.firstOrNull { it.name == name } ?: Accents[0]

/** Live accent so a change in Settings recolours every open screen straight away. */
object UiState {
    val accentName = mutableStateOf("Ember")
}

val currentAccent: Accent
    @Composable get() {
        val name by UiState.accentName
        return accentByName(name)
    }

object J {
    val bg = Color(0xFF000000)
    val card = Color(0xFF141210)
    val card2 = Color(0xFF1C1917)
    val line = Color(0xFF2B2622)
    val text = Color(0xFFF5F2EE)
    val muted = Color(0xFFA8A29C)
    val good = Color(0xFF7FD69A)
}

@OptIn(ExperimentalTextApi::class)
val Sora = FontFamily(
    Font(R.font.sora, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.sora, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

@OptIn(ExperimentalTextApi::class)
val Inter = FontFamily(
    Font(R.font.inter, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.inter, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.inter, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

object Type {
    val title = TextStyle(fontFamily = Sora, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = J.text)
    val heading = TextStyle(fontFamily = Sora, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = J.text)
    val body = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, color = J.text)
    val label = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = J.text)
    val small = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 12.sp, color = J.muted)
    val button = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 14.sp)
}

/** The Junction mark: a 3x3 block grid with the centre cross lit, like a crossroads. */
@Composable
fun JunctionMark(cell: Int = 9, gap: Int = 3) {
    val accent = currentAccent
    val dim = lerp(accent.color, Color.Black, 0.55f)
    val lit = setOf(1, 3, 4, 5, 7)
    Column(verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        for (r in 0 until 3) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
                for (c in 0 until 3) {
                    val k = r * 3 + c
                    Box(
                        Modifier
                            .size(cell.dp)
                            .background(if (k in lit) accent.color else dim, RoundedCornerShape(2.dp))
                    )
                }
            }
        }
    }
}

@Composable
fun JunctionLogo() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        JunctionMark()
        Text("JUNCTION", style = TextStyle(fontFamily = Sora, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 5.sp, color = J.text))
    }
}

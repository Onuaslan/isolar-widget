package de.isolarwidget.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow

/** Größter Faktor (höchstens 1), mit dem [fits] gilt; bei sehr großer Systemschrift nie kleiner als [min]. */
internal fun fitScale(min: Float = 0.3f, fits: (Float) -> Boolean): Float {
    var scale = 1f
    while (scale > min && !fits(scale)) scale -= 0.04f
    return scale.coerceAtLeast(min)
}

internal fun TextStyle.scaled(by: Float): TextStyle = if (by == 1f) this else copy(fontSize = fontSize * by)

internal fun TextMeasurer.width(text: String, style: TextStyle): Int = measure(text, style, softWrap = false, maxLines = 1).size.width

/** Einzeiliger Text, der bei großer Systemschrift etwas kleiner wird, statt Wörter abzuschneiden. */
@Composable
internal fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) {
    val measurer = rememberTextMeasurer()
    val room = constraints.maxWidth
    val scale = remember(text, style, room, measurer) { fitScale { measurer.width(text, style.scaled(it)) <= room } }
    Text(text, style = style.scaled(scale), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

package dev.pfongkye.ideas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.PenColor
import dev.pfongkye.ideas.pdf.PenSettings
import dev.pfongkye.ideas.pdf.PenWidth

/**
 * The options of the pen: two widths, three colors and the eraser. It floats over the top of the page, so it takes
 * no height from the page (see `pageHeightShare`). Every button is 48 dp.
 */
@Composable
fun PenToolbar(settings: PenSettings, onChange: (PenSettings) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, shadowElevation = 4.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), modifier = modifier,
    ) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PenWidth.entries.forEach { width ->
                val label = stringResource(if (width == PenWidth.THIN) R.string.pdf_pen_width_thin else R.string.pdf_pen_width_thick)
                PenButton(label, selected = !settings.eraser && settings.width == width, onClick = { onChange(settings.copy(width = width, eraser = false)) }) {
                    Box(Modifier.size(22.dp, (width.points * 1.6f).dp).background(MaterialTheme.colorScheme.onSurface, CircleShape))
                }
            }
            PenColor.entries.forEach { color ->
                val label = stringResource(
                    when (color) {
                        PenColor.BLACK -> R.string.pdf_pen_color_black
                        PenColor.BLUE -> R.string.pdf_pen_color_blue
                        PenColor.RED -> R.string.pdf_pen_color_red
                    },
                )
                val on = !settings.eraser && settings.color == color
                PenButton(label, selected = on, onClick = { onChange(settings.copy(color = color, eraser = false)) }) {
                    Box(
                        Modifier.size(26.dp).background(Color(color.argb), CircleShape)
                            .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape),
                    )
                }
            }
            PenButton(stringResource(R.string.pdf_pen_eraser), selected = settings.eraser, onClick = { onChange(settings.copy(eraser = !settings.eraser)) }) {
                Icon(PdfIcons.Eraser, null, Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun PenButton(description: String, selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(48.dp).padding(2.dp)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) { content() }
}

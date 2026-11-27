package com.feldman.scholix.lemida

import android.text.BidiFormatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.feldman.motion.MotionItemIconStyle
import com.feldman.motion.MotionPageSettingsItem
import com.feldman.motion.MotionSectionDefaults
import com.feldman.motion.MotionSectionScope
import com.feldman.scholix.openu.course.contentDirection

/** The star that adds a course or item to Favourites, or takes it out again. */
@Composable
internal fun FavouriteButton(starred: Boolean, name: String, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
            contentDescription = if (starred) "Remove $name from favourites" else "Add $name to favourites",
            tint = if (starred) colorScheme.primary else colorScheme.onSurfaceVariant)
    }
}

/**
 * A Lemida row with a star at its end, laid out in its own title's direction so Hebrew rows
 * mirror and English rows don't, like the course content rows elsewhere in Scholix.
 */
@Composable
internal fun MotionSectionScope.StarredRow(
    title: String,
    key: Any,
    icon: Painter,
    starred: Boolean,
    onStar: () -> Unit,
    onClick: () -> Unit,
    description: String? = null,
    iconStyle: MotionItemIconStyle = MotionSectionDefaults.iconStyle(colorScheme.secondaryContainer, colorScheme.onSecondaryContainer),
) {
    val direction = contentDirection(title)
    val bidi = BidiFormatter.getInstance(direction == LayoutDirection.Rtl)
    val supporting = description?.takeIf(String::isNotBlank)?.lines()?.joinToString("\n") { bidi.unicodeWrap(it) }
    Item(key = key, padding = 0.dp, iconStyle = iconStyle) {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MotionPageSettingsItem(title = title, onClick = onClick, modifier = Modifier.weight(1f),
                    description = supporting, icon = icon, iconStyle = iconStyle)
                FavouriteButton(starred, title, onStar)
            }
        }
    }
}

/**
 * Choose which quick filters a page shows and their order. Hidden filters stay listed, unticked,
 * so they can be brought back.
 */
@Composable
internal fun LemidaQuickFiltersDialog(all: List<String>, chosen: List<String>, onDismiss: () -> Unit,
                                      onSave: (List<String>) -> Unit, onReset: () -> Unit) {
    var draft by remember(all, chosen) { mutableStateOf(chosen.map { it to true } + all.filter { it !in chosen }.map { it to false }) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Quick filters") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Tick the filters to show above the list. Arrows change their order. A filter appears only when something matches it.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
            draft.forEachIndexed { index, (name, shown) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = shown, onCheckedChange = { checked ->
                        draft = draft.toMutableList().also { it[index] = name to checked }
                    })
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { draft = draft.toMutableList().also { java.util.Collections.swap(it, index, index - 1) } },
                        enabled = index > 0, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Move $name earlier") }
                    IconButton(onClick = { draft = draft.toMutableList().also { java.util.Collections.swap(it, index, index + 1) } },
                        enabled = index < draft.lastIndex, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Move $name later") }
                }
            }
            TextButton(onClick = onReset) { Text("Restore defaults") }
        }
    }, confirmButton = { TextButton(onClick = { onSave(draft.filter { it.second }.map { it.first }) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

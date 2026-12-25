package ai.antigem.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** Reserve the leading icon even on inactive options so selection never changes the layout. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdaptiveSegmentedRow(
    labels: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
    icons: List<ImageVector>? = null,
    onSelect: (Int) -> Unit
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Two 12 dp insets, an 18 dp icon and its 8 dp gap.
        val labelWidth = constraints.maxWidth / labels.size - with(density) { 50.dp.roundToPx() }
        val fits = labelWidth > 0 && labels.all { label ->
            !measurer.measure(label, style, maxLines = 2, constraints = Constraints(maxWidth = labelWidth)).hasVisualOverflow
        }
        if (fits) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().heightIn(min = 48.dp).height(IntrinsicSize.Min)) {
                labels.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    val container by animateColorAsState(
                        if (selected) colors.secondaryContainer else colors.secondaryContainer.copy(alpha = 0f),
                        tween(180), label = "segmentFill"
                    )
                    val ink by animateColorAsState(
                        if (selected) colors.onSecondaryContainer else colors.onSurface,
                        tween(180), label = "segmentInk"
                    )
                    SegmentedButton(
                        selected = selected,
                        onClick = { onSelect(index) },
                        modifier = Modifier.fillMaxHeight(),
                        shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = container, inactiveContainerColor = container,
                            activeContentColor = ink, inactiveContentColor = ink
                        ),
                        icon = {
                            if (icons == null) SegmentedButtonDefaults.Icon(selected)
                            else Icon(icons[index], null, Modifier.size(18.dp))
                        }
                    ) {
                        Text(label, style = style, color = ink, textAlign = TextAlign.Center)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                labels.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    Row(
                        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { onSelect(index) }
                            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RadioButton(selected, onClick = null)
                        if (icons != null) Icon(icons[index], null, Modifier.size(18.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

package ai.antigem.ui.components

import ai.antigem.i18n.L
import ai.antigem.ui.foundation.LocalReducedMotion
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Acknowledge even synchronous checks and failures that complete between frames.
 * Only the visual feedback has a minimum duration. Start the work on the tap. */
@Composable
internal fun RefreshIconButton(
    refreshing: Boolean = false,
    label: String = L.common.refresh,
    enabled: Boolean = true,
    iconSize: Dp = 24.dp,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    progressColor: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    var tapped by remember { mutableStateOf(false) }
    if (tapped) LaunchedEffect(Unit) {
        delay(450)
        tapped = false
    }
    val busy = refreshing || tapped
    val loading = L.common.loading
    IconButton(
        onClick = {
            tapped = true
            onClick()
        },
        enabled = enabled && !busy,
        modifier = modifier.semantics { if (busy) stateDescription = loading }
    ) {
        when {
            !busy -> Icon(Icons.Outlined.Refresh, label, Modifier.size(iconSize), tint = tint ?: LocalContentColor.current)
            LocalReducedMotion.current -> Icon(Icons.Outlined.HourglassEmpty, label, Modifier.size(iconSize),
                tint = progressColor)
            else -> CircularProgressIndicator(
                modifier = Modifier.size(minOf(iconSize, 20.dp)).semantics { this.contentDescription = label },
                color = progressColor,
                strokeWidth = 2.dp
            )
        }
    }
}

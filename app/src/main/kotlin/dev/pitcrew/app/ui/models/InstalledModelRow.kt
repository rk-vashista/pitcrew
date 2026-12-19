package dev.pitcrew.app.ui.models

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.theme.PitcrewTheme

/**
 * A row for an installed model: name, size and quantization, a default badge, and an overflow
 * menu with "Set as default" (hidden for the current default) and a confirmed "Delete".
 */
@Composable
fun InstalledModelRow(
    item: ModelItem,
    onSetDefault: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    canSetDefault: Boolean = true,
    deleteWarning: String? = null,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }

    ModelCard(modifier.animateContentSize()) {
      Column(modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClickLabel = stringResource(R.string.cd_show_details, item.name)) { expanded = !expanded },
                verticalArrangement = Arrangement.Center,
            ) {
                Text(text = item.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${item.size} · ${item.quantization}",
                    style = PitcrewTheme.mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                item.requiredRam?.let { RamWarning(it) }
            }
            if (item.isDefault) DefaultBadge()
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_horiz),
                        contentDescription = stringResource(R.string.cd_more_options, item.name),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!item.isDefault && canSetDefault) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_set_default)) },
                            onClick = {
                                menuOpen = false
                                onSetDefault()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_delete)) },
                        onClick = {
                            menuOpen = false
                            confirmingDelete = true
                        },
                    )
                }
            }
        }
        if (expanded) ModelDetailsView(item, Modifier.padding(end = 12.dp, bottom = 8.dp))
      }
    }

    if (confirmingDelete) {
        DeleteModelDialog(
            modelName = item.name,
            onConfirm = {
                confirmingDelete = false
                onDelete()
            },
            onDismiss = { confirmingDelete = false },
            warning = deleteWarning,
        )
    }
}

@Composable
private fun DefaultBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = stringResource(R.string.badge_default),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0B0D)
@Composable
private fun InstalledModelRowPreview() {
    PitcrewTheme {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InstalledModelRow(PreviewItems.installedDefault, onSetDefault = {}, onDelete = {})
            InstalledModelRow(PreviewItems.installed, onSetDefault = {}, onDelete = {})
        }
    }
}

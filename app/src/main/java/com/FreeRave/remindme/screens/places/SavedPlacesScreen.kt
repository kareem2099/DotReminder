package com.FreeRave.remindme.screens.places

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.SavedStateHandle
import com.FreeRave.remindme.R
import com.FreeRave.remindme.data.PLACE_NAME_LIMIT
import com.FreeRave.remindme.data.SavedPlace
import com.FreeRave.remindme.screens.pro.GlassSubpage
import com.FreeRave.remindme.ui.components.GlassFormDialog
import com.FreeRave.remindme.ui.components.GlassSurface
import com.FreeRave.remindme.ui.components.MapLocationPickerDialog
import com.FreeRave.remindme.ui.theme.GlassTheme
import kotlinx.coroutines.launch

internal const val SAVED_PLACE_RESULT = "selected_saved_place"

@Composable
internal fun ObserveSelectedPlace(handle: SavedStateHandle, onSelect: (SavedPlace) -> Unit) {
    val selected by remember(handle) {
        handle.getStateFlow<SavedPlace?>(SAVED_PLACE_RESULT, null)
    }.collectAsStateWithLifecycle()
    LaunchedEffect(handle, selected) {
        selected?.let {
            onSelect(it)
            handle.set<SavedPlace?>(SAVED_PLACE_RESULT, null)
        }
    }
}

@Composable
internal fun SavedPlacesScreen(
    ownsPro: Boolean, onBack: () -> Unit, onPro: () -> Unit, onSelect: ((SavedPlace) -> Unit)?,
    viewModel: SavedPlacesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    GlassTheme {
        GlassSubpage(R.string.saved_places_title, onBack) {
            val owner = state.owner
            when {
                !ownsPro -> {
                    Text(stringResource(R.string.saved_places_pro))
                    Button(onPro, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pro_title)) }
                }
                state.failed -> Text(stringResource(R.string.saved_places_error))
                state.loading || owner == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> key(owner) {
                    SavedPlacesList(state.places, onSelect,
                        onSave = { place, name -> viewModel.save(owner, place.id.ifEmpty { null }, name,
                            place.latitude, place.longitude, place.radius) },
                        onDelete = { viewModel.delete(owner, it.id) })
                }
            }
        }
    }
}

@Composable
private fun SavedPlacesList(
    places: List<SavedPlace>, onSelect: ((SavedPlace) -> Unit)?,
    onSave: suspend (SavedPlace, String) -> Boolean?, onDelete: suspend (SavedPlace) -> Boolean?
) {
    var mapOpen by rememberSaveable { mutableStateOf(false) }
    var editedPlace by rememberSaveable { mutableStateOf<SavedPlace?>(null) }
    var placeToName by rememberSaveable { mutableStateOf<SavedPlace?>(null) }
    var pendingDeletion by rememberSaveable { mutableStateOf<SavedPlace?>(null) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    if (places.isEmpty()) Text(stringResource(R.string.saved_places_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { editedPlace = null; mapOpen = true }, modifier = Modifier.fillMaxWidth(), enabled = !busy) {
        Text(stringResource(R.string.saved_places_add))
    }
    places.forEach { place ->
        GlassSurface {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.LocationOn, null, tint = MaterialTheme.colorScheme.primary)
                    Text(place.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                }
                Text(stringResource(R.string.reminder_coordinates, place.latitude, place.longitude, place.radius.toInt()),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (onSelect != null) {
                    OutlinedButton({ onSelect(place) }, Modifier.fillMaxWidth(), enabled = !busy) {
                        Text(stringResource(R.string.saved_places_use))
                    }
                }
                PlaceActions(enabled = !busy, onEdit = { editedPlace = place; mapOpen = true },
                    onDelete = { error = null; pendingDeletion = place })
            }
        }
    }

    if (mapOpen) {
        val initial = editedPlace
        MapLocationPickerDialog(onDismiss = { mapOpen = false; editedPlace = null },
            onLocationSelected = { lat, lng, radius ->
                if (lat != null && lng != null) {
                    error = null
                    placeToName = SavedPlace(initial?.id.orEmpty(), initial?.name.orEmpty(), lat, lng, radius)
                    editedPlace = null
                    mapOpen = false
                }
            },
            initialLatitude = initial?.latitude, initialLongitude = initial?.longitude, initialRadius = initial?.radius ?: 200f)
    }

    placeToName?.let { place ->
        var name by rememberSaveable(place) { mutableStateOf(place.name) }
        GlassFormDialog(title = stringResource(R.string.saved_places_name), confirmLabel = stringResource(R.string.polish_location_save),
            onConfirm = {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            when (onSave(place, name)) {
                                true -> placeToName = null
                                false -> error = R.string.saved_places_duplicate
                                null -> error = R.string.saved_places_error
                            }
                        } finally { busy = false }
                    }
                }
            }, onDismiss = { placeToName = null }, confirmEnabled = name.isNotBlank(), busy = busy,
            error = error?.let { stringResource(it) }) {
            OutlinedTextField(name, { if (it.length <= PLACE_NAME_LIMIT) { name = it; error = null } },
                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.saved_places_name)) }, singleLine = true,
                enabled = !busy, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
        }
    }

    pendingDeletion?.let { place ->
        GlassFormDialog(title = stringResource(R.string.saved_places_remove), confirmLabel = stringResource(R.string.saved_places_remove),
            onConfirm = {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            if (onDelete(place) == true) pendingDeletion = null else error = R.string.saved_places_error
                        } finally { busy = false }
                    }
                }
            }, onDismiss = { pendingDeletion = null }, busy = busy, error = error?.let { stringResource(it) }) {
            Text(stringResource(R.string.saved_places_remove_message, place.name))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceActions(enabled: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onEdit, enabled = enabled) { Text(stringResource(R.string.saved_places_edit)) }
        TextButton(onDelete, enabled = enabled) {
            Text(stringResource(R.string.saved_places_remove), color = MaterialTheme.colorScheme.error)
        }
    }
}

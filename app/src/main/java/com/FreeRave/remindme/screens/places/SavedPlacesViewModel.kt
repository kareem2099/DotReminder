package com.FreeRave.remindme.screens.places

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.data.SavedPlacesRepository
import com.FreeRave.remindme.data.SavedPlace
import com.FreeRave.remindme.pro.PlayStore
import com.FreeRave.remindme.pro.ProPassRepository
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal data class SavedPlacesState(
    val owner: String? = null,
    val places: List<SavedPlace> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false
)

@HiltViewModel
internal class SavedPlacesViewModel @Inject constructor(
    private val auth: FirebaseAuthServiceInterface,
    private val store: PlayStore,
    private val proPassRepository: ProPassRepository,
    private val repository: SavedPlacesRepository
) : ViewModel() {
    @OptIn(ExperimentalCoroutinesApi::class)
    val state = combine(auth.currentUserIdFlow(), store.state, proPassRepository.adBank) { uid, billing, bank ->
        val hasPro = billing.ownsPro || bank.isActive(System.currentTimeMillis())
        uid.takeIf { it.isNotBlank() && hasPro }
    }.distinctUntilChanged().flatMapLatest { uid ->
        if (uid == null) flowOf(SavedPlacesState())
        else repository.observe(uid).map { places -> SavedPlacesState(uid, places) }
            .onStart { emit(SavedPlacesState(uid, loading = true)) }
            .catch { emit(SavedPlacesState(uid, failed = true)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), SavedPlacesState())

    suspend fun save(owner: String, id: String?, name: String, latitude: Double, longitude: Double, radius: Float): Boolean? =
        change(owner) { repository.save(owner, id, name, latitude, longitude, radius) }

    suspend fun delete(owner: String, id: String): Boolean? = change(owner) {
        repository.delete(owner, id)
        true
    }

    private suspend fun change(owner: String, action: suspend () -> Boolean): Boolean? {
        if (auth.getCurrentUserId() != owner || !proPassRepository.hasActivePro(store.state.value.ownsPro)) return null
        return try { action() }
        catch (error: CancellationException) { throw error }
        catch (_: Exception) { null }
    }
}

package app.hearth.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hearth.data.AuthRepository
import app.hearth.ui.common.Session
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class NeedsHousehold(val uid: String, val displayName: String) : SessionState
    data class Ready(val session: Session) : SessionState
}

class SessionViewModel(auth: AuthRepository) : ViewModel() {
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<SessionState> = auth.authState()
        .flatMapLatest { user ->
            if (user == null) {
                flowOf(SessionState.SignedOut)
            } else {
                auth.profile(user.uid).map { profile ->
                    val name = profile?.displayName?.ifBlank { null } ?: user.displayName ?: user.email.orEmpty()
                    when (val hid = profile?.householdId) {
                        null -> if (profile == null) SessionState.Loading else SessionState.NeedsHousehold(user.uid, name)
                        else -> SessionState.Ready(Session(user.uid, name, hid))
                    }
                }.catch { emit(SessionState.NeedsHousehold(user.uid, user.displayName.orEmpty())) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SessionState.Loading)
}

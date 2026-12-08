package app.hearth.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hearth.data.AuthRepository
import app.hearth.ui.common.Session
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface SessionState {
    data object SignedOut : SessionState
    data class NeedsHousehold(val uid: String, val displayName: String) : SessionState
    data class Ready(val session: Session) : SessionState
}

class SessionViewModel(private val auth: AuthRepository) : ViewModel() {
    val state: StateFlow<SessionState> = auth.user.map { user ->
        when {
            user == null -> SessionState.SignedOut
            user.household == null -> SessionState.NeedsHousehold(user.id, user.name.ifBlank { user.email })
            else -> SessionState.Ready(Session(user.id, user.name.ifBlank { user.email }, user.household))
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionState.SignedOut)

    val online: StateFlow<Boolean> = auth.online
    val user = auth.user

    init {
        // Pick up changes made elsewhere (renamed, left the household) and
        // check the saved sign-in is still valid. Offline, keep the saved one.
        viewModelScope.launch { runCatching { auth.refresh() } }
    }
}

package com.FreeRave.remindme.screens.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SignOutViewModel @Inject constructor(
    auth: FirebaseAuth,
    signOutGateway: FirebaseSignOutGateway
) : ViewModel() {
    private val controller = SignOutController(signOutGateway,
        auth.currentUser?.let { SignOutAccount(it.displayName.orEmpty(), it.email.orEmpty()) })
    internal val state = controller.state
    fun signOut() { viewModelScope.launch { controller.signOut() } }
}

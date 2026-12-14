package com.FreeRave.remindme.screens.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.activity.ComponentActivity
import androidx.fragment.app.FragmentActivity

import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.model.User
import com.FreeRave.remindme.R
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import kotlinx.coroutines.CancellationException
import com.FreeRave.remindme.service.BiometricAuthManager
import com.FreeRave.remindme.service.BiometricAvailability
import com.FreeRave.remindme.service.BiometricKeyInvalidatedException
import com.FreeRave.remindme.service.FacebookSignInOnlyService
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.GoogleAuthServiceInterface
import com.FreeRave.remindme.widget.UpcomingRemindersWidgetProvider

import com.google.firebase.auth.FirebaseAuth 
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.FreeRave.remindme.service.AuthSessionRecorder
import com.FreeRave.remindme.security.mfa.*
import com.google.firebase.auth.FirebaseAuthMultiFactorException
import com.FreeRave.remindme.security.lock.AppLockSession
import com.FreeRave.remindme.security.lock.AppLockError
import com.FreeRave.remindme.security.AuthNetworkTimeout
import com.FreeRave.remindme.security.AuthRateLimiter
import com.FreeRave.remindme.security.RateLimitAction
import com.FreeRave.remindme.security.recordAuthFailure
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val firebaseAuth: FirebaseAuth, // Inject FirebaseAuth directly
    val firebaseAuthService: FirebaseAuthServiceInterface, // Still needed for email/pass, etc.
    private val googleAuthService: GoogleAuthServiceInterface, // Use the new combined service
    private val facebookSignInOnlyService: FacebookSignInOnlyService,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val biometricAuthManager: BiometricAuthManager, // Injected BiometricAuthManager
    private val sessionRecorder: AuthSessionRecorder,
    private val appLockSession: AppLockSession,
    private val rateLimiter: AuthRateLimiter,
    @ApplicationContext private val applicationContext: Context // Injected ApplicationContext
) : ViewModel() {

    private val _loginState = MutableStateFlow<LoginState>(LoginState.Idle)
    val loginState: StateFlow<LoginState> = _loginState
    private val _activeLoginMethod = MutableStateFlow<LoginMethod?>(null)
    internal val activeLoginMethod: StateFlow<LoginMethod?> = _activeLoginMethod
    private val _passwordResetState = MutableStateFlow<PasswordResetState>(PasswordResetState.Idle)
    internal val passwordResetState: StateFlow<PasswordResetState> = _passwordResetState
    private val _preferenceError = MutableStateFlow<String?>(null)
    internal val preferenceError: StateFlow<String?> = _preferenceError

    private enum class MfaPurpose { LOGIN, PASSWORD_CHANGE }
    private var mfaPurpose: MfaPurpose? = null
    private var signInAttempt: Long? = null
    private val secondFactor = MfaChallengeController(viewModelScope,
        onVerified = { user ->
            val purpose = mfaPurpose
            mfaPurpose = null
            if (purpose == MfaPurpose.LOGIN) acceptAuthenticatedUser(user)
            else if (purpose == MfaPurpose.PASSWORD_CHANGE) {
                rateLimiter.reset(RateLimitAction.PASSWORD_CHANGE)
                _changePasswordState.value = ChangePasswordState.Success(
                    applicationContext.getString(R.string.mfa_password_changed))
            }
        }, onCancelled = {
            if (mfaPurpose == MfaPurpose.PASSWORD_CHANGE) _changePasswordState.value = ChangePasswordState.Idle
            else cancelLogin()
            mfaPurpose = null
        }, rateLimiter = rateLimiter)
    internal val secondFactorState = secondFactor.state
    internal fun selectSecondFactor(id: String) = secondFactor.select(id)
    internal fun verifySecondFactor(code: String) = secondFactor.verify(code)
    internal fun editSecondFactor() = secondFactor.edit()
    internal fun cancelSecondFactor() = secondFactor.cancel()
    internal fun clearSecondFactor() {
        secondFactor.clear()
        if (mfaPurpose == MfaPurpose.PASSWORD_CHANGE) _changePasswordState.value = ChangePasswordState.Idle
        if (mfaPurpose == MfaPurpose.LOGIN) cancelLogin()
        mfaPurpose = null
    }

    internal fun onLoginScreenDisposed() {
        // A successful Firebase task may update its auth listener before the MFA callback runs.
        if (mfaPurpose == MfaPurpose.LOGIN && secondFactorState.value?.busy != true) clearSecondFactor()
    }

    private val _rememberMeEnabled = MutableStateFlow(false)
    val rememberMeEnabled: StateFlow<Boolean> = _rememberMeEnabled

    private val _rememberedEmail = MutableStateFlow<String?>(null)
    val rememberedEmail: StateFlow<String?> = _rememberedEmail

    private val _biometricLoginEnabled = MutableStateFlow(false)
    val biometricLoginEnabled: StateFlow<Boolean> = _biometricLoginEnabled

    private val _biometricAuthState = MutableStateFlow<BiometricAuthState>(BiometricAuthState.Idle)
    val biometricAuthState: StateFlow<BiometricAuthState> = _biometricAuthState


    init {
        viewModelScope.launch {
            userPreferencesRepository.rememberMeEnabled.catch { _rememberMeEnabled.value = false }.collect { isEnabled ->
                _rememberMeEnabled.value = isEnabled
            }
        }
        viewModelScope.launch {
            userPreferencesRepository.rememberedEmail.catch { _rememberedEmail.value = null }.collect { email ->
                _rememberedEmail.value = email
            }
        }
        viewModelScope.launch {
            combine(firebaseAuthService.currentUserIdFlow(), userPreferencesRepository.biometricLockPreference) { uid, preference ->
                preference.protects(uid)
            }.catch { _biometricLoginEnabled.value = false }.collect { isEnabled ->
                _biometricLoginEnabled.value = isEnabled
            }
        }
        checkUserLoggedIn() // Check for existing logged-in user
    }

    private fun checkUserLoggedIn() {
        viewModelScope.launch { // Ensure UI updates are on the main thread if needed
            val currentFirebaseUser = firebaseAuth.currentUser
            if (currentFirebaseUser != null) {
                // Determine the provider. This is a simplified way.
                // A more robust way would be to check currentFirebaseUser.providerData
                val providerId = currentFirebaseUser.providerData.find { it.providerId != "firebase" }?.providerId
                val authProvider = when (providerId) {
                    com.google.firebase.auth.GoogleAuthProvider.PROVIDER_ID -> com.FreeRave.remindme.model.AuthProvider.GOOGLE
                    com.google.firebase.auth.FacebookAuthProvider.PROVIDER_ID -> com.FreeRave.remindme.model.AuthProvider.FACEBOOK
                    else -> com.FreeRave.remindme.model.AuthProvider.EMAIL // Default or could be more specific
                }

                val user = User(
                    id = currentFirebaseUser.uid,
                    name = currentFirebaseUser.displayName ?: currentFirebaseUser.email?.split("@")?.get(0) ?: "User",
                    email = currentFirebaseUser.email ?: "",
                    photoUrl = currentFirebaseUser.photoUrl?.toString(),
                    isEmailVerified = currentFirebaseUser.isEmailVerified,
                    provider = authProvider
                )
                _loginState.value = LoginState.Success(user)

            } else {
                // No user logged in, _loginState remains Idle (or set explicitly if needed)
                // _loginState.value = LoginState.Idle
            }
        }
    }

    fun requiresEmailVerification(): Boolean = firebaseAuthService.requiresEmailVerification()

    fun userToggledRememberMe(isEnabled: Boolean) {
        _preferenceError.value = null
        viewModelScope.launch {
            try { userPreferencesRepository.saveRememberMeEnabled(isEnabled) }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { _preferenceError.value = applicationContext.getString(R.string.login_preference_error) }
        }
    }

    private var setupPrompt: androidx.biometric.BiometricPrompt? = null
    fun cancelBiometricSetup() { setupPrompt?.cancelAuthentication(); setupPrompt = null }

    /**
     * Enables or disables Biometric App Lock. Both enabling and disabling require a hardware-backed
     * BIOMETRIC_STRONG check when biometrics are available on the device.
     */
    fun attemptToChangeBiometricLock(
        activity: FragmentActivity,
        enable: Boolean,
        onResult: (Boolean, String?) -> Unit
    ) {
        if (_biometricAuthState.value is BiometricAuthState.Authenticating) return
        val uid = firebaseAuth.currentUser?.uid ?: return
        val availability = getBiometricAvailability()
        if (availability != BiometricAvailability.AVAILABLE) {
            if (enable) {
                onResult(false, applicationContext.getString(R.string.app_lock_unavailable))
                return
            }
            // If biometrics were removed from OS settings while unlocked, allow turning off lock cleanly.
            saveBiometricLockPreference(uid, isEnabled = false, onResult = onResult)
            return
        }
        val attempt = appLockSession.controller.begin(uid) ?: return
        _biometricAuthState.value = BiometricAuthState.Authenticating
        try {
            setupPrompt = biometricAuthManager.authenticate(
                activity = activity,
                title = applicationContext.getString(R.string.app_lock_setting),
                subtitle = applicationContext.getString(R.string.app_lock_prompt),
                recreateKeyIfInvalidated = enable,
                onSuccess = {
                    setupPrompt = null
                    if (firebaseAuth.currentUser?.uid != uid || !appLockSession.controller.accept(attempt)) {
                        _biometricAuthState.value = BiometricAuthState.Idle
                        onResult(false, applicationContext.getString(R.string.app_lock_cancelled))
                    } else {
                        saveBiometricLockPreference(uid, isEnabled = enable, onResult = onResult)
                    }
                },
                onFailedAttempt = { },
                onError = { _, _ ->
                    setupPrompt = null
                    appLockSession.controller.reject(attempt, AppLockError.CANCELLED)
                    _biometricAuthState.value = BiometricAuthState.Idle
                    onResult(false, applicationContext.getString(R.string.app_lock_cancelled))
                }
            )
        } catch (_: BiometricKeyInvalidatedException) {
            appLockSession.controller.reject(attempt, AppLockError.BIOMETRIC_CHANGED)
            _biometricAuthState.value = BiometricAuthState.Idle
            onResult(false, applicationContext.getString(R.string.app_lock_biometric_changed))
        } catch (_: RuntimeException) {
            appLockSession.controller.reject(attempt, AppLockError.UNAVAILABLE)
            _biometricAuthState.value = BiometricAuthState.Idle
            onResult(false, applicationContext.getString(R.string.app_lock_unavailable))
        }
    }

    private fun saveBiometricLockPreference(
        uid: String,
        isEnabled: Boolean,
        onResult: (Boolean, String?) -> Unit
    ) {
        viewModelScope.launch {
            try {
                userPreferencesRepository.saveBiometricLock(uid, isEnabled)
                try { UpcomingRemindersWidgetProvider.refreshAll(applicationContext) } catch (_: Exception) { }
                _biometricAuthState.value = BiometricAuthState.Idle
                val messageRes = if (isEnabled) R.string.app_lock_enabled else R.string.security_biometric_disabled
                onResult(true, applicationContext.getString(messageRes))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _biometricAuthState.value = BiometricAuthState.Idle
                onResult(false, applicationContext.getString(R.string.app_lock_failed))
            }
        }
    }

    fun getBiometricAvailability(): BiometricAvailability {
        return biometricAuthManager.getBiometricAvailability(applicationContext)
    }

    fun loginWithEmail(email: String, password: String) {
        if (!validateLogin(email, password).valid || !beginLogin(LoginMethod.EMAIL)) return
        viewModelScope.launch {
            try {
                firebaseAuthService.loginWithEmail(email.trim(), password,
                    onSuccess = ::acceptAuthenticatedUser, onFailure = ::failLogin)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failLogin(e) }
        }
    }

    fun signInWithGoogleCredentialManager(context: Context) {
        if (!beginLogin(LoginMethod.GOOGLE)) return
        viewModelScope.launch {
            try {
                googleAuthService.signInWithGoogleCredentialManager(context,
                    onSuccess = ::acceptAuthenticatedUser, onFailure = ::failLogin)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failLogin(e) }
        }
    }

    // --- Firebase specific methods ---
    fun sendPasswordResetEmail(email: String) {
        if (_passwordResetState.value is PasswordResetState.Loading || _loginState.value is LoginState.Loading || mfaPurpose != null) return
        if (!com.FreeRave.remindme.utils.ValidationUtils.isValidEmail(email.trim())) {
            _passwordResetState.value = PasswordResetState.Error(applicationContext.getString(R.string.login_email_error))
            return
        }
        if (rateLimiter.tryConsume(RateLimitAction.PASSWORD_RESET) > 0L) {
            _passwordResetState.value = PasswordResetState.Error(applicationContext.getString(R.string.login_error_rate_limit))
            return
        }
        _passwordResetState.value = PasswordResetState.Loading
        viewModelScope.launch {
            try {
                firebaseAuthService.sendPasswordResetEmail(email.trim())
                _passwordResetState.value = PasswordResetState.Sent(email.trim())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is FirebaseTooManyRequestsException) rateLimiter.recordServerRateLimit(RateLimitAction.PASSWORD_RESET)
                _passwordResetState.value = PasswordResetState.Error(authError(e, reset = true))
            }
        }
    }

    fun resetPasswordResetState() {
        if (_passwordResetState.value !is PasswordResetState.Loading) _passwordResetState.value = PasswordResetState.Idle
    }

    fun clearLoginError() {
        _preferenceError.value = null
        if (_loginState.value is LoginState.Error) _loginState.value = LoginState.Idle
        if (_biometricAuthState.value is BiometricAuthState.Error) _biometricAuthState.value = BiometricAuthState.Idle
    }

    // --- Facebook Sign-In ---
    fun signInWithFacebook(activity: ComponentActivity) {
        if (!beginLogin(LoginMethod.FACEBOOK)) return
        viewModelScope.launch {
            try {
                facebookSignInOnlyService.signIn(activity, onSuccess = ::acceptAuthenticatedUser, onFailure = ::failLogin)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { failLogin(error) }
        }
    }

    private fun beginLogin(method: LoginMethod): Boolean {
        if (_loginState.value is LoginState.Loading || _passwordResetState.value is PasswordResetState.Loading || mfaPurpose != null) return false
        if (rateLimiter.remainingWaitMillis(RateLimitAction.LOGIN) > 0L) {
            _loginState.value = LoginState.Error(applicationContext.getString(R.string.login_error_rate_limit))
            return false
        }
        _activeLoginMethod.value = method
        signInAttempt = appLockSession.controller.beginSignIn()
        _loginState.value = LoginState.Loading
        return true
    }

    private fun acceptAuthenticatedUser(user: User) {
        val current = firebaseAuth.currentUser
        if (current == null || current.uid != user.id) { failLogin(IllegalStateException()); return }
        rateLimiter.reset(RateLimitAction.LOGIN)
        biometricAuthManager.resetBiometricKey()
        signInAttempt?.let { appLockSession.controller.verifiedSignIn(current.uid, it) }
        signInAttempt = null
        _activeLoginMethod.value = null
        val verifiedUser = user.copy(isEmailVerified = current.isEmailVerified)
        _loginState.value = LoginState.Success(verifiedUser)
        sessionRecorder.record(
            uid = current.uid,
            rememberedEmail = (current.email ?: user.email).takeIf { _rememberMeEnabled.value },
            profile = verifiedUser
        )
    }

    private fun cancelLogin() {
        cancelPendingSignIn()
        _activeLoginMethod.value = null
        _loginState.value = LoginState.Idle
    }

    private fun failLogin(error: Exception) {
        if (error is CancellationException) throw error
        if (error is GetCredentialCancellationException || error is MfaCancelled) { cancelLogin(); return }
        if (error is FirebaseAuthMultiFactorException) {
            mfaPurpose = MfaPurpose.LOGIN
            _activeLoginMethod.value = null
            _loginState.value = LoginState.SecondFactor
            secondFactor.present(FirebaseMfaChallenge(error.resolver))
            return
        }
        val lockedOut = rateLimiter.recordAuthFailure(
            RateLimitAction.LOGIN, error, passwordAttempt = _activeLoginMethod.value == LoginMethod.EMAIL
        )
        _activeLoginMethod.value = null
        _loginState.value = LoginState.Error(
            if (lockedOut) applicationContext.getString(R.string.login_error_rate_limit) else authError(error)
        )
        cancelPendingSignIn()
    }

    private fun cancelPendingSignIn() {
        signInAttempt?.let(appLockSession.controller::cancelSignIn)
        signInAttempt = null
    }

    private fun authError(error: Exception, reset: Boolean = false): String = applicationContext.getString(when (error) {
        is FirebaseNetworkException -> R.string.login_error_network
        is AuthNetworkTimeout -> R.string.login_error_network
        is FirebaseTooManyRequestsException -> R.string.login_error_rate_limit
        is FirebaseAuthInvalidCredentialsException, is FirebaseAuthInvalidUserException ->
            if (reset) R.string.login_reset_error else R.string.login_error_credentials
        else -> if (reset) R.string.login_reset_error else R.string.login_error_generic
    })

    // --- Login State ---
    sealed class LoginState {
        object Idle : LoginState()
        object Loading : LoginState()
        object SecondFactor : LoginState()
        data class Success(val user: User) : LoginState()
        data class Error(val message: String) : LoginState()
    }

    sealed class BiometricAuthState {
        object Idle : BiometricAuthState()
        object Authenticating : BiometricAuthState()
        object Success : BiometricAuthState()
        data class FailedAttempt(val remaining: Int) : BiometricAuthState()
        data class Error(val message: String) : BiometricAuthState()
    }

    // --- Change Password ---
    private val _changePasswordState = MutableStateFlow<ChangePasswordState>(ChangePasswordState.Idle)
    val changePasswordState: StateFlow<ChangePasswordState> = _changePasswordState

    fun changePassword(currentPassword: String, newPassword: String) {
        if (_changePasswordState.value is ChangePasswordState.Loading || mfaPurpose != null) return
        if (rateLimiter.remainingWaitMillis(RateLimitAction.PASSWORD_CHANGE) > 0L) {
            _changePasswordState.value = ChangePasswordState.Error(applicationContext.getString(R.string.login_error_rate_limit))
            return
        }
        _changePasswordState.value = ChangePasswordState.Loading
        viewModelScope.launch {

            firebaseAuthService.reauthenticateAndChangePassword(
                currentPassword = currentPassword,
                newPassword = newPassword,
                onSuccess = {
                    rateLimiter.reset(RateLimitAction.PASSWORD_CHANGE)
                    _changePasswordState.value =
                        ChangePasswordState.Success(applicationContext.getString(R.string.mfa_password_changed))
                },
                onFailure = { e ->
                    if (e is MfaRequired) {
                        mfaPurpose = MfaPurpose.PASSWORD_CHANGE
                        _changePasswordState.value = ChangePasswordState.SecondFactor
                        secondFactor.present(e.challenge)
                    } else {
                        val locked = rateLimiter.recordAuthFailure(
                            RateLimitAction.PASSWORD_CHANGE, e, passwordAttempt = true
                        )
                        val message = when {
                            locked -> R.string.login_error_rate_limit
                            e is FirebaseNetworkException || e is AuthNetworkTimeout -> R.string.login_error_network
                            else -> R.string.mfa_password_change_failed
                        }
                        _changePasswordState.value = ChangePasswordState.Error(applicationContext.getString(message))
                    }
                }
            )
        }
    }

    fun resetChangePasswordState() {
        _changePasswordState.value = ChangePasswordState.Idle
    }

    sealed class ChangePasswordState {
        object Idle : ChangePasswordState()
        object Loading : ChangePasswordState()
        object SecondFactor : ChangePasswordState()
        data class Success(val message: String) : ChangePasswordState()
        data class Error(val message: String) : ChangePasswordState()
    }

    override fun onCleared() {
        cancelBiometricSetup()
        secondFactor.clear()
        cancelPendingSignIn()
    }
}

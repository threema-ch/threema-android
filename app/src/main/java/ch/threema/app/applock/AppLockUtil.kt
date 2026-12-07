package ch.threema.app.applock

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricPrompt.PromptInfo
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.fragment.app.FragmentActivity
import ch.threema.android.checkGrantedPermission
import ch.threema.app.R
import ch.threema.base.utils.getThreemaLogger
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

private val logger = getThreemaLogger("AppLockUtil")

class AppLockUtil(
    private val appContext: Context,
    private val appLockCryptoManager: AppLockCryptoManager,
) {

    /**
     *  Returns `true` if at least one device lock method (pin, pattern, face, fingerprint, ...) is currently configured.
     */
    fun hasDeviceLock(): Boolean =
        appContext.getSystemService<KeyguardManager>()?.isDeviceSecure == true

    fun getBiometricsAuthenticatorState(): BiometricsState {
        if (!appContext.checkGrantedPermission(Manifest.permission.USE_BIOMETRIC)) {
            logger.info("Biometrics permission not granted")
            return BiometricsState.NO_PERMISSION
        }
        val biometricManager = BiometricManager.from(appContext)
        val authenticationStatus: Int = biometricManager.canAuthenticate(BIOMETRIC_STRONG)
        when (authenticationStatus) {
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> logger.info("Biometrics state unknown")
            BiometricManager.BIOMETRIC_SUCCESS -> Unit
            else -> logger.info("Biometrics unavailable ({})", authenticationStatus)
        }
        return when (authenticationStatus) {
            BiometricManager.BIOMETRIC_SUCCESS, BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> BiometricsState.AVAILABLE_OR_UNKNOWN
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> BiometricsState.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricsState.NONE_ENROLLED
            else -> BiometricsState.OTHER
        }
    }

    suspend fun authenticate(activity: FragmentActivity, title: String, subtitle: String, authType: AuthType): AuthenticationResult {
        if (!hasDeviceLock()) {
            logger.warn("No device lock configured")
            // While the biometric prompt callback offers the error codes ERROR_NO_DEVICE_CREDENTIAL or ERROR_NO_BIOMETRICS, we noticed that in some
            // cases the onAuthenticationError function was never called. So we check this here before launching the prompt in an invalid state
            return AuthenticationResult.Error.MissingDeviceLock
        }
        val biometricsState = getBiometricsAuthenticatorState()
        if (authType == AuthType.BIOMETRIC && biometricsState != BiometricsState.AVAILABLE_OR_UNKNOWN) {
            return AuthenticationResult.Error.MissingBiometrics
        }

        logger.info("Trying to authenticate with authType={}", authType)
        val executor = ContextCompat.getMainExecutor(activity)
        val authenticators: Int = getEffectiveAuthenticators(
            desiredAuthType = authType,
        )

        val encryptCipher = if (authType == AuthType.BIOMETRIC) {
            try {
                appLockCryptoManager.getCipherForEncryption()
            } catch (e: Exception) {
                logger.warn("Failed to get cipher", e)
                return AuthenticationResult.Error.BiometricsFailed
            }
        } else {
            null
        }

        return suspendCancellableCoroutine { continuation ->
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (encryptCipher != null) {
                            try {
                                // We try to encrypt dummy data with the provided cipher to test whether it is valid
                                val authenticatedCipher = result.cryptoObject!!.cipher!!
                                authenticatedCipher.doFinal(DUMMY_DATA.toByteArray())
                            } catch (e: Throwable) {
                                logger.error("Failed to encrypt dummy data with authenticated cipher", e)
                                continuation.resume(AuthenticationResult.Error.BiometricsFailed)
                                return
                            }
                        }

                        logger.info("Successfully authenticated (auth type={})", result.authenticationType)
                        continuation.resume(AuthenticationResult.Success)
                    }

                    override fun onAuthenticationFailed() {
                        logger.info("Authentication failed")
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        val result = when (errorCode) {
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                            -> {
                                logger.info("User cancelled the authentication")
                                AuthenticationResult.CancelledByUser
                            }
                            else -> {
                                logger.error("Authentication error (code={}, string={})", errorCode, errString)
                                AuthenticationResult.Error.Other(
                                    message = errString,
                                    code = errorCode,
                                )
                            }
                        }
                        continuation.resume(result)
                    }
                },
            )

            val promptInfo = PromptInfo.Builder().apply {
                setTitle(title)
                setSubtitle(subtitle)
                setAllowedAuthenticators(authenticators)
                if ((authenticators and DEVICE_CREDENTIAL) == 0) {
                    setNegativeButtonText(activity.getString(R.string.cancel))
                }
            }
                .build()

            continuation.invokeOnCancellation {
                logger.info("Canceling authentication")
                prompt.cancelAuthentication()
            }

            if (encryptCipher != null) {
                prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(encryptCipher))
            } else {
                prompt.authenticate(promptInfo)
            }
        }
    }

    private fun getEffectiveAuthenticators(desiredAuthType: AuthType): Int {
        val biometricsAuthenticatorState: BiometricsState = getBiometricsAuthenticatorState()
        return when (desiredAuthType) {
            AuthType.ANY ->
                when (biometricsAuthenticatorState) {
                    BiometricsState.AVAILABLE_OR_UNKNOWN -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        DEVICE_CREDENTIAL or BIOMETRIC_STRONG
                    } else {
                        // Android SDK 29 and lower does not support combining `DEVICE_CREDENTIALS` and `BIOMETRIC_STRONG`
                        DEVICE_CREDENTIAL or BIOMETRIC_WEAK
                    }
                    else -> getDeviceCredentialAuthenticatorCompat()
                }
            AuthType.BIOMETRIC ->
                if (biometricsAuthenticatorState == BiometricsState.AVAILABLE_OR_UNKNOWN) {
                    BIOMETRIC_STRONG
                } else {
                    logger.warn("Biometrics not available, fallback to credentials")
                    getDeviceCredentialAuthenticatorCompat()
                }
        }
    }

    private fun getDeviceCredentialAuthenticatorCompat(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            DEVICE_CREDENTIAL
        } else {
            // Android SDK 29 and lower does not support using `DEVICE_CREDENTIALS` on its own or in combination with `BIOMETRIC_STRONG`
            DEVICE_CREDENTIAL or BIOMETRIC_WEAK
        }
    }

    enum class BiometricsState {
        NO_PERMISSION,
        NO_HARDWARE,
        NONE_ENROLLED,

        /**
         * On older Android versions it may not be possible to determine whether biometrics are available
         * (see [BiometricManager.BIOMETRIC_STATUS_UNKNOWN]). We treat "unknown" the same as "available" to ensure that biometrics are used if
         * available. This is acceptable because we fall back to the system lock in case it turns out biometrics can not be used after all.
         */
        AVAILABLE_OR_UNKNOWN,
        OTHER,
    }

    enum class AuthType {
        ANY,
        BIOMETRIC,
    }

    sealed interface AuthenticationResult {
        data object Success : AuthenticationResult

        data object CancelledByUser : AuthenticationResult

        sealed interface Error : AuthenticationResult {

            data object MissingDeviceLock : Error

            data object MissingBiometrics : Error

            data object BiometricsFailed : Error

            data class Other(val message: CharSequence, val code: Int) : Error
        }
    }

    companion object {
        private const val DUMMY_DATA = "Threema-App-Lock-1234"
    }
}

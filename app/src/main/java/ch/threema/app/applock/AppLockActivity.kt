package ch.threema.app.applock

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import ch.threema.android.ToastDuration
import ch.threema.android.buildActivityIntent
import ch.threema.android.disableExitTransition
import ch.threema.android.getSerializableExtraCompat
import ch.threema.android.showToast
import ch.threema.app.R
import ch.threema.app.activities.AppLockExempt
import ch.threema.app.activities.CloseAppActivity
import ch.threema.app.activities.ThreemaActivity
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.LockAppService
import ch.threema.app.startup.isAppReady
import ch.threema.app.utils.logScreenVisibility
import ch.threema.base.utils.getThreemaLogger
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

private val logger = getThreemaLogger("AppLockActivity")

class AppLockActivity : ThreemaActivity(), AppLockExempt {
    init {
        logScreenVisibility(logger)
    }

    private val preferenceService: PreferenceService by inject()
    private val lockAppService: LockAppService by inject()
    private val appLockUtil: AppLockUtil by inject()

    private val isCheckOnly by lazy {
        intent.getBooleanExtra(INTENT_DATA_CHECK_ONLY, false)
    }
    private val lockMechanism: PreferenceService.LockMechanism by lazy {
        intent.getSerializableExtraCompat<PreferenceService.LockMechanism>(INTENT_DATA_LOCK_MECHANISM)
            ?: preferenceService.getLockMechanism()
    }

    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) {
            return
        }
        if (!isAppReady()) {
            finish()
            return
        }
        setContentView(R.layout.activity_biometric_lock)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        if (!lockAppService.isLocked && !isCheckOnly) {
            finish()
            return
        }

        lifecycleScope.launch {
            when (lockMechanism) {
                PreferenceService.LockMechanism.BIOMETRIC -> tryAuthenticateWithBiometrics()
                PreferenceService.LockMechanism.SYSTEM -> tryAuthenticateWithSystemLock()
                else -> finish()
            }
        }
    }

    private suspend fun tryAuthenticateWithBiometrics() {
        when (val result = tryAuthenticate(authType = AppLockUtil.AuthType.BIOMETRIC)) {
            AppLockUtil.AuthenticationResult.Success -> finishWithSuccess()
            AppLockUtil.AuthenticationResult.CancelledByUser -> finishWithoutSuccess()
            is AppLockUtil.AuthenticationResult.Error.MissingDeviceLock,
            is AppLockUtil.AuthenticationResult.Error.BiometricsFailed,
            -> onError(result)
            is AppLockUtil.AuthenticationResult.Error.MissingBiometrics -> {
                // TODO(ANDR-4317): Consider this case for the fallback behavior
                logger.warn("Failed to authenticate with biometrics, falling back to system lock")
                tryAuthenticateWithSystemLock()
            }
            is AppLockUtil.AuthenticationResult.Error.Other -> {
                // TODO(ANDR-4317): Consider this case for the fallback behavior
                logger.warn(
                    "Failed to authenticate with biometrics (code={}, message={}), falling back to system lock",
                    result.code,
                    result.message,
                )
                tryAuthenticateWithSystemLock()
            }
        }
    }

    private suspend fun tryAuthenticateWithSystemLock() {
        when (val result = tryAuthenticate(authType = AppLockUtil.AuthType.ANY)) {
            AppLockUtil.AuthenticationResult.Success -> finishWithSuccess()
            AppLockUtil.AuthenticationResult.CancelledByUser -> finishWithoutSuccess()
            is AppLockUtil.AuthenticationResult.Error -> onError(result)
        }
    }

    private fun onError(error: AppLockUtil.AuthenticationResult.Error) {
        when (error) {
            AppLockUtil.AuthenticationResult.Error.MissingDeviceLock -> {
                showToast(R.string.no_lockscreen_set, ToastDuration.LONG)
                if (isCheckOnly) {
                    finishWithoutSuccess()
                } else {
                    logger.warn("Disabling system lock because the device is missing a system lock")
                    lockAppService.unlock()
                    preferenceService.setLockMechanism(PreferenceService.LockMechanism.NONE)
                    preferenceService.setArePrivateChatsHidden(false)
                    finishWithSuccess()
                }
            }
            AppLockUtil.AuthenticationResult.Error.MissingBiometrics -> {
                showToast(R.string.error_biometrics_unavailable, ToastDuration.LONG)
                if (isCheckOnly) {
                    finishWithoutSuccess()
                } else {
                    if (appLockUtil.hasDeviceLock()) {
                        logger.warn("Falling back to system lock because no biometrics are available")
                        preferenceService.setLockMechanism(PreferenceService.LockMechanism.SYSTEM)
                    } else {
                        logger.warn("Disabling biometric lock because the device is missing a system lock")
                        lockAppService.unlock()
                        preferenceService.setLockMechanism(PreferenceService.LockMechanism.NONE)
                        preferenceService.setArePrivateChatsHidden(false)
                    }
                    finishWithSuccess()
                }
            }
            is AppLockUtil.AuthenticationResult.Error.BiometricsFailed -> {
                showToast(R.string.an_error_occurred)
                finishWithoutSuccess()
            }
            is AppLockUtil.AuthenticationResult.Error.Other -> {
                showToast("${error.message} (${error.code})")
                finishWithoutSuccess()
            }
        }
    }

    private suspend fun tryAuthenticate(authType: AppLockUtil.AuthType): AppLockUtil.AuthenticationResult =
        appLockUtil.authenticate(
            activity = this,
            title = getString(R.string.prefs_title_access_protection),
            subtitle = getString(R.string.biometric_enter_authentication),
            authType = authType,
        )

    private fun finishWithSuccess() {
        lockAppService.unlock()
        setResult(RESULT_OK)
        finish()
    }

    private fun finishWithoutSuccess() {
        setResult(RESULT_CANCELED)
        if (isCheckOnly) {
            finish()
        } else {
            CloseAppActivity.closeApp(this)
        }
    }

    override fun finish() {
        super.finish()
        disableExitTransition()
    }

    companion object {

        @JvmStatic
        @JvmOverloads
        fun createIntent(
            context: Context,
            checkOnly: Boolean = false,
            lockMechanism: PreferenceService.LockMechanism? = null,
        ) = buildActivityIntent<AppLockActivity>(context) {
            if (lockMechanism != null) {
                putExtra(INTENT_DATA_LOCK_MECHANISM, lockMechanism)
            }
            putExtra(INTENT_DATA_CHECK_ONLY, checkOnly)
        }

        private const val INTENT_DATA_LOCK_MECHANISM = "lock_mechanism"
        private const val INTENT_DATA_CHECK_ONLY = "check"
    }
}

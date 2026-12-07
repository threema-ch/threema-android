package ch.threema.app.activities

import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import ch.threema.android.context
import ch.threema.app.BuildFlavor
import ch.threema.app.GlobalAppState
import ch.threema.app.GlobalAppState.SpecialMode
import ch.threema.app.activities.wizard.WizardBaseActivity
import ch.threema.app.backupcenter.CreateLocalDataBackupActivity
import ch.threema.app.passphrase.PassphraseUnlockActivity
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.preference.service.SynchronizedSettingsService
import ch.threema.app.services.ActivityService
import ch.threema.app.services.LockAppService
import ch.threema.app.services.avatarcache.AvatarCacheService
import ch.threema.app.services.license.LicenseService
import ch.threema.app.setupwizard.RestoreLocalDataBackupActivity
import ch.threema.app.startup.AppStartupActivity
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.app.utils.ConfigUtils
import ch.threema.data.IdentityProvider
import ch.threema.localcrypto.MasterKeyManager
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * The base class for almost all activities in the app.
 *
 * This provides the following base functionality:
 * - If the master key is found to be locked with a passphrase, the activity is closed and the passphrase prompt (through [AppStartupActivity]) is
 *   shown. The activity will be recreated after the master key is unlocked.
 * - The app lock is enforced if needed. Activities may partially opt out by implementing [AppLockExempt].
 * - If a serial license is needed  and no valid license is found, the activity is closed and the user is sent to the [EnterSerialActivity].
 *   Activities may opt out of this by implementing [SerialLicenseCheckExempt]
 * - If the onboarding wizard was not yet completed, the activity is closed and the user is sent to the [WizardBaseActivity]
 * - If the app is found to be in a special mode, this activity is closed and instead the appropriate screen is shown
 * - The screenshot policy is enforced. Activities may want to additionally prohibit screenshots for features requiring extra security, such as
 *   when sensitive information like passwords is displayed.
 *
 * Activities that need none of the functionalities above, or have very specific needs for their behavior, should instead directly extend
 * [AppCompatActivity].
 *
 * Note that unlike [ThreemaLegacyActivity], there is no mechanism to wait for app readiness. It is the responsibility of the implementing activity to
 * handle app readiness, if needed. In most cases, this should be done through a view model.
 *
 * For legacy reasons, this activity also includes the following functionality, which should be moved elsewhere eventually:
 * - Keeping track of whether dark mode is enabled
 * - Clearing the avatar cache when switching between light and dark mode
 */
abstract class ThreemaActivity : AppCompatActivity() {
    private val appStartupMonitor: AppStartupMonitor by inject()
    private val masterKeyManager: MasterKeyManager by inject()
    private val activityService: ActivityService by inject()
    private val synchronizedSettingsService: SynchronizedSettingsService by inject()
    private val lockAppService: LockAppService by inject()
    private val preferenceService: PreferenceService by inject()
    private val globalAppState: GlobalAppState by inject()
    private val avatarCacheService: AvatarCacheService by inject()
    private val licenseService: LicenseService<*> by inject()
    private val identityProvider: IdentityProvider by inject()

    private var savedDayNightMode = 0
    private var isPaused = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        checkSpecialMode()
        if (isFinishing) {
            return
        }

        checkSerialLicense()
        if (isFinishing) {
            return
        }

        checkOnboardingWizard()
        if (isFinishing) {
            return
        }

        checkPassphrase()
        if (isFinishing) {
            return
        }

        applyScreenshotPolicy()

        savedDayNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        ConfigUtils.setCurrentDayNightMode(
            if (savedDayNightMode == Configuration.UI_MODE_NIGHT_YES) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO,
        )
    }

    /**
     * Checks if the app is in a special mode, and if so finishes the activity and instead starts the activity appropriate for the mode.
     */
    private fun checkSpecialMode() {
        when (globalAppState.specialMode) {
            SpecialMode.BACKUP_CREATE,
            SpecialMode.BACKUP_RESTORE,
            -> {
                finish()
                startActivity(BackupRestoreProgressActivity.createIntent(this))
            }
            SpecialMode.CROSS_PLATFORM_BACKUP_CREATE -> {
                if (this !is CreateLocalDataBackupActivity) {
                    finish()
                    startActivity(CreateLocalDataBackupActivity.createIntent(this))
                }
            }
            SpecialMode.CROSS_PLATFORM_BACKUP_RESTORE -> {
                if (this !is RestoreLocalDataBackupActivity) {
                    finish()
                    startActivity(RestoreLocalDataBackupActivity.createIntent(this))
                }
            }
            null -> Unit
        }
    }

    private fun checkSerialLicense() {
        when (BuildFlavor.licenseType) {
            BuildFlavor.LicenseType.WORK,
            BuildFlavor.LicenseType.SERIAL,
            -> Unit
            else -> return
        }
        if (this is SerialLicenseCheckExempt) {
            return
        }
        if (appStartupMonitor.isReady()) {
            switchToLicenseScreenIfNeeded()
        } else {
            // If the app is not ready, we wait for readiness while the activity proceeds to initialize itself.
            // This may allow the activity to be briefly visible even though no valid license exists, before it
            // is closed and the license screen is shown.
            lifecycleScope.launch {
                appStartupMonitor.awaitAll()
                switchToLicenseScreenIfNeeded()
            }
        }
    }

    @Suppress("SimplifyBooleanWithConstants")
    private fun switchToLicenseScreenIfNeeded() {
        if (
            (BuildFlavor.IS_ON_PREM && preferenceService.getOppfUrl() == null) ||
            (!licenseService.hasCredentials() || !licenseService.isLicensed)
        ) {
            startActivity(EnterSerialActivity.createIntent(this))
            finish()
            return
        }
    }

    private fun checkOnboardingWizard() {
        if (this !is WizardBaseActivity && preferenceService.isOnboardingWizardRunning() && identityProvider.hasIdentity()) {
            startActivity(WizardBaseActivity.createIntent(this))
            finish()
        }
    }

    private fun checkPassphrase() {
        if (appStartupMonitor.isReady() || this is PassphraseUnlockActivity) {
            return
        }
        lifecycleScope.launch {
            if (masterKeyManager.isProtected() && masterKeyManager.isLockedWithPassphrase()) {
                startActivity(AppStartupActivity.createIntent(context, intent))
                finish()
            }
        }
    }

    private fun applyScreenshotPolicy() {
        if (lockAppService.isLockingEnabled || synchronizedSettingsService.areScreenshotsDisabled()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        // Here we intentionally don't clear the flag if the screenshot policy doesn't require it,
        // as there may be other reasons for the flag to be set, and we want to err on the side of security.
    }

    override fun onResume() {
        activityService.resume(this)
        checkSpecialMode()
        super.onResume()
        if (isPaused) {
            applyScreenshotPolicy()
            isPaused = false
        }
    }

    override fun onPause() {
        super.onPause()
        isPaused = true
        activityService.pause(this)
    }

    override fun onDestroy() {
        activityService.destroy(this)
        super.onDestroy()
    }

    override fun onUserInteraction() {
        activityService.userInteract(this)
        super.onUserInteraction()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        val newDayNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (savedDayNightMode != newDayNightMode) {
            savedDayNightMode = newDayNightMode
            ConfigUtils.setCurrentDayNightMode(
                if (newDayNightMode == Configuration.UI_MODE_NIGHT_YES) {
                    AppCompatDelegate.MODE_NIGHT_YES
                } else {
                    AppCompatDelegate.MODE_NIGHT_NO
                },
            )

            // Reset avatar cache on theme change so that the default avatars are loaded with the correct (themed) color
            avatarCacheService.clear()
            recreate()
        }
        super.onConfigurationChanged(newConfig)
    }
}

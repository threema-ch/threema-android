package ch.threema.app.preference

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.DropDownPreference
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import ch.threema.android.dismissDialog
import ch.threema.android.showToast
import ch.threema.app.AppConstants
import ch.threema.app.R
import ch.threema.app.applock.AppLockActivity
import ch.threema.app.applock.AppLockUtil
import ch.threema.app.dialogs.GenericAlertDialog
import ch.threema.app.dialogs.GenericAlertDialog.DialogClickListener
import ch.threema.app.dialogs.GenericProgressDialog
import ch.threema.app.dialogs.PasswordEntryDialog
import ch.threema.app.dialogs.PasswordEntryDialog.PasswordEntryDialogClickListener
import ch.threema.app.dialogs.ThreemaDialogFragment
import ch.threema.app.passphrase.PassphraseUnlockActivity
import ch.threema.app.pinlock.PinLockActivity
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.preference.usecases.RemoveAllPrivateMarksUseCase
import ch.threema.app.services.ConversationService
import ch.threema.app.utils.logScreenVisibility
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.localcrypto.MasterKeyManager
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

private val logger = getThreemaLogger("SettingsSecurityFragment")

class SettingsSecurityFragment : ThreemaPreferenceFragment(), PasswordEntryDialogClickListener, DialogClickListener {
    init {
        logScreenVisibility(logger)
    }

    private val masterKeyManager: MasterKeyManager by inject()
    private val preferenceService: PreferenceService by inject()
    private val appLockUtil: AppLockUtil by inject()
    private val dispatcherProvider: DispatcherProvider by inject()
    private val removeAllPrivateMarksUseCase: RemoveAllPrivateMarksUseCase by inject()
    private val conversationService: ConversationService by inject()

    private lateinit var pinPreference: Preference
    private lateinit var uiLockSwitchPreference: TwoStatePreference
    private lateinit var graceTimePreference: DropDownPreference
    private lateinit var lockMechanismPreference: DropDownPreference
    private lateinit var masterKeyPreference: Preference
    private lateinit var masterKeySwitchPreference: TwoStatePreference

    private lateinit var fragmentView: View

    // True once the user has unlocked the settings. It is persisted so that the unlocked state survives configuration changes and process death,
    // while a still-locked screen re-prompts.
    private var isUnlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isUnlocked = savedInstanceState?.getBoolean(KEY_UNLOCKED) == true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_UNLOCKED, isUnlocked)
    }

    private val unlockLauncher = registerForActivityResult<Intent, ActivityResult?>(StartActivityForResult()) { result: ActivityResult ->
        if (result.resultCode == Activity.RESULT_OK) {
            onUnlocked()
        } else {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
    }

    private val setSystemLockLauncher = registerForActivityResult<Intent, ActivityResult?>(StartActivityForResult()) { result: ActivityResult ->
        if (result.resultCode == Activity.RESULT_OK) {
            setLockMechanismPreferenceValue(PreferenceService.LockMechanism.SYSTEM)
            if (uiLockSwitchPreference.isChecked) {
                preferenceService.setAppLockEnabled(true)
            }
            updateLockPreferences()
        }
    }

    private val removePassphraseLauncher = registerForActivityResult<Intent, ActivityResult?>(StartActivityForResult()) { result: ActivityResult ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val passphrase = PassphraseUnlockActivity.getPassphrase(result.data!!)
            if (passphrase != null) {
                viewLifecycleOwner.lifecycleScope.launch {
                    // optimistically set the switch's state to false. It will get corrected later if the operation fails
                    masterKeySwitchPreference.setChecked(false)
                    try {
                        withContext(dispatcherProvider.worker) {
                            masterKeyManager.removePassphrase(passphrase)
                        }
                    } catch (e: Exception) {
                        logger.error("Failed to remove passphrase", e)
                        showToast(R.string.an_error_occurred)
                    }
                    if (!isAdded) {
                        return@launch
                    }
                    updateMasterKeyPreferences()
                }
            } else {
                logger.error("Passphrase not received, cannot remove")
            }
        }
    }

    private val unlockPassphraseForChangeLauncher =
        registerForActivityResult<Intent, ActivityResult?>(StartActivityForResult()) { result: ActivityResult? ->
            if (result?.resultCode == Activity.RESULT_OK && result.data != null) {
                val oldPassphrase = PassphraseUnlockActivity.getPassphrase(result.data!!)
                if (oldPassphrase != null) {
                    startChangePassphraseActivity(oldPassphrase)
                } else {
                    logger.error("Passphrase not received, cannot change")
                }
            }
        }

    override fun initializePreferences() {
        uiLockSwitchPreference = getPref(R.string.preferences__lock_ui_switch)
        lockMechanismPreference = getPref(R.string.preferences__lock_mechanism)
        pinPreference = getPref(R.string.preferences__pin_lock_code)
        graceTimePreference = getPref(R.string.preferences__pin_lock_grace_time)
        masterKeyPreference = getPref(getString(R.string.preferences__masterkey_passphrase))
        masterKeySwitchPreference = getPref(getString(R.string.preferences__masterkey_switch))

        // Stable view ids for UI tests
        lockMechanismPreference.setViewId(R.id.security_lock_mechanism)
        pinPreference.setViewId(R.id.security_set_pin)
        uiLockSwitchPreference.setViewId(R.id.security_app_lock)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        fragmentView = view

        // Initially, the complete view is made invisible, until the user unlocks the settings using the configured lock mechanism.
        fragmentView.visibility = View.INVISIBLE

        super.onViewCreated(view, savedInstanceState)
        val lockMechanism = preferenceService.getLockMechanism()

        // TODO(ANDR-4317): Rethink and improve the fallback mechanism
        if (lockMechanism == PreferenceService.LockMechanism.PIN && !preferenceService.isPinSet()) {
            logger.warn("Lock mechanism was set to PIN but no PIN is set, thus disabling lock mechanism")
            removeAccessProtection()
            onUnlocked()
            return
        }

        if (isUnlocked) {
            onUnlocked()
            return
        }

        when (lockMechanism) {
            PreferenceService.LockMechanism.NONE -> onUnlocked()
            PreferenceService.LockMechanism.PIN -> unlockLauncher.launch(
                PinLockActivity.createIntent(requireContext(), checkOnly = true),
            )

            PreferenceService.LockMechanism.SYSTEM,
            PreferenceService.LockMechanism.BIOMETRIC,
            -> unlockLauncher.launch(
                AppLockActivity.createIntent(requireContext(), checkOnly = true),
            )
        }
    }

    private fun onUnlocked() {
        isUnlocked = true
        fragmentView.isVisible = true

        uiLockSwitchPreference.setChecked(preferenceService.isAppLockEnabled())

        val entries = lockMechanismPreference.entries

        if (!isBiometricLockSupported()) {
            // TODO(ANDR-4317): Rethink and improve the fallback mechanism
            if (preferenceService.getLockMechanism() == PreferenceService.LockMechanism.BIOMETRIC) {
                if (appLockUtil.hasDeviceLock()) {
                    preferenceService.setLockMechanism(PreferenceService.LockMechanism.SYSTEM)
                } else {
                    removeAccessProtection()
                }
            }

            // Remove the "Biometric" option from the dropdown
            lockMechanismPreference.setEntries(entries.copyOf(3))
        }

        lockMechanismPreference.setValueIndex(
            when (preferenceService.getLockMechanism()) {
                PreferenceService.LockMechanism.NONE -> 0
                PreferenceService.LockMechanism.PIN -> 1
                PreferenceService.LockMechanism.SYSTEM -> 2
                PreferenceService.LockMechanism.BIOMETRIC -> 3
            },
        )

        updateLockPreferences()

        setGraceTime()

        lockMechanismPreference.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
            val newLockMechanism = PreferenceService.LockMechanism.deserialize(newValue as String)
                ?: PreferenceService.LockMechanism.NONE
            when (newLockMechanism) {
                PreferenceService.LockMechanism.NONE -> onNoneLockMechanismSelected()
                PreferenceService.LockMechanism.PIN -> onPinLockMechanismSelected()
                PreferenceService.LockMechanism.SYSTEM -> onSystemLockMechanismSelected()
                PreferenceService.LockMechanism.BIOMETRIC -> onBiometricLockMechanismSelected()
            }
            updateLockPreferences()
            false
        }

        uiLockSwitchPreference.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { preference, newValue ->
            val newCheckedValue = newValue == true
            val oldCheckedValue = (preference as TwoStatePreference).isChecked
            if (oldCheckedValue != newCheckedValue) {
                preferenceService.setAppLockEnabled(false)
                if (newCheckedValue) {
                    if (getLockMechanismPreferenceValue() == PreferenceService.LockMechanism.NONE) {
                        return@OnPreferenceChangeListener false
                    }
                    setGraceTime()
                    preferenceService.setAppLockEnabled(true)
                }
            }
            true
        }

        pinPreference.onClick {
            if (preferenceService.isPinSet()) {
                showSetPinDialog()
            }
        }

        updateGraceTimePreferenceSummary(graceTimePreference.value)
        graceTimePreference.onChange<String> { graceTime ->
            updateGraceTimePreferenceSummary(graceTime)
        }

        masterKeyPreference.onClick {
            unlockPassphraseForChangeLauncher.launch(
                PassphraseUnlockActivity.createIntent(requireContext(), checkOnly = true, returnPassphrase = true),
            )
        }

        updateMasterKeyPreferences()

        masterKeySwitchPreference.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
            if (newValue == true) {
                startSetPassphraseActivity()
            } else {
                removePassphraseLauncher.launch(
                    PassphraseUnlockActivity.createIntent(requireContext(), checkOnly = true, returnPassphrase = true),
                )
            }
            false
        }
    }

    private fun onNoneLockMechanismSelected() {
        // Note that we force a reload because the settings can be opened directly so that the conversations are not yet up to date.
        if (conversationService.hasAnyPrivateConversations(true)) {
            showPrivateChatsConfirmDialog()
        } else {
            removeAccessProtection()
        }
    }

    private fun onPinLockMechanismSelected() {
        val dialog = GenericAlertDialog.newInstance(
            /* title = */
            R.string.warning,
            /* messageString = */
            getString(R.string.password_remember_warning, getString(R.string.app_name)),
            /* positive = */
            R.string.ok,
            /* negative = */
            R.string.cancel,
        )
        dialog.setTargetFragment(this@SettingsSecurityFragment, 0)
        dialog.show(parentFragmentManager, DIALOG_TAG_PASSWORD_REMINDER_PIN)
    }

    private fun isBiometricLockSupported(): Boolean =
        when (appLockUtil.getBiometricsAuthenticatorState()) {
            AppLockUtil.BiometricsState.AVAILABLE_OR_UNKNOWN,
            -> true
            AppLockUtil.BiometricsState.OTHER,
            AppLockUtil.BiometricsState.NO_PERMISSION,
            AppLockUtil.BiometricsState.NO_HARDWARE,
            AppLockUtil.BiometricsState.NONE_ENROLLED,
            -> false
        }

    private fun updateGraceTimePreferenceSummary(graceTime: String?) {
        resources.getStringArray(R.array.list_pin_grace_time_values)
            .indexOfFirst { it == graceTime }
            .takeUnless { it == -1 }
            ?.let { index -> resources.getStringArray(R.array.list_pin_grace_time)[index] }
            ?.let { summary ->
                graceTimePreference.setSummary(summary)
            }
    }

    private fun updateLockPreferences() {
        pinPreference.setSummary(
            if (preferenceService.isPinSet()) {
                getString(R.string.click_here_to_change_pin)
            } else {
                getString(R.string.prefs_title_pin_code)
            },
        )
        lockMechanismPreference.setSummary(lockMechanismPreference.getEntry())

        val lockMechanism = lockMechanismPreference.value
            ?.let(PreferenceService.LockMechanism::deserialize)
            ?: PreferenceService.LockMechanism.NONE
        when (lockMechanism) {
            PreferenceService.LockMechanism.NONE -> {
                pinPreference.isEnabled = false
                graceTimePreference.isEnabled = false
                uiLockSwitchPreference.setChecked(false)
                uiLockSwitchPreference.isEnabled = false
                preferenceService.setPin(null)
                preferenceService.setAppLockEnabled(false)
            }

            PreferenceService.LockMechanism.PIN -> {
                pinPreference.isEnabled = true
                graceTimePreference.isEnabled = true
                uiLockSwitchPreference.isEnabled = true
            }

            PreferenceService.LockMechanism.SYSTEM,
            PreferenceService.LockMechanism.BIOMETRIC,
            -> {
                pinPreference.isEnabled = false
                graceTimePreference.isEnabled = true
                uiLockSwitchPreference.isEnabled = true
                preferenceService.setPin(null)
            }
        }

        lockMechanismPreference.refresh()
    }

    private fun showSetPinDialog() {
        val dialogFragment: DialogFragment = PasswordEntryDialog.newInstance(
            /* title = */
            R.string.set_pin_menu_title,
            /* message = */
            R.string.set_pin_summary_intro,
            /* hint = */
            R.string.set_pin_hint,
            /* positive = */
            R.string.ok,
            /* negative = */
            R.string.cancel,
            /* minLength = */
            AppConstants.MIN_PIN_LENGTH,
            /* maxLength = */
            AppConstants.MAX_PIN_LENGTH,
            /* confirmHint = */
            R.string.set_pin_again_summary,
            /* inputType = */
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            /* checkboxText = */
            0,
            /* showForgotPwHint = */
            PasswordEntryDialog.ForgotHintType.NONE,
            /* requestKey = */
            null,
        )
        dialogFragment.setTargetFragment(this, 0)
        dialogFragment.show(parentFragmentManager, DIALOG_TAG_PIN)
    }

    private fun onSystemLockMechanismSelected() {
        if (appLockUtil.hasDeviceLock()) {
            setSystemLockLauncher.launch(
                AppLockActivity.createIntent(requireContext(), checkOnly = true, lockMechanism = PreferenceService.LockMechanism.SYSTEM),
            )
        } else {
            val snackbar = Snackbar.make(fragmentView, R.string.no_lockscreen_set, Snackbar.LENGTH_LONG)
            snackbar.setAction(R.string.configure) {
                startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
            }
            snackbar.show()
        }
    }

    private fun onBiometricLockMechanismSelected() {
        when (appLockUtil.getBiometricsAuthenticatorState()) {
            AppLockUtil.BiometricsState.NO_PERMISSION -> showToast(R.string.biometrics_no_permission)
            AppLockUtil.BiometricsState.NONE_ENROLLED -> showToast(R.string.biometrics_not_enrolled)
            AppLockUtil.BiometricsState.NO_HARDWARE,
            AppLockUtil.BiometricsState.OTHER,
            -> showToast(R.string.biometrics_not_avilable)

            AppLockUtil.BiometricsState.AVAILABLE_OR_UNKNOWN -> setBiometricLock()
        }
    }

    private fun setBiometricLock() {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = appLockUtil.authenticate(
                activity = requireActivity(),
                title = getString(R.string.prefs_title_access_protection),
                subtitle = getString(R.string.biometric_enter_authentication),
                authType = AppLockUtil.AuthType.BIOMETRIC,
            )
            if (result == AppLockUtil.AuthenticationResult.Success) {
                // The user confirmed the new lock mechanism, so persist it even if the fragment is no longer attached.
                setLockMechanismPreferenceValue(PreferenceService.LockMechanism.BIOMETRIC)
                if (uiLockSwitchPreference.isChecked) {
                    preferenceService.setLockMechanism(PreferenceService.LockMechanism.BIOMETRIC)
                }
            }
            if (!isAdded) {
                return@launch
            }

            when (result) {
                AppLockUtil.AuthenticationResult.Success -> {
                    Snackbar.make(fragmentView, R.string.biometric_authentication_successful, Snackbar.LENGTH_LONG).show()
                    updateLockPreferences()
                }
                AppLockUtil.AuthenticationResult.CancelledByUser -> Unit
                AppLockUtil.AuthenticationResult.Error.MissingBiometrics -> {
                    logger.error("Failed to enable the biometric app lock: missing biometrics")
                    showToast(R.string.an_error_occurred)
                }
                is AppLockUtil.AuthenticationResult.Error.BiometricsFailed -> {
                    logger.error("Failed to enable biometric app lock: biometrics failed")
                    showToast(R.string.an_error_occurred)
                }
                AppLockUtil.AuthenticationResult.Error.MissingDeviceLock -> {
                    logger.error("Failed to enable the biometric app lock because no device lock is currently configured")
                    showToast(R.string.an_error_occurred)
                }
                is AppLockUtil.AuthenticationResult.Error.Other -> {
                    logger.error("Failed to enable the biometric app lock: code {}", result.code)
                    showToast("${result.message} (${result.code})")
                }
            }
        }
    }

    private fun setGraceTime() {
        val graceTime = graceTimePreference.value.toInt()
        if (graceTime >= 0 && graceTime < 30) {
            graceTimePreference.setValue(GRACE_TIME_NEVER)
            updateGraceTimePreferenceSummary(graceTimePreference.value)
        }
    }

    private fun startSetPassphraseActivity() {
        val dialog = GenericAlertDialog.newInstance(
            /* title = */
            R.string.warning,
            /* messageString = */
            getString(R.string.password_remember_warning, getString(R.string.app_name)),
            /* positive = */
            R.string.ok,
            /* negative = */
            R.string.cancel,
        )
        dialog.setTargetFragment(this, 0)
        dialog.show(parentFragmentManager, DIALOG_TAG_PASSWORD_REMINDER_PASSPHRASE)
    }

    private fun startChangePassphraseActivity(oldPassphrase: CharArray?) {
        val dialogFragment: ThreemaDialogFragment = PasswordEntryDialog.newInstance(
            /* title = */
            R.string.masterkey_passphrase_title,
            /* message = */
            R.string.masterkey_passphrase_summary,
            /* hint = */
            R.string.masterkey_passphrase_hint,
            /* positive = */
            R.string.ok,
            /* negative = */
            R.string.cancel,
            /* minLength = */
            8,
            /* maxLength = */
            0,
            /* confirmHint = */
            R.string.masterkey_passphrase_again_summary,
            /* inputType = */
            0,
            /* checkboxText = */
            0,
            /* showForgotPwHint = */
            PasswordEntryDialog.ForgotHintType.NONE,
            /* requestKey = */
            null,
        )
        dialogFragment.setTargetFragment(this, 0)
        if (oldPassphrase != null) {
            dialogFragment.setData(oldPassphrase)
        }
        dialogFragment.show(parentFragmentManager, DIALOG_TAG_PASSPHRASE)
    }

    private fun updateMasterKeyPreferences() {
        val hasPassphrase = masterKeyManager.isProtectedWithPassphrase()
        masterKeyPreference.setSummary(
            if (hasPassphrase) {
                getString(R.string.click_here_to_change_passphrase)
            } else {
                getString(R.string.prefs_masterkey_passphrase)
            },
        )
        masterKeySwitchPreference.isChecked = hasPassphrase
    }

    private fun showPrivateChatsConfirmDialog() {
        val dialog = GenericAlertDialog.newInstance(
            /* title = */
            R.string.hide_chat,
            /* messageString = */
            getString(R.string.access_protection_private_chats_warning),
            /* positive = */
            R.string.ok,
            /* negative = */
            R.string.cancel,
        )
        dialog.setTargetFragment(this, 0)
        dialog.show(parentFragmentManager, DIALOG_TAG_UNHIDE_CHATS_CONFIRM)
    }

    override fun onYes(tag: String?, text: String, isChecked: Boolean, data: Any?) {
        when (tag) {
            DIALOG_TAG_PIN -> if (preferenceService.setPin(text)) {
                setLockMechanismPreferenceValue(PreferenceService.LockMechanism.PIN)
                if (uiLockSwitchPreference.isChecked) {
                    preferenceService.setAppLockEnabled(true)
                }
                updateLockPreferences()
            } else {
                showToast(R.string.pin_invalid_not_set)
            }

            DIALOG_TAG_PASSPHRASE -> {
                val oldPassphrase = if (data != null) data as CharArray else null
                viewLifecycleOwner.lifecycleScope.launch {
                    showProgressDialog(title = getString(R.string.setting_masterkey_passphrase))
                    // optimistically set the switch's state to true. It will get corrected later if the operation fails
                    masterKeySwitchPreference.isChecked = true
                    try {
                        withContext(dispatcherProvider.worker) {
                            masterKeyManager.setPassphrase(text.toCharArray(), oldPassphrase)
                        }
                    } catch (e: Exception) {
                        logger.error("Failed to set passphrase", e)
                        showToast(R.string.an_error_occurred)
                    } finally {
                        hideProgressDialog()
                    }
                    if (!isAdded) {
                        return@launch
                    }
                    updateMasterKeyPreferences()
                }
            }
        }
    }

    private fun showProgressDialog(title: String? = null) {
        GenericProgressDialog.newInstance(title, getString(R.string.please_wait))
            .show(parentFragmentManager, DIALOG_TAG_PROGRESS)
    }

    private fun hideProgressDialog() {
        if (!isAdded) {
            return
        }
        parentFragmentManager.dismissDialog(DIALOG_TAG_PROGRESS)
    }

    override fun onYes(tag: String?, data: Any?) {
        when (tag) {
            DIALOG_TAG_PASSWORD_REMINDER_PIN -> showSetPinDialog()
            DIALOG_TAG_PASSWORD_REMINDER_PASSPHRASE -> startChangePassphraseActivity(oldPassphrase = null)
            DIALOG_TAG_UNHIDE_CHATS_CONFIRM -> removeAccessProtection()
        }
    }

    private fun removeAccessProtection() {
        logger.info("Removing lock mechanism and private marks")
        preferenceService.setArePrivateChatsHidden(false)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                // Note that we force a reload because the settings can be opened directly so that the conversations are not yet up to date.
                if (conversationService.hasAnyPrivateConversations(true)) {
                    showProgressDialog()
                    withContext(dispatcherProvider.worker) {
                        removeAllPrivateMarksUseCase.call()
                    }
                }
                setLockMechanismPreferenceValue(PreferenceService.LockMechanism.NONE)
                if (!isAdded) {
                    // The private marks have already been removed, so persist the removal of the lock mechanism even though the UI is no longer
                    // available.
                    preferenceService.setPin(null)
                    preferenceService.setAppLockEnabled(false)
                    return@launch
                }
                updateLockPreferences()
            } catch (e: Exception) {
                logger.error("Failed to remove private marks", e)
                showToast(R.string.an_error_occurred)
            } finally {
                hideProgressDialog()
            }
        }
    }

    private fun getLockMechanismPreferenceValue(): PreferenceService.LockMechanism =
        lockMechanismPreference.value?.let(PreferenceService.LockMechanism::deserialize) ?: PreferenceService.LockMechanism.NONE

    private fun setLockMechanismPreferenceValue(value: PreferenceService.LockMechanism) {
        lockMechanismPreference.value = value.serialized
    }

    override fun getPreferenceTitleResource() = R.string.prefs_security

    override fun getPreferenceResource() = R.xml.preference_security

    companion object {
        private const val DIALOG_TAG_PASSPHRASE = "passphrase"
        private const val DIALOG_TAG_PROGRESS = "progress"
        private const val DIALOG_TAG_PIN = "pin"
        private const val DIALOG_TAG_UNHIDE_CHATS_CONFIRM = "unhide"
        private const val DIALOG_TAG_PASSWORD_REMINDER_PIN = "pin_reminder"
        private const val DIALOG_TAG_PASSWORD_REMINDER_PASSPHRASE = "passphrase_reminder"

        private const val GRACE_TIME_NEVER = "-1"

        private const val KEY_UNLOCKED = "is_unlocked"
    }
}

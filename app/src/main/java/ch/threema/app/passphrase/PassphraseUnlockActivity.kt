package ch.threema.app.passphrase

import android.content.Context
import android.content.Intent
import android.graphics.PorterDuff
import android.os.Bundle
import android.text.Editable
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import ch.threema.android.bindExtra
import ch.threema.android.buildActivityIntent
import ch.threema.android.buildIntent
import ch.threema.android.dismissDialog
import ch.threema.android.getColorFromAttribute
import ch.threema.android.textwatchers.SimpleTextWatcher
import ch.threema.app.R
import ch.threema.app.activities.AppLockExempt
import ch.threema.app.activities.SerialLicenseCheckExempt
import ch.threema.app.activities.ThreemaActivity
import ch.threema.app.dialogs.GenericProgressDialog
import ch.threema.app.services.LifetimeService
import ch.threema.app.services.withConnection
import ch.threema.app.startup.awaitAppReady
import ch.threema.app.ui.InsetSides
import ch.threema.app.ui.SpacingValues
import ch.threema.app.ui.ThreemaTextInputEditText
import ch.threema.app.ui.applyDeviceInsetsAsPadding
import ch.threema.app.utils.EditTextUtil
import ch.threema.app.utils.logScreenVisibility
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.common.consume
import ch.threema.common.waitAtMost
import ch.threema.localcrypto.MasterKeyManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

private val logger = getThreemaLogger("PassphraseUnlockActivity")

class PassphraseUnlockActivity : ThreemaActivity(), SerialLicenseCheckExempt, AppLockExempt {
    init {
        logScreenVisibility(logger)
    }

    private val masterKeyManager: MasterKeyManager by inject()
    private val dispatcherProvider: DispatcherProvider by inject()
    private val lifetimeService: LifetimeService by inject()

    private lateinit var passphraseText: ThreemaTextInputEditText
    private lateinit var passphraseLayout: TextInputLayout
    private lateinit var unlockButton: MaterialButton

    private val isCheckOnly by bindExtra { isCheckOnly() }
    private val shouldReturnPassphrase by bindExtra { shouldReturnPassphrase() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) {
            return
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(R.layout.activity_unlock_masterkey)
        findViewById<View>(R.id.top_view).applyDeviceInsetsAsPadding(InsetSides.all(), SpacingValues.horizontal(R.dimen.grid_unit_x2))

        findViewById<TextView>(R.id.unlock_info).let { infoText ->
            val color = getColorFromAttribute(R.attr.colorOnSurface)
            infoText.compoundDrawables[0].setColorFilter(color, PorterDuff.Mode.SRC_IN)
        }

        passphraseLayout = findViewById(R.id.passphrase_layout)
        passphraseText = findViewById(R.id.passphrase)
        passphraseText.addTextChangedListener(PasswordWatcher())
        passphraseText.setOnKeyListener { _: View?, keyCode: Int, event: KeyEvent ->
            when {
                event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_ENTER && isValidEntry(passphraseText) -> consume {
                    doUnlock()
                }
                else -> false
            }
        }
        passphraseText.setOnEditorActionListener { _: TextView?, actionId: Int, _: KeyEvent? ->
            when {
                actionId == EditorInfo.IME_ACTION_GO && isValidEntry(passphraseText) -> consume {
                    doUnlock()
                }
                else -> false
            }
        }

        unlockButton = findViewById(R.id.unlock_button)
        unlockButton.setOnClickListener { doUnlock() }
        unlockButton.isClickable = false
        unlockButton.setEnabled(false)
    }

    override fun onStart() {
        super.onStart()
        if (!isCheckOnly && !masterKeyManager.isLockedWithPassphrase()) {
            finish()
        }
    }

    private fun doUnlock() {
        unlockButton.isEnabled = false
        unlockButton.isClickable = false

        // Hide keyboard to make error message visible on low resolution displays
        EditTextUtil.hideSoftKeyboard(this.passphraseText)

        unlock(passphraseText.passphrase)
    }

    private inner class PasswordWatcher : SimpleTextWatcher() {
        override fun afterTextChanged(editable: Editable) {
            if (!passphraseText.text.isNullOrEmpty()) {
                passphraseLayout.error = null
            }
            val isValid = isValidEntry(passphraseText)
            unlockButton.isEnabled = isValid
            unlockButton.isClickable = isValid
        }
    }

    private fun isValidEntry(passphraseText: EditText) = passphraseText.text.length >= PASSPHRASE_MIN_LENGTH

    private fun unlock(passphrase: CharArray) {
        if (!isCheckOnly && !masterKeyManager.isLockedWithPassphrase()) {
            finish()
            return
        }
        showUnlockingDialog()

        lifecycleScope.launch {
            val isValid = withContext(dispatcherProvider.worker) {
                if (isCheckOnly) {
                    try {
                        masterKeyManager.checkPassphrase(passphrase)
                    } catch (e: Exception) {
                        logger.error("Failed to check master key passphrase", e)
                        false
                    }
                } else {
                    try {
                        masterKeyManager.unlockWithPassphrase(passphrase)
                    } catch (e: Exception) {
                        logger.error("Failed to unlock master key with passphrase", e)
                        false
                    }
                }
            }

            if (!isValid) {
                passphraseLayout.error = getString(R.string.invalid_passphrase)
                passphraseText.setText("")
            } else {
                if (!isCheckOnly) {
                    NotificationManagerCompat.from(applicationContext).cancelAll()
                    triggerConnection()
                }

                if (shouldReturnPassphrase) {
                    setResult(
                        RESULT_OK,
                        buildIntent {
                            putExtra(RESULT_PASSPHRASE, passphrase)
                        },
                    )
                } else {
                    // Clear the passphrase from memory
                    passphrase.fill(' ')
                    setResult(RESULT_OK)
                }
                finish()
            }
            hideUnlockingDialog()
        }
    }

    private fun showUnlockingDialog() {
        GenericProgressDialog.newInstance(R.string.masterkey_unlocking, R.string.please_wait).show(supportFragmentManager, DIALOG_TAG_UNLOCKING)
    }

    private fun hideUnlockingDialog() {
        supportFragmentManager.dismissDialog(DIALOG_TAG_UNLOCKING)
    }

    private suspend fun triggerConnection() {
        waitAtMost(timeout = 3.seconds) {
            awaitAppReady()

            // in most cases, the app will be in the foreground after unlocking the passphrase, so a connection will be acquired anyway.
            // to be on the safe side, however, we briefly acquire a connection here anyway, to also handle the case where the app goes to
            // the background immediately after unlocking
            lifetimeService.withConnection(sourceTag = "passphraseUnlock", linger = 20.seconds)
        }
    }

    companion object {
        private const val DIALOG_TAG_UNLOCKING = "dtu"

        private const val PASSPHRASE_MIN_LENGTH = 8

        private const val EXTRA_PASSPHRASE_CHECK = "check"
        private const val EXTRA_RETURN_PASSPHRASE = "return_passphrase"

        private const val RESULT_PASSPHRASE = "passphrase_result"

        private fun Intent.isCheckOnly(): Boolean =
            getBooleanExtra(EXTRA_PASSPHRASE_CHECK, false)

        private fun Intent.shouldReturnPassphrase(): Boolean =
            getBooleanExtra(EXTRA_RETURN_PASSPHRASE, false)

        @JvmStatic
        fun createIntent(context: Context, checkOnly: Boolean = false, returnPassphrase: Boolean = false) =
            buildActivityIntent<PassphraseUnlockActivity>(context) {
                putExtra(EXTRA_PASSPHRASE_CHECK, checkOnly)
                putExtra(EXTRA_RETURN_PASSPHRASE, returnPassphrase)
            }

        @JvmStatic
        fun getPassphrase(intent: Intent): CharArray? =
            intent.getCharArrayExtra(RESULT_PASSPHRASE)
    }
}

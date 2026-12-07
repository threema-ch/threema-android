package ch.threema.app.activities.wizard;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.io.IOException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import ch.threema.android.LifecycleAwareAsyncTask;
import ch.threema.app.R;
import ch.threema.app.activities.ThreemaActivity;
import ch.threema.app.connection.ServerConnectionManager;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.dialogs.GenericProgressDialog;
import ch.threema.app.dialogs.PasswordEntryDialog;
import ch.threema.app.dialogs.SimpleStringAlertDialog;
import ch.threema.app.dialogs.WizardDialog;
import ch.threema.app.dialogs.WizardSafeSearchPhoneDialog;
import ch.threema.app.threemasafe.ThreemaSafeAdvancedDialog;
import ch.threema.app.threemasafe.ThreemaSafeMDMConfig;
import ch.threema.app.threemasafe.ThreemaSafeServerInfo;
import ch.threema.app.threemasafe.ThreemaSafeServiceImpl;
import ch.threema.app.ui.InsetSides;
import ch.threema.app.ui.LongToast;
import ch.threema.app.ui.SpacingValues;
import ch.threema.app.ui.ViewExtensionsKt;
import ch.threema.app.ui.interop.TextButtonPrimaryXml;
import ch.threema.app.utils.AppRestarter;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.DialogUtil;
import ch.threema.app.utils.executor.BackgroundExecutor;
import ch.threema.app.utils.executor.BackgroundTask;
import ch.threema.base.ThreemaException;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.common.Http;
import ch.threema.common.HttpResponseException;
import ch.threema.domain.protocol.csp.ProtocolDefines;
import kotlin.Lazy;

import static ch.threema.app.startup.AppStartupUtilKt.isAppReady;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

public class WizardSafeRestoreActivity extends ThreemaActivity implements
    PasswordEntryDialog.PasswordEntryDialogClickListener,
    WizardSafeSearchPhoneDialog.WizardSafeSearchPhoneDialogCallback,
    WizardDialog.WizardDialogCallback,
    ThreemaSafeAdvancedDialog.WizardDialogCallback {

    private static final Logger logger = getThreemaLogger("WizardSafeRestoreActivity");
    {
        logScreenVisibility(this, logger);
    }

    private static final String DIALOG_TAG_PASSWORD = "tpw";
    private static final String DIALOG_TAG_PROGRESS = "tpr";
    private static final String DIALOG_TAG_FORGOT_ID = "li";
    private static final String DIALOG_TAG_ADVANCED = "adv";
    private static final String DIALOG_TAG_PASSWORD_PRESET_CONFIRM = "safe_pw_preset";
    private static final String DIALOG_TAG_APPLICATION_SETUP_RETRY = "app-setup-retry";
    private static final String ERROR_WITHOUT_DETAILS = "";

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);
    @NonNull
    private final AppRestarter appRestarter = KoinJavaComponent.get(AppRestarter.class);
    @NonNull
    private final Lazy<ServerConnectionManager> serverConnectionManagerLazy = KoinJavaComponent.inject(ServerConnectionManager.class);

    private final BackgroundExecutor executor = new BackgroundExecutor();

    EditText identityEditText;
    ThreemaSafeMDMConfig safeMDMConfig;
    ThreemaSafeServerInfo serverInfo = new ThreemaSafeServerInfo();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isFinishing()) {
            return;
        }
        if (!isAppReady()) {
            finish();
            return;
        }

        setContentView(R.layout.activity_wizard_restore_safe);

        ViewExtensionsKt.applyDeviceInsetsAsPadding(
            findViewById(R.id.content),
            InsetSides.all(),
            SpacingValues.symmetric(R.dimen.wizard_contents_padding, R.dimen.wizard_contents_padding_horizontal)
        );

        this.safeMDMConfig = ThreemaSafeMDMConfig.getInstance();

        this.identityEditText = findViewById(R.id.safe_edit_id);

        if (ConfigUtils.isWorkRestricted()) {
            if (safeMDMConfig.isRestoreForced()) {
                this.identityEditText.setText(safeMDMConfig.getIdentity());
                this.identityEditText.setEnabled(false);

                findViewById(R.id.safe_restore_subtitle).setVisibility(View.INVISIBLE);
                findViewById(R.id.forgot_id).setVisibility(View.GONE);

                if (safeMDMConfig.isSkipRestorePasswordEntryDialog()) {
                    restoreSafeBackup(safeMDMConfig.getPassword());
                }
            }
        }

        this.identityEditText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        this.identityEditText.setFilters(new InputFilter[]{new InputFilter.AllCaps(), new InputFilter.LengthFilter(ProtocolDefines.IDENTITY_LEN)});

        final @NonNull TextView forgotId = findViewById(R.id.forgot_id);
        forgotId.setPaintFlags(forgotId.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        forgotId.setOnClickListener(v ->
            WizardSafeSearchPhoneDialog.newInstance().show(getSupportFragmentManager(), DIALOG_TAG_FORGOT_ID)
        );

        final @NonNull TextButtonPrimaryXml advancedOptionsButtonCompose = findViewById(R.id.advanced_options_compose);
        if (ConfigUtils.isWorkRestricted() && safeMDMConfig.isRestoreExpertSettingsDisabled()) {
            advancedOptionsButtonCompose.setVisibility(View.GONE);
        } else {
            advancedOptionsButtonCompose.setOnClickListener(v -> {
                ThreemaSafeAdvancedDialog dialog = ThreemaSafeAdvancedDialog.newInstance(serverInfo, false);
                dialog.show(getSupportFragmentManager(), DIALOG_TAG_ADVANCED);
            });
        }

        findViewById(R.id.cancel_compose).setOnClickListener(v -> finish());

        findViewById(R.id.safe_restore_button_compose).setOnClickListener(v -> {
            if (
                identityEditText != null &&
                    identityEditText.getText() != null &&
                    identityEditText.getText().toString().length() == ProtocolDefines.IDENTITY_LEN
            ) {
                showPasswordPrompt();
            } else {
                SimpleStringAlertDialog.newInstance(R.string.safe_restore, R.string.invalid_threema_id).show(getSupportFragmentManager(), "");
            }
        });
    }

    private void showPasswordPrompt() {
        PasswordEntryDialog dialogFragment = PasswordEntryDialog.newInstance(
            R.string.safe_enter_password,
            R.string.restore_data_password_msg,
            R.string.password_hint,
            R.string.ok,
            R.string.cancel,
            ThreemaSafeServiceImpl.MIN_PW_LENGTH,
            ThreemaSafeServiceImpl.MAX_PW_LENGTH,
            0,
            0,
            0,
            PasswordEntryDialog.ForgotHintType.SAFE,
            null
        );
        dialogFragment.show(getSupportFragmentManager(), DIALOG_TAG_PASSWORD);
    }

    @SuppressLint("StaticFieldLeak")
    private void restoreSafeBackup(@Nullable String password) {
        final String identity;

        if (safeMDMConfig.isRestoreForced()) {
            serverInfo = safeMDMConfig.getServerInfo();
            identity = safeMDMConfig.getIdentity();
        } else {
            if (safeMDMConfig.isRestoreExpertSettingsDisabled()) {
                serverInfo = safeMDMConfig.getServerInfo();
            }
            if (identityEditText.getText() != null) {
                identity = identityEditText.getText().toString();
            } else {
                identity = null;
            }
        }

        if (isNullOrEmpty(identity)) {
            Toast.makeText(this, R.string.invalid_threema_id, Toast.LENGTH_LONG).show();
            return;
        }

        if (isNullOrEmpty(password)) {
            LongToast.makeText(this, R.string.wrong_backupid_or_password_or_no_internet_connection, Toast.LENGTH_LONG).show();
            return;
        }

        dependencies.getPreferenceService().setLatestVersion();

        new LifecycleAwareAsyncTask<Void, String>() {
            @Override
            protected void onPreExecute() {
                GenericProgressDialog.newInstance(R.string.restore, R.string.please_wait).show(getSupportFragmentManager(), DIALOG_TAG_PROGRESS);
                try {
                    serverConnectionManagerLazy.getValue().stopConnection();
                } catch (InterruptedException e) {
                    DialogUtil.dismissDialog(getSupportFragmentManager(), DIALOG_TAG_PROGRESS);
                    // TODO(ANDR-4447): The error message should be localized
                    showFailureMessage("Backup cancelled");
                    cancel();
                }
            }

            @Override
            protected String doInBackground(Void params) {
                dependencies.getPreferenceService().setThreemaSafeEnabled(false);
                try {
                    var threemaSafeService = dependencies.getThreemaSafeService();
                    threemaSafeService.restoreBackup(identity, password, serverInfo);
                    threemaSafeService.testServer(serverInfo);  // intentional: test server to update configuration only after restoring backup, so that master key (and thus shard hash) is set
                    threemaSafeService.setEnabled(true);
                    return null;
                } catch (ThreemaException | IOException e) {
                    logger.error("Failed to restore backup", e);
                    if (e instanceof HttpResponseException && ((HttpResponseException) e).getCode() == Http.StatusCode.NOT_FOUND) {
                        return getString(R.string.safe_no_backup_found);
                    }
                    if (e instanceof ThreemaException) {
                        // TODO(ANDR-4447): The error message should be localized
                        return e.getMessage();
                    }
                    return ERROR_WITHOUT_DETAILS;
                }
            }

            @Override
            protected void onPostExecute(String failureMessage) {
                DialogUtil.dismissDialog(getSupportFragmentManager(), DIALOG_TAG_PROGRESS);

                if (failureMessage == null) {
                    runApplicationSetupStepsAndFinish();
                } else {
                    showFailureMessage(failureMessage);
                }
            }

            private void showFailureMessage(@NonNull String failureMessage) {
                var message = getString(R.string.safe_restore_failed);
                if (!failureMessage.equals(ERROR_WITHOUT_DETAILS)) {
                    message += ". " + failureMessage;
                }
                LongToast.makeText(
                    WizardSafeRestoreActivity.this,
                    message,
                    Toast.LENGTH_LONG
                ).show();
                if (safeMDMConfig.isRestoreForced()) {
                    finish();
                }
            }
        }.execute(this, null);
    }

    private void runApplicationSetupStepsAndFinish() {
        executor.execute(new BackgroundTask<Boolean>() {
            @Override
            public void runBefore() {
                // Nothing to do
            }

            @Override
            public Boolean runInBackground() {
                return dependencies.getApplicationSetupSteps().runSynchronously();
            }

            @Override
            public void runAfter(Boolean result) {
                if (Boolean.TRUE.equals(result)) {
                    onSuccessfulRestore();
                } else {
                    WizardDialog.newInstance(R.string.application_setup_steps_failed, R.string.retry)
                        .show(getSupportFragmentManager(), DIALOG_TAG_APPLICATION_SETUP_RETRY);
                }
            }
        });
    }

    private void removeIdentity() {
        try {
            dependencies.getUserService().removeIdentity();
        } catch (Exception e) {
            logger.error("Unable to remove identity", e);
        }
        finishAndRemoveTask();
    }

    private void onSuccessfulRestore() {
        if (safeMDMConfig.isBackupPasswordPreset()) {
            WizardDialog wizardDialog = WizardDialog.newInstance(
                R.string.safe_managed_password_confirm,
                R.string.accept,
                R.string.real_not_now
            );
            wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_PASSWORD_PRESET_CONFIRM);
        } else {
            scheduleAppRestart();
        }
    }

    private void scheduleAppRestart() {
        SimpleStringAlertDialog.newInstance(
            R.string.restore_success_body,
            R.string.android_backup_restart_threema,
            true
        ).show(getSupportFragmentManager(), "d");
        try {
            serverConnectionManagerLazy.getValue().startConnection();
        } catch (Exception e) {
            logger.error("Unexpectedly failed to start connection", e);
        }
        appRestarter.scheduleAppRestart(3000);
    }

    @Override
    public void onYes(@Nullable String tag, @NonNull String text, boolean isChecked, Object data) {
        // safe backup restore
        if (!text.isEmpty()) {
            restoreSafeBackup(text);
        }
    }

    @Override
    public void onYes(String tag, String id) {
        // return from id search
        if (id != null && id.length() == ProtocolDefines.IDENTITY_LEN) {
            this.identityEditText.setText("");
            this.identityEditText.append(id);
        }
    }

    @Override
    public void onYes(String tag, @NonNull ThreemaSafeServerInfo serverInfo) {
        this.serverInfo = serverInfo;
    }

    @Override
    public void onYes(String tag, Object data) {
        if (DIALOG_TAG_PASSWORD_PRESET_CONFIRM.equals(tag)) {
            scheduleAppRestart();
        } else if (DIALOG_TAG_APPLICATION_SETUP_RETRY.equals(tag)) {
            runApplicationSetupStepsAndFinish();
        }
    }

    @Override
    public void onNo(@Nullable String tag) {
        if (DIALOG_TAG_PASSWORD_PRESET_CONFIRM.equals(tag)) {
            removeIdentity();
        } else if (safeMDMConfig.isRestoreDisabled()) {
            finish();
        }
    }

    @NonNull
    public static Intent createIntent(@NonNull Context context) {
        return new Intent(context, WizardSafeRestoreActivity.class);
    }
}

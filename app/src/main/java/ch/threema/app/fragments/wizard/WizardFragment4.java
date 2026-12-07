package ch.threema.app.fragments.wizard;

import static ch.threema.app.AppConstants.EMAIL_LINKED_PLACEHOLDER;
import static ch.threema.app.AppConstants.PHONE_LINKED_PLACEHOLDER;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.slf4j.Logger;

import androidx.annotation.NonNull;

import androidx.annotation.Nullable;
import ch.threema.app.BuildFlavor;

import ch.threema.app.R;
import ch.threema.app.ui.interop.ButtonPrimaryXml;
import ch.threema.app.dialogs.WizardDialog;
import ch.threema.app.threemasafe.ThreemaSafeServerInfo;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

public class WizardFragment4 extends WizardFragment implements View.OnClickListener {
    private static final Logger logger = getThreemaLogger("WizardFragment4");
    private TextView nicknameText, phoneText, emailText, syncContactsText, phoneWarnText, emailWarnText, safeText;
    private ImageView phoneWarn, emailWarn;
    private ProgressBar phoneProgress, emailProgress, syncContactsProgress, safeProgress;
    private ButtonPrimaryXml finishButtonCompose;
    private SettingsInterface callback;
    public static final int PAGE_ID = 4;

    private static final String BUNDLE_FINISH_BUTTON_ENABLED = "finishButtonEnabled";
    private boolean isFinishButtonEnabled = true;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        logScreenVisibility(this, logger);

        if (savedInstanceState != null) {
            isFinishButtonEnabled = savedInstanceState.getBoolean(BUNDLE_FINISH_BUTTON_ENABLED, true);
        }
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.fragment_wizard4, container, false);

        nicknameText = rootView.findViewById(R.id.wizard_nickname_preset);
        phoneText = rootView.findViewById(R.id.wizard_phone_preset);
        emailText = rootView.findViewById(R.id.wizard_email_preset);
        syncContactsText = rootView.findViewById(R.id.sync_contacts_preset);
        syncContactsProgress = rootView.findViewById(R.id.wizard_contact_sync_progress);
        phoneProgress = rootView.findViewById(R.id.wizard_phone_progress);
        emailProgress = rootView.findViewById(R.id.wizard_email_progress);
        phoneWarn = rootView.findViewById(R.id.wizard_phone_warn);
        emailWarn = rootView.findViewById(R.id.wizard_email_warn);
        phoneWarnText = rootView.findViewById(R.id.wizard_phone_error_text);
        emailWarnText = rootView.findViewById(R.id.wizard_email_error_text);
        safeText = rootView.findViewById(R.id.threema_safe_preset);
        safeProgress = rootView.findViewById(R.id.threema_safe_progress);

        finishButtonCompose = rootView.findViewById(R.id.wizard_finish_compose);
        finishButtonCompose.setOnClickListener(v -> onClickFinish());

        emailText.setOnClickListener(this);
        phoneText.setOnClickListener(this);
        emailWarnText.setOnClickListener(this);
        phoneWarnText.setOnClickListener(this);

        if (!BuildFlavor.IS_WORK) {
            rootView.findViewById(R.id.wizard_email_layout).setVisibility(View.GONE);
            rootView.findViewById(R.id.wizard_email_error_layout).setVisibility(View.GONE);
        }

        return rootView;
    }

    @Override
    protected int getAdditionalInfoText() {
        return 0;
    }

    @Override
    public void onAttach(@NonNull Activity activity) {
        super.onAttach(activity);
        callback = (SettingsInterface) activity;
    }

    void initValues() {
        if (!isResumed()) {
            return;
        }
        final @Nullable String email = isNullOrEmpty(callback.getEmail())
            ? callback.getPresetEmail()
            : callback.getEmail();
        final @Nullable String phone = isNullOrEmpty(callback.getPhone())
            ? callback.getPresetPhone()
            : callback.getPhone();

        nicknameText.setText(callback.getNickname());
        emailText.setText(
            isNullOrEmpty(email)
                ? getString(R.string.not_linked)
                : (EMAIL_LINKED_PLACEHOLDER.equals(email) ? getString(R.string.unchanged) : email)
        );
        phoneText.setText(
            isNullOrEmpty(phone)
                ? getString(R.string.not_linked)
                : (PHONE_LINKED_PLACEHOLDER.equals(phone) ? getString(R.string.unchanged) : phone)
        );
        syncContactsText.setText(
            callback.getSyncContacts()
                ? R.string.on
                : R.string.off
        );
        setThreemaSafeInProgress(false, null);
        setFinishButtonEnabled(isFinishButtonEnabled);
    }

    @Override
    @SuppressLint("NewApi")
    public void onResume() {
        super.onResume();

        initValues();

        if (callback.isSkipWizard()) {
            onClickFinish();
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(BUNDLE_FINISH_BUTTON_ENABLED, isFinishButtonEnabled);
    }

    public void setFinishButtonEnabled(final boolean isEnabled) {
        this.isFinishButtonEnabled = isEnabled;
        if (finishButtonCompose != null) {
            finishButtonCompose.setButtonEnabled(isEnabled);
        }
    }

    private void onClickFinish() {
        phoneText.setClickable(false);
        emailText.setClickable(false);
        setFinishButtonEnabled(false);
        callback.onWizardFinished();
        phoneText.setClickable(true);
        emailText.setClickable(true);
    }

    @Override
    public void onClick(@NonNull View v) {
        int id = v.getId();
        if (id == R.id.wizard_phone_error_text) {
            WizardDialog.newInstance(phoneWarnText.getText().toString(), R.string.ok).show(getFragmentManager(), "ph");
        } else if (id == R.id.wizard_email_error_text) {
            WizardDialog.newInstance(emailWarnText.getText().toString(), R.string.ok).show(getFragmentManager(), "em");
        } else if (id == R.id.wizard_email_preset || id == R.id.wizard_phone_preset) {
            setPage(2);
        }
    }

    public void setMobileLinkingInProgress(boolean inProgress) {
        phoneWarn.setVisibility(View.GONE);
        phoneProgress.setVisibility(inProgress ? View.VISIBLE : View.GONE);
        phoneWarnText.setVisibility(View.GONE);
        phoneText.setVisibility(inProgress ? View.GONE : View.VISIBLE);
    }

    public void setEmailLinkingInProgress(boolean inProgress) {
        emailWarn.setVisibility(View.GONE);
        emailProgress.setVisibility(inProgress ? View.VISIBLE : View.GONE);
        emailWarnText.setVisibility(View.GONE);
        emailText.setVisibility(inProgress ? View.GONE : View.VISIBLE);
    }

    public void setMobileLinkingAlert(String message) {
        phoneWarn.setVisibility(View.VISIBLE);
        phoneWarnText.setText(message);
        phoneWarnText.setVisibility(View.VISIBLE);
        phoneProgress.setVisibility(View.GONE);
        phoneText.setVisibility(View.VISIBLE);
    }

    public void setEmailLinkingAlert(String message) {
        emailWarn.setVisibility(View.VISIBLE);
        emailWarnText.setText(message);
        emailWarnText.setVisibility(View.VISIBLE);
        emailProgress.setVisibility(View.GONE);
        emailText.setVisibility(View.VISIBLE);
    }

    public void setContactSyncInProgress(boolean inProgress, String text) {
        syncContactsProgress.setVisibility(inProgress ? View.VISIBLE : View.GONE);
        if (isNullOrEmpty(text)) {
            syncContactsText.setText(callback.getSyncContacts() ? R.string.on : R.string.off);
        } else {
            syncContactsText.setText(text);
        }
    }

    public void setThreemaSafeInProgress(boolean inProgress, String text) {
        safeProgress.setVisibility(inProgress ? View.VISIBLE : View.GONE);
        if (isNullOrEmpty(text)) {
            if (isNullOrEmpty(callback.getSafePassword())) {
                safeText.setText(R.string.off);
            } else {
                if (callback.getSafeServerInfo().isDefaultServer()) {
                    safeText.setText(getString(R.string.on));
                } else {
                    safeText.setText(String.format("%s - %s", getString(R.string.on), callback.getSafeServerInfo().getHostName()));
                }
            }
        } else {
            safeText.setText(text);
        }
    }

    public interface SettingsInterface {

        @Nullable
        String getNickname();

        @Nullable
        String getPhone();

        @Nullable
        String getPrefix();

        @Nullable
        String getNumber();

        @NonNull
        String getEmail();

        @Nullable
        String getPresetPhone();

        @Nullable
        String getPresetEmail();

        boolean getSafeForcePasswordEntry();

        boolean getSafeSkipBackupPasswordEntry();

        boolean isSafeEnabled();

        boolean isSafeForced();

        @Nullable
        String getSafePassword();

        @NonNull
        ThreemaSafeServerInfo getSafeServerInfo();

        boolean getSyncContacts();

        boolean isReadOnlyProfile();

        boolean isSkipWizard();

        void onWizardFinished();
    }
}

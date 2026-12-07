package ch.threema.app.activities.wizard;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.View;
import android.widget.Toast;

import com.google.android.material.button.MaterialButton;
import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.Px;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentStatePagerAdapter;
import androidx.lifecycle.LifecycleOwner;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;
import ch.threema.android.LifecycleAwareAsyncTask;
import ch.threema.android.permissions.ContactPermissionsContract;
import ch.threema.app.BuildFlavor;
import ch.threema.app.R;
import ch.threema.app.activities.ThreemaActivity;
import ch.threema.app.androidcontactsync.ContactSyncService;
import ch.threema.app.androidcontactsync.types.ContactSyncResult;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.dialogs.WizardDialog;
import ch.threema.app.fragments.wizard.WizardFragment0;
import ch.threema.app.fragments.wizard.WizardFragment1;
import ch.threema.app.fragments.wizard.WizardFragment2;
import ch.threema.app.fragments.wizard.WizardFragment3;
import ch.threema.app.fragments.wizard.WizardFragment4;
import ch.threema.app.services.UserService;
import ch.threema.app.threemasafe.ThreemaSafeMDMConfig;
import ch.threema.app.threemasafe.ThreemaSafeServerInfo;
import ch.threema.app.threemasafe.usecases.CheckBadPasswordUseCase;
import ch.threema.app.ui.InsetSides;
import ch.threema.app.ui.ParallaxViewPager;
import ch.threema.app.ui.SpacingValues;
import ch.threema.app.ui.StepPagerStrip;
import ch.threema.app.ui.ViewExtensionsKt;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.RuntimeUtil;
import ch.threema.app.utils.executor.BackgroundExecutor;
import ch.threema.app.utils.executor.BackgroundTask;

import static ch.threema.android.PermissionExtensionsKt.checkGrantedPermission;
import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.domain.protocol.api.LinkEmailException;
import ch.threema.domain.protocol.api.LinkMobileNoException;
import ch.threema.domain.taskmanager.TriggerSource;
import kotlin.Unit;

import static ch.threema.app.AppConstants.PHONE_LINKED_PLACEHOLDER;
import static ch.threema.app.startup.AppStartupUtilKt.isAppReady;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static ch.threema.app.threemasafe.usecases.CheckBadPasswordUseCase.Result.BAD_PASSWORD;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

public class WizardBaseActivity extends ThreemaActivity implements
    LifecycleOwner,
    ViewPager.OnPageChangeListener,
    View.OnClickListener,
    WizardFragment1.OnSettingsChangedListener,
    WizardFragment2.OnSettingsChangedListener,
    WizardFragment3.OnSettingsChangedListener,
    WizardFragment4.SettingsInterface,
    WizardDialog.WizardDialogCallback {

    private static final Logger logger = getThreemaLogger("WizardBaseActivity");
    {
        logScreenVisibility(this, logger);
    }

    public static final String EXTRA_NEW_IDENTITY_CREATED = "newIdentity";
    private static final String DIALOG_TAG_USE_ID_AS_NICKNAME = "nd";
    private static final String DIALOG_TAG_INVALID_ENTRY = "ie";
    private static final String DIALOG_TAG_USE_ANONYMOUSLY = "ano";
    private static final String DIALOG_TAG_THREEMA_SAFE = "sd";
    private static final String DIALOG_TAG_PASSWORD_BAD = "pwb";
    private static final String DIALOG_TAG_PASSWORD_BAD_WORK = "pwbw";
    private static final String DIALOG_TAG_SYNC_CONTACTS_ENABLE = "scen";
    private static final String DIALOG_TAG_SYNC_CONTACTS_MDM_ENABLE_RATIONALE = "scmer";
    private static final String DIALOG_TAG_APPLICATION_SETUP_RETRY = "app-setup-retry";

    private static final int NUM_PAGES = 5;
    private static final long FINISH_DELAY = 3 * 1000;
    private static final long DIALOG_DELAY = 200;

    public static final boolean DEFAULT_SYNC_CONTACTS = false;
    private static final String DIALOG_TAG_PASSWORD_PRESET_CONFIRM = "pwPreset";

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);
    @NonNull
    private final ContactSyncService contactSyncService = KoinJavaComponent.get(ContactSyncService.class);
    @NonNull
    private final CheckBadPasswordUseCase badPasswordUseCase = KoinJavaComponent.get(CheckBadPasswordUseCase.class);

    private static int lastPage = 0;
    private ParallaxViewPager viewPager;
    private MaterialButton prevButton, nextButton;
    private StepPagerStrip stepPagerStrip;
    private String nickname, email, number, prefix, presetMobile, presetEmail, safePassword;
    private ThreemaSafeServerInfo safeServerInfo = new ThreemaSafeServerInfo();
    private boolean isSyncContacts = DEFAULT_SYNC_CONTACTS, userCannotChangeContactSync = false, skipWizard = false, readOnlyProfile = false;
    private ThreemaSafeMDMConfig safeConfig;
    private boolean errorRaised = false, isNewIdentity = false;
    private final BackgroundExecutor backgroundExecutor = new BackgroundExecutor();

    private final Handler finishHandler = new Handler();
    private final Handler dialogHandler = new Handler();

    private final Runnable finishTask = () ->
        RuntimeUtil.runOnUiThread(
            () -> {
                final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                if (wizardFragment4 != null) {
                    wizardFragment4.setContactSyncInProgress(false, null);
                }
                prepareThreemaSafe();
            }
        );

    private final ActivityResultLauncher<Unit> contactPermissionLauncher = registerForActivityResult(new ContactPermissionsContract(), isGranted -> {
        if (isGranted) {
            isSyncContacts = true;
            dependencies.getSynchronizedSettingsService().getContactSyncPolicySetting().setFromLocal(this.isSyncContacts);
            linkPhone();
        } else if (userCannotChangeContactSync) {
            ConfigUtils.showPermissionRationale(this, (View) viewPager.getParent(), R.string.permission_contacts_sync_required);
            resetUi();
        } else {
            isSyncContacts = false;
            linkPhone();
        }
    });

    private Runnable showDialogDelayedTask(final int current, final int previous) {
        return () -> RuntimeUtil.runOnUiThread(() -> {
            if (current == WizardFragment2.PAGE_ID && previous == WizardFragment1.PAGE_ID && isNullOrEmpty(getSafePassword())) {
                if (safeConfig.isBackupForced()) {
                    setPage(WizardFragment1.PAGE_ID);
                } else if (!isReadOnlyProfile()) {
                    WizardDialog wizardDialog = WizardDialog.newInstance(R.string.safe_disable_confirm, R.string.yes, R.string.no);
                    wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_THREEMA_SAFE);
                }
            }

            if (current == WizardFragment4.PAGE_ID && previous == WizardFragment3.PAGE_ID) {
                if (!isReadOnlyProfile()) {
                    if ((!isNullOrEmpty(number) && isNullOrEmpty(presetMobile) && !dependencies.getLocaleService().validatePhoneNumber(getPhone())) ||
                        ((!isNullOrEmpty(email) && isNullOrEmpty(presetEmail) && !Patterns.EMAIL_ADDRESS.matcher(email).matches()))) {
                        WizardDialog wizardDialog = WizardDialog.newInstance(BuildFlavor.IS_WORK ?
                                R.string.new_wizard_phone_email_invalid :
                                R.string.new_wizard_phone_invalid,
                            R.string.ok);
                        wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_INVALID_ENTRY);
                    }
                }
            }

            if (current == WizardFragment4.PAGE_ID && previous == WizardFragment3.PAGE_ID) {
                if (!isReadOnlyProfile()) {
                    boolean needConfirm;
                    if (BuildFlavor.IS_WORK) {
                        needConfirm = isNullOrEmpty(number) && isNullOrEmpty(email) && isNullOrEmpty(getPresetEmail()) && isNullOrEmpty(getPresetPhone());
                    } else {
                        if (BuildFlavor.IS_ON_PREM) {
                            needConfirm = false;
                        } else {
                            needConfirm = isNullOrEmpty(number) && isNullOrEmpty(getPresetPhone());
                        }
                    }
                    if (needConfirm) {
                        WizardDialog wizardDialog = WizardDialog.newInstance(
                            BuildFlavor.IS_WORK ?
                                R.string.new_wizard_anonymous_confirm :
                                R.string.new_wizard_anonymous_confirm_phone_only,
                            R.string.yes,
                            R.string.no
                        );
                        wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_USE_ANONYMOUSLY);
                    }
                }
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isFinishing()) {
            return;
        }

        if (!isAppReady()) {
            finish();
            return;
        }

        setContentView(R.layout.activity_wizard);

        nextButton = findViewById(R.id.next_page_button);
        nextButton.setOnClickListener(v -> nextPage());

        prevButton = findViewById(R.id.prev_page_button);
        prevButton.setVisibility(View.GONE);
        prevButton.setOnClickListener(v -> prevPage());

        stepPagerStrip = findViewById(R.id.strip);
        stepPagerStrip.setPageCount(NUM_PAGES);
        stepPagerStrip.setCurrentPage(WizardFragment0.PAGE_ID);

        viewPager = findViewById(R.id.pager);
        viewPager.addLayer(findViewById(R.id.layer1));

        handleDeviceInsets();

        Intent intent = getIntent();
        if (intent != null) {
            isNewIdentity = intent.getBooleanExtra(EXTRA_NEW_IDENTITY_CREATED, false);
        }

        setupConfig();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (prevButton != null && prevButton.getVisibility() == View.VISIBLE) {
                    prevPage();
                }
            }
        });

        dependencies.getNotificationService().cancelRestoreCompletionNotification();
    }

    private void handleDeviceInsets() {
        ViewExtensionsKt.applyDeviceInsetsAsPadding(
            viewPager,
            InsetSides.ltr(),
            SpacingValues.vertical(R.dimen.wizard_contents_padding)
        );

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.navigation_footer), (view, windowInsets) -> {

            final @NonNull Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());

            final @Px int paddingLeft = insets.left;
            final @Px int paddingRight = insets.right;
            final @Px int paddingBottom;

            if (windowInsets.isVisible(WindowInsetsCompat.Type.ime())) {
                final @NonNull Insets imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
                paddingBottom = Math.max(imeInsets.bottom, insets.bottom);
            } else {
                paddingBottom = insets.bottom;
            }

            view.setPadding(paddingLeft, 0, paddingRight, paddingBottom);

            return windowInsets;
        });
    }

    private void setupConfig() {
        safeConfig = ThreemaSafeMDMConfig.getInstance();

        viewPager.setAdapter(new ScreenSlidePagerAdapter(getSupportFragmentManager()));
        viewPager.addOnPageChangeListener(this);

        if (ConfigUtils.isWorkRestricted()) {
            if (isSafeEnabled()) {
                if (isSafeForced()) {
                    safePassword = safeConfig.getPassword();
                }
                safeServerInfo = safeConfig.getServerInfo();
            }

            String stringPreset;
            Boolean booleanPreset;

            stringPreset = dependencies.getAppRestrictions().getLinkedEmail();
            if (stringPreset != null) {
                email = stringPreset;
            }
            stringPreset = dependencies.getAppRestrictions().getLinkedPhone();
            if (stringPreset != null) {
                splitMobile(stringPreset);
            }
            stringPreset = dependencies.getAppRestrictions().getNickname();
            if (stringPreset != null) {
                nickname = stringPreset;
            } else {
                nickname = dependencies.getUserService().getIdentity();
            }
            booleanPreset = dependencies.getAppRestrictions().isContactSyncEnabledOrNull();
            if (booleanPreset != null) {
                isSyncContacts = booleanPreset;
                userCannotChangeContactSync = true;
            }
            booleanPreset = dependencies.getAppRestrictions().isReadOnlyProfileOrNull();
            if (booleanPreset != null) {
                readOnlyProfile = booleanPreset;
            }
            if (dependencies.getAppRestrictions().isSkipWizard()) {
                skipWizard();
            }
        } else {
            // ignore backup presets in restricted mode
            if (!isNullOrEmpty(presetMobile)) {
                splitMobile(presetMobile);
            }
            if (!isNullOrEmpty(presetEmail)) {
                email = presetEmail;
            }

        }

        if (!contactSyncService.canEnableSync()) {
            userCannotChangeContactSync = true;
            isSyncContacts = false;
        }

        presetMobile = dependencies.getUserService().getLinkedMobile();
        presetEmail = dependencies.getUserService().getLinkedEmail();

        if (ConfigUtils.isWorkRestricted()) {
            // confirm the use of a managed password
            if (!safeConfig.isBackupDisabled() && safeConfig.isBackupPasswordPreset()) {
                WizardDialog wizardDialog = WizardDialog.newInstance(
                    R.string.safe_managed_password_confirm,
                    R.string.accept,
                    R.string.real_not_now
                );
                wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_PASSWORD_PRESET_CONFIRM);
            }
        }
    }

    private void splitMobile(String phoneNumber) {
        if (PHONE_LINKED_PLACEHOLDER.equals(phoneNumber)) {
            prefix = "";
            number = PHONE_LINKED_PLACEHOLDER;
        } else {
            try {
                PhoneNumberUtil phoneNumberUtil = PhoneNumberUtil.getInstance();
                Phonenumber.PhoneNumber numberProto = phoneNumberUtil.parse(phoneNumber, "");
                prefix = "+" + numberProto.getCountryCode();
                number = String.valueOf(numberProto.getNationalNumber());
            } catch (NumberParseException e) {
                logger.error("Exception", e);
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (viewPager != null) {
            viewPager.removeOnPageChangeListener(this);
        }
        super.onDestroy();
    }

    /**
     * This method will be invoked when the current page is scrolled, either as part
     * of a programmatically initiated smooth scroll or a user initiated touch scroll.
     *
     * @param position             Position index of the first page currently being displayed.
     *                             Page position+1 will be visible if positionOffset is nonzero.
     * @param positionOffset       Value from [0, 1) indicating the offset from the page at position.
     * @param positionOffsetPixels Value in pixels indicating the offset from position.
     */
    @Override
    public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {

    }

    /**
     * This method will be invoked when a new page becomes selected. Animation is not
     * necessarily complete.
     *
     * @param position Position index of the new selected page.
     */
    @SuppressLint("StaticFieldLeak")
    @Override
    public void onPageSelected(int position) {
        prevButton.setVisibility(position == WizardFragment0.PAGE_ID ? View.GONE : View.VISIBLE);
        nextButton.setVisibility(position == NUM_PAGES - 1 ? View.GONE : View.VISIBLE);

        stepPagerStrip.setCurrentPage(position);

        if (position == WizardFragment1.PAGE_ID && safeConfig.isSkipBackupPasswordEntry()) {
            if (lastPage == WizardFragment0.PAGE_ID) {
                nextPage();
            } else {
                prevPage();
            }
            return;
        }

        if (position == WizardFragment2.PAGE_ID && lastPage == WizardFragment1.PAGE_ID) {
            if (!TextUtils.isEmpty(safePassword)) {
                new LifecycleAwareAsyncTask<Void, Boolean>() {
                    @Override
                    protected Boolean doInBackground(Void params) {
                        return badPasswordUseCase.call(safePassword) == BAD_PASSWORD;
                    }

                    @Override
                    protected void onPostExecute(Boolean isBad) {
                        if (isBad) {
                            if (dependencies.getAppRestrictions().getSafePasswordPattern() != null) {
                                WizardDialog wizardDialog = WizardDialog.newInstance(dependencies.getAppRestrictions().getSafePasswordMessage(), R.string.try_again);
                                wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_PASSWORD_BAD_WORK);
                            } else {
                                WizardDialog wizardDialog = WizardDialog.newInstance(
                                    R.string.password_bad_explain,
                                    R.string.continue_anyway,
                                    R.string.try_again
                                );
                                wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_PASSWORD_BAD);
                            }
                        }
                    }
                }.execute(this, null);
            }
        }

        if (position > lastPage && position >= WizardFragment2.PAGE_ID && position <= WizardFragment4.PAGE_ID) {
            // we delay dialogs for a few milliseconds to prevent stuttering of the page change animation
            dialogHandler.removeCallbacks(showDialogDelayedTask(position, lastPage));
            dialogHandler.postDelayed(showDialogDelayedTask(position, lastPage), DIALOG_DELAY);
        }

        lastPage = position;
    }

    /**
     * Called when the scroll state changes. Useful for discovering when the user
     * begins dragging, when the pager is automatically settling to the current page,
     * or when it is fully stopped/idle.
     *
     * @param state The new scroll state.
     * @see ViewPager#SCROLL_STATE_IDLE
     * @see ViewPager#SCROLL_STATE_DRAGGING
     * @see ViewPager#SCROLL_STATE_SETTLING
     */
    @Override
    public void onPageScrollStateChanged(int state) {
    }

    /**
     * Called when a view has been clicked.
     *
     * @param v The view that was clicked.
     */
    @Override
    public void onClick(@NonNull View v) {
        if (v.equals(nextButton)) {
            nextPage();
        } else if (v.equals(prevButton)) {
            prevPage();
        }
    }

    @Override
    public void onWizardFinished() {
        errorRaised = false;

        viewPager.lock(true);
        prevButton.setVisibility(View.GONE);

        dependencies.getUserService().setPublicNickname(this.nickname, TriggerSource.LOCAL);

        askUserForContactSync();
    }

    private void askUserForContactSync() {
        /* trigger a connection now - as application lifecycle was set to resumed state when there was no identity yet */
        dependencies.getLifetimeService().startConnectionIfNeeded();

        if (this.userCannotChangeContactSync) {
            if (this.isSyncContacts) {
                if (checkGrantedPermission(this, Manifest.permission.READ_CONTACTS)) {
                    // Permission already granted, therefore continue by linking the phone
                    linkPhone();
                } else {
                    // If permission is not yet granted, show a dialog to inform that contact sync
                    // has been force enabled by the administrator
                    WizardDialog wizardDialog = WizardDialog.newInstance(R.string.contact_sync_mdm_rationale, R.string.ok);
                    wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_SYNC_CONTACTS_MDM_ENABLE_RATIONALE);
                }
            } else {
                linkPhone();
            }
        } else {
            if (this.skipWizard) {
                isSyncContacts = false;
                dependencies.getSynchronizedSettingsService().getContactSyncPolicySetting().setFromLocal(false);
                linkPhone();
            } else {
                WizardDialog wizardDialog = WizardDialog.newInstance(
                    R.string.new_wizard_info_sync_contacts_dialog,
                    R.string.yes,
                    R.string.no
                );
                wizardDialog.show(getSupportFragmentManager(), DIALOG_TAG_SYNC_CONTACTS_ENABLE);
            }
        }
    }

    @Override
    public void onNicknameSet(String nickname) {
        this.nickname = nickname;
    }

    @Override
    public void onPhoneSet(String phoneNumber) {
        this.number = phoneNumber;
    }

    @Override
    public void onPrefixSet(String prefix) {
        this.prefix = prefix;
    }

    @Override
    public void onEmailSet(String email) {
        this.email = email;
    }

    @Override
    public void onSafePasswordSet(final String password) {
        safePassword = password;
    }

    @Override
    public void onSafeServerInfoSet(@NonNull ThreemaSafeServerInfo safeServerInfo) {
        this.safeServerInfo = safeServerInfo;
    }

    @Nullable
    @Override
    public String getNickname() {
        return this.nickname;
    }

    @Nullable
    @Override
    public String getPhone() {
        if (PHONE_LINKED_PLACEHOLDER.equals(this.number)) {
            return this.number;
        }

        String phone = this.prefix + this.number;

        if (dependencies.getLocaleService().validatePhoneNumber(phone)) {
            return dependencies.getLocaleService().getNormalizedPhoneNumber(phone);
        }
        return "";
    }

    @Nullable
    @Override
    public String getNumber() {
        return this.number;
    }

    @Nullable
    @Override
    public String getPrefix() {
        return this.prefix;
    }

    @NonNull
    @Override
    public String getEmail() {
        return (this.email != null && this.email.length() > 4) ? this.email : "";
    }

    @Nullable
    @Override
    public String getPresetPhone() {
        return this.presetMobile;
    }

    @Nullable
    @Override
    public String getPresetEmail() {
        return this.presetEmail;
    }

    @Override
    public boolean getSafeForcePasswordEntry() {
        return safeConfig.isBackupForced();
    }

    @Override
    public boolean getSafeSkipBackupPasswordEntry() {
        return safeConfig.isSkipBackupPasswordEntry();
    }

    @Override
    public boolean isSafeEnabled() {
        return !safeConfig.isBackupDisabled();
    }

    @Override
    public boolean isSafeForced() {
        return safeConfig.isBackupForced();
    }

    @Nullable
    @Override
    public String getSafePassword() {
        return this.safePassword;
    }

    @NonNull
    @Override
    public ThreemaSafeServerInfo getSafeServerInfo() {
        return this.safeServerInfo;
    }

    @Override
    public boolean getSyncContacts() {
        return this.isSyncContacts;
    }

    @Override
    public boolean isReadOnlyProfile() {
        return this.readOnlyProfile;
    }

    @Override
    public boolean isSkipWizard() {
        return this.skipWizard;
    }

    /**
     * Return whether the identity was just created
     *
     * @return true if it's a new identity, false if the identity was restored
     */
    public boolean isNewIdentity() {
        return isNewIdentity;
    }

    @Override
    public void onYes(@NonNull String tag, Object data) {
        switch (tag) {
            case DIALOG_TAG_USE_ID_AS_NICKNAME:
                this.nickname = dependencies.getUserService().getIdentity();
                break;
            case DIALOG_TAG_PASSWORD_BAD_WORK:
            case DIALOG_TAG_INVALID_ENTRY:
                prevPage();
                break;
            case DIALOG_TAG_PASSWORD_BAD:
            case DIALOG_TAG_THREEMA_SAFE:
            case DIALOG_TAG_PASSWORD_PRESET_CONFIRM:
                break;
            case DIALOG_TAG_SYNC_CONTACTS_ENABLE:
            case DIALOG_TAG_SYNC_CONTACTS_MDM_ENABLE_RATIONALE:
                contactPermissionLauncher.launch(Unit.INSTANCE);
                break;
            case DIALOG_TAG_APPLICATION_SETUP_RETRY:
                runApplicationSetupStepsAndRestart();
                break;
        }
    }

    @Override
    public void onNo(@NonNull String tag) {
        switch (tag) {
            case DIALOG_TAG_USE_ID_AS_NICKNAME:
                prevPage();
                break;
            case DIALOG_TAG_USE_ANONYMOUSLY:
                setPage(WizardFragment3.PAGE_ID);
                break;
            case DIALOG_TAG_THREEMA_SAFE:
                prevPage();
                break;
            case DIALOG_TAG_PASSWORD_BAD:
                setPage(WizardFragment1.PAGE_ID);
                break;
            case DIALOG_TAG_SYNC_CONTACTS_ENABLE:
                isSyncContacts = false;
                dependencies.getSynchronizedSettingsService().getContactSyncPolicySetting().setFromLocal(false);
                linkPhone();
                break;
            case DIALOG_TAG_PASSWORD_PRESET_CONFIRM:
                finish();
                System.exit(0);
                break;
        }
    }

    private static class ScreenSlidePagerAdapter extends FragmentStatePagerAdapter {
        public ScreenSlidePagerAdapter(FragmentManager fm) {
            super(fm, FragmentStatePagerAdapter.BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT);
        }

        @Nullable
        @Override
        public Fragment getItem(int position) {
            switch (position) {
                case WizardFragment0.PAGE_ID:
                    return new WizardFragment0();
                case WizardFragment1.PAGE_ID:
                    return new WizardFragment1();
                case WizardFragment2.PAGE_ID:
                    return new WizardFragment2();
                case WizardFragment3.PAGE_ID:
                    return new WizardFragment3();
                case WizardFragment4.PAGE_ID:
                    return new WizardFragment4();
                default:
                    break;
            }
            return null;
        }

        @Override
        public int getCount() {
            return NUM_PAGES;
        }
    }

    public void nextPage() {
        int currentItem = viewPager.getCurrentItem() + 1;
        if (currentItem < NUM_PAGES) {
            viewPager.setCurrentItem(currentItem);
        }
    }

    public void prevPage() {
        int currentItem = viewPager.getCurrentItem();
        if (currentItem != 0) {
            viewPager.setCurrentItem(currentItem - 1);
        }
    }

    public void setPage(int page) {
        viewPager.setCurrentItem(page);
    }

    public void skipWizard() {
        skipWizard = true;
        viewPager.post(() -> viewPager.setCurrentItem(WizardFragment4.PAGE_ID));
    }

    private void linkEmail() {
        final @NonNull String newEmail = getEmail();
        if (isNullOrEmpty(newEmail)) {
            initSyncAndFinish();
            return;
        }

        final boolean isNewEmail = !(presetEmail != null && presetEmail.equals(newEmail));
        final int currentEmailLinkingState = dependencies.getUserService().getEmailLinkingState();

        if (currentEmailLinkingState != UserService.LinkingState_LINKED && isNewEmail) {
            new LifecycleAwareAsyncTask<Void, String>() {
                @Override
                protected void onPreExecute() {
                    final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                    if (wizardFragment4 != null) {
                        wizardFragment4.setEmailLinkingInProgress(true);
                    }
                }

                @Override
                protected String doInBackground(Void params) {
                    try {
                        dependencies.getUserService().linkWithEmail(email, TriggerSource.LOCAL);
                    } catch (LinkEmailException e) {
                        logger.error("Exception", e);
                        return e.getMessage();
                    } catch (Exception e) {
                        logger.error("Exception", e);
                        return getString(R.string.internet_connection_required);
                    }
                    return null;
                }

                @Override
                protected void onPostExecute(@Nullable String result) {
                    if (result != null) {
                        errorRaised = true;
                    }
                    final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                    if (wizardFragment4 != null) {
                        if (result != null) {
                            wizardFragment4.setEmailLinkingAlert(result);
                        } else {
                            wizardFragment4.setEmailLinkingInProgress(false);
                        }
                    }
                    initSyncAndFinish();
                }
            }.execute(this, null);
        } else {
            initSyncAndFinish();
        }
    }

    @SuppressLint("StaticFieldLeak")
    private void linkPhone() {
        final @Nullable String phone = getPhone();
        if (isNullOrEmpty(phone)) {
            linkEmail();
            return;
        }

        final boolean isNewPhoneNumber = presetMobile == null || !presetMobile.equals(phone);
        final int currentMobileLinkingState = dependencies.getUserService().getMobileLinkingState();

        // start linking activity only if not already linked
        if (currentMobileLinkingState != UserService.LinkingState_LINKED && isNewPhoneNumber) {
            new LifecycleAwareAsyncTask<Void, String>() {
                @Override
                protected void onPreExecute() {
                    final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                    if (wizardFragment4 != null) {
                        wizardFragment4.setMobileLinkingInProgress(true);
                    }
                }

                @Override
                protected String doInBackground(Void params) {
                    try {
                        dependencies.getUserService().linkWithMobileNumber(phone, TriggerSource.LOCAL);
                    } catch (LinkMobileNoException e) {
                        logger.error("Exception", e);
                        return e.getMessage();
                    } catch (Exception e) {
                        logger.error("Exception", e);
                        return getString(R.string.internet_connection_required);
                    }
                    return null;
                }

                @Override
                protected void onPostExecute(@Nullable String result) {
                    if (result != null) {
                        errorRaised = true;
                    }
                    final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                    if (wizardFragment4 != null) {
                        if (result != null) {
                            wizardFragment4.setMobileLinkingAlert(result);
                        } else {
                            wizardFragment4.setMobileLinkingInProgress(false);
                        }
                    }
                    linkEmail();
                }
            }.execute(this, null);
        } else {
            linkEmail();
        }
    }

    private void runApplicationSetupStepsAndRestart() {
        backgroundExecutor.execute(new BackgroundTask<Boolean>() {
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
                if (!Boolean.TRUE.equals(result)) {
                    WizardDialog.newInstance(R.string.application_setup_steps_failed, R.string.retry)
                        .show(getSupportFragmentManager(), DIALOG_TAG_APPLICATION_SETUP_RETRY);
                    return;
                }

                dependencies.getPreferenceService().setOnboardingWizardRunning(false);
                dependencies.getPreferenceService().setLatestVersion();

                // Flush conversation cache (after a restore) to ensure that the conversation list
                // will be loaded from the database to prevent the list being incomplete.
                try {
                    dependencies.getConversationService().reset();
                } catch (Exception e) {
                    logger.error("Exception", e);
                }

                ConfigUtils.recreateActivity(WizardBaseActivity.this);
            }
        });
    }

    @Nullable
    private WizardFragment4 findWizardFragment4() {
        if (viewPager == null) {
            return null;
        }
        final @Nullable PagerAdapter pagerAdapter = viewPager.getAdapter();
        if (pagerAdapter == null) {
            return null;
        }
        final @Nullable Object fragment = pagerAdapter.instantiateItem(viewPager, WizardFragment4.PAGE_ID);
        return fragment instanceof WizardFragment4
            ? (WizardFragment4) fragment
            : null;
    }

    private void reallySyncContactsAndFinish() {
        if (dependencies.getSynchronizedSettingsService().isSyncContacts()) {
            new LifecycleAwareAsyncTask<Void, ContactSyncResult>() {
                @Override
                protected void onPreExecute() {
                    final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                    if (wizardFragment4 != null) {
                        wizardFragment4.setContactSyncInProgress(
                            true,
                            getString(R.string.wizard1_sync_contacts)
                        );
                    }
                }

                @SuppressLint("MissingPermission")
                @Override
                protected ContactSyncResult doInBackground(Void params) {
                    var userService = dependencies.getUserService();
                    try {
                        // We need to create an account if there is no account yet. Therefore, we need this call because of its side effect.
                        userService.getAccount(true);
                        userService.enableAccountAutoSync(false);

                        return contactSyncService.syncBlocking();
                    } finally {
                        userService.enableAccountAutoSync(true);
                    }
                }

                @Override
                protected void onPostExecute(ContactSyncResult result) {
                    if (result == ContactSyncResult.FAILED) {
                        final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                        if (wizardFragment4 != null) {
                            wizardFragment4.setContactSyncInProgress(false, getString(R.string.error));
                        }
                    }
                    finishHandler.removeCallbacks(finishTask);
                    finishHandler.postDelayed(finishTask, FINISH_DELAY);
                }
            }.execute(this, null);
        } else {
            dependencies.getUserService().removeAccount();
            prepareThreemaSafe();
        }
    }

    private void prepareThreemaSafe() {
        if (!isNullOrEmpty(getSafePassword())) {
            new LifecycleAwareAsyncTask<Void, byte[]>() {
                @Override
                protected void onPreExecute() {
                    final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                    if (wizardFragment4 != null) {
                        wizardFragment4.setThreemaSafeInProgress(true, getString(R.string.preparing_threema_safe));
                    }
                }

                @Override
                protected byte[] doInBackground(Void params) {
                    return dependencies.getThreemaSafeService().deriveMasterKey(
                        getSafePassword(),
                        dependencies.getUserService().getIdentity()
                    );
                }

                @Override
                protected void onPostExecute(@Nullable byte[] masterKey) {

                    final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
                    if (wizardFragment4 != null) {
                        wizardFragment4.setThreemaSafeInProgress(false, getString(R.string.menu_done));
                    }

                    if (masterKey != null) {
                        dependencies.getThreemaSafeService().storeMasterKey(masterKey);
                        dependencies.getPreferenceService().setThreemaSafeServerInfo(safeServerInfo);
                        dependencies.getThreemaSafeService().setEnabled(true);
                        dependencies.getThreemaSafeService().uploadNow();
                    } else {
                        Toast.makeText(WizardBaseActivity.this, R.string.safe_error_preparing, Toast.LENGTH_LONG).show();
                    }

                    runApplicationSetupStepsAndRestart();
                }
            }.execute(this, null);
        } else {
            // no password was set
            // do not save mdm settings if backup is forced and no password was set - this will cause a password prompt later
            if (!(ConfigUtils.isWorkRestricted() && ThreemaSafeMDMConfig.getInstance().isBackupForced())) {
                dependencies.getThreemaSafeService().storeMasterKey(new byte[0]);
            }
            runApplicationSetupStepsAndRestart();
        }
    }

    private void initSyncAndFinish() {
        if (!errorRaised || ConfigUtils.isWorkRestricted()) {
            syncContactsAndFinish();
        } else {
            resetUi();
        }
    }

    private void resetUi() {
        // unlock UI to try again
        viewPager.lock(false);
        prevButton.setVisibility(View.VISIBLE);
        final @Nullable WizardFragment4 wizardFragment4 = findWizardFragment4();
        if (wizardFragment4 != null) {
            wizardFragment4.setFinishButtonEnabled(true);
        }
    }

    private void syncContactsAndFinish() {
        /* trigger a connection now - as application lifecycle was set to resumed state when there was no identity yet */
        dependencies.getLifetimeService().startConnectionIfNeeded();

        dependencies.getSynchronizedSettingsService().getContactSyncPolicySetting().setFromLocal(this.isSyncContacts);

        if (WizardBaseActivity.this.isSyncContacts) {
            reallySyncContactsAndFinish();
        } else {
            prepareThreemaSafe();
        }
    }

    @NonNull
    public static Intent createIntent(@NonNull Context context) {
        return new Intent(context, WizardBaseActivity.class);
    }
}

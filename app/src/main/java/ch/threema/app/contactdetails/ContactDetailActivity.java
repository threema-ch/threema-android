package ch.threema.app.contactdetails;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import org.koin.android.compat.ViewModelCompat;
import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.lang.ref.WeakReference;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.Px;
import androidx.annotation.UiThread;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import ch.threema.android.FlowJavaCompat;
import ch.threema.android.ToastDuration;
import ch.threema.android.permissions.CameraPermissionContract;
import ch.threema.app.AppConstants;
import ch.threema.app.BuildFlavor;
import ch.threema.app.R;
import ch.threema.app.activities.ComposeMessageActivity;
import ch.threema.app.activities.GroupDetailActivity;
import ch.threema.app.activities.RequestCodes;
import ch.threema.app.apptaskexecutor.AppTaskExecutor;
import ch.threema.app.camera.QRScannerActivity;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.eventbus.GlobalEventFlows;
import ch.threema.app.eventbus.events.ContactEvent;
import ch.threema.app.eventbus.events.GroupEvent;
import ch.threema.app.mediagallery.MediaGalleryActivity;
import ch.threema.app.activities.ThreemaLegacyActivity;
import ch.threema.app.activities.VerificationLevelActivity;
import ch.threema.app.asynctasks.AddContactRestrictionPolicy;
import ch.threema.app.asynctasks.AddOrUpdateContactBackgroundTask;
import ch.threema.app.asynctasks.AlreadyVerified;
import ch.threema.app.asynctasks.AndroidContactLinkPolicy;
import ch.threema.app.asynctasks.ContactModified;
import ch.threema.app.asynctasks.ContactResult;
import ch.threema.app.asynctasks.ContactSyncPolicy;
import ch.threema.app.asynctasks.DeleteContactServices;
import ch.threema.app.asynctasks.DialogMarkContactAsDeletedBackgroundTask;
import ch.threema.app.asynctasks.Failed;
import ch.threema.app.asynctasks.LocalPublicKeyMismatch;
import ch.threema.app.dialogs.ContactEditDialog;
import ch.threema.app.dialogs.GenericAlertDialog;
import ch.threema.app.dialogs.SimpleStringAlertDialog;
import ch.threema.app.home.HomeActivity;
import ch.threema.app.listeners.ContactSettingsListener;
import ch.threema.app.managers.ListenerManager;
import ch.threema.app.preference.service.PreferenceService;
import ch.threema.app.tasks.ForwardSecurityStateLogTask;
import ch.threema.app.ui.AvatarEditView;
import ch.threema.app.ui.ResumePauseHandler;
import ch.threema.app.ui.TooltipPopup;
import ch.threema.app.ui.ViewExtensionsKt;
import ch.threema.app.androidcontactsync.usecases.UpdateContactNameUseCase;
import ch.threema.app.usecases.ShareIdentityUseCase;
import ch.threema.app.utils.AndroidContactUtil;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.ContactUtil;
import ch.threema.app.utils.NameUtil;
import ch.threema.app.utils.RuntimeUtil;
import ch.threema.app.utils.ViewUtil;
import ch.threema.app.utils.executor.BackgroundExecutor;
import ch.threema.app.qrcodes.ContactUrlUtil;
import ch.threema.app.qrcodes.ContactUrlResult;
import ch.threema.app.voip.util.VoipUtil;
import ch.threema.app.webviews.WorkExplainActivity;

import static ch.threema.android.ToastKt.showToast;
import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.ContactConversationId;
import ch.threema.data.datatypes.ContactNameFormat;
import ch.threema.data.datatypes.ConversationCategory;
import ch.threema.data.models.ContactModelData;
import ch.threema.data.datatypes.ContactCreateReason;
import ch.threema.domain.models.AcquaintanceLevel;
import ch.threema.domain.models.VerificationLevel;
import ch.threema.storage.models.ContactModel;
import kotlin.Lazy;
import ch.threema.storage.models.group.GroupModelOld;
import kotlin.Unit;

import static ch.threema.common.LazyKt.lazy;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static org.koin.core.parameter.ParametersHolderKt.parametersOf;

public class ContactDetailActivity extends ThreemaLegacyActivity
    implements LifecycleOwner,
    GenericAlertDialog.DialogClickListener,
    ContactEditDialog.ContactEditDialogClickListener {
    private static final Logger logger = getThreemaLogger("ContactDetailActivity");
    {
        logScreenVisibility(this, logger);
    }

    private static final String DIALOG_TAG_EDIT = "cedit";
    private static final String DIALOG_TAG_DELETE_CONTACT = "deleteContact";
    private static final String DIALOG_TAG_EXCLUDE_CONTACT = "excludeContact";
    private static final String DIALOG_TAG_ADD_CONTACT = "dac";
    private static final String DIALOG_TAG_CONFIRM_BLOCK = "block";

    private static final String RUN_ON_ACTIVE_RELOAD = "reload";
    private static final String RUN_ON_ACTIVE_RELOAD_GROUP = "reload_group";

    private static final int REQUEST_CODE_CONTACT_EDITOR = 39255;

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);

    @NonNull
    private final GlobalEventFlows globalEventFlows = KoinJavaComponent.get(GlobalEventFlows.class);

    @NonNull
    private final Lazy<AppTaskExecutor> appTaskExecutor = KoinJavaComponent.inject(AppTaskExecutor.class);

    @NonNull
    private final Lazy<AndroidContactUtil> androidContactUtil = KoinJavaComponent.inject(AndroidContactUtil.class);

    @NonNull
    private final Lazy<UpdateContactNameUseCase> updateContactNameUseCase = KoinJavaComponent.inject(UpdateContactNameUseCase.class);

    @NonNull
    private final Lazy<ShareIdentityUseCase> shareIdentityUseCase = KoinJavaComponent.inject(ShareIdentityUseCase.class);

    @NonNull
    private final Lazy<BackgroundExecutor> backgroundExecutor = lazy(BackgroundExecutor::new);

    // Data and state holders
    private String identity;
    @Deprecated
    private ContactModel contact;
    private ch.threema.data.models.ContactModel contactModel;
    private @Nullable ContactDetailViewModel viewModel; // Initially null, until initialized
    private List<GroupModelOld> groupList;
    private boolean isReadonly;
    private boolean isDisabledProfilePicReleaseSettings = false;

    // Views
    private MenuItem blockMenuItem = null, profilePicItem = null, profilePicSendItem = null, callItem = null;
    private ResumePauseHandler resumePauseHandler;
    private RecyclerView contactDetailRecyclerView;
    private AvatarEditView avatarEditView;
    private FloatingActionButton floatingActionButton;
    private TextView contactTitle;
    private View workIcon;

    private final ActivityResultLauncher<String> scanQrCodeLauncher = registerForActivityResult(new QRScannerActivity.Contract(), qrCodeText -> {
            if (qrCodeText == null) {
                return;
            }
            ContactUrlUtil contactUrlUtil = KoinJavaComponent.get(ContactUrlUtil.class);
            var result = contactUrlUtil.parse(qrCodeText);
            if (result != null) {
                applyQRCodeResult(result);
            } else {
                SimpleStringAlertDialog.newInstance(R.string.scan_id, R.string.invalid_threema_qr_code).show(getSupportFragmentManager(), "");
            }
    });
    private final ActivityResultLauncher<Unit> cameraPermissionLauncher = registerForActivityResult(new CameraPermissionContract(), isGranted -> {
        if (isGranted) {
            scanQR();
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            // TODO(ANDR-5211): Use rationale as intended
            ConfigUtils.showPermissionRationale(
                this,
                findViewById(R.id.main_content),
                R.string.permission_camera_qr_required
            );
        }
    });

    @NonNull
    public static Intent createIntent(@NonNull Context context, @NonNull String identity) {
        final @NonNull Intent intent = new Intent(context, ContactDetailActivity.class);
        intent.putExtra(AppConstants.INTENT_DATA_CONTACT, identity);
        return intent;
    }

    @NonNull
    public static Intent createIntent(@NonNull Context context, @NonNull String identity, boolean readOnly) {
        final @NonNull Intent intent = new Intent(context, ContactDetailActivity.class);
        intent.putExtra(AppConstants.INTENT_DATA_CONTACT, identity);
        intent.putExtra(AppConstants.INTENT_DATA_CONTACT_READONLY, readOnly);
        return intent;
    }

    private void refreshAdapter() {
        if (viewModel == null) {
            logger.error("View model is null. Cannot refresh adapter.");
            return;
        }
        final @Nullable ContactModelData contactModelData = viewModel.contactModelData.getValue();
        if (contactModelData != null) {
            contactDetailRecyclerView.setAdapter(
                setupAdapter(contactModelData)
            );
        }
    }

    private final ResumePauseHandler.RunIfActive runIfActiveUpdate = new ResumePauseHandler.RunIfActive() {
        @Override
        public void runOnUiThread() {
            groupList = dependencies.getGroupService().getGroupsContainingIdentity(identity);
            refreshAdapter();
        }
    };
    private final ResumePauseHandler.RunIfActive runIfActiveGroupUpdate = new ResumePauseHandler.RunIfActive() {
        @Override
        public void runOnUiThread() {
            groupList = dependencies.getGroupService().getGroupsContainingIdentity(identity);
            refreshAdapter();
        }
    };

    private final ContactSettingsListener contactSettingsListener = new ContactSettingsListener() {
        @Override
        public void onNameFormatChanged(@NonNull ContactNameFormat nameFormat) {
            resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD, runIfActiveUpdate);
        }
    };

    @Override
    protected void handleDeviceInsets() {
        final @NonNull LinearLayout collapsingBottomContainer = findViewById(R.id.collapsing_bottom_container);
        final @NonNull FloatingActionButton floatingActionButton = findViewById(R.id.floating);
        final @NonNull RecyclerView contactGroupList = findViewById(R.id.contact_group_list);

        // As the CollapsingToolbarLayout will consume the window insets internally, we have to apply the window insets to all our child views
        // with one inset listener from the root layout
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main_content), (view, windowInsets) -> {
            final Insets insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            final @Px int spacingTwoGridUnits = getResources().getDimensionPixelSize(R.dimen.grid_unit_x2);
            final @Px int spacingFiveGridUnits = getResources().getDimensionPixelSize(R.dimen.grid_unit_x5);
            final @Px int spacingSixGridUnits = getResources().getDimensionPixelSize(R.dimen.grid_unit_x6);

            // Apply the window insets to our MaterialToolbar
            getToolbar().setPadding(insets.left, 0, insets.right, 0);

            // Apply only the horizontal insets to the collapsing name container
            ViewExtensionsKt.setMargin(
                collapsingBottomContainer,
                insets.left + spacingTwoGridUnits,
                0,
                insets.right + spacingTwoGridUnits,
                spacingSixGridUnits
            );

            // Apply only the horizontal insets to the floating action button
            ViewExtensionsKt.setMargin(
                floatingActionButton,
                insets.left + spacingTwoGridUnits,
                0,
                insets.right + spacingTwoGridUnits,
                -spacingFiveGridUnits
            );

            // Apply horizontal and bottom padding to the listview
            contactGroupList.setPadding(
                insets.left,
                spacingTwoGridUnits,
                insets.right,
                insets.bottom + spacingTwoGridUnits
            );

            // Do not consume the insets, as the CollapsingToolbarLayout uses them too
            return windowInsets;
        });
    }

    @Override
    protected void initActivity(@Nullable Bundle savedInstanceState) {
        this.identity = this.getIntent().getStringExtra(AppConstants.INTENT_DATA_CONTACT);
        if (this.identity == null || this.identity.isEmpty()) {
            logger.error("no identity");
            this.finish();
            return;
        }
        if (dependencies.getUserService().isMe(identity)) {
            this.finish();
            return;
        }

        setContentView(R.layout.activity_contact_detail);

        this.resumePauseHandler = ResumePauseHandler.getByActivity(this, this);

        // Look up contact data
        contact = dependencies.getContactService().getByIdentity(identity);
        contactModel = dependencies.getContactModelRepository().getByIdentity(identity);
        ContactModelData contactModelDataSnapshot = contactModel != null ? contactModel.getData() : null;
        if (this.contact == null || contactModel == null || contactModelDataSnapshot == null) {
            Toast.makeText(this, R.string.contact_not_found, Toast.LENGTH_LONG).show();
            this.finish();
            return;
        }
        this.groupList = dependencies.getGroupService().getGroupsContainingIdentity(this.identity);

        // Look up viewmodel
        this.viewModel = ViewModelCompat.getViewModel(
            this,
            ContactDetailViewModel.class,
            null,
            null,
            () -> parametersOf(identity)
        );

        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
        }

        final @NonNull AppBarLayout appBarLayout = findViewById(R.id.appbar);
        final @NonNull CollapsingToolbarLayout collapsingToolbar = findViewById(R.id.collapsing_toolbar);
        final @NonNull ViewGroup collapsingBottomContainer = findViewById(R.id.collapsing_bottom_container);
        collapsingToolbar.setTitle(" ");
        @ColorInt int scrimColor = dependencies.getContactService().getAvatarColor(identity);
        collapsingToolbar.setContentScrimColor(scrimColor);
        collapsingToolbar.setStatusBarScrimColor(scrimColor);

        appBarLayout.addOnOffsetChangedListener((view, verticalOffset) -> {
            float expandedPercent = 1f;
            final float offsetPixels = Math.abs(verticalOffset);
            final float offsetPixelsWhenCollapsed = (float) view.getTotalScrollRange();
            if (offsetPixelsWhenCollapsed > 0) {
                expandedPercent = 1 - (offsetPixels / offsetPixelsWhenCollapsed);
            }

            // Fade out this container while collapsing
            collapsingBottomContainer.setAlpha(expandedPercent);

            // Show the contacts display name as a toolbar title only of we are fully collapsed
            @NonNull String toolbarTitle = " ";
            if (viewModel != null && expandedPercent == 0.0f) {
                final @Nullable ContactModelData currentContactModelData = viewModel.contactModelData.getValue();
                if (currentContactModelData != null) {
                    toolbarTitle = currentContactModelData.getDisplayName(
                        dependencies.getPreferenceService().getContactNameFormat(),
                        true
                    );
                }
            }
            collapsingToolbar.setTitle(toolbarTitle);
        });

        // Look up view references
        this.contactTitle = findViewById(R.id.contact_title);
        this.workIcon = findViewById(R.id.work_icon);
        this.avatarEditView = findViewById(R.id.avatar_edit_view);
        this.contactDetailRecyclerView = findViewById(R.id.contact_group_list);
        if (this.contactDetailRecyclerView == null) {
            logger.error("list not available");
            this.finish();
            return;
        }

        // Configure avatar view
        this.avatarEditView.setHires(true);
        this.avatarEditView.setContactIdentity(contactModel.getIdentity());

        this.isReadonly = getIntent().getBooleanExtra(AppConstants.INTENT_DATA_CONTACT_READONLY, false);

        // Hide profile picture release settings if restricted by MDM
        if (ConfigUtils.isWorkRestricted()) {
            Boolean value = dependencies.getAppRestrictions().isDisabledProfilePicReleaseSettingsOrNull();
            if (value != null) {
                isDisabledProfilePicReleaseSettings = value;
            }
        }

        // Subscribe to viewmodel changes
        this.viewModel.contactModelData.observe(this, this::onContactModelDataUpdate);

        // Set up contact detail recycler view
        this.contactDetailRecyclerView.setLayoutManager(new LinearLayoutManager(this));

        // Set description for badge
        this.workIcon.setContentDescription(
            getString(BuildFlavor.IS_WORK ? R.string.private_contact : R.string.threema_work_contact)
        );

        // Note: This logic should probably be changed to be more reactive, instead of using
        //       the contact model data snapshot here.
        if (contactModelDataSnapshot.acquaintanceLevel == AcquaintanceLevel.GROUP_OR_DELETED) {
            GenericAlertDialog.newInstance(
                R.string.menu_add_contact,
                String.format(
                    getString(R.string.contact_add_confirm),
                    NameUtil.getContactDisplayNameOrNickname(contact, true, dependencies.getPreferenceService().getContactNameFormat())),
                R.string.yes,
                R.string.no
            ).show(getSupportFragmentManager(), DIALOG_TAG_ADD_CONTACT);
        } else {
            onCreateLocal();

            if (savedInstanceState == null) {
                if (!BuildFlavor.IS_WORK && dependencies.getContactService().showIdentityTypeBadge(contactModelDataSnapshot)) {
                    if (!dependencies.getPreferenceService().getIsWorkHintTooltipShown()) {
                        showWorkTooltip();
                    }
                }
            }
        }

        dependencies.getTaskManager().schedule(new ForwardSecurityStateLogTask(
            dependencies.getContactService(), contact
        ));
    }

    private void onCreateLocal() {
        ListenerManager.contactSettingsListeners.add(this.contactSettingsListener);

        FlowJavaCompat.collect(this, Lifecycle.State.CREATED, globalEventFlows.getContacts(), this::handleContactEvent);
        FlowJavaCompat.collect(this, Lifecycle.State.CREATED, globalEventFlows.getGroups(), this::handleGroupEvent);

        this.floatingActionButton = findViewById(R.id.floating);
        this.floatingActionButton.setOnClickListener(v -> openContactEditor());

        if (Objects.requireNonNull(viewModel).showEditFAB()) {
            floatingActionButton.setContentDescription(getString(R.string.edit));
            floatingActionButton.setImageResource(R.drawable.ic_outline_contacts_app_24);
        }

        if (getToolbar().getNavigationIcon() != null) {
            getToolbar().getNavigationIcon().setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
            WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(false);
        }
    }

    @UiThread
    private void handleContactEvent(@NonNull ContactEvent event) {
        if (event instanceof ContactEvent.ContactUpdated) {
            if (event.getIdentityString().equals(ContactDetailActivity.this.identity)) {
                updateBlockMenu();
                resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD, runIfActiveUpdate);
            }
        } else if (event instanceof ContactEvent.ContactProfilePictureUpdated) {
            if (event.getIdentityString().equals(ContactDetailActivity.this.identity)) {
                updateProfilepicMenu();
                resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD, runIfActiveUpdate);
            }
        }
    }

    @UiThread
    private void handleGroupEvent(@NonNull GroupEvent event) {
        if (event instanceof GroupEvent.MemberKicked) {
            if (((GroupEvent.MemberKicked) event).getIdentityString().equals(identity)) {
                resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD_GROUP, runIfActiveGroupUpdate);
            }
        } else if (event instanceof GroupEvent.MemberLeft) {
            if (((GroupEvent.MemberLeft) event).getIdentityString().equals(identity)) {
                resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD_GROUP, runIfActiveGroupUpdate);
            }
        } else if (event instanceof GroupEvent.UserLeftGroup) {
            resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD_GROUP, runIfActiveGroupUpdate);
        } else if (event instanceof GroupEvent.NewMember) {
            if (((GroupEvent.NewMember) event).getIdentityString().equals(identity)) {
                resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD_GROUP, runIfActiveGroupUpdate);
            }
        } else if (
            event instanceof GroupEvent.NewGroup ||
                event instanceof GroupEvent.GroupRenamed ||
                event instanceof GroupEvent.GroupRemoved ||
                event instanceof GroupEvent.GroupProfilePictureUpdated
        ) {
            resumePauseHandler.runOnActive(RUN_ON_ACTIVE_RELOAD_GROUP, runIfActiveGroupUpdate);
        }
    }

    /**
     * Update the UI whenever the contact model data changes.
     */
    @UiThread
    private void onContactModelDataUpdate(@Nullable ContactModelData contactModelData) {
        logger.debug("Contact data updated");

        if (contactModelData == null) {
            // The contact has been deleted. Therefore we finish this activity.
            Toast.makeText(this, R.string.contact_deleted, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        // Update name
        this.contactTitle.setText(
            contactModelData.getDisplayName(
                dependencies.getPreferenceService().getContactNameFormat(),
                true
            )
        );

        // Show or hide badge for work/private contacts
        ViewUtil.show(workIcon, dependencies.getContactService().showIdentityTypeBadge(contactModelData));

        // Update adapter
        this.refreshAdapter();
    }

    private void showWorkTooltip() {
        workIcon.postDelayed(() -> {
            int[] location = new int[2];
            workIcon.getLocationOnScreen(location);
            location[0] += workIcon.getWidth() / 2;
            location[1] += workIcon.getHeight();

            final TooltipPopup workTooltipPopup = new TooltipPopup(this, R.string.preferences__tooltip_work_hint_shown, this, R.drawable.ic_badge_work_24dp);
            workTooltipPopup.setListener(new TooltipPopup.TooltipPopupListener() {
                @Override
                public void onClicked(@NonNull TooltipPopup tooltipPopup) {
                    startActivity(WorkExplainActivity.createIntent(ContactDetailActivity.this));
                }
            });
            workTooltipPopup.show(this, workIcon, null, getString(R.string.tooltip_work_hint), TooltipPopup.Alignment.BELOW_ANCHOR_ARROW_LEFT, location, 0);

            final AppBarLayout appBarLayout = findViewById(R.id.appbar);
            if (appBarLayout != null) {
                appBarLayout.addOnOffsetChangedListener(new AppBarLayout.BaseOnOffsetChangedListener<>() {
                    @Override
                    public void onOffsetChanged(AppBarLayout appBarLayout, int verticalOffset) {
                        workTooltipPopup.dismiss(false);
                        appBarLayout.removeOnOffsetChangedListener(this);
                    }
                });
            }

            new Handler().postDelayed(
                () -> RuntimeUtil.runOnUiThread(
                    () -> workTooltipPopup.dismiss(false)
                ),
                4000
            );
        }, 1000);
    }

    @UiThread
    @Nullable
    private ContactDetailAdapter setupAdapter(@NonNull ContactModelData contactModelData) {
        if (viewModel == null) {
            logger.error("View model is null");
            return null;
        }

        final ContactDetailAdapter contactDetailAdapter = new ContactDetailAdapter(
            this,
            this.groupList,
            viewModel.getContactModel(),
            contactModelData,
            dependencies.getPreferenceService().getEmojiStyle(),
            Glide.with(this)
        );

        contactDetailAdapter.setOnClickListener(new ContactDetailAdapter.OnClickListener() {
            @Override
            public void onItemClick(View v, GroupModelOld groupModel) {

                Intent intent = new Intent(ContactDetailActivity.this, GroupDetailActivity.class);
                intent.putExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, (long) groupModel.getId());

                startActivityForResult(intent, RequestCodes.ACTIVITY_ID_GROUP_DETAIL);
            }

            @Override
            public void onVerificationInfoClick(View v) {
                startActivity(VerificationLevelActivity.createIntent(ContactDetailActivity.this));
            }
        });

        return contactDetailAdapter;
    }

    @Override
    protected void onDestroy() {
        if (floatingActionButton != null) {
            floatingActionButton.hide();
        }
        ListenerManager.contactSettingsListeners.remove(this.contactSettingsListener);

        if (this.resumePauseHandler != null) {
            this.resumePauseHandler.onDestroy(this);
        }
        super.onDestroy();
    }

    @Override
    public void onPause() {
        super.onPause();

        if (this.resumePauseHandler != null) {
            this.resumePauseHandler.onPause();
        }
    }

    private void openContactEditor() {
        if (contactModel != null) {
            if (!androidContactUtil.getValue().openContactEditor(this, contactModel, REQUEST_CODE_CONTACT_EDITOR)) {
                editName();
            }
        }
    }

    @Override
    public void onResume() {
        if (this.resumePauseHandler != null) {
            this.resumePauseHandler.onResume();
        }
        super.onResume();
    }

    private void removeContact() {
        GenericAlertDialog dialogFragment = GenericAlertDialog.newInstance(
            R.string.delete_contact_action,
            R.string.really_delete_contact,
            R.string.ok,
            R.string.cancel);
        dialogFragment.setData(contact);
        dialogFragment.show(getSupportFragmentManager(), DIALOG_TAG_DELETE_CONTACT);
    }

    private void removeContactConfirmed(final boolean addToExcludeList) {
        backgroundExecutor.getValue().execute(
            new DialogMarkContactAsDeletedBackgroundTask(
                getSupportFragmentManager(),
                new WeakReference<>(this),
                Set.of(identity),
                dependencies.getContactModelRepository(),
                new DeleteContactServices(
                    dependencies.getUserService(),
                    dependencies.getContactService(),
                    dependencies.getConversationService(),
                    dependencies.getRingtoneService(),
                    dependencies.getProfilePictureRecipientsService(),
                    dependencies.getWallpaperService(),
                    dependencies.getFileService(),
                    dependencies.getExcludedSyncIdentitiesService(),
                    dependencies.getDhSessionStoreProvider().getDhSessionStore(),
                    dependencies.getNotificationService(),
                    dependencies.getContactModelFactory()
                ),
                addToExcludeList ? ContactSyncPolicy.EXCLUDE : ContactSyncPolicy.INCLUDE,
                AndroidContactLinkPolicy.REMOVE_LINK
            ) {
                @Override
                protected void onFinished() {
                    // TODO(ANDR-3051): Do not leave contact detail activity if contact could not be
                    //  deleted.
                    finishAndGoHome();
                }
            }
        );
    }

    private void editName() {
        if (viewModel == null) {
            logger.error("View model is null");
            return;
        }

        ContactModelData contactModelData = viewModel.contactModelData.getValue();
        if (contactModelData == null) {
            logger.error("Contact model data is null");
            return;
        }

        ContactEditDialog contactEditDialog = ContactEditDialog.newInstance(contactModelData);
        contactEditDialog.show(getSupportFragmentManager(), DIALOG_TAG_EDIT);
    }

    @SuppressLint("RestrictedApi")
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);

        if (isFinishing()) {
            return false;
        }

        getMenuInflater().inflate(R.menu.activity_contact_detail, menu);
        try {
            MenuBuilder menuBuilder = (MenuBuilder) menu;
            menuBuilder.setOptionalIconsVisible(true);
        } catch (Exception ignored) {
        }

        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        if (isFinishing()) {
            return false;
        }
        ContactModelData contactModelData = contactModel.getData();

        // display verification level in action bar
        if (contactModelData != null && contactModelData.verificationLevel != VerificationLevel.FULLY_VERIFIED) {
            MenuItem menuItem = menu.findItem(R.id.action_scan_id);
            menuItem.setVisible(true);
        }
        if (isReadonly) {
            menu.findItem(R.id.action_send_message).setVisible(false);
        }
        this.blockMenuItem = menu.findItem(R.id.action_block_contact);
        updateBlockMenu();

        this.profilePicSendItem = menu.findItem(R.id.action_send_profilepic);
        this.profilePicItem = menu.findItem(R.id.action_add_profilepic_recipient);
        updateProfilepicMenu();

        this.callItem = menu.findItem(R.id.menu_threema_call);

        updateVoipCallMenuItem(null);

        MenuItem galleryMenuItem = menu.findItem(R.id.menu_gallery);
        galleryMenuItem.setVisible(
            contactModelData != null && contactModelData.conversationCategory == ConversationCategory.DEFAULT
        );

        return super.onPrepareOptionsMenu(menu);
    }

    @UiThread
    private void updateVoipCallMenuItem(final Boolean newState) {
        if (callItem != null) {
            if (
                ContactUtil.canReceiveVoipMessages(contact, dependencies.getBlockedIdentitiesService())
                    && ConfigUtils.isCallsEnabled()) {
                logger.debug("updateVoipMenu newState {}", newState);

                callItem.setVisible(newState != null ? newState : dependencies.getVoipStateService().getCallState().isIdle());
            } else {
                callItem.setVisible(false);
            }
        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        final int id = item.getItemId();
        if (id == R.id.action_send_message) {
            if (identity != null) {
                Intent intent = ComposeMessageActivity.createIntent(
                    this,
                    new ContactConversationId(identity),
                    null,
                    true
                );
                intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
                finish();
            }
        } else if (id == R.id.action_remove_contact) {
            removeContact();
        } else if (id == R.id.action_scan_id) {
            cameraPermissionLauncher.launch(Unit.INSTANCE);
        } else if (id == R.id.menu_threema_call) {
            VoipUtil.initiateCall(this, contact, false, null);
        } else if (id == R.id.action_block_contact) {
            if (dependencies.getBlockedIdentitiesService().isBlocked(this.identity)) {
                unblockContact();
            } else {
                GenericAlertDialog.newInstance(R.string.block_contact, R.string.really_block_contact, R.string.yes, R.string.no).show(getSupportFragmentManager(), DIALOG_TAG_CONFIRM_BLOCK);
            }
        } else if (id == R.id.action_share_contact) {
            shareContact();
        } else if (id == R.id.menu_gallery) {
            ContactModelData contactModelData = contactModel.getData();
            if (contactModelData != null && contactModelData.conversationCategory == ConversationCategory.DEFAULT) {
                Intent mediaGalleryIntent = new Intent(this, MediaGalleryActivity.class);
                mediaGalleryIntent.putExtra(AppConstants.INTENT_DATA_CONTACT, identity);
                startActivity(mediaGalleryIntent);
            }
        } else if (id == R.id.action_add_profilepic_recipient) {
            if (!dependencies.getProfilePictureRecipientsService().has(this.identity)) {
                dependencies.getProfilePictureRecipientsService().add(this.identity);
            } else {
                dependencies.getProfilePictureRecipientsService().remove(this.identity);
            }
            updateProfilepicMenu();
        } else if (id == R.id.action_send_profilepic) {
            sendProfilePic();
        } else {
            finish();
        }
        return super.onOptionsItemSelected(item);
    }

    private void shareContact() {
        var name = NameUtil.getContactDisplayName(contact, dependencies.getPreferenceService().getContactNameFormat());
        var result = shareIdentityUseCase.getValue().call(contact.getIdentity(), name);
        if (result instanceof ShareIdentityUseCase.Result.Error) {
            showToast(this, R.string.no_activity_for_mime_type, ToastDuration.LONG);
        }
    }

    private void sendProfilePic() {
        dependencies.getTaskCreator().scheduleProfilePictureSendTaskAsync(this.identity);
    }

    private void blockContact() {
        dependencies.getBlockedIdentitiesService().blockIdentity(identity, this);
    }

    private void unblockContact() {
        dependencies.getBlockedIdentitiesService().unblockIdentity(identity, null);
    }

    private void updateBlockMenu() {
        if (this.blockMenuItem != null) {
            if (dependencies.getBlockedIdentitiesService().isBlocked(this.identity)) {
                blockMenuItem.setTitle(R.string.unblock_contact);
            } else {
                blockMenuItem.setTitle(R.string.block_contact);
            }
        }
    }

    private void updateProfilepicMenu() {
        if (this.profilePicItem != null && this.profilePicSendItem != null) {

            if (isDisabledProfilePicReleaseSettings) {
                this.profilePicItem.setVisible(false);
                this.profilePicSendItem.setVisible(false);
                return;
            }

            switch (dependencies.getPreferenceService().getProfilePicRelease()) {
                case PreferenceService.PROFILEPIC_RELEASE_EVERYONE:
                    this.profilePicItem.setVisible(false);
                    this.profilePicSendItem.setVisible(!ContactUtil.isEchoEchoOrGatewayContact(contact));
                    break;
                case PreferenceService.PROFILEPIC_RELEASE_ALLOW_LIST:
                    if (!ContactUtil.isEchoEchoOrGatewayContact(contact)) {
                        if (dependencies.getProfilePictureRecipientsService().has(this.identity)) {
                            profilePicItem.setTitle(R.string.menu_send_profilpic_off);
                            profilePicItem.setIcon(R.drawable.ic_person_remove_outline);
                            profilePicSendItem.setVisible(true);
                        } else {
                            profilePicItem.setTitle(R.string.menu_send_profilpic);
                            profilePicItem.setIcon(R.drawable.ic_person_add_outline);
                            profilePicSendItem.setVisible(false);
                        }
                        this.profilePicItem.setVisible(true);
                    } else {
                        this.profilePicSendItem.setVisible(false);
                        this.profilePicItem.setVisible(false);
                    }
                    break;
                case PreferenceService.PROFILEPIC_RELEASE_NOBODY:
                    this.profilePicItem.setVisible(false);
                    this.profilePicSendItem.setVisible(false);
                    break;
                default:
                    break;
            }
        }
    }

    private void scanQR() {
        scanQrCodeLauncher.launch(null);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent intent) {
        super.onActivityResult(requestCode, resultCode, intent);

        try {
            Fragment fragment = getSupportFragmentManager().findFragmentByTag(DIALOG_TAG_EDIT);
            if (fragment != null && fragment.isAdded()) {
                fragment.onActivityResult(requestCode, resultCode, intent);
            }
        } catch (Exception e) {
            logger.error("Could not set up fragment", e);
        }

        switch (requestCode) {
            case RequestCodes.ACTIVITY_ID_GROUP_DETAIL:
                // contacts may have been edited
                this.groupList = dependencies.getGroupService().getGroupsContainingIdentity(this.identity);
                this.refreshAdapter();
                break;
            case REQUEST_CODE_CONTACT_EDITOR:
                try {
                    appTaskExecutor.getValue().runInAppTask(continuation -> {
                        // Note that continuation can only be used once to call a suspend function!
                        updateContactNameUseCase.getValue().call(Set.of(contactModel), continuation);
                        androidContactUtil.getValue().updateAvatarByAndroidContact(contactModel, this);
                        avatarEditView.setContactIdentity(contactModel.getIdentity());
                        return Unit.INSTANCE;
                    });
                } catch (SecurityException e) {
                    logger.info("Unable to update contact name or avatar after returning from ContactEditor");
                }
                break;
            default:
                if (this.avatarEditView != null) {
                    this.avatarEditView.onActivityResult(requestCode, resultCode, intent);
                }
                break;
        }
    }

    void deleteContact(ContactModel contactModel) {
        //second question, if the contact is a synced contact
        var excludedSyncIdentitiesService = dependencies.getExcludedSyncIdentitiesService();
        if (contactModel.isLinkedToAndroidContact() && !excludedSyncIdentitiesService.isExcluded(contactModel.getIdentity())) {

            GenericAlertDialog dialogFragment = GenericAlertDialog.newInstance(
                R.string.delete_contact_action,
                R.string.want_to_add_to_exclude_list,
                R.string.yes,
                R.string.no);
            dialogFragment.setData(contact);
            dialogFragment.show(getSupportFragmentManager(), DIALOG_TAG_EXCLUDE_CONTACT);
        } else {
            removeContactConfirmed(false);
        }
    }

    void unhideContact(ContactModel contactModel) {
        dependencies.getContactService().setAcquaintanceLevel(contactModel.getIdentity(), AcquaintanceLevel.DIRECT);
        onCreateLocal();
    }

    private void applyQRCodeResult(@NonNull ContactUrlResult contactUrlResult) {
        if (contactUrlResult.isExpired(Instant.now())) {
            SimpleStringAlertDialog.newInstance(R.string.title_adduser, getString(R.string.expired_barcode)).show(getSupportFragmentManager(), "expiredId");
            return;
        }

        if (!contactUrlResult.getIdentity().equals(identity)) {
            SimpleStringAlertDialog.newInstance(
                R.string.scan_id_mismatch_title,
                getString(R.string.scan_id_mismatch_message)).show(getSupportFragmentManager(), "scanId");
            return;
        }

        String myIdentity = dependencies.getUserService().getIdentity();
        if (myIdentity == null) {
            logger.error("Cannot apply QR code result if no identity is available");
            return;
        }

        AddOrUpdateContactBackgroundTask<String> task = new AddOrUpdateContactBackgroundTask<>(
            identity,
            AcquaintanceLevel.DIRECT,
            dependencies.getValidContactsLookupSteps(),
            dependencies.getContactModelRepository(),
            AddContactRestrictionPolicy.CHECK,
            dependencies.getAppRestrictions(),
            ContactCreateReason.USER,
            contactUrlResult.getPublicKey()
        ) {
            @Nullable
            @Override
            public String onContactResult(@NonNull ContactResult result) {
                if (result instanceof AlreadyVerified) {
                    return getString(R.string.scan_duplicate);
                } else if (result instanceof ContactModified) {
                    if (((ContactModified) result).getVerificationLevelChanged()) {
                        return getString(R.string.scan_successful);
                    } else if (((ContactModified) result).getAcquaintanceLevelChanged()) {
                        logger.warn("Acquaintance level has changed instead of verification level");
                    }
                } else if (result instanceof LocalPublicKeyMismatch) {
                    return getString(R.string.id_mismatch);
                } else if (result instanceof Failed) {
                    return getString(((Failed) result).message);
                }
                return null;
            }

            @Override
            public void onFinished(@Nullable String result) {
                if (result != null) {
                    SimpleStringAlertDialog.newInstance(R.string.id_scanned, result).show(getSupportFragmentManager(), "scanId");
                }
            }
        };

        backgroundExecutor.getValue().execute(task);
    }

    @Override
    public void onYes(@Nullable String tag, Object data) {
        if (tag == null) {
            return;
        }
        switch (tag) {
            case DIALOG_TAG_DELETE_CONTACT:
                ContactModel contactModel = (ContactModel) data;
                deleteContact(contactModel);
                break;
            case DIALOG_TAG_EXCLUDE_CONTACT:
                removeContactConfirmed(true);
                break;
            case DIALOG_TAG_ADD_CONTACT:
                unhideContact(this.contact);
                break;
            case DIALOG_TAG_CONFIRM_BLOCK:
                blockContact();
                break;
            default:
                break;
        }
    }

    @Override
    public void onNo(@Nullable String tag, @Nullable Object data) {
        if (tag == null) {
            return;
        }
        switch (tag) {
            case DIALOG_TAG_EXCLUDE_CONTACT:
                removeContactConfirmed(false);
                break;
            case DIALOG_TAG_ADD_CONTACT:
                finish();
                break;
            default:
                break;
        }
    }

    /**
     * Called when the edit dialog is confirmed.
     */
    @Override
    public void onYes(String tag, @NonNull String firstName, @NonNull String lastName, @Nullable Uri ignored) {
        final ContactDetailViewModel viewModel = Objects.requireNonNull(this.viewModel);
        viewModel.updateContactName(firstName, lastName);
    }

    @Override
    public void onNo(String tag) {
    }

    private void finishAndGoHome() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        navigateUpTo(HomeActivity.createIntent(this));
    }
}

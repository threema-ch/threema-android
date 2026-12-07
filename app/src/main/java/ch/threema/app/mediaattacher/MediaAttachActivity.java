package ch.threema.app.mediaattacher;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.view.View;
import android.view.ViewStub;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.UiThread;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.app.ActivityCompat;

import ch.threema.android.DeviceInfo;
import ch.threema.android.permissions.CameraPermissionContract;
import ch.threema.android.permissions.ContactPermissionsContract;
import ch.threema.app.AppConstants;
import ch.threema.app.R;
import ch.threema.app.actions.LocationMessageSendAction;
import ch.threema.app.actions.SendAction;
import ch.threema.app.activities.EditSendContactActivity;
import ch.threema.app.activities.ImagePaintActivity;
import ch.threema.app.activities.RequestCodes;
import ch.threema.app.activities.SendMediaActivity;
import ch.threema.app.activities.poll.PollWizardActivity;
import ch.threema.app.camera.QRScannerActivity;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.dialogs.GenericAlertDialog;
import ch.threema.app.eventbus.GlobalEventBuses;
import ch.threema.app.eventbus.events.ActionEvent;
import ch.threema.app.fragments.composemessage.ComposeMessageFragment;
import ch.threema.app.location.LocationPickerActivity;
import ch.threema.app.managers.ServiceManager;
import ch.threema.app.messagereceiver.DistributionListMessageReceiver;
import ch.threema.app.messagereceiver.GroupMessageReceiver;
import ch.threema.app.messagereceiver.MessageReceiver;
import ch.threema.app.ui.InsetSides;
import ch.threema.app.ui.MediaItem;
import ch.threema.app.ui.SingleToast;
import ch.threema.app.ui.ViewExtensionsKt;
import ch.threema.app.utils.AnimationUtil;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.FileUtil;
import ch.threema.app.utils.IntentDataUtil;
import ch.threema.app.utils.LocaleUtil;
import ch.threema.app.utils.MimeUtil;
import ch.threema.app.utils.RuntimeUtil;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.app.messagereceiver.SendingPermissionValidationResult;
import kotlin.Unit;

import static ch.threema.app.AppConstants.MAX_BLOB_SIZE;
import static ch.threema.app.utils.IntentDataUtil.INTENT_DATA_LOCATION_NAME;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED;

public class MediaAttachActivity extends MediaSelectionBaseActivity implements View.OnClickListener,
    MediaAttachAdapter.ItemClickListener,
    GenericAlertDialog.DialogClickListener {

    private static final Logger logger = getThreemaLogger("MediaAttachActivity");
    {
        logScreenVisibility(this, logger);
    }

    private static final int CONTACT_PICKER_INTENT = 33002;
    private static final int LOCATION_PICKER_INTENT = 33003;

    public static final String CONFIRM_TAG_REALLY_SEND_FILE = "reallySendFile";

    private ConstraintLayout sendPanel;
    private LinearLayout attachPanel;
    private ControlPanelButton attachGalleryButton, attachLocationButton, attachQRButton, attachPollButton, attachContactButton, attachDrawingButton, attachFileButton, sendButton, editButton, cancelButton, attachFromExternalCameraButton;
    private Button selectCounterButton;
    private ImageView moreArrowView;
    private HorizontalScrollView scrollView;

    private MessageReceiver messageReceiver;

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);
    @NonNull
    private final GlobalEventBuses globalEventBuses = KoinJavaComponent.get(GlobalEventBuses.class);

    private final ActivityResultLauncher<Intent> fileSelectedResultLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
        result -> {
            Intent intent = result.getData();
            if (result.getResultCode() == Activity.RESULT_OK && intent != null) {
                prepareSendFileMessage(FileUtil.getUrisFromResult(intent, getContentResolver()));
            }
        });

    private final ActivityResultLauncher<Intent> editContactResultLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
        r -> {
            if (r.getResultCode() == RESULT_OK) {
                if (r.getData() != null && r.getData().getExtras() != null && r.getData().getExtras().get(EditSendContactActivity.RESULT_CONTACT_URI) instanceof Uri) {
                    Uri modifiedVcardUri = (Uri) r.getData().getExtras().get(EditSendContactActivity.RESULT_CONTACT_URI);
                    String caption = (String) r.getData().getExtras().get(EditSendContactActivity.RESULT_CONTACT_NAME);
                    sendFileMessage(new ArrayList<>(Collections.singletonList(modifiedVcardUri)), new ArrayList<>(Collections.singletonList(caption)));
                }
            }
            finish();
        });

    private final ActivityResultLauncher<Intent> drawingResultLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
        result -> {
            if (result.getResultCode() == Activity.RESULT_OK) {
                Intent resultIntent = result.getData();
                if (resultIntent == null) {
                    logger.error("Result intent is null");
                    return;
                }
                MediaItem mediaItem = resultIntent.getParcelableExtra(Intent.EXTRA_STREAM);
                @SuppressWarnings("rawtypes")
                MessageReceiver drawingReceiver = IntentDataUtil.getMessageReceiverFromIntent(MediaAttachActivity.this, resultIntent);
                dependencies.getMessageService().sendMediaAsync(Collections.singletonList(mediaItem), Collections.singletonList(drawingReceiver));
            }
            finish();
        });
    private final ActivityResultLauncher<Unit> contactPermissionLauncher = registerForActivityResult(new ContactPermissionsContract(), isGranted -> {
        if (isGranted) {
            attachContact();
        } else if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.READ_CONTACTS)) {
            // TODO(ANDR-5211): Use rationale as intended
            super.showPermissionRationale(R.string.permission_contacts_required);
        }
    });
    private final ActivityResultLauncher<String> scanQrCodeLauncher = registerForActivityResult(new QRScannerActivity.Contract(), scanResult -> {
        if (scanResult != null) {
            globalEventBuses.getActions().emit(new ActionEvent.QrCodeScanned(scanResult));
            finish();
        }
    });
    private final ActivityResultLauncher<Unit> externalCameraPermissionLauncher = registerForActivityResult(new CameraPermissionContract(), isGranted -> {
        if (isGranted) {
            attachFromExternalCamera();
        } else if (!ActivityCompat.shouldShowRequestPermissionRationale(MediaAttachActivity.this, Manifest.permission.CAMERA)) {
            // TODO(ANDR-5211): Use rationale as intended
            showPermissionRationale(R.string.permission_camera_photo_required);
        }
    });
    private final ActivityResultLauncher<Unit> qrCodeCameraPermissionLauncher = registerForActivityResult(new CameraPermissionContract(), isGranted -> {
        if (isGranted) {
            scanQrCodeLauncher.launch(null);
        } else if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)) {
            // TODO(ANDR-5211): Use rationale as intended
            super.showPermissionRationale(R.string.permission_camera_qr_required);
        }
    });

    /* start setup methods */
    @Override
    protected void initActivity(Bundle savedInstanceState) {
        super.initActivity(savedInstanceState);

        this.handleIntent();

        this.setControlPanelLayout();
        this.setupControlPanelListeners();
        this.setInitialMediaGrid();

        this.handleSavedInstanceState(savedInstanceState);

        this.scrollView.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                rootView.getViewTreeObserver().removeOnGlobalLayoutListener(this);

                // we shortly display an arrow hinting users at more options that are available when scrolling
                // of course, we do this only when some buttons are obscured
                View child = (View) scrollView.getChildAt(0);
                if (child != null) {
                    int childWidth = (child).getWidth();
                    if (scrollView.getWidth() < (childWidth + scrollView.getPaddingLeft() + scrollView.getPaddingRight())) {
                        if (moreArrowView != null) {
                            moreArrowView.setVisibility(View.VISIBLE);
                            moreArrowView.animate()
                                .alpha(0f)
                                .setStartDelay(1500)
                                .setDuration(500)
                                .setListener(new AnimatorListenerAdapter() {
                                    @Override
                                    public void onAnimationEnd(Animator animation) {
                                        moreArrowView.setVisibility(View.GONE);
                                    }
                                });
                        }
                    }
                }
            }
        });
    }

    public void handleIntent() {
        Intent intent = this.getIntent();
        this.messageReceiver = IntentDataUtil.getMessageReceiverFromIntent(this, intent);

        if (this.messageReceiver == null) {
            logger.error("invalid receiver");
            finish();
        }
    }

    public void setControlPanelLayout() {
        ViewStub stub = findViewById(R.id.stub);
        stub.setLayoutResource(R.layout.media_attach_control_panel);
        stub.inflate();

        ViewExtensionsKt.applyDeviceInsetsAsPadding(
            this.findViewById(R.id.actions_container),
            InsetSides.lbr()
        );

        this.controlPanel = findViewById(R.id.control_panel);
        this.sendPanel = findViewById(R.id.send_panel);
        this.attachPanel = findViewById(R.id.attach_options_container);
        this.scrollView = findViewById(R.id.attach_panel);

        // Horizontal buttons in the panel
        this.attachGalleryButton = attachPanel.findViewById(R.id.attach_gallery);
        this.attachLocationButton = attachPanel.findViewById(R.id.attach_location);
        this.attachFileButton = attachPanel.findViewById(R.id.attach_file);
        this.attachQRButton = attachPanel.findViewById(R.id.attach_qr_code);
        this.attachPollButton = attachPanel.findViewById(R.id.attach_poll);
        this.attachContactButton = attachPanel.findViewById(R.id.attach_contact);
        this.attachDrawingButton = attachPanel.findViewById(R.id.attach_drawing);
        this.attachFromExternalCameraButton = attachPanel.findViewById(R.id.attach_system_camera);

        // Send/edit/cancel buttons
        this.sendButton = sendPanel.findViewById(R.id.send);
        this.editButton = sendPanel.findViewById(R.id.edit);
        this.cancelButton = sendPanel.findViewById(R.id.cancel);
        this.selectCounterButton = sendPanel.findViewById(R.id.select_counter_button);

        // Reset click listeners
        this.controlPanel.setOnClickListener(null);
        this.sendPanel.setOnClickListener(null);

        // additional decoration
        this.moreArrowView = findViewById(R.id.more_arrow);
        this.moreArrowView.setOnClickListener(v -> {
            if (scrollView != null) {
                scrollView.smoothScrollTo(65535, 0);
            }
        });

        // If gl es version 3.0 or newer is not supported, we cannot send a location
        var supportedGlEsVersion = DeviceInfo.getSupportedGlEsVersion(this);
        if (supportedGlEsVersion != null && supportedGlEsVersion < 3.0) {
            this.attachLocationButton.setVisibility(View.GONE);
        }

        if (messageReceiver instanceof DistributionListMessageReceiver ||
            (messageReceiver instanceof GroupMessageReceiver && dependencies.getGroupService().isNotesGroup(((GroupMessageReceiver) messageReceiver).getGroup()))) {
            this.attachPollButton.setVisibility(View.GONE);
        }
    }

    private void setupControlPanelListeners() {
        attachGalleryButton.setOnClickListener(this);
        attachLocationButton.setOnClickListener(this);
        attachFileButton.setOnClickListener(this);
        attachQRButton.setOnClickListener(this);
        attachPollButton.setOnClickListener(this);
        attachContactButton.setOnClickListener(this);
        attachDrawingButton.setOnClickListener(this);
        sendButton.setOnClickListener(this);
        editButton.setOnClickListener(this);
        cancelButton.setOnClickListener(this);
        selectCounterButton.setOnClickListener(this);
        attachFromExternalCameraButton.setOnClickListener(this);
    }
    /* end setup methods */

    /* start section action methods */
    @Override
    public void onItemChecked(int count) {
        if (this.selectFromGalleryItem != null) {
            this.selectFromGalleryItem.setVisible(count == 0);
        }

        if (count > 0) {
            if (moreArrowView != null) {
                moreArrowView.setVisibility(View.GONE);
            }

            if (sendPanel.getVisibility() == View.GONE) {
                attachPanel.setVisibility(View.GONE);
                sendPanel.setVisibility(View.VISIBLE);
                // only slide up when previously hidden otherwise animate switch between panels
                if (controlPanel.getTranslationY() != 0) {
                    controlPanel.animate().translationY(0).withEndAction(() ->
                        bottomSheetLayout.setPadding(
                            0,
                            0,
                            0,
                            controlPanel.getHeight() - getResources().getDimensionPixelSize(R.dimen.media_attach_control_panel_shadow_size)));
                } else {
                    AnimationUtil.bubbleAnimate(sendButton, 50);
                    AnimationUtil.bubbleAnimate(selectCounterButton, 50);
                    AnimationUtil.bubbleAnimate(editButton, 75);
                    AnimationUtil.bubbleAnimate(cancelButton, 100);
                    bottomSheetLayout.setPadding(
                        0,
                        0,
                        0,
                        controlPanel.getHeight() - getResources().getDimensionPixelSize(R.dimen.media_attach_control_panel_shadow_size)
                    );
                }
            }

            if (count > SendMediaActivity.MAX_EDITABLE_FILES) {
                editButton.setAlpha(0.2f);
                editButton.setClickable(false);
            } else {
                editButton.setAlpha(1.0f);
                editButton.setClickable(true);
                editButton.setLabelText(R.string.edit_and_send);
            }
            selectCounterButton.setText(String.format(LocaleUtil.getCurrentLocale(), "%d", count));
            selectCounterButton.setContentDescription(getResources().getQuantityString(R.plurals.selection_counter_label, count, count));

        } else if (BottomSheetBehavior.from(bottomSheetLayout).getState() == STATE_EXPANDED) {
            controlPanel.animate().translationY(
                (float) controlPanel.getHeight() - getResources().getDimensionPixelSize(R.dimen.media_attach_control_panel_shadow_size)
            ).withEndAction(() -> {
                sendPanel.setVisibility(View.GONE);
                attachPanel.setVisibility(View.VISIBLE);
            });
            //animate padding change to avoid flicker
            ValueAnimator animator = ValueAnimator.ofInt(bottomSheetLayout.getPaddingBottom(), 0);
            animator.addUpdateListener(valueAnimator -> bottomSheetLayout.setPadding(
                0,
                0,
                0,
                (Integer) valueAnimator.getAnimatedValue()));
            animator.setDuration(300);
            animator.start();
        } else {
            sendPanel.setVisibility(View.GONE);
            attachPanel.setVisibility(View.VISIBLE);
            bottomSheetLayout.setPadding(
                0,
                0,
                0,
                0);
            final int animDelayDiff = 25;
            int animDelay = animDelayDiff;
            if (attachGalleryButton.getVisibility() == View.VISIBLE) {
                AnimationUtil.bubbleAnimate(attachGalleryButton, animDelay);
            }
            AnimationUtil.bubbleAnimate(attachFileButton, animDelay += animDelayDiff);
            if (attachLocationButton.getVisibility() == View.VISIBLE) {
                AnimationUtil.bubbleAnimate(attachLocationButton, animDelay += animDelayDiff);
            }
            if (attachPollButton.getVisibility() == View.VISIBLE) {
                AnimationUtil.bubbleAnimate(attachPollButton, animDelay += animDelayDiff);
            }
            AnimationUtil.bubbleAnimate(attachContactButton, animDelay += animDelayDiff);
            AnimationUtil.bubbleAnimate(attachDrawingButton, animDelay += animDelayDiff);
            AnimationUtil.bubbleAnimate(attachQRButton, animDelay += animDelayDiff);
            AnimationUtil.bubbleAnimate(attachFromExternalCameraButton, animDelay + animDelayDiff);
        }
    }

    @Override
    public void onClick(View v) {
        super.onClick(v);
        final int id = v.getId();
        if (id == R.id.attach_location) {
            launchPlacePicker();
        } else if (id == R.id.attach_file) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || ConfigUtils.requestStoragePermissions(this, null, PERMISSION_REQUEST_ATTACH_FILE)) {
                attachFile();
            }
        } else if (id == R.id.attach_poll) {
            createPoll();
        } else if (id == R.id.attach_qr_code) {
            qrCodeCameraPermissionLauncher.launch(Unit.INSTANCE);
        } else if (id == R.id.attach_contact) {
            contactPermissionLauncher.launch(Unit.INSTANCE);
        } else if (id == R.id.attach_drawing) {
            attachDrawing();
        } else if (id == R.id.edit) {
            if (mediaAttachAdapter != null) {
                onEdit(mediaAttachViewModel.getSelectedMediaUris());
            }
        } else if (id == R.id.send) {
            if (mediaAttachAdapter != null) {
                v.setAlpha(0.3f);
                v.setClickable(false);
                // return last filter to potentially re-use it when attaching more media in compose fragment
                if (mediaAttachViewModel.getLastQueryType() != null) {
                    Intent resultIntent = IntentDataUtil.addLastMediaFilterToIntent(new Intent(),
                        mediaAttachViewModel.getLastQuery(),
                        mediaAttachViewModel.getLastQueryType());
                    setResult(RESULT_OK, resultIntent);
                }
                onSend(mediaAttachViewModel.getSelectedMediaUris());
            }
        } else if (id == R.id.attach_gallery) {
            attachFilesFromGallery();
        } else if (id == R.id.attach_system_camera) {
            externalCameraPermissionLauncher.launch(Unit.INSTANCE);
        }
    }

    /* end section action methods */

    /* start section callback methods */
    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        boolean isPermissionGranted = false;
        for (int i = 0; i < permissions.length; i++) {
            if (grantResults[i] == PackageManager.PERMISSION_GRANTED) {
                isPermissionGranted = true;
                break;
            }
        }

        if (isPermissionGranted) {
            switch (requestCode) {
                case PERMISSION_REQUEST_ATTACH_FILE:
                    attachFile();
                    break;
                case PERMISSION_REQUEST_ATTACH_FROM_GALLERY:
                    if (dependencies.getPreferenceService().isShowImageAttachPreviewsEnabled()) {
                        finish();
                        startActivity(getIntent());
                    } else {
                        attachFilesFromGallery();
                    }
                    break;
                case PERMISSION_REQUEST_ATTACH_STORAGE:
                    finish();
                    startActivity(getIntent());
                    break;
            }
        } else {
            switch (requestCode) {
                case PERMISSION_REQUEST_ATTACH_FROM_GALLERY:
                case PERMISSION_REQUEST_ATTACH_FILE:
                    if (!ActivityCompat.shouldShowRequestPermissionRationale(MediaAttachActivity.this, Manifest.permission.READ_EXTERNAL_STORAGE)) {
                        // TODO(ANDR-5211): Use rationale as intended
                        showPermissionRationale(R.string.permission_storage_required);
                    }
                    break;
                case PERMISSION_REQUEST_ATTACH_STORAGE:
                    showPermissionRationale(R.string.permission_storage_required);
                    break;
            }
        }
    }

    @Override
    protected ActivityResultLauncher<Intent> getFileAttachedResultLauncher() {
        return registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    onEdit(FileUtil.getUrisFromResult(result.getData(), getContentResolver()), false);
                }
            });
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, final Intent intent) {
        super.onActivityResult(requestCode, resultCode, intent);
        if (resultCode == Activity.RESULT_OK) {
            switch (requestCode) {
                case LOCATION_PICKER_INTENT:
                    Location location = IntentDataUtil.getLocation(intent);
                    String poiName = intent.getStringExtra(INTENT_DATA_LOCATION_NAME);
                    sendLocationMessage(location, poiName);
                    break;
                case CONTACT_PICKER_INTENT:
                    editContact(intent.getData());
                    break;
                case RequestCodes.ACTIVITY_ID_CREATE_POLL:
                    finish();
                    break;
                case RequestCodes.ACTIVITY_ID_SEND_MEDIA:
                    // catch last media filter and forward to compose message fragment
                    Intent resultIntent = new Intent();
                    if (intent != null && intent.hasExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_TYPE_QUERY)) {
                        IntentDataUtil.addLastMediaFilterToIntent(resultIntent,
                            intent.getStringExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_SEARCH_QUERY),
                            intent.getIntExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_TYPE_QUERY, -1));
                        setResult(RESULT_OK, resultIntent);
                    }
                    finish();
                    break;
            }
        }
    }

    //Generic Alert Dialog Listeners
    @Override
    public void onYes(@Nullable String tag, @Nullable Object data) {
        if (CONFIRM_TAG_REALLY_SEND_FILE.equals(tag)) {
            dependencies.getPreferenceService().setFileSendInfoShown(true);
            selectFile();
        }
    }

    /* end section callback methods */

    /* start section attachment/sending methods */

    @UiThread
    public void onEdit(final ArrayList<Uri> uriList) {
        onEdit(uriList, false);
    }

    @UiThread
    public void onEdit(final List<Uri> uriList, boolean asFiles) {
        ArrayList<MediaItem> mediaItems = MediaItem.getFromUris(uriList, this, asFiles);
        if (!mediaItems.isEmpty()) {
            var draft = dependencies.getDraftManager().get(messageReceiver.getConversationId());
            if (draft != null) {
                mediaItems.get(0).setCaption(draft.getText());
            }

            Intent intent = IntentDataUtil.addMessageReceiversToIntent(
                new Intent(this, SendMediaActivity.class), new MessageReceiver[]{this.messageReceiver}
            );
            intent.putExtra(SendMediaActivity.EXTRA_MEDIA_ITEMS, mediaItems);
            intent.putExtra(
                AppConstants.INTENT_DATA_TEXT,
                messageReceiver.getDisplayName(dependencies.getPreferenceService().getContactNameFormat())
            );
            // pass on last filter to potentially re-use it when adding more media items
            if (mediaAttachViewModel.getLastQuery() != null) {
                IntentDataUtil.addLastMediaFilterToIntent(intent,
                    mediaAttachViewModel.getLastQuery(),
                    mediaAttachViewModel.getLastQueryType());
            }
            startActivityForResult(intent, RequestCodes.ACTIVITY_ID_SEND_MEDIA);
        } else {
            Toast.makeText(MediaAttachActivity.this, R.string.only_images_or_videos, Toast.LENGTH_LONG).show();
        }
    }

    @UiThread
    public void onSend(final ArrayList<Uri> list) {
        if (!validateSendingPermission()) {
            return;
        }

        List<MediaItem> mediaItems = MediaItem.getFromUris(list, this, false);
        if (!mediaItems.isEmpty()) {
            dependencies.getMessageService().sendMediaAsync(mediaItems, Collections.singletonList(messageReceiver));
            finish();
        }
    }

    private void attachFile() {
        if (!dependencies.getPreferenceService().getFileSendInfoShown()) {
            GenericAlertDialog dialog = GenericAlertDialog.newInstance(R.string.send_as_files,
                R.string.send_as_files_warning,
                R.string.ok,
                R.string.cancel);
            dialog.show(getSupportFragmentManager(), CONFIRM_TAG_REALLY_SEND_FILE);
        } else {
            selectFile();
        }
    }

    private void selectFile() {
        FileUtil.selectFile(this, fileSelectedResultLauncher, new String[]{MimeUtil.MIME_TYPE_ANY}, true, MAX_BLOB_SIZE, null);
    }

    private void attachFromExternalCamera() {
        Intent intent = IntentDataUtil.addMessageReceiversToIntent(
            new Intent(this, SendMediaActivity.class), new MessageReceiver[]{this.messageReceiver}
        );
        intent.putExtra(
            AppConstants.INTENT_DATA_TEXT,
            messageReceiver.getDisplayName(dependencies.getPreferenceService().getContactNameFormat())
        );
        intent.putExtra(AppConstants.INTENT_DATA_PICK_FROM_CAMERA, true);
        intent.putExtra(SendMediaActivity.EXTRA_USE_EXTERNAL_CAMERA, true);
        startActivityForResult(intent, RequestCodes.ACTIVITY_ID_SEND_MEDIA);
    }

    private void createPoll() {
        Intent intent = new Intent(this, PollWizardActivity.class);
        IntentDataUtil.addMessageReceiverToIntent(intent, messageReceiver);
        startActivityForResult(intent, RequestCodes.ACTIVITY_ID_CREATE_POLL);
    }

    private void launchPlacePicker() {
        Intent intent = new Intent(this, LocationPickerActivity.class);
        startActivityForResult(intent, LOCATION_PICKER_INTENT);
    }

    private void attachContact() {
        try {
            Intent intent = new Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI);
            startActivityForResult(intent, CONTACT_PICKER_INTENT);
        } catch (ActivityNotFoundException e) {
            SingleToast.getInstance().showShortText(getString(R.string.no_activity_for_mime_type));
        }
    }

    private void attachDrawing() {
        ServiceManager serviceManager = ServiceManager.get();
        if (serviceManager == null) {
            logger.error("Service manager is null");
            return;
        }

        Intent paintIntent = ImagePaintActivity.getDrawingIntent(this, messageReceiver);
        drawingResultLauncher.launch(paintIntent);
    }

    private void prepareSendFileMessage(final ArrayList<Uri> uriList) {
        Intent intent = IntentDataUtil.addMessageReceiversToIntent(
            new Intent(this, SendMediaActivity.class), new MessageReceiver[]{this.messageReceiver}
        );
        intent.putExtra(SendMediaActivity.EXTRA_MEDIA_ITEMS, MediaItem.getFromUris(uriList, this, true));
        intent.putExtra(
            AppConstants.INTENT_DATA_TEXT,
            messageReceiver.getDisplayName(dependencies.getPreferenceService().getContactNameFormat())
        );
        startActivityForResult(intent, RequestCodes.ACTIVITY_ID_SEND_MEDIA);
    }

    private void sendLocationMessage(final Location location, final String poiName) {
        if (!validateSendingPermission()) {
            return;
        }

        new Thread(() -> LocationMessageSendAction.getInstance()
            .sendLocationMessage(
                new MessageReceiver[]{messageReceiver},
                location,
                poiName,
                new SendAction.ActionHandler() {
                    @Override
                    public void onCompleted() {
                        finish();
                    }
                })).start();
    }

    private void editContact(Uri contactUri) {
        if (!validateSendingPermission()) {
            return;
        }

        Cursor cursor = this.getContentResolver().query(contactUri, null, null, null, null);
        if (cursor != null && cursor.moveToFirst() && cursor.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY) >= 0) {
            @SuppressLint("Range") String lookupKey = cursor.getString(cursor.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY));
            cursor.close();

            controlPanel.setVisibility(View.GONE);

            isEditingContact = true;
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);

            Uri vcardUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, lookupKey);

            Intent editContactIntent = EditSendContactActivity.createIntent(this, vcardUri);

            editContactResultLauncher.launch(editContactIntent);
        } else {
            Toast.makeText(this, R.string.contact_not_found, Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Send file messages of any type
     */
    private void sendFileMessage(final ArrayList<Uri> uriList, final ArrayList<String> captions) {
        if (!validateSendingPermission()) {
            return;
        }

        List<MediaItem> mediaItems = new ArrayList<>(uriList.size());
        for (int i = 0; i < uriList.size(); i++) {
            MediaItem mediaItem = new MediaItem(uriList.get(i), MediaItem.TYPE_FILE);
            if (captions != null) {
                mediaItem.setCaption(captions.get(i));
            }
            mediaItem.setOriginalUri(mediaItem.getUri());
            mediaItems.add(mediaItem);
        }
        dependencies.getMessageService().sendMediaAsync(mediaItems, Collections.singletonList(messageReceiver));
        finish();
    }

    private boolean validateSendingPermission() {
        if (messageReceiver == null) {
            return false;
        }
        @NonNull SendingPermissionValidationResult validationResult = this.messageReceiver.validateSendingPermission();
        if (validationResult.isDenied()) {
            @Nullable Integer errorStringRes = ((SendingPermissionValidationResult.Denied) validationResult).getErrorResId();
            if (errorStringRes != null) {
                RuntimeUtil.runOnUiThread(() -> SingleToast.getInstance().showLongText(getString(errorStringRes)));
            }
            return false;
        }
        return true;
    }
    /* end section sending/attachment methods */

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(R.anim.fast_fade_in, R.anim.fast_fade_out);
    }
}

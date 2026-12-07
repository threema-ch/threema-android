package ch.threema.app.activities;

import static ch.threema.android.ToastKt.showToast;
import static ch.threema.android.UriExtensionsKt.isFileUri;
import static ch.threema.app.adapters.SendMediaPreviewAdapter.VIEW_TYPE_NORMAL;
import static ch.threema.app.preference.service.PreferenceService.IMAGE_SCALE_SEND_AS_FILE;
import static ch.threema.app.preference.service.PreferenceService.VIDEO_SIZE_DEFAULT;
import static ch.threema.app.preference.service.PreferenceService.VIDEO_SIZE_MEDIUM;
import static ch.threema.app.preference.service.PreferenceService.VIDEO_SIZE_ORIGINAL;
import static ch.threema.app.preference.service.PreferenceService.VIDEO_SIZE_SEND_AS_FILE;
import static ch.threema.app.preference.service.PreferenceService.VIDEO_SIZE_SMALL;
import static ch.threema.app.ui.MediaItem.TYPE_IMAGE;
import static ch.threema.app.ui.MediaItem.TYPE_IMAGE_CAM;
import static ch.threema.app.ui.MediaItem.TYPE_VIDEO;
import static ch.threema.app.ui.MediaItem.TYPE_VIDEO_CAM;
import static ch.threema.app.utils.MediaAdapterManagerKt.NOTIFY_ADAPTER;
import static ch.threema.app.utils.MediaAdapterManagerKt.NOTIFY_ALL;
import static ch.threema.app.utils.MediaAdapterManagerKt.NOTIFY_BOTH_ADAPTERS;
import static ch.threema.app.utils.MediaAdapterManagerKt.NOTIFY_PREVIEW_ADAPTER;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Parcelable;
import android.provider.MediaStore;
import android.text.Editable;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewStub;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.UiThread;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.app.ActivityCompat;
import androidx.core.content.IntentCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.MenuCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsAnimationCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.snackbar.BaseTransientBottomBar;
import com.google.android.material.snackbar.Snackbar;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import ch.threema.android.ActivityExtensionsKt;
import ch.threema.android.LifecycleAwareAsyncTask;
import ch.threema.android.ToastDuration;
import ch.threema.android.permissions.CameraPermissionContract;
import ch.threema.app.AppConstants;
import ch.threema.app.R;
import ch.threema.app.ThreemaApplication;
import ch.threema.app.adapters.SendMediaAdapter;
import ch.threema.app.adapters.SendMediaPreviewAdapter;
import ch.threema.app.camera.CameraActivity;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.dialogs.CallbackTextEntryDialog;
import ch.threema.app.dialogs.GenericAlertDialog;
import ch.threema.app.drafts.DraftUpdateTextWatcher;
import ch.threema.app.emojis.EmojiButton;
import ch.threema.app.emojis.EmojiPicker;
import ch.threema.app.mediaattacher.MediaFilterQuery;
import ch.threema.app.mediaattacher.MediaSelectionActivity;
import ch.threema.app.messagereceiver.GroupMessageReceiver;
import ch.threema.app.messagereceiver.MessageReceiver;
import ch.threema.app.services.ActivityService;
import ch.threema.app.preference.service.PreferenceService;
import ch.threema.app.ui.ComposeEditText;
import ch.threema.app.ui.DebouncedOnClickListener;
import ch.threema.app.ui.DebouncedOnMenuItemClickListener;
import ch.threema.app.ui.InsetSides;
import ch.threema.app.ui.MediaItem;
import ch.threema.app.ui.RootViewDeferringInsetsCallback;
import ch.threema.app.ui.SendButton;
import ch.threema.android.textwatchers.SimpleTextWatcher;
import ch.threema.app.ui.SoftKeyboardUtil;
import ch.threema.app.ui.TranslateDeferringInsetsAnimationCallback;
import ch.threema.app.ui.ViewExtensionsKt;
import ch.threema.app.utils.AnimationUtil;
import ch.threema.app.utils.BitmapUtil;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.EditTextUtil;
import ch.threema.app.utils.FileProviderUtil;
import ch.threema.app.utils.IntentDataUtil;
import ch.threema.app.utils.MediaAdapterListener;
import ch.threema.app.utils.MediaAdapterManager;
import ch.threema.app.utils.MimeUtil;
import ch.threema.app.video.VideoTimelineCache;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

import ch.threema.app.messagereceiver.SendingPermissionValidationResult;
import ch.threema.data.datatypes.ConversationCategory;
import ch.threema.data.models.GroupModel;
import ch.threema.domain.protocol.csp.messages.file.FileData;
import kotlin.Unit;

public class SendMediaActivity extends ThreemaLegacyActivity implements
    GenericAlertDialog.DialogClickListener,
    SoftKeyboardUtil.OnSoftKeyboardChangedListener,
    MediaAdapterListener,
    BackPressHandler {
    private static final Logger logger = getThreemaLogger("SendMediaActivity");
    {
        logScreenVisibility(this, logger);
        // Always use night mode for this activity. Note that setting it here avoids the activity being recreated.
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
    }

    private static final String STATE_BIGIMAGE_POS = "bigimage_pos";
    private static final String STATE_ITEMS = "items";
    private static final String STATE_TEMP_FILE = "tempFile";
    private static final String STATE_CAMERA_FILE = "cameraFile";
    private static final String STATE_VIDEO_FILE = "vidFile";

    public static final String EXTRA_MEDIA_ITEMS = "mediaitems";
    public static final String EXTRA_USE_EXTERNAL_CAMERA = "extcam";

    public static final int MAX_EDITABLE_FILES = 256; // Max number of files that can be edited here at once

    private static final String DIALOG_TAG_QUIT_CONFIRM = "qc";
    private static final long IMAGE_ANIMATION_DURATION_MS = 180;

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);

    private MediaAdapterManager mediaAdapterManager;
    private SendMediaAdapter sendMediaAdapter;
    private SendMediaPreviewAdapter sendMediaPreviewAdapter;
    private RecyclerView recyclerView;
    private ViewPager2 viewPager;
    @Nullable
    private ArrayList<MessageReceiver> messageReceivers;
    @Nullable
    private DraftUpdateTextWatcher draftUpdateTextWatcher;
    private SoftKeyboardUtil softKeyboardUtil;
    private File tempFile = null;
    private ComposeEditText captionEditText;
    private LinearLayout activityParentLayout;
    private EmojiPicker emojiPicker;
    private ImageButton cameraButton;
    private String cameraFilePath, videoFilePath;
    private boolean pickFromCamera, hasChanges = false;
    private LinearLayout foregroundContainer;
    private boolean useExternalCamera;
    private MenuItem settingsItem, editFilenameItem;
    private MediaFilterQuery lastMediaFilter;
    private TextView itemCountText;

    private RootViewDeferringInsetsCallback rootInsetsDeferringCallback = null;
    private TranslateDeferringInsetsAnimationCallback keyboardAnimationInsetsCallback = null;

    final ItemTouchHelper.SimpleCallback dragCallback = new ItemTouchHelper.SimpleCallback(ItemTouchHelper.RIGHT | ItemTouchHelper.LEFT, 0) {
        @Override
        public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder, @NonNull RecyclerView.ViewHolder target) {
            int oldPosition = viewHolder.getBindingAdapterPosition();
            int newPosition = target.getBindingAdapterPosition();

            logger.debug("drag item position changed from {} to {}", oldPosition, newPosition);

            mediaAdapterManager.move(oldPosition, newPosition, NOTIFY_PREVIEW_ADAPTER);

            return true;
        }

        @Override
        public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
            return makeMovementFlags(
                viewHolder.getItemViewType() == VIEW_TYPE_NORMAL ? getDragDirs(recyclerView, viewHolder) : 0,
                getSwipeDirs(recyclerView, viewHolder)
            );
        }

        @Override
        public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            // we're not interested in swipes
        }
    };

    private final ActivityResultLauncher<Unit> cameraPermissionLauncher = registerForActivityResult(new CameraPermissionContract(), isGranted -> {
        if (isGranted) {
            launchCamera();
        } else {
            if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)) {
                // TODO(ANDR-5211): Use rationale as intended
                ConfigUtils.showPermissionRationale(this, activityParentLayout, R.string.permission_camera_photo_required);
            }
        }
    });

    @Override
    protected void initActivity(Bundle savedInstanceState) {
        softKeyboardUtil = SoftKeyboardUtil.createAndRegister(this);

        setContentView(R.layout.activity_send_media);
        this.foregroundContainer = findViewById(R.id.foreground_container);
        this.viewPager = findViewById(R.id.view_pager);

        final ActionBar actionBar = getSupportActionBar();
        actionBar.setDisplayHomeAsUpEnabled(true);

        this.activityParentLayout = findViewById(R.id.activity_parent);

        Intent intent = getIntent();
        this.pickFromCamera = intent.getBooleanExtra(AppConstants.INTENT_DATA_PICK_FROM_CAMERA, false);
        this.useExternalCamera = intent.getBooleanExtra(EXTRA_USE_EXTERNAL_CAMERA, false);
        this.messageReceivers = IntentDataUtil.getMessageReceiversFromIntent(intent);
        if (this.messageReceivers == null || this.messageReceivers.isEmpty()) {
            logger.error("No message receivers found");
            finish();
            return;
        }
        // check if we previously filtered media in MediaAttachActivity to reuse the filter when adding additional media items
        this.lastMediaFilter = IntentDataUtil.getLastMediaFilterFromIntent(intent);

        if (this.pickFromCamera && savedInstanceState == null) {
            cameraPermissionLauncher.launch(Unit.INSTANCE);
        }

        final List<MediaItem> initialItems;
        List<MediaItem> elementsFromIntent = intent.getParcelableArrayListExtra(EXTRA_MEDIA_ITEMS);
        // Don't add elements from intent if the activity has been recreated (savedInstanceState != null),
        // because the media items will be restored later from the state
        if (elementsFromIntent != null && savedInstanceState == null) {
            intent.removeExtra(EXTRA_MEDIA_ITEMS);
            initialItems = elementsFromIntent;
        } else {
            initialItems = new ArrayList<>();
        }
        setResult(RESULT_CANCELED);

        boolean allReceiverChatsAreHidden = true;
        final Iterator<MessageReceiver> messageReceiverIterator = messageReceivers.iterator();
        while (messageReceiverIterator.hasNext()) {
            final MessageReceiver messageReceiver = messageReceiverIterator.next();
            final @NonNull SendingPermissionValidationResult validationResult = messageReceiver.validateSendingPermission();

            if (validationResult.isDenied()) {
                messageReceiverIterator.remove();
                @Nullable Integer errorStringRes = ((SendingPermissionValidationResult.Denied) validationResult).getErrorResId();
                if (errorStringRes != null) {
                    showToast(getApplicationContext(), errorStringRes);
                }
                continue;
            }
            if (allReceiverChatsAreHidden && messageReceiver.getConversationCategory() == ConversationCategory.DEFAULT) {
                allReceiverChatsAreHidden = false;
            }
        }

        if (this.messageReceivers.isEmpty()) {
            finish();
            return;
        }

        this.mediaAdapterManager = new MediaAdapterManager(this);

        this.sendMediaAdapter = new SendMediaAdapter(getSupportFragmentManager(), getLifecycle(), mediaAdapterManager, this.viewPager);

        this.sendMediaPreviewAdapter = new SendMediaPreviewAdapter(
            this,
            mediaAdapterManager
        );

        if (savedInstanceState != null) {
            this.cameraFilePath = savedInstanceState.getString(STATE_CAMERA_FILE);
            this.videoFilePath = savedInstanceState.getString(STATE_VIDEO_FILE);
            Uri cropUri = savedInstanceState.getParcelable(STATE_TEMP_FILE);
            if (cropUri != null) {
                this.tempFile = new File(cropUri.getPath());
            }
            initialItems.addAll(savedInstanceState.getParcelableArrayList(STATE_ITEMS));
        }

        itemCountText = findViewById(R.id.item_count);

        this.captionEditText = findViewById(R.id.caption_edittext);
        this.captionEditText.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void onTextChanged(@NonNull CharSequence text, int start, int before, int count) {
                ActivityService.activityUserInteract(SendMediaActivity.this);
            }

            @Override
            public void afterTextChanged(@NonNull Editable editable) {
                MediaItem currentItem = mediaAdapterManager.getCurrentItem();
                if (currentItem != null) {
                    currentItem.setCaption(editable.toString());
                }
            }
        });

        if (messageReceivers != null && messageReceivers.size() == 1 && messageReceivers.get(0) instanceof GroupMessageReceiver) {
            GroupModel groupModel = ((GroupMessageReceiver) messageReceivers.get(0)).getGroupModel();
            if (groupModel != null) {
                captionEditText.enableMentionPopup(
                    this,
                    dependencies.getGroupService(),
                    dependencies.getContactService(),
                    dependencies.getContactModelRepository(),
                    dependencies.getIdentityProvider(),
                    dependencies.getUserService(),
                    dependencies.getPreferenceService(),
                    groupModel,
                    null
                );
            }
            ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.activity_parent), (v, insets) -> {
                if (insets.getSystemWindowInsetBottom() <= insets.getStableInsetBottom()) {
                    captionEditText.dismissMentionPopup();
                }
                return insets;
            });
        }

        TextView recipientText = findViewById(R.id.recipient_text);

        this.cameraButton = findViewById(R.id.camera_button);
        this.cameraButton.setOnClickListener(v -> {
            cameraPermissionLauncher.launch(Unit.INSTANCE);
        });

        this.recyclerView = findViewById(R.id.item_list);
        this.recyclerView.setLayoutManager(new LinearLayoutManager(this, RecyclerView.HORIZONTAL, false));

        this.viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                if (mediaAdapterManager.size() == 0) {
                    return;
                }
                mediaAdapterManager.changePosition(position, NOTIFY_PREVIEW_ADAPTER);
                recyclerView.scrollToPosition(position);
                updateMenu();
                updateCaption();
            }
        });

        ItemTouchHelper itemTouchHelper = new ItemTouchHelper(dragCallback);
        itemTouchHelper.attachToRecyclerView(this.recyclerView);

        EmojiButton emojiButton = findViewById(R.id.emoji_button);

        if (dependencies.getPreferenceService().useDefaultEmojiStyle()) {
            emojiButton.setOnClickListener(v -> showEmojiPicker());

            this.emojiPicker = (EmojiPicker) ((ViewStub) findViewById(R.id.emoji_stub)).inflate();
            this.emojiPicker.init(this, dependencies.getEmojiService(), true);
            emojiButton.attach(this.emojiPicker);
            this.emojiPicker.setEmojiKeyListener(new EmojiPicker.EmojiKeyListener() {
                @Override
                public void onBackspaceClick() {
                    captionEditText.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
                }

                @Override
                public void onEmojiClick(String emojiCodeString) {
                    captionEditText.addEmoji(emojiCodeString);
                }

                @Override
                public void onShowPicker() {
                    showEmojiPicker();
                }
            });

            this.captionEditText.setOnClickListener(v -> {
                closeEmojiPicker();
            });

            this.captionEditText.setOnLongClickListener(v -> {
                closeEmojiPicker();
                return false;
            });

            this.captionEditText.setOnEditorActionListener(
                (v, actionId, event) -> {
                    if ((actionId == EditorInfo.IME_ACTION_SEND) ||
                        (event != null && event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && dependencies.getPreferenceService().isEnterToSend())) {
                        sendMedia();
                        return true;
                    }
                    return false;
                });
            emojiButton.setColorFilter(getResources().getColor(android.R.color.white));
        } else {
            emojiButton.setVisibility(View.GONE);
            this.captionEditText.setPadding(getResources().getDimensionPixelSize(R.dimen.no_emoji_button_padding_left), this.captionEditText.getPaddingTop(), this.captionEditText.getPaddingRight(), this.captionEditText.getPaddingBottom());
        }

        String recipients = getIntent().getStringExtra(AppConstants.INTENT_DATA_TEXT);
        if (!isNullOrEmpty(recipients)) {
            this.captionEditText.setHint(R.string.add_caption_hint);
            this.captionEditText.addTextChangedListener(new SimpleTextWatcher() {
                @Override
                public void afterTextChanged(@NonNull Editable editable) {
                    if (editable.length() == 0) {
                        captionEditText.setHint(R.string.add_caption_hint);
                    }
                }
            });
            recipientText.setText(getString(R.string.send_to, recipients));
        } else {
            findViewById(R.id.recipient_container).setVisibility(View.GONE);
        }

        if (messageReceivers.size() == 1) {
            draftUpdateTextWatcher = new DraftUpdateTextWatcher(
                dependencies.getDraftManager(),
                messageReceivers.get(0).getConversationId(),
                () -> {
                    var mediaItems = mediaAdapterManager.getItems();
                    return !mediaItems.isEmpty() ? mediaItems.get(0).getCaption() : null;
                }
            );
            captionEditText.addTextChangedListener(draftUpdateTextWatcher);
        }

        SendButton sendButton = findViewById(R.id.send_button);
        sendButton.setSend();
        sendButton.setOnClickListener(new DebouncedOnClickListener(500) {
            @Override
            public void onDebouncedClick(View v) {
                logger.info("Send button clicked");
                // avoid duplicates
                v.setEnabled(false);
                AnimationUtil.zoomOutAnimate(v);
                if (emojiPicker != null && emojiPicker.isShown()) {
                    emojiPicker.hide();
                    addAllInsetsToBottomControlsContainer();
                }
                sendMedia();
            }
        });
        sendButton.setEnabled(true);

        final ViewTreeObserver observer = foregroundContainer.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            private boolean appliedSavedInstancePosition = false;

            @Override
            public void onGlobalLayout() {
                if (savedInstanceState != null && !appliedSavedInstancePosition) {
                    mediaAdapterManager.changePositionWhenItemsLoaded(savedInstanceState.getInt(STATE_BIGIMAGE_POS, 0));
                    appliedSavedInstancePosition = true;
                }
                foregroundContainer.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                initUi(foregroundContainer, initialItems);
                recyclerView.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(View v, int left, int top, int right, int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom) {
                        int bottomHeight = SendMediaActivity.this.findViewById(R.id.caption_input_container).getHeight() + recyclerView.getHeight();
                        sendMediaAdapter.setBottomElemHeight(bottomHeight);
                        recyclerView.removeOnLayoutChangeListener(this);
                    }
                });
            }
        });

        if (dependencies.getPreferenceService().useDefaultEmojiStyle() && softKeyboardUtil != null) {
            softKeyboardUtil.addOnSoftKeyboardChangedListener(this);
        }
    }

    @Override
    protected void handleDeviceInsets() {
        super.handleDeviceInsets();

        // Prevent the actual media content from drawing behind system bars or display cutouts
        ViewExtensionsKt.applyDeviceInsetsAsPadding(
            viewPager,
            new InsetSides(false, true, true, true)
        );

        // Preventing the the 2 chips from drawing behind any system bars or display cutouts
        ViewExtensionsKt.applyDeviceInsetsAsPadding(
            findViewById(R.id.bottom_chips_container),
            InsetSides.horizontal()
        );

        final String tag = "send-media-activity";

        // Set inset listener that will effectively apply the final view paddings for the views affected by the keyboard
        rootInsetsDeferringCallback = new RootViewDeferringInsetsCallback(
            tag,
            emojiPicker,
            softKeyboardUtil,
            WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
        );
        final LinearLayout bottomControlsContainer = findViewById(R.id.bottom_controls_container);
        ViewCompat.setWindowInsetsAnimationCallback(bottomControlsContainer, rootInsetsDeferringCallback);
        ViewCompat.setOnApplyWindowInsetsListener(bottomControlsContainer, rootInsetsDeferringCallback);

        // Set inset animation listener to temporarily push up/down the foreground control views while an IME animation is ongoing
        keyboardAnimationInsetsCallback = new TranslateDeferringInsetsAnimationCallback(
            tag,
            foregroundContainer,
            emojiPicker,
            WindowInsetsCompat.Type.systemBars(),
            WindowInsetsCompat.Type.ime(),
            WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE
        );
        ViewCompat.setWindowInsetsAnimationCallback(foregroundContainer, keyboardAnimationInsetsCallback);
    }

    /**
     * If the emoji picker is shown, we have to make sure that no vertical padding insets are applied.
     * The emoji picker has to handle the vertical insets internally.
     * <p>
     * This will remove any vertical padding of {@code bottom_controls_container} while still respecting the horizontal insets.
     */
    private void removeVerticalInsetsFromBottomControlsContainer() {
        final Insets insets = ActivityExtensionsKt.getCurrentInsets(
            this,
            WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
        );
        final LinearLayout bottomControlsContainer = findViewById(R.id.bottom_controls_container);
        bottomControlsContainer.setPadding(insets.left, 0, insets.right, 0);
    }

    private void addAllInsetsToBottomControlsContainer() {
        final Insets insets = ActivityExtensionsKt.getCurrentInsets(
            this,
            WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
        );
        final LinearLayout bottomControlsContainer = findViewById(R.id.bottom_controls_container);
        bottomControlsContainer.setPadding(insets.left, 0, insets.right, insets.bottom);
    }

    private void closeEmojiPicker() {
        if (emojiPicker != null && emojiPicker.isShown()) {
            emojiPicker.hide();
            addAllInsetsToBottomControlsContainer();
        }
    }

    private void showEmojiPicker() {
        if (emojiPicker == null || softKeyboardUtil == null) {
            return;
        }

        if (softKeyboardUtil.isSoftKeyboardOpen() && !emojiPicker.isShown()) {
            if (rootInsetsDeferringCallback != null && keyboardAnimationInsetsCallback != null) {
                rootInsetsDeferringCallback.openingEmojiPicker = true;
                keyboardAnimationInsetsCallback.skipNextAnimation = true;
            }

            softKeyboardUtil.runOnSoftKeyboardClose(() -> {
                if (emojiPicker != null) {
                    emojiPicker.show(softKeyboardUtil.loadStoredSoftKeyboardHeight());
                    removeVerticalInsetsFromBottomControlsContainer();
                }
            });
            captionEditText.post(() -> EditTextUtil.hideSoftKeyboard(captionEditText));
        } else if (emojiPicker.isShown()) {
            if (ConfigUtils.isLandscape(this) && !ConfigUtils.isTabletLayout()) {
                emojiPicker.hide();
                addAllInsetsToBottomControlsContainer();
            } else {
                if (rootInsetsDeferringCallback != null && keyboardAnimationInsetsCallback != null) {
                    rootInsetsDeferringCallback.openingEmojiPicker = true;
                    keyboardAnimationInsetsCallback.skipNextAnimation = true;
                }
                EditTextUtil.focusWindowAndShowSoftKeyboard(captionEditText);
            }
        } else {
            emojiPicker.show(softKeyboardUtil.loadStoredSoftKeyboardHeight());
            removeVerticalInsetsFromBottomControlsContainer();
        }
    }

    private void initUi(LinearLayout foregroundContainer, List<MediaItem> mediaItems) {
        this.recyclerView.setAdapter(this.sendMediaPreviewAdapter);
        this.viewPager.setAdapter(this.sendMediaAdapter);

        // add first image
        if (mediaItems != null && !mediaItems.isEmpty()) {
            addItemsByMediaItem(mediaItems, true);
        }

        if (this.pickFromCamera) {
            if (this.foregroundContainer != null) {
                this.foregroundContainer.postDelayed(() -> foregroundContainer.setVisibility(View.VISIBLE), 500);
            }
        } else {
            this.foregroundContainer.setVisibility(View.VISIBLE);
        }
    }

    private void showSettingsDropDown(final View view, final @NonNull MediaItem mediaItem) {
        Context contextWrapper = new ContextThemeWrapper(this, R.style.Threema_PopupMenuStyle_SendMedia);
        PopupMenu popup = new PopupMenu(contextWrapper, view);

        if (mediaItem.getType() == TYPE_IMAGE) {
            setImageDropdown(popup, mediaItem);
        } else if (mediaItem.getType() == TYPE_VIDEO) {
            setVideoDropdown(popup, mediaItem);
        } else {
            return;
        }

        popup.show();
    }

    private void setImageDropdown(@NonNull PopupMenu popup, @NonNull MediaItem mediaItem) {
        popup.setOnMenuItemClickListener(item -> {
            final @PreferenceService.ImageScale int oldSetting = mediaItem.getImageScale();
            final @PreferenceService.ImageScale int newSetting = item.getOrder();
            mediaItem.setImageScale(newSetting);
            if (oldSetting != newSetting && (oldSetting == IMAGE_SCALE_SEND_AS_FILE || newSetting == IMAGE_SCALE_SEND_AS_FILE)) {
                mediaAdapterManager.updateSendAsFileState(NOTIFY_BOTH_ADAPTERS);
                updateMenu();
            }
            return true;
        });
        popup.inflate(R.menu.view_image_settings);

        if (mediaItem.hasChanges()) {
            popup.getMenu().removeItem(R.id.menu_send_as_file);
        }

        @PreferenceService.ImageScale int currentScale = mediaItem.getImageScale();
        if (currentScale == PreferenceService.IMAGE_SCALE_DEFAULT) {
            currentScale = dependencies.getPreferenceService().getImageScale();
        }

        popup.getMenu().getItem(currentScale).setChecked(true);
    }

    private void setVideoDropdown(@NonNull PopupMenu popup, @NonNull MediaItem mediaItem) {
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.mute_item) {
                toggleMuteVideo();
                return true;
            }

            final @PreferenceService.VideoSize int newVideoSize = getVideoSize(item.getItemId());
            final @PreferenceService.VideoSize int oldVideoSize = mediaItem.getVideoSize();
            if (newVideoSize != VIDEO_SIZE_DEFAULT && oldVideoSize != newVideoSize) {
                mediaItem.setVideoSize(newVideoSize);
                mediaItem.setRenderingType(newVideoSize == VIDEO_SIZE_SEND_AS_FILE ? FileData.RENDERING_DEFAULT : FileData.RENDERING_MEDIA);
                if (oldVideoSize == VIDEO_SIZE_SEND_AS_FILE || newVideoSize == VIDEO_SIZE_SEND_AS_FILE) {
                    mediaAdapterManager.updateSendAsFileState(NOTIFY_BOTH_ADAPTERS);
                    updateMenu();
                }
            }

            return true;
        });
        popup.inflate(R.menu.view_video_settings);
        MenuCompat.setGroupDividerEnabled(popup.getMenu(), true);

        // Remove send as file option if the media item has been modified
        if (mediaItem.hasChanges()) {
            popup.getMenu().removeItem(R.id.menu_video_send_as_file);
        }

        // Set video size item checked
        @PreferenceService.VideoSize int currentSize = mediaItem.getVideoSize();
        if (currentSize == PreferenceService.VIDEO_SIZE_DEFAULT) {
            currentSize = dependencies.getPreferenceService().getVideoSize();
        }
        popup.getMenu().findItem(getMenuItemId(currentSize)).setChecked(true);

        // Update mute option
        if (mediaItem.getVideoSize() == VIDEO_SIZE_SEND_AS_FILE) {
            popup.getMenu().removeItem(R.id.mute_item);
        } else {
            popup.getMenu().findItem(R.id.mute_item).setChecked(mediaItem.isMuted());
        }
    }

    @SuppressLint("UnsupportedChromeOsCameraSystemFeature")
    private void launchCamera() {
        File cameraFile;
        File videoFile;
        try {
            if (useExternalCamera) {
                cameraFile = dependencies.getFileService().createShareableTempFile(".camera", ".jpg");
                videoFile = dependencies.getFileService().createShareableTempFile(".video", ".mp4");
            } else {
                cameraFile = dependencies.getFileService().createTempFile(".camera", ".jpg");
                videoFile = dependencies.getFileService().createTempFile(".video", ".mp4");
            }

            this.cameraFilePath = cameraFile.getCanonicalPath();
            this.videoFilePath = videoFile.getCanonicalPath();
        } catch (IOException e) {
            logger.error("Exception", e);
            finish();
            return;
        }

        final Intent cameraIntent;
        final int requestCode;
        if (!useExternalCamera) {
            // use internal camera
            cameraIntent = CameraActivity.createIntent(this, cameraFilePath, videoFilePath);
            requestCode = RequestCodes.ACTIVITY_ID_PICK_CAMERA_INTERNAL;
        } else {
            // use external camera
            PackageManager packageManager = getPackageManager();
            if (packageManager == null || !(packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA) ||
                packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))) {
                logger.info("No camera found, closing");
                showToast(getApplicationContext(), R.string.no_camera_installed, ToastDuration.LONG);
                finish();
                return;
            }

            cameraIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            cameraIntent.putExtra(MediaStore.EXTRA_OUTPUT, FileProviderUtil.getUriForFile(this, cameraFile));
            cameraIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            requestCode = RequestCodes.ACTIVITY_ID_PICK_CAMERA_EXTERNAL;
        }

        try {
            startActivityForResult(cameraIntent, requestCode);
        } catch (ActivityNotFoundException e) {
            logger.error("Exception", e);
            finish();
        }
    }

    @Override
    public void onPositionChanged() {
        updateMenu();

        updateCaption();

        int newPosition = mediaAdapterManager.getCurrentPosition();
        if (viewPager.getCurrentItem() != newPosition) {
            viewPager.postDelayed(() -> {
                viewPager.setCurrentItem(newPosition, true);
                mediaAdapterManager.update(newPosition, NOTIFY_ADAPTER);
            }, 50);
        }
    }

    @Override
    public void onAddClicked() {
        Intent intent = new Intent(getApplicationContext(), MediaSelectionActivity.class);
        // pass last media filter to open the chooser with the same selection.
        if (lastMediaFilter != null) {
            IntentDataUtil.addLastMediaFilterToIntent(intent, this.lastMediaFilter);
        }
        startActivityForResult(intent, RequestCodes.ACTIVITY_ID_PICK_MEDIA);
    }

    @Override
    public void onAllItemsRemoved() {
        finish();
    }

    @Override
    public void onItemCountChanged(int newSize) {
        itemCountText.setText(getString(R.string.num_items_sected, Integer.toString(newSize)));
    }

    @Override
    public boolean onPrepareOptionsMenu(@NonNull Menu menu) {
        updateMenu();

        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onCreateOptionsMenu(@NonNull Menu menu) {
        getToolbar().setTitle(R.string.send_media);
        getMenuInflater().inflate(R.menu.activity_send_media, menu);

        settingsItem = menu.findItem(R.id.settings);
        settingsItem.setOnMenuItemClickListener(item -> {
            new Handler().post(() -> {
                final View v = findViewById(R.id.settings);
                final MediaItem currentItem = mediaAdapterManager.getCurrentItem();
                if (v != null && currentItem != null) {
                    showSettingsDropDown(v, currentItem);
                }
            });
            return true;
        });

        menu.findItem(R.id.flip).setOnMenuItemClickListener(new DebouncedOnMenuItemClickListener(IMAGE_ANIMATION_DURATION_MS * 2) {
            @Override
            public boolean onDebouncedMenuItemClick(MenuItem item) {
                prepareFlip();
                return true;
            }
        });

        menu.findItem(R.id.rotate).setOnMenuItemClickListener(new DebouncedOnMenuItemClickListener(IMAGE_ANIMATION_DURATION_MS * 2) {
            @Override
            public boolean onDebouncedMenuItemClick(MenuItem item) {
                prepareRotate();
                return true;
            }
        });

        menu.findItem(R.id.crop).setOnMenuItemClickListener(item -> {
            cropImage();
            return true;
        });

        menu.findItem(R.id.edit).setOnMenuItemClickListener(item -> {
            editImage();
            return true;
        });

        editFilenameItem = menu.findItem(R.id.edit_filename);
        editFilenameItem.setOnMenuItemClickListener(item -> {
            editFilename();
            return true;
        });

        return super.onCreateOptionsMenu(menu);
    }

    private void prepareRotate() {
        MediaItem currentItem = mediaAdapterManager.getCurrentItem();
        if (currentItem == null) {
            logger.error("Cannot prepare rotate as current media item is null");
            return;
        }
        int oldRotation = currentItem.getRotation();
        int newRotation = ((oldRotation == 0 ? 360 : oldRotation) - 90) % 360;
        currentItem.setRotation(newRotation);
        mediaAdapterManager.updateCurrent(NOTIFY_BOTH_ADAPTERS);
    }

    private void prepareFlip() {
        MediaItem currentItem = mediaAdapterManager.getCurrentItem();
        if (currentItem == null) {
            logger.error("Cannot prepare flip as current media item is null");
            return;
        }

        currentItem.flip();
        mediaAdapterManager.updateCurrent(NOTIFY_BOTH_ADAPTERS);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            confirmQuit();
        }
        return super.onOptionsItemSelected(item);
    }

    @SuppressLint("StaticFieldLeak")
    private void addItemsByMediaItem(List<MediaItem> incomingMediaItems, boolean prepend) {
        if (!incomingMediaItems.isEmpty()) {
            new LifecycleAwareAsyncTask<Void, List<MediaItem>>() {
                @Override
                protected List<MediaItem> doInBackground(Void params) {
                    List<MediaItem> itemList = new ArrayList<>();

                    for (MediaItem incomingMediaItem : incomingMediaItems) {
                        if (incomingMediaItem.getUri() != null) {
                            if (isDuplicate(mediaAdapterManager.getItems(), incomingMediaItem.getUri())) {
                                continue;
                            }

                            BitmapUtil.ExifOrientation exifOrientation = BitmapUtil.getExifOrientation(getApplicationContext(), incomingMediaItem.getUri());
                            incomingMediaItem.setExifRotation((int) exifOrientation.getRotation());
                            incomingMediaItem.setExifFlip(exifOrientation.getFlip());

                            if (MimeUtil.isVideoFile(incomingMediaItem.getMimeType())) {
                                // do not use automatic resource management on MediaMetadataRetriever
                                MediaMetadataRetriever metaDataRetriever = new MediaMetadataRetriever();
                                try {
                                    metaDataRetriever.setDataSource(ThreemaApplication.getAppContext(), incomingMediaItem.getUri());
                                    incomingMediaItem.setDurationMs(Integer.parseInt(metaDataRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
                                } catch (Exception ignored) {
                                } finally {
                                    try {
                                        metaDataRetriever.release();
                                    } catch (IOException e) {
                                        logger.debug("Failed to release MediaMetadataRetriever");
                                    }
                                }
                            }

                            itemList.add(incomingMediaItem);
                        }
                    }
                    return itemList;
                }

                @Override
                protected void onPostExecute(List<MediaItem> itemList) {
                    if (mediaAdapterManager.size() + itemList.size() > MAX_EDITABLE_FILES) {
                        Snackbar.make((View) recyclerView.getParent(), String.format(getString(R.string.max_images_reached), MAX_EDITABLE_FILES), BaseTransientBottomBar.LENGTH_LONG).show();
                    } else {
                        if (prepend) {
                            mediaAdapterManager.add(itemList, 0, NOTIFY_BOTH_ADAPTERS);
                            updateCaption();
                        } else {
                            mediaAdapterManager.add(itemList, NOTIFY_BOTH_ADAPTERS);
                            mediaAdapterManager.changePosition(mediaAdapterManager.size() - 1, NOTIFY_ALL);
                        }
                        updateMenu();
                    }
                }
            }.execute(this, null);
        }
    }

    @SuppressLint("NewApi")
    @Override
    public void onActivityResult(int requestCode, int resultCode, final Intent intent) {
        if (resultCode == Activity.RESULT_OK) {
            hasChanges = true;
            switch (requestCode) {
                case RequestCodes.ACTIVITY_ID_CROP_IMAGE:
                case RequestCodes.ACTIVITY_ID_PAINT:
                    final Uri uri = requestCode == RequestCodes.ACTIVITY_ID_CROP_IMAGE
                        ? IntentCompat.getParcelableExtra(intent, MediaStore.EXTRA_OUTPUT, Uri.class)
                        : Uri.fromFile(tempFile);
                    mediaAdapterManager.runWhenCurrentItemAvailable((mediaItem) -> {
                        mediaItem.setUri(uri);
                        mediaItem.setRotation(0);
                        mediaItem.setExifRotation(0);
                        mediaItem.setFlip(BitmapUtil.FLIP_NONE);
                        mediaItem.setExifFlip(BitmapUtil.FLIP_NONE);
                        mediaItem.setEdited(true);
                        mediaAdapterManager.updateCurrent(NOTIFY_BOTH_ADAPTERS);
                    });
                    break;
                case RequestCodes.ACTIVITY_ID_PICK_CAMERA_EXTERNAL:
                case RequestCodes.ACTIVITY_ID_PICK_CAMERA_INTERNAL:
                    if (intent != null && intent.getBooleanExtra(CameraActivity.EXTRA_VIDEO_RESULT, false)) {
                        // it's a video file
                        if (!isNullOrEmpty(this.videoFilePath)) {
                            File videoFile = new File(this.videoFilePath);
                            if (videoFile.exists() && videoFile.length() > 0) {
                                final Uri videoUri = Uri.fromFile(videoFile);
                                if (videoUri != null) {
                                    final int position = addItemFromCamera(TYPE_VIDEO_CAM, videoUri, null);
                                    mediaAdapterManager.changePosition(position, NOTIFY_ALL);
                                    break;
                                }
                            }
                        }
                    } else {
                        if (!isNullOrEmpty(this.cameraFilePath)) {
                            final Uri cameraUri = Uri.fromFile(new File(this.cameraFilePath));
                            if (cameraUri != null) {
                                BitmapUtil.ExifOrientation exifOrientation = BitmapUtil.getExifOrientation(this, cameraUri);

                                final int position = addItemFromCamera(MediaItem.TYPE_IMAGE_CAM, cameraUri, exifOrientation);
                                mediaAdapterManager.changePosition(position, NOTIFY_ALL);
                                break;
                            }
                        }
                    }
                    if (mediaAdapterManager.size() <= 0) {
                        finish();
                    }
                    break;
                case RequestCodes.ACTIVITY_ID_PICK_MEDIA:
                    ArrayList<MediaItem> mediaItemsList = intent.getParcelableArrayListExtra(EXTRA_MEDIA_ITEMS);
                    if (mediaItemsList != null) {
                        addItemsByMediaItem(mediaItemsList, false);
                    }
                    // update last media filter used to add media items.
                    this.lastMediaFilter = IntentDataUtil.getLastMediaFilterFromIntent(intent);
                default:
                    break;
            }
        } else {
            if (resultCode != Activity.RESULT_CANCELED) {
                logger.warn("Received result with resultCode={} for requestCode={}", resultCode, requestCode);

                if (requestCode == RequestCodes.ACTIVITY_ID_PICK_CAMERA_INTERNAL || requestCode == RequestCodes.ACTIVITY_ID_PICK_CAMERA_EXTERNAL) {
                    showToast(this, R.string.an_error_occurred);
                }
            }

            if (mediaAdapterManager.size() <= 0) {
                finish();
            }
        }

        super.onActivityResult(requestCode, resultCode, intent);
    }

    @UiThread
    private void sendMedia() {
        if (mediaAdapterManager.size() < 1) {
            return;
        }

        dependencies.getMessageService().sendMediaAsync(mediaAdapterManager.getItems(), messageReceivers, null);

        if (messageReceivers.size() == 1) {
            if (draftUpdateTextWatcher != null) {
                captionEditText.removeTextChangedListener(draftUpdateTextWatcher);
                draftUpdateTextWatcher.stop();
            }
            dependencies.getDraftManager().remove(
                messageReceivers.get(0).getConversationId()
            );
        }

        // return last media filter to chat via intermediate hop through MediaAttachActivity
        if (lastMediaFilter != null) {
            Intent lastMediaSelectionResult = IntentDataUtil.addLastMediaFilterToIntent(new Intent(), this.lastMediaFilter);
            setResult(RESULT_OK, lastMediaSelectionResult);
        } else {
            setResult(RESULT_OK);
        }
        finish();
    }

    @UiThread
    private int addItemFromCamera(int type, @NonNull Uri imageUri, BitmapUtil.ExifOrientation exifOrientation) {
        if (sendMediaPreviewAdapter == null) {
            return 0;
        }

        if (mediaAdapterManager.size() >= MAX_EDITABLE_FILES) {
            Snackbar.make((View) recyclerView.getParent(), String.format(getString(R.string.max_images_reached), MAX_EDITABLE_FILES), BaseTransientBottomBar.LENGTH_LONG).show();
        }

        MediaItem item = new MediaItem(imageUri, type);
        item.setOriginalUri(imageUri);
        if (exifOrientation != null) {
            item.setExifRotation((int) exifOrientation.getRotation());
            item.setExifFlip(exifOrientation.getFlip());
        }

        if (type == TYPE_VIDEO_CAM) {
            item.setMimeType(MimeUtil.MIME_TYPE_VIDEO_MP4);
        } else {
            item.setMimeType(MimeUtil.MIME_TYPE_IMAGE_JPEG);
        }

        if (isFileUri(imageUri)) {
            item.setDeleteAfterUse(true);
        }

        mediaAdapterManager.add(item, NOTIFY_BOTH_ADAPTERS);

        return mediaAdapterManager.size() - 1;
    }

    private void cropImage() {
        MediaItem currentItem = mediaAdapterManager.getCurrentItem();
        if (currentItem == null) {
            logger.error("Cannot crop image as current media item is null");
            return;
        }
        Uri imageUri = currentItem.getUri();

        try {
            tempFile = dependencies.getFileService().createShareableTempFile(".crop", ".png");

            CropImageActivity.CropImageParameters cropImageParameters =
                new CropImageActivity.CropImageParameters(imageUri);
            cropImageParameters.setFlip(currentItem.getFlip());
            cropImageParameters.setRotation(currentItem.getRotation());

            Intent intent = CropImageActivity.createIntent(this, cropImageParameters);
            startActivityForResult(intent, RequestCodes.ACTIVITY_ID_CROP_IMAGE);
            overridePendingTransition(R.anim.medium_fade_in, R.anim.medium_fade_out);
        } catch (IOException e) {
            logger.debug("Unable to create temp file for crop");
        }
    }

    private void editImage() {
        MediaItem currentItem = mediaAdapterManager.getCurrentItem();
        if (currentItem == null) {
            logger.error("Cannot edit image as current media item is null");
            return;
        }

        try {
            tempFile = dependencies.getFileService().createTempFile(".edit", ".png");

            Intent intent = ImagePaintActivity.getImageEditIntent(this, currentItem, tempFile);
            startActivityForResult(intent, RequestCodes.ACTIVITY_ID_PAINT);
            overridePendingTransition(0, R.anim.slow_fade_out);
        } catch (IOException e) {
            logger.debug("Unable to create temp file for edit");
        }
    }

    private void editFilename() {
        final MediaItem currentItem = mediaAdapterManager.getCurrentItem();
        if (currentItem == null) {
            logger.error("Cannot edit filename as current media item is null");
            return;
        }

        CallbackTextEntryDialog.Companion.getInstance(
            getString(R.string.edit_filename),
            currentItem.getFilename(),
            new CallbackTextEntryDialog.OnButtonClickedCallback() {
                @Override
                public void onPositiveClicked(@NonNull String text) {
                    currentItem.setFilename(text);
                    mediaAdapterManager.updateFilename(NOTIFY_ADAPTER);
                }

                @Override
                public void onNegativeClicked() {
                    // Nothing to do
                }
            }).show(getSupportFragmentManager(), "edit_file_name");
    }

    private void toggleMuteVideo() {
        MediaItem currentItem = mediaAdapterManager.getCurrentItem();
        if (currentItem == null) {
            logger.error("Cannot toggle mute as current media item is null");
            return;
        }

        currentItem.setMuted(!currentItem.isMuted());
        mediaAdapterManager.updateMuteState(NOTIFY_BOTH_ADAPTERS);
    }

    private void updateMenu() {
        if (this.cameraButton != null) {
            this.cameraButton.setVisibility(mediaAdapterManager.size() < MAX_EDITABLE_FILES ? View.VISIBLE : View.GONE);
        }

        Menu menu = getToolbar().getMenu();

        if (mediaAdapterManager.size() > 0) {
            MediaItem current = mediaAdapterManager.getCurrentItem();
            if (current == null) {
                logger.error("Cannot update menu as current media item is null");
                return;
            }

            @MediaItem.MediaType int type = current.getType();
            boolean showImageEdit = (type == TYPE_IMAGE || type == TYPE_IMAGE_CAM) && current.getImageScale() != IMAGE_SCALE_SEND_AS_FILE;
            boolean showFilenameEdit = current.sendAsFile();
            boolean showSettings = current.getType() == TYPE_IMAGE || current.getType() == TYPE_VIDEO;

            menu.setGroupVisible(R.id.image_edit_tools, showImageEdit);

            if (editFilenameItem != null) {
                editFilenameItem.setVisible(showFilenameEdit);
            }

            if (settingsItem != null) {
                settingsItem.setVisible(showSettings);
            }
        } else {
            menu.setGroupVisible(R.id.image_edit_tools, false);
        }
    }

    private void updateCaption() {
        if (mediaAdapterManager.size() == 0) {
            return;
        }

        MediaItem currentItem = mediaAdapterManager.getCurrentItem();
        String caption = currentItem != null ? currentItem.getCaption() : null;

        captionEditText.setText(null);

        if (!isNullOrEmpty(caption)) {
            captionEditText.append(caption);
        }
    }

    @Override
    public void handleOnBackPressed() {
        if (emojiPicker != null && emojiPicker.isShown()) {
            emojiPicker.hide();
            addAllInsetsToBottomControlsContainer();
        } else if (captionEditText.isMentionPopupShowing()) {
            captionEditText.dismissMentionPopup();
        } else {
            confirmQuit();
        }
    }

    private void confirmQuit() {
        if (hasChanges || mediaAdapterManager.hasChangedItems()) {
            GenericAlertDialog dialogFragment = GenericAlertDialog.newInstance(
                R.string.discard_changes_title,
                R.string.discard_changes,
                R.string.yes,
                R.string.no);
            dialogFragment.show(getSupportFragmentManager(), DIALOG_TAG_QUIT_CONFIRM);
        } else {
            finish();
        }
    }

    private boolean isDuplicate(List<MediaItem> list, Uri uri) {
        // do not allow the same image twice
        for (int j = 0; j < list.size(); j++) {
            if (list.get(j).getUri().equals(uri) ||
                (list.get(j).getOriginalUri() != null &&
                    Objects.equals(list.get(j).getOriginalUri(), uri))) {
                Snackbar.make((View) recyclerView.getParent(), getString(R.string.item_already_added), BaseTransientBottomBar.LENGTH_LONG).show();
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onDestroy() {
        new Thread(() -> VideoTimelineCache.getInstance().flush()).start();

        if (this.viewPager != null) {
            this.viewPager.setAdapter(null);
        }
        this.sendMediaAdapter = null;

        if (this.recyclerView != null) {
            this.recyclerView.setAdapter(null);
        }
        this.sendMediaPreviewAdapter = null;

        if (draftUpdateTextWatcher != null) {
            draftUpdateTextWatcher.stop();
        }

        super.onDestroy();
    }

    @Override
    public void onYes(@Nullable String tag, @Nullable Object data) {
        finish();
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        outState.putInt(STATE_BIGIMAGE_POS, this.mediaAdapterManager.getCurrentPosition());
        outState.putParcelableArrayList(STATE_ITEMS, (ArrayList<? extends Parcelable>) mediaAdapterManager.getItems());
        outState.putString(STATE_CAMERA_FILE, this.cameraFilePath);
        outState.putString(STATE_VIDEO_FILE, this.videoFilePath);
        if (this.tempFile != null) {
            outState.putParcelable(STATE_TEMP_FILE, Uri.fromFile(this.tempFile));
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onKeyboardShown() {
        if (emojiPicker != null && emojiPicker.isShown()) {
            emojiPicker.onKeyboardShown();
        }
    }

    @PreferenceService.VideoSize
    private int getVideoSize(@IdRes int itemId) {
        if (itemId == R.id.menu_video_size_small) {
            return VIDEO_SIZE_SMALL;
        } else if (itemId == R.id.menu_video_size_medium) {
            return VIDEO_SIZE_MEDIUM;
        } else if (itemId == R.id.menu_video_size_original) {
            return VIDEO_SIZE_ORIGINAL;
        } else if (itemId == R.id.menu_video_send_as_file) {
            return VIDEO_SIZE_SEND_AS_FILE;
        } else {
            return VIDEO_SIZE_DEFAULT;
        }
    }

    @IdRes
    private int getMenuItemId(@PreferenceService.VideoSize int videoSize) {
        switch (videoSize) {
            case VIDEO_SIZE_SMALL:
                return R.id.menu_video_size_small;
            case VIDEO_SIZE_MEDIUM:
                return R.id.menu_video_size_medium;
            case VIDEO_SIZE_ORIGINAL:
                return R.id.menu_video_size_original;
            case VIDEO_SIZE_SEND_AS_FILE:
                return R.id.menu_video_send_as_file;
            case VIDEO_SIZE_DEFAULT:
            default:
                logger.error("No menu item for video size {}", videoSize);
                throw new IllegalArgumentException(String.format("No menu item for video size %d", videoSize));
        }
    }
}

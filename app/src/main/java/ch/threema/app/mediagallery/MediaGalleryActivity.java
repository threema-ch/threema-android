package ch.threema.app.mediagallery;

import static ch.threema.android.StyleAttributeExtensionsKt.getColorFromAttribute;
import static ch.threema.android.ToastKt.showToast;
import static ch.threema.app.utils.RecyclerViewUtil.thumbScrollerPopupStyle;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static org.koin.core.parameter.ParametersHolderKt.parametersOf;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.CompoundButton;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.view.ActionMode;
import androidx.core.content.res.ResourcesCompat;
import androidx.recyclerview.widget.GridLayoutManager;

import com.google.android.material.chip.Chip;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.snackbar.Snackbar;

import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.koin.android.compat.ViewModelCompat;
import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import ch.threema.android.LifecycleAwareAsyncTask;
import ch.threema.android.ToastDuration;
import ch.threema.app.AppConstants;
import ch.threema.app.R;
import ch.threema.app.activities.ComposeMessageActivity;
import ch.threema.app.activities.MediaViewerActivity;
import ch.threema.app.activities.RequestCodes;
import ch.threema.app.activities.ThreemaLegacyActivity;
import ch.threema.app.asynctasks.LoadDecryptedMessageFileAsyncTask;
import ch.threema.app.asynctasks.SaveMediaAsyncTask;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.dialogs.CancelableHorizontalProgressDialog;
import ch.threema.app.dialogs.ExpandableTextEntryDialog;
import ch.threema.app.dialogs.GenericAlertDialog;
import ch.threema.app.dialogs.GenericProgressDialog;
import ch.threema.app.fragments.composemessage.ComposeMessageFragment;
import ch.threema.app.messagereceiver.MessageReceiver;
import ch.threema.app.ui.EmptyRecyclerView;
import ch.threema.app.ui.EmptyView;
import ch.threema.app.ui.InsetSides;
import ch.threema.app.ui.MediaGridItemDecoration;
import ch.threema.app.ui.SpacingValues;
import ch.threema.app.ui.ViewExtensionsKt;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.DialogUtil;
import ch.threema.app.utils.FileProviderUtil;
import ch.threema.app.utils.FileUtil;
import ch.threema.app.utils.IntentDataUtil;
import ch.threema.app.utils.LocaleUtil;
import ch.threema.app.utils.NameUtil;
import ch.threema.app.utils.RuntimeUtil;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.storage.models.MessageModel;
import ch.threema.storage.models.ContactModel;
import ch.threema.storage.models.DistributionListModel;
import ch.threema.storage.models.group.GroupModelOld;
import ch.threema.storage.models.data.MessageContentsType;
import me.zhanghai.android.fastscroll.FastScroller;
import me.zhanghai.android.fastscroll.FastScrollerBuilder;

public class MediaGalleryActivity extends ThreemaLegacyActivity implements
    MediaGalleryAdapter.OnClickItemListener,
    GenericAlertDialog.DialogClickListener,
    ExpandableTextEntryDialog.ExpandableTextEntryDialogClickListener {
    private static final Logger logger = getThreemaLogger("MediaGalleryActivity");
    {
        logScreenVisibility(this, logger);
    }

    private static final String DIALOG_TAG_DECRYPTING_MESSAGES = "dialog_decrypting_messages";

    private MessageReceiver<?> messageReceiver;
    private MediaGalleryAdapter mediaGalleryAdapter;
    private MediaGalleryViewModel viewModel;
    protected GridLayoutManager gridLayoutManager;
    private EmptyRecyclerView recyclerView;
    private EmptyView emptyView;
    protected FastScroller fastScroller;
    private Chip chipContentTypeImage;
    private Chip chipContentTypeGIF;
    private Chip chipContentTypeVideo;
    private Chip chipContentTypeVoiceMessage;
    private Chip chipContentTypeAudio;
    private Chip chipContentTypeFile;
    @Nullable
    private ActionMode actionMode = null;
    @Nullable
    private MessageModel initialMessageModel = null;

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);

    private static final String DELETE_MESSAGES_CONFIRM_TAG = "reallydelete";
    private static final String DIALOG_TAG_DELETING_MEDIA = "dmm";
    private static final int PERMISSION_REQUEST_SAVE_MESSAGE = 88;

    private final OnBackPressedCallback onBackPressedCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            if (actionMode != null) {
                actionMode.finish();
            }
            onBackPressedCallback.setEnabled(false);
        }
    };

    @Override
    protected void handleDeviceInsets() {
        super.handleDeviceInsets();
        ViewExtensionsKt.applyDeviceInsetsAsPadding(
            findViewById(R.id.content_container),
            InsetSides.horizontal()
        );

        ViewExtensionsKt.applyDeviceInsetsAsPadding(
            findViewById(R.id.item_list),
            InsetSides.bottom(),
            SpacingValues.bottom(R.dimen.grid_unit_x2)
        );
    }

    @Override
    protected void initActivity(Bundle savedInstanceState) {
        getOnBackPressedDispatcher().addCallback(this, onBackPressedCallback);
        setContentView(R.layout.activity_media_gallery);

        final @Nullable String title = processIntent(getIntent());
        if (messageReceiver == null) {
            finish();
            return;
        }

        viewModel = ViewModelCompat.getViewModel(
            this,
            MediaGalleryViewModel.class,
            null,
            null,
            () -> parametersOf(messageReceiver)
        );

        ActionBar actionBar = getSupportActionBar();
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setTitle(title);

        chipContentTypeImage = findViewById(R.id.content_type_image);
        chipContentTypeGIF = findViewById(R.id.content_type_gif);
        chipContentTypeVideo = findViewById(R.id.content_type_video);
        chipContentTypeVoiceMessage = findViewById(R.id.content_type_voice_message);
        chipContentTypeAudio = findViewById(R.id.content_type_audio);
        chipContentTypeFile = findViewById(R.id.content_type_file);

        gridLayoutManager = new GridLayoutManager(this, ConfigUtils.isLandscape(this) ? 5 : 3);
        recyclerView = findViewById(R.id.item_list);

        final int borderSize = (int) ((float) getResources().getDimensionPixelSize(R.dimen.grid_spacing) * 1.5F);
        final int cornerRadius = getResources().getDimensionPixelSize(R.dimen.cardview_border_radius);
        final ViewOutlineProvider roundedCornersOutlineProvider = new ViewOutlineProvider() {
            @Override
            public void getOutline(@NonNull View view, @NonNull Outline outline) {
                outline.setRoundRect(borderSize, 0, view.getWidth() - borderSize, view.getHeight() + cornerRadius, cornerRadius);
            }
        };

        recyclerView.setOutlineProvider(roundedCornersOutlineProvider);
        recyclerView.setClipToOutline(true);
        recyclerView.setLayoutManager(gridLayoutManager);
        recyclerView.addItemDecoration(new MediaGridItemDecoration(getResources().getDimensionPixelSize(R.dimen.grid_spacing)));

        emptyView = new EmptyView(this);
        emptyView.setColorsInt(
            getColorFromAttribute(this, android.R.attr.colorBackground),
            getColorFromAttribute(this, R.attr.colorOnBackground)
        );
        emptyView.setup(getString(R.string.no_media_found_generic));
        ((ViewGroup) recyclerView.getParent()).addView(emptyView);
        recyclerView.setEmptyView(emptyView);
        emptyView.setLoading(true);
        mediaGalleryAdapter = new MediaGalleryAdapter(this, this);
        recyclerView.setAdapter(mediaGalleryAdapter);

        if (fastScroller == null) {
            Drawable thumbDrawable = ResourcesCompat.getDrawable(getResources(), R.drawable.ic_thumbscroller, getTheme());
            fastScroller = new FastScrollerBuilder(recyclerView)
                .setThumbDrawable(Objects.requireNonNull(thumbDrawable))
                .setTrackDrawable(Objects.requireNonNull(AppCompatResources.getDrawable(this, R.drawable.fastscroll_track_media)))
                .setPopupStyle(thumbScrollerPopupStyle)
                .setPopupTextProvider((view, position) -> {
                    int firstVisible = gridLayoutManager.findFirstCompletelyVisibleItemPosition();
                    if (firstVisible >= 0) {
                        MessageModel item = mediaGalleryAdapter.getItemAtPosition(firstVisible);
                        if (item != null) {
                            return LocaleUtil.formatDateRelative(item.getCreatedAt());
                        }
                    }
                    return MediaGalleryActivity.this.getString(R.string.unknown);
                })
                .build();
        }

        setObservers();

        if (initialMessageModel != null) {
            recyclerView.post(() -> {
                for (int position = 0; position < mediaGalleryAdapter.getItemCount(); position++) {
                    MessageModel messageModel = mediaGalleryAdapter.getItemAtPosition(position);
                    if (messageModel != null && messageModel.getId() == initialMessageModel.getId()) {
                        gridLayoutManager.scrollToPosition(position);
                        break;
                    }
                }
                initialMessageModel = null;
            });
        }
    }

    private void setObservers() {
        viewModel.getMessages().observe(this, messageModels -> {
            emptyView.setLoading(false);
            mediaGalleryAdapter.setItems(messageModels);
            if (actionMode != null) {
                actionMode.invalidate();
            }
        });

        viewModel.getSelectedContentTypes().observe(this, selectedContentTypes -> {
            setChipCheckedSilently(chipContentTypeImage, MessageContentsType.IMAGE, selectedContentTypes);
            setChipCheckedSilently(chipContentTypeGIF, MessageContentsType.GIF, selectedContentTypes);
            setChipCheckedSilently(chipContentTypeVideo, MessageContentsType.VIDEO, selectedContentTypes);
            setChipCheckedSilently(chipContentTypeVoiceMessage, MessageContentsType.VOICE_MESSAGE, selectedContentTypes);
            setChipCheckedSilently(chipContentTypeAudio, MessageContentsType.AUDIO, selectedContentTypes);
            setChipCheckedSilently(chipContentTypeFile, MessageContentsType.FILE, selectedContentTypes);
        });
    }

    /**
     * We want our ViewModel to hold the source of truth about which chip in the UI is currently checked.
     * Unluckily the Chip-View is very stateful. To prevent a listener-observer-loop we have to temporarily
     * remove the OnCheckedChangeListener before applying new changes to these states from the ViewModel.
     */
    private void setChipCheckedSilently(@NonNull Chip chip, @MessageContentsType int type, @NonNull Set<Integer> selectedContentTypes) {
        chip.setOnCheckedChangeListener(null);
        chip.setChecked(selectedContentTypes.contains(type));
        chip.setOnCheckedChangeListener(onCheckedChangeContentType(type));
    }

    @NonNull
    @Contract(pure = true)
    private CompoundButton.OnCheckedChangeListener onCheckedChangeContentType(@MessageContentsType int contentType) {
        return (buttonView, isChecked) -> {
            viewModel.toggleSelectedContentType(contentType);
        };
    }

    private void showInChat() {
        final @Nullable MessageModel messageModel = mediaGalleryAdapter.getCheckedItemAt(0);
        if (messageModel == null || mediaGalleryAdapter.getCheckedItemsCount() != 1) {
            return;
        }
        final Intent intent = ComposeMessageActivity.createIntentJumpToMessage(this, messageModel);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivityForResult(
            intent,
            RequestCodes.ACTIVITY_ID_COMPOSE_MESSAGE
        );
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
        }
        return true;
    }

    @Nullable
    private String processIntent(@NonNull Intent intent) {
        final @Nullable String actionBarTitle;

        if (intent.hasExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID)) {
            var groupService = dependencies.getGroupService();
            final long groupId = intent.getLongExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, -1L);
            final @Nullable GroupModelOld groupModel = groupService.getById(groupId);
            if (groupModel == null) {
                return null;
            }
            messageReceiver = groupService.createReceiver(groupModel);
            actionBarTitle = groupModel.getName();
        } else if (intent.hasExtra(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID)) {
            final long distributionListId = intent.getLongExtra(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID, -1L);
            var distributionListService = dependencies.getDistributionListService();
            final @Nullable DistributionListModel distributionListModel = distributionListService.getById(distributionListId);
            if (distributionListModel == null) {
                return null;
            }
            try {
                messageReceiver = distributionListService.createReceiver(distributionListModel);
            } catch (Exception e) {
                logger.error("Exception", e);
            }
            actionBarTitle = distributionListModel.getName();
        } else {
            final @Nullable String identity = intent.getStringExtra(AppConstants.INTENT_DATA_CONTACT);
            if (identity == null) {
                return null;
            }
            var contactService = dependencies.getContactService();
            final @Nullable ContactModel contactModel = contactService.getByIdentity(identity);
            if (contactModel == null) {
                return null;
            }
            messageReceiver = contactService.createReceiver(contactModel);
            actionBarTitle = NameUtil.getContactDisplayNameOrNickname(contactModel, true, dependencies.getPreferenceService().getContactNameFormat());
        }

        final String type = IntentDataUtil.getMessageType(intent);
        final int id = IntentDataUtil.getMessageId(intent);
        if (type != null && id != 0) {
            initialMessageModel = dependencies.getMessageService().getMessageModelFromId(id, type);
        }

        return actionBarTitle;
    }

    private void selectAllMessages() {
        if (mediaGalleryAdapter != null) {
            mediaGalleryAdapter.selectAll();
            if (actionMode != null) {
                if (mediaGalleryAdapter.getCheckedItemsCount() == 0) {
                    actionMode.finish();
                    onBackPressedCallback.setEnabled(false);
                } else {
                    actionMode.invalidate();
                }
            }
        }
    }

    private void discardMessages() {
        List<MessageModel> selectedMessages = mediaGalleryAdapter.getCheckedItems();
        GenericAlertDialog dialog = GenericAlertDialog.newInstance(R.string.really_delete_message_title, String.format(getString(R.string.really_delete_media), selectedMessages.size()), R.string.delete_message, R.string.cancel);
        dialog.setData(selectedMessages);
        dialog.show(getSupportFragmentManager(), DELETE_MESSAGES_CONFIRM_TAG);
    }

    private void saveMessages() {
        if (ConfigUtils.requestWriteStoragePermissions(this, null, PERMISSION_REQUEST_SAVE_MESSAGE)) {
            saveSelectedMediaFiles();
            if (actionMode != null) {
                actionMode.finish();
            }
            onBackPressedCallback.setEnabled(false);
        }
    }

    private void saveSelectedMediaFiles() {
        new SaveMediaAsyncTask(dependencies.getFileService(), this, recyclerView, mediaGalleryAdapter.getCheckedItems(), true).execute();
    }

    @Override
    public void onYes(String tag, Object data, String text) {
        List<Uri> uris = (List<Uri>) data;
        dependencies.getMessageService().shareMediaMessages(this,
            new ArrayList<>(mediaGalleryAdapter.getCheckedItems()),
            new ArrayList<>(uris), text);
    }

    @Override
    public void onNo(String tag) {
        // Nothing to do here
    }

    @SuppressLint("StaticFieldLeak")
    private void reallyDiscardMessages(final CopyOnWriteArrayList<MessageModel> selectedMessages) {
        new LifecycleAwareAsyncTask<Void, List<MessageModel>>() {
            boolean cancelled = false;

            @Override
            protected void onPreExecute() {
                if (selectedMessages.size() > 10) {
                    CancelableHorizontalProgressDialog dialog = CancelableHorizontalProgressDialog.newInstance(
                        R.string.deleting_messages,
                        R.string.cancel,
                        selectedMessages.size()
                    );
                    dialog.setOnCancelListener((dialog1, which) -> cancelled = true);
                    dialog.show(getSupportFragmentManager(), DIALOG_TAG_DELETING_MEDIA);
                }
            }

            @Override
            protected List<MessageModel> doInBackground(Void params) {
                int i = 0;
                List<MessageModel> deletedMessages = new ArrayList<>();
                Iterator<MessageModel> checkedItemsIterator = selectedMessages.iterator();
                while (checkedItemsIterator.hasNext() && !cancelled) {
                    final int index = i++;
                    publishProgress(() -> DialogUtil.updateProgress(getSupportFragmentManager(), DIALOG_TAG_DELETING_MEDIA, index + 1));
                    try {
                        final MessageModel messageModel = checkedItemsIterator.next();

                        if (messageModel != null) {
                            deletedMessages.add(messageModel);
                            dependencies.getMessageService().remove(messageModel);
                        }
                    } catch (Exception e) {
                        logger.error("Exception", e);
                    }
                }
                return deletedMessages;
            }

            @Override
            protected void onPostExecute(List<MessageModel> deletedMessages) {
                mediaGalleryAdapter.removeItems(deletedMessages);
                DialogUtil.dismissDialog(getSupportFragmentManager(), DIALOG_TAG_DELETING_MEDIA);
                String text = recyclerView.getContext().getResources().getQuantityString(R.plurals.message_deleted, deletedMessages.size(), deletedMessages.size());
                Snackbar.make(recyclerView, text, Snackbar.LENGTH_LONG).show();
                if (actionMode != null) {
                    actionMode.finish();
                }
            }
        }.execute(this, null);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        final int topmost;
        if (gridLayoutManager != null) {
            topmost = gridLayoutManager.findFirstCompletelyVisibleItemPosition();
        } else {
            topmost = 0;
        }

        super.onConfigurationChanged(newConfig);

        if (recyclerView != null) {
            recyclerView.post(() -> {
                if (gridLayoutManager != null) {
                    gridLayoutManager.setSpanCount(ConfigUtils.isLandscape(MediaGalleryActivity.this) ? 5 : 3);
                    gridLayoutManager.scrollToPosition(topmost);
                }
            });
        }
    }

    private void hideProgressBar(final CircularProgressIndicator progressBar) {
        if (progressBar != null) {
            RuntimeUtil.runOnUiThread(() -> progressBar.setVisibility(View.GONE));
        }
    }

    private void showProgressBar(final CircularProgressIndicator progressBar) {
        if (progressBar != null) {
            RuntimeUtil.runOnUiThread(() -> progressBar.setVisibility(View.VISIBLE));
        }
    }

    public void decryptAndShow(final MessageModel message, final CircularProgressIndicator progressBar) {
        showProgressBar(progressBar);
        var fileService = dependencies.getFileService();
        var appContext = getApplicationContext();
        new LoadDecryptedMessageFileAsyncTask(fileService) {
            @Override
            public void onSuccess(@Nullable File decodedFile) {
                hideProgressBar(progressBar);
                if (decodedFile != null) {
                    dependencies.getMessageService().viewMediaMessage(
                        appContext,
                        message,
                        FileProviderUtil.getUriForFile(appContext, decodedFile)
                    );
                }
            }

            @Override
            public void onError(@NotNull Exception e) {
                hideProgressBar(progressBar);
                logger.error("Failed to load decrypted message file", e);
            }
        }
            .execute(this, message);
    }

    public void showInMediaFragment(final MessageModel m, final View v) {
        Intent intent = new Intent(this, MediaViewerActivity.class);
        IntentDataUtil.append(m, intent);
        intent.putExtra(MediaViewerActivity.EXTRA_ID_IMMEDIATE_PLAY, true);
        intent.putExtra(MediaViewerActivity.EXTRA_ID_REVERSE_ORDER, false);

        final @Nullable Set<Integer> selectedContentTypes = viewModel.getSelectedContentTypes().getValue();
        final @Nullable @MessageContentsType int[] selectedContentTypesArray;
        if (selectedContentTypes != null) {
            selectedContentTypesArray = selectedContentTypes.stream().mapToInt(Integer::intValue).toArray();
        } else {
            selectedContentTypesArray = null;
        }
        intent.putExtra(MediaViewerActivity.EXTRA_FILTER, selectedContentTypesArray);

        startActivityForResult(intent, RequestCodes.ACTIVITY_ID_MEDIA_VIEWER);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (requestCode == PERMISSION_REQUEST_SAVE_MESSAGE) {
                saveSelectedMediaFiles();
            }
        } else {
            if (requestCode == PERMISSION_REQUEST_SAVE_MESSAGE) {
                if (!shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                    // TODO(ANDR-5211): Use rationale as intended
                    ConfigUtils.showPermissionRationale(this, recyclerView, R.string.permission_storage_required);
                }
            }
        }
        if (actionMode != null) {
            actionMode.finish();
        }
    }

    @Override
    public void onYes(@Nullable String tag, @Nullable Object data) {
        reallyDiscardMessages(new CopyOnWriteArrayList<>((ArrayList<MessageModel>) data));
    }

    @Override
    public void onClick(@Nullable MessageModel messageModel, @Nullable View view, int position) {
        if (actionMode != null) {
            logger.info("Message selection toggled");
            mediaGalleryAdapter.toggleChecked(position);
            if (mediaGalleryAdapter.getCheckedItemsCount() > 0) {
                if (actionMode != null) {
                    actionMode.invalidate();
                }
            } else {
                logger.info("Deselected last message");
                actionMode.finish();
            }
        } else {
            if (messageModel != null) {
                if (view != null) {
                    CircularProgressIndicator progressBar = view.findViewById(R.id.progress_decoding);

                    switch (messageModel.getMessageContentsType()) {
                        case MessageContentsType.IMAGE:
                        case MessageContentsType.VIDEO:
                        case MessageContentsType.VOICE_MESSAGE:
                        case MessageContentsType.AUDIO:
                        case MessageContentsType.GIF:
                            showInMediaFragment(messageModel, view);
                            break;
                        case MessageContentsType.FILE:
                            if ((FileUtil.isImageFile(messageModel.getFileData()) || FileUtil.isVideoFile(messageModel.getFileData()) || FileUtil.isAudioFile(messageModel.getFileData()))) {
                                logger.info("Media file clicked, showing");
                                showInMediaFragment(messageModel, view);
                            } else {
                                logger.info("File clicked, opening");
                                decryptAndShow(messageModel, progressBar);
                            }
                            break;
                        default:
                            break;
                    }
                }
            }
        }
    }

    @Override
    public boolean onLongClick(@Nullable MessageModel messageModel, @Nullable View itemView, int position) {
        if (actionMode != null) {
            logger.info("Long pressed message, leaving selection mode");
            actionMode.finish();
            onBackPressedCallback.setEnabled(false);
        }
        mediaGalleryAdapter.toggleChecked(position);
        if (mediaGalleryAdapter.getCheckedItemsCount() > 0) {
            logger.info("Long pressed message, entering selection mode");
            actionMode = startSupportActionMode(new MediaGalleryAction());
            onBackPressedCallback.setEnabled(true);
        }
        return true;
    }

    /**
     * Check that no more than {@link ComposeMessageFragment#MAX_FORWARDABLE_ITEMS} are selected,
     * that all media is downloaded, and that sharing media is allowed.
     *
     * @return true if the items can be shared, false otherwise
     */
    private boolean selectedItemsCanBeShared() {
        if (dependencies.getAppRestrictions().isShareMediaDisabled()) {
            return false;
        }
        if (mediaGalleryAdapter.getCheckedItemsCount() > ComposeMessageFragment.MAX_FORWARDABLE_ITEMS) {
            return false;
        }
        for (MessageModel message : mediaGalleryAdapter.getCheckedItems()) {
            if (!message.isAvailable()) {
                return false;
            }
        }
        return true;
    }

    public class MediaGalleryAction implements ActionMode.Callback {
        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            mode.getMenuInflater().inflate(R.menu.action_media_gallery, menu);
            if (dependencies.getAppRestrictions().isShareMediaDisabled()) {
                menu.findItem(R.id.menu_message_save).setVisible(false);
            }
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            final int checked = mediaGalleryAdapter.getCheckedItemsCount();
            menu.findItem(R.id.menu_show_in_chat).setVisible(checked == 1);
            menu.findItem(R.id.menu_share).setVisible(selectedItemsCanBeShared());

            if (checked > 0) {
                mode.setTitle(Integer.toString(checked));
                return true;
            }
            return false;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            int itemId = item.getItemId();
            if (itemId == R.id.menu_message_discard) {
                logger.info("Discard messages clicked");
                discardMessages();
                return true;
            } else if (itemId == R.id.menu_message_save) {
                logger.info("Save messages clicked");
                saveMessages();
                return true;
            } else if (itemId == R.id.menu_share) {
                logger.info("Share messages clicked");
                shareMessages();
                return true;
            } else if (itemId == R.id.menu_show_in_chat) {
                logger.info("Show in chat clicked");
                showInChat();
                return true;
            } else if (itemId == R.id.menu_select_all) {
                logger.info("Select all clicked");
                selectAllMessages();
                return true;
            }
            return false;
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            mediaGalleryAdapter.clearCheckedItems();
            actionMode = null;
            onBackPressedCallback.setEnabled(false);
        }

        @SuppressLint("StaticFieldLeak")
        private void shareMessages() {
            //noinspection deprecation
            new LifecycleAwareAsyncTask<Void, Void>() {
                @Override
                @Deprecated
                protected void onPreExecute() {
                    GenericProgressDialog.newInstance(R.string.decoding_message, R.string.please_wait).show(getSupportFragmentManager(), DIALOG_TAG_DECRYPTING_MESSAGES);
                }

                @Override
                protected Void doInBackground(Void params) {
                    try {
                        var uris = dependencies.getFileService().decryptMessageFilesForSharing(mediaGalleryAdapter.getCheckedItems());
                        shareMediaMessages(uris);
                    } catch (Exception e) {
                        logger.error("Failed to decrypt files for sharing", e);
                        showToast(MediaGalleryActivity.this, R.string.media_file_not_found, ToastDuration.LONG);
                    }
                    return null;
                }

                @Override
                @Deprecated
                protected void onPostExecute(Void aVoid) {
                    DialogUtil.dismissDialog(getSupportFragmentManager(), DIALOG_TAG_DECRYPTING_MESSAGES);
                }
            }.execute(MediaGalleryActivity.this, null);
        }

        private void shareMediaMessages(List<? extends @NotNull Uri> uris) {
            List<MessageModel> selectedMessages = mediaGalleryAdapter.getCheckedItems();
            if (uris.size() == 1) {
                ExpandableTextEntryDialog alertDialog = ExpandableTextEntryDialog.newInstance(
                    getString(R.string.share_media),
                    R.string.add_caption_hint, selectedMessages.get(0).getCaption(),
                    R.string.label_continue, R.string.cancel, true);
                alertDialog.setData(uris);
                alertDialog.show(getSupportFragmentManager(), null);
            } else {
                dependencies.getMessageService().shareMediaMessages(MediaGalleryActivity.this,
                    new ArrayList<>(selectedMessages),
                    new ArrayList<>(uris), null);
            }
        }
    }
}

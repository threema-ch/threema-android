package ch.threema.app.activities;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Parcelable;
import android.util.SparseArray;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.appbar.AppBarLayout;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.constraintlayout.widget.ConstraintSet;
import androidx.core.app.ActivityCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentStatePagerAdapter;
import androidx.fragment.app.FragmentTransaction;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.viewpager.widget.PagerAdapter;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import ch.threema.app.AppConstants;
import ch.threema.app.R;
import ch.threema.app.asynctasks.SaveMediaAsyncTask;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.dialogs.ExpandableTextEntryDialog;
import ch.threema.app.emojis.EmojiMarkupUtil;
import ch.threema.app.fragments.mediaviews.AudioViewFragment;
import ch.threema.app.fragments.mediaviews.FileViewFragment;
import ch.threema.app.fragments.mediaviews.ImageViewFragment;
import ch.threema.app.fragments.mediaviews.MediaPlayerViewFragment;
import ch.threema.app.fragments.mediaviews.MediaViewFragment;
import ch.threema.app.fragments.mediaviews.VideoViewFragment;
import ch.threema.app.mediagallery.MediaGalleryActivity;
import ch.threema.app.messagereceiver.MessageReceiver;
import ch.threema.app.services.AudioPlayerService;
import ch.threema.app.services.MessageService;
import ch.threema.app.ui.InsetSides;
import ch.threema.app.ui.LockableViewPager;
import ch.threema.app.ui.SpacingValues;
import ch.threema.app.ui.ViewExtensionsKt;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.FileUtil;
import ch.threema.app.utils.IntentDataUtil;
import ch.threema.app.utils.MessageUtil;
import ch.threema.app.utils.MimeUtil;
import ch.threema.app.utils.NameUtil;
import ch.threema.app.utils.RuntimeUtil;
import ch.threema.base.ThreemaException;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.ConversationCategory;
import ch.threema.storage.models.MessageModel;
import ch.threema.storage.models.DistributionListMessageModel;
import ch.threema.storage.models.GroupMessageModel;
import ch.threema.storage.models.MessageType;
import ch.threema.storage.models.data.MessageContentsType;

import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static ch.threema.common.JavaCompat.isNullOrBlank;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

public class MediaViewerActivity extends ThreemaLegacyActivity implements ExpandableTextEntryDialog.ExpandableTextEntryDialogClickListener {

    private static final Logger logger = getThreemaLogger("MediaViewerActivity");
    {
        logScreenVisibility(this, logger);
        // Always use night mode for this activity. Note that setting it here avoids the activity being recreated.
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
    }

    private static final int PERMISSION_REQUEST_SAVE_MESSAGE = 1;
    private static final long LOADING_DELAY = 600;
    public static final int ACTIONBAR_TIMEOUT = 4000;

    public static final String EXTRA_ID_IMMEDIATE_PLAY = "play";
    public static final String EXTRA_ID_REVERSE_ORDER = "reverse";
    public static final String EXTRA_FILTER = "filter";
    public static final String EXTRA_IS_VOICE_MESSAGE = "vm";
    public static final String EXTRA_IS_PRIVATE_CHAT = "is_private_chat";

    private LockableViewPager pager;
    private File currentMediaFile;
    private ActionBar actionBar;
    private AppBarLayout appBarLayout;

    private MessageModel currentMessageModel;
    private MessageReceiver currentReceiver;

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);

    private EmojiMarkupUtil emojiMarkupUtil;

    private List<MessageModel> messageModels;
    private int currentPosition = -1;
    private MediaViewFragment[] fragments;
    private File[] decryptedFileCache;

    private ConstraintLayout captionContainer;
    private TextView caption;
    private final Handler loadingFragmentHandler = new Handler();
    private MenuItem saveMenuItem, shareMenuItem, viewMenuItem;

    private boolean isPrivateChat = false;

    private @Nullable ListenableFuture<MediaController> mediaControllerFuture = null;
    private volatile @Nullable MediaController mediaController = null;

    @Override
    protected void handleDeviceInsets() {
        super.handleDeviceInsets();
        ViewExtensionsKt.applyDeviceInsetsAsMargin(
            findViewById(R.id.caption_container),
            InsetSides.lbr(),
            SpacingValues.horizontal(R.dimen.grid_unit_x2)
        );
    }

    @Override
    protected void initActivity(Bundle savedInstanceState) {
        setContentView(R.layout.activity_media_viewer);
        showSystemUi();

        Intent intent = getIntent();

        final @Nullable String messageType = IntentDataUtil.getMessageType(intent);
        final int messageId = IntentDataUtil.getMessageId(intent);
        if (isNullOrEmpty(messageType) || messageId <= 0) {
            finish();
            return;
        }

        this.emojiMarkupUtil = EmojiMarkupUtil.getInstance();

        appBarLayout = findViewById(R.id.appbar);

        this.actionBar = getSupportActionBar();
        this.actionBar.setDisplayHomeAsUpEnabled(true);
        this.actionBar.setTitle(" ");

        this.captionContainer = findViewById(R.id.caption_container);
        this.caption = findViewById(R.id.caption);

        this.currentMessageModel = IntentDataUtil.getMessageModel(intent, dependencies.getMessageService());
        try {
            this.currentReceiver = dependencies.getMessageService().getMessageReceiver(this.currentMessageModel);
        } catch (ThreemaException e) {
            logger.error("Exception", e);
            finish();
            return;
        }

        if (currentMessageModel == null || currentReceiver == null) {
            finish();
            return;
        }

        this.isPrivateChat = currentReceiver.getConversationCategory() == ConversationCategory.PROTECTED;

        final @MessageContentsType int[] filter = intent.hasExtra(EXTRA_FILTER)
            ? intent.getIntArrayExtra(EXTRA_FILTER)
            : null;

        final @NonNull SessionToken sessionToken = new SessionToken(this, new ComponentName(this, AudioPlayerService.class));
        this.mediaControllerFuture = new MediaController.Builder(this, sessionToken).buildAsync();

        //load all records of receiver to support list pager
        try {
            this.messageModels = this.currentReceiver.loadMessages(new MessageService.MessageFilter() {
                @Override
                public long getPageSize() {
                    return 0;
                }

                @Override
                public Integer getPageReferenceId() {
                    return null;
                }

                @Override
                public boolean withStatusMessages() {
                    return false;
                }

                @Override
                public boolean withUnsaved() {
                    return false;
                }

                @Override
                public boolean onlyUnread() {
                    return false;
                }

                @Override
                public boolean onlyDownloaded() {
                    return true;
                }

                @Override
                public MessageType[] types() {
                    return new MessageType[]{MessageType.FILE};
                }

                @Override
                @MessageContentsType
                public int[] contentTypes() {
                    return filter;
                }

                @Override
                public int[] displayTags() {
                    return null;
                }
            });
        } catch (Exception x) {
            logger.error("Exception", x);
            finish();
            return;
        }

        if (intent.getBooleanExtra(EXTRA_ID_REVERSE_ORDER, false)) {
            // reverse order
            Collections.reverse(messageModels);
            for (int n = messageModels.size() - 1; n >= 0; n--) {
                if (this.messageModels.get(n).getId() == this.currentMessageModel.getId()) {
                    this.currentPosition = n;
                    break;
                }
            }
        } else {
            for (int n = 0; n < this.messageModels.size(); n++) {
                if (this.messageModels.get(n).getId() == this.currentMessageModel.getId()) {
                    this.currentPosition = n;
                    break;
                }
            }
        }

        if (currentPosition == -1) {
            Toast.makeText(this, R.string.media_file_not_found, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        //create array
        this.fragments = new MediaViewFragment[this.messageModels.size()];
        this.decryptedFileCache = new File[this.fragments.length];

        // Instantiate a ViewPager and a PagerAdapter.
        this.pager = findViewById(R.id.pager);
        this.pager.setOnPageChangeListener(new LockableViewPager.OnPageChangeListener() {
            @Override
            public void onPageScrolled(int i, float v, int i2) {
            }

            @Override
            public void onPageSelected(int i) {
                currentFragmentChanged(i);
            }

            @Override
            public void onPageScrollStateChanged(int i) {
            }
        });

        this.attachAdapter();
    }

    private void updateActionBarTitle(@Nullable MessageModel messageModel) {
        String title = NameUtil.getContactDisplayNameOrNickname(
            messageModel,
            dependencies.getContactService(),
            dependencies.getUserService(),
            dependencies.getPreferenceService().getContactNameFormat()
        );

        @Nullable String subtitle = null;
        if (messageModel != null) {
            subtitle = MessageUtil.getDisplayDate(
                this,
                messageModel.getPostedAt(),
                messageModel.isOutbox(),
                messageModel.getModifiedAt(),
                true
            );
        }

        logger.debug("show updateActionBarTitle: '{}' '{}'", title, subtitle);

        if (getToolbar() != null && title != null) {
            getToolbar().setTitle(title);
            getToolbar().setSubtitle(subtitle);
        } else {
            getToolbar().setTitle(null);
        }
    }

    private void updateCaption(@Nullable MessageModel messageModel) {
        String captionText = messageModel != null ? messageModel.getCaption() : null;
        if (!isNullOrEmpty(captionText)) {
            this.caption.setText(emojiMarkupUtil.addMarkup(this, captionText));
        } else {
            this.caption.setText("");
        }
        this.captionContainer.setVisibility(isNullOrEmpty(captionText) ? View.GONE : View.VISIBLE);

        var mimeType = messageModel != null ? messageModel.getFileData().getMimeType() : null;
        captionContainer.setPadding(
            captionContainer.getPaddingLeft(),
            captionContainer.getPaddingTop(),
            captionContainer.getPaddingRight(),
            getResources().getDimensionPixelSize(
                MimeUtil.isVideoFile(mimeType) || MimeUtil.isAudioFile(mimeType)
                    ? R.dimen.media_viewer_caption_border_bottom_for_playable_media
                    : R.dimen.media_viewer_caption_border_bottom
            )
        );
    }

    private void updateMenus() {
        boolean visibility = currentMediaFile != null && !dependencies.getAppRestrictions().isShareMediaDisabled();

        if (saveMenuItem != null) {
            saveMenuItem.setVisible(visibility);
            shareMenuItem.setVisible(visibility);
            viewMenuItem.setVisible(visibility);
        }
    }

    private void hideCurrentFragment() {
        if (this.currentPosition >= 0 && this.currentPosition < this.messageModels.size()) {
            MediaViewFragment f = this.getFragmentByPosition(this.currentPosition);
            if (f != null) {
                f.hide();
            }
        }
    }

    private void currentFragmentChanged(final int index) {
        this.loadingFragmentHandler.removeCallbacksAndMessages(null);
        this.loadingFragmentHandler.postDelayed(
            () -> loadCurrentFrame(index),
            LOADING_DELAY
        );
    }

    private void loadCurrentFrame(int index) {
        this.hideCurrentFragment();

        if (index >= 0 && index < this.messageModels.size()) {
            this.currentPosition = index;
            this.currentMessageModel = this.messageModels.get(this.currentPosition);

            updateActionBarTitle(currentMessageModel);
            updateCaption(currentMessageModel);

            final @Nullable MediaViewFragment currentMediaViewFragment = this.getCurrentFragment();
            for (@Nullable MediaViewFragment mediaViewFragment : fragments) {
                if (mediaViewFragment != null) {
                    mediaViewFragment.setIsCurrentlyInFocus(false);
                }
            }
            if (currentMediaViewFragment != null) {
                currentMediaViewFragment.setIsCurrentlyInFocus(true);
                RuntimeUtil.runOnUiThread(() -> {
                    logger.debug("showUI - loadCurrentFrame");
                    showUi();
                });
                currentMediaViewFragment.showDecrypted();
            }
        }
    }

    @SuppressLint("RestrictedApi")
    @Override
    public boolean onCreateOptionsMenu(@NonNull Menu menu) {
        super.onCreateOptionsMenu(menu);

        getMenuInflater().inflate(R.menu.activity_media_viewer, menu);

        try {
            MenuBuilder menuBuilder = (MenuBuilder) menu;
            menuBuilder.setOptionalIconsVisible(true);
        } catch (Exception ignored) {
        }

        saveMenuItem = menu.findItem(R.id.menu_save);
        shareMenuItem = menu.findItem(R.id.menu_share);
        viewMenuItem = menu.findItem(R.id.menu_view);

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        final int itemId = item.getItemId();
        if (itemId == android.R.id.home) {
            finish();
            return true;
        } else if (itemId == R.id.menu_save) {
            if (ConfigUtils.requestWriteStoragePermissions(this, null, PERMISSION_REQUEST_SAVE_MESSAGE)) {
                saveMedia();
            }
            return true;
        } else if (itemId == R.id.menu_view) {
            viewMediaInGallery();
            return true;
        } else if (itemId == R.id.menu_share) {
            shareMedia();
            return true;
        } else if (itemId == R.id.menu_gallery) {
            showGallery();
            return true;
        } else if (itemId == R.id.menu_show_in_chat) {
            showInChat(this.currentMessageModel);
            return true;
        } else {
            return super.onOptionsItemSelected(item);
        }
    }

    private void saveMedia() {
        MessageModel messageModel = this.getCurrentMessageModel();
        if (messageModel != null) {
            if (currentMediaFile == null) {
                logger.warn("Failed to save media, current file was null");
                Toast.makeText(this, R.string.media_file_not_found, Toast.LENGTH_LONG).show();
            } else {
                new SaveMediaAsyncTask(dependencies.getFileService(), this, null, Collections.singletonList(messageModel), true).execute();
            }
        }
    }

    private void shareMedia() {
        final MessageModel messageModel = this.getCurrentMessageModel();
        if (messageModel != null) {
            final ExpandableTextEntryDialog alertDialog = ExpandableTextEntryDialog.newInstance(
                getString(R.string.share_media),
                R.string.add_caption_hint, messageModel.getCaption(),
                R.string.next, R.string.cancel, true);
            alertDialog.setData(messageModel);
            alertDialog.show(getSupportFragmentManager(), null);
        } else {
            logger.error("shareMedia: messageModel is null");
        }
    }

    @Override
    public void onYes(String tag, Object data, String text) {
        MessageModel messageModel = (MessageModel) data;
        if (messageModel == null) {
            logger.error("Failed to share media file, message was null");
            return;
        }
        if (currentMediaFile == null) {
            logger.error("Failed to share media file, currentMediaFile was null");
            return;
        }
        Uri shareUri = dependencies.getFileService().copyDecryptedMessageFileToShareDirectory(messageModel, currentMediaFile);
        dependencies.getMessageService().shareMediaMessages(this,
            new ArrayList<>(Collections.singletonList(messageModel)),
            new ArrayList<>(Collections.singletonList(shareUri)), text);
    }

    @Override
    public void onNo(String tag) {
    }

    public void viewMediaInGallery() {
        MessageModel messageModel = this.getCurrentMessageModel();
        if (messageModel == null) {
            logger.error("Failed to view media message, message was null");
            return;
        }
        if (currentMediaFile == null) {
            logger.error("Failed to view media message, currentMediaFile was null");
            return;
        }
        Uri shareUri = dependencies.getFileService().copyDecryptedMessageFileToShareDirectory(messageModel, currentMediaFile);
        dependencies.getMessageService().viewMediaMessage(this, messageModel, shareUri);
    }

    private void showGallery() {
        MessageModel messageModel = this.getCurrentMessageModel();
        if (messageModel != null) {
            Intent mediaGalleryIntent = new Intent(this, MediaGalleryActivity.class);
            mediaGalleryIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            switch (this.currentReceiver.getType()) {
                case MessageReceiver.Type_CONTACT:
                    mediaGalleryIntent.putExtra(AppConstants.INTENT_DATA_CONTACT, messageModel.getIdentity());
                    break;
                case MessageReceiver.Type_GROUP:
                    mediaGalleryIntent.putExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, (long) ((GroupMessageModel) messageModel).getGroupId());
                    break;
                case MessageReceiver.Type_DISTRIBUTION_LIST:
                    mediaGalleryIntent.putExtra(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID, ((DistributionListMessageModel) messageModel).getDistributionListId());
                    break;
            }
            IntentDataUtil.append(messageModel, mediaGalleryIntent);
            startActivity(mediaGalleryIntent);
            finish();
        }
    }

    private void showInChat(@Nullable MessageModel messageModel) {
        if (messageModel == null) {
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

    private void hideSystemUi() {
        logger.debug("hideSystemUi");
        if (getWindow() != null) {
            if (!isDestroyed()) {
                getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION // hide nav bar
                        | View.SYSTEM_UI_FLAG_FULLSCREEN // hide status bar
                        | View.SYSTEM_UI_FLAG_IMMERSIVE);
            } else {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LOW_PROFILE);
            }
        }
    }

    private void showSystemUi() {
        logger.debug("showSystemUi");
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    public void hideUi() {
        hideSystemUi();
        actionBar.hide();
        if (this.captionContainer != null) {
            this.captionContainer.setVisibility(View.GONE);
        }
        if (appBarLayout != null) {
            findViewById(R.id.appbar).setVisibility(View.GONE);
        }
    }

    public void showUi() {
        logger.debug("showUI");

        showSystemUi();
        actionBar.show();
        if (this.captionContainer != null && !isNullOrBlank(caption.getText())) {
            this.captionContainer.setVisibility(View.VISIBLE);
        }
        if (appBarLayout != null) {
            findViewById(R.id.appbar).setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        // fixes https://code.google.com/p/android/issues/detail?id=19917
        super.onSaveInstanceState(outState);
        if (outState.isEmpty()) {
            outState.putBoolean("bug:fix", true);
        }
    }

    private MessageModel getCurrentMessageModel() {
        if (this.messageModels != null && this.currentPosition >= 0 && this.currentPosition < this.messageModels.size()) {
            return this.messageModels.get(this.currentPosition);
        }
        return null;
    }

    private MediaViewFragment getCurrentFragment() {
        return this.getFragmentByPosition(this.currentPosition);
    }

    private MediaViewFragment getFragmentByPosition(int position) {
        if (this.fragments != null && position >= 0 && position < this.fragments.length) {
            return this.fragments[position];
        }
        return null;
    }

    private void attachAdapter() {
        PagerAdapter pageAdapter = new ScreenSlidePagerAdapter(this, getSupportFragmentManager());
        this.pager.setAdapter(pageAdapter);
        this.pager.setCurrentItem(this.currentPosition);

        currentFragmentChanged(this.currentPosition);
    }

    @Override
    protected void onDestroy() {
        final @Nullable MediaController audioMediaController = this.mediaController;
        if (audioMediaController != null) {
            audioMediaController.stop();
            audioMediaController.clearMediaItems();
            audioMediaController.release();
        }
        if (mediaControllerFuture != null) {
            MediaController.releaseFuture(mediaControllerFuture);
        }

        //cleanup file cache
        loadingFragmentHandler.removeCallbacksAndMessages(null);

        if (decryptedFileCache != null) {
            for (int n = 0; n < this.decryptedFileCache.length; n++) {
                if (this.decryptedFileCache[n] != null && this.decryptedFileCache[n].exists()) {
                    FileUtil.deleteFileOrWarn(this.decryptedFileCache[n], "MediaViewerCache", logger);
                    this.decryptedFileCache[n] = null;
                }
            }
        }
        super.onDestroy();
    }

    @Nullable
    public MessageModel getMessageModel(int position) {
        try {
            return messageModels.get(position);
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    public File[] getDecryptedFileCache() {
        return this.decryptedFileCache;
    }

    /**
     * Provides the {@code MediaController} after it was bound to the {@code AudioPlayerService}.
     * If the {@code MediaController} failed to create or bind, {@code null} will be passed to {@code mediaControllerConsumer}.
     *
     * @see MediaViewerActivity#getAudioMediaController()
     * @see AudioPlayerService#onGetSession
     */
    public void awaitAudioMediaController(@NonNull Consumer<MediaController> mediaControllerConsumer) {
        if (mediaControllerFuture == null) {
            mediaControllerConsumer.accept(null);
            return;
        }
        if (mediaController != null) {
            mediaControllerConsumer.accept(mediaController);
            return;
        }
        mediaControllerFuture.addListener(
            () -> {
                try {
                    mediaController = mediaControllerFuture.get();
                } catch (InterruptedException e) {
                    logger.error("Media Controller interrupted exception", e);
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    logger.error("Media Controller exception", e);
                } finally {
                    mediaControllerConsumer.accept(mediaController);
                }
            },
            MoreExecutors.directExecutor()
        );
    }

    /**
     * @return The {@code MediaController} that is currently bound to {@code AudioPlayerService} or null.
     * @see MediaViewerActivity#awaitAudioMediaController
     */
    @Nullable
    public MediaController getAudioMediaController() {
        return this.mediaController;
    }

    /**
     * Page Adapter that instantiates ImageViewFragments
     */
    public static class ScreenSlidePagerAdapter extends FragmentStatePagerAdapter {

        private final MediaViewerActivity mediaViewerActivity;
        private final FragmentManager fragmentManager;
        private final SparseArray<Fragment> fragments;
        private FragmentTransaction curTransaction;

        public ScreenSlidePagerAdapter(MediaViewerActivity mediaViewerActivity, FragmentManager fm) {
            super(fm, BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT);
            this.mediaViewerActivity = mediaViewerActivity;
            fragmentManager = fm;
            fragments = new SparseArray<>();
        }

        @NonNull
        @SuppressLint("CommitTransaction")
        @Override
        public Object instantiateItem(@NonNull ViewGroup container, int position) {
            Fragment fragment = getItem(position);
            if (curTransaction == null) {
                curTransaction = fragmentManager.beginTransaction();
            }
            curTransaction.add(container.getId(), fragment, "fragment:" + position);
            fragments.put(position, fragment);
            return fragment;
        }

        @Override
        public boolean isViewFromObject(@NonNull View view, @NonNull Object fragment) {
            return ((Fragment) fragment).getView() == view;
        }

        @NonNull
        @Override
        public Fragment getItem(final int position) {
            logger.debug("getItem {}", position);

            if (mediaViewerActivity.fragments[position] == null) {
                final MessageModel messageModel = mediaViewerActivity.messageModels.get(position);
                MediaViewFragment mediaViewFragment;
                Bundle args = new Bundle();

                // check if caller wants the item to be played immediately
                final Intent intent = mediaViewerActivity.getIntent();
                if (intent.getExtras() != null && intent.getExtras().getBoolean(EXTRA_ID_IMMEDIATE_PLAY, false)) {
                    args.putBoolean(EXTRA_ID_IMMEDIATE_PLAY, true);
                    intent.removeExtra(EXTRA_ID_IMMEDIATE_PLAY);
                }

                String mimeType = messageModel.getFileData().getMimeType();
                if (MimeUtil.isSupportedImageFile(mimeType)) {
                    mediaViewFragment = new ImageViewFragment();
                } else if (MimeUtil.isVideoFile(mimeType)) {
                    mediaViewFragment = new VideoViewFragment();
                } else if (MimeUtil.isAudioFile(mimeType)) {
                    if (MimeUtil.isMidiFile(mimeType) || MimeUtil.isFlacFile(mimeType)) {
                        mediaViewFragment = new MediaPlayerViewFragment();
                    } else {
                        args.putBoolean(EXTRA_IS_VOICE_MESSAGE, messageModel.getMessageContentsType() == MessageContentsType.VOICE_MESSAGE);
                        args.putBoolean(EXTRA_IS_PRIVATE_CHAT, mediaViewerActivity.isPrivateChat);
                        mediaViewFragment = new AudioViewFragment();
                    }
                } else {
                    mediaViewFragment = new FileViewFragment();
                }

                args.putInt("position", position);
                mediaViewFragment.setArguments(args);

                mediaViewFragment.setOnImageLoaded(new MediaViewFragment.OnMediaLoadListener() {
                    @Override
                    public void decrypted(boolean success) {
                        if (!success) {
                            mediaViewerActivity.currentMediaFile = null;
                            mediaViewerActivity.updateMenus();
                        }
                    }

                    @Override
                    public void loaded(File file) {
                        mediaViewerActivity.currentMediaFile = file;
                        mediaViewerActivity.updateMenus();
                    }

                    @Override
                    public void thumbnailLoaded(Drawable bitmap) {
                        //do nothing!
                    }
                });
                mediaViewerActivity.fragments[position] = mediaViewFragment;
            }

            return mediaViewerActivity.fragments[position];
        }

        @SuppressLint("CommitTransaction")
        @Override
        public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
            logger.debug("destroyItem {}", position);

            if (curTransaction == null) {
                curTransaction = fragmentManager.beginTransaction();
            }
            curTransaction.detach(fragments.get(position));
            fragments.remove(position);

            if (position >= 0 && position < mediaViewerActivity.fragments.length) {
                if (mediaViewerActivity.fragments[position] != null) {
                    //free memory
                    mediaViewerActivity.fragments[position].destroy();

                    //remove from array
                    mediaViewerActivity.fragments[position] = null;
                }
            }
        }

        @Override
        public void finishUpdate(@NonNull ViewGroup container) {
            if (curTransaction != null) {
                curTransaction.commitAllowingStateLoss();
                curTransaction = null;
                fragmentManager.executePendingTransactions();
            }
        }

        @Override
        public int getCount() {
            return mediaViewerActivity.messageModels.size();
        }

        @Override
        public Parcelable saveState() {
            // fix TransactionTooLargeException
            Bundle bundle = (Bundle) super.saveState();
            if (bundle != null) {
                bundle.putParcelableArray("states", null);
            }
            return bundle;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_SAVE_MESSAGE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                saveMedia();
            } else {
                if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.READ_EXTERNAL_STORAGE)) {
                    // TODO(ANDR-5211): Use rationale as intended
                    ConfigUtils.showPermissionRationale(this, findViewById(R.id.pager), R.string.permission_storage_required);
                }
            }
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        ConfigUtils.adjustToolbar(this, getToolbar());

        if (captionContainer != null) {
            ConstraintSet constraintSet = new ConstraintSet();
            constraintSet.clone(captionContainer);
            constraintSet.constrainMaxHeight(
                R.id.caption_card,
                getResources().getDimensionPixelSize(R.dimen.media_viewer_caption_max_height)
            );
            constraintSet.applyTo(captionContainer);
        }
    }
}

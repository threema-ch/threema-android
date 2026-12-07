package ch.threema.app.backuprestore.csv;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.StrictMode;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.widget.Toast;

import net.lingala.zip4j.model.FileHeader;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.UnknownHostException;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import ch.threema.app.BuildConfig;
import ch.threema.app.BuildFlavor;
import ch.threema.app.GlobalAppState;
import ch.threema.app.R;
import ch.threema.app.activities.CloseAppActivity;
import ch.threema.app.backuprestore.LegacyMessageBodyTransformer;
import ch.threema.app.notifications.NotificationRequestCodes;
import ch.threema.app.profilepicture.CheckedProfilePicture;
import ch.threema.app.profilepicture.ProfilePicture;
import ch.threema.app.profilepicture.RawProfilePicture;
import ch.threema.app.utils.AppRestarter;
import ch.threema.data.IdentityProvider;
import ch.threema.app.usecases.OverrideOneTimeHintsUseCase;
import ch.threema.app.home.HomeActivity;
import ch.threema.app.backuprestore.MessageIdCache;
import ch.threema.app.backuprestore.ZipFileWrapper;
import ch.threema.app.emojis.EmojiUtil;
import ch.threema.app.exceptions.RestoreCanceledException;
import ch.threema.app.notifications.NotificationChannels;
import ch.threema.app.services.ContactService;
import ch.threema.app.services.ConversationService;
import ch.threema.app.services.FileService;
import ch.threema.app.preference.service.PreferenceService;
import ch.threema.app.services.UserService;
import ch.threema.app.utils.BackupUtils;
import ch.threema.app.utils.CSVReader;
import ch.threema.app.utils.CSVRow;
import ch.threema.app.utils.Counter;
import ch.threema.app.utils.MimeUtil;
import ch.threema.app.utils.ResettableInputStream;
import ch.threema.app.utils.ElapsedTimeFormatter;
import ch.threema.app.utils.ThrowingConsumer;
import ch.threema.base.ThreemaException;
import ch.threema.base.crypto.NonceFactory;
import ch.threema.base.crypto.NonceScope;

import static ch.threema.android.PendingIntentExtensionsKt.getPendingIntentForActivity;
import static ch.threema.android.PendingIntentExtensionsKt.getPendingIntentForForegroundService;
import static ch.threema.android.PendingIntentExtensionsKt.getPendingIntentForService;
import static ch.threema.app.notifications.NotificationIDs.RESTORE_COMPLETION_NOTIFICATION_ID;
import static ch.threema.app.notifications.NotificationIDs.RESTORE_NOTIFICATION_ID;
import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.AvailabilityStatus;
import ch.threema.data.datatypes.ConversationCategory;
import ch.threema.data.datatypes.ConversationSpamReportingState;
import ch.threema.data.datatypes.ConversationVisibility;
import ch.threema.data.datatypes.GroupIdentity;
import ch.threema.data.datatypes.IdColor;
import ch.threema.data.datatypes.PredefinedContact;
import ch.threema.data.models.ContactModelData;
import ch.threema.data.models.GroupModel;
import ch.threema.data.models.GroupModelData;
import ch.threema.data.datatypes.ContactCreateReason;
import ch.threema.data.repositories.ContactModelRepository;
import ch.threema.data.repositories.EmojiReactionsRepository;
import ch.threema.data.repositories.GroupModelRepository;
import ch.threema.data.storage.DbEmojiReaction;
import ch.threema.domain.models.AcquaintanceLevel;
import ch.threema.domain.models.ContactSyncState;
import ch.threema.domain.models.GroupId;
import ch.threema.domain.models.IdentityState;
import ch.threema.domain.models.IdentityType;
import ch.threema.domain.models.MessageId;
import ch.threema.domain.models.ReadReceiptPolicy;
import ch.threema.domain.models.TypingIndicatorPolicy;
import ch.threema.domain.models.UserState;
import ch.threema.domain.models.VerificationLevel;
import ch.threema.domain.models.WorkVerificationLevel;
import ch.threema.domain.protocol.csp.ProtocolDefines;
import ch.threema.localcrypto.MasterKeyManager;
import ch.threema.storage.factories.ContactModelFactory;
import ch.threema.storage.factories.DistributionListMemberModelFactory;
import ch.threema.storage.factories.DistributionListMessageModelFactory;
import ch.threema.storage.factories.DistributionListModelFactory;
import ch.threema.storage.factories.GroupMemberModelFactory;
import ch.threema.storage.factories.GroupMessageModelFactory;
import ch.threema.storage.factories.GroupModelFactory;
import ch.threema.storage.factories.ContactMessageModelFactory;
import ch.threema.storage.factories.GroupPollModelFactory;
import ch.threema.storage.factories.IdentityPollModelFactory;
import ch.threema.storage.factories.IncomingGroupSyncRequestLogModelFactory;
import ch.threema.storage.factories.OutgoingGroupSyncRequestLogModelFactory;
import ch.threema.storage.factories.PollChoiceModelFactory;
import ch.threema.storage.factories.PollModelFactory;
import ch.threema.storage.factories.PollVoteModelFactory;
import ch.threema.storage.models.MessageModel;
import ch.threema.storage.models.ContactModel;
import ch.threema.storage.models.DistributionListMemberModel;
import ch.threema.storage.models.DistributionListMessageModel;
import ch.threema.storage.models.DistributionListModel;
import ch.threema.storage.models.GroupMessageModel;
import ch.threema.storage.models.group.GroupModelOld;
import ch.threema.storage.models.ContactMessageModel;
import ch.threema.storage.models.MessageState;
import ch.threema.storage.models.MessageType;
import ch.threema.storage.models.poll.PollChoiceModel;
import ch.threema.storage.models.poll.PollModel;
import ch.threema.storage.models.poll.PollVoteModel;
import ch.threema.storage.models.poll.GroupPollModel;
import ch.threema.storage.models.poll.IdentityPollModel;
import ch.threema.storage.models.poll.LinkPollModel;
import ch.threema.storage.models.data.MessageContentsType;
import ch.threema.storage.models.data.media.PollDataModel;
import ch.threema.storage.models.data.media.FileDataModel;

import static android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
import static ch.threema.common.JavaCompat.hexToByteArray;
import static ch.threema.common.JavaCompat.inputStreamToString;
import static ch.threema.common.JavaCompat.isNullOrEmpty;
import static ch.threema.common.JsonExtensionsKt.parseJsonObjectAsStringMap;

public class RestoreService extends Service implements ComponentCallbacks2 {
    private static final Logger logger = getThreemaLogger("RestoreService");

    public static final String RESTORE_PROGRESS_INTENT = "restore_progress_intent";
    public static final String RESTORE_PROGRESS = "restore_progress";
    public static final String RESTORE_PROGRESS_STEPS = "restore_progress_steps";
    public static final String RESTORE_PROGRESS_MESSAGE = "restore_progress_message";
    public static final String RESTORE_PROGRESS_ERROR_MESSAGE = "restore_progress_error_message";

    public static final String EXTRA_RESTORE_BACKUP_FILE = "file";
    public static final String EXTRA_RESTORE_BACKUP_PASSWORD = "pwd";
    private static final int MAX_THUMBNAIL_SIZE_BYTES = 5 * 1024 * 1024; // do not restore thumbnails that are bigger than 5 MB

    private static final int FG_SERVICE_TYPE = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ? FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0;

    @Nullable
    private Thread restoreThread;

    private PowerManager.WakeLock wakeLock;
    private NotificationManagerCompat notificationManagerCompat;
    private ActivityManager activityManager;

    private final @NonNull ContactService contactService = KoinJavaComponent.get(ContactService.class);
    private final @NonNull ConversationService conversationService = KoinJavaComponent.get(ConversationService.class);
    private final @NonNull FileService fileService = KoinJavaComponent.get(FileService.class);
    private final @NonNull UserService userService = KoinJavaComponent.get(UserService.class);
    private final @NonNull PreferenceService preferenceService = KoinJavaComponent.get(PreferenceService.class);
    private final @NonNull NonceFactory nonceFactory = KoinJavaComponent.get(NonceFactory.class);
    private final @NonNull ContactModelRepository contactModelRepository = KoinJavaComponent.get(ContactModelRepository.class);
    private final @NonNull GroupModelRepository groupModelRepository = KoinJavaComponent.get(GroupModelRepository.class);
    private final @NonNull ContactModelFactory contactModelFactory = KoinJavaComponent.get(ContactModelFactory.class);
    private final @NonNull ContactMessageModelFactory contactMessageModelFactory = KoinJavaComponent.get(ContactMessageModelFactory.class);
    private final @NonNull GroupModelFactory groupModelFactory = KoinJavaComponent.get(GroupModelFactory.class);
    private final @NonNull GroupMessageModelFactory groupMessageModelFactory = KoinJavaComponent.get(GroupMessageModelFactory.class);
    private final @NonNull GroupMemberModelFactory groupMemberModelFactory = KoinJavaComponent.get(GroupMemberModelFactory.class);
    private final @NonNull DistributionListModelFactory distributionListModelFactory = KoinJavaComponent.get(DistributionListModelFactory.class);
    private final @NonNull DistributionListMessageModelFactory distributionListMessageModelFactory = KoinJavaComponent.get(DistributionListMessageModelFactory.class);
    private final @NonNull DistributionListMemberModelFactory distributionListMemberModelFactory = KoinJavaComponent.get(DistributionListMemberModelFactory.class);
    private final @NonNull EmojiReactionsRepository emojiReactionsRepository = KoinJavaComponent.get(EmojiReactionsRepository.class);
    private final @NonNull PollModelFactory pollModelFactory = KoinJavaComponent.get(PollModelFactory.class);
    private final @NonNull GroupPollModelFactory groupPollModelFactory = KoinJavaComponent.get(GroupPollModelFactory.class);
    private final @NonNull IdentityPollModelFactory identityPollModelFactory = KoinJavaComponent.get(IdentityPollModelFactory.class);
    private final @NonNull PollVoteModelFactory pollVoteModelFactory = KoinJavaComponent.get(PollVoteModelFactory.class);
    private final @NonNull PollChoiceModelFactory pollChoiceModelFactory = KoinJavaComponent.get(PollChoiceModelFactory.class);
    private final @NonNull IncomingGroupSyncRequestLogModelFactory incomingGroupSyncRequestLogModelFactory = KoinJavaComponent.get(IncomingGroupSyncRequestLogModelFactory.class);
    private final @NonNull OutgoingGroupSyncRequestLogModelFactory outgoingGroupSyncRequestLogModelFactory = KoinJavaComponent.get(OutgoingGroupSyncRequestLogModelFactory.class);
    private final @NonNull GlobalAppState globalAppState = KoinJavaComponent.get(GlobalAppState.class);
    private final @NonNull MasterKeyManager masterKeyManager = KoinJavaComponent.get(MasterKeyManager.class);

    private final IdentityProvider identityProvider = KoinJavaComponent.get(IdentityProvider.class);

    private NotificationCompat.Builder notificationBuilder;

    private static final String EXTRA_ID_CANCEL = "cnc";

    private final HashMap<String, String> identityIdMap = new HashMap<>();
    private final HashSet<String> identitiesSet = new HashSet<>();
    private final HashMap<String, Long> groupUidMap = new HashMap<>();

    private long currentProgressStep = 0;
    private long progressSteps = 0;
    private int latestPercentStep = -1;
    private long startTime = 0;

    private static boolean restoreSuccess = false;

    private ZipFileWrapper zipFileWrapper;
    private String password;

    private static final int STEP_SIZE_PREPARE = 100;
    private static final int STEP_SIZE_IDENTITY = 100;
    private static final int STEP_SIZE_MAIN_FILES = 200;
    private static final int STEP_SIZE_MESSAGES = 1; // per message
    private static final int STEP_SIZE_GROUP_AVATARS = 50;
    private static final int STEP_SIZE_MEDIA = 25; // per media file
    private static final int NONCES_PER_STEP = 50;
    private static final int NONCES_CHUNK_SIZE = 10_000;
    private static final int REACTIONS_PER_STEP = 25;
    private static final int REACTIONS_STEP_THRESHOLD = 250;

    private long stepSizeTotal = (long) STEP_SIZE_PREPARE + STEP_SIZE_IDENTITY + STEP_SIZE_MAIN_FILES + STEP_SIZE_GROUP_AVATARS;

    private static boolean isCanceled = false;

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @SuppressLint("StaticFieldLeak")
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        logger.debug("onStartCommand flags = {} startId {}", flags, startId);
        NotificationChannels.createOrMigrateNotificationChannels(this);
        ServiceCompat.startForeground(
            this,
            RESTORE_NOTIFICATION_ID,
            getPersistentNotification(),
            FG_SERVICE_TYPE
        );

        if (intent != null) {
            logger.debug("onStartCommand intent != null");

            isCanceled = intent.getBooleanExtra(EXTRA_ID_CANCEL, false);

            if (!isCanceled) {
                File file = (File) intent.getSerializableExtra(EXTRA_RESTORE_BACKUP_FILE);
                password = intent.getStringExtra(EXTRA_RESTORE_BACKUP_PASSWORD);

                if (file == null || TextUtils.isEmpty(password)) {
                    showRestoreErrorNotification("Invalid input");
                    stopSelf();
                    globalAppState.endSpecialMode(GlobalAppState.SpecialMode.BACKUP_RESTORE);

                    return START_NOT_STICKY;
                }

                PowerManager powerManager = (PowerManager) getApplicationContext().getSystemService(Context.POWER_SERVICE);
                if (powerManager != null) {
                    String tag = BuildConfig.APPLICATION_ID + ":restore";
                    wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag);
                    if (wakeLock != null) {
                        wakeLock.acquire(DateUtils.DAY_IN_MILLIS);
                    }
                }

                restoreThread = new Thread(() -> {
                    logger.info("Size of backup file: {}", formatFileSize(file.length()));
                    zipFileWrapper = new ZipFileWrapper(file, password);
                    if (!zipFileWrapper.isValidZipFile()) {
                        logger.warn("ZIP file might be invalid, restore might fail");
                    }
                    restore();

                    restoreThread = null;
                    stopSelf();
                });
                restoreThread.start();

                if (globalAppState.getSpecialMode() == GlobalAppState.SpecialMode.BACKUP_RESTORE) {
                    return START_STICKY;
                }
            } else {
                Toast.makeText(this, R.string.restore_data_cancelled, Toast.LENGTH_LONG).show();
            }
        } else {
            logger.warn("onStartCommand intent == null");
            // The term "empty-intent" isn't meaningful to the user, but it is so infamous
            // that it is known internally (to support and devs), which is why we keep it
            // in the error message, allowing us to more easily identify it in bug reports.
            onFinished(getString(R.string.restore_error_body) + " (error code: empty-intent)");
        }
        globalAppState.endSpecialMode(GlobalAppState.SpecialMode.BACKUP_RESTORE);

        return START_NOT_STICKY;
    }

    @Override
    public void onCreate() {
        logger.info("onCreate");

        super.onCreate();

        globalAppState.startSpecialMode(GlobalAppState.SpecialMode.BACKUP_RESTORE);

        notificationManagerCompat = NotificationManagerCompat.from(this);
        activityManager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
    }

    @Override
    public void onDestroy() {
        logger.info("onDestroy success = {} cancelled = {}", restoreSuccess, isCanceled);

        if (isCanceled) {
            onFinished(getString(R.string.restore_data_cancelled));
        }

        final Thread restoreThread = this.restoreThread;
        if (restoreThread != null && !restoreThread.isInterrupted()) {
            restoreThread.interrupt();
            this.restoreThread = null;
        }

        super.onDestroy();
    }

    @Override
    public void onLowMemory() {
        logger.warn("onLowMemory");
    }

    @Override
    public void onTrimMemory(int level) {
        logger.warn("onTrimMemory({})", level);
        logMemoryStatus();
    }

    private void logMemoryStatus() {
        if (activityManager != null && logger.isInfoEnabled()) {
            ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
            activityManager.getMemoryInfo(memoryInfo);
            logger.info(
                "Memory status: available={}, total={}, threshold={}, low={}",
                formatFileSize(memoryInfo.availMem),
                formatFileSize(memoryInfo.totalMem),
                formatFileSize(memoryInfo.threshold),
                memoryInfo.lowMemory
            );
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        logger.info("onTaskRemoved");
        CloseAppActivity.closeApp(this);
    }

    /**
     * CSV file processor
     * <p>
     * The {@link #row(CSVRow)} method will be called for every row in the CSV file.
     */
    private interface ProcessCsvFile {
        void row(@NonNull CSVRow row) throws RestoreCanceledException;
    }

    private interface GetMessageModel {
        MessageModel get(String uid);
    }

    private RestoreSettings restoreSettings;
    private final HashMap<String, Integer> pollIdMap = new HashMap<>();
    private final HashMap<Integer, Integer> pollOldIdMap = new HashMap<>();
    private final HashMap<String, Integer> pollChoiceIdMap = new HashMap<>();
    private final HashMap<String, Long> distributionListIdMap = new HashMap<>();

    private boolean applyRestore = false;

    private void restore() {
        logger.info("Restoring data backup");

        String message;

        if (BuildConfig.DEBUG) {
            // zipFile.getInputStream() currently causes "Explicit termination method 'end' not called" exception
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder()
                .detectAll()
                .penaltyLog()
                .build());
        }

        try {
            // We use two passes for a restore. The first pass only scans the files in the backup,
            // but does not write to the database or the file system. In the second pass, the files are actually written.
            for (int pass = 1; pass <= 2; pass++) {
                logger.info("Pass {}", pass);
                logMemoryStatus();
                if (pass == 2) {
                    applyRestore = true;
                    initProgress(stepSizeTotal);
                }

                this.identityIdMap.clear();
                this.identitiesSet.clear();
                this.groupUidMap.clear();
                this.pollIdMap.clear();
                this.pollOldIdMap.clear();
                this.pollChoiceIdMap.clear();
                this.distributionListIdMap.clear();

                if (applyRestore) {
                    updateProgress(STEP_SIZE_PREPARE);

                    // clear tables!!
                    logger.info("Clearing current tables");
                    contactMessageModelFactory.deleteAll();
                    contactModelFactory.deleteAll();
                    groupMessageModelFactory.deleteAll();
                    groupMemberModelFactory.deleteAll();
                    groupModelFactory.deleteAll();
                    distributionListMessageModelFactory.deleteAll();
                    distributionListMemberModelFactory.deleteAll();
                    distributionListModelFactory.deleteAll();
                    pollModelFactory.deleteAll();
                    pollVoteModelFactory.deleteAll();
                    pollChoiceModelFactory.deleteAll();
                    outgoingGroupSyncRequestLogModelFactory.deleteAll();
                    incomingGroupSyncRequestLogModelFactory.deleteAll();

                    emojiReactionsRepository.deleteAllReactions();
                    // TODO(ANDR-3207): delete all edit history entries

                    logger.info("Deleting current media files");
                    fileService.deleteMediaFiles();
                }

                List<FileHeader> fileHeaders = zipFileWrapper.getFileHeaders();

                // The restore settings file contains the data backup format version
                this.restoreSettings = getRestoreSettings(fileHeaders);

                if (restoreSettings.isUnsupportedVersion()) {
                    logger.error(
                        "Backup version {} is higher than supported version {}",
                        restoreSettings.getVersion(),
                        RestoreSettings.CURRENT_VERSION
                    );
                    throw new ThreemaException(getString(R.string.backup_version_mismatch));
                }

                // Restore the identity
                logger.info("Restoring identity");
                FileHeader identityHeader = fileHeaders.stream()
                    .filter(fileHeader -> Tags.IDENTITY_FILE_NAME.equals(fileHeader.getFileName()))
                    .findFirst()
                    .orElse(null);
                if (identityHeader != null && applyRestore) {
                    String identityContent;
                    try (InputStream inputStream = getZipFileInputStream(identityHeader)) {
                        identityContent = inputStreamToString(inputStream);
                    }

                    try {
                        if (!userService.restoreIdentity(identityContent, this.password)) {
                            throw new ThreemaException(getString(R.string.unable_to_restore_identity_because, "n/a"));
                        }
                        // If the backup is older than version 19, the contact avatar file has the
                        // id as suffix and is not "me". Therefore we need to include the identity
                        // in the id map, so that restoring this id's avatar file works.
                        if (restoreSettings.getVersion() < 19) {
                            identityIdMap.put(userService.getIdentity(), userService.getIdentity());
                        }
                    } catch (UnknownHostException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new ThreemaException(getString(R.string.unable_to_restore_identity_because, e.getMessage()));
                    }

                    updateProgress(STEP_SIZE_IDENTITY);
                }

                // Restore nonces
                logger.info("Restoring nonces");
                int nonceCount = restoreNonces(fileHeaders);

                // contacts, groups and distribution lists
                logger.info("Restoring main files (contacts, groups, distribution lists)");
                if (!this.restoreMainFiles(fileHeaders)) {
                    logger.error("restore main files failed");
                    // continue anyway!
                }

                updateProgress(STEP_SIZE_MAIN_FILES);

                logger.info("Restoring message files");
                long messageCount = this.restoreMessageFiles(fileHeaders);
                if (messageCount == 0) {
                    logger.error("restore message files failed");
                    //continue anyway!
                }

                logger.info("Restoring group avatar files");
                if (!this.restoreGroupAvatarFiles(fileHeaders)) {
                    logger.error("restore group avatar files failed");
                    // continue anyway!
                }

                updateProgress(STEP_SIZE_GROUP_AVATARS);

                // The media files are the most memory hungry, so we log the memory status before and after
                logMemoryStatus();
                logger.info("Restoring message media files");
                long mediaCount = this.restoreMessageMediaFiles(fileHeaders);
                if (mediaCount == 0) {
                    logger.warn("No media files restored. Might be a backup without media?");
                    //continue anyway!
                } else {
                    logger.info("{} media files found", mediaCount);
                }
                if (applyRestore) {
                    logMemoryStatus();
                }

                // restore all avatars
                if (applyRestore) {
                    logger.info("Restoring avatars");
                    if (!restoreContactAvatars(fileHeaders)) {
                        logger.error("restore contact avatar files failed");
                        // continue anyway!
                    }
                }

                // Reset the profile pic upload so that the own profile picture is redistributed
                if (applyRestore) {
                    preferenceService.setProfilePicUploadData(null);
                }

                // If we're restoring a backup that does not yet contain lastUpdate (version <22),
                // calculate lastUpdate ourselves based on restored data.
                if (restoreSettings.getVersion() < 22) {
                    this.conversationService.calculateLastUpdateForAllConversations();
                }

                long stepsRestoreReactions = this.restoreReactions(fileHeaders);

                if (!applyRestore) {
                    stepSizeTotal += (messageCount * STEP_SIZE_MESSAGES);
                    stepSizeTotal += (mediaCount * STEP_SIZE_MEDIA);
                    stepSizeTotal += (long) Math.ceil((double) nonceCount / NONCES_PER_STEP);
                    stepSizeTotal += stepsRestoreReactions;
                }
            }

            logger.info("Restore successful!");
            restoreSuccess = true;
            onFinished(null);

            return;
        } catch (InterruptedException e) {
            logger.error("Interrupted while restoring identity", e);
            Thread.currentThread().interrupt();
            message = "Interrupted while restoring identity";
        } catch (RestoreCanceledException e) {
            logger.error("Restore cancelled", e);
            message = getString(R.string.restore_data_cancelled);
        } catch (IOException e) {
            logger.error("Exception while restoring backup", e);
            message = getString(R.string.invalid_zip_restore_failed, e.getMessage());
        } catch (Exception e) {
            // wrong password? no connection? throw
            logger.error("Exception while restoring backup", e);
            message = e.getMessage();
        }

        onFinished(message);
    }

    @NonNull
    private RestoreSettings getRestoreSettings(List<FileHeader> fileHeaders) throws ThreemaException, IOException {
        FileHeader settingsHeader = fileHeaders.stream()
            .filter(fileHeader -> Tags.SETTINGS_FILE_NAME.equals(fileHeader.getFileName()))
            .findFirst()
            .orElse(null);
        if (settingsHeader == null) {
            logger.error("Settings file header is missing");
            throw new ThreemaException(getString(R.string.invalid_backup));
        }
        try (
            InputStream is = getZipFileInputStream(settingsHeader);
            InputStreamReader inputStreamReader = new InputStreamReader(is);
            CSVReader csvReader = new CSVReader(inputStreamReader, false)
        ) {
            RestoreSettings settings = new RestoreSettings();
            settings.parse(csvReader.readAll());
            return settings;
        }
    }

    /**
     * restore the main files (contacts, groups, distribution lists, polls)
     */
    private boolean restoreMainFiles(List<FileHeader> fileHeaders) throws IOException, RestoreCanceledException {
        FileHeader contactsFileHeader = getFileHeader(Tags.CONTACTS_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
        if (contactsFileHeader != null && !restoreContactFile(contactsFileHeader)) {
            logger.error("restore contact file failed");
            return false;
        }

        // It is important that groups are restored *after* the contacts, as this information is also needed to restore group memberships
        FileHeader groupsFileHeader = getFileHeader(Tags.GROUPS_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
        if (groupsFileHeader != null && !restoreGroupFile(groupsFileHeader)) {
            logger.error("restore group file failed");
        }

        FileHeader distributionListFileHeader = getFileHeader(Tags.DISTRIBUTION_LISTS_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
        if (distributionListFileHeader != null && !restoreDistributionListFile(distributionListFileHeader)) {
            logger.error("restore distribution list file failed");
        }

        FileHeader pollMainFileHeader = getFileHeader(Tags.POLL_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
        FileHeader pollChoiceFileHeader = getFileHeader(Tags.POLL_CHOICE_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
        FileHeader pollVoteFileHeader = getFileHeader(Tags.POLL_VOTE_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
        if (pollMainFileHeader != null && pollChoiceFileHeader != null && pollVoteFileHeader != null) {
            restorePollFile(pollMainFileHeader, pollChoiceFileHeader, pollVoteFileHeader);
        }

        return true;
    }

    /**
     * Attempt to restore the nonces. If restoring of nonces fails for some reason 0 is returned.
     * Since we continue anyway, there is no need to distinguish between zero restored nonces and
     * a failure.
     */
    private int restoreNonces(List<FileHeader> fileHeaders) throws IOException, RestoreCanceledException {
        if (!applyRestore) {
            // If not writing to the database only the count of nonces is required.
            // Try to read optional nonces count file if present in backup.
            logger.info("Get nonce counts");
            int nonceCount = readNonceCounts(fileHeaders);
            if (nonceCount >= 0) {
                // If the nonce count is available return it and skip reading the whole nonces file.
                logger.info("{} nonces in backup", nonceCount);
                return nonceCount;
            } else {
                logger.info("Count nonces in backup.");
            }
        }

        int nonceCountCsp = restoreNonces(
            NonceScope.CSP,
            Tags.NONCE_FILE_NAME_CSP + Tags.CSV_FILE_POSTFIX,
            fileHeaders
        );

        int nonceCountD2d = restoreNonces(
            NonceScope.D2D,
            Tags.NONCE_FILE_NAME_D2D + Tags.CSV_FILE_POSTFIX,
            fileHeaders
        );

        int remainingCsp = BackupUtils.calcRemainingNoncesProgress(NONCES_CHUNK_SIZE, NONCES_PER_STEP, nonceCountCsp);
        int remainingD2d = BackupUtils.calcRemainingNoncesProgress(NONCES_CHUNK_SIZE, NONCES_PER_STEP, nonceCountD2d);
        int remainingNonceProgress = remainingCsp + remainingD2d;
        logger.debug("Remaining nonce progress: {}", remainingNonceProgress);
        updateProgress((long) Math.ceil((double) remainingNonceProgress / NONCES_PER_STEP));

        return nonceCountCsp + nonceCountD2d;
    }

    /**
     * Read the counts from the nonce counts file if available.
     *
     * @return the count, or -1 if the count could not be read from some reason.
     */
    private int readNonceCounts(List<FileHeader> fileHeaders) throws IOException {
        FileHeader nonceCountFileHeader = getFileHeader(Tags.NONCE_COUNTS_FILE + Tags.CSV_FILE_POSTFIX, fileHeaders);
        if (nonceCountFileHeader == null) {
            logger.info("No nonce count file available in backup");
            return -1;
        }
        try (InputStream inputStream = getZipFileInputStream(nonceCountFileHeader);
             InputStreamReader inputStreamReader = new InputStreamReader(inputStream);
             CSVReader csvReader = new CSVReader(inputStreamReader, true)
        ) {
            CSVRow row = csvReader.readNextRow();
            if (row == null) {
                logger.warn("Could not read nonce count. File is empty.");
                return -1;
            }
            return row.getInteger(Tags.TAG_NONCE_COUNT_CSP) + row.getInteger(Tags.TAG_NONCE_COUNT_D2D);
        } catch (ThreemaException | NumberFormatException e) {
            logger.warn("Could not read nonce count", e);
            return -1;
        }
    }

    /**
     * Get the file header where the file name matches the provided exactFileName.
     *
     * @param exactFileName The file name that is matched against
     * @param fileHeaders   The file headers that are scanned
     * @return The first matching file header or null if none matches
     */
    @Nullable
    private FileHeader getFileHeader(@NonNull String exactFileName, List<FileHeader> fileHeaders) {
        for (FileHeader fileHeader : fileHeaders) {
            if (exactFileName.equals(fileHeader.getFileName())) {
                return fileHeader;
            }
        }
        logger.info("No file header for '{}' found", exactFileName);
        return null;
    }

    private int restoreNonces(
        @NonNull NonceScope scope,
        @NonNull String nonceBackupFile,
        @NonNull List<FileHeader> fileHeaders
    ) throws IOException, RestoreCanceledException {
        logger.info("Restore {} nonces", scope);
        final FileHeader nonceFileHeader = getFileHeader(nonceBackupFile, fileHeaders);
        if (nonceFileHeader == null) {
            logger.info("Nonce file header is null");
            return 0;
        }

        try (InputStream inputStream = getZipFileInputStream(nonceFileHeader);
             InputStreamReader inputStreamReader = new InputStreamReader(inputStream);
             CSVReader csvReader = new CSVReader(inputStreamReader, true)
        ) {
            int nonceCount = 0;
            boolean success = true;
            CSVRow row;
            List<byte[]> nonceBytes = new ArrayList<>(NONCES_CHUNK_SIZE);
            while ((row = csvReader.readNextRow()) != null) {
                try {
                    // Note that currently there is only one nonce per row, and therefore we do
                    // not need to read them as array. However, this gives us the flexibility to
                    // back up several nonces in one row (as we have done in 5.1-alpha3)
                    String[] nonces = row.getStrings(Tags.TAG_NONCES);
                    nonceCount += nonces.length;
                    if (applyRestore) {
                        for (String nonce : nonces) {
                            nonceBytes.add(hexToByteArray(nonce));
                            if (nonceBytes.size() >= NONCES_CHUNK_SIZE) {
                                success &= insertNonces(scope, nonceBytes);
                                nonceBytes.clear();
                            }
                        }
                    }
                } catch (ThreemaException | NoSuchAlgorithmException | InvalidKeyException | IllegalArgumentException e) {
                    logger.error("Could not insert nonces", e);
                    return 0;
                }
            }
            if (!nonceBytes.isEmpty()) {
                try {
                    success &= insertNonces(scope, nonceBytes);
                } catch (NoSuchAlgorithmException | InvalidKeyException e) {
                    logger.error("Could not insert remaining nonces", e);
                    success = false;
                }
            }
            if (success) {
                logger.info("Restored {} {} nonces", nonceCount, scope);
                return nonceCount;
            } else {
                logger.warn("Restoring {} nonces was not successfull", scope);
                return 0;
            }
        }
    }

    private boolean insertNonces(
        @NonNull NonceScope scope,
        @NonNull List<byte[]> nonces
    ) throws RestoreCanceledException, NoSuchAlgorithmException, InvalidKeyException {
        logger.debug("Write {} nonces to database", nonces.size());
        boolean success = nonceFactory.insertHashedNoncesJava(scope, nonces, userService.getIdentity());
        updateProgress(nonces.size() / NONCES_PER_STEP);
        return success;
    }

    private long restoreReactions(@NonNull List<FileHeader> fileHeaders) throws Exception {
        logger.info("Restore reactions");
        FileHeader reactionCountFileHeader = getFileHeader(Tags.REACTION_COUNTS_FILE + Tags.CSV_FILE_POSTFIX, fileHeaders);
        long restoreReactionsSteps = reactionCountFileHeader != null
            ? getRestoreReactionsSteps(reactionCountFileHeader)
            : 0;

        if (applyRestore) {
            FileHeader contactReactionsFileHeader = getFileHeader(Tags.CONTACT_REACTIONS_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
            if (contactReactionsFileHeader != null) {
                restoreContactReactions(contactReactionsFileHeader);
            }

            FileHeader groupReactionsFileHeader = getFileHeader(Tags.GROUP_REACTIONS_FILE_NAME + Tags.CSV_FILE_POSTFIX, fileHeaders);
            if (groupReactionsFileHeader != null) {
                restoreGroupReactions(groupReactionsFileHeader);
            }
        }

        return restoreReactionsSteps;
    }

    /**
     * The reaction count is only read an logged.
     * At the moment this is not used, but can later be used to improve the
     * progress calculation of the restore process.
     */
    private long getRestoreReactionsSteps(@NonNull FileHeader reactionCountFileHeader) throws IOException {
        try (InputStream inputStream = getZipFileInputStream(reactionCountFileHeader);
             InputStreamReader inputStreamReader = new InputStreamReader(inputStream);
             CSVReader csvReader = new CSVReader(inputStreamReader, true)
        ) {
            CSVRow row = csvReader.readNextRow();
            if (row == null) {
                logger.warn("Could not read reaction counts. File is empty");
                return 0;
            }
            long contactReactionCount = row.getLong(Tags.TAG_REACTION_COUNT_CONTACTS);
            long groupReactionCount = row.getLong(Tags.TAG_REACTION_COUNT_GROUPS);
            logger.info(
                "Reactions: (contactReactionCount={}, groupReactionCount={})",
                contactReactionCount,
                groupReactionCount
            );
            return (contactReactionCount / REACTIONS_PER_STEP) + (groupReactionCount / REACTIONS_PER_STEP);
        } catch (ThreemaException | NumberFormatException e) {
            logger.warn("Could not read reaction count", e);
            return 0;
        }
    }

    private MessageIdCache<MessageIdCache.ContactMessageKey> createContactMessageIdCache() {
        return new MessageIdCache<>(key ->
            contactMessageModelFactory
                .getByApiMessageIdAndIdentity(key.getMessageId(), key.getContactIdentity())
                .getId()
        );
    }

    private MessageIdCache<MessageIdCache.GroupMessageKey> createGroupMessageIdCache() {
        return new MessageIdCache<>(key -> {
            @Nullable GroupModelOld groupModel = groupModelFactory
                .getByApiGroupIdAndCreator(key.getApiGroupId(), key.getGroupCreatorIdentity());
            if (groupModel == null) {
                throw new NoSuchElementException();
            }
            return groupMessageModelFactory.getByApiMessageIdAndGroupId(
                key.getMessageId(),
                groupModel.getId()
            ).getId();
        });
    }

    private void iterateRows(@NonNull FileHeader fileHeader, ThrowingConsumer<CSVRow> rowConsumer) throws Exception {
        try (InputStream inputStream = getZipFileInputStream(fileHeader);
             InputStreamReader inputStreamReader = new InputStreamReader(inputStream);
             CSVReader csvReader = new CSVReader(inputStreamReader, true)
        ) {
            CSVRow row;
            while ((row = csvReader.readNextRow()) != null) {
                rowConsumer.accept(row);
            }
        }
    }

    private void restoreContactReactions(@NonNull FileHeader contactReactionsFileHeader) throws Exception {
        logger.info("Restore contact reactions");
        final MessageIdCache<MessageIdCache.ContactMessageKey> messageIdCache = createContactMessageIdCache();
        final @NonNull Instant reactionReadAt = Instant.now();
        emojiReactionsRepository.restoreContactReactions(insertHandle -> {
            final Counter restoredReactionsCounter = new Counter(REACTIONS_PER_STEP);
            iterateRows(contactReactionsFileHeader, row -> {
                try {
                    String contactIdentity = row.getString(Tags.TAG_REACTION_CONTACT_IDENTITY);
                    String apiMessageId = row.getString(Tags.TAG_REACTION_API_MESSAGE_ID);
                    String senderIdentity = row.getString(Tags.TAG_REACTION_SENDER_IDENTITY);
                    String sequence = row.getString(Tags.TAG_REACTION_EMOJI_SEQUENCE);
                    long reactedAt = row.getLong(Tags.TAG_REACTION_REACTED_AT);

                    MessageIdCache.ContactMessageKey key = new MessageIdCache.ContactMessageKey(
                        contactIdentity,
                        apiMessageId
                    );

                    int id = messageIdCache.get(key);
                    insertHandle.insert(
                        new DbEmojiReaction(
                            id,
                            senderIdentity,
                            sequence,
                            Instant.ofEpochMilli(reactedAt),
                            reactionReadAt
                        )
                    );
                    restoredReactionsCounter.count();
                    long steps = restoredReactionsCounter.getAndResetSteps(REACTIONS_STEP_THRESHOLD);
                    if (steps > 0) {
                        updateProgress(steps);
                    }
                } catch (NoSuchElementException exception) {
                    logger.info("Could not get message id for reaction. Skip contact reaction.");
                } catch (NumberFormatException exception) {
                    logger.info("Could not read reacted at date from backup. Skip contact reaction.", exception);
                }
            });
            updateProgress(restoredReactionsCounter.getSteps());
            logger.info("Restored {} contact reactions", restoredReactionsCounter);
        });
    }

    private void restoreGroupReactions(@NonNull FileHeader groupReactionsFileHeader) throws Exception {
        logger.info("Restore group reactions");
        final MessageIdCache<MessageIdCache.GroupMessageKey> messageIdCache = createGroupMessageIdCache();
        final @NonNull Instant reactionReadAt = Instant.now();
        emojiReactionsRepository.restoreGroupReactions(insertHandle -> {
            final Counter restoredReactionsCounter = new Counter(REACTIONS_PER_STEP);
            iterateRows(groupReactionsFileHeader, row -> {
                try {
                    String apiGroupId = row.getString(Tags.TAG_REACTION_API_GROUP_ID);
                    String groupCreatorIdentity = row.getString(Tags.TAG_REACTION_GROUP_CREATOR_IDENTITY);
                    String apiMessageId = row.getString(Tags.TAG_REACTION_API_MESSAGE_ID);
                    String senderIdentity = row.getString(Tags.TAG_REACTION_SENDER_IDENTITY);
                    String sequence = row.getString(Tags.TAG_REACTION_EMOJI_SEQUENCE);
                    long reactedAt = row.getLong(Tags.TAG_REACTION_REACTED_AT);

                    MessageIdCache.GroupMessageKey key = new MessageIdCache.GroupMessageKey(
                        apiGroupId,
                        groupCreatorIdentity,
                        apiMessageId
                    );

                    int id = messageIdCache.get(key);
                    insertHandle.insert(
                        new DbEmojiReaction(
                            id,
                            senderIdentity,
                            sequence,
                            Instant.ofEpochMilli(reactedAt),
                            reactionReadAt
                        )
                    );
                    restoredReactionsCounter.count();
                    long steps = restoredReactionsCounter.getAndResetSteps(REACTIONS_STEP_THRESHOLD);
                    if (steps > 0) {
                        updateProgress(steps);
                    }
                } catch (NoSuchElementException exception) {
                    logger.info("Could not get message id for reaction. Skip group reaction");
                } catch (NumberFormatException exception) {
                    logger.info("Could not read reacted at date from backup. Skip group reaction", exception);
                }
            });
            updateProgress(restoredReactionsCounter.getSteps());
            logger.info("Restored {} group reactions", restoredReactionsCounter);
        });
    }

    /**
     * restore all avatars and profile pics
     */
    private boolean restoreContactAvatars(List<FileHeader> fileHeaders) {
        for (FileHeader fileHeader : fileHeaders) {
            String fileName = fileHeader.getFileName();
            if (fileName.startsWith(Tags.CONTACT_AVATAR_FILE_PREFIX)) {
                if (!this.restoreContactAvatarFile(fileHeader)) {
                    logger.error("restore contact avatar {} file failed or skipped", fileName);
                    //continue anyway
                }
            } else if (fileName.startsWith(Tags.CONTACT_PROFILE_PIC_FILE_PREFIX)) {
                if (!this.restoreContactPhotoFile(fileHeader)) {
                    logger.error("restore contact profile pic {} file failed or skipped", fileName);
                    //continue anyway
                }
            }
        }
        return true;
    }

    /**
     * restore all message files
     */
    private long restoreMessageFiles(List<FileHeader> fileHeaders) throws IOException, RestoreCanceledException {
        long count = 0;
        for (FileHeader fileHeader : fileHeaders) {

            String fileName = fileHeader.getFileName();

            if (!fileName.endsWith(Tags.CSV_FILE_POSTFIX)) {
                continue;
            }

            if (fileName.startsWith(Tags.MESSAGE_FILE_PREFIX)) {
                try {
                    count += this.restoreContactMessageFile(fileHeader);
                } catch (ThreemaException e) {
                    logger.error("restore contact message file failed");
                    return 0;
                }
            } else if (fileName.startsWith(Tags.GROUP_MESSAGE_FILE_PREFIX)) {
                try {
                    count += this.restoreGroupMessageFile(fileHeader);
                } catch (ThreemaException e) {
                    logger.error("restore group message file failed");
                    return 0;
                }
            } else if (fileName.startsWith(Tags.DISTRIBUTION_LIST_MESSAGE_FILE_PREFIX)) {
                try {
                    count += this.restoreDistributionListMessageFile(fileHeader);
                } catch (ThreemaException e) {
                    logger.error("restore distributionList message file failed");
                    return 0;
                }
            }
        }
        return count;
    }

    /**
     * restore all group avatars!
     */
    private boolean restoreGroupAvatarFiles(List<FileHeader> fileHeaders) {
        boolean success = true;
        for (FileHeader fileHeader : fileHeaders) {
            String fileName = fileHeader.getFileName();

            if (!fileName.startsWith(Tags.GROUP_AVATAR_PREFIX)) {
                continue;
            }

            final String groupUid = fileName.substring(Tags.GROUP_AVATAR_PREFIX.length());
            if (!isNullOrEmpty(groupUid)) {
                Long groupId = groupUidMap.get(groupUid);
                if (groupId != null) {
                    GroupModel m = groupModelRepository.getByGroupDatabaseId(groupId);
                    if (m != null) {
                        try (InputStream inputStream = getZipFileInputStream(fileHeader)) {
                            ProfilePicture profilePicture = m.isCreator()
                                ? CheckedProfilePicture.getOrConvertFromInputStream(inputStream)
                                : RawProfilePicture.getFromInputStream(inputStream);
                            if (profilePicture != null) {
                                this.fileService.writeGroupProfilePicture(m.getGroupIdentity(), m.getDatabaseId(), profilePicture);
                            }
                        } catch (Exception e) {
                            //ignore, just the avatar :)
                            success = false;
                        }
                    }
                }
            }
        }

        return success;
    }

    /**
     * restore all message media
     */
    private long restoreMessageMediaFiles(List<FileHeader> fileHeaders) throws RestoreCanceledException {
        long count = 0;

        count += this.restoreMessageMediaFiles(
            fileHeaders,
            Tags.MESSAGE_MEDIA_FILE_PREFIX,
            Tags.MESSAGE_MEDIA_THUMBNAIL_FILE_PREFIX,
            uid -> contactMessageModelFactory.getByUid(uid)
        );

        count += this.restoreMessageMediaFiles(
            fileHeaders,
            Tags.GROUP_MESSAGE_MEDIA_FILE_PREFIX,
            Tags.GROUP_MESSAGE_MEDIA_THUMBNAIL_FILE_PREFIX,
            uid -> groupMessageModelFactory.getByUid(uid)
        );

        count += this.restoreMessageMediaFiles(
            fileHeaders,
            Tags.DISTRIBUTION_LIST_MESSAGE_MEDIA_FILE_PREFIX,
            Tags.DISTRIBUTION_LIST_MESSAGE_MEDIA_THUMBNAIL_FILE_PREFIX,
            uid -> distributionListMessageModelFactory.getByUid(uid)
        );

        return count;
    }


    /**
     * restore all message media
     */
    private long restoreMessageMediaFiles(
        @NonNull List<FileHeader> fileHeaders,
        @NonNull String filePrefix,
        @NonNull String thumbnailPrefix,
        @NonNull GetMessageModel getMessageModel
    ) throws RestoreCanceledException {
        long count = 0;

        // process all thumbnails
        Map<String, FileHeader> thumbnailFileHeaders = new HashMap<>();
        if (applyRestore) {
            for (FileHeader fileHeader : fileHeaders) {
                String fileName = fileHeader.getFileName();
                if (!isNullOrEmpty(fileName) && fileName.startsWith(thumbnailPrefix)) {
                    thumbnailFileHeaders.put(fileName, fileHeader);
                }
            }
        }

        for (FileHeader fileHeader : fileHeaders) {
            String fileName = fileHeader.getFileName();

            String messageUid;
            if (fileName.startsWith(filePrefix)) {
                messageUid = fileName.substring(filePrefix.length());
            } else if (fileName.startsWith(thumbnailPrefix)) {
                messageUid = fileName.substring(thumbnailPrefix.length());
            } else {
                continue;
            }

            MessageModel model = getMessageModel.get(messageUid);

            if (model != null) {
                try {
                    if (applyRestore) {
                        if (fileName.startsWith(thumbnailPrefix)) {
                            // restore thumbnail
                            FileHeader thumbnailFileHeader = thumbnailFileHeaders.get(thumbnailPrefix + messageUid);
                            if (thumbnailFileHeader != null) {
                                long fileSize = thumbnailFileHeader.getUncompressedSize();
                                if (logger.isInfoEnabled()) {
                                    logger.info("Restoring thumbnail from file ({})", formatFileSize(fileSize));
                                }
                                if (fileSize < MAX_THUMBNAIL_SIZE_BYTES) {
                                    try (InputStream inputStream = getZipFileInputStream(thumbnailFileHeader)) {
                                        fileService.saveThumbnail(messageUid, inputStream);
                                    }
                                }
                            }
                        } else {
                            if (logger.isInfoEnabled()) {
                                logger.info(
                                    "Restoring media from file, with message contents type = {}, {}",
                                    model.getMessageContentsType(),
                                    formatFileSize(fileHeader.getUncompressedSize())
                                );
                            }
                            try (InputStream inputStream = getZipFileInputStream(fileHeader)) {
                                fileService.writeConversationMedia(messageUid, inputStream, false);
                            }

                            // TODO(ANDR-3737): The following check is insufficient and leads to false positives and false negatives,
                            //  e.g. video files are not handled properly
                            if (model.getType() == MessageType.FILE && model.getMessageContentsType() == MessageContentsType.IMAGE) {
                                // check if a thumbnail file is in backup
                                FileHeader thumbnailFileHeader = thumbnailFileHeaders.get(thumbnailPrefix + messageUid);

                                // if no thumbnail file exist in backup, generate one
                                if (thumbnailFileHeader == null) {
                                    generateThumbnailForMediaFile(fileHeader, model);
                                }
                            }
                        }
                    }
                    count++;
                    updateProgress(STEP_SIZE_MEDIA);
                } catch (RestoreCanceledException e) {
                    throw new RestoreCanceledException();
                } catch (Exception e) {
                    logger.error("Failed to restore media file", e);
                    // ignore and continue
                }
            } else {
                count++;
            }
        }
        return count;
    }

    private void generateThumbnailForMediaFile(
        @NonNull FileHeader fileHeader,
        @NonNull MessageModel model
    ) {
        logger.info("Generating thumbnail for media file");
        try (ResettableInputStream inputStream = new ResettableInputStream(() -> getZipFileInputStream(fileHeader))) {
            fileService.writeConversationMediaThumbnail(model, inputStream);
        } catch (Exception e) {
            logger.warn("Failed to generate thumbnail for media file, skipping", e);
        }
    }

    private boolean restoreContactFile(@NonNull FileHeader fileHeader) throws IOException, RestoreCanceledException {
        final @Nullable String myIdentity = userService.getIdentity();
        if (applyRestore && myIdentity == null) {
            throw new IllegalStateException("Cannot restore contacts before user identity");
        }

        return this.processCsvFile(fileHeader, row -> {
            try {
                ContactModelData contactModelData = createContactModelData(row, restoreSettings);
                if (applyRestore && !contactModelData.identity.equals(myIdentity)) {
                    // Note that persisting it (without reflection) is ok here as we can only restore a data backup if multi device is not active.
                    contactModelRepository.persistNewContact(contactModelData, ContactCreateReason.BACKUP_RESTORE);
                }
            } catch (Exception x) {
                logger.error("Could not restore contact", x);
            }
        });
    }

    private boolean restoreContactAvatarFile(@NonNull FileHeader fileHeader) {
        // Look up avatar filename
        String filename = fileHeader.getFileName();
        if (isNullOrEmpty(filename)) {
            return false;
        }

        String identityId = filename.substring(Tags.CONTACT_AVATAR_FILE_PREFIX.length());
        if (isNullOrEmpty(identityId)) {
            return false;
        }

        String identity;
        if (Tags.CONTACT_AVATAR_FILE_SUFFIX_ME.equals(identityId)) {
            identity = identityProvider.getIdentityString();
        } else {
            identity = identityIdMap.get(identityId);
        }
        if (identity == null) {
            logger.error("Could not restore contact avatar file for invalid identity id {}", identityId);
            return false;
        }

        // Set contact avatar
        try (InputStream inputStream = getZipFileInputStream(fileHeader)) {
            CheckedProfilePicture checkedProfilePicture = CheckedProfilePicture.getOrConvertFromInputStream(inputStream);
            if (checkedProfilePicture != null) {
                fileService.writeUserDefinedProfilePicture(identity, checkedProfilePicture);
            }
            return true;
        } catch (Exception e) {
            logger.error("Exception while writing contact avatar", e);
            return false;
        }
    }

    private boolean restoreContactPhotoFile(@NonNull FileHeader fileHeader) {
        // Look up profile picture filename
        String filename = fileHeader.getFileName();
        if (isNullOrEmpty(filename)) {
            return false;
        }

        // Look up contact model for this avatar
        String identityId = filename.substring(Tags.CONTACT_PROFILE_PIC_FILE_PREFIX.length());
        if (isNullOrEmpty(identityId)) {
            return false;
        }
        ContactModel contactModel = contactService.getByIdentity(identityIdMap.get(identityId));
        if (contactModel == null) {
            return false;
        }

        // Set contact profile picture
        try (InputStream inputStream = getZipFileInputStream(fileHeader)) {
            var profilePicture = RawProfilePicture.getFromInputStream(inputStream);
            if (profilePicture != null) {
                fileService.writeContactDefinedProfilePicture(contactModel.getIdentity(), profilePicture);
            }
            return true;
        } catch (Exception e) {
            logger.error("Exception while writing contact profile picture", e);
            return false;
        }
    }

    private boolean restoreGroupFile(@NonNull FileHeader fileHeader) throws IOException, RestoreCanceledException {
        return this.processCsvFile(fileHeader, row -> {
            try {
                if (applyRestore) {
                    @Nullable GroupModelData groupModelData = createGroupModelData(row, restoreSettings);

                    if (groupModelData != null) {
                        // Note that persisting it (without reflection) is ok here as we can only restore a data backup if multi device is not active.
                        GroupModel groupModel = groupModelRepository.persistNewGroup(groupModelData);

                        if (restoreSettings.getVersion() >= 19) {
                            groupUidMap.put(row.getString(Tags.TAG_GROUP_UID), groupModel.getDatabaseId());
                        } else {
                            groupUidMap.put(BackupUtils.buildGroupUid(groupModel.getGroupIdentity()), groupModel.getDatabaseId());
                        }
                    } else {
                        logger.warn("Skipping group because group model data could not be created");
                    }
                }
            } catch (Exception x) {
                logger.error("Could not restore group", x);
            }
        });
    }

    private boolean restoreDistributionListFile(@NonNull FileHeader fileHeader) throws IOException, RestoreCanceledException {
        return this.processCsvFile(fileHeader, row -> {
            try {
                DistributionListModel distributionListModel = createDistributionListModel(row);

                if (applyRestore) {
                    distributionListModelFactory.create(distributionListModel);
                    distributionListIdMap.put(BackupUtils.buildDistributionListUid(distributionListModel), distributionListModel.getId());
                }

                List<DistributionListMemberModel> distributionListMemberModels = createDistributionListMembers(row, distributionListModel.getId());
                if (applyRestore) {
                    for (DistributionListMemberModel distributionListMemberModel : distributionListMemberModels) {
                        String memberIdentity = distributionListMemberModel.getIdentity();
                        if (contactService.getByIdentity(memberIdentity) != null) {
                            distributionListMemberModelFactory.create(distributionListMemberModel);
                        } else {
                            // The contact does not exist. This can happen when the data backup is
                            // corrupt or the contact hasn't been added due to an invalid public
                            // key.
                            logger.warn("Could not add member {} to distribution list because it is no valid contact", memberIdentity);
                        }
                    }
                }
            } catch (Exception x) {
                logger.error("Could not restore distribution list", x);
            }
        });
    }

    private void restorePollFile(
        @NonNull FileHeader pollMain,
        @NonNull final FileHeader pollChoice,
        @NonNull FileHeader pollVote
    ) throws IOException, RestoreCanceledException {
        this.processCsvFile(pollMain, row -> {
            try {
                PollModel pollModel = createPollModel(row);
                if (applyRestore) {
                    pollModelFactory.create(pollModel);
                }
                pollIdMap.put(BackupUtils.buildPollUid(pollModel), pollModel.getId());
                pollOldIdMap.put(row.getInteger(Tags.TAG_POLL_ID), pollModel.getId());

                LinkPollModel pollLinkModel = createLinkPollModel(row, pollModel.getId());

                if (applyRestore) {
                    if (pollLinkModel == null) {
                        //link failed
                        logger.error("link failed");
                    }
                    if (pollLinkModel instanceof GroupPollModel) {
                        groupPollModelFactory.create(
                            (GroupPollModel) pollLinkModel
                        );
                    } else if (pollLinkModel instanceof IdentityPollModel) {
                        identityPollModelFactory.create(
                            (IdentityPollModel) pollLinkModel
                        );
                    } else {
                        logger.error("not handled link");
                    }
                }

            } catch (Exception x) {
                logger.error("Could not restore poll", x);
            }
        });

        this.processCsvFile(pollChoice, row -> {
            try {
                PollChoiceModel pollChoiceModel = createPollChoiceModel(row);
                if (pollChoiceModel != null && applyRestore) {
                    pollChoiceModelFactory.create(pollChoiceModel);
                    pollChoiceIdMap.put(BackupUtils.buildPollChoiceUid(pollChoiceModel), pollChoiceModel.getId());
                }
            } catch (Exception e) {
                logger.error("Failed to restore poll choice file", e);
                // continue!
            }
        });

        this.processCsvFile(pollVote, row -> {
            try {
                PollVoteModel pollVoteModel = createPollVoteModel(row);
                if (pollVoteModel != null && applyRestore) {
                    pollVoteModelFactory.create(pollVoteModel);
                }
            } catch (Exception x) {
                logger.error("Failed to restore poll vote file", x);
                // continue!
            }
        });
    }

    @Nullable
    private GroupModelData createGroupModelData(@NonNull CSVRow row, @NonNull RestoreSettings restoreSettings) throws ThreemaException {
        GroupId groupId = new GroupId(row.getString(Tags.TAG_GROUP_ID));
        String creatorIdentity = row.getString(Tags.TAG_GROUP_CREATOR);
        GroupIdentity groupIdentity = new GroupIdentity(
            creatorIdentity,
            groupId.toLong()
        );

        String name = row.getString(Tags.TAG_GROUP_NAME);

        @Nullable Instant createdAt = row.getInstant(Tags.TAG_GROUP_CREATED_AT);
        if (createdAt != null && createdAt.toEpochMilli() < 0) {
            // Due to a bug in older versions, backups with a negative createdAt timestamp might exist
            createdAt = Instant.ofEpochMilli(0);
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }

        if (restoreSettings.getVersion() >= 4 && row.hasField(Tags.TAG_GROUP_DELETED) && row.getBoolean(Tags.TAG_GROUP_DELETED)) {
            return null;
        }

        @Nullable ConversationVisibility conversationVisibility;
        if (restoreSettings.getVersion() >= 14) {
            boolean isArchived = row.getBoolean(Tags.TAG_GROUP_ARCHIVED);
            if (isArchived) {
                conversationVisibility = ConversationVisibility.ARCHIVED;
            } else {
                conversationVisibility = ConversationVisibility.NORMAL;
            }
        } else {
            conversationVisibility = ConversationVisibility.NORMAL;
        }

        @Nullable String groupDescription;
        @Nullable Instant groupDescriptionChangedAt;
        if (restoreSettings.getVersion() >= 17) {
            groupDescription = row.getString(Tags.TAG_GROUP_DESC);
            groupDescriptionChangedAt = row.getInstant(Tags.TAG_GROUP_DESC_TIMESTAMP);
            if (groupDescriptionChangedAt != null && groupDescriptionChangedAt.toEpochMilli() < 0) {
                // Due to a bug in older versions, backups with a negative groupDescTimestamp timestamp might exist
                groupDescriptionChangedAt = Instant.ofEpochMilli(0);
            }
        } else {
            groupDescription = null;
            groupDescriptionChangedAt = null;
        }

        @Nullable Instant lastUpdateAt;
        if (restoreSettings.getVersion() >= 22) {
            lastUpdateAt = row.getInstant(Tags.TAG_GROUP_LAST_UPDATE);
            if (lastUpdateAt != null && lastUpdateAt.toEpochMilli() < 0) {
                // Due to a bug in older versions, backups with a negative lastUpdateAt timestamp might exist
                lastUpdateAt = Instant.ofEpochMilli(0);
            }
        } else {
            lastUpdateAt = null;
        }

        String myIdentity = userService.getIdentity();
        if (myIdentity == null) {
            throw new IllegalStateException("Cannot restore groups if no identity exists");
        }
        boolean userIsInMemberList = false;
        boolean creatorIsInMemberList = false;

        List<String> groupMemberIdentities = getGroupMemberIdentities(row);
        Set<String> otherMembers = new HashSet<>();
        for (String groupMemberIdentity : groupMemberIdentities) {
            if (myIdentity.equals(groupMemberIdentity)) {
                // Don't save the user in member list. Just set the flag for setting
                // the user state later.
                userIsInMemberList = true;
            } else if (creatorIdentity.equals(groupMemberIdentity)) {
                // Don't save the creator in member list.
                creatorIsInMemberList = true;
            } else if (contactModelRepository.existsByIdentity(groupMemberIdentity)) {
                // In case the contact exists, add the contact as a member
                otherMembers.add(groupMemberIdentity);
            } else {
                // The contact does not exist. This can happen when the data backup is
                // corrupt or the contact hasn't been added due to an invalid public
                // key.
                logger.warn("Could not add member {} to the group because it is no valid contact", groupMemberIdentity);
            }
        }

        @Nullable UserState userState;
        if (restoreSettings.getVersion() >= 25) {
            userState = UserState.getByValue(row.getInteger(Tags.TAG_GROUP_USER_STATE));
            if (userState == null) {
                logger.warn("Could not get user state from backup");
                userState = userIsInMemberList ? UserState.MEMBER : UserState.LEFT;
            }
        } else {
            // In this case the group user state is not included in the backup, and we
            // need to determine the state based on the group member list.
            userState = userIsInMemberList ? UserState.MEMBER : UserState.LEFT;
        }

        if (userState == UserState.MEMBER && !myIdentity.equals(creatorIdentity) && !creatorIsInMemberList) {
            // If the creator is not a member, the group is considered to be 'orphaned'. This is not allowed, so instead we treat
            // the group as if we had been kicked from it.
            userState = UserState.KICKED;
        }

        return new GroupModelData(
            groupIdentity,
            name,
            createdAt,
            null,
            lastUpdateAt,
            conversationVisibility,
            ConversationCategory.DEFAULT,
            IdColor.invalid(),
            groupDescription,
            groupDescriptionChangedAt,
            otherMembers,
            userState,
            null,
            ConversationSpamReportingState.NOT_SPAM
        );
    }

    private PollModel createPollModel(CSVRow row) throws ThreemaException {
        String stateString = row.getString(Tags.TAG_POLL_STATE);
        PollModel.State state = stateString != null
            ? PollModel.State.deserialize(stateString)
            : null;
        if (state == null) {
            state = PollModel.State.CLOSED;
        }

        String assessmentString = row.getString(Tags.TAG_POLL_ASSESSMENT);
        PollModel.Assessment assessment = assessmentString != null
            ? PollModel.Assessment.deserialize(assessmentString)
            : null;
        if (assessment == null) {
            assessment = PollModel.Assessment.MULTIPLE_CHOICE;
        }

        String typeString = row.getString(Tags.TAG_POLL_TYPE);
        PollModel.Type type = typeString != null
            ? PollModel.Type.deserialize(typeString)
            : null;
        if (type == null) {
            type = PollModel.Type.RESULT_ON_CLOSE;
        }

        Instant createdAt = row.getInstant(Tags.TAG_POLL_CREATED_AT);
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        Instant modifiedAt = row.getInstant(Tags.TAG_POLL_MODIFIED_AT);
        if (modifiedAt == null) {
            modifiedAt = Instant.now();
        }

        return new PollModel(
            /* id */
            0,
            /* apiPollId*/
            row.getString(Tags.TAG_POLL_API_ID),
            /* creatorIdentity */
            row.getString(Tags.TAG_POLL_API_CREATOR),
            /* name */
            row.getString(Tags.TAG_POLL_NAME),
            /* state */
            state,
            /* assessment */
            assessment,
            /* type */
            type,
            /* choiceType */
            PollModel.ChoiceType.TEXT,
            /* displayType */
            null,
            /* createdAt */
            createdAt,
            /* modifiedAt */
            modifiedAt,
            /* lastViewedAt */
            row.getInstant(Tags.TAG_POLL_LAST_VIEWED_AT)
        );
    }

    private LinkPollModel createLinkPollModel(CSVRow row, int pollId) throws ThreemaException {
        String reference = row.getString(Tags.TAG_POLL_REF);
        String referenceId = row.getString(Tags.TAG_POLL_REF_ID);
        Long groupId = null;
        String identity = null;

        if (reference.endsWith("GroupBallotModel")) {
            groupId = this.groupUidMap.get(referenceId);
        } else if (reference.endsWith("IdentityBallotModel")) {
            identity = referenceId;
        } else {
            //first try to get the reference as group
            groupId = this.groupUidMap.get(referenceId);
            if (groupId == null) {
                if (referenceId != null && referenceId.length() == ProtocolDefines.IDENTITY_LEN) {
                    identity = referenceId;
                }
            }
        }

        if (groupId != null) {
            return GroupPollModel.javaCreate(groupId.intValue(), pollId);
        } else if (identity != null) {
            if (!identitiesSet.contains(identity)) {
                logger.error("invalid poll reference {} with id {}, contact {} does not exist", reference, referenceId, identity);
                return null;
            }
            return IdentityPollModel.javaCreate(referenceId, pollId);
        }

        if (applyRestore) {
            logger.error("invalid poll reference {} with id {}", reference, referenceId);
            return null;
        }
        // not a valid reference!
        return null;
    }

    private PollChoiceModel createPollChoiceModel(CSVRow row) throws ThreemaException {
        Integer pollId = pollIdMap.get(row.getString(Tags.TAG_POLL_CHOICE_POLL_UID));
        if (pollId == null) {
            logger.error("invalid pollId");
            return null;
        }

        PollChoiceModel pollChoiceModel = new PollChoiceModel();
        pollChoiceModel.setPollId(pollId);
        pollChoiceModel.setApiPollChoiceId(row.getInteger(Tags.TAG_POLL_CHOICE_API_ID));
        pollChoiceModel.setApiPollChoiceId(row.getInteger(Tags.TAG_POLL_CHOICE_API_ID));
        pollChoiceModel.setName(row.getString(Tags.TAG_POLL_CHOICE_NAME));
        pollChoiceModel.setVoteCount(row.getInteger(Tags.TAG_POLL_CHOICE_VOTE_COUNT));
        pollChoiceModel.setOrder(row.getInteger(Tags.TAG_POLL_CHOICE_ORDER));
        pollChoiceModel.setCreatedAt(row.getInstant(Tags.TAG_POLL_CHOICE_CREATED_AT));
        pollChoiceModel.setModifiedAt(row.getInstant(Tags.TAG_POLL_CHOICE_MODIFIED_AT));

        return pollChoiceModel;
    }

    private PollVoteModel createPollVoteModel(CSVRow row) throws ThreemaException {
        Integer pollId = pollIdMap.get(row.getString(Tags.TAG_POLL_VOTE_POLL_UID));
        Integer pollChoiceId = pollChoiceIdMap.get(row.getString(Tags.TAG_POLL_VOTE_CHOICE_UID));

        if (pollId == null || pollChoiceId == null) {
            return null;
        }

        Instant createdAt = row.getInstant(Tags.TAG_POLL_VOTE_CREATED_AT);
        Instant modifiedAt = row.getInstant(Tags.TAG_POLL_VOTE_MODIFIED_AT);
        return new PollVoteModel(
            pollId,
            pollChoiceId,
            row.getString(Tags.TAG_POLL_VOTE_IDENTITY),
            row.getInteger(Tags.TAG_POLL_VOTE_CHOICE) > 0,
            createdAt != null ? createdAt : Instant.now(),
            modifiedAt != null ? modifiedAt : Instant.now()
        );
    }

    private long restoreContactMessageFile(FileHeader fileHeader) throws IOException, ThreemaException, RestoreCanceledException {
        final Counter counter = new Counter();

        String fileName = fileHeader.getFileName();
        if (fileName == null) {
            throw new ThreemaException(null);
        }

        final String identityId = fileName.substring(Tags.MESSAGE_FILE_PREFIX.length(), fileName.indexOf(Tags.CSV_FILE_POSTFIX));
        if (isNullOrEmpty(identityId)) {
            throw new ThreemaException(null);
        }

        String identity = identityIdMap.get(identityId);

        if (!this.processCsvFile(fileHeader, row -> {
            try {
                counter.count();

                if (applyRestore) {
                    ContactMessageModel messageModel = createMessageModel(row, restoreSettings);
                    messageModel.setIdentity(identity);

                    // faster, do not make a createOrUpdate to safe queries
                    contactMessageModelFactory.create(messageModel);
                    tryMapContactAckDecToReaction(row, messageModel);

                    updateProgress(STEP_SIZE_MESSAGES);
                }
            } catch (RestoreCanceledException e) {
                throw new RestoreCanceledException();
            } catch (Exception e) {
                logger.error("Could not restore contact message file", e);
            }
        })) {
            throw new ThreemaException(null);
        }
        return counter.getCount();
    }

    /**
     * If the backup entry has State USERACK or USERDEC a corresponding
     * reaction is created for this message.
     * If the reaction cannot be created this will be logged but ignored.
     * If the backup entry has a state other than USERACK or USERDEC, this method
     * has no effect.
     * <p>
     * Not that this will not alter the state of {@code messageModel}
     * (also see {@link #setMessageState})
     */
    private void tryMapContactAckDecToReaction(@NonNull CSVRow row, @NonNull ContactMessageModel messageModel) {
        try {
            String backupMessageStateName = row.getString(Tags.TAG_MESSAGE_MESSAGE_STATE);

            if (backupMessageStateName != null) {
                createContactReactionForMessage(backupMessageStateName, messageModel);
            }
        } catch (Exception e) {
            logger.error("Exception while trying to map ACK/DEC message state to a reaction", e);
        }
    }

    private void createContactReactionForMessage(
        @NonNull String backupMessageStateName,
        @NonNull ContactMessageModel messageModel
    ) throws Exception {
        String senderIdentity = messageModel.isOutbox()
            ? messageModel.getIdentity()
            : userService.getIdentity();
        final @NonNull Instant reactionReadAt = Instant.now();
        final @Nullable DbEmojiReaction reaction = createReactionForStateName(
            backupMessageStateName,
            senderIdentity,
            messageModel,
            reactionReadAt
        );
        if (reaction != null) {
            logger.debug(
                "Create contact reaction for message {} (id={}) with state {}",
                messageModel.getApiMessageId(),
                messageModel.getId(),
                backupMessageStateName
            );
            emojiReactionsRepository.restoreContactReactions(insertScope ->
                insertScope.insert(reaction)
            );
        }

    }

    private long restoreGroupMessageFile(FileHeader fileHeader) throws IOException, ThreemaException, RestoreCanceledException {
        final Counter counter = new Counter();

        String fileName = fileHeader.getFileName();
        if (fileName == null) {
            throw new ThreemaException(null);
        }

        final String groupUid = fileName.substring(Tags.GROUP_MESSAGE_FILE_PREFIX.length(), fileName.indexOf(Tags.CSV_FILE_POSTFIX));
        if (isNullOrEmpty(groupUid)) {
            throw new ThreemaException("Group uid could not be extracted");
        }

        if (!this.processCsvFile(fileHeader, row -> {
            try {
                counter.count();

                if (applyRestore) {
                    GroupMessageModel groupMessageModel = createGroupMessageModel(row, restoreSettings);
                    Long groupId = groupUidMap.get(groupUid);
                    if (groupId != null) {
                        groupMessageModel.setGroupId(groupId.intValue());
                        groupMessageModelFactory.create(groupMessageModel);
                        tryMapGroupAckDecToReactions(row, groupMessageModel);
                    }
                    updateProgress(STEP_SIZE_MESSAGES);
                }
            } catch (RestoreCanceledException e) {
                throw new RestoreCanceledException();
            } catch (Exception e) {
                logger.error("Could not restore group message file", e);
            }
        })) {
            throw new ThreemaException(null);
        }
        return counter.getCount();
    }

    private void tryMapGroupAckDecToReactions(@NonNull CSVRow row, @NonNull GroupMessageModel messageModel) {
        if (restoreSettings.getVersion() >= 17) {
            try {
                String messageStatesJson = row.getString(Tags.TAG_GROUP_MESSAGE_STATES);
                if (!isNullOrEmpty(messageStatesJson)) {
                    createGroupReactionsForMessage(messageStatesJson, messageModel);
                }
            } catch (Exception e) {
                logger.error("Exception while trying to map group ACK/DEC to reactions", e);
            }
        }
    }

    private void createGroupReactionsForMessage(
        @NonNull String messageStatesJson,
        @NonNull GroupMessageModel messageModel
    ) throws Exception {
        logger.debug(
            "Create group reactions for message {} (id={}) with states {}",
            messageModel.getApiMessageId(),
            messageModel.getId(),
            messageStatesJson
        );
        final @NonNull Instant reactionReadAt = Instant.now();
        Map<String, String> messageStatesMap = parseJsonObjectAsStringMap(messageStatesJson);
        List<DbEmojiReaction> reactions = messageStatesMap.entrySet().stream()
            .filter(
                entry -> entry != null && entry.getKey() != null && entry.getValue() != null
            )
            .map(
                entry -> createReactionForStateName(entry.getValue(), entry.getKey(), messageModel, reactionReadAt)
            )
            .filter(Objects::nonNull)
            .collect(Collectors.toList());
        if (!reactions.isEmpty()) {
            emojiReactionsRepository
                .restoreGroupReactions(insertScope -> reactions.forEach(insertScope::insert));
        }
    }

    @Nullable
    private DbEmojiReaction createReactionForStateName(
        @NonNull String stateName,
        @NonNull String senderIdentity,
        @NonNull MessageModel messageModel,
        @NonNull Instant reactionReadAt
    ) {
        String reaction = mapMessageStateNameToReactionSequence(stateName);
        if (reaction == null) {
            return null;
        }

        // We do not exactly know, when this reaction was actually created
        // therefore we make a best guess.
        Instant reactedAt;
        if (messageModel.getModifiedAt() != null) {
            // This is the closest we get
            reactedAt = messageModel.getModifiedAt();
        } else if (messageModel.getCreatedAt() != null) {
            // Use creation date of message if modified at is not available
            reactedAt = messageModel.getCreatedAt();
        } else {
            // Fallback to current date if no other dates are present
            reactedAt = Instant.now();
        }

        return new DbEmojiReaction(
            messageModel.getId(),
            senderIdentity,
            reaction,
            reactedAt,
            reactionReadAt
        );
    }

    @Nullable
    private String mapMessageStateNameToReactionSequence(@NonNull String stateName) {
        if (MessageState.USERACK.name().equals(stateName)) {
            return EmojiUtil.THUMBS_UP_SEQUENCE;
        } else if (MessageState.USERDEC.name().equals(stateName)) {
            return EmojiUtil.THUMBS_DOWN_SEQUENCE;
        } else {
            return null;
        }
    }

    private long restoreDistributionListMessageFile(FileHeader fileHeader) throws IOException, ThreemaException, RestoreCanceledException {
        final Counter counter = new Counter();

        String fileName = fileHeader.getFileName();
        if (fileName == null) {
            throw new ThreemaException(null);
        }

        String[] pieces = fileName.substring(Tags.DISTRIBUTION_LIST_MESSAGE_FILE_PREFIX.length(), fileName.indexOf(Tags.CSV_FILE_POSTFIX)).split("-");

        if (pieces.length != 1) {
            throw new ThreemaException(null);
        }

        final String distributionListBackupUid = pieces[0];

        if (isNullOrEmpty(distributionListBackupUid)) {
            throw new ThreemaException(null);
        }

        if (!this.processCsvFile(fileHeader, row -> {
            try {
                DistributionListMessageModel distributionListMessageModel = createDistributionListMessageModel(row, restoreSettings);
                counter.count();

                if (applyRestore) {
                    updateProgress(STEP_SIZE_MESSAGES);

                    final Long distributionListId = distributionListIdMap.get(distributionListBackupUid);
                    if (distributionListId != null) {
                        distributionListMessageModel.setDistributionListId(distributionListId);
                        distributionListMessageModelFactory.createOrUpdate(distributionListMessageModel);
                    }
                }
            } catch (RestoreCanceledException e) {
                throw new RestoreCanceledException();
            } catch (Exception e) {
                logger.error("Could not restore distribution list message file", e);
            }
        })) {
            throw new ThreemaException(null);
        }
        return counter.getCount();
    }

    private DistributionListModel createDistributionListModel(CSVRow row) throws ThreemaException {
        DistributionListModel distributionListModel = new DistributionListModel();
        distributionListModel.setId(row.getLong(Tags.TAG_DISTRIBUTION_LIST_ID));
        distributionListModel.setName(row.getString(Tags.TAG_DISTRIBUTION_LIST_NAME));

        @Nullable Instant createdAt = row.getInstant(Tags.TAG_DISTRIBUTION_CREATED_AT);
        if (createdAt != null && createdAt.toEpochMilli() < 0) {
            // Due to a bug in older versions, backups with a negative createdAt timestamp might exist
            createdAt = Instant.ofEpochMilli(0);
        }
        distributionListModel.setCreatedAt(createdAt);

        if (restoreSettings.getVersion() >= 14) {
            boolean isArchived = row.getBoolean(Tags.TAG_DISTRIBUTION_LIST_ARCHIVED);
            distributionListModel.setConversationVisibility(
                isArchived ? ConversationVisibility.ARCHIVED : ConversationVisibility.NORMAL
            );
        }
        if (restoreSettings.getVersion() >= 22) {
            @Nullable Instant lastUpdateAt = row.getInstant(Tags.TAG_DISTRIBUTION_LAST_UPDATE);
            if (lastUpdateAt != null && lastUpdateAt.toEpochMilli() < 0) {
                // Due to a bug in older versions, backups with a negative lastUpdateAt timestamp might exist
                lastUpdateAt = Instant.ofEpochMilli(0);
            }
            distributionListModel.setLastUpdate(lastUpdateAt);
        }
        return distributionListModel;
    }

    private List<String> getGroupMemberIdentities(CSVRow row) throws ThreemaException {
        List<String> groupMemberIdentities = new ArrayList<>();
        for (String identity : row.getStrings(Tags.TAG_GROUP_MEMBERS)) {
            if (!isNullOrEmpty(identity)) {
                groupMemberIdentities.add(identity);
            }
        }
        return groupMemberIdentities;
    }

    private List<DistributionListMemberModel> createDistributionListMembers(CSVRow row, long distributionListId) throws ThreemaException {
        List<DistributionListMemberModel> res = new ArrayList<>();
        for (String identity : row.getStrings(Tags.TAG_DISTRIBUTION_MEMBERS)) {
            if (!isNullOrEmpty(identity)) {
                DistributionListMemberModel m = new DistributionListMemberModel();
                m.setDistributionListId(distributionListId);
                m.setIdentity(identity);
                m.setActive(true);
                res.add(m);
            }
        }
        return res;
    }

    @NonNull
    private ContactModelData createContactModelData(@NonNull CSVRow row, @NonNull RestoreSettings restoreSettings) throws ThreemaException {
        String identity = row.getString(Tags.TAG_CONTACT_IDENTITY);
        byte[] publicKey;
        try {
            publicKey = hexToByteArray(row.getString(Tags.TAG_CONTACT_PUBLIC_KEY));
        } catch (IllegalArgumentException e) {
            throw new ThreemaException("Failed to restore public key", e);
        }
        PredefinedContact predefinedContact = PredefinedContact.getPredefinedContact(identity);
        if (predefinedContact != null && !Arrays.equals(predefinedContact.getPublicKey(), publicKey)) {
            throw new ThreemaException("Cannot restore predefined contact where public key does not match");
        }

        String verificationString = row.getString(Tags.TAG_CONTACT_VERIFICATION_LEVEL);
        VerificationLevel verificationLevel;
        if (predefinedContact != null || verificationString.equals(VerificationLevel.FULLY_VERIFIED.name())) {
            verificationLevel = VerificationLevel.FULLY_VERIFIED;
        } else if (verificationString.equals(VerificationLevel.SERVER_VERIFIED.name())) {
            verificationLevel = VerificationLevel.SERVER_VERIFIED;
        } else {
            verificationLevel = VerificationLevel.UNVERIFIED;
        }
        String firstName = row.getString(Tags.TAG_CONTACT_FIRST_NAME);
        String lastName = row.getString(Tags.TAG_CONTACT_LAST_NAME);
        String nickname = null;
        if (restoreSettings.getVersion() >= 3) {
            nickname = row.getString(Tags.TAG_CONTACT_NICK_NAME);
        }
        AcquaintanceLevel acquaintanceLevel = AcquaintanceLevel.DIRECT;
        if (restoreSettings.getVersion() >= 13) {
            final boolean isHidden = row.getBoolean(Tags.TAG_CONTACT_HIDDEN);
            // Contacts are marked as hidden if their acquaintance level is GROUP_OR_DELETED
            acquaintanceLevel = isHidden ? AcquaintanceLevel.GROUP_OR_DELETED : AcquaintanceLevel.DIRECT;
        }
        ConversationVisibility conversationVisibility = ConversationVisibility.NORMAL;
        if (restoreSettings.getVersion() >= 14) {
            boolean isArchived = row.getBoolean(Tags.TAG_CONTACT_ARCHIVED);
            conversationVisibility = isArchived ? ConversationVisibility.ARCHIVED : ConversationVisibility.NORMAL;
        }
        if (restoreSettings.getVersion() >= 19) {
            identityIdMap.put(row.getString(Tags.TAG_CONTACT_IDENTITY_ID), identity);
        } else {
            identityIdMap.put(identity, identity);
        }
        identitiesSet.add(identity);
        Instant lastUpdate = null;
        if (restoreSettings.getVersion() >= 22) {
            lastUpdate = row.getInstant(Tags.TAG_CONTACT_LAST_UPDATE);
        }

        // The original createdAt is unknown, as it is not part of the backup, so we have to derive a value instead.
        // The value itself is never shown to the user, so it doesn't need to be perfectly accurate anyway.
        // We set it to 30 days ago such that restored contacts are never treated as "recently created".
        Instant createdAt = Instant.now().minus(30, ChronoUnit.DAYS);
        if (lastUpdate != null && lastUpdate.isBefore(createdAt)) {
            createdAt = lastUpdate;
        }

        return ContactModelData.javaCreate(
            identity,
            publicKey,
            createdAt,
            lastUpdate,
            firstName,
            lastName,
            nickname,
            IdColor.ofIdentity(identity),
            verificationLevel,
            WorkVerificationLevel.NONE,
            IdentityType.REGULAR,
            acquaintanceLevel,
            IdentityState.ACTIVE,
            BigInteger.ZERO,
            ContactSyncState.INITIAL,
            ReadReceiptPolicy.DEFAULT,
            TypingIndicatorPolicy.DEFAULT,
            conversationVisibility,
            ConversationCategory.DEFAULT,
            null,
            null,
            true,
            null,
            null,
            null,
            null,
            AvailabilityStatus.None.INSTANCE,
            null
        );
    }

    private void fillMessageModel(
        @NonNull MessageModel messageModel,
        @NonNull CSVRow row,
        @NonNull RestoreSettings restoreSettings
    ) throws ThreemaException {
        messageModel.setOutbox(row.getBoolean(Tags.TAG_MESSAGE_IS_OUTBOX));
        messageModel.setRead(row.getBoolean(Tags.TAG_MESSAGE_IS_READ));
        messageModel.setSaved(row.getBoolean(Tags.TAG_MESSAGE_IS_SAVED));

        setCommonTimestamps(messageModel, row);

        setMessageState(messageModel, row);

        setMessageContent(messageModel, row);

        tryUpdatingToNewPollId(messageModel);

        messageModel.setUid(row.getString(Tags.TAG_MESSAGE_UID));

        if (
            restoreSettings.getVersion() >= 2 &&
                row.getBoolean(Tags.TAG_MESSAGE_IS_STATUS_MESSAGE) &&
                (messageModel.getType() == null || messageModel.getType() == MessageType.TEXT)
        ) {
            messageModel.setType(MessageType.STATUS);
        }

        if (restoreSettings.getVersion() >= 10) {
            messageModel.setCaption(row.getString(Tags.TAG_MESSAGE_CAPTION));
        }

        if (restoreSettings.getVersion() >= 15) {
            String quotedMessageId = row.getString(Tags.TAG_MESSAGE_QUOTED_MESSAGE_ID);
            if (!isNullOrEmpty(quotedMessageId)) {
                messageModel.setQuotedMessageIdString(quotedMessageId);
            }
        }

        if (restoreSettings.getVersion() >= 20) {
            if (!(messageModel instanceof DistributionListMessageModel)) {
                Integer displayTags = row.getInteger(Tags.TAG_MESSAGE_DISPLAY_TAGS);
                messageModel.setDisplayTags(displayTags);
            }
        }

        var type = messageModel.getType();
        if (type != null && type.getRequiresMessageId()) {
            var messageId = extractMessageId(row);
            messageModel.setMessageId(messageId != null ? messageId : MessageId.random());
        }
    }

    private MessageId extractMessageId(@NonNull CSVRow row) throws ThreemaException {
        var apiMessageId = row.getString(Tags.TAG_MESSAGE_API_MESSAGE_ID);
        if (apiMessageId != null && !apiMessageId.isEmpty()) {
            try {
                return MessageId.fromString(apiMessageId);
            } catch (Exception e) {
                // ignore invalid message IDs
            }
        }
        return null;
    }

    private void setCommonTimestamps(
        @NonNull MessageModel messageModel,
        @NonNull CSVRow row
    ) throws ThreemaException {
        messageModel.setPostedAt(row.getInstant(Tags.TAG_MESSAGE_POSTED_AT));
        messageModel.setCreatedAt(row.getInstant(Tags.TAG_MESSAGE_CREATED_AT));

        if (restoreSettings.getVersion() >= 5) {
            messageModel.setModifiedAt(row.getInstant(Tags.TAG_MESSAGE_MODIFIED_AT));
        }

        if (restoreSettings.getVersion() >= 16) {
            messageModel.setDeliveredAt(row.getInstant(Tags.TAG_MESSAGE_DELIVERED_AT));
            messageModel.setReadAt(row.getInstant(Tags.TAG_MESSAGE_READ_AT));
        }

        // Edit/delete is only available for contact and group messages
        if (messageModel instanceof ContactMessageModel || messageModel instanceof GroupMessageModel) {
            if (restoreSettings.getVersion() >= 23) {
                messageModel.setEditedAt(row.getInstant(Tags.TAG_MESSAGE_EDITED_AT));
            }
            if (restoreSettings.getVersion() >= 24) {
                messageModel.setDeletedAt(row.getInstant(Tags.TAG_MESSAGE_DELETED_AT));
            }
        }
    }

    /**
     * Set the state for this message. If the message state is ACK/DEC
     * the correct state will be derived from the available timestamps.
     * Therefore this only leads to correct results if the timestamps on this message
     * are already set.
     * <p>
     * Note that no reaction is created in case of ACK/DEC. This has to be taken
     * care of separately see {@link #tryMapContactAckDecToReaction}.
     */
    private void setMessageState(
        @NonNull MessageModel messageModel,
        @NonNull CSVRow row
    ) throws ThreemaException {
        String messageState = row.getString(Tags.TAG_MESSAGE_MESSAGE_STATE);
        MessageState state = null;
        if (messageState.equals(MessageState.PENDING.name())) {
            state = MessageState.PENDING;
        } else if (messageState.equals(MessageState.SENDFAILED.name())) {
            state = MessageState.SENDFAILED;
        } else if (messageState.equals(MessageState.USERACK.name()) || messageState.equals(MessageState.USERDEC.name())) {
            state = messageModel.getReadAt() != null
                ? MessageState.READ
                : MessageState.DELIVERED;
        } else if (messageState.equals(MessageState.DELIVERED.name())) {
            state = MessageState.DELIVERED;
        } else if (messageState.equals(MessageState.READ.name())) {
            state = MessageState.READ;
        } else if (messageState.equals(MessageState.SENDING.name())) {
            state = MessageState.SENDING;
        } else if (messageState.equals(MessageState.SENT.name())) {
            state = MessageState.SENT;
        } else if (messageState.equals(MessageState.CONSUMED.name())) {
            state = MessageState.CONSUMED;
        } else if (messageState.equals(MessageState.FS_KEY_MISMATCH.name())) {
            state = MessageState.FS_KEY_MISMATCH;

        }
        messageModel.setState(state);
    }

    private void setMessageContent(@NonNull MessageModel messageModel, @NonNull CSVRow row) throws ThreemaException {
        MessageType messageType = MessageType.TEXT;
        @MessageContentsType int messageContentsType = MessageContentsType.UNDEFINED;
        String backupMessageType = row.getString(Tags.TAG_MESSAGE_TYPE);
        String body = row.getString(Tags.TAG_MESSAGE_BODY);

        // Transform messages with deprecated message types
        switch (backupMessageType) {
            case BackupMessageTypes.DEPRECATED_IMAGE:
                body = LegacyMessageBodyTransformer.transformImageBodyToFileBody(body);
                backupMessageType = BackupMessageTypes.FILE;
                break;
            case BackupMessageTypes.DEPRECATED_VIDEO:
                body = LegacyMessageBodyTransformer.transformVideoBodyToFileBody(body);
                backupMessageType = BackupMessageTypes.FILE;
                break;
            case BackupMessageTypes.DEPRECATED_VOICEMESSAGE:
                body = LegacyMessageBodyTransformer.transformAudioBodyToFileBody(body);
                backupMessageType = BackupMessageTypes.FILE;
                break;
        }

        if (backupMessageType.equals(BackupMessageTypes.LOCATION)) {
            messageType = MessageType.LOCATION;
            messageContentsType = MessageContentsType.LOCATION;
        } else if (backupMessageType.equals(BackupMessageTypes.DEPRECATED_CONTACT)) {
            // CONTACT messages are converted into regular text messages.
            // This may not be ideal, but we suspect that no such messages actually exist in a backup, so it shouldn't matter.
            messageContentsType = MessageContentsType.TEXT;
        } else if (backupMessageType.equals(BackupMessageTypes.POLL)) {
            messageType = MessageType.POLL;
            messageContentsType = MessageContentsType.POLL;
        } else if (backupMessageType.equals(BackupMessageTypes.FILE)) {
            messageType = MessageType.FILE;
            // get mime type from body
            if (body != null && !body.isEmpty()) {
                FileDataModel fileDataModel = FileDataModel.create(body);
                messageContentsType = MimeUtil.getContentTypeFromFileData(fileDataModel);
            } else {
                messageContentsType = MessageContentsType.FILE;
            }
        } else if (backupMessageType.equals(BackupMessageTypes.VOIP_STATUS)) {
            messageType = MessageType.VOIP_STATUS;
            messageContentsType = MessageContentsType.VOIP_STATUS;
        } else if (backupMessageType.equals(BackupMessageTypes.GROUP_CALL_STATUS)) {
            messageType = MessageType.GROUP_CALL_STATUS;
            messageContentsType = MessageContentsType.GROUP_CALL_STATUS;
        } else if (backupMessageType.equals(BackupMessageTypes.GROUP_STATUS)) {
            messageType = MessageType.GROUP_STATUS;
            messageContentsType = MessageContentsType.GROUP_STATUS;
        }
        messageModel.setType(messageType);
        messageModel.setMessageContentsType(messageContentsType);
        messageModel.setBody(body);
    }

    private void tryUpdatingToNewPollId(@NonNull MessageModel messageModel) {
        if (messageModel.getType() == MessageType.POLL) {
            // try to update to new poll id
            PollDataModel pollData = messageModel.getPollData();
            Integer pollId = this.pollOldIdMap.get(pollData.getPollId());
            if (pollId != null) {
                PollDataModel newPollData = new PollDataModel(pollData.getType(), pollId);
                messageModel.setPollData(newPollData);
            }
        }
    }

    private ContactMessageModel createMessageModel(
        @NonNull CSVRow row,
        @NonNull RestoreSettings restoreSettings
    ) throws ThreemaException {
        ContactMessageModel messageModel = new ContactMessageModel();
        this.fillMessageModel(messageModel, row, restoreSettings);

        return messageModel;
    }

    private GroupMessageModel createGroupMessageModel(CSVRow row, RestoreSettings restoreSettings) throws ThreemaException {
        GroupMessageModel messageModel = new GroupMessageModel();
        this.fillMessageModel(messageModel, row, restoreSettings);
        messageModel.setIdentity(row.getString(Tags.TAG_MESSAGE_IDENTITY));
        return messageModel;
    }

    private DistributionListMessageModel createDistributionListMessageModel(CSVRow row, RestoreSettings restoreSettings) throws ThreemaException {
        DistributionListMessageModel messageModel = new DistributionListMessageModel();
        this.fillMessageModel(messageModel, row, restoreSettings);
        messageModel.setIdentity(row.getString(Tags.TAG_MESSAGE_IDENTITY));
        return messageModel;
    }

    private boolean processCsvFile(
        @NonNull FileHeader fileHeader,
        @NonNull ProcessCsvFile processCsvFile
    ) throws IOException, RestoreCanceledException {
        try (InputStream inputStream = getZipFileInputStream(fileHeader);
             InputStreamReader inputStreamReader = new InputStreamReader(inputStream);
             CSVReader csvReader = new CSVReader(inputStreamReader, true)) {
            CSVRow row;
            while ((row = csvReader.readNextRow()) != null) {
                processCsvFile.row(row);
            }
        }
        return true;
    }

    private InputStream getZipFileInputStream(FileHeader fileHeader) {
        return zipFileWrapper.getInputStream(fileHeader);
    }

    private String formatFileSize(long sizeBytes) {
        return Formatter.formatFileSize(this, sizeBytes);
    }

    private void initProgress(long steps) {
        this.currentProgressStep = 0;
        this.progressSteps = steps;
        this.latestPercentStep = 0;
        this.startTime = System.currentTimeMillis();

        this.handleProgress();
    }

    private void updateProgress(long increment) throws RestoreCanceledException {
        if (isCanceled) {
            throw new RestoreCanceledException();
        }

        if (applyRestore) {
            this.currentProgressStep += increment;
            handleProgress();
        }
    }

    /**
     * only call progress on 100 steps
     */
    private void handleProgress() {
        int p = (int) (100d / (double) this.progressSteps * (double) this.currentProgressStep);
        if (p > this.latestPercentStep) {
            this.latestPercentStep = p;
            String remainingTimeText = getRemainingTimeText(latestPercentStep, 100);
            updatePersistentNotification(latestPercentStep, 100, false, remainingTimeText);
            LocalBroadcastManager.getInstance(this)
                .sendBroadcast(new Intent(RESTORE_PROGRESS_INTENT)
                    .putExtra(RESTORE_PROGRESS, latestPercentStep)
                    .putExtra(RESTORE_PROGRESS_STEPS, 100)
                    .putExtra(RESTORE_PROGRESS_MESSAGE, remainingTimeText)
                );
        }
    }

    public void onFinished(String message) {
        logger.info("onFinished success = {}", restoreSuccess);

        cancelPersistentNotification();

        if (restoreSuccess && userService.hasIdentity()) {
            OverrideOneTimeHintsUseCase overrideOneTimeHintsUseCase = KoinJavaComponent.get(OverrideOneTimeHintsUseCase.class);
            overrideOneTimeHintsUseCase.call();

            // In work builds, we cannot be certain whether it is safe to persist the master key already, as it might be that
            // it first needs to be protected with a remote secret.
            if (!BuildFlavor.IS_WORK) {
                try {
                    masterKeyManager.persistKeyDataIfNeeded();
                } catch (IOException e) {
                    // It is acceptable to proceed without persisting the master key, as we will try again later
                    // when the user completes the setup wizard.
                    logger.warn("Failed to persist master key after restore", e);
                }
            }

            preferenceService.setOnboardingWizardRunning(true);

            showRestoreSuccessNotification();

            if (wakeLock != null && wakeLock.isHeld()) {
                logger.debug("releasing wakelock");
                wakeLock.release();
            }

            stopForeground(true);

            globalAppState.endSpecialMode(GlobalAppState.SpecialMode.BACKUP_RESTORE);

            LocalBroadcastManager.getInstance(this)
                .sendBroadcast(new Intent(RESTORE_PROGRESS_INTENT)
                    .putExtra(RESTORE_PROGRESS, 100)
                    .putExtra(RESTORE_PROGRESS_STEPS, 100)
                );

            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                AppRestarter appRestarter = KoinJavaComponent.get(AppRestarter.class);
                appRestarter.scheduleAppRestart(2 * DateUtils.SECOND_IN_MILLIS);
            }
            stopSelf();
        } else {
            showRestoreErrorNotification(message);

            // Send broadcast so that the BackupRestoreProgressActivity can display the message
            LocalBroadcastManager.getInstance(this).sendBroadcast(
                new Intent(RESTORE_PROGRESS_INTENT).putExtra(RESTORE_PROGRESS_ERROR_MESSAGE, message)
            );

            RestoreServiceHelper helper = KoinJavaComponent.get(RestoreServiceHelper.class);
            helper.resetAppAsync();
        }
    }

    private Notification getPersistentNotification() {
        logger.debug("getPersistentNotification");

        Intent cancelIntent = RestoreService.createCancelIntent(this);
        PendingIntent cancelPendingIntent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            cancelPendingIntent = getPendingIntentForForegroundService(
                this,
                NotificationRequestCodes.RESTORE_CANCEL,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } else {
            cancelPendingIntent = getPendingIntentForService(
                this,
                NotificationRequestCodes.RESTORE_CANCEL,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        }

        notificationBuilder = new NotificationCompat.Builder(this, NotificationChannels.NOTIFICATION_CHANNEL_BACKUP_RESTORE_IN_PROGRESS)
            .setContentTitle(getString(R.string.restoring_backup))
            .setContentText(getString(R.string.please_wait))
            .setOngoing(true)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(R.drawable.ic_close_white_24dp, getString(R.string.cancel), cancelPendingIntent);

        return notificationBuilder.build();
    }

    @SuppressLint("MissingPermission")
    private void updatePersistentNotification(int currentStep, int steps, boolean indeterminate, @Nullable final String remainingTimeText) {
        logger.debug("updatePersistentNotification {} of {}", currentStep, steps);

        if (remainingTimeText != null) {
            notificationBuilder.setContentText(remainingTimeText);
        }

        notificationBuilder.setProgress(steps, currentStep, indeterminate);
        notificationManagerCompat.notify(RESTORE_NOTIFICATION_ID, notificationBuilder.build());
    }

    private String getRemainingTimeText(int currentStep, int steps) {
        final long millisPassed = System.currentTimeMillis() - startTime;
        final long millisRemaining = millisPassed * steps / currentStep - millisPassed;
        String timeRemaining = ElapsedTimeFormatter.millisecondsToString(millisRemaining);
        return String.format(getString(R.string.time_remaining), timeRemaining);
    }


    private void cancelPersistentNotification() {
        notificationManagerCompat.cancel(RESTORE_NOTIFICATION_ID);
    }

    @SuppressLint("MissingPermission")
    private void showRestoreErrorNotification(String message) {
        String contentText;

        if (!isNullOrEmpty(message)) {
            contentText = message;
        } else {
            contentText = getString(R.string.restore_error_body);
        }

        NotificationCompat.Builder builder =
            new NotificationCompat.Builder(this, NotificationChannels.NOTIFICATION_CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_notification_small)
                .setTicker(getString(R.string.restore_error_body))
                .setContentTitle(getString(R.string.restoring_backup))
                .setContentText(contentText)
                .setDefaults(Notification.DEFAULT_LIGHTS | Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(contentText))
                .setAutoCancel(false);

        notificationManagerCompat.notify(RESTORE_COMPLETION_NOTIFICATION_ID, builder.build());
    }


    @SuppressLint("MissingPermission")
    private void showRestoreSuccessNotification() {
        String text;

        NotificationCompat.Builder builder =
            new NotificationCompat.Builder(this, NotificationChannels.NOTIFICATION_CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_notification_small)
                .setTicker(getString(R.string.restore_success_body))
                .setContentTitle(getString(R.string.restoring_backup))
                .setDefaults(Notification.DEFAULT_LIGHTS | Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setAutoCancel(true);

        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
            // Android Q does not allow restart in the background
            Intent backupIntent = HomeActivity.createIntent(this);
            PendingIntent pendingIntent = getPendingIntentForActivity(
                this,
                NotificationRequestCodes.HOME_ACTIVITY,
                backupIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            builder.setContentIntent(pendingIntent);

            text = getString(R.string.restore_success_body) + "\n" + getString(R.string.tap_to_start, getString(R.string.app_name));
        } else {
            text = getString(R.string.restore_success_body);
        }

        builder.setContentText(text);
        builder.setStyle(new NotificationCompat.BigTextStyle().bigText(text));

        notificationManagerCompat.notify(RESTORE_COMPLETION_NOTIFICATION_ID, builder.build());
    }

    @NonNull
    public static Intent createIntent(@NonNull Context context, @NonNull File sourceFile, @NonNull String password) {
        return new Intent(context, RestoreService.class)
            .putExtra(RestoreService.EXTRA_RESTORE_BACKUP_FILE, sourceFile)
            .putExtra(RestoreService.EXTRA_RESTORE_BACKUP_PASSWORD, password);
    }

    @NonNull
    private static Intent createCancelIntent(@NonNull Context context) {
        return new Intent(context, RestoreService.class)
            .putExtra(EXTRA_ID_CANCEL, true);
    }
}

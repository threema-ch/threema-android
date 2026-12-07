package ch.threema.app.services;

import android.content.Context;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.widget.ImageView;

import com.bumptech.glide.RequestManager;

import org.slf4j.Logger;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import androidx.annotation.AnyThread;
import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.SparseArrayCompat;
import ch.threema.app.BuildConfig;
import ch.threema.app.R;
import ch.threema.app.di.JavaCompatSessionAware;
import ch.threema.app.eventbus.GlobalEventBuses;
import ch.threema.app.eventbus.events.GroupEvent;
import ch.threema.app.eventbus.events.MessageEvent;
import ch.threema.app.glide.AvatarOptions;
import ch.threema.app.managers.ServiceManager;
import ch.threema.app.messagereceiver.GroupMessageReceiver;
import ch.threema.app.multidevice.MultiDeviceManager;
import ch.threema.app.preference.service.PreferenceService;
import ch.threema.app.services.avatarcache.AvatarCacheService;
import ch.threema.app.services.poll.PollService;
import ch.threema.app.tasks.OutgoingGroupSyncRequestTask;
import ch.threema.app.utils.GroupFeatureSupport;
import ch.threema.app.utils.GroupUtil;
import ch.threema.app.wallpapers.WallpaperService;
import ch.threema.data.datatypes.ContactNameFormat;
import ch.threema.data.datatypes.ConversationVisibility;
import ch.threema.data.datatypes.GroupConversationId;
import ch.threema.data.datatypes.IdColor;
import ch.threema.app.utils.NameUtil;
import ch.threema.app.utils.ShortcutUtil;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.GroupIdentity;
import ch.threema.data.models.GroupModel;
import ch.threema.data.models.GroupModelData;
import ch.threema.data.models.ModelDeletedException;
import ch.threema.data.repositories.ContactModelRepository;
import ch.threema.data.repositories.GroupModelRepository;
import ch.threema.domain.models.GroupId;
import ch.threema.domain.models.MessageId;
import ch.threema.domain.models.UserState;
import ch.threema.domain.protocol.ThreemaFeature;
import ch.threema.domain.protocol.csp.messages.AbstractGroupMessage;
import ch.threema.domain.taskmanager.TaskManager;
import ch.threema.domain.taskmanager.TriggerSource;
import ch.threema.storage.ChunkedSequence;
import ch.threema.storage.factories.GroupMemberModelFactory;
import ch.threema.storage.factories.GroupMessageModelFactory;
import ch.threema.storage.factories.GroupModelFactory;
import ch.threema.storage.factories.IncomingGroupSyncRequestLogModelFactory;
import ch.threema.storage.factories.OutgoingGroupSyncRequestLogModelFactory;
import ch.threema.storage.factories.RejectedGroupMessageFactory;
import ch.threema.storage.models.ContactModel;
import ch.threema.storage.models.group.GroupMemberModel;
import ch.threema.storage.models.GroupMessageModel;
import ch.threema.storage.models.group.GroupModelOld;
import ch.threema.storage.models.MessageState;
import ch.threema.storage.models.access.Access;
import ch.threema.storage.models.access.GroupAccessModel;

import static ch.threema.common.JavaCompat.areEqual;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

public class GroupServiceImpl implements GroupService, JavaCompatSessionAware {
    private static final Logger logger = getThreemaLogger("GroupServiceImpl");

    @NonNull
    private final Context context;

    // Services
    private final @NonNull UserService userService;
    private final @NonNull ContactService contactService;
    private final @NonNull GroupModelFactory groupModelFactory;
    private final @NonNull GroupMessageModelFactory groupMessageModelFactory;
    private final @NonNull GroupMemberModelFactory groupMemberModelFactory;
    private final @NonNull RejectedGroupMessageFactory rejectedGroupMessageFactory;
    private final @NonNull OutgoingGroupSyncRequestLogModelFactory outgoingGroupSyncRequestLogModelFactory;
    private final @NonNull IncomingGroupSyncRequestLogModelFactory incomingGroupSyncRequestLogModelFactory;
    private final @NonNull AvatarCacheService avatarCacheService;
    private final @NonNull FileService fileService;
    private final @NonNull WallpaperService wallpaperService;
    private final @NonNull RingtoneService ringtoneService;
    private final @NonNull ConversationTagService conversationTagService;
    private final @NonNull PreferenceService preferenceService;
    private final @NonNull GlobalEventBuses globalEventBuses;
    private final @NonNull TaskManager taskManager;
    private final @NonNull MultiDeviceManager multiDeviceManager;

    // Model repositories
    @NonNull
    private final ContactModelRepository contactModelRepository;
    @NonNull
    private final GroupModelRepository groupModelRepository;

    // TODO(ANDR-3755): Consolidate this cache
    private final SparseArrayCompat<Map<String, IdColor>> groupParticipantColorCache;
    private final SparseArrayCompat<GroupModelOld> groupModelCache;

    public GroupServiceImpl(
        @NonNull Context context,
        @NonNull CacheService cacheService,
        @NonNull UserService userService,
        @NonNull ContactService contactService,
        @NonNull GroupModelFactory groupModelFactory,
        @NonNull GroupMessageModelFactory groupMessageModelFactory,
        @NonNull GroupMemberModelFactory groupMemberModelFactory,
        @NonNull OutgoingGroupSyncRequestLogModelFactory outgoingGroupSyncRequestLogModelFactory,
        @NonNull IncomingGroupSyncRequestLogModelFactory incomingGroupSyncRequestLogModelFactory,
        @NonNull RejectedGroupMessageFactory rejectedGroupMessageFactory,
        @NonNull AvatarCacheService avatarCacheService,
        @NonNull FileService fileService,
        @NonNull WallpaperService wallpaperService,
        @NonNull RingtoneService ringtoneService,
        @NonNull ConversationTagService conversationTagService,
        @NonNull PreferenceService preferenceService,
        @NonNull ContactModelRepository contactModelRepository,
        @NonNull GroupModelRepository groupModelRepository,
        @NonNull GlobalEventBuses globalEventBuses,
        @NonNull TaskManager taskManager,
        @NonNull MultiDeviceManager multiDeviceManager
    ) {
        this.context = context;

        this.userService = userService;
        this.contactService = contactService;
        this.groupModelFactory = groupModelFactory;
        this.groupMessageModelFactory = groupMessageModelFactory;
        this.groupMemberModelFactory = groupMemberModelFactory;
        this.outgoingGroupSyncRequestLogModelFactory = outgoingGroupSyncRequestLogModelFactory;
        this.incomingGroupSyncRequestLogModelFactory = incomingGroupSyncRequestLogModelFactory;
        this.rejectedGroupMessageFactory = rejectedGroupMessageFactory;
        this.avatarCacheService = avatarCacheService;
        this.fileService = fileService;
        this.wallpaperService = wallpaperService;
        this.ringtoneService = ringtoneService;
        this.preferenceService = preferenceService;
        this.conversationTagService = conversationTagService;
        this.globalEventBuses = globalEventBuses;
        this.taskManager = taskManager;
        this.multiDeviceManager = multiDeviceManager;

        this.contactModelRepository = contactModelRepository;
        this.groupModelRepository = groupModelRepository;

        this.groupModelCache = cacheService.getGroupModelCache();
        this.groupParticipantColorCache = cacheService.getGroupMemberColorCache();
    }

    @Override
    @NonNull
    public List<GroupModelOld> getAll() {
        return this.getAll(null);
    }

    @Override
    @NonNull
    public List<GroupModelOld> getAll(GroupFilter filter) {
        List<GroupModelOld> res = new ArrayList<>(groupModelFactory.filter(filter));

        if (filter != null && !filter.includeLeftGroups()) {
            Iterator<GroupModelOld> iterator = res.iterator();
            while (iterator.hasNext()) {
                GroupModelOld groupModel = iterator.next();
                if (!isGroupMember(groupModel)) {
                    iterator.remove();
                }
            }
        }

        for (GroupModelOld m : res) {
            this.cache(m);
        }

        return res;
    }

    /**
     * Adds the group model to the cache if it is not present yet
     */
    @Nullable
    private GroupModelOld cache(@Nullable GroupModelOld groupModel) {
        if (groupModel == null) {
            return null;
        }
        synchronized (this.groupModelCache) {
            final @Nullable GroupModelOld existingGroupModel = groupModelCache.get(groupModel.getId());
            if (existingGroupModel != null) {
                return existingGroupModel;
            }
            groupModelCache.put(groupModel.getId(), groupModel);
            return groupModel;
        }
    }

    @Override
    public void removeGroupBelongings(@NonNull GroupModel groupModel) {
        // Obtain some services through service manager
        //
        // Note: We cannot put these services in the constructor due to circular dependencies.
        // TODO(ANDR-2463): Dissolve circular dependencies
        ServiceManager serviceManager = ServiceManager.get();
        if (serviceManager == null) {
            logger.error("Missing serviceManager, cannot remove group");
            return;
        }
        final ConversationService conversationService = serviceManager.getConversationService();
        final PollService pollService = serviceManager.getPollService();

        GroupMessageReceiver messageReceiver = createReceiver(groupModel);

        // Delete polls
        pollService.remove(messageReceiver);

        // Remove all files that belong to messages of this group
        try (ChunkedSequence<GroupMessageModel> messageModels =
                 groupMessageModelFactory.getByGroupId(groupModel.getDatabaseId())) {
            for (GroupMessageModel messageModel : messageModels) {
                var messageUid = messageModel.getUid();
                if (messageUid != null) {
                    fileService.deleteMessageFiles(messageUid, false);
                }
            }
        }

        // Remove avatar
        this.fileService.removeGroupProfilePicture(groupModel);

        // Remove conversation settings (e.g. wallpaper or custom ringtones)
        final @NonNull GroupConversationId groupConversationId = new GroupConversationId(groupModel.getDatabaseId());
        try {
            this.wallpaperService.setConversationWallpaperSync(groupConversationId, WallpaperService.Wallpaper.Default.INSTANCE);
        } catch (IOException e) {
            logger.error("Failed to delete group wallpaper", e);
        }
        this.ringtoneService.removeCustomRingtone(groupConversationId);
        ShortcutUtil.deleteShareTargetShortcut(groupConversationId);
        ShortcutUtil.deletePinnedShortcut(groupConversationId);
        this.conversationTagService.removeAll(groupConversationId);
        serviceManager.getNotificationService().cancelAllConversationNotifications(groupConversationId);

        // Remove conversation
        GroupModelOld oldGroupModel = getById((int) groupModel.getDatabaseId());
        if (oldGroupModel != null) {
            conversationService.removeFromCache(oldGroupModel);
        } else {
            logger.error("Old group model is null. Cannot be removed from conversation service.");
        }

        this.groupModelCache.remove((int) groupModel.getDatabaseId());

        this.resetGroupParticipantColorCache((int) groupModel.getDatabaseId());
    }

    /**
     * Note: This action is not reflected! This should therefore only be used for testing or in
     * situations where the change does not need to be reflected.
     */
    private void remove(@NonNull final GroupModelOld groupModel) {
        // Obtain some services through service manager
        //
        // Note: We cannot put these services in the constructor due to circular dependencies.
        ServiceManager serviceManager = ServiceManager.get();
        if (serviceManager == null) {
            logger.error("Missing serviceManager, cannot remove group");
            return;
        }
        final ConversationService conversationService = serviceManager.getConversationService();
        final PollService pollService = serviceManager.getPollService();

        // Delete polls
        pollService.remove(createReceiver(groupModel));

        // Remove all messages
        try (ChunkedSequence<GroupMessageModel> messageModels = groupMessageModelFactory.getByGroupId(groupModel.getId())) {
            for (GroupMessageModel messageModel : messageModels) {
                var messageUid = messageModel.getUid();
                if (messageUid != null) {
                    fileService.deleteMessageFiles(messageUid, false);
                }
            }
        }
        groupMessageModelFactory.deleteByGroupId(groupModel.getId());

        // Remove avatar
        fileService.removeGroupProfilePicture(groupModel.getGroupIdentity(), groupModel.getId());

        // Remove conversation settings (e.g. wallpaper or custom ringtones)
        final @NonNull GroupConversationId groupConversationId = new GroupConversationId(groupModel.getId());
        try {
            this.wallpaperService.setConversationWallpaperSync(groupConversationId, WallpaperService.Wallpaper.Default.INSTANCE);
        } catch (IOException e) {
            logger.error("Failed to delete group wallpaper", e);
        }
        this.ringtoneService.removeCustomRingtone(groupConversationId);
        ShortcutUtil.deleteShareTargetShortcut(groupConversationId);
        ShortcutUtil.deletePinnedShortcut(groupConversationId);
        this.conversationTagService.removeAll(groupConversationId);

        // Remove conversation
        conversationService.removeFromCache(groupModel);

        // Delete group members
        groupMemberModelFactory.deleteByGroupId(groupModel.getId());

        // Delete group fully from database
        groupModelFactory.delete(groupModel);

        synchronized (this.groupModelCache) {
            this.groupModelCache.remove(groupModel.getId());
        }

        this.resetGroupParticipantColorCache(groupModel.getId());
    }

    @Override
    public void removeAll() {
        for (GroupModelOld g : this.getAll()) {
            this.remove(g);
        }
        //remove last request sync table

        outgoingGroupSyncRequestLogModelFactory.deleteAll();
        incomingGroupSyncRequestLogModelFactory.deleteAll();
    }


    @Override
    @Nullable
    public GroupModelOld getByGroupMessage(@NonNull final AbstractGroupMessage message) {
        return getByApiGroupIdAndCreator(message.getApiGroupId(), message.getGroupCreator());
    }

    @Override
    public void scheduleSyncRequest(@NonNull String groupCreator, @NonNull GroupId groupId) {
        taskManager.schedule(new OutgoingGroupSyncRequestTask(
                groupId, groupCreator, null
            )
        );
    }

    @Override
    @Nullable
    public GroupModelOld getByApiGroupIdAndCreator(@NonNull GroupId apiGroupId, @NonNull String creatorIdentity) {
        synchronized (this.groupModelCache) {
            @Nullable GroupModelOld model = select(
                this.groupModelCache,
                type -> apiGroupId.toString().equals(type.getApiGroupId().toString()) && creatorIdentity.equals(type.getCreatorIdentity())
            );
            if (model == null) {
                model = groupModelFactory.getByApiGroupIdAndCreator(
                    apiGroupId.toString(),
                    creatorIdentity
                );

                if (model != null) {
                    return this.cache(model);
                }
            } else {
                return model;
            }

            return null;
        }
    }

    private static <T> T select(SparseArrayCompat<T> target, Predicate<T> predicate) {
        for (int n = 0; n < target.size(); n++) {
            int key = target.keyAt(n);
            T object = target.get(key);
            if (object != null && predicate.test(object)) {
                return object;
            }
        }
        return null;
    }

    @Nullable
    @Override
    public GroupModelOld getByGroupIdentity(@NonNull GroupIdentity groupIdentity) {
        return getByApiGroupIdAndCreator(
            new GroupId(groupIdentity.getGroupId()),
            groupIdentity.getCreatorIdentity()
        );
    }

    @Override
    public @Nullable GroupModelOld getById(int groupId) {
        synchronized (this.groupModelCache) {
            GroupModelOld existingGroupModel = groupModelCache.get(groupId);
            if (existingGroupModel != null) {
                return existingGroupModel;
            }
            return this.cache(groupModelFactory.getById(groupId));
        }
    }

    @Override
    @NonNull
    public List<GroupModelOld> getByIds(@NonNull List<Integer> groupIds) {
        final @NonNull List<GroupModelOld> results = new ArrayList<>();
        if (groupIds.isEmpty()) {
            return results;
        }

        synchronized (groupModelCache) {
            final @NonNull List<Integer> groupIdsMissingInCache = new ArrayList<>();

            // try to find all in cache
            for (Integer groupId : groupIds) {
                final @Nullable GroupModelOld groupModel = groupModelCache.get(groupId);
                if (groupModel != null) {
                    results.add(groupModel);
                } else {
                    groupIdsMissingInCache.add(groupId);
                }
            }

            // happy case: all were found in cache
            if (groupIdsMissingInCache.isEmpty()) {
                return results;
            }

            // try to read all missing models from database
            final @NonNull List<GroupModelOld> groupModelsFromDb = groupModelFactory.getByIds(groupIdsMissingInCache);
            results.addAll(groupModelsFromDb);
            for (GroupModelOld groupModel : groupModelsFromDb) {
                groupModelCache.put(groupModel.getId(), groupModel);
            }
        }
        return results;
    }

    @Override
    public void runRejectedMessagesRefreshSteps(@NonNull GroupModel groupModel) {
        List<GroupMessageModel> updatedMessages;

        GroupModelData data = groupModel.liveData().getValue();

        if (data == null || !data.isMember()) {
            // If the group is marked as left, remove all reject marks and receivers requiring a re-send
            rejectedGroupMessageFactory.removeAllMessageRejectsInGroup(groupModel);

            updatedMessages = groupMessageModelFactory.getAllRejectedMessagesInGroup(groupModel);
        } else {
            // If the group is not marked left, we remove all ex-members from the reject table that
            // have rejected a message in this group. Message models that do not have any rejecting
            // member anymore after this cleanup will be updated.
            updatedMessages = new ArrayList<>();
            Set<String> members = groupModel.getRecipients();

            List<GroupMessageModel> allRejectedMessages = groupMessageModelFactory.getAllRejectedMessagesInGroup(groupModel);
            for (GroupMessageModel rejectedMessage : allRejectedMessages) {
                // Try to get the message id of the group message
                MessageId rejectedMessageId = rejectedMessage.getMessageId();
                if (rejectedMessageId == null) {
                    logger.error("message id from rejected message was unexpectedly null");
                    continue;
                }

                // Initialize the set with all identities that have rejected the message
                Set<String> rejectedNonMembers = rejectedGroupMessageFactory.getMessageRejects(
                    rejectedMessageId,
                    groupModel
                );

                // Remove all group members from the rejected receivers so that only rejects from
                // left group members are contained in this set
                boolean messageHasRejectingGroupMember = rejectedNonMembers.removeAll(members);

                // Remove ex-members from the reject list as they should not receive re-sends
                for (String receiver : rejectedNonMembers) {
                    rejectedGroupMessageFactory.removeMessageRejectByGroupAndIdentity(groupModel, receiver);
                }

                // If there are no rejected identities left, update the message state
                if (!messageHasRejectingGroupMember) {
                    updatedMessages.add(rejectedMessage);
                }
            }
        }

        // Update the state for each of the messages
        for (GroupMessageModel message : updatedMessages) {
            message.setState(MessageState.SENT);
            groupMessageModelFactory.update(message);
        }

        globalEventBuses.getMessages().emit(new MessageEvent.MessagesUpdated(updatedMessages));
    }

    @Override
    public void resetCache(int groupModelId) {
        synchronized (groupModelCache) {
            groupModelCache.remove(groupModelId);
        }
        synchronized (groupParticipantColorCache) {
            groupParticipantColorCache.remove(groupModelId);
        }
    }

    @Override
    public void removeFromCache(@NonNull GroupIdentity groupIdentity) {
        GroupModelOld groupModel = getByGroupIdentity(groupIdentity);
        if (groupModel != null) {
            resetCache(groupModel.getId());
        }
    }

    private void resetGroupParticipantColorCache(int groupModelId) {
        synchronized (this.groupParticipantColorCache) {
            this.groupParticipantColorCache.remove(groupModelId);
        }
    }

    @NonNull
    @Override
    public Set<String> getMembersWithoutUser(@NonNull GroupModelOld groupModel) {
        Set<String> otherMembers = new HashSet<>(Arrays.asList(getGroupMemberIdentities(groupModel)));
        otherMembers.remove(userService.getIdentity());
        return otherMembers;
    }

    @NonNull
    @Override
    public String[] getGroupMemberIdentities(@NonNull GroupModelOld oldGroupModel) {
        GroupModel groupModel = groupModelRepository.getByGroupIdentity(oldGroupModel.getGroupIdentity());
        if (groupModel == null) {
            return new String[]{};
        }
        GroupModelData groupModelData = groupModel.getData();
        if (groupModelData == null) {
            return new String[]{};
        }
        String myIdentity = userService.getIdentity();
        if (myIdentity == null) {
            logger.error("Cannot get group member identities if no identity is available");
            return new String[]{};
        }

        Set<String> identities = groupModelData.getAllMembers(myIdentity);
        return identities.toArray(new String[]{});
    }

    @Override
    public boolean isGroupMember(@NonNull GroupModelOld groupModel) {
        return groupModel.getUserState() == UserState.MEMBER;
    }

    @Override
    public boolean isGroupMember(@NonNull GroupModelOld groupModel, @Nullable String identity) {
        if (!isNullOrEmpty(identity)) {
            if (identity.equals(userService.getIdentity())) {
                return isGroupMember(groupModel);
            }

            for (String existingIdentity : this.getGroupMemberIdentities(groupModel)) {
                if (areEqual(existingIdentity, identity)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Get the group member models of the given group. Note that the user is not part of this list.
     */
    @NonNull
    private List<GroupMemberModel> getGroupMemberModels(@NonNull GroupModelOld groupModel) {
        List<GroupMemberModel> groupMemberModels = groupMemberModelFactory.getByGroupId(groupModel.getId());

        // Remove own identity. Note that the user's identity should never be stored as member.
        // This is just a check to ensure correct behavior even if the member list is wrong.
        String myIdentity = userService.getIdentity();
        if (groupMemberModels.removeIf(
            groupMemberModel -> myIdentity.equals(groupMemberModel.getIdentity())
        )) {
            logger.warn("User is contained as member in group");
        }

        return groupMemberModels;
    }

    @Override
    @NonNull
    public Collection<ContactModel> getMembers(@NonNull GroupModelOld groupModel) {
        return this.contactService.getByIdentities(
            Arrays.asList(getGroupMemberIdentities(groupModel))
        );
    }

    @Override
    @NonNull
    public Collection<ContactModel> getMembers(@NonNull GroupModelData groupModelData) {
        LinkedList<String> members = new LinkedList<>(groupModelData.otherMembers);
        String myIdentity = userService.getIdentity();
        if (groupModelData.isMember()) {
            members.addFirst(myIdentity);
        }
        String creatorIdentity = groupModelData.groupIdentity.getCreatorIdentity();
        if (!creatorIdentity.equals(myIdentity)) {
            members.add(creatorIdentity);
        }
        return this.contactService.getByIdentities(new ArrayList<>(members));
    }

    @Override
    @NonNull
    public String getMembersString(@Nullable GroupModelOld groupModel) {
        if (groupModel == null) {
            return "";
        }
        // Add display names or nickname of members
        Collection<ContactModel> contacts = this.getMembers(groupModel);
        List<String> names = new ArrayList<>(contacts.size());
        final @NonNull ContactNameFormat contactNameFormat = preferenceService.getContactNameFormat();
        for (ContactModel contactModel : contacts) {
            names.add(NameUtil.getContactDisplayNameOrNickname(contactModel, true, contactNameFormat));
        }
        return TextUtils.join(", ", names);
    }

    @NonNull
    @Override
    public String getMembersString(@Nullable GroupModel groupModel) {
        if (groupModel == null) {
            return "";
        }

        GroupModelData groupModelData = groupModel.getData();
        if (groupModelData == null) {
            logger.warn("Cannot get member string: Group model already deleted");
            return "";
        }

        // Add display names or nickname of members
        Collection<ContactModel> contacts = this.getMembers(groupModelData);
        List<String> names = new ArrayList<>(contacts.size());
        final @NonNull ContactNameFormat contactNameFormat = preferenceService.getContactNameFormat();
        for (ContactModel contactModel : contacts) {
            names.add(NameUtil.getContactDisplayNameOrNickname(contactModel, true, contactNameFormat));
        }
        return TextUtils.join(", ", names);
    }

    @Override
    @Nullable
    public GroupMessageReceiver createReceiver(@NonNull GroupIdentity groupIdentity) {
        final @Nullable GroupModelOld groupModel = getByGroupIdentity(groupIdentity);
        if (groupModel != null) {
            return createReceiver(groupModel);
        } else {
            return null;
        }
    }

    @Override
    @NonNull
    public GroupMessageReceiver createReceiver(@NonNull GroupModelOld groupModel) {
        return new GroupMessageReceiver(
            groupModel,
            this,
            groupMessageModelFactory,
            this.userService,
            this.contactModelRepository,
            this.groupModelRepository,
            taskManager,
            multiDeviceManager
        );
    }

    @Nullable
    @Override
    public GroupMessageReceiver createReceiver(@NonNull GroupModel groupModel) {
        GroupIdentity groupIdentity = groupModel.getGroupIdentity();
        GroupModelOld legacyGroupModel = getByApiGroupIdAndCreator(
            new GroupId(groupIdentity.getGroupId()),
            groupIdentity.getCreatorIdentity()
        );
        if (legacyGroupModel == null) {
            logger.error("Could not load legacy group model");
            return null;
        }
        return createReceiver(legacyGroupModel);
    }

    @AnyThread
    @Nullable
    @Override
    public Bitmap getAvatar(@Nullable GroupModelOld groupModel, @NonNull AvatarOptions options) {
        if (groupModel == null) {
            return null;
        }

        // If the custom avatar is requested without default fallback and there is no avatar for
        // this group, we can return null directly. Important: This is necessary to prevent glide
        // from logging an unnecessary error stack trace.
        if (options.defaultAvatarPolicy == AvatarOptions.DefaultAvatarPolicy.CUSTOM_AVATAR
            && !fileService.hasGroupProfilePicture(groupModel.getId())) {
            return null;
        }

        return avatarCacheService.getGroupAvatar(groupModel.getGroupIdentity(), options);
    }

    @Nullable
    @Override
    public Bitmap getAvatar(@Nullable GroupModel groupModel, @NonNull AvatarOptions options) {
        if (groupModel == null) {
            return null;
        }
        GroupModelOld oldGroupModel = getByGroupIdentity(groupModel.getGroupIdentity());
        if (oldGroupModel == null) {
            logger.error("Could not get group avatar because the old group model could not be found");
            return null;
        }
        return getAvatar(oldGroupModel, options);
    }

    @Override
    public int getGroupProfilePictureColor(@Nullable GroupModel groupModel) {
        if (groupModel == null) {
            return IdColor.invalid().getThemedColor(this.context);
        }

        GroupModelData groupModelData = groupModel.getData();
        if (groupModelData == null) {
            return IdColor.invalid().getThemedColor(this.context);
        }

        return groupModelData.getIdColor().getThemedColor(context);
    }

    @Override
    public void loadAvatarIntoImageView(
        @NonNull GroupModel groupModel,
        @NonNull ImageView imageView,
        @NonNull AvatarOptions options,
        @NonNull RequestManager requestManager
    ) {
        GroupModelOld oldGroupModel = getByGroupIdentity(groupModel.getGroupIdentity());
        if (oldGroupModel == null) {
            logger.error("Could load group avatar because the old group model could not be found");
            return;
        }
        loadAvatarIntoImage(oldGroupModel, imageView, options, requestManager);
    }

    @AnyThread
    @Override
    public void loadAvatarIntoImage(
        @NonNull GroupModelOld groupModel,
        @NonNull ImageView imageView,
        @NonNull AvatarOptions options,
        @NonNull RequestManager requestManager
    ) {
        avatarCacheService.loadGroupAvatarIntoImage(groupModel.getGroupIdentity(), imageView, options, requestManager);
    }

    @Override
    public @ColorInt int getAvatarColor(@Nullable GroupModelOld group) {
        return group != null
            ? group.getIdColor().getThemedColor(context)
            : IdColor.invalid().getThemedColor(this.context);
    }

    @Override
    public boolean isGroupCreator(GroupModelOld groupModel) {
        return groupModel != null
            && this.userService.getIdentity() != null
            && this.userService.isMe(groupModel.getCreatorIdentity());
    }

    @Override
    public int countMembers(@NonNull GroupModelOld oldGroupModel) {
        GroupModel groupModel = groupModelRepository.getByGroupIdentity(oldGroupModel.getGroupIdentity());
        if (groupModel == null) {
            return 0;
        }
        GroupModelData groupModelData = groupModel.getData();
        if (groupModelData == null) {
            return 0;
        }

        String myIdentity = userService.getIdentity();
        if (myIdentity == null) {
            logger.error("Cannot determine group member count if no identity exists.");
            return 0;
        }

        return groupModelData.getAllMembers(myIdentity).size();
    }

    @Override
    public boolean isNotesGroup(@NonNull GroupModelOld groupModel) {
        return
            isGroupCreator(groupModel) &&
                countMembers(groupModel) == 1;
    }

    @Override
    public int countMembersWithoutUser(@NonNull GroupModelOld oldGroupModel) {
        GroupModel groupModel = groupModelRepository.getByGroupIdentity(oldGroupModel.getGroupIdentity());
        if (groupModel == null) {
            return 0;
        }

        return groupModel.getRecipients().size();
    }

    @Override
    @NonNull
    public Map<String, IdColor> getGroupParticipantIDColors(@NonNull GroupModel model) {
        long groupDatabaseId = model.getDatabaseId();
        Map<String, IdColor> colors = groupParticipantColorCache.get((int) groupDatabaseId);
        if (colors == null || colors.isEmpty()) {
            colors = groupMemberModelFactory.getIDColors(groupDatabaseId);
            var groupData = model.getData();
            if (groupData != null) {
                var creatorIdentity = groupData.groupIdentity.getCreatorIdentity();
                var creator = contactModelRepository.getByIdentity(creatorIdentity);
                var creatorData = creator != null ? creator.getData() : null;
                var creatorIdColor = creatorData != null ? creatorData.getIdColor() : null;
                if (creatorIdColor != null) {
                    colors = new HashMap<>(colors);
                    colors.put(creatorIdentity, creatorIdColor);
                }
            }
            groupParticipantColorCache.put((int) groupDatabaseId, colors);
        }

        return colors;
    }

    @Override
    @NonNull
    public List<GroupModelOld> getGroupsContainingIdentity(@Nullable String identity) {
        final @NonNull List<GroupModelOld> results = new ArrayList<>();
        if (identity == null || identity.isEmpty() || groupModelCache == null) {
            return results;
        }

        identity = identity.toUpperCase();

        final @NonNull List<Integer> memberGroupIds = groupMemberModelFactory.getGroupIdsByIdentity(identity);
        final @NonNull List<Integer> groupIdsMissingInCache = new ArrayList<>();
        final @NonNull List<Integer> groupIds = new ArrayList<>(memberGroupIds);

        for (GroupModel groupModel : groupModelRepository.getByCreator(identity)) {
            groupIds.add((int) groupModel.getDatabaseId());
        }

        synchronized (this.groupModelCache) {
            for (int groupId : groupIds) {
                final @Nullable GroupModelOld groupModelCached = this.groupModelCache.get(groupId);
                if (groupModelCached != null) {
                    results.add(groupModelCached);
                } else {
                    groupIdsMissingInCache.add(groupId);
                }
            }
        }

        if (!groupIdsMissingInCache.isEmpty()) {
            final @NonNull List<GroupModelOld> groups = groupModelFactory.getByIds(groupIdsMissingInCache);
            for (GroupModelOld groupModel : groups) {
                final @Nullable GroupModelOld groupModelCached = cache(groupModel);
                if (groupModelCached != null) {
                    results.add(groupModelCached);
                }
            }
        }

        return results;
    }

    @Override
    public GroupAccessModel getAccess(@Nullable GroupModelOld groupModel, boolean allowEmpty) {
        GroupAccessModel groupAccessModel = new GroupAccessModel();
        if (groupModel != null) {
            // Don't allow to send and receive messages in left groups
            if (!isGroupMember(groupModel)) {
                groupAccessModel.setCanReceiveMessageAccess(new Access(
                    false,
                    R.string.you_are_not_a_member_of_this_group
                ));

                groupAccessModel.setCanSendMessageAccess(new Access(
                    false,
                    R.string.you_are_not_a_member_of_this_group
                ));
            } else if (countMembersWithoutUser(groupModel) <= 0 && !allowEmpty) {
                // Don't allow sending in empty groups (except allowEmpty is true)
                groupAccessModel.setCanReceiveMessageAccess(new Access(
                    false,
                    R.string.can_not_send_no_group_members
                ));

                groupAccessModel.setCanSendMessageAccess(new Access(
                    false,
                    R.string.can_not_send_no_group_members
                ));
            }
        }

        return groupAccessModel;
    }

    @Override
    public void unarchive(@NonNull Long groupDatabaseId, @NonNull TriggerSource triggerSource) {
        final @Nullable GroupModel groupModel = groupModelRepository.getByGroupDatabaseId(groupDatabaseId);
        if (groupModel == null) {
            logger.warn("Cannot unarchive group because its model is null");
            return;
        }
        GroupModelData groupModelData = groupModel.getData();
        if (groupModelData == null) {
            logger.warn("Cannot unarchive group because its data is null");
            return;
        }
        if (groupModelData.conversationVisibility != ConversationVisibility.ARCHIVED) {
            logger.info("Group isn't archived; nothing to do");
            return;
        }

        try {
            switch (triggerSource) {
                case LOCAL:
                case REMOTE:
                    groupModel.setConversationVisibilityFromLocalOrRemote(ConversationVisibility.NORMAL);
                    break;
                case SYNC:
                    groupModel.setConversationVisibilityFromSync(ConversationVisibility.NORMAL);
                    break;
            }
        } catch (ModelDeletedException e) {
            logger.warn("Could not unarchive group because model has been deleted", e);
        }
    }

    @Override
    public void bumpLastUpdate(@NonNull GroupModelOld groupModel) {
        GroupIdentity groupIdentity = new GroupIdentity(
            groupModel.getCreatorIdentity(),
            groupModel.getApiGroupId().toLong()
        );
        groupModelFactory.setLastUpdate(groupIdentity, Instant.now());
        globalEventBuses.getGroups().emit(new GroupEvent.GroupUpdated(groupIdentity));
    }

    @Override
    public boolean isFull(final GroupModelOld groupModel) {
        return this.countMembers(groupModel) >= BuildConfig.MAX_GROUP_SIZE;
    }

    @Override
    public void removeGroupMessageState(@NonNull GroupMessageModel messageModel, @NonNull String identityToRemove) {
        GroupModelOld groupModel = getById(messageModel.getGroupId());
        if (groupModel != null) {
            if (isGroupMember(groupModel, identityToRemove)) {
                Map<String, String> groupMessageStates = messageModel.getGroupMessageStates();
                if (groupMessageStates != null) {
                    groupMessageStates.remove(identityToRemove);
                    messageModel.setGroupMessageStates(groupMessageStates);
                }
            } else {
                logger.debug("Received state change for non-member {}", identityToRemove);
            }
        } else {
            logger.debug("Received state change for non existent group {}", messageModel.getGroupId());
        }
    }

    @Override
    public GroupFeatureSupport getFeatureSupport(@NonNull GroupModelData groupModelData, @ThreemaFeature.Feature long feature) {
        Collection<ContactModel> members = getMembers(groupModelData);

        // Remove the group creator from the list if the group creator doesn't receive any messages anyways (gateway)
        if (!GroupUtil.shouldSendMessagesToCreator(groupModelData.groupIdentity.getCreatorIdentity(), groupModelData.name)) {
            members.removeIf(member -> groupModelData.groupIdentity.getCreatorIdentity().equals(member.getIdentity()));
        }

        // Remove the user from the list
        members.removeIf(member -> userService.isMe(member.getIdentity()));

        return new GroupFeatureSupport(
            feature,
            new ArrayList<>(members)
        );
    }

    @Override
    public void resetAllNotificationTriggerPolicyOverrideFromLocal() {
        groupModelRepository.getAll().stream().forEach(
            dbGroup -> dbGroup.setNotificationTriggerPolicyOverrideFromLocal(null)
        );
    }

    @Override
    public void onSessionEndedJavaCompat() {
        groupParticipantColorCache.clear();
        groupModelCache.clear();
    }
}

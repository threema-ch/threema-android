package ch.threema.app.utils;

import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.os.Build;
import android.os.Bundle;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import ch.threema.app.AppConstants;
import ch.threema.app.BuildConfig;
import ch.threema.app.fragments.composemessage.ComposeMessageFragment;
import ch.threema.app.managers.ServiceManager;
import ch.threema.app.mediaattacher.MediaFilterQuery;
import ch.threema.app.messagereceiver.ContactMessageReceiver;
import ch.threema.app.messagereceiver.DistributionListMessageReceiver;
import ch.threema.app.messagereceiver.GroupMessageReceiver;
import ch.threema.app.messagereceiver.MessageReceiver;
import ch.threema.app.services.ContactService;
import ch.threema.app.services.DistributionListService;
import ch.threema.app.services.GroupService;
import ch.threema.app.services.MessageService;
import ch.threema.common.models.Coordinates;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.ContactConversationId;
import ch.threema.data.datatypes.ConversationId;
import ch.threema.data.datatypes.DistributionListConversationId;
import ch.threema.data.datatypes.GroupConversationId;
import ch.threema.data.models.GroupModel;
import ch.threema.storage.models.MessageModel;
import ch.threema.storage.models.ContactModel;
import ch.threema.storage.models.group.GroupModelOld;
import ch.threema.storage.models.WebClientSessionModel;
import ch.threema.storage.models.poll.PollModel;

import static android.app.PendingIntent.FLAG_MUTABLE;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

public class IntentDataUtil {
    private static final Logger logger = getThreemaLogger("IntentDataUtil");

    public static final String ACTION_LICENSE_NOT_ALLOWED = BuildConfig.APPLICATION_ID + "license_not_allowed";
    public static final String ACTION_CONTACTS_CHANGED = BuildConfig.APPLICATION_ID + "contacts_changed";
    public static final String ACTION_UPDATE_AVAILABLE = BuildConfig.APPLICATION_ID + "update_available";

    public static final String INTENT_DATA_LOCATION_LAT = "latitude";
    public static final String INTENT_DATA_LOCATION_LNG = "longitude";
    public static final String INTENT_DATA_LOCATION_NAME = "lname";
    private static final String INTENT_DATA_LOCATION_ALT = "altitude";
    private static final String INTENT_DATA_LOCATION_ACCURACY = "accuracy";
    public static final String INTENT_DATA_LOCATION_PROVIDER = "location_provider";

    private static final String INTENT_DATA_CONTACT_LIST = "contactl";
    private static final String INTENT_DATA_GROUP_LIST = "groupl";
    private static final String INTENT_DATA_DIST_LIST = "distl";

    private static final String INTENT_DATA_MESSAGE = "message";
    private static final String INTENT_DATA_URL = "url";
    private static final String INTENT_DATA_CONTACTS = "contacts";
    private static final String INTENT_DATA_MESSAGE_ID = "message_id";
    private static final String INTENT_DATA_MESSAGE_IDS = "message_ids";
    private static final String INTENT_DATA_MESSAGE_TYPE = "message_type";
    private static final String INTENT_DATA_MESSAGE_TYPES = "message_types";
    public static final String INTENT_DATA_WEB_CLIENT_SESSION_MODEL_ID = "session_model_id";
    public static final String INTENT_DATA_PAYLOAD = "payload";

    private static final String INTENT_HIDE_AFTER_UNLOCK = "hide_after_unlock";
    private static final String INTENT_DATA_POLL_ID = "ballot_id";

    public static final int PENDING_INTENT_FLAG_MUTABLE = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? FLAG_MUTABLE : 0;

    public static void append(byte[] payload, Intent intent) {
        intent.putExtra(INTENT_DATA_PAYLOAD, payload);
    }

    public static void append(ContactModel contactModel, Intent intent) {
        intent.putExtra(AppConstants.INTENT_DATA_CONTACT, contactModel.getIdentity());
    }

    public static void append(@NonNull GroupModelOld groupModel, @NonNull Intent intent) {
        intent.putExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, (long) groupModel.getId());
    }

    public static void append(@NonNull GroupModel groupModel, @NonNull Intent intent) {
        intent.putExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, groupModel.getDatabaseId());
    }

    public static void append(
        @NonNull Coordinates coordinates,
        @Nullable String provider,
        @Nullable String poiName,
        @Nullable String poiAddress,
        @NonNull Intent intent
    ) {
        intent.putExtra(INTENT_DATA_LOCATION_LAT, coordinates.getLatitude());
        intent.putExtra(INTENT_DATA_LOCATION_LNG, coordinates.getLongitude());
        intent.putExtra(INTENT_DATA_LOCATION_PROVIDER, provider);
        if (isNullOrEmpty(poiName)) {
            intent.putExtra(INTENT_DATA_LOCATION_NAME, poiAddress);
        } else {
            intent.putExtra(INTENT_DATA_LOCATION_NAME, poiName);
        }
    }

    public static void append(MessageModel messageModel, Intent intent) {
        intent.putExtra(INTENT_DATA_MESSAGE_ID, messageModel.getId());
        intent.putExtra(INTENT_DATA_MESSAGE_TYPE, messageModel.getClass().toString());
    }

    public static void append(WebClientSessionModel model, Intent intent) {
        intent.putExtra(INTENT_DATA_WEB_CLIENT_SESSION_MODEL_ID, model.getId());
    }

    public static void appendMultiple(List<MessageModel> models, Intent intent) {
        ArrayList<Integer> messageIDs = new ArrayList<>(models.size());

        for (MessageModel model : models) {
            messageIDs.add(model.getId());
        }
        intent.putExtra(INTENT_DATA_MESSAGE_IDS, messageIDs);
        intent.putExtra(INTENT_DATA_MESSAGE_TYPE, models.get(0).getClass().toString());
    }

    public static void appendMultipleMessageTypes(List<MessageModel> models, Intent intent) {
        ArrayList<Integer> messageIDs = new ArrayList<>(models.size());
        ArrayList<String> messageTypes = new ArrayList<>();

        for (MessageModel failedMessage : models) {
            messageIDs.add(failedMessage.getId());
            messageTypes.add(failedMessage.getClass().toString());
        }
        intent.putExtra(INTENT_DATA_MESSAGE_IDS, messageIDs);
        intent.putExtra(INTENT_DATA_MESSAGE_TYPES, messageTypes);
    }

    public static void append(int id, String classname, Intent intent) {
        intent.putExtra(INTENT_DATA_MESSAGE_ID, id);
        intent.putExtra(INTENT_DATA_MESSAGE_TYPE, classname);
    }

    public static void append(List<ContactModel> contacts, Intent intent) {
        String[] identities = new String[contacts.size()];
        int p = 0;
        for (ContactModel c : contacts) {
            identities[p++] = c.getIdentity();
        }

        intent.putExtra(INTENT_DATA_CONTACTS, identities);
    }

    public static Location getLocation(Intent intent) {
        Location location = new Location(intent.getStringExtra(INTENT_DATA_LOCATION_PROVIDER));
        location.setLatitude(intent.getDoubleExtra(INTENT_DATA_LOCATION_LAT, 0));
        location.setLongitude(intent.getDoubleExtra(INTENT_DATA_LOCATION_LNG, 0));
        location.setAltitude(intent.getDoubleExtra(INTENT_DATA_LOCATION_ALT, 0));
        location.setAccuracy(intent.getFloatExtra(INTENT_DATA_LOCATION_ACCURACY, 0));

        return location;
    }

    public static Intent createActionIntentLicenseNotAllowed(String message) {
        Intent intent = new Intent();
        intent.putExtra(INTENT_DATA_MESSAGE, message);
        intent.setAction(ACTION_LICENSE_NOT_ALLOWED);
        return intent;
    }

    public static Intent createActionIntentUpdateAvailable(String updateMessage, String updateUrl) {
        Intent intent = new Intent();
        intent.putExtra(INTENT_DATA_MESSAGE, updateMessage);
        intent.putExtra(INTENT_DATA_URL, updateUrl);
        intent.setAction(ACTION_UPDATE_AVAILABLE);
        return intent;
    }

    public static Intent createActionIntentHideAfterUnlock(Intent intent) {
        intent.putExtra(INTENT_HIDE_AFTER_UNLOCK, true);
        return intent;
    }

    public static boolean hideAfterUnlock(Intent intent) {
        return intent.hasExtra(INTENT_HIDE_AFTER_UNLOCK) && intent.getBooleanExtra(INTENT_HIDE_AFTER_UNLOCK, false);
    }

    public static Intent createActionIntentContactsChanged() {
        Intent intent = new Intent();
        intent.setAction(ACTION_CONTACTS_CHANGED);
        return intent;
    }

    public static String getMessage(Intent intent) {
        return intent.getStringExtra(INTENT_DATA_MESSAGE);
    }

    /**
     * @noinspection unused
     */
    // used by threema shop builds
    public static String getUrl(Intent intent) {
        return intent.getStringExtra(INTENT_DATA_URL);
    }

    public static String[] getContactIdentities(Intent intent) {
        return intent.getStringArrayExtra(INTENT_DATA_CONTACTS);
    }

    public static long getGroupDatabaseId(@Nullable Intent intent) {
        if (intent != null && intent.hasExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID)) {
            return intent.getLongExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, -1L);
        }
        return -1L;
    }

    public static long getDistributionListId(@Nullable Intent intent) {
        if (intent != null && intent.hasExtra(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID)) {
            return intent.getLongExtra(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID, -1);
        }
        return -1;
    }

    @Nullable
    public static String getIdentity(@Nullable Intent intent) {
        if (intent != null && intent.hasExtra(AppConstants.INTENT_DATA_CONTACT)) {
            return intent.getStringExtra(AppConstants.INTENT_DATA_CONTACT);
        }
        return null;
    }

    public static void append(@NonNull PollModel pollModel, @NonNull Intent intent) {
        intent.putExtra(INTENT_DATA_POLL_ID, pollModel.getId());
    }

    public static int getPollId(Intent intent) {
        if (intent.hasExtra(INTENT_DATA_POLL_ID)) {
            return intent.getIntExtra(INTENT_DATA_POLL_ID, 0);
        }

        return 0;
    }

    @Nullable
    public static String getMessageType(@NonNull Intent intent) {
        return intent.getStringExtra(INTENT_DATA_MESSAGE_TYPE);
    }

    public static int getMessageId(@NonNull Intent intent) {
        return intent.getIntExtra(INTENT_DATA_MESSAGE_ID, 0);
    }

    @Nullable
    public static ArrayList<Integer> getMessageIds(Intent intent) {
        return intent.getIntegerArrayListExtra(INTENT_DATA_MESSAGE_IDS);
    }

    @Nullable
    public static ArrayList<String> getMessageTypes(Intent intent) {
        return intent.getStringArrayListExtra(INTENT_DATA_MESSAGE_TYPES);
    }

    @Nullable
    public static MessageModel getMessageModel(@Nullable Intent intent, @Nullable MessageService messageService) {
        if (intent != null && messageService != null) {
            final int id = getMessageId(intent);
            final @Nullable String type = getMessageType(intent);
            return messageService.getMessageModelFromId(id, type);
        }
        return null;
    }

    @NonNull
    public static ArrayList<MessageModel> getMessageModels(Intent intent, MessageService messageService) {
        ArrayList<Integer> messageIDs = getMessageIds(intent);
        ArrayList<String> messageTypes = getMessageTypes(intent);
        if (messageIDs == null || messageTypes == null) {
            return new ArrayList<>();
        }
        ArrayList<MessageModel> messageModels = new ArrayList<>(messageIDs.size());

        Iterator<Integer> ids = messageIDs.iterator();
        Iterator<String> types = messageTypes.iterator();

        while (ids.hasNext() && types.hasNext()) {
            var messageModel = messageService.getMessageModelFromId(ids.next(), types.next());
            if (messageModel != null) {
                messageModels.add(messageModel);
            }
        }
        return messageModels;
    }

    @Nullable
    public static MessageReceiver<?> getMessageReceiverFromIntent(@NonNull Context context, @NonNull Intent intent) {
        final @Nullable ServiceManager serviceManager = ServiceManager.get();
        @NonNull ContactService contactService;
        @NonNull GroupService groupService;
        @NonNull DistributionListService distributionListService;
        try {
            contactService = serviceManager.getContactService();
            groupService = serviceManager.getGroupService();
            distributionListService = serviceManager.getDistributionListService();
        } catch (Exception e) {
            return null;
        }
        final @Nullable String identity = ContactLookupUtil.getIdentityFromContactViewIntent(context, intent);
        if (identity != null) {
            return contactService.createReceiver(identity);
        }
        return getMessageReceiverFromExtras(intent.getExtras(), contactService, groupService, distributionListService);
    }

    /**
     * Copy the message receiver from one intent to the other.
     *
     * @param context    the context
     * @param fromIntent the intent where the message receiver is copied from
     * @param toIntent   the intent where the message receiver is copied to
     * @return {@code true} if copying the message receiver was successful, {@code false} otherwise
     */
    public static boolean copyMessageReceiverFromIntentToIntent(@NonNull Context context, @Nullable Intent fromIntent, @Nullable Intent toIntent) {
        if (fromIntent == null || toIntent == null) {
            logger.warn("fromIntent or toIntent is null: {} {}", fromIntent == null, toIntent == null);
            return false;
        }

        @SuppressWarnings("rawtypes") MessageReceiver messageReceiver = getMessageReceiverFromIntent(context, fromIntent);
        if (messageReceiver == null) {
            logger.warn("messageReceiver is null");
            return false;
        }

        addMessageReceiverToIntent(toIntent, messageReceiver);

        return true;
    }

    @Nullable
    public static MessageReceiver getMessageReceiverFromExtras(
        @Nullable Bundle extras,
        @NonNull ContactService contactService,
        @NonNull GroupService groupService,
        @NonNull DistributionListService distributionListService
    ) {
        if (extras == null) {
            return null;
        }
        if (extras.containsKey(AppConstants.INTENT_DATA_CONTACT)) {
            final @Nullable String cIdentity = extras.getString(AppConstants.INTENT_DATA_CONTACT);
            if (cIdentity != null) {
                return contactService.createReceiver(cIdentity);
            }
        } else if (extras.containsKey(AppConstants.INTENT_DATA_GROUP_DATABASE_ID)) {
            final int groupId = (int) extras.getLong(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, -1L);
            final @Nullable GroupModelOld groupModel = (groupId != -1L)
                ? groupService.getById(groupId)
                : null;
            if (groupModel != null) {
                return groupService.createReceiver(groupModel);
            }
        } else if (extras.containsKey(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID)) {
            final long distId = extras.getLong(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID, -1L);
            return distributionListService.createReceiver(distId);
        }
        return null;
    }

    /**
     * Get a list of message receivers from an intent
     *
     * @return ArrayList of MessageReceivers
     */
    @Nullable
    public static ArrayList<MessageReceiver> getMessageReceiversFromIntent(@NonNull Intent intent) {
        final @Nullable ServiceManager serviceManager = ServiceManager.get();
        @NonNull ContactService contactService;
        @NonNull GroupService groupService;
        @NonNull DistributionListService distributionListService;
        try {
            contactService = serviceManager.getContactService();
            groupService = serviceManager.getGroupService();
            distributionListService = serviceManager.getDistributionListService();
        } catch (Exception e) {
            return null;
        }

        final @NonNull ArrayList<MessageReceiver> messageReceivers = new ArrayList<>();

        if (intent.hasExtra(INTENT_DATA_CONTACT_LIST)) {
            final @Nullable ArrayList<String> contactIdentities = intent.getStringArrayListExtra(INTENT_DATA_CONTACT_LIST);
            if (contactIdentities != null) {
                for (final @Nullable String contactIdentity : contactIdentities) {
                    final @Nullable ContactMessageReceiver contactMessageReceiver = contactIdentity != null
                        ? contactService.createReceiver(contactIdentity)
                        : null;
                    if (contactMessageReceiver != null) {
                        messageReceivers.add(contactMessageReceiver);
                    }
                }
            }
        }
        if (intent.hasExtra(INTENT_DATA_GROUP_LIST)) {
            final @Nullable ArrayList<Integer> groupIds = intent.getIntegerArrayListExtra(INTENT_DATA_GROUP_LIST);
            if (groupIds != null) {
                for (final int groupId : groupIds) {
                    final @Nullable GroupModelOld groupModelOld = groupService.getById(groupId);
                    if (groupModelOld != null) {
                        final @NonNull GroupMessageReceiver groupMessageReceiver = groupService.createReceiver(groupModelOld);
                        messageReceivers.add(groupMessageReceiver);
                    }
                }
            }
        }
        if (intent.hasExtra(INTENT_DATA_DIST_LIST)) {
            final @Nullable ArrayList<Long> distributionListIds = (ArrayList<Long>) intent.getSerializableExtra(INTENT_DATA_DIST_LIST);
            if (distributionListIds != null) {
                for (final @Nullable Long distributionListId : distributionListIds) {
                    final @Nullable DistributionListMessageReceiver distributionListMessageReceiver = distributionListId != null
                        ? distributionListService.createReceiver(distributionListId)
                        : null;
                    if (distributionListMessageReceiver != null) {
                        messageReceivers.add(distributionListMessageReceiver);
                    }
                }
            }
        }
        return messageReceivers;
    }

    public static void addMessageReceiverToIntent(@NonNull Intent intent, @NonNull MessageReceiver messageReceiver) {
        switch (messageReceiver.getType()) {
            case MessageReceiver.Type_CONTACT:
                intent.putExtra(AppConstants.INTENT_DATA_CONTACT, ((ContactMessageReceiver) messageReceiver).getContact().getIdentity());
                break;
            case MessageReceiver.Type_GROUP:
                intent.putExtra(AppConstants.INTENT_DATA_GROUP_DATABASE_ID, (long) ((GroupMessageReceiver) messageReceiver).getGroup().getId());
                break;
            case MessageReceiver.Type_DISTRIBUTION_LIST:
                intent.putExtra(AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID, ((DistributionListMessageReceiver) messageReceiver).getDistributionList().getId());
                break;
            default:
                break;
        }
    }

    public static void addConversationIdToIntent(@NonNull Intent intent, @NonNull ConversationId conversationId) {
        if (conversationId instanceof ContactConversationId) {
            intent.putExtra(
                AppConstants.INTENT_DATA_CONTACT,
                ((ContactConversationId) conversationId).identity
            );
        } else if (conversationId instanceof GroupConversationId) {
            intent.putExtra(
                AppConstants.INTENT_DATA_GROUP_DATABASE_ID,
                ((GroupConversationId) conversationId).groupDatabaseId
            );
        } else if (conversationId instanceof DistributionListConversationId) {
            intent.putExtra(
                AppConstants.INTENT_DATA_DISTRIBUTION_LIST_ID,
                ((DistributionListConversationId) conversationId).distributionListId
            );
        }
    }

    /**
     * Add extras to an existing intent representing a list of MessageReceivers
     */
    public static Intent addMessageReceiversToIntent(@NonNull Intent intent, @NonNull MessageReceiver[] messageReceivers) {
        final @NonNull ArrayList<String> contactIdentities = new ArrayList<>();
        final @NonNull ArrayList<Integer> groupIds = new ArrayList<>();
        final @NonNull ArrayList<Long> distributionListIds = new ArrayList<>();

        for (final @Nullable MessageReceiver messageReceiver : messageReceivers) {
            if (messageReceiver != null) {
                switch (messageReceiver.getType()) {
                    case MessageReceiver.Type_CONTACT:
                        contactIdentities.add(((ContactMessageReceiver) messageReceiver).getContact().getIdentity());
                        break;
                    case MessageReceiver.Type_GROUP:
                        groupIds.add(((GroupMessageReceiver) messageReceiver).getGroup().getId());
                        break;
                    case MessageReceiver.Type_DISTRIBUTION_LIST:
                        distributionListIds.add(((DistributionListMessageReceiver) messageReceiver).getDistributionList().getId());
                        break;
                    default:
                        break;
                }
            }
        }

        if (!contactIdentities.isEmpty()) {
            intent.putExtra(INTENT_DATA_CONTACT_LIST, contactIdentities);
        }
        if (!groupIds.isEmpty()) {
            intent.putExtra(INTENT_DATA_GROUP_LIST, groupIds);
        }
        if (!distributionListIds.isEmpty()) {
            intent.putExtra(INTENT_DATA_DIST_LIST, distributionListIds);
        }

        return intent;
    }

    public static MessageModel getMessageModelFromReceiver(Intent intent, MessageReceiver messageReceiver) {
        ServiceManager serviceManager = ServiceManager.get();
        MessageService messageService;
        try {
            messageService = serviceManager.getMessageService();
        } catch (Exception e) {
            return null;
        }

        if (intent.hasExtra(AppConstants.INTENT_DATA_MESSAGE_ID)) {
            int id = intent.getIntExtra(AppConstants.INTENT_DATA_MESSAGE_ID, -1);

            if (id >= 0) {
                if (messageReceiver.getType() == MessageReceiver.Type_CONTACT) {
                    return messageService.getContactMessageModel(id);
                } else if (messageReceiver.getType() == MessageReceiver.Type_GROUP) {
                    return messageService.getGroupMessageModel(id);
                }
            }
        }
        return null;
    }

    /**
     * get the payload byte array or null
     */
    public static byte[] getPayload(Intent intent) {
        return intent.hasExtra(INTENT_DATA_PAYLOAD) ?
            intent.getByteArrayExtra(INTENT_DATA_PAYLOAD)
            : null;
    }

    public static MediaFilterQuery getLastMediaFilterFromIntent(Intent intent) {
        if (intent.getStringExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_SEARCH_QUERY) != null) {
            return new MediaFilterQuery(intent.getStringExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_SEARCH_QUERY),
                intent.getIntExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_TYPE_QUERY, -1));
        }
        return null;
    }

    public static Intent addLastMediaFilterToIntent(Intent intent, MediaFilterQuery mediaFilterQuery) {
        intent.putExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_SEARCH_QUERY, mediaFilterQuery.getQuery());
        intent.putExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_TYPE_QUERY, mediaFilterQuery.getType());
        return intent;
    }

    public static Intent addLastMediaFilterToIntent(Intent intent, String query, int type) {
        intent.putExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_SEARCH_QUERY, query);
        intent.putExtra(ComposeMessageFragment.EXTRA_LAST_MEDIA_TYPE_QUERY, type);
        return intent;
    }

}


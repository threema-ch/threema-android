package ch.threema.app.services;

import android.util.SparseArray;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import androidx.annotation.NonNull;
import androidx.collection.SparseArrayCompat;

import ch.threema.app.di.JavaCompatSessionAware;
import ch.threema.data.datatypes.IdColor;
import ch.threema.storage.models.ContactModel;
import ch.threema.storage.models.ConversationModel;
import ch.threema.storage.models.DistributionListMessageModel;
import ch.threema.storage.models.GroupMessageModel;
import ch.threema.storage.models.group.GroupModelOld;
import ch.threema.storage.models.ContactMessageModel;
import ch.threema.storage.models.poll.PollModel;
import ch.threema.storage.models.poll.LinkPollModel;

public class CacheService implements JavaCompatSessionAware {
    private final @NonNull Collection<ContactMessageModel> contactMessageModelCache = new HashSet<>();
    private final @NonNull Collection<DistributionListMessageModel> distributionListMessageCache = new HashSet<>();
    private final @NonNull SparseArrayCompat<GroupModelOld> groupModelCache = new SparseArrayCompat<>();
    private final @NonNull Collection<GroupMessageModel> groupMessageModelCache = new HashSet<>();
    private final @NonNull List<ConversationModel> conversationModelCache = new ArrayList<>();
    private final @NonNull SparseArrayCompat<Map<String, IdColor>> groupMemberColorCache = new SparseArrayCompat<>();
    private final @NonNull SparseArray<PollModel> pollModelCache = new SparseArray<>();
    private final @NonNull SparseArray<LinkPollModel> linkPollModelCache = new SparseArray<>();
    private final @NonNull Map<String, ContactModel> contactModelCache = new HashMap<>();

    public @NonNull List<ConversationModel> getConversationModelCache() {
        return this.conversationModelCache;
    }

    public @NonNull Collection<ContactMessageModel> getContactMessageModelCache() {
        return this.contactMessageModelCache;
    }

    public @NonNull SparseArrayCompat<GroupModelOld> getGroupModelCache() {
        return this.groupModelCache;
    }

    public @NonNull Collection<GroupMessageModel> getGroupMessageModelCache() {
        return this.groupMessageModelCache;
    }

    public @NonNull Collection<DistributionListMessageModel> getDistributionListMessageCache() {
        return this.distributionListMessageCache;
    }

    public @NonNull SparseArrayCompat<Map<String, IdColor>> getGroupMemberColorCache() {
        return this.groupMemberColorCache;
    }

    public @NonNull Map<String, ContactModel> getContactModelCache() {
        return this.contactModelCache;
    }

    public @NonNull SparseArray<PollModel> getPollModelCache() {
        return this.pollModelCache;
    }

    public @NonNull SparseArray<LinkPollModel> getLinkPollModelCache() {
        return this.linkPollModelCache;
    }

    @Override
    public void onSessionEndedJavaCompat() {
        contactMessageModelCache.clear();
        distributionListMessageCache.clear();
        groupModelCache.clear();
        groupMessageModelCache.clear();
        conversationModelCache.clear();
        groupMemberColorCache.clear();
        pollModelCache.clear();
        linkPollModelCache.clear();
        contactModelCache.clear();
    }
}

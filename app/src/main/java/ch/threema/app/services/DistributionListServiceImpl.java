package ch.threema.app.services;

import android.content.Context;
import android.graphics.Bitmap;
import android.widget.ImageView;

import com.bumptech.glide.RequestManager;

import org.slf4j.Logger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import ch.threema.app.eventbus.GlobalEventBuses;
import ch.threema.app.eventbus.events.DistributionListEvent;
import ch.threema.app.glide.AvatarOptions;
import ch.threema.app.managers.ServiceManager;
import ch.threema.app.messagereceiver.DistributionListMessageReceiver;
import ch.threema.app.preference.service.PreferenceService;
import ch.threema.app.services.avatarcache.AvatarCacheService;
import ch.threema.app.utils.NameUtil;
import ch.threema.app.utils.ShortcutUtil;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.ContactNameFormat;
import ch.threema.data.datatypes.ConversationCategory;
import ch.threema.data.datatypes.ConversationVisibility;
import ch.threema.data.datatypes.DistributionListConversationId;
import ch.threema.storage.factories.DistributionListMemberModelFactory;
import ch.threema.storage.factories.DistributionListMessageModelFactory;
import ch.threema.storage.factories.DistributionListModelFactory;
import ch.threema.storage.models.ContactModel;
import ch.threema.storage.models.DistributionListMemberModel;
import ch.threema.storage.models.DistributionListModel;
import ch.threema.data.datatypes.IdColor;

public class DistributionListServiceImpl implements DistributionListService {
    private static final Logger logger = getThreemaLogger("DistributionListServiceImpl");

    private final Context context;
    private final AvatarCacheService avatarCacheService;
    @NonNull
    private final DistributionListMessageModelFactory distributionListMessageModelFactory;
    @NonNull
    private final DistributionListModelFactory distributionListModelFactory;
    @NonNull
    private final DistributionListMemberModelFactory distributionListMemberModelFactory;
    @NonNull
    private final ContactService contactService;
    @NonNull
    private final ConversationTagService conversationTagService;
    @NonNull
    private final PreferenceService preferenceService;
    @NonNull
    private final GlobalEventBuses globalEventBuses;

    public DistributionListServiceImpl(
        @NonNull Context context,
        @NonNull AvatarCacheService avatarCacheService,
        @NonNull DistributionListMessageModelFactory distributionListMessageModelFactory,
        @NonNull DistributionListModelFactory distributionListModelFactory,
        @NonNull DistributionListMemberModelFactory distributionListMemberModelFactory,
        @NonNull ContactService contactService,
        @NonNull ConversationTagService conversationTagService,
        @NonNull PreferenceService preferenceService,
        @NonNull GlobalEventBuses globalEventBuses
    ) {
        this.context = context;
        this.avatarCacheService = avatarCacheService;
        this.distributionListMessageModelFactory = distributionListMessageModelFactory;
        this.distributionListModelFactory = distributionListModelFactory;
        this.distributionListMemberModelFactory = distributionListMemberModelFactory;
        this.contactService = contactService;
        this.conversationTagService = conversationTagService;
        this.preferenceService = preferenceService;
        this.globalEventBuses = globalEventBuses;
    }

    @Override
    @Nullable
    public DistributionListModel getById(long id) {
        return distributionListModelFactory.getById(id);
    }

    @Override
    public boolean existsById(long id) {
        return distributionListModelFactory.existsById(id);
    }

    @Override
    public boolean existsAnyById(@NonNull Set<Long> ids) {
        return distributionListModelFactory.existsAnyById(ids);
    }

    @NonNull
    public List<DistributionListModel> getByIds(@NonNull List<Long> ids) {
        return distributionListModelFactory.getByIds(ids);
    }

    @Override
    public boolean allExist(@NonNull Set<Long> ids) {
        if (ids.isEmpty()) {
            return true;
        }
        return distributionListModelFactory.allExist(ids);
    }

    @NonNull
    public List<DistributionListModel> getAllArchived() {
        return distributionListModelFactory.getAllArchived();
    }

    @NonNull
    public Set<Long> getAllNonAdHocIds() {
        return distributionListModelFactory.getAllNonAdHocIds();
    }

    @Override
    public DistributionListModel createDistributionList(
        @Nullable String name,
        @NonNull String[] memberIdentities
    ) {
        return createDistributionList(name, memberIdentities, false);
    }

    @Override
    public DistributionListModel createDistributionList(
        @Nullable String name,
        @NonNull String[] memberIdentities,
        boolean isAdHocDistributionList
    ) {
        // Create group model in database
        final Instant now = Instant.now();
        final DistributionListModel distributionListModel = new DistributionListModel()
            .setName(name)
            .setCreatedAt(now)
            .setLastUpdate(now)
            .setAdHocDistributionList(isAdHocDistributionList);
        distributionListModelFactory.create(
            distributionListModel
        );

        // Add members to distribution list
        for (String identity : memberIdentities) {
            this.addMemberToDistributionList(distributionListModel, identity);
        }

        // Notify event bus
        globalEventBuses.getDistributionLists().emit(new DistributionListEvent.NewDistributionList(distributionListModel));

        return distributionListModel;
    }

    @Override
    public void persistDistributionListModel(
        @NonNull DistributionListModel distributionListModel,
        @NonNull Set<String> members
    ) {
        if (members.isEmpty()) {
            throw new IllegalArgumentException("Cannot persist distribution list model without members");
        }
        if (getById(distributionListModel.getId()) != null) {
            throw new IllegalArgumentException("Cannot persist distribution list model with existing id");
        }
        distributionListModelFactory.persist(
            distributionListModel
        );
        for (String memberIdentity : members) {
            addMemberToDistributionList(distributionListModel, memberIdentity);
        }
    }

    @Override
    public DistributionListModel updateDistributionList(final DistributionListModel distributionListModel, String name, String[] memberIdentities) {
        distributionListModel.setName(name);

        //create
        distributionListModelFactory.update(
            distributionListModel
        );

        if (this.removeMembers(distributionListModel)) {
            for (String identity : memberIdentities) {
                this.addMemberToDistributionList(distributionListModel, identity);
            }
        }

        globalEventBuses.getDistributionLists().emit(new DistributionListEvent.DistributionListUpdated(distributionListModel));
        return distributionListModel;
    }

    @Nullable
    @Override
    public Bitmap getAvatar(@Nullable Long distributionListId, @Nullable AvatarOptions options) {
        return avatarCacheService.getDistributionListAvatarLow(distributionListId);
    }

    @Override
    public void loadAvatarIntoImage(
        @NonNull Long distributionListId,
        @NonNull ImageView imageView,
        @NonNull AvatarOptions options,
        @NonNull RequestManager requestManager
    ) {
        avatarCacheService.loadDistributionListAvatarIntoImage(distributionListId, imageView, options, requestManager);
    }

    @Override
    public @ColorInt int getAvatarColor(@Nullable Long distributionListId) {
        if (distributionListId == null) {
            return IdColor.invalid().getThemedColor(context);
        }
        final @Nullable DistributionListModel distributionList = getById(distributionListId);
        if (distributionList != null) {
            return distributionList.getIdColor().getThemedColor(context);
        }
        return IdColor.invalid().getThemedColor(context);
    }

    @Override
    public void addMemberToDistributionList(DistributionListModel distributionListModel, String identity) {
        DistributionListMemberModel distributionListMemberModel = distributionListMemberModelFactory.getByDistributionListIdAndIdentity(
            distributionListModel.getId(),
            identity
        );
        if (distributionListMemberModel == null) {
            distributionListMemberModel = new DistributionListMemberModel();
        }
        distributionListMemberModel
            .setDistributionListId(distributionListModel.getId())
            .setIdentity(identity)
            .setActive(true);

        if (distributionListMemberModel.getId() > 0) {
            distributionListMemberModelFactory.update(
                distributionListMemberModel
            );
        } else {
            distributionListMemberModelFactory.create(
                distributionListMemberModel
            );
        }
    }

    @Override
    public boolean remove(final DistributionListModel distributionListModel) {
        // Obtain some services through service manager
        //
        // Note: We cannot put these services in the constructor due to circular dependencies.
        ServiceManager serviceManager = ServiceManager.get();
        if (serviceManager == null) {
            logger.error("Missing serviceManager, cannot remove distribution list");
            return false;
        }
        final ConversationService conversationService = serviceManager.getConversationService();

        // Remove distribution list members
        if (!this.removeMembers(distributionListModel)) {
            return false;
        }

        // Delete shortcuts
        final @NonNull DistributionListConversationId distributionListConversationId = new DistributionListConversationId(
            distributionListModel.getId()
        );
        ShortcutUtil.deleteShareTargetShortcut(distributionListConversationId);
        ShortcutUtil.deletePinnedShortcut(distributionListConversationId);

        // Remove conversation
        conversationService.removeFromCache(distributionListModel);

        // Remove conversation tags
        conversationTagService.removeAll(distributionListConversationId);

        // Delete distribution list fully from database
        distributionListModelFactory.delete(distributionListModel);

        // Notify event bus
        globalEventBuses.getDistributionLists().emit(new DistributionListEvent.DistributionListRemoved(distributionListModel));

        return true;
    }

    private boolean removeMembers(DistributionListModel distributionListModel) {
        distributionListMemberModelFactory.deleteByDistributionListId(distributionListModel.getId());
        return true;
    }

    @Override
    public boolean removeAll() {
        distributionListMemberModelFactory.deleteAll();
        distributionListMessageModelFactory.deleteAll();
        distributionListModelFactory.deleteAll();
        return true;
    }

    @Override
    public String[] getDistributionListIdentities(DistributionListModel distributionListModel) {
        List<DistributionListMemberModel> memberModels = this.getDistributionListMembers(distributionListModel);
        if (memberModels != null) {
            String[] res = new String[memberModels.size()];
            for (int n = 0; n < res.length; n++) {
                res[n] = memberModels.get(n).getIdentity();
            }
            return res;
        }

        return null;
    }


    @Override
    public List<DistributionListMemberModel> getDistributionListMembers(DistributionListModel distributionListModel) {
        return distributionListMemberModelFactory.getByDistributionListId(
            distributionListModel.getId()
        );
    }

    @Override
    public List<DistributionListModel> getAll() {
        return this.getAll(null);
    }

    @Override
    public List<DistributionListModel> getAll(DistributionListFilter filter) {
        return distributionListModelFactory.filter(
            filter
        );
    }

    @Override
    public List<ContactModel> getMembers(@Nullable DistributionListModel distributionListModel) {
        List<ContactModel> contactModels = new ArrayList<>();
        if (distributionListModel != null) {
            for (DistributionListMemberModel distributionListMemberModel : this.getDistributionListMembers(distributionListModel)) {
                ContactModel contactModel = this.contactService.getByIdentity(distributionListMemberModel.getIdentity());
                if (contactModel != null) {
                    contactModels.add(contactModel);
                }
            }
        }
        return contactModels;
    }

    @NonNull
    @Override
    public String getMembersString(@Nullable DistributionListModel distributionListModel) {
        StringBuilder builder = new StringBuilder();
        final @NonNull ContactNameFormat contactNameFormat = preferenceService.getContactNameFormat();
        for (final ContactModel contactModel : getMembers(distributionListModel)) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(
                NameUtil.getContactDisplayNameOrNickname(
                    contactModel,
                    true,
                    contactNameFormat
                )
            );
        }
        return builder.toString();
    }

    @Override
    @Nullable
    public DistributionListMessageReceiver createReceiver(long distributionListId) {
        final @Nullable DistributionListModel distributionListModel = getById(distributionListId);
        if (distributionListModel != null) {
            return createReceiver(distributionListModel);
        } else {
            return null;
        }
    }

    @Override
    @NonNull
    public DistributionListMessageReceiver createReceiver(@NonNull DistributionListModel distributionListModel) {
        return new DistributionListMessageReceiver(
            distributionListMessageModelFactory,
            this.contactService,
            distributionListModel,
            this
        );
    }

    @Override
    public void archive(@NonNull DistributionListModel distributionListModel) {
        if (distributionListModel.isArchived()) {
            return;
        }

        setConversationVisibility(distributionListModel, ConversationVisibility.ARCHIVED);
    }

    @Override
    public void unarchive(@NonNull DistributionListModel distributionListModel) {
        if (!distributionListModel.isArchived()) {
            return;
        }

        setConversationVisibility(distributionListModel, ConversationVisibility.NORMAL);
    }

    @Override
    public void pin(@NonNull DistributionListModel distributionListModel) {
        if (distributionListModel.getConversationVisibility() == ConversationVisibility.PINNED) {
            return;
        }

        setConversationVisibility(distributionListModel, ConversationVisibility.PINNED);
    }

    @Override
    public void unpin(@NonNull DistributionListModel distributionListModel) {
        if (distributionListModel.getConversationVisibility() != ConversationVisibility.PINNED) {
            return;
        }

        setConversationVisibility(distributionListModel, ConversationVisibility.NORMAL);
    }

    @Override
    public void setConversationVisibility(@NonNull DistributionListModel distributionListModel, @NonNull ConversationVisibility conversationVisibility) {
        if (distributionListModel.getConversationVisibility() == conversationVisibility) {
            return;
        }

        distributionListModel.setConversationVisibility(conversationVisibility);
        save(distributionListModel);

        globalEventBuses.getDistributionLists().emit(new DistributionListEvent.DistributionListUpdated(distributionListModel));
    }

    @Override
    public void setConversationCategory(@NonNull DistributionListModel distributionListModel, @NonNull ConversationCategory conversationCategory) {
        if (distributionListModel.getConversationCategory() == conversationCategory) {
            return;
        }

        distributionListModel.setConversationCategory(conversationCategory);
        save(distributionListModel);

        globalEventBuses.getDistributionLists().emit(new DistributionListEvent.DistributionListUpdated(distributionListModel));
    }

    @Override
    public void bumpLastUpdate(@NonNull DistributionListModel distributionListModel) {
        distributionListModel.setLastUpdate(Instant.now());
        save(distributionListModel);
        globalEventBuses.getDistributionLists().emit(new DistributionListEvent.DistributionListUpdated(distributionListModel));
    }

    private void save(DistributionListModel distributionListModel) {
        distributionListModelFactory.createOrUpdate(
            distributionListModel
        );
    }
}

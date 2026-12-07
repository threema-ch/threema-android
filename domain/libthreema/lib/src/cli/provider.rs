//! In-memory providers for the CLI.

use core::cell::RefCell;
#[cfg(all(test, feature = "slow_tests"))]
use std::sync::MutexGuard;
use std::{
    collections::{HashMap, HashSet},
    rc::Rc,
    sync::{Arc, Mutex},
    vec::IntoIter,
};

use derive_builder::Builder;
use duplicate::duplicate_item;
use tracing::warn;

use crate::{
    common::{
        ConversationId, ConversationType, DistributionListId, GroupIdentity, HashedNonce, MessageId,
        ThreemaId,
    },
    csp_e2e::CspE2eProtocolProviders,
    data_backup::task::DataBackupProviders,
    model::{
        contact::{Contact, ContactProvider, ContactUpdate, ContactWithProfilePictures},
        conversation::ConversationProvider,
        distribution_list::{DistributionList, DistributionListProvider},
        group::{Group, GroupMembershipFilter, GroupProvider, GroupUpdate, GroupWithProfilePicture},
        message::{MessageState, MessageStateMetadata, MessageStateUpdate, MessageStateUpdateApplyContext},
        poll::{Poll, PollId, PollProvider, PollVotes},
        profile::ProfilePicture,
        settings::{Settings, SettingsProvider, SettingsUpdate},
        user_profile::{UserProfile, UserProfileProvider},
    },
    protobuf,
    provider::{BatchIterator, NonceProvider, ProviderError, ShortcutProvider},
    utils::{
        sync::MutexPoisonPanic as _,
        update::{Apply as _, TryApply as _},
    },
};

struct InMemoryDbBatchIterator<T, const BATCH_SIZE: usize>(IntoIter<T>);
impl<T, const BATCH_SIZE: usize> BatchIterator<T> for InMemoryDbBatchIterator<T, BATCH_SIZE> {
    fn next(&mut self) -> Result<Option<Vec<T>>, ProviderError> {
        let batch = self.0.by_ref().take(BATCH_SIZE).collect::<Vec<_>>();
        if batch.is_empty() {
            Ok(None)
        } else {
            Ok(Some(batch))
        }
    }
}

#[cfg_attr(test, derive(Debug))]
pub(crate) struct InMemoryDbStorage {
    pub(crate) user_identity: ThreemaId,
    pub(crate) user_profile: UserProfile,
    pub(crate) csp_e2e_nonce_storage: HashSet<HashedNonce>,
    pub(crate) d2d_nonce_storage: HashSet<HashedNonce>,
    pub(crate) settings: Settings,
    pub(crate) contacts: InMemoryDbContacts,
    pub(crate) distribution_lists: InMemoryDbDistributionLists,
    pub(crate) groups: InMemoryDbGroups,
    pub(crate) conversations: InMemoryDbConversations,
    pub(crate) polls: InMemoryDbPolls,
}

impl InMemoryDbStorage {
    #[cfg(all(test, feature = "slow_tests"))]
    #[expect(clippy::missing_assert_message, reason = "False positive in test code")]
    fn assert_eq(&self, other: &MutexGuard<Self>) {
        assert_eq!(self.user_identity, other.user_identity);
        assert_eq!(self.user_profile, other.user_profile);
        assert_eq!(self.csp_e2e_nonce_storage, other.csp_e2e_nonce_storage);
        assert_eq!(self.d2d_nonce_storage, other.d2d_nonce_storage);
        assert_eq!(self.settings, other.settings);
        assert_eq!(self.contacts, other.contacts);
        assert_eq!(self.distribution_lists, other.distribution_lists);
        assert_eq!(self.groups, other.groups);
        assert_eq!(self.conversations, other.conversations);
        assert_eq!(self.polls, other.polls);
    }
}

/// Default shortcut provider, applying reasonable shortcut defaults.
pub struct DefaultShortcutProvider;
impl ShortcutProvider for DefaultShortcutProvider {
    fn handle_web_session_resume_payload(&mut self, _payload: Vec<u8>) -> Result<(), ProviderError> {
        warn!("Discarding web-session-resume");
        Ok(())
    }
}

/// In-memory CSP E2EE nonce provider.
pub(crate) struct InMemoryDbCspE2eNonceProvider(Arc<Mutex<InMemoryDbStorage>>);

/// In-memory D2X provider.
pub struct InMemoryDbD2xNonceProvider(Arc<Mutex<InMemoryDbStorage>>);

#[duplicate_item(
    struct_name;
    [ InMemoryDbCspE2eNonceProvider ];
    [ InMemoryDbD2xNonceProvider ];
)]
impl struct_name {
    /// Amount of nonces yielded per [`BatchIterator::next`] call.
    ///
    /// Note: To balance function call overhead with memory pressure, a batch of about 1 MiB, i.e. 2^15
    /// hashed nonces, is recommended.
    const NONCES_PER_BATCH: usize = (1_usize << 20).strict_div(HashedNonce::LENGTH);
}

#[duplicate_item(
    struct_name                       nonce_storage;
    [ InMemoryDbCspE2eNonceProvider ] [ csp_e2e_nonce_storage ];
    [ InMemoryDbD2xNonceProvider ]    [ d2d_nonce_storage ];
)]
impl NonceProvider for struct_name {
    fn add_many(&mut self, hashed_nonces: Vec<HashedNonce>) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();
        storage.nonce_storage.extend(hashed_nonces);
        Ok(())
    }

    fn get_iterator(&self) -> Result<Box<dyn BatchIterator<HashedNonce> + Send + Sync>, ProviderError> {
        let nonces = self
            .0
            .lock_unwrap()
            .nonce_storage
            .iter()
            .cloned()
            .collect::<Vec<_>>();
        Ok(Box::new(
            InMemoryDbBatchIterator::<_, { Self::NONCES_PER_BATCH }>(nonces.into_iter()),
        ))
    }

    fn has(&self, hashed_nonce: &HashedNonce) -> Result<bool, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.nonce_storage.contains(hashed_nonce))
    }
}

/// In-memory settings provider.
pub(crate) struct InMemoryDbSettingsProvider(Arc<Mutex<InMemoryDbStorage>>);
impl SettingsProvider for InMemoryDbSettingsProvider {
    fn set(&mut self, settings: Settings) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();
        storage.settings = settings;
        Ok(())
    }

    fn update(&mut self, update: SettingsUpdate) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();
        storage.settings.apply(update);
        Ok(())
    }

    fn get(&self) -> Result<Settings, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.settings.clone())
    }
}

/// In-memory user profile provider.
#[derive(Clone)]
pub(crate) struct InMemoryDbUserProfileProvider(Arc<Mutex<InMemoryDbStorage>>);
impl UserProfileProvider for InMemoryDbUserProfileProvider {
    fn set(&mut self, user_profile: UserProfile) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();
        storage.user_profile = user_profile;
        Ok(())
    }

    fn get(&self) -> Result<UserProfile, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.user_profile.clone())
    }
}

type InMemoryDbContacts = HashMap<ThreemaId, ContactWithProfilePictures>;
type InMemoryDbGroups = HashMap<GroupIdentity, GroupWithProfilePicture>;
type InMemoryDbDistributionLists = HashMap<DistributionListId, DistributionList>;

/// In-memory contact provider.
pub(crate) struct InMemoryDbContactProvider(Arc<Mutex<InMemoryDbStorage>>);
impl InMemoryDbContactProvider {
    const CONTACTS_PER_BATCH: usize = 4;

    fn ensure_not_user_identity(
        storage: &InMemoryDbStorage,
        identity: ThreemaId,
    ) -> Result<(), ProviderError> {
        if identity == storage.user_identity {
            Err(ProviderError::ContractViolation(
                "Unexpected encounter of user's identity in contact provider".to_owned(),
            ))
        } else {
            Ok(())
        }
    }

    fn with<TResult, TContactFn>(
        storage: &mut InMemoryDbStorage,
        identity: ThreemaId,
        contact_fn: TContactFn,
    ) -> Result<TResult, ProviderError>
    where
        TContactFn: FnOnce(Option<&mut ContactWithProfilePictures>) -> TResult,
    {
        // Bail if identity is the user's identity.
        Self::ensure_not_user_identity(storage, identity)?;

        // Get a the contact (if it exists) and apply the closure.
        Ok(contact_fn(storage.contacts.get_mut(&identity)))
    }

    fn has(storage: &InMemoryDbStorage, identity: ThreemaId) -> Result<bool, ProviderError> {
        // Bail if identity is the user's identity.
        Self::ensure_not_user_identity(storage, identity)?;

        // Check if a contact for identity exists.
        Ok(storage.contacts.contains_key(&identity))
    }
}
impl ContactProvider for InMemoryDbContactProvider {
    fn add(&mut self, contacts: Vec<Contact>) -> Result<(), ProviderError> {
        self.add_with_profile_pictures(
            contacts
                .into_iter()
                .map(|contact| ContactWithProfilePictures {
                    contact,
                    contact_defined_profile_picture: None,
                    user_defined_profile_picture: None,
                })
                .collect(),
        )
    }

    fn add_with_profile_pictures(
        &mut self,
        contacts: Vec<ContactWithProfilePictures>,
    ) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        for contact in &contacts {
            // Bail if the contact's identity is the user's identity or the contact already exists.
            if Self::has(&storage, contact.contact.identity)? {
                return Err(ProviderError::ContractViolation(format!(
                    "Contact {} to be added already exists",
                    contact.contact.identity
                )));
            }
        }

        // Add all contacts.
        storage.contacts.extend(
            contacts
                .into_iter()
                .map(|contact| (contact.contact.identity, contact)),
        );

        Ok(())
    }

    fn set_contact_defined_profile_picture(
        &self,
        identity: ThreemaId,
        profile_picture: Option<ProfilePicture>,
    ) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        // Bail if identity is the user's identity or the contact does not exist.
        Self::with(&mut storage, identity, |contact| {
            contact.map(|contact| {
                // Set the contact-defined profile picture.
                contact.contact_defined_profile_picture = profile_picture;
            })
        })?
        .ok_or_else(|| {
            ProviderError::ContractViolation(format!(
                "Contact {identity} to set the contact-defined profile picture for does not exist"
            ))
        })
    }

    fn set_user_defined_profile_picture(
        &self,
        identity: ThreemaId,
        profile_picture: Option<ProfilePicture>,
    ) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        // Bail if identity is the user's identity or the contact does not exist.
        Self::with(&mut storage, identity, |contact| {
            contact.map(|contact| {
                // Set the user-defined profile picture.
                contact.user_defined_profile_picture = profile_picture;
            })
        })?
        .ok_or_else(|| {
            ProviderError::ContractViolation(format!(
                "Contact {identity} to set the user-defined profile picture for does not exist"
            ))
        })
    }

    fn update(&mut self, updates: Vec<ContactUpdate>) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        for update in &updates {
            // Bail if the contact's identity is the user's identity or the contact does not exist.
            if !Self::has(&storage, update.identity)? {
                return Err(ProviderError::ContractViolation(format!(
                    "Contact {} to be updated does not exist",
                    update.identity
                )));
            }
        }

        // Update all contacts.
        for update in updates {
            Self::with(&mut storage, update.identity, |contact| {
                contact
                    .expect("Contact existence has been ensured")
                    .contact
                    .try_apply(update)
            })??;
        }

        Ok(())
    }

    fn count_existing(&self, identities: &[ThreemaId]) -> Result<usize, ProviderError> {
        let storage = self.0.lock_unwrap();
        identities.iter().try_fold(0_usize, |n_identities, identity| {
            // Bail if identity is the user's identity and increase count if a contact for identity exists.
            if Self::has(&storage, *identity)? {
                Ok(n_identities.saturating_add(1))
            } else {
                Ok(n_identities)
            }
        })
    }

    fn get(&self, identity: ThreemaId) -> Result<Option<Contact>, ProviderError> {
        let mut storage = self.0.lock_unwrap();

        // Bail if identity is the user's identity and get a snapshot of the contact (if it exists).
        Self::with(&mut storage, identity, |contact| {
            contact.map(|contact| contact.contact.clone())
        })
    }

    fn get_identities(&self) -> Result<HashSet<ThreemaId>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.contacts.keys().copied().collect())
    }

    fn get_iterator(
        &self,
    ) -> Result<Box<dyn BatchIterator<ContactWithProfilePictures> + Send + Sync>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(Box::new(
            InMemoryDbBatchIterator::<_, { Self::CONTACTS_PER_BATCH }>(
                storage.contacts.values().cloned().collect::<Vec<_>>().into_iter(),
            ),
        ))
    }

    fn get_with_profile_pictures(
        &self,
        identity: ThreemaId,
    ) -> Result<Option<ContactWithProfilePictures>, ProviderError> {
        let mut storage = self.0.lock_unwrap();

        // Bail if identity is the user's identity and get a snapshot of the contact with its user profile (if
        // it exists).
        #[expect(clippy::redundant_closure_for_method_calls, reason = "Ambiguous type")]
        Self::with(&mut storage, identity, |contact| contact.cloned())
    }

    fn has(&self, identity: ThreemaId) -> Result<bool, ProviderError> {
        let storage = self.0.lock_unwrap();
        Self::has(&storage, identity)
    }

    fn is_explicitly_blocked(&self, identity: ThreemaId) -> Result<bool, ProviderError> {
        let storage = self.0.lock_unwrap();

        // Bail if identity is the user's identity.
        Self::ensure_not_user_identity(&storage, identity)?;

        // Check if the identity is explicitly blocked.
        Ok(storage.settings.blocked_identities.contains(&identity))
    }
}

/// In-memory distribution list provider.
pub(crate) struct InMemoryDbDistributionListProvider(Arc<Mutex<InMemoryDbStorage>>);
impl InMemoryDbDistributionListProvider {
    const DISTRIBUTION_LISTS_PER_BATCH: usize = 2048;
}
impl DistributionListProvider for InMemoryDbDistributionListProvider {
    fn add(&mut self, distribution_lists: Vec<DistributionList>) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        for distribution_list in &distribution_lists {
            let distribution_list_id = distribution_list.identity;

            // Bail if distribution list already exists.
            if storage.distribution_lists.contains_key(&distribution_list_id) {
                return Err(ProviderError::ContractViolation(format!(
                    "Distribution list {distribution_list_id} already exists"
                )));
            }

            // Bail if a member's identity is the user's identity or refers to an unknown contact.
            for member in &distribution_list.members {
                if *member == storage.user_identity {
                    return Err(ProviderError::ContractViolation(format!(
                        "Distribution list {distribution_list_id} references user in members",
                    )));
                }
                if !storage.contacts.contains_key(member) {
                    return Err(ProviderError::ContractViolation(format!(
                        "Distribution list {distribution_list_id} references unknown member {member}"
                    )));
                }
            }
        }

        // Add all distribution lists.
        storage.distribution_lists.extend(
            distribution_lists
                .into_iter()
                .map(|distribution_list| (distribution_list.identity, distribution_list)),
        );

        Ok(())
    }

    fn get(&self, id: DistributionListId) -> Result<Option<DistributionList>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.distribution_lists.get(&id).cloned())
    }

    fn get_ids(&self) -> Result<HashSet<DistributionListId>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.distribution_lists.keys().copied().collect())
    }

    fn get_iterator(&self) -> Result<Box<dyn BatchIterator<DistributionList> + Send + Sync>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(Box::new(InMemoryDbBatchIterator::<
            _,
            { Self::DISTRIBUTION_LISTS_PER_BATCH },
        >(
            storage
                .distribution_lists
                .values()
                .cloned()
                .collect::<Vec<_>>()
                .into_iter(),
        )))
    }
}

/// In-memory group provider.
pub(crate) struct InMemoryDbGroupProvider(Arc<Mutex<InMemoryDbStorage>>);
impl InMemoryDbGroupProvider {
    const GROUPS_PER_BATCH: usize = 8;
}
impl GroupProvider for InMemoryDbGroupProvider {
    fn add_with_profile_picture(
        &mut self,
        mut groups: Vec<GroupWithProfilePicture>,
    ) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        for group in &mut groups {
            // Bail if the group already exists.
            if storage.groups.contains_key(&group.group.identity) {
                return Err(ProviderError::ContractViolation(format!(
                    "Group {} already exists",
                    group.group.identity
                )));
            }

            // Bail if creator is neither the user nor a known contact.
            if group.group.identity.creator_identity != storage.user_identity
                && !storage
                    .contacts
                    .contains_key(&group.group.identity.creator_identity)
            {
                return Err(ProviderError::ContractViolation(format!(
                    "Group {} creator is unknown",
                    group.group.identity
                )));
            }

            // Bail if the creator is in the member's list, a member's identity is the user's identity or
            // refers to an unknown contact.
            for member in &group.group.members {
                if *member == group.group.identity.creator_identity {
                    return Err(ProviderError::ContractViolation(format!(
                        "Group {} references creator in members",
                        group.group.identity
                    )));
                }
                if *member == storage.user_identity {
                    return Err(ProviderError::ContractViolation(format!(
                        "Group {} references user in members",
                        group.group.identity
                    )));
                }
                if !storage.contacts.contains_key(member) {
                    return Err(ProviderError::ContractViolation(format!(
                        "Group {} references unknown member {member}",
                        group.group.identity
                    )));
                }
            }
        }

        // Add all groups.
        storage
            .groups
            .extend(groups.into_iter().map(|group| (group.group.identity, group)));

        Ok(())
    }

    fn set_profile_picture(
        &mut self,
        identity: GroupIdentity,
        profile_picture: Option<ProfilePicture>,
    ) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        // Ensure that the group exists.
        let Some(group) = storage.groups.get_mut(&identity) else {
            return Err(ProviderError::ContractViolation(format!(
                "Unknown group {identity}"
            )));
        };

        // Set profile picture.
        group.profile_picture = profile_picture;

        Ok(())
    }

    fn update(&mut self, updates: Vec<GroupUpdate>) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        // Ensure all groups to be updated exist.
        for update in &updates {
            let group_identity = update.identity;
            if !storage.groups.contains_key(&group_identity) {
                return Err(ProviderError::ContractViolation(format!(
                    "Group {group_identity} to be updated does not exist",
                )));
            }

            // Bail if the creator is in the member's list, a member's identity is the user's identity or
            // refers to an unknown contact.
            if let Some(members) = &update.members {
                for member in members {
                    if *member == update.identity.creator_identity {
                        return Err(ProviderError::ContractViolation(format!(
                            "Group update to {} references creator in members",
                            update.identity
                        )));
                    }
                    if *member == storage.user_identity {
                        return Err(ProviderError::ContractViolation(format!(
                            "Group update to {} references user in members",
                            update.identity
                        )));
                    }
                    if !storage.contacts.contains_key(member) {
                        return Err(ProviderError::ContractViolation(format!(
                            "Group update to {} references unknown member {member}",
                            update.identity
                        )));
                    }
                }
            }
        }

        // Apply all updates.
        for update in updates {
            storage
                .groups
                .get_mut(&update.identity)
                .expect("group exists after the existence check above")
                .group
                .try_apply(update)?;
        }

        Ok(())
    }

    fn get(&self, identity: GroupIdentity) -> Result<Option<Group>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.groups.get(&identity).map(|group| group.group.clone()))
    }

    fn get_identities(&self) -> Result<HashSet<GroupIdentity>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.groups.keys().copied().collect())
    }

    fn get_iterator(
        &self,
    ) -> Result<Box<dyn BatchIterator<GroupWithProfilePicture> + Send + Sync>, ProviderError> {
        let storage = self.0.lock_unwrap();

        Ok(Box::new(
            InMemoryDbBatchIterator::<_, { Self::GROUPS_PER_BATCH }>(
                storage.groups.values().cloned().collect::<Vec<_>>().into_iter(),
            ),
        ))
    }

    fn get_with_profile_picture(
        &self,
        identity: GroupIdentity,
    ) -> Result<Option<GroupWithProfilePicture>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.groups.get(&identity).cloned())
    }

    fn has(&self, identity: GroupIdentity) -> Result<bool, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(storage.groups.contains_key(&identity))
    }

    #[expect(unused_variables, reason = "TODO(LIB-16): Implement groups")]
    fn is_part_of_any_group(
        &self,
        identity: ThreemaId,
        filter: GroupMembershipFilter,
    ) -> Result<bool, ProviderError> {
        let storage = self.0.lock_unwrap();

        // Bail if identity is the user's identity.
        if identity == storage.user_identity {
            return Err(ProviderError::ContractViolation(
                "Unexpected encounter of user's identity when checking for group membership".to_owned(),
            ));
        }

        // Check if the identity is a member of an active group.
        // TODO(LIB-16): Implement groups
        Ok(false)
    }
}

type InMemoryDbConversations = HashMap<ConversationId, HashMap<MessageId, MessageState>>;

/// In-memory message provider.
pub(crate) struct InMemoryDbConversationProvider(Arc<Mutex<InMemoryDbStorage>>);
impl InMemoryDbConversationProvider {
    /// Amount of messages yielded per [`BatchIterator::next`] call.
    ///
    /// Note: To balance function call overhead with memory pressure, a batch of about 1 MiB is recommended.
    /// With an estimated message size of 512B (~500 chars) it results in 2048 messages.
    const MESSAGES_PER_BATCH: usize = (1_usize << 20).strict_div(512);

    fn ensure_conversation_exists(
        storage: &InMemoryDbStorage,
        conversation_id: &ConversationId,
    ) -> Result<(), ProviderError> {
        match conversation_id {
            ConversationId::Contact(identity) => {
                if !storage.contacts.contains_key(identity) {
                    return Err(ProviderError::ContractViolation(format!(
                        "Contact {identity} does not exist",
                    )));
                }
            },
            ConversationId::DistributionList(distribution_list_id) => {
                if !storage.distribution_lists.contains_key(distribution_list_id) {
                    return Err(ProviderError::ContractViolation(format!(
                        "Distribution list {distribution_list_id} does not exist",
                    )));
                }
            },
            ConversationId::Group(group_identity) => {
                if !storage.groups.contains_key(group_identity) {
                    return Err(ProviderError::ContractViolation(format!(
                        "Group {group_identity} does not exist",
                    )));
                }
            },
        }
        Ok(())
    }
}
impl ConversationProvider for InMemoryDbConversationProvider {
    fn add_messages(&mut self, messages: Vec<MessageState>) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        for message in &messages {
            // Check whether the referred contact/distribution list/group exists and is in the expected state.
            match &message.conversation_id {
                ConversationId::Contact(identity) => {
                    let Some(contact) = storage.contacts.get(identity) else {
                        return Err(ProviderError::ContractViolation(format!(
                            "Contact {identity} does not exist",
                        )));
                    };
                    if contact.contact.acquaintance_level
                        != protobuf::d2d_sync::contact::AcquaintanceLevel::Direct
                    {
                        return Err(ProviderError::ContractViolation(format!(
                            "Contact {identity} does not have acquaintance level direct",
                        )));
                    }
                },
                ConversationId::DistributionList(distribution_list_id) => {
                    if !storage.distribution_lists.contains_key(distribution_list_id) {
                        return Err(ProviderError::ContractViolation(format!(
                            "Distribution list {distribution_list_id} does not exist",
                        )));
                    }
                },
                ConversationId::Group(group_identity) => {
                    if !storage.groups.contains_key(group_identity) {
                        return Err(ProviderError::ContractViolation(format!(
                            "Group {group_identity} does not exist",
                        )));
                    }
                },
            }

            // Check if the message was already added to the conversation.
            if storage
                .conversations
                .get(&message.conversation_id)
                .is_some_and(|messages| messages.contains_key(&message.message_id))
            {
                return Err(ProviderError::ContractViolation(format!(
                    "Message {} already exists in conversation {}",
                    message.message_id, message.conversation_id,
                )));
            }
        }

        // Add all message states to the corresponding conversation.
        for message in messages {
            let conversation = storage.conversations.entry(message.conversation_id).or_default();
            let _ = conversation.insert(message.message_id, message);
        }

        Ok(())
    }

    fn set_typing_indicator(
        &mut self,
        sender_identity: ThreemaId,
        _is_typing: bool,
    ) -> Result<(), ProviderError> {
        let storage = self.0.lock_unwrap();

        // Ensure the referred 1:1 conversation (i.e. the contact) exists.
        if !storage.contacts.contains_key(&sender_identity) {
            return Err(ProviderError::ContractViolation(format!(
                "Contact {sender_identity} does not exist",
            )));
        }

        // Ignore
        Ok(())
    }

    fn update_messages(&mut self, updates: Vec<MessageStateUpdate>) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        for update in &updates {
            // Check whether the referred contact/distribution list/group exists.
            Self::ensure_conversation_exists(&storage, &update.conversation_id)?;

            // Check whether the original message exists.
            if !storage
                .conversations
                .get(&update.conversation_id)
                .is_some_and(|conversation| conversation.contains_key(&update.message_id))
            {
                return Err(ProviderError::ContractViolation(format!(
                    "Discarding message update because message {} does not exist in conversation {}",
                    update.message_id, update.conversation_id
                )));
            }
        }

        // Try applying all message state updates.
        let user_identity = storage.user_identity;
        for update in updates {
            storage
                .conversations
                .get_mut(&update.conversation_id)
                .expect("Existence was ensured")
                .get_mut(&update.message_id)
                .expect("Existence was ensured")
                .try_apply(MessageStateUpdateApplyContext {
                    user_identity,
                    update,
                })?;
        }

        Ok(())
    }

    fn get_iterator(
        &self,
        conversation_type: ConversationType,
    ) -> Result<Box<dyn BatchIterator<MessageState> + Send + Sync>, ProviderError> {
        let messages = self
            .0
            .lock_unwrap()
            .conversations
            .iter()
            .filter_map(|(conversation_id, conversation)| {
                if conversation_type == conversation_id.conversation_type() {
                    Some(conversation)
                } else {
                    None
                }
            })
            .flat_map(|conversation| conversation.values())
            .cloned()
            .collect::<Vec<_>>();
        Ok(Box::new(
            InMemoryDbBatchIterator::<_, { Self::MESSAGES_PER_BATCH }>(messages.into_iter()),
        ))
    }

    fn get_messages_metadata(
        &self,
        conversation_id: ConversationId,
        message_ids: &[MessageId],
    ) -> Result<Vec<MessageStateMetadata>, ProviderError> {
        let storage = self.0.lock_unwrap();

        // Check whether the referred contact/distribution list/group exists.
        Self::ensure_conversation_exists(&storage, &conversation_id)?;
        let Some(conversation) = storage.conversations.get(&conversation_id) else {
            return Ok(vec![]);
        };

        // Gather message metadata for known messages.
        Ok(message_ids
            .iter()
            .filter_map(|message_id| conversation.get(message_id).map(MessageState::metadata))
            .collect())
    }

    fn is_message_marked_used(
        &self,
        sender_identity: ThreemaId,
        message_id: MessageId,
    ) -> Result<bool, ProviderError> {
        let storage = self.0.lock_unwrap();

        // TODO(LIB-16): This is pretty expensive. We'll have to figure this out.
        for conversation in storage.conversations.values() {
            if let Some(message) = conversation.get(&message_id) {
                return Ok(message.creator_identity == sender_identity);
            }
        }
        Ok(false)
    }
}

type InMemoryDbPolls = HashMap<(ConversationId, PollId), Poll>;

/// In-memory poll provider.
pub(crate) struct InMemoryDbPollProvider(Arc<Mutex<InMemoryDbStorage>>);
impl InMemoryDbPollProvider {
    /// Amount of polls yielded per [`BatchIterator::next`] call.
    ///
    /// Note: To balance function call overhead with memory pressure, a batch of about 1 MiB is recommended.
    /// With an estimated poll size of 512B, where the description holds ~500 characters, this will result in
    /// 2048 polls.
    const POLLS_PER_BATCH: usize = (1_usize << 20).strict_div(512);
}
impl PollProvider for InMemoryDbPollProvider {
    fn add(&mut self, polls: Vec<Poll>) -> Result<(), ProviderError> {
        let mut storage = self.0.lock_unwrap();

        for poll in &polls {
            // Check whether referred contact/group does not exists and bail if it's a distribution list.
            match poll.conversation_id {
                ConversationId::Contact(identity) => {
                    if !storage.contacts.contains_key(&identity) {
                        return Err(ProviderError::ContractViolation(format!(
                            "Contact {identity} does not exist",
                        )));
                    }
                },

                ConversationId::DistributionList(_) => {
                    return Err(ProviderError::ContractViolation(
                        "Distribution lists are not supported by polls".to_owned(),
                    ));
                },

                ConversationId::Group(group_identity) => {
                    if !storage.groups.contains_key(&group_identity) {
                        return Err(ProviderError::ContractViolation(format!(
                            "Group {group_identity} does not exist",
                        )));
                    }
                },
            }

            // Bail if creator is neither the user nor a known contact.
            if poll.creator_identity != storage.user_identity
                && !storage.contacts.contains_key(&poll.creator_identity)
            {
                return Err(ProviderError::ContractViolation(format!(
                    "Poll creator {} is unknown",
                    poll.creator_identity,
                )));
            }

            // Bail if the poll already exists.
            if storage.polls.contains_key(&(poll.conversation_id, poll.id)) {
                return Err(ProviderError::ContractViolation(format!(
                    "Poll {} already exists",
                    poll.id
                )));
            }

            // Bail if a voter is neither the user nor a known contact.
            if let PollVotes::Votes(voters) = &poll.votes {
                for voter in voters.keys() {
                    if *voter != storage.user_identity && !storage.contacts.contains_key(voter) {
                        return Err(ProviderError::ContractViolation(format!(
                            "Poll {} references unknown voter {voter}",
                            poll.id
                        )));
                    }
                }
            }
        }

        // Add all polls.
        storage.polls.extend(
            polls
                .into_iter()
                .map(|poll| ((poll.conversation_id, poll.id), poll)),
        );

        Ok(())
    }

    fn get_iterator(&self) -> Result<Box<dyn BatchIterator<Poll> + Send + Sync>, ProviderError> {
        let storage = self.0.lock_unwrap();
        Ok(Box::new(InMemoryDbBatchIterator::<_, { Self::POLLS_PER_BATCH }>(
            storage.polls.values().cloned().collect::<Vec<_>>().into_iter(),
        )))
    }
}

// Test-only structural equality and debug rendering for the in-memory providers. Two providers are equal iff
// the slice of storage they operate on is equal, enabling `assert_eq!(create_provider, restore_provider)` in
// round-trip tests. The `Arc::ptr_eq` short-circuit both optimises the common case and avoids a re-entrant
// lock when a provider is compared against itself.
#[cfg(all(test, feature = "slow_tests"))]
#[duplicate_item(
    provider_type                          storage_field;
    [ InMemoryDbContactProvider ]          [ contacts ];
    [ InMemoryDbGroupProvider ]            [ groups ];
    [ InMemoryDbDistributionListProvider ] [ distribution_lists ];
    [ InMemoryDbSettingsProvider ]         [ settings ];
    [ InMemoryDbUserProfileProvider ]      [ user_profile ];
    [ InMemoryDbCspE2eNonceProvider ]      [ csp_e2e_nonce_storage ];
    [ InMemoryDbPollProvider ]             [ polls ];
    [ InMemoryDbConversationProvider ]     [ conversations ];
)]
impl PartialEq for provider_type {
    fn eq(&self, other: &Self) -> bool {
        Arc::ptr_eq(&self.0, &other.0)
            || self.0.lock_unwrap().storage_field == other.0.lock_unwrap().storage_field
    }
}

// Debug rendering for the different providers reports the number of stored items rather than their full
// contents, keeping assertion failure output compact for large collections.
#[cfg(all(test, feature = "slow_tests"))]
#[duplicate_item(
    provider_type                          storage_field             debug_value;
    [ InMemoryDbContactProvider ]          [ contacts ]              [ &storage.contacts.len() ];
    [ InMemoryDbGroupProvider ]            [ groups ]                [ &storage.groups.len() ];
    [ InMemoryDbDistributionListProvider ] [ distribution_lists ]    [ &storage.distribution_lists.len() ];
    [ InMemoryDbCspE2eNonceProvider ]      [ csp_e2e_nonce_storage ] [ &storage.csp_e2e_nonce_storage.len() ];
    [ InMemoryDbPollProvider ]             [ polls ]                 [ &storage.polls.len() ];
    [ InMemoryDbSettingsProvider ]         [ settings ]              [ &storage.settings ];
    [ InMemoryDbUserProfileProvider ]      [ user_profile ]          [ &storage.user_profile ];
)]
impl core::fmt::Debug for provider_type {
    fn fmt(&self, formatter: &mut core::fmt::Formatter<'_>) -> core::fmt::Result {
        let storage = self.0.lock_unwrap();
        formatter
            .debug_struct(stringify!(provider_type))
            .field(stringify!(storage_field), debug_value)
            .finish()
    }
}

// `conversations` is nested (messages grouped by conversation), so it reports two counts and stays separate.
#[cfg(all(test, feature = "slow_tests"))]
impl core::fmt::Debug for InMemoryDbConversationProvider {
    fn fmt(&self, formatter: &mut core::fmt::Formatter<'_>) -> core::fmt::Result {
        let storage = self.0.lock_unwrap();
        let messages: usize = storage.conversations.values().map(HashMap::len).sum();
        formatter
            .debug_struct("InMemoryDbConversationProvider")
            .field("conversations", &storage.conversations.len())
            .field("messages", &messages)
            .finish()
    }
}

/// Initializer for an [`InMemoryDb`].
#[derive(Builder)]
pub struct InMemoryDbInit {
    /// The user's identity.
    pub user_identity: ThreemaId,

    /// User profile.
    pub user_profile: UserProfile,

    /// Initial settings.
    pub settings: Settings,

    /// Initial contacts.
    pub contacts: Vec<Contact>,

    /// Initial distribution lists.
    pub distribution_lists: Vec<DistributionList>,

    /// Initial groups.
    pub groups: Vec<GroupWithProfilePicture>,

    /// Initial CSP E2E nonces.
    pub csp_nonces: Vec<HashedNonce>,

    /// Initial D2D nonces.
    pub d2d_nonces: Vec<HashedNonce>,

    /// Initial polls.
    pub polls: Vec<Poll>,

    /// Initial messages.
    pub messages: Vec<MessageState>,
}

/// In-memory database.
#[cfg_attr(test, derive(Debug))]
pub struct InMemoryDb {
    pub(crate) storage: Arc<Mutex<InMemoryDbStorage>>,
}
impl From<InMemoryDbInit> for InMemoryDb {
    /// Create `InMemoryDb` from `InMemoryDbInit`.
    ///
    /// No sanity checks are performed and it's up to the caller to ensure
    /// that group members reference valid contacts.
    fn from(init: InMemoryDbInit) -> Self {
        Self {
            storage: Arc::new(Mutex::new(InMemoryDbStorage {
                user_identity: init.user_identity,

                user_profile: init.user_profile,

                csp_e2e_nonce_storage: init.csp_nonces.into_iter().collect(),

                d2d_nonce_storage: init.d2d_nonces.into_iter().collect(),

                settings: init.settings,

                contacts: init
                    .contacts
                    .into_iter()
                    .map(|contact| {
                        (
                            contact.identity,
                            ContactWithProfilePictures {
                                contact,
                                contact_defined_profile_picture: None,
                                user_defined_profile_picture: None,
                            },
                        )
                    })
                    .collect(),

                distribution_lists: init
                    .distribution_lists
                    .into_iter()
                    .map(|distribution_list| (distribution_list.identity, distribution_list))
                    .collect(),

                groups: init
                    .groups
                    .into_iter()
                    .map(|group| (group.group.identity, group))
                    .collect(),

                conversations: init
                    .messages
                    .into_iter()
                    .fold(HashMap::new(), |mut map, message| {
                        let _ = map
                            .entry(message.conversation_id)
                            .or_default()
                            .insert(message.message_id, message);
                        map
                    }),

                polls: init
                    .polls
                    .into_iter()
                    .map(|poll| ((poll.conversation_id, poll.id), poll))
                    .collect(),
            })),
        }
    }
}
impl InMemoryDb {
    /// Create a new in-memory database not containing any data beyond default user profile and settings.
    #[must_use]
    pub fn new(user_identity: ThreemaId) -> Self {
        InMemoryDbInit {
            user_identity,
            user_profile: UserProfile::default(),
            settings: Settings::default(),
            contacts: Vec::new(),
            distribution_lists: Vec::new(),
            groups: Vec::new(),
            csp_nonces: Vec::new(),
            d2d_nonces: Vec::new(),
            polls: Vec::new(),
            messages: Vec::new(),
        }
        .into()
    }

    /// CSP E2E protocol providers.
    #[must_use]
    pub fn csp_e2e_protocol_providers(&mut self) -> CspE2eProtocolProviders {
        CspE2eProtocolProviders {
            csp_e2e_nonce_provider: Rc::new(RefCell::new(InMemoryDbCspE2eNonceProvider(Arc::clone(
                &self.storage,
            )))),
            shortcut: Rc::new(RefCell::new(DefaultShortcutProvider)),
            settings: Rc::new(RefCell::new(InMemoryDbSettingsProvider(Arc::clone(
                &self.storage,
            )))),
            contacts: Rc::new(RefCell::new(InMemoryDbContactProvider(Arc::clone(&self.storage)))),
            groups: Rc::new(RefCell::new(InMemoryDbGroupProvider(Arc::clone(&self.storage)))),
            conversations: Rc::new(RefCell::new(InMemoryDbConversationProvider(Arc::clone(
                &self.storage,
            )))),
        }
    }

    /// Data backup providers.
    #[must_use]
    pub fn data_backup_providers(&mut self) -> DataBackupProviders {
        DataBackupProviders {
            user_profile: Arc::new(Mutex::new(InMemoryDbUserProfileProvider(Arc::clone(
                &self.storage,
            )))),
            settings: Arc::new(Mutex::new(InMemoryDbSettingsProvider(Arc::clone(&self.storage)))),
            contacts: Arc::new(Mutex::new(InMemoryDbContactProvider(Arc::clone(&self.storage)))),
            groups: Arc::new(Mutex::new(InMemoryDbGroupProvider(Arc::clone(&self.storage)))),
            distribution_lists: Arc::new(Mutex::new(InMemoryDbDistributionListProvider(Arc::clone(
                &self.storage,
            )))),
            csp_nonces: Arc::new(Mutex::new(InMemoryDbCspE2eNonceProvider(Arc::clone(
                &self.storage,
            )))),
            d2d_nonces: Arc::new(Mutex::new(InMemoryDbD2xNonceProvider(Arc::clone(&self.storage)))),
            polls: Arc::new(Mutex::new(InMemoryDbPollProvider(Arc::clone(&self.storage)))),
            conversations: Arc::new(Mutex::new(InMemoryDbConversationProvider(Arc::clone(
                &self.storage,
            )))),
        }
    }

    /// D2D nonce provider.
    #[must_use]
    pub fn d2d_nonce_provider(&mut self) -> InMemoryDbD2xNonceProvider {
        InMemoryDbD2xNonceProvider(Arc::clone(&self.storage))
    }

    #[cfg(all(test, feature = "slow_tests"))]
    pub(crate) fn assert_eq(&self, other: &Self) {
        if !Arc::ptr_eq(&self.storage, &other.storage) {
            self.storage.lock_unwrap().assert_eq(&other.storage.lock_unwrap());
        }
    }
}

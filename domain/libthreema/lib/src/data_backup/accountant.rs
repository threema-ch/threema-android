//! An account for backups that ensures sanity of the stored/restored data.

use std::collections::{HashMap, HashSet};

use tracing::{trace, warn};

use crate::{
    common::{ConversationId, DistributionListId, GroupIdentity, MessageId, ThreemaId, keys::PublicKey},
    model::{
        contact::Contact,
        distribution_list::DistributionList,
        group::GroupWithProfilePicture,
        message::{MessageState, MessageStateBody, PollClose, PollOpen},
        poll::{Poll, PollId},
        settings::Settings,
    },
    protobuf,
};

#[derive(Default)]
struct EncounteredPoll {
    /// Whether we have already encountered the [`PollOpen`] message.
    encountered_open: bool,

    /// Whether we have already encountered the [`PollClose`] message.
    encountered_close: bool,
}

/// Result of checking whether a poll has been encountered before.
pub(super) enum EncounteredPollCheck {
    /// The poll was not encountered before.
    Unknown,

    /// The poll was already referenced by a previous message of the same type (i.e., a [`PollOpen`] or
    /// [`PollClose`]).
    ReferencedBefore,

    /// Everything is Ok, i.e., the poll was encountered before and has been referenced for the first time for
    /// this type.
    Ok,
}

struct EncounteredPolls(HashMap<(ConversationId, PollId), EncounteredPoll>);
impl EncounteredPolls {
    fn new() -> Self {
        Self(HashMap::new())
    }

    fn check_and_add(&mut self, poll: &Poll) -> bool {
        // Bail if the poll has been encountered before.
        if self.0.contains_key(&(poll.conversation_id, poll.id)) {
            return false;
        }

        // Add the poll.
        let _ = self
            .0
            .insert((poll.conversation_id, poll.id), EncounteredPoll::default());
        true
    }

    #[must_use]
    fn check_open(&mut self, conversation_id: ConversationId, poll_open: &PollOpen) -> EncounteredPollCheck {
        // Bail if the referenced poll has not been encountered before.
        let Some(poll) = self.0.get_mut(&(conversation_id, poll_open.id)) else {
            return EncounteredPollCheck::Unknown;
        };

        // Bail if the poll was already opened before.
        if poll.encountered_open {
            return EncounteredPollCheck::ReferencedBefore;
        }

        // Mark the poll as opened and return Ok.
        poll.encountered_open = true;
        EncounteredPollCheck::Ok
    }

    #[must_use]
    fn check_close(
        &mut self,
        conversation_id: ConversationId,
        poll_close: &PollClose,
    ) -> EncounteredPollCheck {
        // Bail if the referenced poll has not been encountered before.
        let Some(poll) = self.0.get_mut(&(conversation_id, poll_close.id)) else {
            return EncounteredPollCheck::Unknown;
        };

        // Bail if the poll was already closed before.
        if poll.encountered_close {
            return EncounteredPollCheck::ReferencedBefore;
        }

        // Mark the poll as closed and return Ok.
        poll.encountered_close = true;
        EncounteredPollCheck::Ok
    }
}

/// Tracks data encountered during backup creation or restoration to enforce protocol invariance.
pub(super) struct BackupAccountant {
    user_identity: ThreemaId,

    /// A map of encountered contacts to their acquaintance level.
    ///
    /// Note: The public keys are stored separately for efficient lookup.
    contact_acquaintance_levels: HashMap<ThreemaId, protobuf::d2d_sync::contact::AcquaintanceLevel>,

    /// A set of all the encountered contact public keys.
    ///
    /// Note: This is used to efficiently check whether we have encountered a contact's public key before.
    contact_public_keys: HashSet<PublicKey>,

    /// A list of all the user's distribution lists with its members (not including the user).
    distribution_lists: HashMap<DistributionListId, HashSet<ThreemaId>>,

    /// A list of all the user's groups with its members (not including the creator or the user).
    groups: HashMap<GroupIdentity, HashSet<ThreemaId>>,

    /// A set of poll events that have been encountered before.
    polls: EncounteredPolls,

    message_ids: HashSet<(ConversationId, MessageId)>,
}
impl BackupAccountant {
    pub(super) fn new(user_identity: ThreemaId) -> Self {
        Self {
            user_identity,
            contact_acquaintance_levels: HashMap::new(),
            contact_public_keys: HashSet::new(),
            distribution_lists: HashMap::new(),
            groups: HashMap::new(),
            polls: EncounteredPolls::new(),
            message_ids: HashSet::new(),
        }
    }

    /// Sanitize settings by removing any references to the user's own identity.
    pub(super) fn sanitize_settings(&self, mut settings: Settings) -> Settings {
        settings.blocked_identities.retain(|identity| {
            if *identity == self.user_identity {
                warn!("Dropping the user's identity from blocked identities");
                false
            } else {
                true
            }
        });
        settings.exclude_from_sync_identities.retain(|identity| {
            if *identity == self.user_identity {
                warn!("Dropping the user's identity from identities excluded from sync");
                false
            } else {
                true
            }
        });
        settings
    }

    /// Check if the identity should be added.
    pub(super) fn check_and_add_contact(&mut self, contact: &Contact) -> bool {
        let identity = contact.identity;

        // Bail if the contact has the user's identity.
        if identity == self.user_identity {
            warn!("Skipping contact with the user's identity");
            return false;
        }

        // Bail if the public key already exists.
        if self.contact_public_keys.contains(&contact.public_key) {
            warn!(
                ?identity,
                "Skipping contact with same public key as previous contact"
            );
            return false;
        }

        // Bail if the identity was encountered before.
        if self.contact_acquaintance_levels.contains_key(&identity) {
            warn!(?identity, "Skipping previously encountered contact");
            return false;
        }

        // Store contact acquaintance level and public key.
        let _ = self
            .contact_acquaintance_levels
            .insert(identity, contact.acquaintance_level);
        let _ = self.contact_public_keys.insert(contact.public_key);
        trace!(?identity, "Contact passed all sanity checks");
        true
    }

    /// Sanitize a distribution list and check if it should be added.
    pub(super) fn sanitize_and_add_distribution_list(
        &mut self,
        mut distribution_list: DistributionList,
    ) -> Option<DistributionList> {
        distribution_list.members.retain(|member| {
            // Remove user from members.
            if member == &self.user_identity {
                warn!(
                    id = ?distribution_list.identity,
                    "Removing user from distribution list members"
                );
                return false;
            }

            // Remove unknown members.
            if self.contact_acquaintance_levels.contains_key(member) {
                true
            } else {
                warn!(
                    id = ?distribution_list.identity,
                    ?member,
                    "Removing unknown member from distribution list"
                );
                false
            }
        });

        // Bail if the member list is empty.
        if distribution_list.members.is_empty() {
            warn!(id = ?distribution_list.identity, "Skipping distribution list with empty member list");
            return None;
        }

        // Bail if the distribution list has been previously encountered.
        if self.distribution_lists.contains_key(&distribution_list.identity) {
            warn!(id = ?distribution_list.identity, "Skipping previously encountered distribution list");
            return None;
        }

        // All checks passed, add the distribution list.
        let _ = self
            .distribution_lists
            .insert(distribution_list.identity, distribution_list.members.clone());
        trace!(id = ?distribution_list.identity, "Distribution list passed all sanity checks");
        Some(distribution_list)
    }

    /// Sanitize the group and check if it should be added.
    ///
    /// Note: We explicitly allow groups with an empty members list (a.k.a. _notes group_).
    pub(super) fn sanitize_and_add_group(
        &mut self,
        mut group: GroupWithProfilePicture,
    ) -> Option<GroupWithProfilePicture> {
        let group_identity = group.group.identity;

        // Bail if the creator is not known.
        if !(group_identity.creator_identity == self.user_identity
            || self
                .contact_acquaintance_levels
                .contains_key(&group_identity.creator_identity))
        {
            warn!(?group_identity, "Skipping group with unknown creator");
            return None;
        }

        // Sanitize group members.
        group.group.members.retain(|member| {
            // Remove members equal to the creator.
            if member == &group.group.identity.creator_identity {
                warn!(?group_identity, "Removing creator from member list");
                return false;
            }

            // Remove members equal to the user.
            if member == &self.user_identity {
                warn!(?group_identity, "Removing user from member list");
                return false;
            }

            // Remove unknown members.
            if !self.contact_acquaintance_levels.contains_key(member) {
                warn!(?group_identity, ?member, "Removing unknown group member");
                return false;
            }

            true
        });

        // Bail if the group was encountered before.
        if self.groups.contains_key(&group_identity) {
            warn!(?group_identity, "Skipping previously encountered group");
            return None;
        }

        // All checks passed, add the group.
        let _ = self.groups.insert(group_identity, group.group.members.clone());
        trace!(?group_identity, "Group passed all sanity checks");
        Some(group)
    }

    /// Check if the poll should be added.
    pub(super) fn check_and_add_poll(&mut self, poll: &Poll) -> bool {
        let poll_id = poll.id;
        let conversation_id = poll.conversation_id;

        // Bail if the conversation is unknown.
        match conversation_id {
            ConversationId::Contact(contact) => {
                if !self.contact_acquaintance_levels.contains_key(&contact) {
                    warn!(
                        ?poll_id,
                        ?conversation_id,
                        "Skipping poll in unknown 1:1 conversation"
                    );
                    return false;
                }
            },
            ConversationId::DistributionList(_) => {
                warn!(
                    ?poll_id,
                    ?conversation_id,
                    "Skipping poll in distribution list (this is not supported)"
                );
                return false;
            },
            ConversationId::Group(group_identity) => {
                if !self.groups.contains_key(&group_identity) {
                    warn!(
                        ?poll_id,
                        ?conversation_id,
                        "Skipping poll in unknown group conversation"
                    );
                    return false;
                }
            },
        }

        // Bail if the creator is neither the user nor a known contact.
        if !(poll.creator_identity == self.user_identity
            || self
                .contact_acquaintance_levels
                .contains_key(&poll.creator_identity))
        {
            warn!(
                ?poll_id,
                ?conversation_id,
                creator = ?&poll.creator_identity,
                "Skipping poll with unknown creator"
            );
            return false;
        }

        // Bail if any participant is unknown.
        if let Some(participants) = poll.participants() {
            for participant in participants {
                if !(participant == self.user_identity
                    || self.contact_acquaintance_levels.contains_key(&participant))
                {
                    warn!(
                        ?poll_id,
                        ?conversation_id,
                        ?participant,
                        "Skipping poll with unknown participant"
                    );
                    return false;
                }
            }
        }

        // Bail if the poll has been encountered before.
        if !self.polls.check_and_add(poll) {
            warn!(?poll_id, ?conversation_id, "Skipping previously encountered poll");
            return false;
        }

        trace!(?poll_id, ?conversation_id, "Poll passed all sanity checks");
        true
    }

    /// Sanitize and check if the message should be added, validating its conversation and reactions.
    pub(super) fn sanitize_and_add_message(&mut self, mut message: MessageState) -> Option<MessageState> {
        let conversation_id = message.conversation_id;
        let message_id = message.message_id;

        // Check if the conversation is valid.
        match conversation_id {
            ConversationId::Contact(contact) => {
                if self
                    .contact_acquaintance_levels
                    .get(&contact)
                    .is_none_or(|acquaintance_level| {
                        *acquaintance_level != protobuf::d2d_sync::contact::AcquaintanceLevel::Direct
                    })
                {
                    warn!(
                        ?message_id,
                        ?conversation_id,
                        "Skipping message in unknown 1:1 conversation"
                    );

                    return None;
                }
            },
            ConversationId::DistributionList(distribution_list) => {
                if !self.distribution_lists.contains_key(&distribution_list) {
                    warn!(
                        ?message_id,
                        ?conversation_id,
                        "Skipping message in unknown distribution list"
                    );

                    return None;
                }
            },
            ConversationId::Group(group_identity) => {
                if !self.groups.contains_key(&group_identity) {
                    warn!(
                        ?message_id,
                        ?conversation_id,
                        "Skipping message in unknown group conversation"
                    );

                    return None;
                }
            },
        }

        // Sanitize reactions.
        message.reactions.retain(|reaction| {
            if reaction.creator_identity == self.user_identity
                || self
                    .contact_acquaintance_levels
                    .contains_key(&reaction.creator_identity)
            {
                true
            } else {
                warn!(
                    ?message_id,
                    ?conversation_id,
                    ?reaction,
                    "Removing reaction from unknown sender"
                );
                false
            }
        });

        // Run body-specific checks.
        match &message.body {
            MessageStateBody::PollOpen(poll_open) => {
                let poll_id = poll_open.id;
                match self.polls.check_open(conversation_id, poll_open) {
                    EncounteredPollCheck::Unknown => {
                        warn!(
                            ?message_id,
                            ?conversation_id,
                            ?poll_id,
                            "Skipping poll-open message for unknown poll state"
                        );
                        return None;
                    },
                    EncounteredPollCheck::ReferencedBefore => {
                        warn!(
                            ?message_id,
                            ?conversation_id,
                            ?poll_id,
                            "Skipping poll-open message for a poll state that was already marked as opened \
                             before"
                        );
                        return None;
                    },
                    EncounteredPollCheck::Ok => {
                        // All fine, continue.
                    },
                }
            },

            MessageStateBody::PollClose(poll_close) => {
                let poll_id = poll_close.id;

                #[expect(clippy::match_same_arms, reason = "Different comments")]
                match self.polls.check_close(conversation_id, poll_close) {
                    EncounteredPollCheck::Unknown => {
                        // This is fine, we might not have been in conversation when receiving the poll-open
                        // message.
                    },
                    EncounteredPollCheck::ReferencedBefore => {
                        warn!(
                            ?message_id,
                            ?conversation_id,
                            ?poll_id,
                            "Skipping poll-close message for a poll state that was already marked as closed \
                             before"
                        );
                        return None;
                    },
                    EncounteredPollCheck::Ok => {
                        // All fine, continue.
                    },
                }
            },

            MessageStateBody::Deleted(_) => {
                if !message.reactions.is_empty() {
                    warn!(
                        ?message_id,
                        ?conversation_id,
                        "Removing all reactions from deleted message"
                    );
                    message.reactions.clear();
                }
            },

            MessageStateBody::Text(_) | MessageStateBody::Location(_) => {
                // No checks required.
            },
        }

        // Bail if the message ID was encountered before.
        if !self.message_ids.insert((conversation_id, message_id)) {
            warn!(
                ?message_id,
                ?conversation_id,
                "Skipping already encountered message"
            );
            return None;
        }

        // Everything passed, return true.
        trace!(
            ?message_id,
            ?conversation_id,
            "Sanitized message passed all checks"
        );
        Some(message)
    }
}

#[cfg(test)]
mod tests {
    use std::collections::{HashMap, HashSet};

    use assert_matches::assert_matches;
    use rstest::rstest;

    use crate::{
        common::{ConversationId, DistributionListId, GroupIdentity, MessageId, ThreemaId, keys::PublicKey},
        data_backup::{
            accountant::BackupAccountant,
            tests::{
                CONTACT_A, CONTACT_B, TestContactBuilder, TestDistributionListBuilder, TestGroupBuilder,
                TestMessageBuilder, TestPollBuilder, TestSettingsBuilder, UNKNOWN_ID, USER_ID,
            },
        },
        model::{
            contact::Contact,
            message::{
                DeletedMessageState, EmojiReaction, MessageReaction, MessageStateBody, MessageStateBodyType,
                MessageText, PollClose, PollOpen, TextMessageState,
            },
            poll::{Poll, PollId, PollVote, PollVotes},
            settings::Settings,
        },
        protobuf,
    };

    #[rstest]
    #[case::removes_user_from_blocked(
        TestSettingsBuilder::default()
            .blocked_identities(vec![CONTACT_A, USER_ID, CONTACT_B])
            .build(),
        vec![CONTACT_A, CONTACT_B],
        vec![],
    )]
    #[case::removes_user_from_sync_exclusion(
        TestSettingsBuilder::default()
            .exclude_from_sync_identities(vec![CONTACT_A, USER_ID, CONTACT_B])
            .build(),
        vec![],
        vec![CONTACT_A, CONTACT_B],
    )]
    #[case::noop_on_empty_blocked_and_sync(
        TestSettingsBuilder::default().build(),
        vec![],
        vec![],
    )]
    fn sanitize_settings(
        #[case] settings: Settings,
        #[case] expected_blocked: Vec<ThreemaId>,
        #[case] expected_sync_exclusion: Vec<ThreemaId>,
    ) {
        let settings = BackupAccountant::new(USER_ID).sanitize_settings(settings);
        assert_eq!(settings.blocked_identities, expected_blocked);
        assert_eq!(settings.exclude_from_sync_identities, expected_sync_exclusion);
    }

    #[test]
    fn check_and_add_contact_accepts_new_contact() {
        assert!(
            BackupAccountant::new(USER_ID)
                .check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build())
        );
    }

    #[test]
    fn check_and_add_contact_rejects_own_identity() {
        assert!(
            !BackupAccountant::new(USER_ID)
                .check_and_add_contact(&TestContactBuilder::default().identity(USER_ID).build())
        );
    }

    #[rstest]
    #[case::duplicate_public_key(
        TestContactBuilder::default()
            .identity(CONTACT_B)
            .public_key(PublicKey::from([1; PublicKey::LENGTH]))
            .build(),
        TestContactBuilder::default()
            .identity(CONTACT_A)
            .public_key(PublicKey::from([1; PublicKey::LENGTH]))
            .build()
    )]
    #[case::duplicate_identity(
        TestContactBuilder::default()
            .identity(CONTACT_A)
            .public_key(PublicKey::from([111; PublicKey::LENGTH]))
            .build(),
        TestContactBuilder::default()
            .identity(CONTACT_A)
            .public_key(PublicKey::from([222; PublicKey::LENGTH]))
            .build()
    )]
    fn check_and_add_contact_rejects_duplicates(#[case] contact: Contact, #[case] duplicate: Contact) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(accountant.check_and_add_contact(&contact));
        assert!(!accountant.check_and_add_contact(&duplicate));
    }

    #[rstest]
    #[case::keeps_only_valid(
        vec![CONTACT_A],
        HashSet::from([CONTACT_A]),
    )]
    #[case::removes_user(
        vec![USER_ID, CONTACT_A],
        HashSet::from([CONTACT_A]),
    )]
    #[case::removes_unknown_members(
        vec![CONTACT_A, UNKNOWN_ID],
        HashSet::from([CONTACT_A]),
    )]
    fn sanitize_and_add_distribution_list_accepts(
        #[case] members: Vec<ThreemaId>,
        #[case] expected_remaining: HashSet<ThreemaId>,
    ) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        assert_eq!(
            accountant
                .sanitize_and_add_distribution_list(
                    TestDistributionListBuilder::default()
                        .members(members.into_iter().collect())
                        .build()
                )
                .unwrap()
                .members,
            expected_remaining
        );
    }

    #[rstest]
    #[case::list_with_empty_members(vec![])]
    #[case::list_with_user_only_members(vec![USER_ID])]
    #[case::list_with_only_unknown_members(vec![UNKNOWN_ID])]
    fn sanitize_and_add_distribution_list_rejects(#[case] members: Vec<ThreemaId>) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        assert_eq!(
            accountant.sanitize_and_add_distribution_list(
                TestDistributionListBuilder::default()
                    .members(members.into_iter().collect())
                    .build()
            ),
            None
        );
    }

    #[test]
    fn sanitize_and_add_distribution_list_rejects_duplicate() {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        let distribution_list = TestDistributionListBuilder::default()
            .members([CONTACT_A].into_iter().collect())
            .build();

        assert_matches!(
            accountant.sanitize_and_add_distribution_list(distribution_list.clone()),
            Some(_)
        );
        assert_eq!(
            accountant.sanitize_and_add_distribution_list(distribution_list),
            None
        );
    }

    #[rstest]
    #[case::accepts_valid(
        USER_ID,
        vec![CONTACT_A],
        vec![CONTACT_A],
        HashSet::from([CONTACT_A]),
    )]
    #[case::removes_user_from_members(
        USER_ID,
        vec![CONTACT_A],
        vec![USER_ID, CONTACT_A],
        HashSet::from([CONTACT_A]),
    )]
    #[case::removes_creator_from_members(
        CONTACT_A,
        vec![CONTACT_A, CONTACT_B],
        vec![CONTACT_A, CONTACT_B],
        HashSet::from([CONTACT_B]),
    )]
    #[case::removes_unknown_members(
        USER_ID,
        vec![CONTACT_A],
        vec![CONTACT_A, UNKNOWN_ID],
        HashSet::from([CONTACT_A]),
    )]
    #[case::accepts_empty_members(
        USER_ID,
        vec![],
        vec![],
        HashSet::new(),
    )]
    fn sanitize_and_add_group_accepts(
        #[case] creator: ThreemaId,
        #[case] contacts: Vec<ThreemaId>,
        #[case] members: Vec<ThreemaId>,
        #[case] expected_remaining: HashSet<ThreemaId>,
    ) {
        let mut accountant = BackupAccountant::new(USER_ID);
        // Add the contacts.
        for (idx, identity) in contacts.into_iter().enumerate() {
            assert!(
                accountant.check_and_add_contact(
                    &TestContactBuilder::default()
                        .identity(identity)
                        .public_key(PublicKey::from(
                            [u8::try_from(idx + 1).unwrap(); PublicKey::LENGTH]
                        ))
                        .build(),
                )
            );
        }

        assert_eq!(
            accountant
                .sanitize_and_add_group(
                    TestGroupBuilder::default()
                        .identity(GroupIdentity {
                            group_id: 1,
                            creator_identity: creator,
                        })
                        .members(members.into_iter().collect())
                        .build()
                )
                .unwrap()
                .group
                .members,
            expected_remaining
        );
    }

    #[test]
    fn sanitize_and_add_group_rejects_unknown_creator() {
        assert_eq!(
            BackupAccountant::new(USER_ID).sanitize_and_add_group(
                TestGroupBuilder::default()
                    .identity(GroupIdentity {
                        group_id: 1,
                        creator_identity: UNKNOWN_ID,
                    })
                    .members(HashSet::new())
                    .build()
            ),
            None
        );
    }

    #[test]
    fn sanitize_and_add_group_rejects_duplicate() {
        let mut accountant = BackupAccountant::new(USER_ID);
        let group = TestGroupBuilder::default()
            .identity(GroupIdentity {
                group_id: 1,
                creator_identity: USER_ID,
            })
            .members(HashSet::new())
            .build();

        assert_matches!(accountant.sanitize_and_add_group(group.clone()), Some(_));
        assert_eq!(accountant.sanitize_and_add_group(group), None);
    }

    #[rstest]
    #[case::contact(ConversationId::Contact(CONTACT_A), CONTACT_A)]
    #[case::group(ConversationId::Group(GroupIdentity { group_id: 1, creator_identity: USER_ID }), USER_ID)]
    fn check_and_add_poll_accepts_valid_conversation(
        #[case] conversation_id: ConversationId,
        #[case] creator: ThreemaId,
    ) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        match &conversation_id {
            ConversationId::Contact(_) => {},
            ConversationId::Group(group_identity) => {
                assert_matches!(
                    accountant.sanitize_and_add_group(
                        TestGroupBuilder::default()
                            .identity(*group_identity)
                            .members([CONTACT_A].into_iter().collect())
                            .build(),
                    ),
                    Some(_)
                );
            },
            ConversationId::DistributionList(_) => unreachable!(),
        }

        assert!(
            accountant.check_and_add_poll(
                &TestPollBuilder::default()
                    .conversation_id(conversation_id)
                    .creator_identity(creator)
                    .build()
            )
        );
    }

    #[rstest]
    #[case::voter_user(USER_ID, vec![CONTACT_A])]
    #[case::voter_known_contact(CONTACT_A, vec![CONTACT_A])]
    fn check_and_add_poll_accepts_known_participants(
        #[case] voter: ThreemaId,
        #[case] contacts: Vec<ThreemaId>,
    ) {
        let mut accountant = BackupAccountant::new(USER_ID);
        for contact in contacts {
            assert!(
                accountant.check_and_add_contact(&TestContactBuilder::default().identity(contact).build(),)
            );
        }

        assert!(
            accountant.check_and_add_poll(
                &TestPollBuilder::default()
                    .conversation_id(ConversationId::Contact(CONTACT_A))
                    .creator_identity(CONTACT_A)
                    .votes(PollVotes::Votes(HashMap::from([(
                        voter,
                        PollVote {
                            choices: HashSet::new(),
                            created_at: 2_000_000,
                            modified_at: None,
                        },
                    )])))
                    .build()
            )
        );
    }

    #[rstest]
    #[case::distribution_list(ConversationId::DistributionList(DistributionListId(1)))]
    #[case::unknown_group(ConversationId::Group(GroupIdentity { group_id: 1, creator_identity: USER_ID }))]
    #[case::unknown_contact(ConversationId::Contact(CONTACT_A))]
    fn check_and_add_poll_rejects_unknown_conversation(#[case] conversation_id: ConversationId) {
        assert!(
            !BackupAccountant::new(USER_ID).check_and_add_poll(
                &TestPollBuilder::default()
                    .conversation_id(conversation_id)
                    .creator_identity(USER_ID)
                    .build()
            )
        );
    }

    #[rstest]
    #[case::unknown_creator(UNKNOWN_ID, CONTACT_A)]
    #[case::unknown_participants(CONTACT_A, UNKNOWN_ID)]
    fn check_and_add_poll_rejects(#[case] creator: ThreemaId, #[case] participant: ThreemaId) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        assert!(
            !accountant.check_and_add_poll(
                &TestPollBuilder::default()
                    .conversation_id(ConversationId::Contact(CONTACT_A))
                    .creator_identity(creator)
                    .votes(PollVotes::Votes(HashMap::from([(
                        participant,
                        PollVote {
                            choices: HashSet::new(),
                            created_at: 2_000_000,
                            modified_at: None,
                        },
                    )])))
                    .build()
            )
        );
    }

    #[test]
    fn check_and_add_poll_rejects_duplicate() {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        let poll = TestPollBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .build();

        assert!(accountant.check_and_add_poll(&poll));
        assert!(!accountant.check_and_add_poll(&poll));
    }

    #[rstest]
    #[case::contact(ConversationId::Contact(CONTACT_A))]
    #[case::group(ConversationId::Group(GroupIdentity { group_id: 1, creator_identity: USER_ID }))]
    #[case::distribution_list(ConversationId::DistributionList(DistributionListId(1)))]
    fn sanitize_and_add_message_accepts_valid_conversation(#[case] conversation_id: ConversationId) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        match &conversation_id {
            ConversationId::Contact(_) => {},
            ConversationId::Group(group_identity) => {
                assert_matches!(
                    accountant.sanitize_and_add_group(
                        TestGroupBuilder::default()
                            .identity(*group_identity)
                            .members([CONTACT_A].into_iter().collect())
                            .build(),
                    ),
                    Some(_)
                );
            },
            ConversationId::DistributionList(distribution_list_id) => {
                assert_matches!(
                    accountant.sanitize_and_add_distribution_list(
                        TestDistributionListBuilder::default()
                            .identity(*distribution_list_id)
                            .members([CONTACT_A].into_iter().collect())
                            .build(),
                    ),
                    Some(_)
                );
            },
        }

        let message = TestMessageBuilder::default()
            .conversation_id(conversation_id)
            .creator_identity(USER_ID)
            .build();

        assert_matches!(
            accountant.sanitize_and_add_message(message.clone()),
            Some(result) => { assert_eq!(result, message)}
        );
    }

    #[rstest]
    #[case::unknown_contact(ConversationId::Contact(CONTACT_A))]
    #[case::unknown_group(ConversationId::Group(GroupIdentity { group_id: 1, creator_identity: USER_ID }))]
    #[case::unknown_distribution_list(ConversationId::DistributionList(DistributionListId(1)))]
    fn sanitize_and_add_message_rejects_unknown_conversation(#[case] conversation_id: ConversationId) {
        assert_eq!(
            BackupAccountant::new(USER_ID).sanitize_and_add_message(
                TestMessageBuilder::default()
                    .conversation_id(conversation_id)
                    .creator_identity(USER_ID)
                    .build()
            ),
            None
        );
    }

    #[test]
    fn sanitize_and_add_message_rejects_non_direct_contact() {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            // Add the contact as 'Group' or 'Deleted' contact.
            accountant.check_and_add_contact(
                &TestContactBuilder::default()
                    .identity(CONTACT_A)
                    .acquaintance_level(protobuf::d2d_sync::contact::AcquaintanceLevel::GroupOrDeleted)
                    .build()
            ),
        );

        assert_eq!(
            accountant.sanitize_and_add_message(
                TestMessageBuilder::default()
                    .conversation_id(ConversationId::Contact(CONTACT_A))
                    .creator_identity(USER_ID)
                    .build()
            ),
            None
        );
    }

    #[rstest]
    #[case::removes_unknown_reactions(
        vec![
            MessageReaction {
                creator_identity: CONTACT_A,
                created_at: 2_000_001,
                emoji: EmojiReaction {
                    codepoint: "\u{1f44c}".to_owned(),
                },
            },
            MessageReaction {
                creator_identity: UNKNOWN_ID,
                created_at: 2_000_003,
                emoji: EmojiReaction {
                    codepoint: "\u{1f44e}".to_owned(),
                },
            },
            MessageReaction {
                creator_identity: USER_ID,
                created_at: 2_000_002,
                emoji: EmojiReaction {
                    codepoint: "\u{1f44d}".to_owned(),
                },
            },
        ],
        vec![
            MessageReaction {
                creator_identity: CONTACT_A,
                created_at: 2_000_001,
                emoji: EmojiReaction {
                    codepoint: "\u{1f44c}".to_owned(),
                },
            },
            MessageReaction {
                creator_identity: USER_ID,
                created_at: 2_000_002,
                emoji: EmojiReaction {
                    codepoint: "\u{1f44d}".to_owned(),
                },
            },
        ],
        MessageStateBody::Text(TextMessageState {
            original: MessageText {
                text: "Hello".to_owned(),
            },
            revisions: vec![],
        }),
    )]
    #[case::clears_deleted_reactions(
        vec![
            MessageReaction {
                creator_identity: USER_ID,
                created_at: 2_000_002,
                emoji: EmojiReaction {
                    codepoint: "\u{1f44d}".to_owned(),
                },
            },
        ],
        vec![],
        MessageStateBody::Deleted(DeletedMessageState {
            previous_message_type: MessageStateBodyType::Text,
            deleted_at: 2_000_001,
        })
    )]
    #[case::noop_deleted_empty_reactions(
        vec![],
        vec![],
        MessageStateBody::Deleted(DeletedMessageState {
            previous_message_type: MessageStateBodyType::Text,
            deleted_at: 2_000_001,
        })
    )]
    fn sanitize_and_add_message_reactions(
        #[case] reactions: Vec<MessageReaction>,
        #[case] expected_reactions: Vec<MessageReaction>,
        #[case] message_body: MessageStateBody,
    ) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        let message = TestMessageBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(USER_ID)
            .reactions(reactions.clone())
            .body(message_body)
            .build();

        assert_eq!(
            accountant.sanitize_and_add_message(message).unwrap().reactions,
            expected_reactions
        );
    }

    #[test]
    fn sanitize_and_add_message_rejects_duplicate_id() {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        let message = TestMessageBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(USER_ID)
            .build();

        assert_matches!(accountant.sanitize_and_add_message(message.clone()), Some(_));
        assert_eq!(accountant.sanitize_and_add_message(message), None);
    }

    #[rstest]
    #[case::poll_open_without_poll(
        vec![],
        MessageStateBody::PollOpen(PollOpen { id: PollId(1) }),
        false,
    )]
    #[case::poll_open_with_poll(
        vec![TestPollBuilder::default()
            .id(PollId(1))
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .build()],
            MessageStateBody::PollOpen(PollOpen { id: PollId(1) }),
            true,
        )]
    #[case::poll_close_without_poll(
        vec![],
        MessageStateBody::PollClose(PollClose { id: PollId(1) }),
        true,
    )]
    #[case::poll_close_with_poll(
        vec![TestPollBuilder::default()
            .id(PollId(1))
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .build()],
            MessageStateBody::PollClose(PollClose { id: PollId(1) }),
            true,
        )]
    fn sanitize_and_add_message_poll_message(
        #[case] polls: Vec<Poll>,
        #[case] poll_message: MessageStateBody,
        #[case] expected: bool,
    ) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        // Register the polls.
        for poll in polls {
            assert!(accountant.check_and_add_poll(&poll));
        }

        let message = TestMessageBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .body(poll_message)
            .build();

        if expected {
            assert_eq!(
                accountant.sanitize_and_add_message(message.clone()),
                Some(message)
            );
        } else {
            assert_eq!(accountant.sanitize_and_add_message(message), None);
        }
    }

    #[rstest]
    #[case::duplicated_poll_open(MessageStateBody::PollOpen(PollOpen { id: PollId(1) }))]
    #[case::duplicated_poll_close(MessageStateBody::PollClose(PollClose { id: PollId(1) }))]
    fn sanitize_and_add_message_rejects_poll_duplicates(#[case] poll_message: MessageStateBody) {
        let mut accountant = BackupAccountant::new(USER_ID);
        assert!(
            accountant.check_and_add_contact(&TestContactBuilder::default().identity(CONTACT_A).build(),)
        );

        let poll = TestPollBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .build();
        assert!(accountant.check_and_add_poll(&poll));

        assert_matches!(
            accountant.sanitize_and_add_message(
                TestMessageBuilder::default()
                    .conversation_id(ConversationId::Contact(CONTACT_A))
                    .creator_identity(CONTACT_A)
                    .message_id(MessageId(1))
                    .body(poll_message.clone())
                    .build()
            ),
            Some(_)
        );

        assert_eq!(
            accountant.sanitize_and_add_message(
                TestMessageBuilder::default()
                    .conversation_id(ConversationId::Contact(CONTACT_A))
                    .creator_identity(CONTACT_A)
                    .message_id(MessageId(2))
                    .body(poll_message)
                    .build()
            ),
            None
        );
    }
}

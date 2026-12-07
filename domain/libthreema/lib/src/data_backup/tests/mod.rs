//! Builder utilities for data backup tests.
//!
//! Provides builders for `Contact`, `Group`, `DistributionList`, `MessageState`, and `Poll` with defaults
//! for test data.

#[cfg(feature = "slow_tests")]
mod roundtrip;

use std::{
    collections::{HashMap, HashSet},
    panic,
    sync::{Arc, Mutex},
    thread,
};

use derive_builder::Builder;

use crate::{
    cli::provider::InMemoryDb,
    common::{
        ConversationId, DistributionListId, FeatureMask, GroupIdentity, MessageId, ThreemaId,
        config::FlavorType, keys::PublicKey,
    },
    data_backup::{
        DataBackupRestoreError,
        task::{
            DataBackupProviders,
            create::{
                DataBackupCreateInit, DataBackupCreateLocalWriteInstruction, DataBackupCreateLoop,
                DataBackupCreateTask, DataBackupCreateWriteInstruction,
            },
            restore::{
                DataBackupRestoreLocalReadInstruction, DataBackupRestoreLoop,
                DataBackupRestoreReadInstruction, DataBackupRestoreReadResponse, DataBackupRestoreResponse,
                DataBackupRestoreTask,
            },
        },
    },
    model::{
        contact::{Contact, ContactNotificationTriggerPolicyOverride},
        distribution_list::DistributionList,
        group::{Group, GroupWithProfilePicture},
        message::{
            MessageDirection, MessageReaction, MessageStarMarker, MessageState, MessageStateBody,
            MessageText, OutgoingMessageDirection, TextMessageState,
        },
        poll::{Poll, PollChoice, PollChoiceId, PollId, PollVotes},
        settings::Settings,
    },
    protobuf,
    work::properties::WorkAvailabilityStatus,
};

// Deterministic test identities.

pub(super) const USER_ID: ThreemaId = ThreemaId::predefined(*b"UUUUUUUU");
pub(super) const CONTACT_A: ThreemaId = ThreemaId::predefined(*b"AAAAAAAA");
pub(super) const CONTACT_B: ThreemaId = ThreemaId::predefined(*b"BBBBBBBB");
pub(super) const UNKNOWN_ID: ThreemaId = ThreemaId::predefined(*b"ZZZZZZZZ");

/// Poison the mutex of `provider`, so that every subsequent lock fails with a `PoisonError`.
pub(super) fn poison<TProvider>(provider: &Arc<Mutex<TProvider>>)
where
    TProvider: ?Sized + Send + 'static,
{
    // To poison a [`Mutex`] it has to be unwinding while its lock is held. We use
    // [`panic::resume_unwind`] to avoid a panic hook. The unwind is swallowed by the join, so a test
    // using this helper still passes.
    let provider = Arc::clone(provider);
    let result = thread::spawn(move || {
        let _guard = provider.lock().expect("Mutex should not be poisoned yet");
        panic::resume_unwind(Box::new(()));
    })
    .join();
    assert!(result.is_err(), "Poisoning thread should have unwound");
}

/// [`DataBackupProviders`] backed by a fresh [`InMemoryDb`].
///
/// An individual provider can be replaced by one of the failing mocks below via struct update syntax, or
/// be poisoned via [`poison`], to reach a specific error path.
pub(super) fn in_memory_providers(user_identity: ThreemaId) -> DataBackupProviders {
    let mut database = InMemoryDb::new(user_identity);
    database.data_backup_providers()
}

/// Create a data backup.
#[expect(dead_code, reason = "Used in slow_tests")]
fn create_backup(init: DataBackupCreateInit) -> Vec<u8> {
    let (mut task, _) = DataBackupCreateTask::new(init);
    let mut buffer: Vec<u8> = vec![];
    while let DataBackupCreateLoop::Instruction(instruction) = task.poll().unwrap() {
        if let Some(instruction) = instruction.write_instruction {
            match instruction {
                DataBackupCreateWriteInstruction::Local(DataBackupCreateLocalWriteInstruction::Append(
                    data,
                )) => {
                    buffer.extend_from_slice(&data);
                },

                DataBackupCreateWriteInstruction::Local(DataBackupCreateLocalWriteInstruction::WriteAt {
                    offset,
                    data,
                }) => {
                    let span =
                        usize::try_from(offset.0).unwrap()..usize::try_from(offset.0).unwrap() + data.len();
                    buffer[span].copy_from_slice(&data);
                },
            }
        }
    }
    buffer
}

/// The initial data needed to restore a data backup.
#[expect(dead_code, reason = "Used in slow_tests")]
struct RestoreInit {
    password: String,
    flavor: FlavorType,
}

/// Restore a data backup into a single in-memory database.
#[expect(dead_code, reason = "Used in slow_tests")]
fn restore_backup(buffer: &[u8], init: RestoreInit) -> Result<InMemoryDb, DataBackupRestoreError> {
    let mut database = None;
    let mut task = DataBackupRestoreTask::new(init.password, init.flavor);
    loop {
        match task.poll()? {
            DataBackupRestoreLoop::Instruction(instruction) => {
                let providers = {
                    instruction.identity_data.map(|identity_data| {
                        let mut initialized_database = InMemoryDb::new(identity_data.user_identity);
                        let providers = initialized_database.data_backup_providers();
                        database = Some(initialized_database);
                        providers
                    })
                };

                let read_response = {
                    instruction
                        .read_instruction
                        .map(|read_instruction| match read_instruction {
                            DataBackupRestoreReadInstruction::Local(
                                DataBackupRestoreLocalReadInstruction { offset, length },
                            ) => {
                                let span = usize::try_from(offset.0).unwrap()
                                    ..usize::try_from(offset.0 + u64::from(length)).unwrap();
                                let chunk = buffer[span].to_vec();
                                DataBackupRestoreReadResponse { offset, chunk }
                            },
                        })
                };

                task.response(DataBackupRestoreResponse {
                    providers,
                    read_response,
                })?;
            },

            DataBackupRestoreLoop::Done(()) => return Ok(database.unwrap()),
        }
    }
}

// Contact builder.

#[derive(Builder)]
#[builder(
    pattern = "owned",
    name = "TestContactBuilder",
    build_fn(name = "build_inner")
)]
pub(crate) struct TestContact {
    #[builder(setter(into))]
    identity: ThreemaId,

    #[builder(setter(into), default = PublicKey::from([1; PublicKey::LENGTH]))]
    public_key: PublicKey,

    #[builder(default = 1_000_000)]
    created_at: u64,

    #[builder(default = None)]
    last_update_at: Option<u64>,

    #[builder(default = String::new())]
    first_name: String,

    #[builder(default = String::new())]
    last_name: String,

    #[builder(default = String::new())]
    nickname: String,

    #[builder(default = protobuf::d2d_sync::contact::VerificationLevel::Unverified)]
    verification_level: protobuf::d2d_sync::contact::VerificationLevel,

    #[builder(default = protobuf::d2d_sync::contact::WorkVerificationLevel::None)]
    work_verification_level: protobuf::d2d_sync::contact::WorkVerificationLevel,

    #[builder(default = protobuf::d2d_sync::contact::IdentityType::Regular)]
    identity_type: protobuf::d2d_sync::contact::IdentityType,

    #[builder(default = protobuf::d2d_sync::contact::AcquaintanceLevel::Direct)]
    acquaintance_level: protobuf::d2d_sync::contact::AcquaintanceLevel,

    #[builder(default = protobuf::d2d_sync::contact::ActivityState::Active)]
    activity_state: protobuf::d2d_sync::contact::ActivityState,

    #[builder(default = FeatureMask(0))]
    feature_mask: FeatureMask,

    #[builder(default = protobuf::d2d_sync::contact::SyncState::Initial)]
    sync_state: protobuf::d2d_sync::contact::SyncState,

    #[builder(default = None)]
    work_last_full_sync_at: Option<u64>,

    #[builder(default = None)]
    work_availability_status: Option<WorkAvailabilityStatus>,

    #[builder(default = None)]
    read_receipt_policy_override: Option<protobuf::d2d_sync::ReadReceiptPolicy>,

    #[builder(default = None)]
    typing_indicator_policy_override: Option<protobuf::d2d_sync::TypingIndicatorPolicy>,

    #[builder(default = None)]
    notification_trigger_policy_override: Option<ContactNotificationTriggerPolicyOverride>,

    #[builder(default = protobuf::d2d_sync::ConversationCategory::Default)]
    conversation_category: protobuf::d2d_sync::ConversationCategory,

    #[builder(default = protobuf::d2d_sync::ConversationVisibility::Normal)]
    conversation_visibility: protobuf::d2d_sync::ConversationVisibility,
}
impl TestContactBuilder {
    pub(super) fn build(self) -> Contact {
        let data = self.build_inner().unwrap();
        Contact {
            identity: data.identity,
            public_key: data.public_key,
            created_at: data.created_at,
            last_update_at: data.last_update_at,
            first_name: data.first_name,
            last_name: data.last_name,
            nickname: data.nickname,
            verification_level: data.verification_level,
            work_verification_level: data.work_verification_level,
            identity_type: data.identity_type,
            acquaintance_level: data.acquaintance_level,
            activity_state: data.activity_state,
            feature_mask: data.feature_mask,
            sync_state: data.sync_state,
            work_last_full_sync_at: data.work_last_full_sync_at,
            work_availability_status: data.work_availability_status,
            read_receipt_policy_override: data.read_receipt_policy_override,
            typing_indicator_policy_override: data.typing_indicator_policy_override,
            notification_trigger_policy_override: data.notification_trigger_policy_override,
            conversation_category: data.conversation_category,
            conversation_visibility: data.conversation_visibility,
        }
    }
}

// Group builder.

#[derive(Builder)]
#[builder(pattern = "owned", name = "TestGroupBuilder", build_fn(name = "build_inner"))]
pub(crate) struct TestGroup {
    #[builder(setter(into))]
    identity: GroupIdentity,

    #[builder(default = "Test Group".to_owned())]
    name: String,

    #[builder(default = 1_000_000)]
    created_at: u64,

    #[builder(default = None)]
    last_update_at: Option<u64>,

    #[builder(default = protobuf::d2d_sync::group::UserState::Member)]
    user_state: protobuf::d2d_sync::group::UserState,

    #[builder(default = HashSet::new())]
    members: HashSet<ThreemaId>,

    #[builder(default = None)]
    notification_trigger_policy_override: Option<crate::model::group::GroupNotificationTriggerPolicyOverride>,

    #[builder(default = protobuf::d2d_sync::ConversationCategory::Default)]
    conversation_category: protobuf::d2d_sync::ConversationCategory,

    #[builder(default = protobuf::d2d_sync::ConversationVisibility::Normal)]
    conversation_visibility: protobuf::d2d_sync::ConversationVisibility,
}
impl TestGroupBuilder {
    pub(super) fn build(self) -> GroupWithProfilePicture {
        let data = self.build_inner().unwrap();
        GroupWithProfilePicture {
            group: Group {
                identity: data.identity,
                name: data.name,
                created_at: data.created_at,
                last_update_at: data.last_update_at,
                user_state: data.user_state,
                members: data.members,
                notification_trigger_policy_override: data.notification_trigger_policy_override,
                conversation_category: data.conversation_category,
                conversation_visibility: data.conversation_visibility,
            },

            profile_picture: None,
        }
    }
}

// Distribution list builder.

#[derive(Builder)]
#[builder(
    pattern = "owned",
    name = "TestDistributionListBuilder",
    build_fn(name = "build_inner")
)]
pub(crate) struct TestDistributionList {
    #[builder(setter(into), default = DistributionListId(1))]
    identity: DistributionListId,

    #[builder(default = "Test DL".to_owned())]
    name: String,

    #[builder(default = 1_000_000)]
    created_at: u64,

    #[builder(default = 1_000_000)]
    last_update_at: u64,

    #[builder(default = HashSet::new())]
    members: HashSet<ThreemaId>,

    #[builder(default = protobuf::d2d_sync::ConversationCategory::Default)]
    conversation_category: protobuf::d2d_sync::ConversationCategory,

    #[builder(default = protobuf::d2d_sync::ConversationVisibility::Normal)]
    conversation_visibility: protobuf::d2d_sync::ConversationVisibility,
}
impl TestDistributionListBuilder {
    pub(super) fn build(self) -> DistributionList {
        let data = self.build_inner().unwrap();
        DistributionList {
            identity: data.identity,
            name: data.name,
            created_at: data.created_at,
            last_update_at: data.last_update_at,
            members: data.members,
            conversation_category: data.conversation_category,
            conversation_visibility: data.conversation_visibility,
        }
    }
}

// Message builder.

#[derive(Builder)]
#[builder(
    pattern = "owned",
    name = "TestMessageBuilder",
    build_fn(name = "build_inner")
)]
pub(crate) struct TestMessage {
    #[builder(setter(into))]
    conversation_id: ConversationId,

    #[builder(setter(into))]
    creator_identity: ThreemaId,

    #[builder(setter(into), default = MessageId(1))]
    message_id: MessageId,

    #[builder(default = 2_000_000)]
    created_at: u64,

    #[builder(
        default = MessageDirection::Outgoing(OutgoingMessageDirection {
            sent_at: Some(2_000_001),
            delivered_at: None,
        })
    )]
    direction: MessageDirection,

    #[builder(default = None)]
    read_at: Option<u64>,

    #[builder(default = MessageStarMarker::None)]
    star_marker: MessageStarMarker,

    #[builder(default = Vec::new())]
    reactions: Vec<MessageReaction>,

    #[builder(
        default = MessageStateBody::Text(
            TextMessageState {
                original: MessageText {
                    text: "Hello".to_owned()
                },
                revisions: vec![]
            })
    )]
    body: MessageStateBody,
}
impl TestMessageBuilder {
    pub(super) fn build(self) -> MessageState {
        let data = self.build_inner().unwrap();
        MessageState {
            conversation_id: data.conversation_id,
            creator_identity: data.creator_identity,
            message_id: data.message_id,
            created_at: data.created_at,
            direction: data.direction,
            read_at: data.read_at,
            star_marker: data.star_marker,
            reactions: data.reactions,
            body: data.body,
        }
    }
}

// Poll builder.

#[derive(Builder)]
#[builder(pattern = "owned", name = "TestPollBuilder", build_fn(name = "build_inner"))]
pub(crate) struct TestPoll {
    #[builder(setter(into), default = PollId(1))]
    id: PollId,

    #[builder(setter(into))]
    conversation_id: ConversationId,

    #[builder(setter(into))]
    creator_identity: ThreemaId,

    #[builder(default = 1_000_000)]
    created_at: u64,

    #[builder(default = protobuf::data_backup::poll::PollState::Open)]
    state: protobuf::data_backup::poll::PollState,

    #[builder(default = "Test poll".to_owned())]
    description: String,

    #[builder(default = protobuf::data_backup::poll::PollAnswerType::SingleChoice)]
    answer_type: protobuf::data_backup::poll::PollAnswerType,

    #[builder(default = protobuf::data_backup::poll::PollAnnounceType::CreatorOnly)]
    announce_type: protobuf::data_backup::poll::PollAnnounceType,

    #[builder(default = protobuf::data_backup::poll::PollDisplayMode::List)]
    display_mode: protobuf::data_backup::poll::PollDisplayMode,

    #[builder(default = vec![
        PollChoice {
            id: PollChoiceId(1),
            description: "choose".to_owned(),
        },
    ])]
    choices: Vec<PollChoice>,

    #[builder(default = PollVotes::Votes(HashMap::new()))]
    votes: PollVotes,
}
impl TestPollBuilder {
    pub(super) fn build(self) -> Poll {
        let data = self.build_inner().unwrap();
        Poll {
            id: data.id,
            conversation_id: data.conversation_id,
            creator_identity: data.creator_identity,
            created_at: data.created_at,
            state: data.state,
            description: data.description,
            answer_type: data.answer_type,
            announce_type: data.announce_type,
            display_mode: data.display_mode,
            choices: data.choices,
            votes: data.votes,
        }
    }
}

// Settings builder.

#[derive(Builder)]
#[builder(
    pattern = "owned",
    name = "TestSettingsBuilder",
    build_fn(name = "build_inner")
)]
pub(crate) struct TestSettings {
    #[builder(default = Vec::new())]
    blocked_identities: Vec<ThreemaId>,

    #[builder(default = Vec::new())]
    exclude_from_sync_identities: Vec<ThreemaId>,
}
impl TestSettingsBuilder {
    pub(super) fn build(self) -> Settings {
        let data = self.build_inner().unwrap();
        Settings {
            blocked_identities: data.blocked_identities,
            exclude_from_sync_identities: data.exclude_from_sync_identities,
            ..Settings::default()
        }
    }
}

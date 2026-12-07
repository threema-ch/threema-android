//! Backup restore task.
use core::{iter, mem, ops::RangeInclusive};

use educe::Educe;
use itertools::Itertools as _;
use libthreema_macros::{DebugVariantNames, Name, VariantNames};
use tracing::{debug, trace};

use crate::{
    common::{
        HashedNonce, StreamOffset,
        config::FlavorType,
        keys::{DataBackupRootKey, DataBackupSalt},
        task::TaskLoop,
    },
    data_backup::{
        DataBackupRestoreContractViolationCause, DataBackupRestoreError,
        accountant::BackupAccountant,
        cipher::LayoutDecryptor,
        codec::container::ContainerDecoder as _,
        common::{Category, HeaderAndLayout, Layout, UserData},
        task::{
            DataBackupProviders,
            restore::reader::{PageBatch, PageDataBuffer, PageReader, PageReaderCheckpoint},
        },
    },
    model::{
        contact::ContactWithProfilePictures,
        distribution_list::DistributionList,
        group::GroupWithProfilePicture,
        message::MessageState,
        poll::Poll,
        settings::Settings,
        user_profile::{IdentityData, UserProfile},
    },
    protobuf,
    utils::{
        debug::{Name as _, debug_slice_length},
        frame::{
            FixedLengthFrameDecoder, VariableLengthFrameDecoder,
            VariableLengthFrameDecoderU32LittleEndianDelimited,
        },
    },
};

mod reader;

const SUPPORTED_VERSION_RANGE: RangeInclusive<u16> =
    protobuf::data_backup::ProtocolVersion::V0 as u16..=protobuf::data_backup::ProtocolVersion::V0 as u16;

/// Instruction to read a chunk of bytes from a local storage as part of a
/// [`DataBackupRestoreInstruction`].
///
/// 1. Let `source` be the source from which the bytes should be read from.
/// 2. Read `chunk` as the range of `source` from `offset` (inclusive) to `offset` + `length` (exclusive).
/// 3. If reading `chunk` failed, log an error, exceptionally abort the task.
/// 4. Provide `chunk` together with `offset` to the associated task as a [`DataBackupRestoreResponse`] and
///    poll again.
#[derive(Copy, Clone, Debug)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(test, derive(PartialEq))]
pub struct DataBackupRestoreLocalReadInstruction {
    /// The start of the requested chunk of bytes.
    pub offset: StreamOffset,

    /// The length of the requested chunk of bytes.
    pub length: u32,
}
impl TryFrom<PageBatch> for DataBackupRestoreLocalReadInstruction {
    type Error = DataBackupRestoreError;

    fn try_from(batch: PageBatch) -> Result<Self, Self::Error> {
        Ok(Self {
            offset: batch.offset.try_into()?,
            length: batch.length,
        })
    }
}

/// 1. Let `instruction` be the provided read instruction and handle it as described in the enum variant.
#[derive(Debug)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
pub enum DataBackupRestoreReadInstruction {
    /// Apply a local storage instruction. See [`DataBackupRestoreLocalReadInstruction`] for more details.
    Local(DataBackupRestoreLocalReadInstruction),
}

/// Possible response to a [`DataBackupRestoreReadInstruction`].
#[derive(Educe)]
#[educe(Debug)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct DataBackupRestoreReadResponse {
    /// The offset as defined in the [`DataBackupRestoreLocalReadInstruction`].
    pub offset: StreamOffset,

    /// The chunk as defined in the [`DataBackupRestoreLocalReadInstruction`].
    #[educe(Debug(method(debug_slice_length)))]
    pub chunk: Vec<u8>,
}

/// Possible response for a [`DataBackupRestoreTask`].
pub struct DataBackupRestoreResponse {
    /// Required to provide (exactly once) when [`IdentityData`] was present in the
    /// [`DataBackupRestoreInstruction`].
    pub providers: Option<DataBackupProviders>,

    /// Required to provide when a [`DataBackupRestoreReadInstruction`] was present in the
    /// [`DataBackupRestoreInstruction`].
    pub read_response: Option<DataBackupRestoreReadResponse>,
}

/// A state update, indicating transition to the next state in the data backup restore task.
///
/// When handling this state update, run the following steps:
///
/// 1. Let `state_update` be the [`DataBackupRestoreStateUpdate`].
/// 2. Advance the displayed status indicator to `state_update`.
///
/// Note: State updates can be expected to appear in the declaration order below.
#[derive(Clone, Copy, Debug)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(test, derive(PartialEq, Eq))]
pub enum DataBackupRestoreStateUpdate {
    /// Now restoring user data.
    UserData,

    /// Now restoring contacts.
    Contacts,

    /// Now restoring distribution lists.
    DistributionLists,

    /// Now restoring groups.
    Groups,

    /// Now restoring CSP nonces.
    CspNonces,

    /// Now restoring D2D nonces.
    D2dNonces,

    /// Now restoring polls.
    Polls,

    /// Now restoring messages.
    Messages,
}

/// An instruction returned by the restore task that the client must handle before polling again.
///
/// When handling this instruction, run the following steps:
///
/// 1. If `identity_data` is present:
///    1. Add `identity_data` to the application storage.
///    2. If the app is built for the _OnPrem_ flavor and the MDM parameters indicate that remote secret is
///       enabled, create and run a [`crate::remote_secret::setup::create::RemoteSecretCreateTask`].
///    3. Provide the [`DataBackupProviders`] as a response to the task.
/// 2. If `state_update` is present, handle it according to the steps defined in
///    [`DataBackupRestoreStateUpdate`].
/// 3. If `read_instruction` is present, handle it according to the steps defined in
///    [`DataBackupRestoreReadInstruction`].
pub struct DataBackupRestoreInstruction {
    /// User data.
    pub identity_data: Option<IdentityData>,

    /// The state to which the data backup restore task was advanced to.
    pub state_update: Option<DataBackupRestoreStateUpdate>,

    /// The read instruction that should be processed by the client.
    pub read_instruction: Option<DataBackupRestoreReadInstruction>,
}

/// Result of polling a [`DataBackupRestoreTask`].
pub type DataBackupRestoreLoop = TaskLoop<DataBackupRestoreInstruction, ()>;

/// [`HeaderAndLayout`] frame decoder.
type HeaderAndLayoutDecoder = FixedLengthFrameDecoder<{ HeaderAndLayout::LENGTH }>;

/// Acts as glue between reading pages and the respective location in the layout.
struct LayoutTracker {
    layout: Layout,
}
impl LayoutTracker {
    /// Create a page reader for a specific category, starting at the respective category span as declared by
    /// the layout.
    fn next_reader<TBuffer>(
        &mut self,
        checkpoint: PageReaderCheckpoint,
        category: Category,
        buffer: TBuffer,
    ) -> Result<PageReader<TBuffer>, DataBackupRestoreError>
    where
        TBuffer: PageDataBuffer,
    {
        let span = self.layout.span(category)?;
        Ok(PageReader::new(checkpoint, category, span, buffer)?)
    }
}

struct HeaderAndLayoutState {
    password: String,
    flavor: FlavorType,
    decoder: HeaderAndLayoutDecoder,
}

#[derive(Name)]
struct ReadUserDataState {
    flavor: FlavorType,
    layout_tracker: LayoutTracker,
    page_reader: PageReader<VariableLengthFrameDecoderU32LittleEndianDelimited>,
}

/// Note: This is an intermediate state that exists solely to give the clients a chance to add the providers.
struct AddUserDataState {
    layout_tracker: LayoutTracker,
    user_profile: UserProfile,
    settings: Box<Settings>,
    accountant: BackupAccountant,
    providers: Option<DataBackupProviders>,
    page_reader_checkpoint: PageReaderCheckpoint,
}

struct ContactsState {
    layout_tracker: LayoutTracker,
    accountant: BackupAccountant,
    providers: DataBackupProviders,
    page_reader: PageReader<VariableLengthFrameDecoderU32LittleEndianDelimited>,
}

struct DistributionListsState {
    layout_tracker: LayoutTracker,
    accountant: BackupAccountant,
    providers: DataBackupProviders,
    page_reader: PageReader<VariableLengthFrameDecoderU32LittleEndianDelimited>,
}

struct GroupsState {
    layout_tracker: LayoutTracker,
    accountant: BackupAccountant,
    providers: DataBackupProviders,
    page_reader: PageReader<VariableLengthFrameDecoderU32LittleEndianDelimited>,
}

struct CspNoncesState {
    layout_tracker: LayoutTracker,
    accountant: BackupAccountant,
    providers: DataBackupProviders,
    page_reader: PageReader<FixedLengthFrameDecoder<{ HashedNonce::LENGTH }>>,
}

struct D2dNoncesState {
    layout_tracker: LayoutTracker,
    accountant: BackupAccountant,
    providers: DataBackupProviders,
    page_reader: PageReader<FixedLengthFrameDecoder<{ HashedNonce::LENGTH }>>,
}

struct PollsState {
    layout_tracker: LayoutTracker,
    accountant: BackupAccountant,
    providers: DataBackupProviders,
    page_reader: PageReader<VariableLengthFrameDecoderU32LittleEndianDelimited>,
}

struct MessagesState {
    accountant: BackupAccountant,
    providers: DataBackupProviders,
    page_reader: PageReader<VariableLengthFrameDecoderU32LittleEndianDelimited>,
}

#[derive(DebugVariantNames, VariantNames)]
enum State {
    HeaderAndLayout(HeaderAndLayoutState),
    ReadUserData(ReadUserDataState),
    AddUserData(AddUserDataState),
    Contacts(ContactsState),
    DistributionLists(DistributionListsState),
    Groups(GroupsState),
    CspNonces(CspNoncesState),
    D2dNonces(D2dNoncesState),
    Polls(PollsState),
    Messages(MessagesState),
    Done,
    Error(DataBackupRestoreError),
}
impl State {
    #[tracing::instrument(skip_all)]
    fn poll_header_and_layout(
        mut state: HeaderAndLayoutState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read the header and the encrypted layout.
        let Some((header, layout)) = state
            .decoder
            .next_frame_and_then(HeaderAndLayout::decode)
            .transpose()?
        else {
            let instruction = DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: None,
                read_instruction: Some(DataBackupRestoreReadInstruction::Local(
                    DataBackupRestoreLocalReadInstruction {
                        offset: StreamOffset(state.decoder.buffered_length() as u64),
                        length: state
                            .decoder
                            .required_length()
                            .try_into()
                            .expect("Length of header and layout fits into u32"),
                    },
                )),
            });
            return Ok((Self::HeaderAndLayout(state), instruction));
        };
        if !state.decoder.dissolve().is_empty() {
            return Err(DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::OversizedHeaderAndLayout,
            ));
        }
        trace!(version = header.version, "Decoded header and encrypted layout");

        // Check version and whether the backup was written completely (does not contain stub values).
        if !SUPPORTED_VERSION_RANGE.contains(&header.version) {
            return Err(DataBackupRestoreError::UnsupportedVersion(header.version));
        }
        if header.salt.0 == [0; DataBackupSalt::LENGTH] {
            return Err(DataBackupRestoreError::IncompleteDataBackup);
        }

        // Decrypt and decode layout.
        let key = DataBackupRootKey::from_password(state.password, &header.salt);
        let layout = Layout::decode(&LayoutDecryptor::new(key.layout_key()).decrypt(header.bytes, layout)?)?;
        trace!(?layout, "Decoded and decrypted layout");

        // Advance to the next state.
        let mut layout_tracker = LayoutTracker { layout };
        let page_reader = layout_tracker.next_reader(
            PageReaderCheckpoint { key: key.page_key() },
            Category::UserData,
            VariableLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::ReadUserData(ReadUserDataState {
                flavor: state.flavor,
                layout_tracker,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::UserData),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_read_user_data(
        mut state: ReadUserDataState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read user data, or request more data.
        let Some(mut user_data) = state
            .page_reader
            .buffer()
            .next_frame_and_then(UserData::decode)
            .transpose()?
        else {
            let Some(batch) = state.page_reader.next_batch()? else {
                return Err(DataBackupRestoreError::IncompleteDataBackup);
            };
            return Ok((
                Self::ReadUserData(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        };
        let page_reader_checkpoint = state.page_reader.expect_consumed()?;

        // Ensure the backup was created by an application of the same flavor.
        if user_data.flavor != state.flavor {
            return Err(DataBackupRestoreError::FlavorMismatch {
                expected: state.flavor,
                actual: user_data.flavor,
            });
        }

        // Sanitize settings.
        let accountant = BackupAccountant::new(user_data.identity_data.user_identity);
        user_data.settings = accountant.sanitize_settings(user_data.settings);

        // Advance to the next state.
        Ok((
            Self::AddUserData(AddUserDataState {
                layout_tracker: state.layout_tracker,
                user_profile: user_data.user_profile,
                settings: Box::new(user_data.settings),
                accountant,
                providers: None,
                page_reader_checkpoint,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: Some(user_data.identity_data),
                state_update: None,
                read_instruction: None,
            }),
        ))
    }

    /// Note: This is an intermediate state to allow the caller to provide providers.
    #[tracing::instrument(skip_all)]
    fn poll_add_user_data(
        mut state: AddUserDataState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Bail if the providers have not been added.
        let Some(providers) = state.providers else {
            return Err(DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::ProvidersNotInitialized,
            ));
        };

        // Set the user profile.
        debug!("Applying user profile");
        trace!(user_profile = ?state.user_profile);
        providers.user_profile.lock()?.set(state.user_profile)?;

        // Set the settings.
        debug!("Applying user settings");
        trace!(settings = ?state.settings);
        providers.settings.lock()?.set(*state.settings)?;

        // Advance to the next state.
        let page_reader = state.layout_tracker.next_reader(
            state.page_reader_checkpoint,
            Category::Contacts,
            VariableLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::Contacts(ContactsState {
                layout_tracker: state.layout_tracker,
                accountant: state.accountant,
                providers,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::Contacts),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_contacts(
        mut state: ContactsState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read contacts.
        let contacts = iter::from_fn(|| {
            state
                .page_reader
                .buffer()
                .next_frame_and_then(ContactWithProfilePictures::decode)
        })
        .filter_ok(|contact| state.accountant.check_and_add_contact(&contact.contact))
        .collect::<Result<Vec<_>, _>>()?;
        state
            .providers
            .contacts
            .lock()?
            .add_with_profile_pictures(contacts)?;

        // Request more data until all contacts have been read.
        if let Some(batch) = state.page_reader.next_batch()? {
            return Ok((
                Self::Contacts(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        }
        let page_reader_checkpoint = state.page_reader.expect_consumed()?;

        // Advance to the next state.
        let page_reader = state.layout_tracker.next_reader(
            page_reader_checkpoint,
            Category::DistributionLists,
            VariableLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::DistributionLists(DistributionListsState {
                layout_tracker: state.layout_tracker,
                accountant: state.accountant,
                providers: state.providers,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::DistributionLists),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_distribution_lists(
        mut state: DistributionListsState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read distribution lists.
        let distribution_lists = iter::from_fn(|| {
            state
                .page_reader
                .buffer()
                .next_frame_and_then(DistributionList::decode)
        })
        .filter_map_ok(|distribution_list| {
            state
                .accountant
                .sanitize_and_add_distribution_list(distribution_list)
        })
        .collect::<Result<Vec<_>, _>>()?;
        state
            .providers
            .distribution_lists
            .lock()?
            .add(distribution_lists)?;

        // Request more data until all distribution lists have been read.
        if let Some(batch) = state.page_reader.next_batch()? {
            return Ok((
                Self::DistributionLists(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        }
        let page_reader_checkpoint = state.page_reader.expect_consumed()?;

        // Advance to the next state.
        let page_reader = state.layout_tracker.next_reader(
            page_reader_checkpoint,
            Category::Groups,
            VariableLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::Groups(GroupsState {
                layout_tracker: state.layout_tracker,
                accountant: state.accountant,
                providers: state.providers,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::Groups),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_groups(mut state: GroupsState) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read groups.
        let groups = iter::from_fn(|| {
            state
                .page_reader
                .buffer()
                .next_frame_and_then(GroupWithProfilePicture::decode)
        })
        .filter_map_ok(|group| state.accountant.sanitize_and_add_group(group))
        .collect::<Result<Vec<_>, _>>()?;
        state.providers.groups.lock()?.add_with_profile_picture(groups)?;

        // Request more data until all groups have been read.
        if let Some(batch) = state.page_reader.next_batch()? {
            return Ok((
                Self::Groups(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        }
        let page_reader_checkpoint = state.page_reader.expect_consumed()?;

        // Advance to the next state.
        let page_reader = state.layout_tracker.next_reader(
            page_reader_checkpoint,
            Category::CspNonces,
            FixedLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::CspNonces(CspNoncesState {
                layout_tracker: state.layout_tracker,
                accountant: state.accountant,
                providers: state.providers,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::CspNonces),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_csp_nonces(
        mut state: CspNoncesState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read CSP nonces.
        let nonces = iter::from_fn(|| {
            state
                .page_reader
                .buffer()
                .next_frame_and_then(|nonce| HashedNonce::from(*nonce))
        })
        .collect::<Vec<_>>();
        state.providers.csp_nonces.lock()?.add_many(nonces)?;

        // Request more data until all CSP nonces have been read.
        if let Some(batch) = state.page_reader.next_batch()? {
            return Ok((
                Self::CspNonces(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        }
        let page_reader_checkpoint = state.page_reader.expect_consumed()?;

        // Advance to the next state.
        let page_reader = state.layout_tracker.next_reader(
            page_reader_checkpoint,
            Category::D2dNonces,
            FixedLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::D2dNonces(D2dNoncesState {
                layout_tracker: state.layout_tracker,
                accountant: state.accountant,
                providers: state.providers,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::D2dNonces),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_d2d_nonces(
        mut state: D2dNoncesState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read D2d nonces.
        let nonces = iter::from_fn(|| {
            state
                .page_reader
                .buffer()
                .next_frame_and_then(|nonce| HashedNonce::from(*nonce))
        })
        .collect::<Vec<_>>();
        state.providers.d2d_nonces.lock()?.add_many(nonces)?;

        // Request more data until all D2D nonces have been read.
        if let Some(batch) = state.page_reader.next_batch()? {
            return Ok((
                Self::D2dNonces(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        }
        let page_reader_checkpoint = state.page_reader.expect_consumed()?;

        // Advance to the next state.
        let page_reader = state.layout_tracker.next_reader(
            page_reader_checkpoint,
            Category::Polls,
            VariableLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::Polls(PollsState {
                layout_tracker: state.layout_tracker,
                accountant: state.accountant,
                providers: state.providers,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::Polls),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_polls(mut state: PollsState) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read polls.
        let polls = iter::from_fn(|| state.page_reader.buffer().next_frame_and_then(Poll::decode))
            .filter_ok(|poll| state.accountant.check_and_add_poll(poll))
            .collect::<Result<Vec<_>, _>>()?;
        state.providers.polls.lock()?.add(polls)?;

        // Request more data until all polls have been read.
        if let Some(batch) = state.page_reader.next_batch()? {
            return Ok((
                Self::Polls(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        }
        let page_reader_checkpoint = state.page_reader.expect_consumed()?;

        // Advance to the next state.
        let page_reader = state.layout_tracker.next_reader(
            page_reader_checkpoint,
            Category::Messages,
            VariableLengthFrameDecoder::new(),
        )?;
        Ok((
            Self::Messages(MessagesState {
                accountant: state.accountant,
                providers: state.providers,
                page_reader,
            }),
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::Messages),
                read_instruction: None,
            }),
        ))
    }

    #[tracing::instrument(skip_all)]
    fn poll_messages(
        mut state: MessagesState,
    ) -> Result<(Self, DataBackupRestoreLoop), DataBackupRestoreError> {
        // Read messages.
        let messages = iter::from_fn(|| {
            state
                .page_reader
                .buffer()
                .next_frame_and_then(MessageState::decode)
        })
        .filter_map_ok(|message| state.accountant.sanitize_and_add_message(message))
        .collect::<Result<Vec<_>, _>>()?;
        state.providers.conversations.lock()?.add_messages(messages)?;

        // Request more data until all messages have been read.
        if let Some(batch) = state.page_reader.next_batch()? {
            return Ok((
                Self::Messages(state),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    identity_data: None,
                    state_update: None,
                    read_instruction: Some(DataBackupRestoreReadInstruction::Local(batch.try_into()?)),
                }),
            ));
        }
        let _ = state.page_reader.expect_consumed()?;

        // Advance to the next state.
        Ok((Self::Done, DataBackupRestoreLoop::Done(())))
    }
}

/// Task for restoring a data backup.
///
/// The task progresses through the states as indicated by [`DataBackupRestoreStateUpdate`] sequentially. Any
/// error condition returned by the restore task should result in a rollback of the partial data backup on
/// client side!
#[derive(Educe, Name)]
#[educe(Debug)]
pub struct DataBackupRestoreTask {
    state: State,
}
impl DataBackupRestoreTask {
    /// Create a new task for restoring a data backup.
    #[must_use]
    #[tracing::instrument(skip_all)]
    pub fn new(password: String, flavor: FlavorType) -> Self {
        Self {
            state: State::HeaderAndLayout(HeaderAndLayoutState {
                password,
                flavor,
                decoder: FixedLengthFrameDecoder::new(),
            }),
        }
    }

    /// Poll to advance the state.
    ///
    /// Returns a [`DataBackupRestoreLoop`] indicating the next action. If this method returns an error, the
    /// task is permanently in the error state. Subsequent calls will return the same error.
    ///
    /// # Errors
    ///
    /// Returns [`DataBackupRestoreError`] for all possible reasons, including provider errors propagated from
    /// the client application.
    #[tracing::instrument(skip_all, fields(?self))]
    pub fn poll(&mut self) -> Result<DataBackupRestoreLoop, DataBackupRestoreError> {
        let result = match mem::replace(
            &mut self.state,
            State::Error(DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::Other(format!(
                    "{} in a transitional state",
                    Self::NAME
                )),
            )),
        ) {
            State::HeaderAndLayout(state) => State::poll_header_and_layout(state),
            State::ReadUserData(state) => State::poll_read_user_data(state),
            State::AddUserData(state) => State::poll_add_user_data(state),
            State::Contacts(state) => State::poll_contacts(state),
            State::DistributionLists(state) => State::poll_distribution_lists(state),
            State::Groups(state) => State::poll_groups(state),
            State::CspNonces(state) => State::poll_csp_nonces(state),
            State::D2dNonces(state) => State::poll_d2d_nonces(state),
            State::Polls(state) => State::poll_polls(state),
            State::Messages(state) => State::poll_messages(state),
            State::Done => Err(DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::TaskDone,
            )),
            State::Error(error) => Err(error),
        };

        match result {
            Ok((state, instruction)) => {
                self.state = state;
                debug!(state = ?self.state, "Changed state");
                Ok(instruction)
            },
            Err(error) => {
                self.state = State::Error(error.clone());
                debug!(state = ?self.state, "Changed state to error");
                Err(error)
            },
        }
    }

    /// Possible results after handling a [`DataBackupRestoreInstruction`].
    ///
    /// # Errors
    ///
    /// Returns a [`DataBackupRestoreError`] if the task is in an invalid state.
    #[tracing::instrument(skip_all, fields(state = ?self.state))]
    pub fn response(
        &mut self,
        DataBackupRestoreResponse {
            providers,
            read_response,
        }: DataBackupRestoreResponse,
    ) -> Result<(), DataBackupRestoreError> {
        // Handle providers.
        if let Some(providers) = providers {
            let State::AddUserData(state) = &mut self.state else {
                return Err(DataBackupRestoreError::ContractViolation(
                    DataBackupRestoreContractViolationCause::InvalidStateForProviders(State::ADD_USER_DATA),
                ));
            };
            if state.providers.is_some() {
                return Err(DataBackupRestoreError::ContractViolation(
                    DataBackupRestoreContractViolationCause::ProvidersAlreadyAdded,
                ));
            }
            state.providers = Some(providers);
        }

        // Handle read response.
        if let Some(read_response) = read_response {
            // Add chunk to the respective decoder/reader.
            let chunk_length = read_response.chunk.len();
            trace!(length = ?chunk_length, "Adding chunk");
            match &mut self.state {
                State::HeaderAndLayout(state) => {
                    let _ = state.decoder.add_chunks(&[read_response.chunk.as_slice()]);
                    Ok(())
                },
                State::ReadUserData(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::Contacts(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::DistributionLists(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::Groups(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::CspNonces(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::D2dNonces(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::Polls(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::Messages(state) => state
                    .page_reader
                    .add_pages(read_response.offset.try_into()?, &read_response.chunk),
                State::AddUserData(_) | State::Done | State::Error(_) => {
                    return Err(DataBackupRestoreError::ContractViolation(
                        DataBackupRestoreContractViolationCause::InvalidStateForChunk(
                            self.state.variant_name(),
                        ),
                    ));
                },
            }?;
        }

        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use std::{
        collections::HashSet,
        sync::{Arc, Mutex},
    };

    use assert_matches::assert_matches;
    use derive_builder::Builder;
    use rstest::rstest;

    use crate::{
        common::{
            ConversationId, ConversationType, GroupIdentity, HashedNonce, StreamOffset, ThreemaId,
            config::FlavorType,
            keys::{DataBackupRootKey, DataBackupSalt},
        },
        data_backup::{
            DataBackupDecodeErrorSource, DataBackupRestoreContractViolationCause, DataBackupRestoreError,
            DataBackupRestoreInternalErrorCause, HeaderAndLayout,
            accountant::BackupAccountant,
            cipher::{LayoutEncryptor, PageEncryptor, PageNumber},
            codec::container::ContainerEncoder as _,
            common::{
                Category, CategoryPosition, Header, Layout, LayoutBuilder, Offset, Page, PageLength, UserData,
            },
            task::{
                DataBackupProviders,
                restore::{
                    AddUserDataState, ContactsState, CspNoncesState, D2dNoncesState,
                    DataBackupRestoreInstruction, DataBackupRestoreLocalReadInstruction,
                    DataBackupRestoreLoop, DataBackupRestoreReadInstruction, DataBackupRestoreReadResponse,
                    DataBackupRestoreResponse, DataBackupRestoreStateUpdate, DataBackupRestoreTask,
                    DistributionListsState, GroupsState, HeaderAndLayoutState, LayoutTracker, MessagesState,
                    PageBatch, PageDataBuffer, PageReader, PageReaderCheckpoint, PollsState,
                    ReadUserDataState, SUPPORTED_VERSION_RANGE, State,
                },
            },
            tests::{
                CONTACT_A, TestMessageBuilder, TestPollBuilder, UNKNOWN_ID, USER_ID, in_memory_providers,
                poison,
            },
        },
        model::{
            contact::{Contact, ContactProvider, ContactWithProfilePictures},
            distribution_list::DistributionList,
            group::{Group, GroupWithProfilePicture},
            message::MessageState,
            poll::Poll,
            profile::ProfilePicture,
            settings::Settings,
            user_profile::{IdentityData, UserProfile},
        },
        provider::{BatchIterator, NonceProvider, ProviderError},
        utils::{
            debug::Name as _,
            frame::{FixedLengthFrameDecoder, VariableLengthFrameDecoder},
            sync::MutexPoisonPanic as _,
        },
    };

    /// Setup [`LayoutTracker`] and [`PageReader`] positioned at `category`, as the preceding state would
    /// return it.
    fn category_reader<TBuffer>(
        context: &Context,
        category: Category,
        buffer: TBuffer,
    ) -> (LayoutTracker, PageReader<TBuffer>)
    where
        TBuffer: PageDataBuffer,
    {
        let mut layout_tracker = LayoutTracker {
            layout: context.layout.clone(),
        };
        let page_reader = layout_tracker
            .next_reader(
                PageReaderCheckpoint {
                    key: context.key.page_key(),
                },
                category,
                buffer,
            )
            .unwrap();
        (layout_tracker, page_reader)
    }

    /// Encodes `frame` into a single page of `category` and adds it to `reader` at `offset`.
    fn add_page<TBuffer>(
        context: &Context,
        reader: &mut PageReader<TBuffer>,
        category: Category,
        offset: Offset,
        frame: &[u8],
    ) -> anyhow::Result<()>
    where
        TBuffer: PageDataBuffer,
    {
        let page = Page::encode(context.layout.span(category)?.page_length, frame)?;
        let mut page_number = PageNumber::new();
        let encrypted_page =
            PageEncryptor::new(context.key.page_key(), category).encrypt(&mut page_number, page)?;
        reader.add_pages(offset, &encrypted_page)?;
        Ok(())
    }

    /// Error returned by the mock providers below for methods the restore task never calls.
    ///
    /// Note: An error rather than `unimplemented!` so that an unexpected call fails the test with a readable
    /// message instead of unwinding. A panic would also stop a debugger that breaks on Rust panics.
    fn unused_by_restore() -> ProviderError {
        ProviderError::ContractViolation("Not used by the restore task".to_owned())
    }

    /// Mock [`ContactProvider`] to return a preset error.
    struct FailingContactsProvider {
        error: Option<ProviderError>,
    }
    impl FailingContactsProvider {
        fn new(error: ProviderError) -> Self {
            Self { error: Some(error) }
        }
    }
    impl ContactProvider for FailingContactsProvider {
        fn add(&mut self, _contacts: Vec<Contact>) -> Result<(), ProviderError> {
            Err(unused_by_restore())
        }

        fn add_with_profile_pictures(
            &mut self,
            _contacts: Vec<ContactWithProfilePictures>,
        ) -> Result<(), ProviderError> {
            Err(self
                .error
                .take()
                .unwrap_or_else(|| ProviderError::ContractViolation("Already failed once".to_owned())))
        }

        fn count_existing(&self, _identities: &[ThreemaId]) -> Result<usize, ProviderError> {
            Err(unused_by_restore())
        }

        fn get(&self, _identity: ThreemaId) -> Result<Option<Contact>, ProviderError> {
            Err(unused_by_restore())
        }

        fn get_identities(&self) -> Result<HashSet<ThreemaId>, ProviderError> {
            Err(unused_by_restore())
        }

        fn get_iterator(
            &self,
        ) -> Result<Box<dyn BatchIterator<ContactWithProfilePictures> + Send + Sync>, ProviderError> {
            Err(unused_by_restore())
        }

        fn get_with_profile_pictures(
            &self,
            _identity: ThreemaId,
        ) -> Result<Option<ContactWithProfilePictures>, ProviderError> {
            Err(unused_by_restore())
        }

        fn has(&self, _identity: ThreemaId) -> Result<bool, ProviderError> {
            Err(unused_by_restore())
        }

        fn is_explicitly_blocked(&self, _identity: ThreemaId) -> Result<bool, ProviderError> {
            Err(unused_by_restore())
        }

        fn set_contact_defined_profile_picture(
            &self,
            _identity: ThreemaId,
            _profile_picture: Option<ProfilePicture>,
        ) -> Result<(), ProviderError> {
            Err(unused_by_restore())
        }

        fn set_user_defined_profile_picture(
            &self,
            _identity: ThreemaId,
            _profile_picture: Option<ProfilePicture>,
        ) -> Result<(), ProviderError> {
            Err(unused_by_restore())
        }

        fn update(
            &mut self,
            _updates: Vec<crate::model::contact::ContactUpdate>,
        ) -> Result<(), ProviderError> {
            Err(unused_by_restore())
        }
    }

    /// Mock [`NonceProvider`] recording every nonce it received, in order.
    ///
    /// Note: The in-memory provider keeps nonces in a `BTreeSet` and would therefore deduplicate them, hiding
    /// whether [`State::poll_csp_nonces`] passes duplicates through. The recorded [`Vec`] is shared via an
    /// [`Arc`] so a test can still inspect it after the provider has been type-erased into
    /// [`DataBackupProviders`].
    struct RecordingNonceProvider {
        received: Arc<Mutex<Vec<HashedNonce>>>,
    }
    impl NonceProvider for RecordingNonceProvider {
        fn add_many(&mut self, hashed_nonces: Vec<HashedNonce>) -> Result<(), ProviderError> {
            self.received.lock_unwrap().extend(hashed_nonces);
            Ok(())
        }

        fn get_iterator(&self) -> Result<Box<dyn BatchIterator<HashedNonce> + Send + Sync>, ProviderError> {
            Err(unused_by_restore())
        }

        fn has(&self, _hashed_nonce: &HashedNonce) -> Result<bool, ProviderError> {
            Err(unused_by_restore())
        }
    }

    /// A frame with a well-formed u32 little-endian delimiter whose payload is not a valid protobuf message.
    fn get_invalid_frame() -> Vec<u8> {
        // Use an unterminated protobuf varint as payload to enforce a protobuf decoding error on that frame.
        // A protobuf "varint" spans one or more bytes, with the high bit of each byte meaning "more
        // bytes follow". All four `0xff` bytes set that bit, so the first varint of the message never
        // terminates and the decoder runs out of input.
        let payload = [0xff_u8; 4];
        let mut frame = u32::try_from(payload.len()).unwrap().to_le_bytes().to_vec();
        frame.extend_from_slice(&payload);
        frame
    }

    #[test]
    fn local_read_instruction_from_page_batch_offset_overflow() {
        let batch = PageBatch {
            offset: Offset(u64::MAX),
            length: 1,
        };

        assert_matches!(
            DataBackupRestoreLocalReadInstruction::try_from(batch).unwrap_err(),
            DataBackupRestoreError::InternalError(DataBackupRestoreInternalErrorCause::OffsetOverflow)
        );
    }

    #[test]
    fn local_read_instruction_from_page_batch() -> anyhow::Result<()> {
        let batch = PageBatch {
            offset: Offset(123),
            length: 456,
        };

        assert_eq!(
            DataBackupRestoreLocalReadInstruction::try_from(batch)?,
            DataBackupRestoreLocalReadInstruction {
                offset: StreamOffset(HeaderAndLayout::LENGTH as u64 + 123),
                length: 456,
            }
        );

        Ok(())
    }

    fn minimal_layout() -> LayoutBuilder {
        let page_length = PageLength::new::<128>();
        let empty_category = CategoryPosition {
            offset: Offset(u64::from(page_length.length_with_overhead)),
            length: page_length,
        };
        let mut layout_builder = LayoutBuilder::default();
        let _ = layout_builder
            .user_data(CategoryPosition {
                offset: Offset(0),
                length: page_length,
            })
            .contacts(empty_category)
            .distribution_lists(empty_category)
            .groups(empty_category)
            .csp_nonces(empty_category)
            .d2d_nonces(empty_category)
            .polls(empty_category)
            .messages(empty_category)
            .snapshot_seal(Offset(u64::from(page_length.length_with_overhead)));
        layout_builder
    }

    #[derive(Builder)]
    #[builder(pattern = "owned")]
    struct ContextInit {
        #[builder(default = "\"Hafechääs\"")]
        password: &'static str,

        #[builder(default = [1_u8; DataBackupSalt::LENGTH])]
        salt: [u8; DataBackupSalt::LENGTH],

        #[builder(default = FlavorType::Consumer)]
        flavor: FlavorType,

        #[builder(setter(custom), default = minimal_layout())]
        layout: LayoutBuilder,
    }
    impl ContextInitBuilder {
        fn layout<TMapFn>(mut self, map_fn: TMapFn) -> Self
        where
            TMapFn: FnOnce(&mut LayoutBuilder),
        {
            map_fn(self.layout.get_or_insert_with(minimal_layout));
            self
        }
    }

    struct Context {
        password: String,
        flavor: FlavorType,
        salt: DataBackupSalt,
        key: DataBackupRootKey,
        layout: Layout,
    }
    impl Context {
        fn encode_and_encrypt_header_and_layout(&self) -> [u8; HeaderAndLayout::LENGTH] {
            let header = Header::encode(DataBackupSalt(self.salt.0));
            let layout = LayoutEncryptor::new(self.key.layout_key())
                .encrypt(&header, self.layout.clone().encode())
                .unwrap();
            HeaderAndLayout::encode(header, layout)
        }
    }
    impl From<ContextInit> for Context {
        fn from(init: ContextInit) -> Self {
            let salt = DataBackupSalt(init.salt);
            let key = DataBackupRootKey::from_password(init.password.to_owned(), &salt);
            Self {
                password: init.password.to_owned(),
                flavor: init.flavor,
                salt,
                key,
                layout: init.layout.build().unwrap(),
            }
        }
    }

    // Unit tests for [`State::poll_header_and_layout`].

    #[test]
    fn header_and_layout_invalid_magic() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let invalid_magic: [u8; 16] = *b"invalid----magic";
        let mut header_and_layout = context.encode_and_encrypt_header_and_layout().to_vec();
        let _ = header_and_layout.splice(..invalid_magic.len(), invalid_magic);

        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(header_and_layout),
        };

        assert_matches!(
            State::poll_header_and_layout(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed {
                name: Header::NAME,
                source: DataBackupDecodeErrorSource::InvalidMagicString,
            }
        );

        Ok(())
    }

    #[test]
    fn header_and_layout_undersized() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);

        // Store an undersized header and layout (by 1 byte) in the state.
        let mut header_and_layout = context.encode_and_encrypt_header_and_layout().to_vec();
        let header_and_layout_length = header_and_layout.len();
        header_and_layout.truncate(header_and_layout_length - 1);
        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(header_and_layout),
        };

        let (state, result) = State::poll_header_and_layout(state)?;
        assert_matches!(state, State::HeaderAndLayout(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset((header_and_layout_length as u64) - 1));
                assert_eq!(length, 1);
            }
        );

        Ok(())
    }

    #[test]
    fn header_and_layout_oversized() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);

        // Store an oversized header and layout (by 1 byte) in the state.
        let mut header_and_layout = context.encode_and_encrypt_header_and_layout().to_vec();
        header_and_layout.extend_from_slice(b"hihi");
        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(header_and_layout),
        };

        assert_matches!(
            State::poll_header_and_layout(state).unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::OversizedHeaderAndLayout,
            )
        );

        Ok(())
    }

    #[rstest]
    #[case::invalid_version_max_off_by_one(
        (*SUPPORTED_VERSION_RANGE.end()).checked_add(1).unwrap()
    )]
    #[case::invalid_version_max_u16(u16::MAX)]
    fn header_and_layout_invalid_version(#[case] version: u16) -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);

        // Store a header with a modified and unsupported version in the state.
        let mut header_and_layout = context.encode_and_encrypt_header_and_layout().to_vec();
        header_and_layout[16..18].copy_from_slice(&version.to_le_bytes());
        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(header_and_layout),
        };

        assert_matches!(
            State::poll_header_and_layout(state).unwrap_err(),
            DataBackupRestoreError::UnsupportedVersion(header_version) => {
                assert_eq!(header_version, version);
            }
        );

        Ok(())
    }

    #[rstest]
    #[case::min_version(SUPPORTED_VERSION_RANGE.min().unwrap())]
    #[case::max_version(SUPPORTED_VERSION_RANGE.max().unwrap())]
    fn header_and_layout_supported_version(#[case] version: u16) -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);

        // Store a header with a modified version in the state.
        // Note: Byte format of header preamble (magic, protocol version) is fixed!!!
        let mut header_and_layout = context.encode_and_encrypt_header_and_layout().to_vec();
        header_and_layout[16..18].copy_from_slice(&version.to_le_bytes());
        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(header_and_layout),
        };

        assert_matches!(
            State::poll_header_and_layout(state)?,
            (
                State::ReadUserData(_),
                DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                    state_update: Some(DataBackupRestoreStateUpdate::UserData),
                    ..
                }),
            )
        );

        Ok(())
    }

    #[test]
    fn header_and_layout_incomplete() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(HeaderAndLayout::stub().to_vec()),
        };

        assert_matches!(
            State::poll_header_and_layout(state).unwrap_err(),
            DataBackupRestoreError::IncompleteDataBackup
        );

        Ok(())
    }

    #[test]
    fn header_and_layout_layout_not_decryptable() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let state = HeaderAndLayoutState {
            password: "WrongPassword".to_owned(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(
                context.encode_and_encrypt_header_and_layout().to_vec(),
            ),
        };

        assert_matches!(
            State::poll_header_and_layout(state).unwrap_err(),
            DataBackupRestoreError::DecryptionFailed { .. }
        );

        Ok(())
    }

    #[test]
    fn header_and_layout_layout_not_decodable() -> anyhow::Result<()> {
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.user_data(CategoryPosition {
                        offset: Offset(42),
                        length: PageLength::new::<128>(),
                    });
                })
                .build()?,
        );
        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(
                context.encode_and_encrypt_header_and_layout().to_vec(),
            ),
        };

        assert_matches!(
            State::poll_header_and_layout(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed { name, .. } => {
                assert_eq!(name, Layout::NAME);
            }
        );

        Ok(())
    }

    #[test]
    fn header_and_layout() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let state = HeaderAndLayoutState {
            password: context.password.clone(),
            flavor: context.flavor,
            decoder: FixedLengthFrameDecoder::new_with_data(
                context.encode_and_encrypt_header_and_layout().to_vec(),
            ),
        };

        let (state, result) = State::poll_header_and_layout(state)?;
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert_eq!(
            instruction.state_update,
            Some(DataBackupRestoreStateUpdate::UserData)
        );
        assert!(instruction.read_instruction.is_none());
        let layout_tracker = assert_matches!(
            state,
            State::ReadUserData(ReadUserDataState { layout_tracker, .. }) => layout_tracker
        );
        assert_eq!(layout_tracker.layout, context.layout);

        Ok(())
    }

    // Unit tests for [`State::poll_read_user_data`].

    /// [`ReadUserDataState`] as [`State::poll_header_and_layout`] would have left it.
    fn read_user_data_state(context: &Context) -> ReadUserDataState {
        let (layout_tracker, page_reader) =
            category_reader(context, Category::UserData, VariableLengthFrameDecoder::new());
        ReadUserDataState {
            flavor: context.flavor,
            layout_tracker,
            page_reader,
        }
    }

    #[test]
    fn read_user_data_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.user_data(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.contacts(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );

        let state = read_user_data_state(&context);
        let (state, result) = State::poll_read_user_data(state)?;
        assert_matches!(state, State::ReadUserData(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn read_user_data_incomplete_when_no_more_pages_no_frame() -> anyhow::Result<()> {
        // UserData span is empty (zero pages) and the buffer holds no frame.
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.user_data(CategoryPosition {
                        offset: Offset(0),
                        length: PageLength::new::<128>(),
                    });
                    let _ = layout.contacts(CategoryPosition {
                        offset: Offset(0),
                        length: PageLength::new::<128>(),
                    });
                })
                .build()?,
        );

        let state = read_user_data_state(&context);
        assert_matches!(
            State::poll_read_user_data(state).unwrap_err(),
            DataBackupRestoreError::IncompleteDataBackup
        );

        Ok(())
    }

    #[test]
    fn read_user_data_propagates_decode_failure() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = read_user_data_state(&context);
        state.page_reader.buffer().add_data(&get_invalid_frame());

        assert_matches!(
            State::poll_read_user_data(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed { name, .. } => {
                assert_eq!(name, UserData::NAME);
            }
        );

        Ok(())
    }

    #[test]
    fn read_user_data_leftover_pages() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = read_user_data_state(&context);
        state
            .page_reader
            .buffer()
            .add_data(&UserData::test_default().encode_u32_le_delimited()?);

        assert_matches!(
            State::poll_read_user_data(state).unwrap_err(),
            DataBackupRestoreError::InternalError(DataBackupRestoreInternalErrorCause::Other(error)) => {
                assert!(error.contains("Pages left over to read"));
            }
        );

        Ok(())
    }

    #[test]
    fn read_user_data_success() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);

        let mut state = read_user_data_state(&context);
        let user_data = UserData {
            identity_data: IdentityData::test_default(),
            settings: Settings {
                blocked_identities: vec![IdentityData::test_default().user_identity],
                ..Settings::default()
            },
            ..UserData::test_default()
        };
        let frame = user_data.encode_u32_le_delimited()?;
        add_page(
            &context,
            &mut state.page_reader,
            Category::UserData,
            Offset(0),
            &frame,
        )?;

        let (state, result) = State::poll_read_user_data(state)?;
        let DataBackupRestoreInstruction {
            identity_data,
            state_update,
            read_instruction,
        } = assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(state_update.is_none());
        assert!(read_instruction.is_none());
        assert_matches!(identity_data, Some(identity) => assert_eq!(identity, IdentityData::test_default()));
        assert_matches!(
            state,
            State::AddUserData(AddUserDataState { settings, .. }) => {
                assert_eq!(settings.blocked_identities, []);
            }
        );

        Ok(())
    }

    #[rstest]
    #[case(FlavorType::Consumer, FlavorType::Work)]
    #[case(FlavorType::Work, FlavorType::OnPrem)]
    #[case(FlavorType::OnPrem, FlavorType::Consumer)]
    fn read_user_data_flavor_mismatch(
        #[case] restoring_flavor: FlavorType,
        #[case] backup_flavor: FlavorType,
    ) -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().flavor(restoring_flavor).build()?);

        let mut state = read_user_data_state(&context);
        let user_data = UserData {
            flavor: backup_flavor,
            ..UserData::test_default()
        };
        add_page(
            &context,
            &mut state.page_reader,
            Category::UserData,
            Offset(0),
            &user_data.encode_u32_le_delimited()?,
        )?;

        assert_matches!(
            State::poll_read_user_data(state).unwrap_err(),
            DataBackupRestoreError::FlavorMismatch { expected, actual } => {
                assert_eq!(expected, restoring_flavor);
                assert_eq!(actual, backup_flavor);
            }
        );

        Ok(())
    }

    // Unit tests for [`State::poll_add_user_data`].

    /// [`AddUserDataState`] as [`State::poll_read_user_data`] would have left it.
    fn add_user_data_state(context: &Context, providers: Option<DataBackupProviders>) -> AddUserDataState {
        AddUserDataState {
            layout_tracker: LayoutTracker {
                layout: context.layout.clone(),
            },
            user_profile: UserProfile::default(),
            settings: Box::new(Settings::default()),
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader_checkpoint: PageReaderCheckpoint {
                key: context.key.page_key(),
            },
        }
    }

    #[test]
    fn add_user_data_missing_providers() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let state = add_user_data_state(&context, None);

        assert_matches!(
            State::poll_add_user_data(state).unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::ProvidersNotInitialized
            )
        );

        Ok(())
    }

    #[test]
    fn add_user_data_user_profile_lock_poisoned() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let providers = in_memory_providers(USER_ID);
        poison(&providers.user_profile);
        let state = add_user_data_state(&context, Some(providers));

        assert_matches!(
            State::poll_add_user_data(state).unwrap_err(),
            DataBackupRestoreError::InternalError(DataBackupRestoreInternalErrorCause::LockPoisoned)
        );

        Ok(())
    }

    #[test]
    fn add_user_data_success() -> anyhow::Result<()> {
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.user_data(CategoryPosition {
                        offset: Offset(0),
                        length: PageLength::new::<128>(),
                    });
                    let _ = layout.contacts(CategoryPosition {
                        offset: Offset(0),
                        length: PageLength::new::<128>(),
                    });
                })
                .build()?,
        );
        let providers = DataBackupProviders {
            ..in_memory_providers(USER_ID)
        };
        let state = add_user_data_state(&context, Some(providers));
        let expected_user_profile = state.user_profile.clone();
        let expected_settings = *state.settings.clone();

        let (state, result) = State::poll_add_user_data(state)?;

        assert_matches!(
                state,
                State::Contacts(ContactsState { providers, page_reader, .. }) => {
            assert_eq!(
                providers.user_profile.lock_unwrap().get().unwrap(),
                expected_user_profile
            );
            assert_eq!(providers.settings.lock_unwrap().get().unwrap(), expected_settings);
            let span = context.layout.span(Category::Contacts)?;
            assert_eq!(
                page_reader.next_batch()?.unwrap(),
                PageBatch {
                    offset: span.start,
                    length: span.page_length.length_with_overhead
                }
            );
        }
            );
        assert_matches!(
            result,
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::Contacts),
                read_instruction: None,
            })
        );

        Ok(())
    }

    // Unit tests for [`State::poll_contacts`].

    /// [`ContactsState`] as [`State::poll_add_user_data`] would have left it.
    fn contacts_state(context: &Context, providers: DataBackupProviders) -> ContactsState {
        let (layout_tracker, page_reader) =
            category_reader(context, Category::Contacts, VariableLengthFrameDecoder::new());
        ContactsState {
            layout_tracker,
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader,
        }
    }

    #[test]
    fn contacts_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.contacts(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.distribution_lists(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );

        let state = contacts_state(&context, in_memory_providers(USER_ID));
        let (state, result) = State::poll_contacts(state)?;

        assert_matches!(state, State::Contacts(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn contacts_propagates_decode_failure() -> anyhow::Result<()> {
        // Contacts span fully consumed (zero pages) and a malformed frame in the buffer.
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = contacts_state(&context, in_memory_providers(USER_ID));

        state.page_reader.buffer().add_data(&get_invalid_frame());
        assert_matches!(
            State::poll_contacts(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed { name, .. } => {
                assert_eq!(name, ContactWithProfilePictures::NAME);
            }
        );

        Ok(())
    }

    #[test]
    fn contacts_filters_contact_matching_user_identity() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = contacts_state(&context, in_memory_providers(USER_ID));
        let contact = ContactWithProfilePictures {
            contact: Contact {
                identity: USER_ID,
                ..Contact::test_default()
            },
            ..ContactWithProfilePictures::test_default()
        };
        state
            .page_reader
            .buffer()
            .add_data(&contact.encode_u32_le_delimited()?);

        let (state, _result) = State::poll_contacts(state)?;
        assert_matches!(state, State::DistributionLists(DistributionListsState{providers,..}) => {
            assert_eq!(providers.contacts.lock_unwrap().get_identities()?, HashSet::new());
        });
        Ok(())
    }

    #[test]
    fn contacts_provider_error_propagates() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let providers = DataBackupProviders {
            contacts: Arc::new(Mutex::new(FailingContactsProvider::new(
                ProviderError::ContractViolation("boom".to_owned()),
            ))),
            ..in_memory_providers(USER_ID)
        };
        let state = contacts_state(&context, providers);
        assert_matches!(
            State::poll_contacts(state).unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::Other(error)
            ) => assert_eq!(error, "boom")
        );
        Ok(())
    }

    #[test]
    fn contacts_success() -> anyhow::Result<()> {
        // Span with one page.
        let page_length = PageLength::new::<128>();
        let one_page = u64::from(page_length.length_with_overhead);
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.contacts(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.distribution_lists(CategoryPosition {
                        offset: Offset(one_page),
                        length: page_length,
                    });
                })
                .build()?,
        );
        let mut state = contacts_state(&context, in_memory_providers(USER_ID));
        let contact = ContactWithProfilePictures {
            contact: Contact {
                identity: CONTACT_A,
                ..Contact::test_default()
            },
            ..ContactWithProfilePictures::test_default()
        };
        let frame = contact.encode_u32_le_delimited()?;
        add_page(
            &context,
            &mut state.page_reader,
            Category::Contacts,
            Offset(0),
            &frame,
        )?;

        let (state, _result) = State::poll_contacts(state)?;
        assert_matches!(state, State::DistributionLists(DistributionListsState{providers,..}) => {
            assert_eq!(providers.contacts.lock_unwrap().get_identities()?, HashSet::from([CONTACT_A]));
        });
        Ok(())
    }

    // Unit tests for [`State::poll_distribution_lists`].

    /// [`DistributionListsState`] as [`State::poll_contacts`] would have left it.
    fn distribution_lists_state(context: &Context, providers: DataBackupProviders) -> DistributionListsState {
        let (layout_tracker, page_reader) = category_reader(
            context,
            Category::DistributionLists,
            VariableLengthFrameDecoder::new(),
        );
        DistributionListsState {
            layout_tracker,
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader,
        }
    }

    #[test]
    fn distribution_lists_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.distribution_lists(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.groups(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );

        let state = distribution_lists_state(&context, in_memory_providers(USER_ID));
        let (state, result) = State::poll_distribution_lists(state)?;
        assert_matches!(state, State::DistributionLists(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn distribution_lists_propagates_decode_failure() -> anyhow::Result<()> {
        // UserData span fully consumed (zero pages) and a malformed frame in the buffer.
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = distribution_lists_state(&context, in_memory_providers(USER_ID));
        state.page_reader.buffer().add_data(&get_invalid_frame());
        assert_matches!(
            State::poll_distribution_lists(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed { name, .. } => {
                assert_eq!(name, DistributionList::NAME);
            }
        );

        Ok(())
    }

    #[rstest]
    #[case::unknown(UNKNOWN_ID)]
    #[case::user(USER_ID)]
    fn distribution_lists_filters_members(#[case] member: ThreemaId) -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = distribution_lists_state(&context, in_memory_providers(USER_ID));
        let distribution_list = DistributionList {
            members: HashSet::from([member]),
            ..DistributionList::test_default()
        };
        state
            .page_reader
            .buffer()
            .add_data(&distribution_list.encode_u32_le_delimited()?);

        let (state, _result) = State::poll_distribution_lists(state)?;
        assert_matches!(state, State::Groups(GroupsState{providers,..}) => {
            assert_eq!(providers.distribution_lists.lock_unwrap().get_ids()?, HashSet::new());
        });

        Ok(())
    }

    #[test]
    fn poll_distribution_lists_passes_through_valid_list() -> anyhow::Result<()> {
        // Span with one page.
        let page_length = PageLength::new::<128>();
        let one_page = u64::from(page_length.length_with_overhead);
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.distribution_lists(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.groups(CategoryPosition {
                        offset: Offset(one_page),
                        length: page_length,
                    });
                })
                .build()?,
        );
        let mut state = distribution_lists_state(&context, in_memory_providers(USER_ID));
        assert!(state.accountant.check_and_add_contact(&Contact {
            identity: CONTACT_A,
            ..Contact::test_default()
        }));
        state.providers.contacts.lock_unwrap().add(vec![Contact {
            identity: CONTACT_A,
            ..Contact::test_default()
        }])?;
        let distribution_list = DistributionList {
            members: HashSet::from([CONTACT_A]),
            ..DistributionList::test_default()
        };
        let frame = distribution_list.encode_u32_le_delimited()?;
        add_page(
            &context,
            &mut state.page_reader,
            Category::DistributionLists,
            Offset(0),
            &frame,
        )?;

        let (state, _result) = State::poll_distribution_lists(state)?;

        assert_matches!(state, State::Groups(GroupsState{providers,..}) => {
            assert_eq!(providers.contacts.lock_unwrap().get_identities()?, HashSet::from([CONTACT_A]));
        });
        Ok(())
    }

    // Unit tests for [`State::poll_groups`].

    /// [`GroupsState`] as [`State::poll_distribution_lists`] would have left it.
    fn groups_state(context: &Context, providers: DataBackupProviders) -> GroupsState {
        let (layout_tracker, page_reader) =
            category_reader(context, Category::Groups, VariableLengthFrameDecoder::new());
        GroupsState {
            layout_tracker,
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader,
        }
    }

    #[test]
    fn groups_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.groups(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.csp_nonces(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );

        let state = groups_state(&context, in_memory_providers(USER_ID));
        let (state, result) = State::poll_groups(state)?;
        assert_matches!(state, State::Groups(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn groups_propagates_decode_failure() -> anyhow::Result<()> {
        // Groups span fully consumed (zero pages) and a malformed frame in the buffer.
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = groups_state(&context, in_memory_providers(USER_ID));
        state.page_reader.buffer().add_data(&get_invalid_frame());

        assert_matches!(
            State::poll_groups(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed { name, .. } => {
                assert_eq!(name, GroupWithProfilePicture::NAME);
            }
        );

        Ok(())
    }

    #[test]
    fn groups_filters_group_with_unknown_creator() -> anyhow::Result<()> {
        // Note: The creator is checked before the members are sanitized, so the whole group is dropped.
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = groups_state(&context, in_memory_providers(USER_ID));
        let group = GroupWithProfilePicture {
            group: Group {
                identity: GroupIdentity {
                    group_id: 1,
                    creator_identity: UNKNOWN_ID,
                },
                ..Group::test_default()
            },
            profile_picture: None,
        };
        state
            .page_reader
            .buffer()
            .add_data(&group.encode_u32_le_delimited()?);

        let (state, _result) = State::poll_groups(state)?;
        assert_matches!(state, State::CspNonces(CspNoncesState{providers,..}) => {
            assert_eq!(providers.groups.lock_unwrap().get_identities()?, HashSet::new());
        });

        Ok(())
    }

    #[test]
    fn groups_passes_through_valid_group_and_strips_unknown_member() -> anyhow::Result<()> {
        // Span with one page.
        let page_length = PageLength::new::<128>();
        let one_page = u64::from(page_length.length_with_overhead);
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.groups(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.csp_nonces(CategoryPosition {
                        offset: Offset(one_page),
                        length: page_length,
                    });
                })
                .build()?,
        );
        let mut state = groups_state(&context, in_memory_providers(USER_ID));

        // Add a known contact, both in the accountant and in the provider that the group add
        // validates its members against.
        let contact = Contact {
            identity: CONTACT_A,
            ..Contact::test_default()
        };
        assert!(state.accountant.check_and_add_contact(&contact));
        state.providers.contacts.lock_unwrap().add(vec![contact])?;

        // Group created by the user, referencing the known contact and an unknown identity.
        let identity = GroupIdentity {
            group_id: 1,
            creator_identity: USER_ID,
        };
        let group = GroupWithProfilePicture {
            group: Group {
                identity,
                members: HashSet::from([CONTACT_A, UNKNOWN_ID]),
                ..Group::test_default()
            },
            profile_picture: None,
        };
        let frame = group.encode_u32_le_delimited()?;
        add_page(
            &context,
            &mut state.page_reader,
            Category::Groups,
            Offset(0),
            &frame,
        )?;

        let (state, _result) = State::poll_groups(state)?;
        assert_matches!(state, State::CspNonces(CspNoncesState{providers,..}) => {
            let groups = providers.groups.lock_unwrap();
            assert_eq!(groups.get_identities()?, HashSet::from([identity]));
            assert_matches!(
                groups.get_with_profile_picture(identity)?,
                Some(group) => assert_eq!(group.group.members, HashSet::from([CONTACT_A]))
            );
        });

        Ok(())
    }

    // Unit tests for [`State::poll_csp_nonces`] and [`State::poll_d2d_nonces`].
    //
    // Note: Unlike the other categories, the buffer holds raw fixed-length frames rather than `u32`-delimited
    // protobuf, and the accountant does not filter anything. Every frame of [`HashedNonce::LENGTH`] bytes
    // decodes trivially, so there is neither a decode-failure nor a filter case here.

    /// [`CspNoncesState`] as [`State::poll_groups`] would have left it.
    fn csp_nonces_state(context: &Context, providers: DataBackupProviders) -> CspNoncesState {
        let (layout_tracker, page_reader) =
            category_reader(context, Category::CspNonces, FixedLengthFrameDecoder::new());
        CspNoncesState {
            layout_tracker,
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader,
        }
    }

    /// [`D2dNoncesState`] as [`State::poll_csp_nonces`] would have left it.
    fn d2d_nonces_state(context: &Context, providers: DataBackupProviders) -> D2dNoncesState {
        let (layout_tracker, page_reader) =
            category_reader(context, Category::D2dNonces, FixedLengthFrameDecoder::new());
        D2dNoncesState {
            layout_tracker,
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader,
        }
    }

    #[test]
    fn csp_nonces_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.csp_nonces(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.d2d_nonces(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );

        let state = csp_nonces_state(&context, in_memory_providers(USER_ID));
        let (state, result) = State::poll_csp_nonces(state)?;
        assert_matches!(state, State::CspNonces(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn csp_nonces_success_passes_all_nonces_through() -> anyhow::Result<()> {
        // Span with one page.
        let page_length = PageLength::new::<128>();
        let one_page = u64::from(page_length.length_with_overhead);
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.csp_nonces(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.polls(CategoryPosition {
                        offset: Offset(one_page),
                        length: page_length,
                    });
                })
                .build()?,
        );
        let received = Arc::new(Mutex::new(Vec::new()));
        let providers = DataBackupProviders {
            csp_nonces: Arc::new(Mutex::new(RecordingNonceProvider {
                received: Arc::clone(&received),
            })),
            ..in_memory_providers(USER_ID)
        };
        let mut state = csp_nonces_state(&context, providers);

        // Raw fixed-length frames, the middle one distinct and the last one a duplicate of the first, so
        // that both the order and the absence of deduplication are observable.
        let first = HashedNonce([0xaa; HashedNonce::LENGTH]);
        let second = HashedNonce([0xbb; HashedNonce::LENGTH]);
        let mut frames = Vec::new();
        frames.extend_from_slice(&first.0);
        frames.extend_from_slice(&second.0);
        frames.extend_from_slice(&first.0);
        add_page(
            &context,
            &mut state.page_reader,
            Category::CspNonces,
            Offset(0),
            &frames,
        )?;

        let (state, result) = State::poll_csp_nonces(state)?;
        assert_matches!(state, State::D2dNonces(_));
        assert_matches!(
            result,
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::D2dNonces),
                read_instruction: None,
            })
        );
        assert_eq!(*received.lock_unwrap(), vec![first.clone(), second, first]);

        Ok(())
    }

    #[test]
    fn csp_nonces_trailing_partial_frame_is_discarded() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let received = Arc::new(Mutex::new(Vec::new()));
        let providers = DataBackupProviders {
            csp_nonces: Arc::new(Mutex::new(RecordingNonceProvider {
                received: Arc::clone(&received),
            })),
            ..in_memory_providers(USER_ID)
        };
        let mut state = csp_nonces_state(&context, providers);

        // One complete frame followed by a truncated one.
        //
        // Note: [`FixedLengthFrameDecoder`] only yields whole frames, so the truncated tail stays in the
        // buffer. Since the span is fully read, the reader is considered consumed and the leftover bytes
        // are dropped together with the decoder when advancing to the next category. In other words, a
        // truncated trailing nonce is silently discarded rather than rejected.
        let complete = HashedNonce([0xaa; HashedNonce::LENGTH]);
        let mut frames = Vec::new();
        frames.extend_from_slice(&complete.0);
        frames.extend_from_slice(&complete.0[..HashedNonce::LENGTH - 1]);
        state.page_reader.buffer().add_data(&frames);

        let (state, result) = State::poll_csp_nonces(state)?;
        assert_matches!(state, State::D2dNonces(_));
        assert_matches!(
            result,
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::D2dNonces),
                read_instruction: None,
            })
        );
        assert_eq!(*received.lock_unwrap(), vec![complete]);

        Ok(())
    }

    #[test]
    fn d2d_nonces_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.d2d_nonces(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.polls(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );

        let state = d2d_nonces_state(&context, in_memory_providers(USER_ID));
        let (state, result) = State::poll_d2d_nonces(state)?;
        assert_matches!(state, State::D2dNonces(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn d2d_nonces_success_passes_all_nonces_through() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let received = Arc::new(Mutex::new(Vec::new()));
        let providers = DataBackupProviders {
            d2d_nonces: Arc::new(Mutex::new(RecordingNonceProvider {
                received: Arc::clone(&received),
            })),
            ..in_memory_providers(USER_ID)
        };
        let mut state = d2d_nonces_state(&context, providers);

        // Raw fixed-length frames, the middle one distinct and the last one a duplicate of the first, so
        // that both the order and the absence of deduplication are observable.
        let first = HashedNonce([0xcc; HashedNonce::LENGTH]);
        let second = HashedNonce([0xdd; HashedNonce::LENGTH]);
        let mut frames = Vec::new();
        frames.extend_from_slice(&first.0);
        frames.extend_from_slice(&second.0);
        frames.extend_from_slice(&first.0);
        state.page_reader.buffer().add_data(&frames);

        let (state, result) = State::poll_d2d_nonces(state)?;
        assert_matches!(state, State::Polls(_));
        assert_matches!(
            result,
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::Polls),
                read_instruction: None,
            })
        );
        assert_eq!(*received.lock_unwrap(), vec![first.clone(), second, first]);

        Ok(())
    }

    #[test]
    fn d2d_nonces_trailing_partial_frame_is_discarded() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let received = Arc::new(Mutex::new(Vec::new()));
        let providers = DataBackupProviders {
            d2d_nonces: Arc::new(Mutex::new(RecordingNonceProvider {
                received: Arc::clone(&received),
            })),
            ..in_memory_providers(USER_ID)
        };
        let mut state = d2d_nonces_state(&context, providers);

        // One complete frame followed by a truncated one.
        //
        // Note: [`FixedLengthFrameDecoder`] only yields whole frames, so the truncated tail stays in the
        // buffer. Since the span is fully read, the reader is considered consumed and the leftover bytes
        // are dropped together with the decoder when advancing to the next category. In other words, a
        // truncated trailing nonce is silently discarded rather than rejected.
        let complete = HashedNonce([0xcc; HashedNonce::LENGTH]);
        let mut frames = Vec::new();
        frames.extend_from_slice(&complete.0);
        frames.extend_from_slice(&complete.0[..HashedNonce::LENGTH - 1]);
        state.page_reader.buffer().add_data(&frames);

        let (state, result) = State::poll_d2d_nonces(state)?;
        assert_matches!(state, State::Polls(_));
        assert_matches!(
            result,
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: Some(DataBackupRestoreStateUpdate::Polls),
                read_instruction: None,
            })
        );
        assert_eq!(*received.lock_unwrap(), vec![complete]);

        Ok(())
    }

    // Unit tests for [`State::poll_polls`].

    /// [`PollsState`] as [`State::poll_d2d_nonces`] would have left it.
    fn polls_state(context: &Context, providers: DataBackupProviders) -> PollsState {
        let (layout_tracker, page_reader) =
            category_reader(context, Category::Polls, VariableLengthFrameDecoder::new());
        PollsState {
            layout_tracker,
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader,
        }
    }

    #[test]
    fn polls_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.polls(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.messages(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );

        let state = polls_state(&context, in_memory_providers(USER_ID));
        let (state, result) = State::poll_polls(state)?;
        assert_matches!(state, State::Polls(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn polls_propagates_decode_failure() -> anyhow::Result<()> {
        // Polls span fully consumed (zero pages) and a malformed frame in the buffer.
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = polls_state(&context, in_memory_providers(USER_ID));
        state.page_reader.buffer().add_data(&get_invalid_frame());

        assert_matches!(
            State::poll_polls(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed { name, .. } => {
                assert_eq!(name, Poll::NAME);
            }
        );

        Ok(())
    }

    #[test]
    fn polls_filters_poll_in_unknown_conversation() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = polls_state(&context, in_memory_providers(USER_ID));
        let poll = TestPollBuilder::default()
            .conversation_id(ConversationId::Contact(UNKNOWN_ID))
            .creator_identity(USER_ID)
            .build();
        state
            .page_reader
            .buffer()
            .add_data(&poll.encode_u32_le_delimited()?);

        let (state, _result) = State::poll_polls(state)?;
        assert_matches!(state, State::Messages(MessagesState{providers,..}) => {
            assert!(providers.polls.lock_unwrap().get_iterator()?.next()?.is_none());
        });

        Ok(())
    }

    #[test]
    fn polls_passes_through_valid_poll() -> anyhow::Result<()> {
        // Span with one page.
        let page_length = PageLength::new::<128>();
        let one_page = u64::from(page_length.length_with_overhead);
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.polls(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.messages(CategoryPosition {
                        offset: Offset(one_page),
                        length: page_length,
                    });
                })
                .build()?,
        );
        let mut state = polls_state(&context, in_memory_providers(USER_ID));

        // Pre-seed a known contact, both in the accountant and in the provider that the poll add validates
        // its conversation and creator against.
        let contact = Contact {
            identity: CONTACT_A,
            ..Contact::test_default()
        };
        assert!(state.accountant.check_and_add_contact(&contact));
        state.providers.contacts.lock_unwrap().add(vec![contact])?;

        let poll = TestPollBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .build();
        let frame = poll.clone().encode_u32_le_delimited()?;
        add_page(
            &context,
            &mut state.page_reader,
            Category::Polls,
            Offset(0),
            &frame,
        )?;

        let (state, _result) = State::poll_polls(state)?;
        assert_matches!(state, State::Messages(MessagesState{providers,..}) => {
            assert_eq!(
                providers.polls.lock_unwrap().get_iterator()?.next()?,
                Some(vec![poll])
            );
        });

        Ok(())
    }

    // Unit tests for [`State::poll_messages`].

    /// [`MessagesState`] as [`State::poll_polls`] would have left it.
    ///
    /// Note: Messages are the last category, so unlike the other category states this one carries no
    /// [`LayoutTracker`].
    fn messages_state(context: &Context, providers: DataBackupProviders) -> MessagesState {
        let (_layout_tracker, page_reader) =
            category_reader(context, Category::Messages, VariableLengthFrameDecoder::new());
        MessagesState {
            accountant: BackupAccountant::new(USER_ID),
            providers,
            page_reader,
        }
    }

    /// Pre-seed `contact` as a known direct contact, both in the accountant and in the provider that
    /// [`ConversationProvider::add_messages`] validates the conversation against.
    fn add_known_contact(state: &mut MessagesState, identity: ThreemaId) -> anyhow::Result<()> {
        let contact = Contact {
            identity,
            ..Contact::test_default()
        };
        assert!(state.accountant.check_and_add_contact(&contact));
        state.providers.contacts.lock_unwrap().add(vec![contact])?;
        Ok(())
    }

    #[test]
    fn messages_requests_more_pages_when_batch_pending() -> anyhow::Result<()> {
        // Span with 2 remaining pages and empty buffer.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.messages(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.snapshot_seal(Offset(two_pages));
                })
                .build()?,
        );

        let state = messages_state(&context, in_memory_providers(USER_ID));
        let (state, result) = State::poll_messages(state)?;
        assert_matches!(state, State::Messages(_));
        let instruction =
            assert_matches!(result, DataBackupRestoreLoop::Instruction(instruction) => instruction);
        assert!(instruction.identity_data.is_none());
        assert!(instruction.state_update.is_none());
        assert_matches!(
            instruction.read_instruction,
            Some(DataBackupRestoreReadInstruction::Local(
                DataBackupRestoreLocalReadInstruction { offset, length }
            )) => {
                assert_eq!(offset, StreamOffset(HeaderAndLayout::LENGTH as u64));
                assert_eq!(length, u32::try_from(two_pages)?);
            }
        );

        Ok(())
    }

    #[test]
    fn messages_propagates_decode_failure() -> anyhow::Result<()> {
        // Messages span fully consumed (zero pages) and a malformed frame in the buffer.
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut state = messages_state(&context, in_memory_providers(USER_ID));
        state.page_reader.buffer().add_data(&get_invalid_frame());

        assert_matches!(
            State::poll_messages(state).unwrap_err(),
            DataBackupRestoreError::DecodingFailed { name, .. } => {
                assert_eq!(name, MessageState::NAME);
            }
        );

        Ok(())
    }

    #[test]
    fn messages_filters_message_in_unknown_conversation() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let providers = in_memory_providers(USER_ID);
        let conversations = Arc::clone(&providers.conversations);
        let mut state = messages_state(&context, providers);
        let message = TestMessageBuilder::default()
            .conversation_id(ConversationId::Contact(UNKNOWN_ID))
            .creator_identity(USER_ID)
            .build();
        state
            .page_reader
            .buffer()
            .add_data(&message.encode_u32_le_delimited()?);

        let (state, _result) = State::poll_messages(state)?;
        assert_matches!(state, State::Done);
        assert!(
            conversations
                .lock_unwrap()
                .get_iterator(ConversationType::Contact)?
                .next()?
                .is_none()
        );

        Ok(())
    }

    #[test]
    fn messages_passes_through_valid_message() -> anyhow::Result<()> {
        // Span with one page.
        let page_length = PageLength::new::<128>();
        let one_page = u64::from(page_length.length_with_overhead);
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.messages(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.snapshot_seal(Offset(one_page));
                })
                .build()?,
        );
        let providers = in_memory_providers(USER_ID);
        let conversations = Arc::clone(&providers.conversations);
        let mut state = messages_state(&context, providers);
        add_known_contact(&mut state, CONTACT_A)?;

        let message = TestMessageBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .build();
        let frame = message.clone().encode_u32_le_delimited()?;
        add_page(
            &context,
            &mut state.page_reader,
            Category::Messages,
            Offset(0),
            &frame,
        )?;

        let (_state, _result) = State::poll_messages(state)?;
        assert_eq!(
            conversations
                .lock_unwrap()
                .get_iterator(ConversationType::Contact)?
                .next()?,
            Some(vec![message])
        );

        Ok(())
    }

    #[test]
    fn messages_success_reaches_done() -> anyhow::Result<()> {
        // Note: Messages are the only category whose happy path ends the task instead of transitioning to
        // another state with an instruction, so the terminal result gets its own check.

        // Span with one page.
        let page_length = PageLength::new::<128>();
        let one_page = u64::from(page_length.length_with_overhead);
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.messages(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.snapshot_seal(Offset(one_page));
                })
                .build()?,
        );
        let mut state = messages_state(&context, in_memory_providers(USER_ID));
        add_known_contact(&mut state, CONTACT_A)?;

        let message = TestMessageBuilder::default()
            .conversation_id(ConversationId::Contact(CONTACT_A))
            .creator_identity(CONTACT_A)
            .build();
        let frame = message.encode_u32_le_delimited()?;
        add_page(
            &context,
            &mut state.page_reader,
            Category::Messages,
            Offset(0),
            &frame,
        )?;

        assert_matches!(
            State::poll_messages(state)?,
            (State::Done, DataBackupRestoreLoop::Done(()))
        );

        Ok(())
    }

    // Unit tests for [`DataBackupRestoreTask::new`].

    #[test]
    fn new_starts_in_header_and_layout_state() -> anyhow::Result<()> {
        let password = "pw".to_owned();
        let mut task = DataBackupRestoreTask::new(password.clone(), FlavorType::Consumer);

        let result = task.poll()?;
        assert_matches!(
            result,
            DataBackupRestoreLoop::Instruction(DataBackupRestoreInstruction {
                identity_data: None,
                state_update: None,
                read_instruction: Some(DataBackupRestoreReadInstruction::Local(
                    DataBackupRestoreLocalReadInstruction { offset, length }
                )),
            }) => {
                assert_eq!(offset, StreamOffset(0));
                assert_eq!(length, u32::try_from(HeaderAndLayout::LENGTH).unwrap());
            }
        );
        assert_matches!(task.state, State::HeaderAndLayout(state) => assert_eq!(state.password, password));

        Ok(())
    }

    // Unit tests for [`DataBackupRestoreTask::poll`].

    #[test]
    fn poll_replays_error_state() {
        let mut task = DataBackupRestoreTask {
            state: State::Error(DataBackupRestoreError::IncompleteDataBackup),
        };

        assert_matches!(
            task.poll().unwrap_err(),
            DataBackupRestoreError::IncompleteDataBackup
        );
        assert_matches!(
            task.state,
            State::Error(DataBackupRestoreError::IncompleteDataBackup)
        );
    }

    #[test]
    fn poll_after_done_is_contract_violation() {
        let mut task = DataBackupRestoreTask { state: State::Done };

        assert_matches!(
            task.poll().unwrap_err(),
            DataBackupRestoreError::ContractViolation(DataBackupRestoreContractViolationCause::TaskDone)
        );
        assert_matches!(task.state, State::Error(_));
    }

    /// Assert that both loops are instructions carrying an equivalent payload.
    fn assert_instruction_matches(actual: DataBackupRestoreLoop, expected: DataBackupRestoreLoop) {
        let (DataBackupRestoreLoop::Instruction(actual), DataBackupRestoreLoop::Instruction(expected)) =
            (actual, expected)
        else {
            panic!("Expected instructions");
        };
        assert!(actual.identity_data.is_none());
        assert!(expected.identity_data.is_none());
        assert_eq!(actual.state_update, expected.state_update);
        let (
            Some(DataBackupRestoreReadInstruction::Local(actual)),
            Some(DataBackupRestoreReadInstruction::Local(expected)),
        ) = (actual.read_instruction, expected.read_instruction)
        else {
            panic!("Expected local read instructions");
        };
        assert_eq!(actual, expected);
    }

    #[test]
    fn poll_dispatches_to_header_and_layout() -> anyhow::Result<()> {
        // Two equivalent states, one inside the task and one to invoke the state handler directly on.
        let fresh_state = || HeaderAndLayoutState {
            password: "pw".to_owned(),
            flavor: FlavorType::Consumer,
            decoder: FixedLengthFrameDecoder::new(),
        };
        let mut task = DataBackupRestoreTask {
            state: State::HeaderAndLayout(fresh_state()),
        };

        let (_, direct_loop) = State::poll_header_and_layout(fresh_state())?;
        let task_loop = task.poll()?;

        assert_instruction_matches(task_loop, direct_loop);

        Ok(())
    }

    #[test]
    fn poll_dispatches_to_contacts() -> anyhow::Result<()> {
        // Contacts span with 2 remaining pages, so the handler issues a read instruction.
        let page_length = PageLength::new::<128>();
        let two_pages = u64::from(page_length.length_with_overhead) * 2;
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout.contacts(CategoryPosition {
                        offset: Offset(0),
                        length: page_length,
                    });
                    let _ = layout.distribution_lists(CategoryPosition {
                        offset: Offset(two_pages),
                        length: page_length,
                    });
                })
                .build()?,
        );
        // Two equivalent states, one inside the task and one to invoke the state handler directly on.
        let mut task = DataBackupRestoreTask {
            state: State::Contacts(contacts_state(&context, in_memory_providers(USER_ID))),
        };

        let (_, direct_loop) = State::poll_contacts(contacts_state(&context, in_memory_providers(USER_ID)))?;
        let task_loop = task.poll()?;

        assert_instruction_matches(task_loop, direct_loop);

        Ok(())
    }

    // Unit tests for adding providers via [`DataBackupRestoreTask::response`].

    /// [`DataBackupRestoreResponse`] carrying providers and nothing else.
    fn providers_response() -> DataBackupRestoreResponse {
        DataBackupRestoreResponse {
            providers: Some(in_memory_providers(USER_ID)),
            read_response: None,
        }
    }

    #[rstest]
    #[case::header_and_layout(State::HeaderAndLayout(HeaderAndLayoutState {
        password: "pw".to_owned(),
        flavor: FlavorType::Consumer,
        decoder: FixedLengthFrameDecoder::new(),
    }))]
    #[case::done(State::Done)]
    fn add_providers_wrong_state(#[case] state: State) {
        let mut task = DataBackupRestoreTask { state };

        assert_matches!(
            task.response(providers_response()).unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::InvalidStateForProviders(name)
            ) => {
                // Note: The error names the state providers *must* be added in, not the state the task is
                // actually in, so it is the same for every rejected state.
                assert_eq!(name, State::ADD_USER_DATA);
            }
        );
    }

    #[test]
    fn add_providers_already_added() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut task = DataBackupRestoreTask {
            state: State::AddUserData(add_user_data_state(&context, Some(in_memory_providers(USER_ID)))),
        };

        assert_matches!(
            task.response(providers_response()).unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::ProvidersAlreadyAdded
            )
        );

        Ok(())
    }

    #[test]
    fn add_providers_success() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut task = DataBackupRestoreTask {
            state: State::AddUserData(add_user_data_state(&context, None)),
        };

        task.response(providers_response())?;

        assert_matches!(task.state, State::AddUserData(AddUserDataState { providers, .. }) => {
            assert!(providers.is_some());
        });

        Ok(())
    }

    // Unit tests for handling a read response via [`DataBackupRestoreTask::response`].

    /// [`DataBackupRestoreResponse`] carrying a read response and nothing else.
    fn read_response(offset: StreamOffset, chunk: Vec<u8>) -> DataBackupRestoreResponse {
        DataBackupRestoreResponse {
            providers: None,
            read_response: Some(DataBackupRestoreReadResponse { offset, chunk }),
        }
    }

    #[test]
    fn response_offset_below_header_length_is_contract_violation() -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let mut task = DataBackupRestoreTask {
            state: State::Contacts(contacts_state(&context, in_memory_providers(USER_ID))),
        };

        assert_matches!(
            task.response(read_response(StreamOffset(0), Vec::new())).unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::InvalidStreamOffset(offset)
            ) => {
                assert_eq!(offset, StreamOffset(0));
            }
        );

        Ok(())
    }

    /// A state that cannot accept a chunk, for [`response_invalid_state_for_chunk`].
    #[derive(Clone, Copy)]
    enum ChunkRejectingState {
        AddUserData,
        Done,
        Error,
    }

    #[rstest]
    #[case::add_user_data(ChunkRejectingState::AddUserData, State::ADD_USER_DATA)]
    #[case::done(ChunkRejectingState::Done, State::DONE)]
    #[case::error(ChunkRejectingState::Error, State::ERROR)]
    fn response_invalid_state_for_chunk(
        #[case] rejecting: ChunkRejectingState,
        #[case] expected_name: &'static str,
    ) -> anyhow::Result<()> {
        let context = Context::from(ContextInitBuilder::default().build()?);
        let state = match rejecting {
            ChunkRejectingState::AddUserData => State::AddUserData(add_user_data_state(&context, None)),
            ChunkRejectingState::Done => State::Done,
            ChunkRejectingState::Error => State::Error(DataBackupRestoreError::IncompleteDataBackup),
        };
        let mut task = DataBackupRestoreTask { state };

        assert_matches!(
            task.response(read_response(
                StreamOffset(HeaderAndLayout::LENGTH as u64),
                Vec::new()
            ))
            .unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::InvalidStateForChunk(name)
            ) => {
                assert_eq!(name, expected_name);
            }
        );

        Ok(())
    }

    #[rstest]
    #[case::read_user_data(Category::UserData)]
    #[case::contacts(Category::Contacts)]
    #[case::distribution_lists(Category::DistributionLists)]
    #[case::groups(Category::Groups)]
    #[case::csp_nonces(Category::CspNonces)]
    #[case::d2d_nonces(Category::D2dNonces)]
    #[case::polls(Category::Polls)]
    #[case::messages(Category::Messages)]
    fn response_rejects_unaligned_page_offset(#[case] category: Category) -> anyhow::Result<()> {
        // Give every category a distinct span start, so that a `match` arm in `response` wired to the wrong
        // state's page reader reports another category's offset.
        let page_length = PageLength::new::<128>();
        let page = u64::from(page_length.length_with_overhead);
        let position = |offset: u64| CategoryPosition {
            offset: Offset(offset),
            length: page_length,
        };
        let context = Context::from(
            ContextInitBuilder::default()
                .layout(|layout| {
                    let _ = layout
                        .user_data(position(0))
                        .contacts(position(page))
                        .distribution_lists(position(2 * page))
                        .groups(position(3 * page))
                        .csp_nonces(position(4 * page))
                        .d2d_nonces(position(5 * page))
                        .polls(position(6 * page))
                        .messages(position(7 * page))
                        .snapshot_seal(Offset(8 * page));
                })
                .build()?,
        );

        let providers = in_memory_providers(USER_ID);
        let state = match category {
            Category::UserData => State::ReadUserData(read_user_data_state(&context)),
            Category::Contacts => State::Contacts(contacts_state(&context, providers)),
            Category::DistributionLists => {
                State::DistributionLists(distribution_lists_state(&context, providers))
            },
            Category::Groups => State::Groups(groups_state(&context, providers)),
            Category::CspNonces => State::CspNonces(csp_nonces_state(&context, providers)),
            Category::D2dNonces => State::D2dNonces(d2d_nonces_state(&context, providers)),
            Category::Polls => State::Polls(polls_state(&context, providers)),
            Category::Messages => State::Messages(messages_state(&context, providers)),
            Category::Blobs => unreachable!("Only page-reader-backed categories are covered above"),
        };
        let mut task = DataBackupRestoreTask { state };

        // Relative offset 1 is not the start of any category's span, since every span starts on a page
        // boundary.
        assert_matches!(
            task.response(read_response(
                StreamOffset(HeaderAndLayout::LENGTH as u64 + 1),
                Vec::new()
            ))
            .unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::UnexpectedPageOffset {
                    expected_offset,
                    actual_offset,
                }
            ) => {
                assert_eq!(expected_offset, context.layout.span(category)?.start.0);
                assert_eq!(actual_offset, 1);
            }
        );

        Ok(())
    }
}

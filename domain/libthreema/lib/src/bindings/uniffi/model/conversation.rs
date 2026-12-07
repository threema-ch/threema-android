//! Binding version of [`conversation`].

use std::sync::Arc;

use libthreema_macros::uniffi_define_iterator;

use crate::{
    bindings::uniffi::{
        common::{ConversationId, ThreemaId},
        model::message::{MessageState, MessageStateMetadata, MessageStateUpdate},
    },
    common::{self, ConversationType, MessageId},
    model::{conversation, message},
    provider::{self, ProviderError},
};

uniffi_define_iterator!(message::MessageState, MessageState, MessageIterator);

/// Binding version of [`conversation::ConversationProvider`].
#[expect(missing_docs, clippy::missing_errors_doc, reason = "Binding version")]
#[uniffi::export(with_foreign)]
pub trait ConversationProvider: Send + Sync {
    fn add_messages(&self, messages: Vec<MessageState>) -> Result<(), ProviderError>;

    fn set_typing_indicator(&self, sender_identity: ThreemaId, is_typing: bool) -> Result<(), ProviderError>;

    fn update_messages(&self, updates: Vec<MessageStateUpdate>) -> Result<(), ProviderError>;

    fn get_iterator(
        &self,
        conversation_type: ConversationType,
    ) -> Result<Arc<dyn MessageIterator>, ProviderError>;

    fn get_messages_metadata(
        &self,
        conversation_id: ConversationId,
        message_ids: Vec<MessageId>,
    ) -> Result<Vec<MessageStateMetadata>, ProviderError>;

    fn is_message_marked_used(
        &self,
        sender_identity: ThreemaId,
        message_id: MessageId,
    ) -> Result<bool, ProviderError>;
}
impl<T: ConversationProvider + ?Sized> conversation::ConversationProvider for Arc<T> {
    fn add_messages(&mut self, messages: Vec<message::MessageState>) -> Result<(), ProviderError> {
        ConversationProvider::add_messages(
            self.as_ref(),
            messages.into_iter().map(MessageState::from).collect(),
        )
    }

    fn set_typing_indicator(
        &mut self,
        sender_identity: common::ThreemaId,
        is_typing: bool,
    ) -> Result<(), ProviderError> {
        ConversationProvider::set_typing_indicator(self.as_ref(), sender_identity.into(), is_typing)
    }

    fn update_messages(&mut self, updates: Vec<message::MessageStateUpdate>) -> Result<(), ProviderError> {
        ConversationProvider::update_messages(
            self.as_ref(),
            updates.into_iter().map(MessageStateUpdate::from).collect(),
        )
    }

    fn get_iterator(
        &self,
        conversation_type: ConversationType,
    ) -> Result<Box<dyn provider::BatchIterator<message::MessageState> + Send + Sync>, ProviderError> {
        Ok(Box::new(ConversationProvider::get_iterator(
            self.as_ref(),
            conversation_type,
        )?))
    }

    fn get_messages_metadata(
        &self,
        conversation_id: common::ConversationId,
        message_ids: &[MessageId],
    ) -> Result<Vec<message::MessageStateMetadata>, ProviderError> {
        Ok(ConversationProvider::get_messages_metadata(
            self.as_ref(),
            conversation_id.into(),
            message_ids.to_vec(),
        )?
        .into_iter()
        .map(message::MessageStateMetadata::try_from)
        .collect::<Result<_, _>>()?)
    }

    fn is_message_marked_used(
        &self,
        sender_identity: common::ThreemaId,
        message_id: MessageId,
    ) -> Result<bool, ProviderError> {
        ConversationProvider::is_message_marked_used(self.as_ref(), sender_identity.into(), message_id)
    }
}

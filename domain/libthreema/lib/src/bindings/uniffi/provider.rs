//! Binding version of [`provider`].
use std::sync::Arc;

use libthreema_macros::uniffi_define_iterator;

use crate::{
    bindings::uniffi::common::HashedNonce,
    common,
    provider::{self, ProviderError},
};

uniffi_define_iterator!(common::HashedNonce, HashedNonce, NonceIterator);

/// Binding version of [`provider::NonceProvider`].
#[expect(missing_docs, clippy::missing_errors_doc, reason = "Binding version")]
#[uniffi::export(with_foreign)]
pub trait NonceProvider: Send + Sync {
    fn add_many(&self, hashed_nonces: Vec<HashedNonce>) -> Result<(), ProviderError>;
    fn get_iterator(&self) -> Result<Arc<dyn NonceIterator>, ProviderError>;
    fn has(&self, hashed_nonce: HashedNonce) -> Result<bool, ProviderError>;
}
impl<T: NonceProvider + ?Sized> provider::NonceProvider for Arc<T> {
    fn add_many(&mut self, hashed_nonces: Vec<common::HashedNonce>) -> Result<(), ProviderError> {
        NonceProvider::add_many(
            self.as_ref(),
            hashed_nonces.into_iter().map(HashedNonce::from).collect(),
        )
    }

    fn get_iterator(
        &self,
    ) -> Result<Box<dyn provider::BatchIterator<common::HashedNonce> + Send + Sync>, ProviderError> {
        Ok(Box::new(NonceProvider::get_iterator(self.as_ref())?))
    }

    fn has(&self, hashed_nonce: &common::HashedNonce) -> Result<bool, ProviderError> {
        NonceProvider::has(self.as_ref(), hashed_nonce.clone().into())
    }
}

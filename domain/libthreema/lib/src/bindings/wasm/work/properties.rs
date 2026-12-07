//! Bindings for the _Work Properties_.
#![expect(
    clippy::unnecessary_self_imports,
    reason = "keep original semantic and not importing non-module items"
)]

use js_sys::Error;
use serde::{Deserialize, Serialize};
use serde_bytes::ByteBuf;
use tsify::{Ts, Tsify};
use wasm_bindgen::prelude::wasm_bindgen;

use crate::{
    bindings::wasm::{
        https::{HttpsRequest, HttpsResult},
        utils::error::to_js_sys_error,
    },
    common::{
        ClientInfo, ThreemaId,
        config::{WorkContext, WorkServerBaseUrl},
        keys::ClientKey,
    },
    work::properties::{self},
};

/// Binding version of [`properties::WorkPropertiesUpdateContext`].
#[derive(Tsify, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkPropertiesUpdateContext {
    /// Client info.
    pub client_info: ClientInfo,

    /// Work directory server base URL. Must end with a trailing slash.
    pub work_server_base_url: String,

    /// Work (or OnPrem) application configuration.
    pub work_context: WorkContext,

    /// The user's identity.
    pub user_identity: String,

    /// Client key (32 bytes).
    pub client_key: ByteBuf,
}
impl TryFrom<WorkPropertiesUpdateContext> for properties::WorkPropertiesUpdateContext {
    type Error = Error;

    fn try_from(context: WorkPropertiesUpdateContext) -> Result<Self, Self::Error> {
        let work_server_url = WorkServerBaseUrl::try_from(context.work_server_base_url)
            .map_err(|_| Error::new("'work_server_base_url' invalid"))?;

        let client_key: [u8; ClientKey::LENGTH] = context
            .client_key
            .to_vec()
            .try_into()
            .map_err(|_| Error::new("'client_key' must be 32 bytes"))?;

        let user_identity = ThreemaId::try_from(context.user_identity.as_str())
            .map_err(|_| Error::new("'user_identity' invalid"))?;

        Ok(Self {
            client_info: context.client_info,
            work_server_url,
            work_context: context.work_context,
            user_identity,
            client_key: client_key.into(),
        })
    }
}

/// Binding version of [`properties::WorkPropertiesUpdateLoop`].
#[derive(Tsify, Serialize)]
#[serde(
    tag = "type",
    content = "value",
    rename_all = "kebab-case",
    rename_all_fields = "camelCase"
)]
pub enum WorkPropertiesUpdateLoop {
    #[expect(missing_docs, reason = "Binding version")]
    Instruction(HttpsRequest),

    #[expect(missing_docs, reason = "Binding version")]
    Done,
}
impl From<properties::WorkPropertiesUpdateLoop> for WorkPropertiesUpdateLoop {
    fn from(update_loop: properties::WorkPropertiesUpdateLoop) -> Self {
        match update_loop {
            properties::WorkPropertiesUpdateLoop::Instruction(
                properties::WorkPropertiesUpdateInstruction { request },
            ) => Self::Instruction(request.into()),
            properties::WorkPropertiesUpdateLoop::Done(()) => Self::Done,
        }
    }
}

/// Binding version of a [`WorkPropertiesUpdateTask::poll`] result.
#[derive(Tsify, Serialize)]
#[serde(
    tag = "type",
    content = "value",
    rename_all = "kebab-case",
    rename_all_fields = "camelCase"
)]
pub enum WorkPropertiesUpdatePollResult {
    #[expect(missing_docs, reason = "Binding version")]
    UpdateLoop(WorkPropertiesUpdateLoop),

    #[expect(missing_docs, reason = "Binding version")]
    Error(properties::WorkPropertiesUpdateError),
}
impl From<Result<properties::WorkPropertiesUpdateLoop, properties::WorkPropertiesUpdateError>>
    for WorkPropertiesUpdatePollResult
{
    fn from(
        result: Result<properties::WorkPropertiesUpdateLoop, properties::WorkPropertiesUpdateError>,
    ) -> Self {
        match result {
            Ok(update_loop) => Self::UpdateLoop(update_loop.into()),
            Err(error) => Self::Error(error),
        }
    }
}

/// Binding version of [`properties::WorkPropertiesUpdateTask`].
#[wasm_bindgen]
pub struct WorkPropertiesUpdateTask(properties::WorkPropertiesUpdateTask);

#[wasm_bindgen]
impl WorkPropertiesUpdateTask {
    /// Binding version of [`properties::WorkPropertiesUpdateTask::new`].
    ///
    /// # Errors
    ///
    /// Returns an error if `context` contains invalid parameters or if the deserialization fails.
    pub fn new(
        context: &Ts<WorkPropertiesUpdateContext>,
        work_properties: &Ts<properties::WorkProperties>,
    ) -> Result<Self, Error> {
        let context = context.to_rust().map_err(to_js_sys_error)?;
        let work_properties = work_properties.to_rust().map_err(to_js_sys_error)?;
        Ok(Self(properties::WorkPropertiesUpdateTask::new(
            context.try_into()?,
            work_properties,
        )))
    }

    /// Binding version of [`properties::WorkPropertiesUpdateTask::poll`].
    ///
    /// # Errors
    ///
    /// Returns an error if the serialization fails.
    pub fn poll(&mut self) -> Result<Ts<WorkPropertiesUpdatePollResult>, Error> {
        WorkPropertiesUpdatePollResult::from(self.0.poll())
            .into_ts()
            .map_err(to_js_sys_error)
    }

    /// Binding version of [`properties::WorkPropertiesUpdateTask::response`].
    ///
    /// # Errors
    ///
    /// Returns an error if the (de)serialization fails.
    pub fn response(
        &mut self,
        response: &Ts<HttpsResult>,
    ) -> Result<Option<Ts<properties::WorkPropertiesUpdateError>>, Error> {
        let response = response.to_rust().map_err(to_js_sys_error)?;
        self.0
            .response(response.into())
            .err()
            .map(|error| error.into_ts().map_err(to_js_sys_error))
            .transpose()
    }
}

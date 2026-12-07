//! Converter and helpers for errors.
use js_sys::Error;

/// Map a [`tsify::Error`] to a [`js_sys::Error`].
#[expect(clippy::needless_pass_by_value, reason = "More ergonomic to use")]
pub(crate) fn to_js_sys_error(error: tsify::Error) -> Error {
    Error::new(&error.to_string())
}

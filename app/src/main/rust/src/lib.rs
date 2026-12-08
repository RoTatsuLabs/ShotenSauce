//! Hot loops of the on-device translation pipeline, in native code.
//!
//! Kotlin keeps an identical fallback for every function here, so the app still works when the
//! library is missing; `core` holds the algorithms and `bridge` only moves arrays across JNI.

mod bridge;
pub mod core;

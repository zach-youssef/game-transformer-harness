//! The Android play app's native half (docs/android.md): `libgth_android.so`, loaded by the
//! Kotlin app in `android/`. It is gth-play's headless session (the same recorder, rewinds
//! and recording format as the desktop, docs/human-play.md) on a game thread, with the
//! phone's window, audio device and controllers around it, behind a small JNI contract.
//!
//! | Module | Holds | Tested |
//! |---|---|---|
//! | [`jni`] | The exports matching `Native.kt`; glue only | compiled on the host; on the phone |
//! | [`runtime`] | The game thread: frames, pacing, recording splits, pause and resume | host, with the test core |
//! | [`config`] | `Native.open`'s JSON and the fixed recording constants | host |
//! | [`events`] | What the game thread tells the app, as JSON lines | host |
//! | [`input`], [`bindings`], [`keys`] | Controllers: Android key codes and axes to a RetroPad mask and hotkeys | host |
//! | [`display`] | Crop, rotation and whole-number scaling into a `Target`; the `ANativeWindow` target | host (a fake target); the window on the phone |
//! | [`audio`] | Resampling and rate control into a queue; the cpal device | host (the queue); the device on the phone |
//! | [`resume`] | The resume state that "Continue" loads | host, with the test core |
//! | [`library`] | The game list and what each game still needs | host |
//!
//! Only `jni`'s `android` module, `display::window` and `audio`'s `device` module depend on
//! Android (`ndk`, `ndk-context`, `cpal`), behind `target_os = "android"`. Everything else
//! builds and is tested on every desktop target, so CI checks it without a phone.

pub mod audio;
pub mod bindings;
pub mod config;
pub mod display;
pub mod events;
pub mod input;
pub mod jni;
pub mod keys;
pub mod library;
pub mod resume;
pub mod runtime;

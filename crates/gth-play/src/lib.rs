//! gth-play's headless half (docs/human-play.md): masks from controllers, bindings files,
//! the play session and its recordings, the display transform, latency probes and the
//! headless smoke, and the verify and rerecord behind `gth-verify`. The `gth-play` binary
//! adds the window, audio device and controllers; only it and this crate's `desktop`
//! feature (the keyboard and gilrs bindings) depend on windowing, audio or input libraries,
//! so without the feature the library builds for any target (docs/human-play.md, "Feature
//! gate"). gth-core stays headless.

pub mod args;
pub mod audio;
pub mod bindings;
pub mod display;
pub mod game;
pub mod input;
pub mod latency;
pub mod session;
pub mod smoke;

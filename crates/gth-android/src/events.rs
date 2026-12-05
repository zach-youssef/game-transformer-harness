//! What the game thread tells the app (docs/android.md, "Events"): a queue Kotlin drains
//! with `Native.events`, one JSON object per line. `NativeEvent.kt` parses exactly these.
//!
//! Adding a variant: add it here, to `NativeEvent.kt` and to the table in docs/android.md
//! together. Kotlin ignores a `type` it doesn't know, so an older app keeps working.

use std::collections::VecDeque;
use std::path::PathBuf;
use std::sync::{Mutex, PoisonError};

use gth_record::RewindCause;
use serde::Serialize;

/// One event. `type` is the variant's name in snake case.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Event {
    /// The shown picture's size changed (first frame, or the core changed resolution):
    /// `width` x `height` are the shown pixels (cropped and rotated) and `aspect` the
    /// width-to-height ratio to show them at. The app lays the `SurfaceView` out from this.
    Video {
        width: u32,
        height: u32,
        aspect: f32,
    },
    Paused {
        paused: bool,
    },
    RecordingStarted {
        dir: PathBuf,
    },
    /// A recording is complete on disk: the upload queue takes it (`upload/`). Rewind clips
    /// are announced by `Rewound`, not here.
    RecordingFinished {
        dir: PathBuf,
    },
    /// The recording went back from frame `from` to `to` and play paused; `clip` holds the
    /// frames in between and is complete on disk (upload it too).
    Rewound {
        from: u64,
        to: u64,
        /// `lives` or `manual`, as in `meta.toml`.
        cause: &'static str,
        clip: PathBuf,
    },
    /// The resume state wasn't used (another core version, a missing file) and was deleted:
    /// the game starts from its power-on.
    ResumeDiscarded {
        reason: String,
    },
    /// Counters since open, sent on every pause and on close.
    Stats {
        frames: u64,
        late_frames: u64,
        audio_underruns: u64,
    },
    /// Play goes on; the app shows the message.
    Warning {
        message: String,
    },
    /// The game thread stopped: nothing more will run. The app shows the message and
    /// calls `Native.close`.
    Fatal {
        message: String,
    },
}

impl From<gth_play::session::Event> for Event {
    /// The session's events as the app sees them. The practice slot (`StateSaved`,
    /// `StateLoaded`) has no button on Android; if it ever fires it is only a note.
    fn from(event: gth_play::session::Event) -> Event {
        use gth_play::session::Event as Session;
        match event {
            Session::Paused(paused) => Event::Paused { paused },
            Session::RecordingStarted(dir) => Event::RecordingStarted { dir },
            Session::RecordingFinished(dir) => Event::RecordingFinished { dir },
            Session::Rewound {
                from,
                to,
                cause,
                clip,
            } => Event::Rewound {
                from,
                to,
                cause: match cause {
                    RewindCause::Lives => "lives",
                    RewindCause::Manual => "manual",
                },
                clip,
            },
            Session::Warning(message) => Event::Warning { message },
            Session::StateSaved(path) => Event::Warning {
                message: format!("state saved to {}", path.display()),
            },
            Session::StateLoaded => Event::Warning {
                message: "state loaded".to_owned(),
            },
        }
    }
}

/// The queue between the game thread (and the JNI calls) and `Native.events`.
#[derive(Debug, Default)]
pub struct Events {
    queue: Mutex<VecDeque<Event>>,
}

impl Events {
    pub fn push(&self, event: Event) {
        self.queue
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .push_back(event);
    }

    /// Every queued event, oldest first.
    pub fn drain(&self) -> Vec<Event> {
        self.queue
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .drain(..)
            .collect()
    }

    /// [`drain`](Self::drain) as `Native.events` returns it: one JSON object per line, each
    /// ending in `\n`; the empty string when nothing happened.
    pub fn drain_json_lines(&self) -> String {
        let mut lines = String::new();
        for event in self.drain() {
            lines.push_str(&serde_json::to_string(&event).expect("events serialize"));
            lines.push('\n');
        }
        lines
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn events_drain_once_as_json_lines_in_order() {
        let events = Events::default();
        assert_eq!(events.drain_json_lines(), "");
        events.push(Event::Paused { paused: true });
        events.push(
            gth_play::session::Event::Rewound {
                from: 400,
                to: 220,
                cause: RewindCause::Lives,
                clip: PathBuf::from("/r/a-rewind-000.gthrec"),
            }
            .into(),
        );
        // The exact text is the contract `NativeEvent.kt` parses.
        assert_eq!(
            events.drain_json_lines(),
            "{\"type\":\"paused\",\"paused\":true}\n\
             {\"type\":\"rewound\",\"from\":400,\"to\":220,\"cause\":\"lives\",\
             \"clip\":\"/r/a-rewind-000.gthrec\"}\n"
        );
        assert_eq!(events.drain_json_lines(), "");
    }
}

//! Controller bindings on Android (docs/android.md, "Bindings"): one
//! `gamepad-<name>.toml` per controller model, the desktop's file (docs/human-play.md,
//! "Bindings") with Android key names and two hotkeys, and [`Pad`], one connected
//! controller's state turned into a RetroPad mask.
//!
//! Everything here is pure (no JNI, no threads) and unit-tested on the host.

use std::collections::BTreeMap;
use std::path::Path;

use gth_config::RetroButton;
use gth_play::bindings::{Stick, check_hotkeys, gamepad_file, load_or_create, mask};
use gth_play::input::{DOWN, LEFT, RIGHT, StickMap, UP, clean_opposites};
use serde::Deserialize;

use crate::keys::AndroidKey;

/// How far a hat axis must be pushed to count as its direction. Hats report -1, 0 or 1; the
/// threshold only guards against a controller that reports a d-pad as a noisy axis.
const HAT_THRESHOLD: f32 = 0.5;

/// One controller model's file.
#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AndroidBindings {
    /// See [`StickMap::new`]. Required, as on the desktop: no value suits every stick.
    pub deadzone: f32,
    pub diagonal_degrees: f32,
    /// Sticks that drive the d-pad, besides the d-pad keys and the hat axes (always on).
    pub sticks: Vec<Stick>,
    pub buttons: BTreeMap<RetroButton, Vec<AndroidKey>>,
    pub hotkeys: Hotkeys,
}

/// Controller buttons that control the app rather than the game. They never reach the core
/// or a recording.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Hotkeys {
    /// Pause, and open the pause menu.
    pub pause: AndroidKey,
    /// Rewind the running recording (docs/human-play.md, "Rewind").
    pub rewind: AndroidKey,
}

/// A hotkey press.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Hotkey {
    Pause,
    Rewind,
}

/// What a key event was, for the caller to act on.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum KeyAction {
    /// A RetroPad button changed: read [`Pad::mask`] again.
    Button,
    /// A hotkey went down (its release and auto-repeat are `Consumed`).
    Hotkey(Hotkey),
    /// Bound, with nothing to do: a hotkey's release.
    Consumed,
    /// Not in the bindings: Android handles the event (volume keys, Back).
    Unbound,
}

/// The template written when a controller model has no file. L3 and R3 are the hotkeys:
/// no game here uses them (docs/android.md, "Bindings").
pub const TEMPLATE: &str = r#"# gth Android bindings for one controller model (docs/android.md, "Bindings").
# Buttons are Android KeyEvent names without KEYCODE_: BUTTON_A (bottom), BUTTON_B (right),
# BUTTON_X (left), BUTTON_Y (top), BUTTON_C, BUTTON_Z, BUTTON_L1, BUTTON_R1, BUTTON_L2,
# BUTTON_R2, BUTTON_THUMBL, BUTTON_THUMBR, BUTTON_START, BUTTON_SELECT, BUTTON_MODE,
# DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT. A d-pad reported as hat axes always works.

deadzone = 0.5             # stick distance from centre (0-1) below which it is neutral
diagonal_degrees = 45.0    # width of each diagonal's sector; 45 makes all 8 equal
sticks = ["left"]          # sticks that drive the d-pad: "left", "right" or none ([])

[buttons]                  # RetroPad button = [controller buttons]
up = ["DPAD_UP"]
down = ["DPAD_DOWN"]
left = ["DPAD_LEFT"]
right = ["DPAD_RIGHT"]
b = ["BUTTON_A"]           # PC Engine II
a = ["BUTTON_B"]           # PC Engine I
y = ["BUTTON_X"]
x = ["BUTTON_Y"]
l = ["BUTTON_L1"]
r = ["BUTTON_R1"]
select = ["BUTTON_SELECT"]
start = ["BUTTON_START"]

[hotkeys]                  # one button each, not bound above
pause = "BUTTON_THUMBL"
rewind = "BUTTON_THUMBR"
"#;

/// Parses a bindings file; `what` names it in errors.
pub fn parse(text: &str, what: &str) -> Result<AndroidBindings, String> {
    let bindings: AndroidBindings =
        toml::from_str(text).map_err(|error| format!("invalid {what}: {error}"))?;
    StickMap::new(bindings.deadzone, bindings.diagonal_degrees)
        .map_err(|error| format!("invalid {what}: {error}"))?;
    let hotkeys = [
        (bindings.hotkeys.pause, "pause"),
        (bindings.hotkeys.rewind, "rewind"),
    ];
    check_hotkeys(&hotkeys, &bindings.buttons, what)?;
    Ok(bindings)
}

/// Loads `<dir>/gamepad-<name>.toml` for the controller Android names `name`
/// (`InputDevice.getName()`), writing the template there first if it doesn't exist.
pub fn load(dir: &Path, name: &str) -> Result<AndroidBindings, String> {
    load_or_create(&dir.join(gamepad_file(name)), TEMPLATE, parse)
}

/// One connected controller: its bindings and what it holds now.
#[derive(Debug, Clone)]
pub struct Pad {
    bindings: AndroidBindings,
    stick_map: StickMap,
    pressed: Vec<AndroidKey>,
    /// Sticks as [`StickMap::dpad`] takes them: x right, y **up**.
    left: (f32, f32),
    right: (f32, f32),
    /// D-pad bits from the hat axes.
    hat: u16,
}

impl Pad {
    pub fn new(bindings: AndroidBindings) -> Pad {
        Pad {
            stick_map: StickMap::new(bindings.deadzone, bindings.diagonal_degrees)
                .expect("checked when parsed"),
            bindings,
            pressed: Vec::new(),
            left: (0.0, 0.0),
            right: (0.0, 0.0),
            hat: 0,
        }
    }

    /// A `KeyEvent` for this controller: `code` is `getKeyCode()`, `down` is
    /// `ACTION_DOWN`. Auto-repeats (a second down) change nothing.
    pub fn key(&mut self, code: i32, down: bool) -> KeyAction {
        let Some(key) = AndroidKey::from_code(code) else {
            return KeyAction::Unbound;
        };
        let hotkey = if key == self.bindings.hotkeys.pause {
            Some(Hotkey::Pause)
        } else if key == self.bindings.hotkeys.rewind {
            Some(Hotkey::Rewind)
        } else {
            None
        };
        let bound = self
            .bindings
            .buttons
            .values()
            .any(|keys| keys.contains(&key));
        if hotkey.is_none() && !bound {
            return KeyAction::Unbound;
        }
        let held = self.pressed.contains(&key);
        if down && !held {
            self.pressed.push(key);
        } else if !down {
            self.pressed.retain(|&k| k != key);
        }
        match hotkey {
            Some(hotkey) if down && !held => KeyAction::Hotkey(hotkey),
            Some(_) => KeyAction::Consumed,
            None => KeyAction::Button,
        }
    }

    /// A `MotionEvent`'s axes, as Android gives them: `AXIS_X`/`AXIS_Y` (left stick),
    /// `AXIS_Z`/`AXIS_RZ` (right stick), `AXIS_HAT_X`/`AXIS_HAT_Y`, each in [-1, 1] with
    /// **y positive down** (the opposite of gilrs; flipped here, not in Kotlin).
    pub fn axes(&mut self, x: f32, y: f32, z: f32, rz: f32, hat_x: f32, hat_y: f32) {
        self.left = (x, -y);
        self.right = (z, -rz);
        self.hat = 0;
        if hat_x <= -HAT_THRESHOLD {
            self.hat |= LEFT;
        } else if hat_x >= HAT_THRESHOLD {
            self.hat |= RIGHT;
        }
        if hat_y <= -HAT_THRESHOLD {
            self.hat |= UP;
        } else if hat_y >= HAT_THRESHOLD {
            self.hat |= DOWN;
        }
    }

    /// Lets go of everything held (keys, sticks, the hat) and keeps the bindings: the
    /// controller is still connected, only its key-ups won't arrive.
    pub fn release(&mut self) {
        self.pressed.clear();
        self.left = (0.0, 0.0);
        self.right = (0.0, 0.0);
        self.hat = 0;
    }

    /// The RetroPad mask this controller holds: its buttons, the hat, and the sticks the
    /// file names. Opposites aren't cancelled here: [`Pads::mask`] does it once, over
    /// every controller.
    pub fn mask(&self) -> u16 {
        let mut bits = mask(&self.bindings.buttons, |key| self.pressed.contains(&key)) | self.hat;
        for stick in &self.bindings.sticks {
            let (x, y) = match stick {
                Stick::Left => self.left,
                Stick::Right => self.right,
            };
            bits |= self.stick_map.dpad(x, y);
        }
        bits
    }
}

/// Every connected controller, by Android's device id (`InputDevice.getId()`).
#[derive(Debug, Clone, Default)]
pub struct Pads {
    pads: BTreeMap<i32, Pad>,
}

impl Pads {
    /// A controller connected (or the app first saw it). Replaces a pad with the same id,
    /// dropping what it held.
    pub fn add(&mut self, device: i32, bindings: AndroidBindings) {
        self.pads.insert(device, Pad::new(bindings));
    }

    /// A controller disconnected: whatever it held is released.
    pub fn remove(&mut self, device: i32) {
        self.pads.remove(&device);
    }

    /// The pad of `device`, `None` before [`add`](Self::add) (its events are then Android's).
    pub fn pad(&mut self, device: i32) -> Option<&mut Pad> {
        self.pads.get_mut(&device)
    }

    /// [`Pad::release`] for every controller. They all stay known.
    pub fn release_all(&mut self) {
        for pad in self.pads.values_mut() {
            pad.release();
        }
    }

    /// All controllers OR-ed into one mask, opposite directions cancelled
    /// (docs/human-play.md, "Bindings"): what the next frame holds.
    pub fn mask(&self) -> u16 {
        clean_opposites(self.pads.values().fold(0, |bits, pad| bits | pad.mask()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pad() -> Pad {
        Pad::new(parse(TEMPLATE, "template").unwrap())
    }

    #[test]
    fn the_template_parses_with_the_documented_defaults() {
        let bindings = parse(TEMPLATE, "template").unwrap();
        assert_eq!(bindings.sticks, [Stick::Left]);
        assert_eq!(bindings.buttons[&RetroButton::B], [AndroidKey::ButtonA]);
        assert_eq!(bindings.hotkeys.pause, AndroidKey::ButtonThumbL);
        assert_eq!(bindings.hotkeys.rewind, AndroidKey::ButtonThumbR);
    }

    #[test]
    fn clashes_and_bad_values_are_refused_with_the_file_named() {
        let clash = TEMPLATE.replace("pause = \"BUTTON_THUMBL\"", "pause = \"BUTTON_A\"");
        let error = parse(&clash, "gamepad-x.toml").unwrap_err();
        assert!(
            error.contains("gamepad-x.toml") && error.contains("pause"),
            "{error}"
        );
        let same = TEMPLATE.replace("rewind = \"BUTTON_THUMBR\"", "rewind = \"BUTTON_THUMBL\"");
        assert!(parse(&same, "f").unwrap_err().contains("share"));
        let deadzone = TEMPLATE.replace("deadzone = 0.5", "deadzone = 1.5");
        assert!(parse(&deadzone, "f").is_err());
        let unknown = TEMPLATE.replace("BUTTON_START", "BUTTON_TURBO");
        assert!(parse(&unknown, "f").is_err());
        // The settings are required, never defaulted.
        let missing = TEMPLATE.replace("sticks = [\"left\"]", "");
        assert!(parse(&missing, "f").unwrap_err().contains("sticks"));
    }

    #[test]
    fn keys_press_and_release_buttons() {
        let mut pad = pad();
        assert_eq!(pad.key(AndroidKey::ButtonA.code(), true), KeyAction::Button);
        assert_eq!(
            pad.key(AndroidKey::DpadLeft.code(), true),
            KeyAction::Button
        );
        assert_eq!(pad.mask(), RetroButton::B.bit() | LEFT);
        // An auto-repeat changes nothing.
        assert_eq!(pad.key(AndroidKey::ButtonA.code(), true), KeyAction::Button);
        assert_eq!(
            pad.key(AndroidKey::ButtonA.code(), false),
            KeyAction::Button
        );
        assert_eq!(pad.mask(), LEFT);
        // Unbound and unknown keys are left to Android.
        assert_eq!(
            pad.key(AndroidKey::ButtonMode.code(), true),
            KeyAction::Unbound
        );
        assert_eq!(pad.key(4, true), KeyAction::Unbound);
        assert_eq!(pad.mask(), LEFT);
    }

    #[test]
    fn hotkeys_fire_once_per_press_and_never_reach_the_mask() {
        let mut pad = pad();
        let l3 = AndroidKey::ButtonThumbL.code();
        assert_eq!(pad.key(l3, true), KeyAction::Hotkey(Hotkey::Pause));
        assert_eq!(pad.key(l3, true), KeyAction::Consumed);
        assert_eq!(pad.mask(), 0);
        assert_eq!(pad.key(l3, false), KeyAction::Consumed);
        assert_eq!(pad.key(l3, true), KeyAction::Hotkey(Hotkey::Pause));
        assert_eq!(
            pad.key(AndroidKey::ButtonThumbR.code(), true),
            KeyAction::Hotkey(Hotkey::Rewind)
        );
    }

    #[test]
    fn hat_and_stick_drive_the_dpad_with_android_y_down() {
        let mut pad = pad();
        pad.axes(0.0, 0.0, 0.0, 0.0, -1.0, 1.0);
        assert_eq!(pad.mask(), LEFT | DOWN);
        // Android's y is positive down: a stick pushed up reports y = -1.
        pad.axes(0.0, -1.0, 0.0, 0.0, 0.0, 0.0);
        assert_eq!(pad.mask(), UP);
        // Inside the deadzone, and the right stick (not in `sticks`), are neutral.
        pad.axes(0.3, 0.0, 1.0, 1.0, 0.0, 0.0);
        assert_eq!(pad.mask(), 0);
    }

    #[test]
    fn pads_or_together_cancel_opposites_and_release_on_removal() {
        let bindings = parse(TEMPLATE, "template").unwrap();
        let mut pads = Pads::default();
        assert!(pads.pad(7).is_none());
        pads.add(7, bindings.clone());
        pads.add(9, bindings);
        pads.pad(7).unwrap().key(AndroidKey::DpadLeft.code(), true);
        pads.pad(7).unwrap().key(AndroidKey::ButtonB.code(), true);
        pads.pad(9).unwrap().axes(0.0, 0.0, 0.0, 0.0, 1.0, 0.0);
        // Left on one pad and right on the other cancel.
        assert_eq!(pads.mask(), RetroButton::A.bit());
        pads.remove(9);
        assert_eq!(pads.mask(), RetroButton::A.bit() | LEFT);
        pads.remove(7);
        assert_eq!(pads.mask(), 0);
    }

    #[test]
    fn a_missing_file_is_written_from_the_template() {
        let dir = std::env::temp_dir().join(format!("gth-android-bindings-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let bindings = load(&dir, "8BitDo Flip Pad").unwrap();
        assert_eq!(bindings, parse(TEMPLATE, "template").unwrap());
        assert!(dir.join("gamepad-8BitDo_Flip_Pad.toml").is_file());
        std::fs::remove_dir_all(&dir).unwrap();
    }
}

//! Android's controller key codes, by their `KeyEvent.KEYCODE_*` names without the prefix
//! (docs/android.md, "Bindings"). The numbers are Android's API and never change.

use serde::Deserialize;

macro_rules! android_keys {
    ($($variant:ident = $code:literal, $name:literal;)*) => {
        /// A controller button as Android reports it in a `KeyEvent`.
        #[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Deserialize)]
        pub enum AndroidKey {
            $(#[serde(rename = $name)] $variant,)*
        }

        impl AndroidKey {
            /// The key for `KeyEvent.getKeyCode()`, `None` for a code no bindings file can
            /// name (the app then lets Android handle the event).
            pub fn from_code(code: i32) -> Option<AndroidKey> {
                match code {
                    $($code => Some(AndroidKey::$variant),)*
                    _ => None,
                }
            }

            /// `KeyEvent.KEYCODE_<name>`'s value.
            pub fn code(self) -> i32 {
                match self {
                    $(AndroidKey::$variant => $code,)*
                }
            }

            /// The name in a bindings file.
            pub fn name(self) -> &'static str {
                match self {
                    $(AndroidKey::$variant => $name,)*
                }
            }
        }
    };
}

android_keys! {
    DpadUp = 19, "DPAD_UP";
    DpadDown = 20, "DPAD_DOWN";
    DpadLeft = 21, "DPAD_LEFT";
    DpadRight = 22, "DPAD_RIGHT";
    ButtonA = 96, "BUTTON_A";
    ButtonB = 97, "BUTTON_B";
    ButtonC = 98, "BUTTON_C";
    ButtonX = 99, "BUTTON_X";
    ButtonY = 100, "BUTTON_Y";
    ButtonZ = 101, "BUTTON_Z";
    ButtonL1 = 102, "BUTTON_L1";
    ButtonR1 = 103, "BUTTON_R1";
    ButtonL2 = 104, "BUTTON_L2";
    ButtonR2 = 105, "BUTTON_R2";
    ButtonThumbL = 106, "BUTTON_THUMBL";
    ButtonThumbR = 107, "BUTTON_THUMBR";
    ButtonStart = 108, "BUTTON_START";
    ButtonSelect = 109, "BUTTON_SELECT";
    ButtonMode = 110, "BUTTON_MODE";
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn codes_and_names_round_trip() {
        // Android's documented values for a few, so a typo in the table is caught.
        assert_eq!(AndroidKey::ButtonA.code(), 96);
        assert_eq!(AndroidKey::ButtonThumbR.code(), 107);
        assert_eq!(AndroidKey::DpadRight.code(), 22);
        for code in 0..300 {
            if let Some(key) = AndroidKey::from_code(code) {
                assert_eq!(key.code(), code);
                let parsed: AndroidKey =
                    serde_json::from_str(&format!("\"{}\"", key.name())).unwrap();
                assert_eq!(parsed, key);
            }
        }
        // KEYCODE_BACK (4) is the system's: never a controller button here.
        assert_eq!(AndroidKey::from_code(4), None);
    }
}

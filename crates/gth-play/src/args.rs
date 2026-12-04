//! Command-line options of the gth-play binaries: `--name value` options and `--name` flags
//! after one positional argument.

use std::path::PathBuf;

use crate::game::GamePaths;

/// Parsed `--name value` options and `--name` flags after the positional argument.
pub struct Options {
    positional: Option<String>,
    values: Vec<(String, String)>,
    flags: Vec<String>,
}

impl Options {
    /// `allowed` take a value; `flags` take none.
    pub fn parse(args: &[String], allowed: &[&str], flags: &[&str]) -> Result<Options, String> {
        let mut options = Options {
            positional: None,
            values: Vec::new(),
            flags: Vec::new(),
        };
        let mut args = args.iter();
        while let Some(arg) = args.next() {
            if let Some(name) = arg.strip_prefix("--") {
                let given = |options: &Options| {
                    options.values.iter().any(|(n, _)| n == name)
                        || options.flags.iter().any(|n| n == name)
                };
                if !allowed.contains(&name) && !flags.contains(&name) {
                    return Err(format!("unknown option --{name}"));
                }
                if given(&options) {
                    return Err(format!("--{name} given twice"));
                }
                if flags.contains(&name) {
                    options.flags.push(name.to_owned());
                    continue;
                }
                let value = args.next().ok_or(format!("--{name} needs a value"))?;
                options.values.push((name.to_owned(), value.clone()));
            } else if options.positional.is_none() {
                options.positional = Some(arg.clone());
            } else {
                return Err(format!("unexpected argument {arg}"));
            }
        }
        Ok(options)
    }

    pub fn flag(&self, name: &str) -> bool {
        self.flags.iter().any(|n| n == name)
    }

    pub fn get(&self, name: &str) -> Option<&str> {
        self.values
            .iter()
            .find(|(n, _)| n == name)
            .map(|(_, v)| v.as_str())
    }

    pub fn required(&self, name: &str) -> Result<&str, String> {
        self.get(name).ok_or(format!("--{name} is required"))
    }

    pub fn path(&self, name: &str) -> Result<PathBuf, String> {
        self.required(name).map(PathBuf::from)
    }

    pub fn positional(&self, what: &str) -> Result<&str, String> {
        self.positional
            .as_deref()
            .ok_or(format!("{what} is required"))
    }

    pub fn game_paths(&self) -> Result<GamePaths, String> {
        Ok(GamePaths {
            games_dir: self.get("games-dir").map(PathBuf::from).unwrap_or_default(),
            data_dir: self.path("data-dir")?,
            rom_dir: self.get("rom-dir").map(PathBuf::from),
            core: self.get("core").map(PathBuf::from),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flags_take_no_value() {
        let args = |text: &str| text.split(' ').map(String::from).collect::<Vec<_>>();
        let options = Options::parse(&args("game --flag --out dir"), &["out"], &["flag"]).unwrap();
        assert!(options.flag("flag"));
        assert_eq!(options.get("out"), Some("dir"));
        assert_eq!(options.positional("GAME_ID"), Ok("game"));
        let options = Options::parse(&args("game --out dir"), &["out"], &["flag"]).unwrap();
        assert!(!options.flag("flag"));
        for (bad, why) in [
            ("--flag --flag", "--flag given twice"),
            ("--flag x", "unexpected argument x"),
            ("--other", "unknown option --other"),
        ] {
            let error = Options::parse(&args(&format!("game {bad}")), &["out"], &["flag"])
                .err()
                .unwrap();
            assert_eq!(error, why);
        }
    }
}

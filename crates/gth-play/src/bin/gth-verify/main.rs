//! `gth-verify`: replays recordings and records their inputs again, headless, on any target
//! gth-play's library builds for (docs/human-play.md, "Verifying elsewhere: gth-verify").
//! Exit codes as `gth cores`: 0 done, 1 a replay differs from its recording, 2 anything
//! else (options, files, ROMs, cores).

use std::path::PathBuf;
use std::process::ExitCode;

use gth_play::args::Options;
use gth_play::game::{self, Failure};

const USAGE: &str = "\
usage:
  gth-verify --verify RECORDING --data-dir DIR [--rom-dir DIR] [--core PATH]
      Replay a recording and fail on any desync.
  gth-verify --rerecord RECORDING --out DIR --data-dir DIR [--rom-dir DIR] [--core PATH]
             --player NAME --license SPDX
      Record the recording's inputs again from its start state as this machine saves it,
      into DIR/<the recording's name>, and fail if its checks differ from the original's.
exit codes: 0 done, 1 a replay differs from its recording, 2 any other failure.";

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let result = match args.first().map(String::as_str) {
        None | Some("-h" | "--help") => {
            println!("{USAGE}");
            return ExitCode::SUCCESS;
        }
        Some("--verify") => verify(&args[1..]),
        Some("--rerecord") => rerecord(&args[1..]),
        Some(other) => Err(Failure::Setup(format!(
            "unknown command {other}: give --verify or --rerecord (--help)"
        ))),
    };
    match result {
        Ok(()) => ExitCode::SUCCESS,
        Err(failure) => {
            eprintln!("gth-verify: {failure}");
            ExitCode::from(match failure {
                Failure::Desync(_) => 1,
                Failure::Setup(_) => 2,
            })
        }
    }
}

fn verify(args: &[String]) -> Result<(), Failure> {
    let options = Options::parse(args, &["data-dir", "rom-dir", "core"], &[])?;
    let dir = PathBuf::from(options.positional("RECORDING")?);
    let frames = game::verify(&dir, &options.game_paths()?)?;
    println!("{}: {frames} frames replayed, no desync", dir.display());
    Ok(())
}

fn rerecord(args: &[String]) -> Result<(), Failure> {
    let options = Options::parse(
        args,
        &["out", "data-dir", "rom-dir", "core", "player", "license"],
        &[],
    )?;
    let dir = PathBuf::from(options.positional("RECORDING")?);
    let made = game::rerecord(
        &dir,
        &options.path("out")?,
        &options.game_paths()?,
        options.required("player")?,
        options.required("license")?,
    )?;
    println!(
        "{}: rerecorded as {}, checks match",
        dir.display(),
        made.display()
    );
    Ok(())
}

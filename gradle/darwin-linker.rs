//! Adapt rustc's Windows-quoted response file for ld64.lld's Unix parser.
//! Used only by the optional Windows cross-build in cross-natives.ps1.
use std::{env, fs, process};

fn main() -> std::io::Result<()> {
    let mut lld = process::Command::new("rust-lld.exe");
    for arg in env::args() {
        if let Some(path) = arg.strip_prefix('@') {
            let args = fs::read_to_string(path)?;
            fs::write(path, args.replace('\\', "/"))?;
        }
    }
    let status = lld.args(env::args_os().skip(1)).status()?;
    process::exit(status.code().unwrap_or(1));
}

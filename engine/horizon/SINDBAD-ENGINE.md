# Horizon engine, taken into our tree

Upstream: https://github.com/GoyDevv/Horizon-Android (MIT), commit 2b8f86b.
We previously embedded their v1.0.2 APK and waited for releases. From here the
engine source lives in this tree so we can change it ourselves.

What is here: the Rust workspace (`Cargo.toml`, `Cargo.lock`, `crates/`,
`third_party/`, `tests/`), the upstream LICENSE and THIRD_PARTY_NOTICES.md, and
the toolchain pin. The Android launcher shell (`launcher/`) and the docs are not
vendored: we keep our own launcher and only own the engine.

Rules for changes here, same as everywhere else in this repo:
- every change is judged on the target device (itel A70, 3 GB RAM, arm64):
  memory footprint, cold start, chunk build time, frame pacing;
- no claim of an improvement without CI evidence from the emulator run;
- keep the MIT notice and the upstream attribution intact.

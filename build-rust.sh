#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_NDK_HOME:?définir ANDROID_NDK_HOME (NDK r28+)}"
cd "$(dirname "$0")/rust"
cargo ndk -t arm64-v8a -P 26 -o ../android/app/src/main/jniLibs build --release
cargo run --bin uniffi-bindgen -- generate \
  --library target/aarch64-linux-android/release/libmusiccore.so \
  --language kotlin --no-format --out-dir ../android/app/src/main/java

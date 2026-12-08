#!/usr/bin/env bash
# Fetches the libjxl sources and installs the NDK the app is built with.
set -euo pipefail

# Only the parts of libjxl the JPEG XL decoder builds from (its tests and test data are huge).
git submodule update --init --depth 1 app/src/main/cpp/libjxl
git -C app/src/main/cpp/libjxl submodule update --init --depth 1 \
  third_party/highway third_party/brotli third_party/skcms

# The runner sometimes drops the NDK download halfway ("Premature EOF"), so fetch it with retries.
# If sdkmanager is missing or still fails, Gradle falls back to its own install.
ndk="$(sed -nE "s/^[[:space:]]*ndkVersion = '([^']+)'.*/\1/p" app/build.gradle | head -n1)"
if [ -n "$ndk" ]; then
  for attempt in 1 2 3 4; do
    yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "ndk;${ndk}" && break
    echo "NDK install attempt ${attempt} failed, retrying"
    sleep $((attempt * 10))
  done || true
fi

# The Rust library (app/src/main/rust) cross-compiles for the Android ABIs.
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android

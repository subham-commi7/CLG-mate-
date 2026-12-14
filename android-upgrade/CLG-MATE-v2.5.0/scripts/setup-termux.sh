#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail
pkg update -y
pkg install -y openjdk-21 python curl unzip coreutils aapt2
termux-setup-storage
printf '\nSetup complete. Confirm your SDK is at $HOME/android-sdk, then run:\n'
printf 'bash scripts/verify-source.sh\nbash scripts/build-termux.sh\n'

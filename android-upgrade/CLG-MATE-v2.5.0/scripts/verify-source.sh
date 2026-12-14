#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
python3 "$(dirname "$0")/../tests/verify-source.py"

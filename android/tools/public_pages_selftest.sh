#!/usr/bin/env bash
# The public pages and guides say what this version does.
set -euo pipefail
cd "$(dirname "$0")"
python3 public_pages_test.py

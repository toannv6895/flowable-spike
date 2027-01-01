#!/usr/bin/env bash
set -e
ROOT="$(git rev-parse --show-toplevel)"
cp "$ROOT/ci/hooks/pre-push" "$ROOT/.git/hooks/pre-push"
chmod +x "$ROOT/.git/hooks/pre-push"
echo "installed pre-push hook (credential-scan + supplychain + api-typed + env-inventory + gate tests)"

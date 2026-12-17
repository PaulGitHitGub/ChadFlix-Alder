#!/bin/bash
set -eu
cd "$(dirname "$0")"
exec node release.js rollback "$@"

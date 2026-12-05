#!/bin/sh
set -eu
umask 077

project_dir=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
state_dir="$project_dir/.rustfs"
credentials="$state_dir/credentials.env"
mkdir -p "$state_dir/data"

if [ ! -f "$credentials" ]; then
    access_key=$(openssl rand -hex 12)
    secret_key=$(openssl rand -hex 24)
    printf 'RUSTFS_ACCESS_KEY=%s\nRUSTFS_SECRET_KEY=%s\n' "$access_key" "$secret_key" > "$credentials"
fi

. "$credentials"
export RUSTFS_ACCESS_KEY RUSTFS_SECRET_KEY
export RUSTFS_ADDRESS="${RUSTFS_ADDRESS:-127.0.0.1:9000}"
export RUSTFS_CONSOLE_ADDRESS="${RUSTFS_CONSOLE_ADDRESS:-127.0.0.1:9001}"
export RUSTFS_CONSOLE_ENABLE=true
export RUSTFS_OBS_LOG_DIRECTORY="$state_dir/logs"
mkdir -p "$RUSTFS_OBS_LOG_DIRECTORY"

exec "${RUSTFS_BIN:-$state_dir/rustfs}" "$state_dir/data"

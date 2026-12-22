#!/bin/sh
set -eu

UPLOAD_PATH="${UPLOAD_DIR:-/app/uploads}"

# Ensure the upload directory exists
mkdir -p "$UPLOAD_PATH"

# If started as root (e.g., to initialize a freshly mounted root-owned volume),
# align top-level upload directory ownership and drop privileges to non-root dsgp.
if [ "$(id -u)" -eq 0 ]; then
    current_owner="$(stat -c '%U:%G' "$UPLOAD_PATH")"
    if [ "$current_owner" != "dsgp:dsgp" ]; then
        chown dsgp:dsgp "$UPLOAD_PATH"
    fi

    if [ "$#" -eq 0 ]; then
        set -- java -jar /app/app.jar
    fi

    exec su-exec dsgp "$@"
fi

if [ "$#" -eq 0 ]; then
    set -- java -jar /app/app.jar
fi

exec "$@"

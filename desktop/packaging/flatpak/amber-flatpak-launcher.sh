#!/bin/sh
set -eu
export LD_LIBRARY_PATH="/app/lib:/app/lib64${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
exec /app/lib/amber/bin/Amber "$@"

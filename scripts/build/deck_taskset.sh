#!/bin/bash
# Adapted from Deck Pocket (LGPL-3.0). Only the Steam client sees this PATH entry.
set -u
if [ "$#" -ge 2 ] && [[ "$1" =~ ^(0[xX])?[0-9a-fA-F]+$ ]] &&
   [ -n "${DD_STEAM_WEBHELPER:-}" ] && [ "$2" -ef "$DD_STEAM_WEBHELPER" ]; then
    mask=$1
    helper=$2
    shift 2
    # Android may restrict affinity. Never run a helper twice.
    /usr/bin/taskset -p "$mask" "$$" >/dev/null 2>&1 || true
    # Valve sets this for desktop drivers. The guest needs Kopper for Zink over X11.
    unset LIBGL_KOPPER_DISABLE
    exec -- "$helper" "$@" --no-zygote --in-process-gpu --use-gl=angle --use-angle=gl \
        --disable-features=AudioServiceOutOfProcess
fi
exec /usr/bin/taskset "$@"

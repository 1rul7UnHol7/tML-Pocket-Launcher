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
    for arg in "$@"; do
        [[ "$arg" == --type=* ]] && exec -- "$helper" "$@"
    done
    # Adreno can fault at vkCmdBeginRenderPass with imageless framebuffers.
    # With dynamic state enabled, translucent menu layers turn opaque black.
    hidden=VK_KHR_imageless_framebuffer,VK_EXT_extended_dynamic_state,VK_EXT_extended_dynamic_state2,VK_EXT_vertex_input_dynamic_state
    export VKBRIDGE_HIDE_EXTS="${VKBRIDGE_HIDE_EXTS:+$VKBRIDGE_HIDE_EXTS,}$hidden"
    exec -- "$helper" "$@" --no-zygote --in-process-gpu --use-gl=angle --use-angle=vulkan \
        --disable-angle-features=supportsImagelessFramebuffer --gpu-rasterization-msaa-sample-count=0 \
        --disable-gl-extensions=GL_EXT_multisampled_render_to_texture,GL_EXT_multisampled_render_to_texture2 \
        --disable-features=AudioServiceOutOfProcess
fi
exec /usr/bin/taskset "$@"

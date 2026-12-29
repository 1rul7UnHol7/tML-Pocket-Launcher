set(BUILD_SDL3 ON CACHE BOOL "" FORCE)
set(TRACING_SUPPORT OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(BUILD_DXVK_NATIVE ON CACHE BOOL "" FORCE)
    FetchContent_Declare(dxvk_native_headers
        URL https://codeload.github.com/doitsujin/dxvk/tar.gz/b650faef2604bbb55c769ed5cb0dbff9a5e449fb
        URL_HASH SHA256=f129f119d0fb67d441e80b6d0b599ee0e90be869fbc3cadcf9de74eacc480774
        SOURCE_SUBDIR include/native/windows
    )
    FetchContent_Declare(mingw_directx_headers
        URL https://codeload.github.com/Joshua-Ashton/mingw-directx-headers/tar.gz/9df86f2341616ef1888ae59919feaa6d4fad693d
        URL_HASH SHA256=9c1b8bbfd2d6c758fac4d93c2808a46bc1eee429fe656b4f21b29e02615aa8aa
    )
    FetchContent_MakeAvailable(dxvk_native_headers mingw_directx_headers)
    set(DXVK_NATIVE_INCLUDE_DIRS
        "${dxvk_native_headers_SOURCE_DIR}/include/native/windows"
        "${mingw_directx_headers_SOURCE_DIR}"
    )
else()
    set(BUILD_DXVK_NATIVE OFF CACHE BOOL "" FORCE)
endif()

set(SDL3_INCLUDE_DIRS "${SDL3_SOURCE_DIR}/include")
set(SDL3_LIBRARIES SDL3-shared)

set(CMAKE_SKIP_INSTALL_RULES ON)
add_subdirectory("${LIBS_DIR}/FNA3D" "${CMAKE_BINARY_DIR}/external/FNA3D")
# Apply Android changes to build-tree copies so separate ABIs and build types
# can configure concurrently against the same pinned FNA3D checkout.
set(fna_overlay "${CMAKE_CURRENT_BINARY_DIR}/fna3d-android")
set(fna_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-android-vulkan.patch")
set(fna_perf_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-android-vulkan-perf.patch")
set(fna_texture_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-vulkan-texture-lifetime.patch")
set(fna_vulkan_astc_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-vulkan-astc.patch")
set(fna_perf_wave2_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-android-perf-wave2.patch")
set(fna_hyperos_mailbox_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-hyperos-vulkan-mailbox.patch")
set(gles_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-android-gles.patch")
set(gles_sdf_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-gles-sdf.patch")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${gles_sdf_patch}")
set(gles_color_framebuffer_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-gles-color-framebuffer.patch")
set(sampler_state_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-sampler-state.patch")
set(prerotation_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-vulkan-prerotation.patch")
set(gles_texture_sampler_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-gles-texture-samplers.patch")
set(gles_tbdr_discard_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-gles-tbdr-discard.patch")
set(gles_shader_state_fastpath_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-gles-shader-state-fastpath.patch")
set(gles_stream_discard_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-gles-stream-discard.patch")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${gles_stream_discard_patch}")
set(sdlgpu_sampler_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-sdlgpu-sampler-cache.patch")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${gles_color_framebuffer_patch}" "${sampler_state_patch}" "${sdlgpu_sampler_patch}" "${gles_texture_sampler_patch}" "${gles_tbdr_discard_patch}" "${gles_shader_state_fastpath_patch}" "${prerotation_patch}")
set(astc_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-astc.patch")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${fna_patch}" "${fna_perf_patch}" "${fna_texture_patch}" "${fna_vulkan_astc_patch}" "${fna_perf_wave2_patch}" "${fna_hyperos_mailbox_patch}" "${gles_patch}" "${astc_patch}")
get_target_property(fna_sources FNA3D SOURCES)
set(dxvk_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-android-dxvk.patch")
set(renderer_rework_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-android-renderer-rework.patch")
set(fna_perf_wave3_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-android-perf-wave3.patch")
set(fna_vulkan_perf_wave4_patch "${CMAKE_CURRENT_LIST_DIR}/fna3d-vulkan-perf-wave4.patch")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${dxvk_patch}" "${renderer_rework_patch}" "${fna_perf_wave3_patch}" "${fna_vulkan_perf_wave4_patch}")
foreach(source src/FNA3D_Driver_D3D11.c src/FNA3D.c src/FNA3D_Driver_SDL.c src/FNA3D_Driver_OpenGL.c)
    configure_file("${LIBS_DIR}/FNA3D/${source}" "${fna_overlay}/${source}" COPYONLY)
    list(REMOVE_ITEM fna_sources "${source}")
    list(APPEND fna_sources "${fna_overlay}/${source}")
endforeach()
# The OpenGL driver includes its function table both directly and via its header.
foreach(header FNA3D_Driver_OpenGL.h FNA3D_Driver_OpenGL_glfuncs.h FNA3D_Driver_D3D11.h)
    configure_file("${LIBS_DIR}/FNA3D/src/${header}" "${fna_overlay}/src/${header}" COPYONLY)
endforeach()
get_target_property(mojo_sources mojoshader SOURCES)
foreach(mojo_source MojoShader/mojoshader_opengl.c MojoShader/mojoshader_effects.c MojoShader/mojoshader_sdlgpu.c MojoShader/profiles/mojoshader_profile_glsl.c)
    configure_file("${LIBS_DIR}/FNA3D/${mojo_source}" "${fna_overlay}/${mojo_source}" COPYONLY)
    list(REMOVE_ITEM mojo_sources "${mojo_source}")
    list(APPEND mojo_sources "${fna_overlay}/${mojo_source}")
endforeach()
configure_file("${LIBS_DIR}/FNA3D/MojoShader/mojoshader_d3d11.c" "${fna_overlay}/MojoShader/mojoshader_d3d11.c" COPYONLY)
if(BUILD_DXVK_NATIVE)
    list(REMOVE_ITEM mojo_sources "MojoShader/mojoshader_d3d11.c")
    list(APPEND mojo_sources "${fna_overlay}/MojoShader/mojoshader_d3d11.c")
endif()
target_include_directories(mojoshader PRIVATE "${LIBS_DIR}/FNA3D/MojoShader/profiles" "${CMAKE_CURRENT_LIST_DIR}")
set_property(TARGET mojoshader PROPERTY SOURCES "${mojo_sources}")
execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${fna_patch}" "${gles_patch}" "${astc_patch}" "${dxvk_patch}"
    WORKING_DIRECTORY "${fna_overlay}"
    COMMAND_ERROR_IS_FATAL ANY
)
execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${fna_perf_patch}" "${gles_sdf_patch}"
    WORKING_DIRECTORY "${fna_overlay}"
    COMMAND_ERROR_IS_FATAL ANY
)
set_property(TARGET FNA3D PROPERTY SOURCES "${fna_sources}")
execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${fna_texture_patch}" "${fna_vulkan_astc_patch}" "${fna_perf_wave2_patch}"
    WORKING_DIRECTORY "${fna_overlay}"
    COMMAND_ERROR_IS_FATAL ANY
)
execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${gles_color_framebuffer_patch}" "${sampler_state_patch}" "${sdlgpu_sampler_patch}"
    WORKING_DIRECTORY "${fna_overlay}"
    COMMAND_ERROR_IS_FATAL ANY
)
execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${gles_texture_sampler_patch}" "${gles_tbdr_discard_patch}" "${gles_shader_state_fastpath_patch}" "${prerotation_patch}" "${fna_vulkan_perf_wave4_patch}" "${renderer_rework_patch}" "${fna_perf_wave3_patch}"
    WORKING_DIRECTORY "${fna_overlay}"
    COMMAND_ERROR_IS_FATAL ANY
)

# The Android overlay supplies GL extensions used by the engine's device profiles.
target_compile_definitions(FNA3D PRIVATE
    FNA3D_GL_TEXTURE_SAMPLERS FNA3D_GL_TARGET_DISCARD FNA3D_GL_PROGRAM_CACHE)
set(mojo_program_cache_patch "${CMAKE_CURRENT_LIST_DIR}/mojoshader-gl-program-cache.patch")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${mojo_program_cache_patch}")
execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${mojo_program_cache_patch}"
    WORKING_DIRECTORY "${fna_overlay}"
    COMMAND_ERROR_IS_FATAL ANY
)

if(CMAKE_VERSION VERSION_GREATER_EQUAL "3.24")
    set(_astc_extract_ts DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
else()
    set(_astc_extract_ts)
endif()
FetchContent_Declare(arm_astcenc
    URL https://codeload.github.com/ARM-software/astc-encoder/tar.gz/0affb51aaf0e0de3a8b038fa32487d59754a1eed
    URL_HASH SHA256=2dab18a2d89609d45b83b0395b5b0865358edcf65dba440ff7ebb2c74909a682
    ${_astc_extract_ts}
)
set(ASTCENC_CLI OFF CACHE BOOL "" FORCE)
# astcenc's NEON backend uses AArch64 intrinsics.
if(ANDROID_ABI STREQUAL "armeabi-v7a")
    set(ASTCENC_ISA_NONE ON CACHE BOOL "" FORCE)
    set(ASTCENC_ISA_NEON OFF CACHE BOOL "" FORCE)
    set(astc_target astcenc-none-static)
else()
    set(ASTCENC_ISA_NEON ON CACHE BOOL "" FORCE)
    set(astc_target astcenc-neon-static)
endif()
set(ASTCENC_INVARIANCE OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(arm_astcenc)
target_compile_options(${astc_target} PRIVATE "$<$<CONFIG:Debug>:-O2>")
set(TML_ASTC_RS_TARGET_DIR "${CMAKE_CURRENT_BINARY_DIR}/astc-rs-target")
set(TML_ASTC_RS_LIB "${TML_ASTC_RS_TARGET_DIR}/${TML_RUST_TARGET}/${TML_RUST_PROFILE_DIR}/libtml_astc_rs.a")
file(GLOB_RECURSE TML_ASTC_RS_SOURCES CONFIGURE_DEPENDS
    "${TML_PERF_RS_DIR}/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/astc/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/astc/src/*.rs"
)
add_custom_command(
    OUTPUT "${TML_ASTC_RS_LIB}"
    COMMAND "${CMAKE_COMMAND}" -E env "RUSTC=${TML_RUSTC_EXECUTABLE}"
        "${TML_CARGO_EXECUTABLE}" build
        --manifest-path "${TML_PERF_RS_MANIFEST}"
        -p tml-astc-rs
        --target "${TML_RUST_TARGET}"
        ${TML_RUST_PROFILE_FLAGS}
        --offline
        --target-dir "${TML_ASTC_RS_TARGET_DIR}"
    COMMAND "${CMAKE_COMMAND}" -E touch "${TML_ASTC_RS_LIB}"
    DEPENDS ${TML_ASTC_RS_SOURCES}
    COMMENT "Building Rust tml-astc-rs (${TML_RUST_TARGET}, ${TML_RUST_PROFILE_DIR})"
    VERBATIM
)
add_custom_target(tml_astc_rs_build DEPENDS "${TML_ASTC_RS_LIB}")
add_library(tml_astc_rs STATIC IMPORTED)
set_target_properties(tml_astc_rs PROPERTIES IMPORTED_LOCATION "${TML_ASTC_RS_LIB}")
add_dependencies(tml_astc_rs tml_astc_rs_build)

add_library(tml_astc_texture INTERFACE)
target_include_directories(tml_astc_texture INTERFACE "${CMAKE_CURRENT_LIST_DIR}")
target_link_libraries(tml_astc_texture INTERFACE tml_astc_rs ${astc_target} z)
target_link_libraries(FNA3D PRIVATE tml_astc_texture)
add_dependencies(FNA3D tml_astc_rs_build)
set(CMAKE_SKIP_INSTALL_RULES OFF)

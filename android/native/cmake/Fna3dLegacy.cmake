# Reuse the applicable v0.2.0 patches from Fna3dOptions.cmake, then restore
# the shared legacy behavior and the remaining differences for each release.
function(add_legacy_fna3d target version)
    set(base "${LIBS_DIR}/FNA3D")
    set(overlay "${CMAKE_CURRENT_BINARY_DIR}/${target}")
    set(patches "${fna_patch}" "${gles_patch}" "${astc_patch}" "${fna_perf_patch}")
    if(version STREQUAL "0.1.17")
        list(APPEND patches "${fna_texture_patch}" "${fna_vulkan_astc_patch}" "${fna_perf_wave2_patch}")
    endif()
    list(APPEND patches
        "${CMAKE_CURRENT_FUNCTION_LIST_DIR}/fna3d-legacy-common.patch"
        "${CMAKE_CURRENT_FUNCTION_LIST_DIR}/fna3d-v${version}.patch"
    )
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${patches})
    foreach(source
        include/FNA3D_SysRenderer.h
        src/FNA3D.c src/FNA3D_Driver.h
        src/FNA3D_Driver_OpenGL.c src/FNA3D_Driver_OpenGL.h src/FNA3D_Driver_OpenGL_glfuncs.h
        src/FNA3D_Driver_SDL.c src/FNA3D_PipelineCache.c src/FNA3D_PipelineCache.h
        MojoShader/mojoshader_opengl.c MojoShader/mojoshader_sdlgpu.c
        # The shared GLES patch also edits this profile. Legacy builds compile the original below.
        MojoShader/profiles/mojoshader_profile_glsl.c
    )
        configure_file("${base}/${source}" "${overlay}/${source}" COPYONLY)
    endforeach()
    configure_file("${CMAKE_CURRENT_FUNCTION_LIST_DIR}/astc_texture.cpp" "${overlay}/astc_texture.cpp" COPYONLY)
    foreach(patch IN LISTS patches)
        execute_process(
            COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${patch}"
            WORKING_DIRECTORY "${overlay}"
            COMMAND_ERROR_IS_FATAL ANY
        )
    endforeach()

    add_library(${target} SHARED
        "${overlay}/src/FNA3D.c"
        "${overlay}/src/FNA3D_Driver_OpenGL.c"
        "${overlay}/src/FNA3D_Driver_SDL.c"
        "${overlay}/src/FNA3D_PipelineCache.c"
        "${base}/src/FNA3D_Image.c"
        "${overlay}/astc_texture.cpp"
        "${overlay}/MojoShader/mojoshader_opengl.c"
        "${base}/MojoShader/mojoshader.c"
        "${base}/MojoShader/mojoshader_effects.c"
        "${base}/MojoShader/mojoshader_common.c"
        "${overlay}/MojoShader/mojoshader_sdlgpu.c"
        "${base}/MojoShader/profiles/mojoshader_profile_common.c"
        "${base}/MojoShader/profiles/mojoshader_profile_glsl.c"
        "${base}/MojoShader/profiles/mojoshader_profile_spirv.c"
    )
    target_compile_definitions(${target} PRIVATE
        USE_SDL3 SDL_setenv=SDL_setenv_unsafe FNA3D_DRIVER_OPENGL FNA3D_DRIVER_SDL
        MOJOSHADER_NO_VERSION_INCLUDE MOJOSHADER_USE_SDL_STDLIB MOJOSHADER_EFFECT_SUPPORT
        MOJOSHADER_DEPTH_CLIPPING MOJOSHADER_FLIP_RENDERTARGET MOJOSHADER_XNA4_VERTEX_TEXTURES
        SUPPORT_PROFILE_ARB1=0 SUPPORT_PROFILE_ARB1_NV=0 SUPPORT_PROFILE_BYTECODE=0
        SUPPORT_PROFILE_D3D=0 SUPPORT_PROFILE_HLSL=0 SUPPORT_PROFILE_METAL=0
    )
    target_include_directories(${target} PRIVATE
        "${overlay}/include" "${base}/include" "${base}/src" "${base}/MojoShader"
        "${CMAKE_CURRENT_FUNCTION_LIST_DIR}"
    )
    target_link_libraries(${target} PRIVATE SDL3-shared ${astc_target} z)
endfunction()

add_legacy_fna3d(FNA3D_017 0.1.17)
add_legacy_fna3d(FNA3D_016 0.1.16)
if(ANDROID_ABI STREQUAL "armeabi-v7a")
    # Android 25 lacks crc32_z. Its size_t and crc32's uInt are both 32 bits here.
    target_compile_definitions(FNA3D_016 PRIVATE crc32_z=crc32)
endif()

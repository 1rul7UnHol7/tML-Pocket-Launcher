set(BUILD_SDL3 ON CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(BUILD_UTILS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(XNASONG ON CACHE BOOL "" FORCE)

set(SDL3_INCLUDE_DIRS "${SDL3_SOURCE_DIR}/include")
set(SDL3_LIBRARIES SDL3-shared)

add_subdirectory("${LIBS_DIR}/FAudio" "${CMAKE_BINARY_DIR}/external/FAudio")
# Apply Android NEON mixing changes to a build-tree copy so separate ABIs and build
# types can configure concurrently against the pinned FAudio checkout.
set(faudio_overlay "${CMAKE_CURRENT_BINARY_DIR}/faudio-android")
set(faudio_neon_mix_patch "${CMAKE_CURRENT_LIST_DIR}/faudio-android-neon-mix.patch")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${faudio_neon_mix_patch}")
get_target_property(faudio_sources FAudio-shared SOURCES)
foreach(faudio_source src/FAudio_internal_simd.c src/FAudio.c src/FAudio_platform_sdl3.c)
    configure_file("${LIBS_DIR}/FAudio/${faudio_source}" "${faudio_overlay}/${faudio_source}" COPYONLY)
    list(REMOVE_ITEM faudio_sources "${faudio_source}")
    list(APPEND faudio_sources "${faudio_overlay}/${faudio_source}")
endforeach()
configure_file("${LIBS_DIR}/FAudio/src/FAudio_internal.h" "${faudio_overlay}/src/FAudio_internal.h" COPYONLY)
target_include_directories(FAudio-shared PRIVATE "${faudio_overlay}/src" "${LIBS_DIR}/FAudio/src")
set_property(TARGET FAudio-shared PROPERTY SOURCES "${faudio_sources}")
execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${faudio_neon_mix_patch}"
    WORKING_DIRECTORY "${faudio_overlay}"
    COMMAND_ERROR_IS_FATAL ANY
)
if(ANDROID_ABI STREQUAL "armeabi-v7a")
    # Runtime-gated by hasNEON in FAudio_INTERNAL_InitSIMDFunctions.
    set_source_files_properties("${faudio_overlay}/src/FAudio_internal_simd.c" PROPERTIES COMPILE_OPTIONS "-mfpu=neon")
endif()
# AGP builds release/perfRelease with CMAKE_BUILD_TYPE=RelWithDebInfo, so FAudio's
# $<$<CONFIG:Release>:FAUDIO_DISABLE_DEBUGCONFIGURATION> misses non-Debug builds.
target_compile_definitions(FAudio-shared PRIVATE "$<$<NOT:$<CONFIG:Debug>>:FAUDIO_DISABLE_DEBUGCONFIGURATION>")

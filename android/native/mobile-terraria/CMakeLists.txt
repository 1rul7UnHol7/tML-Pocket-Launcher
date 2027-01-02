include(FetchContent)

FetchContent_Declare(mobile_ogg
    URL https://downloads.xiph.org/releases/ogg/libogg-1.3.6.tar.gz
    URL_HASH SHA256=83e6704730683d004d20e21b8f7f55dcb3383cdf84c0daedf30bde175f774638
)
FetchContent_Declare(mobile_vorbis
    URL https://downloads.xiph.org/releases/vorbis/libvorbis-1.3.7.tar.gz
    URL_HASH SHA256=0e982409a9c3fc82ee06e08205b1355e5c6aa4c36bca58146ef399621b0ce5ab
)
foreach(dependency IN ITEMS mobile_ogg mobile_vorbis)
    FetchContent_GetProperties(${dependency})
    if(NOT ${dependency}_POPULATED)
        FetchContent_Populate(${dependency})
    endif()
endforeach()

set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF)
set(INSTALL_DOCS OFF)
FetchContent_Declare(mobile_vgmstream
    URL https://codeload.github.com/vgmstream/vgmstream/tar.gz/24ffd6ce3e1f34fdebf9f5316d18ad2e162838ce
    URL_HASH SHA256=4c126a0dfdb0d250fee6796f850dbed07412fcc0b947f4c3c4ae4d936cb01ca1
)
FetchContent_GetProperties(mobile_vgmstream)
if(NOT mobile_vgmstream_POPULATED)
    FetchContent_Populate(mobile_vgmstream)
endif()

set(VGM_SOURCE_DIR "${mobile_vgmstream_SOURCE_DIR}")
set(VGM_BINARY_DIR "${mobile_vgmstream_BINARY_DIR}")
add_subdirectory("${mobile_ogg_SOURCE_DIR}" "${VGM_BINARY_DIR}/dependencies/ogg" EXCLUDE_FROM_ALL)
# Vorbis's FindOgg expects these values even when the Ogg target already exists.
set(OGG_LIBRARY ogg)
set(OGG_INCLUDE_DIR "${mobile_ogg_SOURCE_DIR}/include")
add_subdirectory("${mobile_vorbis_SOURCE_DIR}" "${VGM_BINARY_DIR}/dependencies/vorbis" EXCLUDE_FROM_ALL)

set(USE_VORBIS ON)
set(VORBISFILE_INCLUDE_DIRS "${mobile_vorbis_SOURCE_DIR}/include"
    "${mobile_ogg_SOURCE_DIR}/include" "${VGM_BINARY_DIR}/dependencies/ogg/include")

# Build an FSB5-only libvgmstream directly from upstream sources + local FSB5 dispatch shims.
# Keeps all 10 non-external FSB5 codecs & all 161 FSB Vorbis codebooks while excluding ~559
# unrelated console game formats and Wwise codebooks.
set(VGM_SRC "${VGM_SOURCE_DIR}/src")
add_library(libvgmstream STATIC
    "${VGM_SRC}/vgmstream.c"
    "${VGM_SRC}/streamfile.c"
    "${VGM_SRC}/util.c"
    "${VGM_SRC}/meta/fsb5.c"
    "${VGM_SRC}/layout/flat.c"
    "${VGM_SRC}/layout/interleave.c"
    "${VGM_SRC}/coding/coding_utils.c"
    "${VGM_SRC}/coding/pcm_decoder.c"
    "${VGM_SRC}/coding/ngc_dsp_decoder.c"
    "${VGM_SRC}/coding/ima_decoder.c"
    "${VGM_SRC}/coding/psx_decoder.c"
    "${VGM_SRC}/coding/psv_decoder.c"
    "${VGM_SRC}/coding/fadpcm_decoder.c"
    "${VGM_SRC}/coding/vorbis_custom_utils.c"
    "${VGM_SRC}/coding/vorbis_custom_utils_fsb.c"
    "${VGM_SRC}/base/api_decode_base.c"
    "${VGM_SRC}/base/api_decode_open.c"
    "${VGM_SRC}/base/api_decode_play.c"
    "${VGM_SRC}/base/api_libsf.c"
    "${VGM_SRC}/base/api_libsf_cache.c"
    "${VGM_SRC}/base/mixer.c"
    "${VGM_SRC}/base/mixer_ops_common.c"
    "${VGM_SRC}/base/mixer_ops_fade.c"
    "${VGM_SRC}/base/mixing.c"
    "${VGM_SRC}/base/mixing_commands.c"
    "${VGM_SRC}/base/mixing_macros.c"
    "${VGM_SRC}/base/play_config.c"
    "${VGM_SRC}/base/play_state.c"
    "${VGM_SRC}/base/plugins.c"
    "${VGM_SRC}/base/resampler.c"
    "${VGM_SRC}/base/sbuf.c"
    "${VGM_SRC}/base/seek.c"
    "${VGM_SRC}/base/seek_table.c"
    "${VGM_SRC}/base/streamfile_api.c"
    "${VGM_SRC}/base/streamfile_buffer.c"
    "${VGM_SRC}/base/streamfile_clamp.c"
    "${VGM_SRC}/base/streamfile_fakename.c"
    "${VGM_SRC}/base/streamfile_io.c"
    "${VGM_SRC}/base/streamfile_stdio.c"
    "${VGM_SRC}/base/streamfile_wrap.c"
    "${VGM_SRC}/util/chunks.c"
    "${VGM_SRC}/util/companion_files.c"
    "${VGM_SRC}/util/hashes.c"
    "${VGM_SRC}/util/log.c"
    "${VGM_SRC}/util/meta_utils.c"
    "${VGM_SRC}/util/paths.c"
    "${VGM_SRC}/util/reader_put.c"
    "${VGM_SRC}/util/reader_text.c"
    "${VGM_SRC}/util/sf_utils.c"
    "${VGM_SRC}/util/string_utils.c"
    "${VGM_SRC}/util/vorbis_codebooks.c"
    vgm_fsb5/vgmstream_init.c
    vgm_fsb5/codec_info.c
    vgm_fsb5/decode.c
    vgm_fsb5/render.c
    vgm_fsb5/vorbis_custom_decoder.c
    vgm_fsb5/formats_info.c
)
set_target_properties(libvgmstream PROPERTIES PREFIX "" POSITION_INDEPENDENT_CODE ON C_VISIBILITY_PRESET hidden)
target_compile_definitions(libvgmstream PRIVATE VGM_USE_VORBIS)
# The FSB5 subset omits codecs and layouts referenced only by unused upstream functions.
target_compile_options(libvgmstream PRIVATE "$<$<CONFIG:Debug>:-ffunction-sections;-fdata-sections>")
target_include_directories(libvgmstream PRIVATE
    "${VGM_SRC}"
    "${VGM_SRC}/base"
    "${VGM_SRC}/coding"
    "${VGM_SRC}/layout"
    "${VGM_SRC}/meta"
    "${VGM_SRC}/util"
    "${VGM_SOURCE_DIR}/ext_includes"
    ${VORBISFILE_INCLUDE_DIRS}
)

FetchContent_Declare(mobile_lz4
    URL https://codeload.github.com/lz4/lz4/tar.gz/refs/tags/v1.10.0
    URL_HASH SHA256=537512904744b35e232912055ccf8ec66d768639ff3abe5788d90d792ec5f48b
)
FetchContent_GetProperties(mobile_lz4)
if(NOT mobile_lz4_POPULATED)
    FetchContent_Populate(mobile_lz4)
endif()

set(TML_CONVERTER_RS_TARGET_DIR "${CMAKE_CURRENT_BINARY_DIR}/converter-rs-target")
set(TML_CONVERTER_RS_LIB "${TML_CONVERTER_RS_TARGET_DIR}/${TML_RUST_TARGET}/${TML_RUST_PROFILE_DIR}/libtml_converter_rs.a")
file(GLOB_RECURSE TML_CONVERTER_RS_SOURCES CONFIGURE_DEPENDS
    "${TML_PERF_RS_DIR}/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/converter/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/converter/src/*.rs"
)
add_custom_command(
    OUTPUT "${TML_CONVERTER_RS_LIB}"
    COMMAND "${CMAKE_COMMAND}" -E env "RUSTC=${TML_RUSTC_EXECUTABLE}"
        "${TML_CARGO_EXECUTABLE}" build
        --manifest-path "${TML_PERF_RS_MANIFEST}"
        -p tml-converter-rs
        --target "${TML_RUST_TARGET}"
        ${TML_RUST_PROFILE_FLAGS}
        --offline
        --target-dir "${TML_CONVERTER_RS_TARGET_DIR}"
    COMMAND "${CMAKE_COMMAND}" -E touch "${TML_CONVERTER_RS_LIB}"
    DEPENDS ${TML_CONVERTER_RS_SOURCES}
    COMMENT "Building Rust tml-converter-rs (${TML_RUST_TARGET}, ${TML_RUST_PROFILE_DIR})"
    VERBATIM
)
add_custom_target(tml_converter_rs_build DEPENDS "${TML_CONVERTER_RS_LIB}")
add_library(tml_converter_rs STATIC IMPORTED)
set_target_properties(tml_converter_rs PROPERTIES IMPORTED_LOCATION "${TML_CONVERTER_RS_LIB}")
add_dependencies(tml_converter_rs tml_converter_rs_build)

add_library(terraria_converter SHARED
    fsb5.c jni.cpp
    "${mobile_lz4_SOURCE_DIR}/lib/lz4.c"
)
add_dependencies(terraria_converter tml_converter_rs_build)
target_compile_features(terraria_converter PRIVATE cxx_std_20)
set_source_files_properties("${mobile_lz4_SOURCE_DIR}/lib/lz4.c" PROPERTIES COMPILE_DEFINITIONS "LZ4LIB_VISIBILITY=")
# Debug APKs also transcode the full soundtrack on the device; Release strips unused codecs/sections.
foreach(target IN ITEMS terraria_converter libvgmstream vorbis vorbisfile ogg)
    target_compile_options(${target} PRIVATE
        "$<$<CONFIG:Debug>:-O2>"
        "$<$<NOT:$<CONFIG:Debug>>:-Os;-ffunction-sections;-fdata-sections;-flto=thin>"
    )
endforeach()
target_compile_options(terraria_converter PRIVATE "$<$<COMPILE_LANGUAGE:CXX>:-fno-exceptions;-fno-rtti>")
set_target_properties(terraria_converter PROPERTIES C_VISIBILITY_PRESET hidden CXX_VISIBILITY_PRESET hidden)
target_include_directories(terraria_converter PRIVATE "${mobile_vgmstream_SOURCE_DIR}/src" "${mobile_lz4_SOURCE_DIR}/lib")
target_link_libraries(terraria_converter PRIVATE tml_converter_rs libvgmstream vorbis ogg m z $<$<BOOL:${ANDROID}>:dl>)
target_link_options(terraria_converter PRIVATE
    "-Wl,--exclude-libs,ALL"
    "$<$<CONFIG:Debug>:-Wl,--gc-sections>"
    "$<$<NOT:$<CONFIG:Debug>>:-flto=thin;-Wl,--gc-sections;-Wl,--icf=safe>"
)

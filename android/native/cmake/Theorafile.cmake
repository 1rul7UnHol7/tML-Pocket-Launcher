# The checked-in Theorafile binary is AArch64. Build the portable decoder for ARMv7.
if(CMAKE_VERSION VERSION_GREATER_EQUAL "3.24")
    set(_theorafile_extract_ts DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
else()
    set(_theorafile_extract_ts)
endif()
FetchContent_Declare(theorafile
    URL https://codeload.github.com/FNA-XNA/Theorafile/legacy.tar.gz/70fef0f8f38727da61039a23c7003f481f583e1c
    URL_HASH SHA256=ff09d4e27ba5470ee02cc5d5ccbae7eae2fd331a39725cc156593e30b958e12f
    ${_theorafile_extract_ts}
)
FetchContent_MakeAvailable(theorafile)
file(GLOB codec_sources CONFIGURE_DEPENDS
    "${theorafile_SOURCE_DIR}/lib/ogg/*.c"
    "${theorafile_SOURCE_DIR}/lib/vorbis/*.c"
    "${theorafile_SOURCE_DIR}/lib/theora/*.c"
)
add_library(theorafile SHARED "${theorafile_SOURCE_DIR}/theorafile.c" ${codec_sources})
target_include_directories(theorafile PRIVATE
    "${theorafile_SOURCE_DIR}/lib"
    "${theorafile_SOURCE_DIR}/lib/ogg"
    "${theorafile_SOURCE_DIR}/lib/vorbis"
    "${theorafile_SOURCE_DIR}/lib/theora"
)
target_link_libraries(theorafile PRIVATE m)
target_link_options(theorafile PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_LIST_DIR}/theorafile.map"
    "-Wl,--exclude-libs,ALL"
)

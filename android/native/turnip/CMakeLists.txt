# The Vulkan driver is optional and lives entirely in the ARM64 game process.
set(BUILD_SHARED_LIBS OFF)
FetchContent_Declare(adrenotools
    GIT_REPOSITORY https://github.com/bylaws/libadrenotools.git
    GIT_TAG 8fae8ce254dfc1344527e05301e43f37dea2df80)
FetchContent_MakeAvailable(adrenotools)

set(TML_TURNIP_RS_TARGET_DIR "${CMAKE_CURRENT_BINARY_DIR}/turnip-rs-target")
set(TML_TURNIP_RS_LIB "${TML_TURNIP_RS_TARGET_DIR}/${TML_RUST_TARGET}/${TML_RUST_PROFILE_DIR}/libtml_turnip_rs.a")
file(GLOB_RECURSE TML_TURNIP_RS_SOURCES CONFIGURE_DEPENDS
    "${TML_PERF_RS_DIR}/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/turnip/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/turnip/src/*.rs"
)
add_custom_command(
    OUTPUT "${TML_TURNIP_RS_LIB}"
    COMMAND "${CMAKE_COMMAND}" -E env "RUSTC=${TML_RUSTC_EXECUTABLE}"
        "${TML_CARGO_EXECUTABLE}" build
        --manifest-path "${TML_PERF_RS_MANIFEST}"
        -p tml-turnip-rs
        --target "${TML_RUST_TARGET}"
        ${TML_RUST_PROFILE_FLAGS}
        --offline
        --target-dir "${TML_TURNIP_RS_TARGET_DIR}"
    COMMAND "${CMAKE_COMMAND}" -E touch "${TML_TURNIP_RS_LIB}"
    DEPENDS ${TML_TURNIP_RS_SOURCES}
    COMMENT "Building Rust tml-turnip-rs (${TML_RUST_TARGET}, ${TML_RUST_PROFILE_DIR})"
    VERBATIM
)
add_custom_target(tml_turnip_rs_build DEPENDS "${TML_TURNIP_RS_LIB}")
add_library(tml_turnip_rs STATIC IMPORTED)
set_target_properties(tml_turnip_rs PROPERTIES IMPORTED_LOCATION "${TML_TURNIP_RS_LIB}")
add_dependencies(tml_turnip_rs tml_turnip_rs_build)

add_library(tml_turnip SHARED turnip.cpp)
target_link_libraries(tml_turnip PRIVATE tml_turnip_rs adrenotools SDL3-shared android log dl)
add_dependencies(tml_turnip tml_turnip_rs_build main_hook hook_impl)

foreach(turnip_target tml_turnip adrenotools hook_impl linkernsbypass main_hook file_redirect_hook gsl_alloc_hook)
    if(TARGET ${turnip_target})
        target_compile_options(${turnip_target} PRIVATE
            "$<$<NOT:$<CONFIG:Debug>>:-Os;-flto=thin;-ffunction-sections;-fdata-sections;-fno-exceptions;-fno-rtti>"
        )
    endif()
endforeach()
target_link_options(tml_turnip PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/libtml_turnip.map"
    "-Wl,-u,vkGetInstanceProcAddr"
    "$<$<NOT:$<CONFIG:Debug>>:-flto=thin;-Wl,--gc-sections;-Wl,--icf=safe>"
)
foreach(turnip_shared hook_impl main_hook file_redirect_hook gsl_alloc_hook)
    if(TARGET ${turnip_shared})
        target_link_options(${turnip_shared} PRIVATE
            "-Wl,--exclude-libs,ALL"
            "$<$<NOT:$<CONFIG:Debug>>:-flto=thin;-Wl,--gc-sections;-Wl,--icf=safe>"
        )
    endif()
endforeach()

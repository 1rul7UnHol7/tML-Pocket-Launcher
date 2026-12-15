set(TML_LAUNCHER_UI_RS_TARGET_DIR "${CMAKE_CURRENT_BINARY_DIR}/launcher-ui-rs-target")
set(TML_LAUNCHER_UI_RS_LIB "${TML_LAUNCHER_UI_RS_TARGET_DIR}/${TML_RUST_TARGET}/${TML_RUST_PROFILE_DIR}/libtml_launcher_ui_rs.a")
file(GLOB_RECURSE TML_LAUNCHER_UI_RS_SOURCES CONFIGURE_DEPENDS
    "${TML_PERF_RS_DIR}/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/launcher-ui/Cargo.toml"
    "${TML_PERF_RS_DIR}/crates/launcher-ui/src/*.rs"
)
add_custom_command(
    OUTPUT "${TML_LAUNCHER_UI_RS_LIB}"
    COMMAND "${CMAKE_COMMAND}" -E env "RUSTC=${TML_RUSTC_EXECUTABLE}"
        "${TML_CARGO_EXECUTABLE}" build
        --manifest-path "${TML_PERF_RS_MANIFEST}"
        -p tml-launcher-ui-rs
        --target "${TML_RUST_TARGET}"
        ${TML_RUST_PROFILE_FLAGS}
        --offline
        --target-dir "${TML_LAUNCHER_UI_RS_TARGET_DIR}"
    COMMAND "${CMAKE_COMMAND}" -E touch "${TML_LAUNCHER_UI_RS_LIB}"
    DEPENDS ${TML_LAUNCHER_UI_RS_SOURCES}
    COMMENT "Building Rust tml-launcher-ui-rs (${TML_RUST_TARGET}, ${TML_RUST_PROFILE_DIR})"
    VERBATIM
)
add_custom_target(tml_launcher_ui_rs_build DEPENDS "${TML_LAUNCHER_UI_RS_LIB}")
add_library(tml_launcher_ui_rs STATIC IMPORTED)
set_target_properties(tml_launcher_ui_rs PROPERTIES IMPORTED_LOCATION "${TML_LAUNCHER_UI_RS_LIB}")
add_dependencies(tml_launcher_ui_rs tml_launcher_ui_rs_build)

add_library(tml_ui SHARED jni.c)
add_dependencies(tml_ui tml_launcher_ui_rs_build)
set_target_properties(tml_ui PROPERTIES C_VISIBILITY_PRESET hidden)
target_compile_options(tml_ui PRIVATE
    "$<$<CONFIG:Debug>:-O2>"
    "$<$<NOT:$<CONFIG:Debug>>:-Os;-ffunction-sections;-fdata-sections;-flto=thin>"
)
target_link_libraries(tml_ui PRIVATE tml_launcher_ui_rs EGL GLESv3 android log m)
target_link_options(tml_ui PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/libtml_ui.map"
    "-Wl,--exclude-libs,ALL"
    "$<$<NOT:$<CONFIG:Debug>>:-flto=thin;-Wl,--gc-sections;-Wl,--icf=safe>"
)

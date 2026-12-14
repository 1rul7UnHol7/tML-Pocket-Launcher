file(SHA256 "${PATCH_FILE}" patch_sha256)
set(patch_stamp ".tml_patch_${patch_sha256}.applied")
if(EXISTS "${patch_stamp}")
    message(STATUS "Patch already applied (stamp): ${PATCH_FILE}")
    return()
endif()

execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --reverse --check --ignore-space-change "${PATCH_FILE}"
    RESULT_VARIABLE already_applied
    OUTPUT_QUIET
    ERROR_QUIET
)
if(already_applied EQUAL 0)
    file(WRITE "${patch_stamp}" "${PATCH_FILE}\n")
    message(STATUS "Patch already applied: ${PATCH_FILE}")
    return()
endif()

execute_process(
    COMMAND "${GIT_EXECUTABLE}" --git-dir=.unused-git-dir apply --ignore-space-change "${PATCH_FILE}"
    RESULT_VARIABLE apply_result
)
if(NOT apply_result EQUAL 0)
    message(FATAL_ERROR "Failed to apply patch: ${PATCH_FILE}")
endif()
file(WRITE "${patch_stamp}" "${PATCH_FILE}\n")
message(STATUS "Applied patch: ${PATCH_FILE}")

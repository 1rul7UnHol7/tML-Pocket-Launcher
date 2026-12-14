# The Vulkan driver is optional and lives entirely in the ARM64 game process.
set(BUILD_SHARED_LIBS OFF)
FetchContent_Declare(adrenotools
    GIT_REPOSITORY https://github.com/bylaws/libadrenotools.git
    GIT_TAG 8fae8ce254dfc1344527e05301e43f37dea2df80)
FetchContent_MakeAvailable(adrenotools)

add_library(tml_turnip SHARED turnip.cpp)
target_link_libraries(tml_turnip PRIVATE adrenotools SDL3-shared android log dl)
add_dependencies(tml_turnip main_hook hook_impl)

foreach(turnip_target tml_turnip adrenotools hook_impl linkernsbypass main_hook file_redirect_hook gsl_alloc_hook)
    if(TARGET ${turnip_target})
        target_compile_options(${turnip_target} PRIVATE
            "$<$<NOT:$<CONFIG:Debug>>:-Os;-flto=thin;-ffunction-sections;-fdata-sections;-fno-exceptions;-fno-rtti>"
        )
    endif()
endforeach()
foreach(turnip_shared tml_turnip hook_impl main_hook file_redirect_hook gsl_alloc_hook)
    if(TARGET ${turnip_shared})
        target_link_options(${turnip_shared} PRIVATE
            "-Wl,--exclude-libs,ALL"
            "$<$<NOT:$<CONFIG:Debug>>:-flto=thin;-Wl,--gc-sections;-Wl,--icf=safe>"
        )
    endif()
endforeach()

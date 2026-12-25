cmake_minimum_required(VERSION 3.16)
project(FNA3D_GPUProfileTests LANGUAGES C)

add_executable(fna3d_gpu_profile_tests
    ../FNA3D_GPUIdentification.c
    ../FNA3D_OpenGL_Profile.c
    ../FNA3D_Vulkan_Profile.c
    FNA3D_GPUProfileTests.c
)
target_include_directories(fna3d_gpu_profile_tests PRIVATE ..)
set_target_properties(fna3d_gpu_profile_tests PROPERTIES C_STANDARD 99 C_STANDARD_REQUIRED ON)
if(NOT MSVC)
    target_compile_options(fna3d_gpu_profile_tests PRIVATE -Wall -Wextra -Werror -pedantic)
endif()

enable_testing()
add_test(NAME fna3d_gpu_profile_tests COMMAND fna3d_gpu_profile_tests)

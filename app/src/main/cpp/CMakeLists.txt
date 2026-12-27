cmake_minimum_required(VERSION 3.31.6)
# Inference must be optimized in debug APKs too; Kotlin debugging remains available.
set(CMAKE_BUILD_TYPE Release CACHE STRING "Optimized CPU inference" FORCE)
project(samantha_llm LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# Native symbols in this large dependency would exhaust small developer disks.
add_compile_options(-g0)
if(NOT ANDROID_ABI MATCHES "^(arm64-v8a|x86_64)$")
    message(FATAL_ERROR "Unsupported Samantha LLM ABI")
endif()
if(NOT DEFINED SAMANTHA_LLAMA_SOURCE)
    get_filename_component(SAMANTHA_LLAMA_SOURCE "${CMAKE_CURRENT_LIST_DIR}/../../../../.llm-cache/llama.cpp" ABSOLUTE)
endif()
if(NOT EXISTS "${SAMANTHA_LLAMA_SOURCE}/include/llama.h")
    message(FATAL_ERROR "Run tools/prepare_llm_assets.py before native configuration")
endif()
# A static CPU backend avoids runtime library discovery and any GPU/network path.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
foreach(option GGML_NATIVE GGML_BACKEND_DL GGML_CPU_ALL_VARIANTS GGML_OPENMP
        GGML_LLAMAFILE GGML_CPU_KLEIDIAI GGML_VULKAN GGML_CUDA GGML_METAL
        GGML_OPENCL GGML_SYCL GGML_RPC GGML_BLAS LLAMA_OPENSSL
        LLAMA_BUILD_COMMON LLAMA_BUILD_TESTS LLAMA_BUILD_TOOLS LLAMA_BUILD_EXAMPLES
        LLAMA_BUILD_SERVER LLAMA_BUILD_APP LLAMA_BUILD_MTMD LLAMA_BUILD_IS_DEV)
    set(${option} OFF CACHE BOOL "" FORCE)
endforeach()
# Keep x86_64 compatible with baseline Android emulators; never inherit host ISA.
foreach(option GGML_SSE42 GGML_AVX GGML_AVX2 GGML_AVX_VNNI GGML_BMI2 GGML_FMA
        GGML_F16C GGML_AVX512 GGML_AVX512_VBMI GGML_AVX512_VNNI GGML_AVX512_BF16)
    set(${option} OFF CACHE BOOL "" FORCE)
endforeach()
set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
add_subdirectory("${SAMANTHA_LLAMA_SOURCE}" "${CMAKE_CURRENT_BINARY_DIR}/llama")
add_library(samantha_llm SHARED native_llm.cpp)
target_include_directories(samantha_llm PRIVATE "${SAMANTHA_LLAMA_SOURCE}/include")
target_compile_options(samantha_llm PRIVATE -Wall -Wextra -Werror)
target_link_libraries(samantha_llm PRIVATE llama)

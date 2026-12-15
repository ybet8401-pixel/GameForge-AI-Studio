cmake_minimum_required(VERSION 3.22.1)
project("gameforge_llama_jni" LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Guard against incompatible 32-bit ARMv7 / mismatched AArch64 native builds on Android.
if(ANDROID)
    if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
        message(FATAL_ERROR
            "Unsupported ANDROID_ABI='${ANDROID_ABI}'. "
            "GAMEFORGE AI STUDIO llama.cpp native build strictly targets arm64-v8a."
        )
    endif()
    message(STATUS "Validated Android ABI: ${ANDROID_ABI} (processor: ${CMAKE_SYSTEM_PROCESSOR}, build: ${CMAKE_BUILD_TYPE})")
endif()

# When third_party/llama.cpp is cloned (handled automatically in GitHub Actions workflow),
# link the real upstream llama.cpp engine directly into libgameforge_llama_jni.so.
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/llama.cpp")

if(EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(STATUS "Building GAMEFORGE AI STUDIO with real llama.cpp from ${LLAMA_CPP_DIR}")

    # Disable unused standalone targets and host-specific / incompatible Android NDK features for b4466.
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
    set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_CCACHE OFF CACHE BOOL "" FORCE)

    # Enable AArch64 CPU weight-repack kernels strictly on 64-bit ARM targets (never on ARMv7).
    if(ANDROID_ABI STREQUAL "arm64-v8a" OR CMAKE_SYSTEM_PROCESSOR MATCHES "^(aarch64|arm64|ARM64)$")
        set(GGML_CPU_AARCH64 ON CACHE BOOL "" FORCE)
    else()
        set(GGML_CPU_AARCH64 OFF CACHE BOOL "" FORCE)
    endif()

    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp")
    add_library(gameforge_llama_jni SHARED llama_jni.cpp)
    target_compile_definitions(gameforge_llama_jni PRIVATE GAMEFORGE_HAS_LLAMA_CPP=1)
    target_link_libraries(gameforge_llama_jni PRIVATE llama log android)
else()
    if(GAMEFORGE_REQUIRE_LLAMA_CPP)
        message(FATAL_ERROR "GAMEFORGE_REQUIRE_LLAMA_CPP is enabled, but third_party/llama.cpp was not found at ${LLAMA_CPP_DIR}")
    endif()
    message(WARNING "third_party/llama.cpp not found; building native runtime probe without GGUF inference.")
    add_library(gameforge_llama_jni SHARED llama_jni.cpp)
    target_link_libraries(gameforge_llama_jni PRIVATE log android)
endif()

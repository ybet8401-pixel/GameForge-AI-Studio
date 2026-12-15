cmake_minimum_required(VERSION 3.22.1)
project("gameforge_llama_jni" LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# When third_party/llama.cpp is cloned (handled automatically in GitHub Actions workflow),
# link the real upstream llama.cpp engine directly into libgameforge_llama_jni.so.
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/llama.cpp")

if(EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(STATUS "Building GAMEFORGE AI STUDIO with real llama.cpp from ${LLAMA_CPP_DIR}")
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp")
    add_library(gameforge_llama_jni SHARED llama_jni.cpp)
    target_compile_definitions(gameforge_llama_jni PRIVATE GAMEFORGE_HAS_LLAMA_CPP=1)
    target_link_libraries(gameforge_llama_jni PRIVATE llama log android)
else()
    message(WARNING "third_party/llama.cpp not found; building native runtime probe without GGUF inference.")
    add_library(gameforge_llama_jni SHARED llama_jni.cpp)
    target_link_libraries(gameforge_llama_jni PRIVATE log android)
endif()

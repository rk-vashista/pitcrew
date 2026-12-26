# JNI bridge over llama.cpp (vendored as a git submodule in ./llama.cpp).
#
# Modelled on llama.cpp's examples/llama.android: ggml's CPU backend is built as one shared
# library per ARM feature level and the best one for the phone is picked at run time, so a
# single APK runs on every arm64 device from armv8.0 up to SVE2 and SME ones.
cmake_minimum_required(VERSION 3.22.1)
project(pitcrew_llama VERSION 1.0.0 LANGUAGES C CXX)

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "Pitcrew only builds llama.cpp for arm64-v8a, got '${ANDROID_ABI}'")
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Limit native build parallelism. Gradle passes the number of jobs it may use.
if(DEFINED PITCREW_BUILD_JOBS)
    set_property(GLOBAL PROPERTY JOB_POOLS pitcrew_pool=${PITCREW_BUILD_JOBS})
    set(CMAKE_JOB_POOL_COMPILE pitcrew_pool)
    set(CMAKE_JOB_POOL_LINK pitcrew_pool)
endif()

# 16 KB page readiness. Set before add_subdirectory so that every library llama.cpp builds
# (libllama, libggml*, one libggml-cpu-* per variant) gets the flag, not only the bridge.
add_link_options(-Wl,-z,max-page-size=16384)

# Keep the build machine's directories out of the libraries: __FILE__ in ggml's and llama.cpp's asserts and
# logs would otherwise carry them, user name included. Also before add_subdirectory, so it covers every library.
# Where two prefixes match, clang takes the one given last, so they go from general to specific.
get_filename_component(PITCREW_REPO_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../.." ABSOLUTE)
get_filename_component(PITCREW_SDK_DIR "${ANDROID_NDK}/../.." ABSOLUTE)
foreach(mapping
        "$ENV{HOME}=/userdir"
        "${PITCREW_SDK_DIR}=/sdk"
        "${ANDROID_NDK}=/ndk"
        "${PITCREW_REPO_DIR}=/pitcrew"
        "${CMAKE_CURRENT_LIST_DIR}/llama.cpp=/llama.cpp")
    # An unset HOME would give "=/userdir", which matches every path.
    if(NOT mapping MATCHES "^=")
        add_compile_options("-ffile-prefix-map=${mapping}")
    endif()
endforeach()

# The prefix maps do not reach the source locations clang writes into OpenMP's runtime strings. Those are filled
# in only when debug information is on, which the NDK toolchain turns on and the APK strips out again.
add_compile_options(-g0)

# Only the runtime libraries are wanted: no tests, examples, tools, server or `common`.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP      OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL        OFF CACHE BOOL "" FORCE)

# CPU only. GGML_NATIVE=OFF because this is a cross build; the variants below replace it.
set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL       ON  CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON  CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE        OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           ON  CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI     ON  CACHE BOOL "" FORCE)
set(GGML_SYSTEM_ARCH ARM)

add_subdirectory(${CMAKE_CURRENT_LIST_DIR}/llama.cpp llama-build)

add_library(pitcrew_llama SHARED
        pitcrew_llama.cpp
        llama_session.cpp)
target_include_directories(pitcrew_llama PRIVATE ${CMAKE_CURRENT_LIST_DIR})
target_compile_options(pitcrew_llama PRIVATE -Wall -Wextra)
target_link_libraries(pitcrew_llama PRIVATE llama android log)

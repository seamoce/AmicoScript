cmake_minimum_required(VERSION 3.22.1)
project(amico_whisper LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH armv8-a CACHE STRING "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(whisper_source "${CMAKE_CURRENT_SOURCE_DIR}/../../../vendor/whisper.cpp")
add_subdirectory("${whisper_source}" upstream)

function(amico_whisper_jni target source)
    add_library(${target} SHARED ${source})
    # The two static copies of ggml must not resolve symbols across JNI libraries.
    set(exports "${CMAKE_CURRENT_SOURCE_DIR}/whisper.exports")
    target_link_options(${target} PRIVATE "LINKER:--version-script=${exports}")
    set_property(TARGET ${target} APPEND PROPERTY LINK_DEPENDS "${exports}")
endfunction()

amico_whisper_jni(amico_whisper whisper_jni.cpp)
target_link_libraries(amico_whisper PRIVATE whisper)

# Build the same pinned upstream with just the extra dot-product ISA in a separate
# CMake cache. AGP packages the resulting JNI target; nothing links to it at startup.
include(ExternalProject)
set(dot_build "${CMAKE_CURRENT_BINARY_DIR}/whisper-dot")
set(dot_libraries
    "${dot_build}/src/libwhisper.a"
    "${dot_build}/ggml/src/libggml.a"
    "${dot_build}/ggml/src/libggml-cpu.a"
    "${dot_build}/ggml/src/libggml-base.a")
ExternalProject_Add(amico_whisper_dot_upstream
    SOURCE_DIR "${whisper_source}"
    BINARY_DIR "${dot_build}"
    DOWNLOAD_COMMAND ""
    INSTALL_COMMAND ""
    BUILD_COMMAND "${CMAKE_COMMAND}" --build "${dot_build}" --target whisper
    BUILD_ALWAYS TRUE
    BUILD_BYPRODUCTS ${dot_libraries}
    CMAKE_ARGS
        "-DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}"
        "-DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}"
        "-DANDROID_PLATFORM=${ANDROID_PLATFORM}"
        "-DANDROID_ABI=${ANDROID_ABI}"
        "-DANDROID_STL=${ANDROID_STL}"
        "-DCMAKE_BUILD_TYPE=${CMAKE_BUILD_TYPE}"
        "-DCMAKE_CXX_STANDARD=${CMAKE_CXX_STANDARD}"
        -DCMAKE_POSITION_INDEPENDENT_CODE=ON
        -DBUILD_SHARED_LIBS=OFF
        -DWHISPER_BUILD_TESTS=OFF
        -DWHISPER_BUILD_EXAMPLES=OFF
        -DWHISPER_BUILD_SERVER=OFF
        -DGGML_NATIVE=OFF
        -DGGML_OPENMP=OFF
        -DGGML_CPU_ARM_ARCH=armv8-a+dotprod)

amico_whisper_jni(amico_whisper_dot whisper_dot_jni.cpp)
add_dependencies(amico_whisper_dot amico_whisper_dot_upstream)
target_include_directories(amico_whisper_dot PRIVATE "${whisper_source}/include" "${whisper_source}/ggml/include")
target_link_libraries(amico_whisper_dot PRIVATE ${dot_libraries} dl m)

add_library(amico_whisper_caps SHARED whisper_caps_jni.cpp)
target_compile_options(amico_whisper_caps PRIVATE -march=armv8-a)

add_library(amico_speakers SHARED speakers_jni.cpp)
target_include_directories(amico_speakers PRIVATE ../../../vendor/sherpa)
# The pinned AAR already packages the C API and ONNX Runtime. Do not package a second copy.
target_link_libraries(amico_speakers PRIVATE dl)

add_library(amico_cohere SHARED cohere_jni.cpp)
target_include_directories(amico_cohere PRIVATE ../../../vendor/onnxruntime)
# As above: the AAR's own libonnxruntime.so is loaded at run time.
target_link_libraries(amico_cohere PRIVATE dl)

# Built from pinned Rust source by Tools/bootstrap-native.sh.
set(tiny "${CMAKE_CURRENT_SOURCE_DIR}/../../../vendor/tinyasr")
set(tiny_exports "${CMAKE_CURRENT_SOURCE_DIR}/tinyasr.exports")
add_library(amico_tiny SHARED tinyasr_jni.cpp)
target_include_directories(amico_tiny PRIVATE "${tiny}")
target_link_libraries(amico_tiny PRIVATE "${tiny}/libtinyasr.a" z dl m)
target_link_options(amico_tiny PRIVATE "LINKER:--version-script=${tiny_exports}" "LINKER:--gc-sections")
set_property(TARGET amico_tiny APPEND PROPERTY LINK_DEPENDS "${tiny_exports}")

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
add_subdirectory(../../../vendor/whisper.cpp upstream)
add_library(amico_whisper SHARED whisper_jni.cpp)
target_link_libraries(amico_whisper PRIVATE whisper)

add_library(amico_speakers SHARED speakers_jni.cpp)
target_include_directories(amico_speakers PRIVATE ../../../vendor/sherpa)
# The pinned AAR already packages the C API and ONNX Runtime. Do not package a second copy.
target_link_libraries(amico_speakers PRIVATE dl)

add_library(amico_cohere SHARED cohere_jni.cpp)
target_include_directories(amico_cohere PRIVATE ../../../vendor/onnxruntime)
# As above: the AAR's own libonnxruntime.so is loaded at run time.
target_link_libraries(amico_cohere PRIVATE dl)

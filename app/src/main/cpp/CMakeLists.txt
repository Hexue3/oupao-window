cmake_minimum_required(VERSION 3.22.1)
project(oupao_screen_ocr LANGUAGES C CXX)
if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "oupao_screen_ocr vendors CPU-only Android arm64-v8a libraries")
endif()
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(VENDOR "${CMAKE_CURRENT_SOURCE_DIR}/vendor")
foreach(name opencv_core opencv_imgproc)
    add_library(${name} STATIC IMPORTED)
    set_target_properties(${name} PROPERTIES
        IMPORTED_LOCATION "${VENDOR}/opencv/lib/lib${name}.a")
endforeach()
# ONNX Runtime Android runtime (arm64-v8a), packaged from the same Maven artifact.
add_library(onnxruntime SHARED IMPORTED)
set_target_properties(onnxruntime PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/arm64-v8a/libonnxruntime.so")
add_library(oupao_screen_ocr SHARED ocr_jni.cpp)
target_include_directories(oupao_screen_ocr PRIVATE
    "${VENDOR}/opencv/include" "${VENDOR}/onnxruntime/include")
target_compile_options(oupao_screen_ocr PRIVATE -Wall -Wextra -Werror=return-type -fexceptions -frtti)
# OpenCV's static archives may reference the OpenMP runtime; keep the static libomp link.
target_compile_options(oupao_screen_ocr PRIVATE -fopenmp)
target_link_options(oupao_screen_ocr PRIVATE -fopenmp -static-openmp
    "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384" "-Wl,--exclude-libs,ALL")
target_link_libraries(oupao_screen_ocr PRIVATE onnxruntime opencv_imgproc opencv_core
    android jnigraphics log z dl)

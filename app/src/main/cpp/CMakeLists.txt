cmake_minimum_required(VERSION 3.22)
project(franchute_llm)

set(CMAKE_CXX_STANDARD 17)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
# dotprod+fp16 funciona en casi cualquier celular desde 2018 (Snapdragon 845 en adelante).
# i8mm sería más rápido en el Pixel 8 Pro, pero hace fallar celulares más viejos (p. ej. OnePlus con 855/865/888).
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

add_subdirectory(llama.cpp)

add_library(franchute_llm SHARED llm_jni.cpp)
target_compile_options(franchute_llm PRIVATE -Wno-deprecated-declarations)
target_link_libraries(franchute_llm llama android log)

# Oído de fonemas: usa la libonnxruntime.so de sherpa-onnx (misma versión de símbolos, VERS_1.27.1).
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_library(ort SHARED IMPORTED)
    set_target_properties(ort PROPERTIES IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/ort/${ANDROID_ABI}/libonnxruntime.so)
    add_library(franchute_pron SHARED pron_jni.cpp)
    target_include_directories(franchute_pron PRIVATE ort/include)
    target_link_libraries(franchute_pron ort log)
endif()

cmake_minimum_required(VERSION 3.22)
project(subtitle_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# whisper.cpp 설정은 examples/whisper.android를 따른다: 정적 ggml + 하나의 JNI 공유 라이브러리.
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
# whisper.android의 arm64 변형과 같은 ARMv8.2 + FP16. 지원 여부는 Kotlin(CpuFeatures)에서 먼저 확인한다.
set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16" CACHE STRING "" FORCE)

# 디버그 빌드도 -O3: 최적화하지 않은 whisper는 폰에서 쓸 수 없을 만큼 느리다.
add_compile_options(-O3 -ffunction-sections -fdata-sections)

add_subdirectory(whisper.cpp)

add_library(subtitle_whisper SHARED whisper_jni.cpp)
target_link_libraries(subtitle_whisper PRIVATE whisper log android)
target_compile_options(subtitle_whisper PRIVATE -fvisibility=hidden)
target_link_options(subtitle_whisper PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)

# 소리 꺼내기 마지막 방법: 작은 FFmpeg(소리만, LGPL)로 WMA 같은 형식을 푼다.
# FFmpeg 정적 라이브러리는 Gradle의 buildFfmpeg 작업이 ffaudio/build-ffmpeg.sh로 만들어 FFAUDIO_DIR에 둔다.
if(NOT FFAUDIO_DIR)
    message(FATAL_ERROR "FFAUDIO_DIR is not set (run the buildFfmpeg Gradle task)")
endif()
set(FF ${FFAUDIO_DIR}/${ANDROID_ABI})
foreach(lib avformat avcodec swresample avutil)
    add_library(ff_${lib} STATIC IMPORTED)
    set_target_properties(ff_${lib} PROPERTIES IMPORTED_LOCATION ${FF}/lib/lib${lib}.a)
endforeach()
add_library(subtitle_ffaudio SHARED ffaudio/ffaudio.c ffaudio/ffaudio_jni.c)
target_include_directories(subtitle_ffaudio PRIVATE ${FF}/include)
target_link_libraries(subtitle_ffaudio PRIVATE ff_avformat ff_avcodec ff_swresample ff_avutil m)
target_compile_options(subtitle_ffaudio PRIVATE -fvisibility=default)
target_link_options(subtitle_ffaudio PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-Bsymbolic)

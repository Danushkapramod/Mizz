cmake_minimum_required(VERSION 3.22.1)
project(mizz_native_engine LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(MIZZ_PREBUILT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}")
set(MIZZ_PREBUILT_INC "${MIZZ_PREBUILT_DIR}/include")
set(MIZZ_PREBUILT_LIB "${MIZZ_PREBUILT_DIR}/lib")

set(MIZZ_EXTRA_LIBS "")
set(MIZZ_COMPILE_DEFS "")

find_library(AVFORMAT_LIB NAMES avformat PATHS "${MIZZ_PREBUILT_LIB}" NO_DEFAULT_PATH)
find_library(AVCODEC_LIB NAMES avcodec PATHS "${MIZZ_PREBUILT_LIB}" NO_DEFAULT_PATH)
find_library(AVUTIL_LIB NAMES avutil PATHS "${MIZZ_PREBUILT_LIB}" NO_DEFAULT_PATH)
if (AVFORMAT_LIB AND AVCODEC_LIB AND AVUTIL_LIB)
    list(APPEND MIZZ_EXTRA_LIBS ${AVFORMAT_LIB} ${AVCODEC_LIB} ${AVUTIL_LIB})
    list(APPEND MIZZ_COMPILE_DEFS MIZZ_HAS_FFMPEG=1)
else ()
    list(APPEND MIZZ_COMPILE_DEFS MIZZ_HAS_FFMPEG=0)
endif ()

find_library(SOXR_LIB NAMES soxr PATHS "${MIZZ_PREBUILT_LIB}" NO_DEFAULT_PATH)
if (SOXR_LIB)
    list(APPEND MIZZ_EXTRA_LIBS ${SOXR_LIB})
    list(APPEND MIZZ_COMPILE_DEFS MIZZ_HAS_SOXR=1)
else ()
    list(APPEND MIZZ_COMPILE_DEFS MIZZ_HAS_SOXR=0)
endif ()

find_library(USB_LIB NAMES usb1.0 usb-1.0 PATHS "${MIZZ_PREBUILT_LIB}" NO_DEFAULT_PATH)
if (USB_LIB)
    list(APPEND MIZZ_EXTRA_LIBS ${USB_LIB})
    list(APPEND MIZZ_COMPILE_DEFS MIZZ_HAS_LIBUSB=1)
else ()
    list(APPEND MIZZ_COMPILE_DEFS MIZZ_HAS_LIBUSB=0)
endif ()

find_library(LOG_LIB log REQUIRED)
find_library(AAUDIO_LIB aaudio REQUIRED)
find_library(MEDIANDK_LIB mediandk REQUIRED)

# Fast fixed-point native C MP3 encoder (shine) compiled with -O3 for near-instant on-device MP3 downloads
add_library(shine_mp3 STATIC
    third_party/shine/bitstream.c
    third_party/shine/huffman.c
    third_party/shine/l3bitstream.c
    third_party/shine/l3loop.c
    third_party/shine/l3mdct.c
    third_party/shine/l3subband.c
    third_party/shine/layer3.c
    third_party/shine/reservoir.c
    third_party/shine/tables.c
)
target_include_directories(shine_mp3 PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/third_party/shine")
target_compile_options(shine_mp3 PRIVATE -O3 -Wno-everything)

add_library(mizz_audio_engine SHARED
    dsp/DspPipeline64.cpp
    decoders/NativeDecoderChain.cpp
    sinks/AAudioSink.cpp
    sinks/UsbUac2Control.cpp
    engine/MizzNativePlayer.cpp
    jni/NativeEngineJni.cpp
)

target_include_directories(mizz_audio_engine PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
    "${CMAKE_CURRENT_SOURCE_DIR}/dsp"
    "${CMAKE_CURRENT_SOURCE_DIR}/decoders"
    "${CMAKE_CURRENT_SOURCE_DIR}/sinks"
    "${CMAKE_CURRENT_SOURCE_DIR}/engine"
    "${CMAKE_CURRENT_SOURCE_DIR}/third_party/shine"
)

if (EXISTS "${MIZZ_PREBUILT_INC}")
    target_include_directories(mizz_audio_engine PRIVATE "${MIZZ_PREBUILT_INC}")
endif ()

target_compile_definitions(mizz_audio_engine PRIVATE ${MIZZ_COMPILE_DEFS})

target_link_libraries(mizz_audio_engine PRIVATE
    shine_mp3
    ${LOG_LIB}
    ${AAUDIO_LIB}
    ${MEDIANDK_LIB}
    ${MIZZ_EXTRA_LIBS}
)

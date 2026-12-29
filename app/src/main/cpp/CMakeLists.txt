cmake_minimum_required(VERSION 3.22.1)
project(spektrashot_native C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_definitions(-D__ANDROID__ -DANDROID -DSPK_VULKAN_BACKEND=1 -DSPK_ANDROID_SYSTEM_VULKAN=1)

set(SPEKTRALAB_DIR ${CMAKE_CURRENT_SOURCE_DIR}/spektralab)

# Generate imprint fonts
set(imprint_font_dir "${SPEKTRALAB_DIR}/resources_product/fonts")
file(READ "${imprint_font_dir}/LiberationSans-Regular.ttf" imprint_regular HEX)
file(READ "${imprint_font_dir}/LiberationSans-Bold.ttf" imprint_bold HEX)
file(READ "${imprint_font_dir}/DejaVuSansMono-Bold.ttf" imprint_mono_bold HEX)
string(REGEX REPLACE "(..)" "0x\\1," imprint_regular "${imprint_regular}")
string(REGEX REPLACE "(..)" "0x\\1," imprint_bold "${imprint_bold}")
string(REGEX REPLACE "(..)" "0x\\1," imprint_mono_bold "${imprint_mono_bold}")
file(GENERATE OUTPUT "${CMAKE_CURRENT_BINARY_DIR}/generated/spk_imprint_fonts.hpp"
    CONTENT "#pragma once\nnamespace spk::imprint::font_data {\nconst unsigned char regular[] = {${imprint_regular}};\nconst unsigned char bold[] = {${imprint_bold}};\nconst unsigned char mono_bold[] = {${imprint_mono_bold}};\n}\n")
unset(imprint_regular)
unset(imprint_bold)
unset(imprint_mono_bold)

include_directories(
    ${SPEKTRALAB_DIR}
    ${SPEKTRALAB_DIR}/include
    ${SPEKTRALAB_DIR}/core
    ${SPEKTRALAB_DIR}/gpu
    ${SPEKTRALAB_DIR}/io
    ${SPEKTRALAB_DIR}/pipeline
    ${SPEKTRALAB_DIR}/third_party/volk
    ${SPEKTRALAB_DIR}/third_party
    ${SPEKTRALAB_DIR}/jni
    ${CMAKE_CURRENT_BINARY_DIR}/generated
    ${CMAKE_CURRENT_SOURCE_DIR}/libjpeg-turbo/src
    ${CMAKE_CURRENT_BINARY_DIR}/libjpeg-turbo
)

# Build libjpeg-turbo statically
set(ENABLE_SHARED OFF CACHE BOOL "Disable shared libjpeg" FORCE)
set(ENABLE_STATIC ON CACHE BOOL "Enable static libjpeg" FORCE)
set(WITH_TURBOJPEG OFF CACHE BOOL "Disable TurboJPEG" FORCE)
set(WITH_TOOLS OFF CACHE BOOL "Disable tools" FORCE)
set(WITH_TESTS OFF CACHE BOOL "Disable tests" FORCE)
add_subdirectory(libjpeg-turbo)

# Build vendored LibRaw 0.22.3 statically (LGPL-2.1 / CDDL-1.0).
# Licenses: third_party/libraw/LICENSE.LGPL, LICENSE.CDDL, COPYRIGHT.
set(LIBRAW_DIR ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libraw)
file(GLOB LIBRAW_SOURCES CONFIGURE_DEPENDS
    ${LIBRAW_DIR}/src/*.cpp
    ${LIBRAW_DIR}/src/decoders/*.cpp
    ${LIBRAW_DIR}/src/decompressors/*.cpp
    ${LIBRAW_DIR}/src/demosaic/*.cpp
    ${LIBRAW_DIR}/src/integration/*.cpp
    ${LIBRAW_DIR}/src/metadata/*.cpp
    ${LIBRAW_DIR}/src/postprocessing/*.cpp
    ${LIBRAW_DIR}/src/preprocessing/*.cpp
    ${LIBRAW_DIR}/src/tables/*.cpp
    ${LIBRAW_DIR}/src/utils/*.cpp
    ${LIBRAW_DIR}/src/write/*.cpp
    ${LIBRAW_DIR}/src/x3f/*.cpp
)
add_library(libraw STATIC ${LIBRAW_SOURCES})
target_include_directories(libraw PUBLIC ${LIBRAW_DIR})
target_compile_definitions(libraw PRIVATE LIBRAW_NOTHREADS)
target_compile_options(libraw PRIVATE -w)

set(SPEKTRALAB_CORE_SOURCES
    ${SPEKTRALAB_DIR}/core/blob.cpp
    ${SPEKTRALAB_DIR}/core/cam16.cpp
    ${SPEKTRALAB_DIR}/core/colour.cpp
    ${SPEKTRALAB_DIR}/core/curves.cpp
    ${SPEKTRALAB_DIR}/core/digital_intermediate.cpp
    ${SPEKTRALAB_DIR}/core/hanatos.cpp
    ${SPEKTRALAB_DIR}/core/json.cpp
    ${SPEKTRALAB_DIR}/core/latitude_fit.cpp
    ${SPEKTRALAB_DIR}/core/numeric.cpp
    ${SPEKTRALAB_DIR}/core/params.cpp
    ${SPEKTRALAB_DIR}/core/print_lut.cpp
    ${SPEKTRALAB_DIR}/core/printing.cpp
    ${SPEKTRALAB_DIR}/core/profile.cpp
    ${SPEKTRALAB_DIR}/core/setup_cache.cpp
    ${SPEKTRALAB_DIR}/core/spectral.cpp
)

set(SPEKTRALAB_PIPELINE_SOURCES
    ${SPEKTRALAB_DIR}/pipeline/blur.cpp
    ${SPEKTRALAB_DIR}/pipeline/engine.cpp
    ${SPEKTRALAB_DIR}/pipeline/imprint_raster.cpp
    ${SPEKTRALAB_DIR}/pipeline/overscan.cpp
    ${SPEKTRALAB_DIR}/pipeline/pipeline.cpp
    ${SPEKTRALAB_DIR}/pipeline/scene_latitude.cpp
    ${SPEKTRALAB_DIR}/pipeline/view_process.cpp
    ${SPEKTRALAB_DIR}/pipeline/windows_unported.cpp
)

set(SPEKTRALAB_GPU_SOURCES
    ${SPEKTRALAB_DIR}/gpu/vulkan_gpu.cpp
    ${SPEKTRALAB_DIR}/third_party/volk/volk.c
)

set(SPEKTRALAB_IO_SOURCES
    ${SPEKTRALAB_DIR}/io/image_writer.cpp
    ${SPEKTRALAB_DIR}/jni/spektralab_jni.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/spektrashot_raw_ingress.cpp
)

add_library(spektrafilm_engine SHARED
    ${SPEKTRALAB_CORE_SOURCES}
    ${SPEKTRALAB_PIPELINE_SOURCES}
    ${SPEKTRALAB_GPU_SOURCES}
    ${SPEKTRALAB_IO_SOURCES}
)

target_compile_definitions(spektrafilm_engine PRIVATE SPEKTRASHOT_HAVE_LIBRAW=1)

target_link_libraries(spektrafilm_engine
    PRIVATE
    libraw
    jpeg-static
    log
    android
    jnigraphics
    m
    dl
)

target_link_options(spektrafilm_engine PRIVATE "-Wl,-z,max-page-size=16384")

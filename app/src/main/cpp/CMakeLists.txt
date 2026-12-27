cmake_minimum_required(VERSION 3.22.1)
project("lolive_native")

add_library(
    lolive_native
    SHARED
    native_endpoints.cpp
)

target_link_options(lolive_native PRIVATE "-Wl,-z,max-page-size=16384")

# 使用与现有 AAR 相同的 3.2.0 源码，避免打包仅支持 4 KB 的预编译库。
set(rtmp_archive "${CMAKE_CURRENT_SOURCE_DIR}/rtmp-client-3.2.0.tar.gz")
set(rtmp_dir "${CMAKE_CURRENT_BINARY_DIR}/antmedia")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${rtmp_archive}")
file(ARCHIVE_EXTRACT INPUT "${rtmp_archive}" DESTINATION "${rtmp_dir}")
add_subdirectory("${rtmp_dir}/rtmp-client" rtmp-build)
# 上游 xiecc_rtmp.c 使用 memcpy 但未显式引入声明。
target_compile_options(rtmp-jni PRIVATE -include string.h)
target_link_options(rtmp-jni PRIVATE "-Wl,-z,max-page-size=16384")

# The app's native library: a JNI bridge over FreeRDP's client library.
# FreeRDP and BoringSSL are built from the pinned submodules by scripts/build-native-deps.sh
# (Gradle runs it before this project is configured) and found here as CMake packages.
cmake_minimum_required(VERSION 3.22)
project(ponte C)

set(DEPS "${PONTE_DEPS_DIR}/${ANDROID_ABI}")
set(WinPR_DIR "${DEPS}/lib/cmake/WinPR3")
set(FreeRDP_DIR "${DEPS}/lib/cmake/FreeRDP3")
set(FreeRDP-Client_DIR "${DEPS}/lib/cmake/FreeRDP-Client3")
list(APPEND CMAKE_MODULE_PATH "${PONTE_FREERDP_DIR}/cmake")

find_package(AAudio REQUIRED)
find_package(WinPR REQUIRED CONFIG)
find_package(FreeRDP REQUIRED CONFIG)
find_package(FreeRDP-Client REQUIRED CONFIG)

add_library(ponte SHARED
  ponte_jni.c
  ponte_session.c
  ponte_render.c
  ponte_pointer.c
  ponte_display.c
  ponte_clipboard.c
  ponte_drive.c
)

target_compile_options(ponte PRIVATE -Wall -Wextra -Wno-unused-parameter -fvisibility=hidden)
target_link_libraries(ponte PRIVATE
  freerdp-client winpr freerdp
  android log mediandk jnigraphics
)
# BoringSSL is C++; link with the C++ driver so libc++ comes along.
set_target_properties(ponte PROPERTIES LINKER_LANGUAGE CXX)
enable_language(CXX)
target_link_options(ponte PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)

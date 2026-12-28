cmake_minimum_required(VERSION 3.13)
project(frostkeys_bergamot C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(BERGAMOT_SRC "" CACHE PATH "Path to a checkout of browsermt/bergamot-translator (commit 9271618)")
if(NOT BERGAMOT_SRC OR NOT EXISTS "${BERGAMOT_SRC}/CMakeLists.txt")
  message(FATAL_ERROR "Pass -DBERGAMOT_SRC=/path/to/bergamot-translator")
endif()

# CPU-only inference; no CUDA/MKL/NCCL/FBGEMM. USE_INTGEMM stays OFF: on ARM
# the int8 backend is Ruy, and the x86 intgemm kernels never compile here.
set(COMPILE_CPU ON CACHE BOOL "" FORCE)
set(COMPILE_CUDA OFF CACHE BOOL "" FORCE)
set(COMPILE_EXAMPLES OFF CACHE BOOL "" FORCE)
set(COMPILE_SERVER OFF CACHE BOOL "" FORCE)
set(COMPILE_TESTS OFF CACHE BOOL "" FORCE)
set(COMPILE_WASM OFF CACHE BOOL "" FORCE)
set(COMPILE_PYTHON OFF CACHE BOOL "" FORCE)
set(USE_MKL OFF CACHE BOOL "" FORCE)
set(USE_NCCL OFF CACHE BOOL "" FORCE)
set(USE_INTGEMM OFF CACHE BOOL "" FORCE)
set(USE_FBGEMM OFF CACHE BOOL "" FORCE)
set(USE_CUDNN OFF CACHE BOOL "" FORCE)
set(USE_MPI OFF CACHE BOOL "" FORCE)
set(USE_DOXYGEN OFF CACHE BOOL "" FORCE)

# marian's BUILD_ARCH=native runs FindSSE, which reports SSE2 on aarch64 and
# then injects -msse2/-march=native into the global flags. An explicit arch
# takes the guarded branch where INTRINSICS stays empty on non-x86.
set(BUILD_ARCH armv8-a CACHE STRING "" FORCE)

# ssplit's internal-PCRE2 path drives an ExternalProject that cannot inherit
# CMAKE_POLICY_VERSION_MINIMUM, so CMake 4.x refuses it. PCRE2 10.39 is built
# once out of tree as a static archive instead: linking it in keeps
# libpcre2-8.so off the dynamic dependency list. Build it with:
#   cmake -S <ssplit>/src/3rd-party/pcre2-10.39 -B build-pcre2 -G Ninja \
#     -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
#     -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DPCRE2_SUPPORT_JIT=ON \
#     -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_INSTALL_PREFIX=<prefix>
set(PCRE2_INSTALL_PREFIX "$ENV{HOME}/.cache/bergamot-work/pcre2-install" CACHE PATH
    "Static PCRE2 10.39 install prefix")
if(NOT EXISTS "${PCRE2_INSTALL_PREFIX}/lib/libpcre2-8.a")
  message(FATAL_ERROR "Static PCRE2 not found at ${PCRE2_INSTALL_PREFIX}/lib/libpcre2-8.a")
endif()
set(SSPLIT_USE_INTERNAL_PCRE2 OFF CACHE BOOL "" FORCE)
set(PCRE2_LIBRARIES "${PCRE2_INSTALL_PREFIX}/lib/libpcre2-8.a" CACHE FILEPATH "" FORCE)
set(PCRE2_INCLUDE_DIRS "${PCRE2_INSTALL_PREFIX}/include" CACHE PATH "" FORCE)

# pathie-cpp's convert_encodings() calls iconv(), which bionic does not export
# before API 28 (minSdk here is 24) and which Termux resolves with its own
# libiconv.so -- neither may appear in an APK. Android filenames are UTF-8, so
# the conversion is a no-op by contract; with this define the call sites vanish
# and the iconv-referencing section is garbage-collected at link time.
add_compile_definitions(PATHIE_ASSUME_UTF8_ON_UNIX)
add_compile_options(-ffunction-sections -fdata-sections)
add_link_options(-Wl,--gc-sections)

add_subdirectory(${BERGAMOT_SRC} ${CMAKE_BINARY_DIR}/bergamot)

add_library(bergamot_bridge SHARED bridge.cpp engine.cpp)
target_include_directories(bergamot_bridge PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}
  "${BERGAMOT_SRC}/3rd_party/marian-dev/src/3rd_party/sentencepiece/src")
target_link_libraries(bergamot_bridge PRIVATE bergamot-translator log)

target_compile_options(bergamot_bridge PRIVATE -fvisibility=hidden -fvisibility-inlines-hidden)
target_link_options(bergamot_bridge PRIVATE
  "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/version.script"
  -Wl,--exclude-libs,ALL
  -Wl,--build-id=none)

# Standalone on-device check (no APK needed). Not installed into jniLibs.
# Fast layout regression test; does not depend on Marian or Android JNI.
add_executable(bergamot_config_test model_config_test.cpp)

add_executable(bergamot_smoke smoke_test.cpp engine.cpp)
target_include_directories(bergamot_smoke PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(bergamot_smoke PRIVATE bergamot-translator log)

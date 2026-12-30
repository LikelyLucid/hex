cmake_minimum_required(VERSION 3.22)
project(hexspeech LANGUAGES C CXX)

include(FetchContent)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "Link Whisper and ggml into the JNI library" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "")
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "")
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "")
set(GGML_NATIVE OFF CACHE BOOL "")
set(GGML_OPENMP OFF CACHE BOOL "")
set(GGML_LLAMAFILE OFF CACHE BOOL "")
set(GGML_CPU_ARM_ARCH armv8-a CACHE STRING "")
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# Interactive decoding needs optimized kernels even in the debuggable APK.
add_compile_options($<$<CONFIG:Debug>:-O2>)
# Only the JNI entry points (JNIEXPORT) are exported; unused code, such as ggml's backend loader, is dropped.
set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)
add_compile_options(-fvisibility=hidden -ffunction-sections -fdata-sections)
# A keyboard's process should not carry code that forks, executes programs, sets a ptracer or loads shared objects from
# a path: the patch keeps ggml_abort's backtrace in process (stock ggml forks gdb or lldb). A bump it no longer fits fails.
# whisper-state-timings.patch reads a decode's encoder and decoder time from its own state, and whisper-threadpool.patch
# lets a decode's state run on a thread pool kept with the model, which dictation keeps and Labs › Diagnostics compares.
# whisper-language-choice.patch lets Labs › Automatic listens for the language pick a decode's language among a few, from
# the first window the decode encodes anyway.
find_program(PATCH_EXECUTABLE patch REQUIRED)
FetchContent_Declare(whisper_cpp
    URL https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/d1be6fde11ac6e0407606b4e42fe72d34add8037
    URL_HASH SHA256=645445da884df6dbd52b30f82d7be7c01d1767c938714e477e786b88d529e9f4
    TLS_VERIFY ON
    PATCH_COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/ggml-no-debugger.patch
          COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/whisper-state-timings.patch
          COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/whisper-threadpool.patch
          COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/whisper-language-choice.patch)
FetchContent_MakeAvailable(whisper_cpp)
if(ANDROID_ABI STREQUAL "x86_64")
    # The software (TCG) x86_64 emulator is a test-only target; keep whisper.cpp/ggml scalar there so compiler
    # vectorization does not trip its memory access checks under TCG. Phones (arm64-v8a) keep the full kernels.
    foreach(TINY_AVX_TARGET whisper ggml ggml-base ggml-cpu)
        if(TARGET ${TINY_AVX_TARGET})
            target_compile_options(${TINY_AVX_TARGET} PRIVATE -fno-vectorize -fno-slp-vectorize -fno-unroll-loops)
        endif()
    endforeach()
endif()

add_library(hexspeech SHARED hexspeech.cpp)
target_compile_features(hexspeech PRIVATE cxx_std_17)
target_link_libraries(hexspeech PRIVATE whisper android log)
target_link_options(hexspeech PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
add_custom_command(TARGET hexspeech POST_BUILD VERBATIM
    COMMAND ${CMAKE_COMMAND} -DNM=${CMAKE_NM} -DLIB=$<TARGET_FILE:hexspeech> -P ${CMAKE_CURRENT_LIST_DIR}/check-imports.cmake)

# Faster English dictation (Labs): transcribe.cpp at the commit desktop Hex pins, in a library of its own,
# libhexenglish.so, loaded only when that switch is on. It vendors its own ggml, which builds whisper.cpp's targets'
# names, so it is a separate CMake build. The same patch keeps ggml_abort in process, and a second one leaves only
# Parakeet in transcribe.cpp's model registry, so the linker drops the other families. Either failing to apply fails
# the build.
include(ExternalProject)
set(HEXENGLISH_FLAGS "-fvisibility=hidden -ffunction-sections -fdata-sections")
ExternalProject_Add(transcribe_cpp
    URL https://codeload.github.com/anomalyco/transcribe.cpp/tar.gz/60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19
    URL_HASH SHA256=45dbe23f9d061ba9182ff93770c61fa608cd53c8f3b6503c4efca1c9fd1045f6
    TLS_VERIFY ON
    DOWNLOAD_EXTRACT_TIMESTAMP ON
    PATCH_COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/ggml-no-debugger.patch
        COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/transcribe-parakeet-only.patch
    CMAKE_ARGS -DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE} -DANDROID_ABI=${ANDROID_ABI}
        -DANDROID_PLATFORM=${ANDROID_PLATFORM} -DANDROID_STL=${ANDROID_STL}
        -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=${ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES}
        -DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM} -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON
        "-DCMAKE_C_FLAGS=${HEXENGLISH_FLAGS}" "-DCMAKE_CXX_FLAGS=${HEXENGLISH_FLAGS} -fvisibility-inlines-hidden"
        -DTRANSCRIBE_BUILD_TESTS=OFF -DTRANSCRIBE_BUILD_EXAMPLES=OFF -DTRANSCRIBE_BUILD_TOOLS=OFF -DTRANSCRIBE_METAL=OFF
        -DTRANSCRIBE_VULKAN=OFF -DTRANSCRIBE_USE_SYSTEM_BLAS=OFF -DTRANSCRIBE_USE_OPENMP=OFF -DTRANSCRIBE_BUILD_SHARED=OFF
        -DTRANSCRIBE_GGML_BACKEND_DL=OFF -DTRANSCRIBE_INSTALL=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF
        -DGGML_CPU_ARM_ARCH=armv8-a
    INSTALL_COMMAND ""
    BUILD_BYPRODUCTS <BINARY_DIR>/src/libtranscribe.a <BINARY_DIR>/ggml/src/libggml.a
        <BINARY_DIR>/ggml/src/libggml-cpu.a <BINARY_DIR>/ggml/src/libggml-base.a)
ExternalProject_Get_Property(transcribe_cpp SOURCE_DIR BINARY_DIR)
add_library(hexenglish SHARED hexenglish.cpp)
add_dependencies(hexenglish transcribe_cpp)
target_compile_features(hexenglish PRIVATE cxx_std_17)
target_include_directories(hexenglish PRIVATE ${SOURCE_DIR}/include)
target_link_libraries(hexenglish PRIVATE -Wl,--start-group ${BINARY_DIR}/src/libtranscribe.a ${BINARY_DIR}/ggml/src/libggml.a
    ${BINARY_DIR}/ggml/src/libggml-cpu.a ${BINARY_DIR}/ggml/src/libggml-base.a -Wl,--end-group android log)
target_link_options(hexenglish PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
add_custom_command(TARGET hexenglish POST_BUILD VERBATIM
    COMMAND ${CMAKE_COMMAND} -DNM=${CMAKE_NM} -DLIB=$<TARGET_FILE:hexenglish> -P ${CMAKE_CURRENT_LIST_DIR}/check-imports.cmake)

# TinyASR (standard speech model), pinned at https://github.com/dkaraush/tinyasr commit
# c2e03f26442ab2e4b9e14c3919a85eede2f86d84. Its source is vendored below app/src/main/cpp/tinyasr because the
# upstream tarball also carries 1.3 GB of model files that are downloaded on demand instead. It has no dependencies
# and no build.rs; the C API builds its static library with Cargo for arm64-v8a (phones) and x86_64 (emulator only).
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(TINYASR_RUST_TARGET "aarch64-linux-android")
    set(TINYASR_RUST_CC_ENV "CC_aarch64_linux_android=${CMAKE_C_COMPILER}")
    set(TINYASR_RUST_AR_ENV "AR_aarch64_linux_android=${CMAKE_AR}")
    set(TINYASR_RUST_LINKER_ENV "CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=${CMAKE_C_COMPILER}")
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(TINYASR_RUST_TARGET "x86_64-linux-android")
    set(TINYASR_RUST_CC_ENV "CC_x86_64_linux_android=${CMAKE_C_COMPILER}")
    set(TINYASR_RUST_AR_ENV "AR_x86_64_linux_android=${CMAKE_AR}")
    set(TINYASR_RUST_LINKER_ENV "CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=${CMAKE_C_COMPILER}")
else()
    message(FATAL_ERROR "TinyASR is built for arm64-v8a and x86_64 only, not ${ANDROID_ABI}")
endif()
find_program(CARGO_EXECUTABLE NAMES cargo HINTS "$ENV{HOME}/.cargo/bin" "$ENV{CARGO_HOME}/bin" REQUIRED)
set(TINYASR_WORK "${CMAKE_CURRENT_BINARY_DIR}/tinyasr-work")
set(TINYASR_LIB "${TINYASR_WORK}/target/${TINYASR_RUST_TARGET}/release/libtinyasr.a")
file(GLOB_RECURSE TINYASR_SOURCES CONFIGURE_DEPENDS "${CMAKE_CURRENT_LIST_DIR}/tinyasr/src/*.rs"
    "${CMAKE_CURRENT_LIST_DIR}/tinyasr/Cargo.toml")
add_custom_command(
    OUTPUT "${TINYASR_LIB}"
    COMMAND ${CMAKE_COMMAND} -E rm -rf "${TINYASR_WORK}/src"
    COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_LIST_DIR}/tinyasr" "${TINYASR_WORK}/src"
    COMMAND ${CMAKE_COMMAND} -E env ${TINYASR_RUST_CC_ENV} ${TINYASR_RUST_AR_ENV} ${TINYASR_RUST_LINKER_ENV}
        CARGO_BUILD_JOBS=2 "${CARGO_EXECUTABLE}" build --release --offline --features c-api
        --target "${TINYASR_RUST_TARGET}" --target-dir "${TINYASR_WORK}/target"
        --manifest-path "${TINYASR_WORK}/src/Cargo.toml"
    DEPENDS ${TINYASR_SOURCES}
    COMMENT "Building tinyasr ${TINYASR_RUST_TARGET} static library"
    VERBATIM)
add_custom_target(tinyasr_build DEPENDS "${TINYASR_LIB}")

add_library(hextinyasr SHARED hextinyasr.cpp)
add_dependencies(hextinyasr tinyasr_build)
target_compile_features(hextinyasr PRIVATE cxx_std_17)
target_include_directories(hextinyasr PRIVATE ${CMAKE_CURRENT_LIST_DIR}/tinyasr/include)
target_link_libraries(hextinyasr PRIVATE "${TINYASR_LIB}" android log)
target_link_options(hextinyasr PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
add_custom_command(TARGET hextinyasr POST_BUILD VERBATIM
    COMMAND ${CMAKE_COMMAND} -DNM=${CMAKE_NM} -DLIB=$<TARGET_FILE:hextinyasr> -P ${CMAKE_CURRENT_LIST_DIR}/check-imports.cmake)

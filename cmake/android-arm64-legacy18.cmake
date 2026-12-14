# 交叉编译工具链（LLVM 18 / libc++18）
# 用途：给 LeviLauncher 1.7.1 / 1.7.2 等 preloader 用 LLVM 18 编译的启动器出包。
#
# 与 android-arm64.cmake 的唯一差别是 libc++ 的头文件和静态库路径：
#   主工具链：/opt/libcxx19/usr  (_LIBCPP_VERSION 190000)
#   本工具链：/opt/libcxx18/usr  (_LIBCPP_VERSION 180000)
# 其余（NDK r27c sysroot、clang 18、lld、API 24）完全一致。
#
# 为什么需要两份：
#   二进制里的 libc++ ABI tag 由头文件宏 _LIBCPP_VERSION 决定。
#   ne190000 的 .so 在 LLVM 18 的 preloader 里 dlopen 能过，但
#   调用生命周期会 blr 到空地址（符号版本对不上）。
#   反之 ne180000 的 .so 在 LLVM 19 的 preloader 里同样不成立。
#   所以两个 ABI 必须分别编译、分别分发。
#
# 头文件来源：NDK r27c 自带 libc++，其 __config 里是 180000。
# 之所以要拷到 /opt/libcxx18 而不是直接用 NDK 路径：
#   /sdcard 走 FUSE，每个编译单元读头都变成一次挂载调用，
#   实测会把单文件编译拖到 75 秒（拷到 /opt 后全量编译 26 分钟）。

# 交叉编译工具链：在 aarch64 Linux(proot) 上用系统 clang 18 + NDK r27c 的 sysroot 编译 Android arm64-v8a
set(NDK_ROOT "/sdcard/开发/android-ndk-r27c-linux/android-ndk-r27c")
set(NDK_HOST "${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64")
set(ANDROID_SYSROOT "${NDK_HOST}/sysroot")
set(ANDROID_API 24)
set(ANDROID_TARGET "aarch64-linux-android${ANDROID_API}")
set(CLANG_RESOURCE_DIR "${NDK_HOST}/lib/clang/18")
set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR aarch64)
set(CMAKE_SYSROOT ${ANDROID_SYSROOT})
set(CMAKE_C_COMPILER /usr/bin/clang)
set(CMAKE_CXX_COMPILER /usr/bin/clang++)
set(CMAKE_AR /usr/bin/llvm-ar)
set(CMAKE_RANLIB /usr/bin/llvm-ranlib)
set(CMAKE_STRIP /usr/bin/llvm-strip)
set(CMAKE_C_COMPILER_TARGET ${ANDROID_TARGET})
set(CMAKE_CXX_COMPILER_TARGET ${ANDROID_TARGET})
set(CMAKE_C_FLAGS_INIT "-resource-dir=${CLANG_RESOURCE_DIR} -rtlib=compiler-rt")

set(LIBCXX18_ROOT "/opt/libcxx18/usr")
set(CMAKE_CXX_FLAGS_INIT "-resource-dir=${CLANG_RESOURCE_DIR} -rtlib=compiler-rt -stdlib=libc++ -nostdinc++ -isystem ${LIBCXX18_ROOT}/include/c++/v1")

# 主工具链在 CMakeLists.txt 里硬编码了 /opt/libcxx19 的静态库路径。
# 这里先声明，CMakeLists 那边已改成 if(NOT DEFINED) 保护，不会被覆盖。
set(ANDROID_SYSROOT_LIB "${LIBCXX18_ROOT}/lib/aarch64-linux-android")

set(CMAKE_EXE_LINKER_FLAGS_INIT "-fuse-ld=lld")
set(CMAKE_SHARED_LINKER_FLAGS_INIT "-fuse-ld=lld")
set(CMAKE_MODULE_LINKER_FLAGS_INIT "-fuse-ld=lld")
set(CMAKE_FIND_ROOT_PATH ${ANDROID_SYSROOT})
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_PACKAGE ONLY)
#!/system/bin/sh
# 一键构建：在 aarch64 proot 环境下交叉编译出 Android arm64-v8a 的 .so
set -u

PROJ="/storage/emulated/0/沉静式音乐模组开发/musicmod"
cd "$PROJ" || exit 1

cmake -S . -B build -G Ninja \
    -DCMAKE_MAKE_PROGRAM=/usr/bin/ninja \
    -DCMAKE_TOOLCHAIN_FILE=cmake/android-arm64.cmake || exit 1

cmake --build build -j2 || exit 1

# 打包 runtime.zip（只装酷狗服务库，STORED 不压缩）。
# 模组运行时把它解压到应用私有 cache 并 chmod 0500 再 dlopen。
# 必须用 STORED：解压端只实现了 store 解析，不做 inflate，省掉 zlib。
echo "=== 打包 runtime.zip ==="
mkdir -p build/final
python3 "$PROJ/../tools/pack_runtime.py" \
    embed/libkugou_server.so build/final/runtime.zip || exit 1

# 主 so 保持 cmake 原样，一个字节都不追加。
cp -f build/libmusicmod.so build/final/libmusicmod.so

echo "=== 构建产物 ==="
ls -lh build/final/libmusicmod.so build/final/runtime.zip
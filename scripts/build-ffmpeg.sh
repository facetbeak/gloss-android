#!/usr/bin/env bash
# Recreate Gloss's WSL build using a clean FFmpeg 7.1 source tree.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
src=$(cd "${1:?Pass the unpacked FFmpeg 7.1 directory}" && pwd)
profile=${2:-original}
ndk=${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Linux NDK directory}
work=$(mktemp -d /tmp/gloss-ffmpeg.XXXXXXXX)
echo "Build directory: $work"
# FFmpeg embeds configure arguments. Keep private NDK paths out of them.
ln -s "$ndk" "$work/ndk"
tools="$work/ndk/toolchains/llvm/prebuilt/linux-x86_64"
bin="$tools/bin"
[[ $(cat "$src/RELEASE") == 7.1 ]] || { echo 'Expected FFmpeg 7.1' >&2; exit 1; }

case "$profile" in
    original)
        api=30
        cflags=-march=armv8-a+dotprod
        ldflags=-Wl,--gc-sections
        ;;
    portable)
        api=24
        cflags=-march=armv8-a
        ldflags=-Wl,--gc-sections,-z,max-page-size=16384,-z,common-page-size=16384
        ;;
    *) echo 'Choose original or portable' >&2; exit 1 ;;
esac
cc="$bin/aarch64-linux-android${api}-clang"
[[ -x "$cc" ]] || { echo "Missing compiler: $cc" >&2; exit 1; }

# Use a fresh build directory instead of cleaning the caller's source tree.
cpp=${FFMPEG_INSTALL_DIR:-"$root/app/src/main/cpp"}
mkdir -p "$cpp"
cpp=$(cd "$cpp" && pwd)
cd "$work"
"$src/configure" --prefix="$work/dist" --target-os=android --arch=aarch64 \
    --cc="$cc" --cxx="$cc++" --ar="$bin/llvm-ar" --as="$cc" --nm="$bin/llvm-nm" \
    --ranlib="$bin/llvm-ranlib" --strip="$bin/llvm-strip" --enable-cross-compile \
    --cross-prefix="$bin/aarch64-linux-android-" --sysroot="$tools/sysroot" \
    --extra-cflags="$cflags" --extra-ldflags="$ldflags" \
    --enable-shared --disable-static --disable-doc --disable-ffmpeg --disable-ffplay \
    --disable-ffprobe --disable-avdevice --disable-postproc --disable-debug --disable-symver \
    --disable-everything --enable-demuxer=mov,matroska,avi --enable-muxer=wav \
    --enable-decoder='aac*,mp3*,opus*,pcm*' --enable-filter=aresample --enable-protocol=file
make -j"${JOBS:-$(nproc)}"
make install
"$bin/llvm-strip" "$work"/dist/lib/*.so

# CMake links only these four libraries. Leave avfilter and swscale in dist.
dest="$cpp/libs/arm64-v8a"
mkdir -p "$cpp/include" "$dest"
for name in avformat avcodec avutil swresample; do
    cp -R "$work/dist/include/lib$name" "$cpp/include/"
    cp -L "$work/dist/lib/lib$name.so" "$dest/"
done
echo "Installed $profile in $dest. See $work/ffbuild/config.log for details."

#!/bin/sh
# Spike G: builds OpenCV 4.12.0 with only the core and imgproc modules, as static libraries, for the four
# Android CPU types (and the Mac, for the desktop harness, which also needs imgcodecs to read JPEGs).
# Output: third_party/opencv/<abi>/{lib,include} (git-ignored). Needs the NDK below, cmake and ninja.
#   sh tools/spike/build_opencv.sh [abi ...]      default: arm64-v8a armeabi-v7a x86_64 x86 host
set -e
cd "$(dirname "$0")/../.."
ROOT=$PWD
V=4.12.0
NDK=${NDK:-/opt/homebrew/share/android-commandlinetools/ndk/30.0.16248370}
WORK=$ROOT/third_party/opencv/work
mkdir -p "$WORK"
[ -d "$WORK/opencv-$V" ] || (cd "$WORK" && curl -sL "https://github.com/opencv/opencv/archive/refs/tags/$V.tar.gz" | tar xz)
COMMON="-DCMAKE_BUILD_TYPE=MinSizeRel -DBUILD_SHARED_LIBS=OFF -DBUILD_TESTS=OFF -DBUILD_PERF_TESTS=OFF \
 -DBUILD_EXAMPLES=OFF -DBUILD_DOCS=OFF -DBUILD_JAVA=OFF -DBUILD_opencv_java=OFF -DBUILD_opencv_python3=OFF \
 -DBUILD_ANDROID_PROJECTS=OFF -DBUILD_ANDROID_EXAMPLES=OFF -DWITH_OPENCL=OFF -DWITH_IPP=OFF -DWITH_ITT=OFF \
 -DWITH_EIGEN=OFF -DWITH_TBB=OFF -DWITH_OPENEXR=OFF -DWITH_TIFF=OFF -DWITH_WEBP=OFF -DWITH_OPENJPEG=OFF \
 -DWITH_JASPER=OFF -DWITH_PNG=OFF -DWITH_AVIF=OFF -DWITH_IMGCODEC_HDR=OFF -DWITH_IMGCODEC_SUNRASTER=OFF \
 -DWITH_IMGCODEC_PXM=OFF -DWITH_IMGCODEC_PFM=OFF -DWITH_FFMPEG=OFF -DWITH_GSTREAMER=OFF -DWITH_PROTOBUF=OFF"
SECTIONS="-ffunction-sections -fdata-sections"
for abi in ${@:-arm64-v8a armeabi-v7a x86_64 x86 host}; do
  OUT=$ROOT/third_party/opencv/$abi
  if [ "$abi" = host ]; then
    cmake -S "$WORK/opencv-$V" -B "$WORK/build-$abi" -G Ninja $COMMON "-DCMAKE_C_FLAGS=$SECTIONS" "-DCMAKE_CXX_FLAGS=$SECTIONS" -DBUILD_LIST=core,imgproc,imgcodecs \
      -DBUILD_JPEG=ON -DWITH_JPEG=ON -DCMAKE_INSTALL_PREFIX="$OUT" > "$WORK/cfg-$abi.log"
  else
    cmake -S "$WORK/opencv-$V" -B "$WORK/build-$abi" -G Ninja $COMMON "-DCMAKE_C_FLAGS=$SECTIONS" "-DCMAKE_CXX_FLAGS=$SECTIONS" -DBUILD_LIST=core,imgproc -DWITH_JPEG=OFF \
      -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=$abi \
      -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DCMAKE_INSTALL_PREFIX="$OUT" > "$WORK/cfg-$abi.log"
  fi
  ninja -C "$WORK/build-$abi" install > "$WORK/build-$abi.log"
  echo "$abi: $(find "$OUT" -name '*.a' | wc -l | tr -d ' ') static libraries in $OUT"
done

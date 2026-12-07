# Spike G: libfolioscan.so, the scanner (scan.cpp) with OpenCV core + imgproc linked in statically.
cmake_minimum_required(VERSION 3.22)
project(folioscan CXX)
set(OCV ${OPENCV_ROOT}/${ANDROID_ABI}/sdk/native)
add_library(folioscan SHARED scan.cpp scan_jni.cpp)
target_include_directories(folioscan PRIVATE ${OCV}/jni/include)
target_compile_options(folioscan PRIVATE -O2 -ffunction-sections -fdata-sections -fvisibility=hidden)
file(GLOB OCV_3RD ${OCV}/3rdparty/libs/${ANDROID_ABI}/*.a)
target_link_libraries(folioscan
    -Wl,--start-group ${OCV}/staticlibs/${ANDROID_ABI}/libopencv_imgproc.a ${OCV}/staticlibs/${ANDROID_ABI}/libopencv_core.a ${OCV_3RD} -Wl,--end-group
    jnigraphics log z)
target_link_options(folioscan PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -s)

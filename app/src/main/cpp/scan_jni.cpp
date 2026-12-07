// Spike G: JNI glue between ScanNative.kt and scan.cpp.
#include <jni.h>
#include <android/bitmap.h>
#include <chrono>
#include <cmath>
#include "scan.hpp"

using namespace cv;

namespace {
struct Locked {  // an ARGB_8888 Bitmap's pixels as an RGBA Mat, unlocked when this goes out of scope
    JNIEnv* env; jobject bmp; Mat m;
    Locked(JNIEnv* e, jobject b) : env(e), bmp(b) {
        AndroidBitmapInfo info;
        void* px = nullptr;
        if (AndroidBitmap_getInfo(e, b, &info) == 0 && info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && AndroidBitmap_lockPixels(e, b, &px) == 0)
            m = Mat((int)info.height, (int)info.width, CV_8UC4, px, info.stride);
    }
    ~Locked() { if (!m.empty()) AndroidBitmap_unlockPixels(env, bmp); }
};

jfloatArray corners(JNIEnv* env, const scan::Quad& q) {
    if (q.p.empty()) return nullptr;
    float v[8];
    for (int i = 0; i < 4; i++) { v[2 * i] = q.p[i].x; v[2 * i + 1] = q.p[i].y; }
    jfloatArray a = env->NewFloatArray(8);
    env->SetFloatArrayRegion(a, 0, 8, v);
    return a;
}

std::vector<Point2f> quadOf(JNIEnv* env, jfloatArray a) {
    float v[8];
    env->GetFloatArrayRegion(a, 0, 8, v);
    return {{v[0], v[1]}, {v[2], v[3]}, {v[4], v[5]}, {v[6], v[7]}};
}
}  // namespace

extern "C" {

/** A camera frame (YUV_420_888): Y for edges, U and V (half size) for saturation. */
JNIEXPORT jfloatArray JNICALL Java_app_folio_ScanNative_detectYuv(JNIEnv* env, jobject, jobject yb, jobject ub, jobject vb, jint w, jint h,
                                                                   jint yStride, jint uvStride, jint uvPixel) {
    auto* y = (uchar*)env->GetDirectBufferAddress(yb);
    auto* u = (uchar*)env->GetDirectBufferAddress(ub);
    auto* v = (uchar*)env->GetDirectBufferAddress(vb);
    if (!y) return nullptr;
    Mat chroma;
    if (u && v) {
        chroma.create(h / 2, w / 2, CV_8U);
        for (int r = 0; r < h / 2; r++) {
            const uchar* ur = u + (size_t)r * uvStride; const uchar* vr = v + (size_t)r * uvStride;
            uchar* o = chroma.ptr(r);
            for (int c = 0; c < w / 2; c++) o[c] = (uchar)std::min(255, std::abs(ur[c * uvPixel] - 128) + std::abs(vr[c * uvPixel] - 128));
        }
    }
    return corners(env, scan::detect(Mat(h, w, CV_8UC1, y, (size_t)yStride), chroma));
}

/** A captured photo: detect, then refine the sides on the full-resolution image. */
JNIEXPORT jfloatArray JNICALL Java_app_folio_ScanNative_detectBitmap(JNIEnv* env, jobject, jobject bmp) {
    Mat gray, chroma;
    {
        Locked l(env, bmp); if (l.m.empty()) return nullptr;
        cvtColor(l.m, gray, COLOR_RGBA2GRAY);
        Mat small, bgr;
        double k = 400.0 / std::max(l.m.cols, l.m.rows);
        resize(l.m, small, Size(), k, k, INTER_AREA);
        cvtColor(small, bgr, COLOR_RGBA2BGR);
        chroma = scan::chromaOf(bgr);
    }
    auto q = scan::detect(gray, chroma);
    return corners(env, q.p.empty() ? q : scan::refine(gray, q));
}

JNIEXPORT jintArray JNICALL Java_app_folio_ScanNative_outputSize(JNIEnv* env, jobject, jfloatArray quad) {
    auto q = quadOf(env, quad);
    jint v[2] = {(jint)std::max(norm(q[1] - q[0]), norm(q[2] - q[3])), (jint)std::max(norm(q[3] - q[0]), norm(q[2] - q[1]))};
    jintArray a = env->NewIntArray(2);
    env->SetIntArrayRegion(a, 0, 2, v);
    return a;
}

JNIEXPORT jboolean JNICALL Java_app_folio_ScanNative_processInto(JNIEnv* env, jobject, jobject src, jfloatArray quad, jint filter, jobject dst) {
    Mat bgr;
    { Locked s(env, src); if (s.m.empty()) return JNI_FALSE; cvtColor(scan::warp(s.m, quadOf(env, quad)), bgr, COLOR_RGBA2BGR); }
    Mat out = scan::filter(bgr, (scan::Filter)filter);
    Locked d(env, dst);
    if (d.m.empty() || d.m.cols != out.cols || d.m.rows != out.rows) return JNI_FALSE;
    cvtColor(out, d.m, COLOR_BGR2RGBA);
    return JNI_TRUE;
}

/** Benchmark, as the desktop harness: [ms per 640x480 frame, ms per photo, 8 corners or NaN], medians of [reps]. */
JNIEXPORT jfloatArray JNICALL Java_app_folio_ScanNative_bench(JNIEnv* env, jobject, jobject bmp, jint reps) {
    Mat gray, frame, chroma, frameChroma;
    {
        Locked l(env, bmp); if (l.m.empty()) return nullptr;
        cvtColor(l.m, gray, COLOR_RGBA2GRAY);
        Mat bgr, small;
        cvtColor(l.m, bgr, COLOR_RGBA2BGR);
        chroma = scan::chromaOf(bgr);
        bool portrait = gray.rows >= gray.cols;
        Size fs = portrait ? Size(480, 640) : Size(640, 480);  // a camera frame
        resize(bgr, small, Size(fs.width / 2, fs.height / 2), 0, 0, INTER_AREA);
        frameChroma = scan::chromaOf(small);
        resize(gray, frame, fs, 0, 0, INTER_AREA);
    }
    std::vector<double> tf, tp;
    scan::Quad q;
    for (int k = 0; k < reps; k++) {
        auto a = std::chrono::steady_clock::now();
        scan::detect(frame, frameChroma);
        auto b = std::chrono::steady_clock::now();
        q = scan::detect(gray, chroma);
        auto c = std::chrono::steady_clock::now();
        tf.push_back(std::chrono::duration<double, std::milli>(b - a).count());
        tp.push_back(std::chrono::duration<double, std::milli>(c - b).count());
    }
    std::sort(tf.begin(), tf.end()); std::sort(tp.begin(), tp.end());
    float v[10] = {(float)tf[tf.size() / 2], (float)tp[tp.size() / 2]};
    for (int i = 0; i < 8; i++) v[2 + i] = q.p.empty() ? NAN : (i % 2 ? q.p[i / 2].y : q.p[i / 2].x);
    jfloatArray r = env->NewFloatArray(10);
    env->SetFloatArrayRegion(r, 0, 10, v);
    return r;
}

}  // extern "C"

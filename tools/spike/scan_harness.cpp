// Spike G desktop harness: runs the same scan.cpp as the app on photos.
//   scan_harness <outdir> <photo.jpg>...
// Prints one line per photo: file, ms per detection (median of 10 on a 640x480 grey frame and on the
// photo itself), the 8 corner coordinates in photo pixels (or "none"); writes <name>-<filter>.jpg for each filter
// unless SCAN_NOFILTERS is set. Photo corners are refined at full resolution (scan::refine) unless SCAN_NOREFINE is set. SCAN_WORK sets the detection size (long side, default 400). Colour is used
// (detect's chroma) as the app does.
#include "../../app/src/main/cpp/scan.hpp"
#include <opencv2/imgcodecs.hpp>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <string>

static double median(std::vector<double> v) { std::sort(v.begin(), v.end()); return v[v.size() / 2]; }

int main(int argc, char** argv) {
    std::string out = argv[1];
    const char* names[] = {"original", "auto", "bw", "grayscale", "boost"};
    int work = getenv("SCAN_WORK") ? atoi(getenv("SCAN_WORK")) : 400;
    bool filters = !getenv("SCAN_NOFILTERS");
    for (int i = 2; i < argc; i++) {
        cv::Mat bgr = cv::imread(argv[i]);
        cv::Mat gray, frame, small, frameChroma, chroma = scan::chromaOf(bgr);
        cv::cvtColor(bgr, gray, cv::COLOR_BGR2GRAY);
        bool portrait = bgr.rows >= bgr.cols;
        cv::Size fs = portrait ? cv::Size(480, 640) : cv::Size(640, 480);  // a camera frame
        cv::resize(gray, frame, fs, 0, 0, cv::INTER_AREA);
        cv::resize(bgr, small, cv::Size(fs.width / 2, fs.height / 2), 0, 0, cv::INTER_AREA);  // chroma planes are half size
        frameChroma = scan::chromaOf(small);
        std::vector<double> tf, tp;
        scan::Quad q;
        for (int k = 0; k < 10; k++) {
            auto a = std::chrono::steady_clock::now();
            scan::detect(frame, frameChroma, work);
            auto b = std::chrono::steady_clock::now();
            q = scan::detect(gray, chroma, work);
            auto c = std::chrono::steady_clock::now();
            tf.push_back(std::chrono::duration<double, std::milli>(b - a).count());
            tp.push_back(std::chrono::duration<double, std::milli>(c - b).count());
        }
        if (!q.p.empty() && !getenv("SCAN_NOREFINE")) q = scan::refine(gray, q);  // as the app does for a captured photo
        std::string base = std::string(argv[i]);
        base = base.substr(base.find_last_of('/') + 1);
        base = base.substr(0, base.size() - 4);
        printf("%s\t%.2f\t%.2f", base.c_str(), median(tf), median(tp));
        if (q.p.empty()) { printf("\tnone\n"); continue; }
        for (auto& p : q.p) printf("\t%.1f\t%.1f", p.x, p.y);
        printf("\t%.3f\n", q.score);
        if (!filters) continue;
        cv::Mat w = scan::warp(bgr, q.p);
        for (int f = 0; f < 5; f++) cv::imwrite(out + "/" + base + "-" + names[f] + ".jpg", scan::filter(w, (scan::Filter)f), {cv::IMWRITE_JPEG_QUALITY, 85});
    }
}

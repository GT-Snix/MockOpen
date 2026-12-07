// Spike G desktop harness: runs the same scan.cpp as the app on photos.
//   scan_harness <outdir> <photo.jpg>...
// Prints one line per photo: file, ms per detection (median of 10 on a 640x480 grey frame and on the
// photo itself), the 8 corner coordinates in photo pixels (or "none"); writes <name>-<filter>.jpg for each filter.
#include "../../app/src/main/cpp/scan.hpp"
#include <opencv2/imgcodecs.hpp>
#include <chrono>
#include <cstdio>
#include <string>

static double median(std::vector<double> v) { std::sort(v.begin(), v.end()); return v[v.size() / 2]; }

int main(int argc, char** argv) {
    std::string out = argv[1];
    const char* names[] = {"original", "auto", "bw", "grayscale", "boost"};
    for (int i = 2; i < argc; i++) {
        cv::Mat bgr = cv::imread(argv[i]);
        cv::Mat gray, frame;
        cv::cvtColor(bgr, gray, cv::COLOR_BGR2GRAY);
        cv::resize(gray, frame, cv::Size(480, 640), 0, 0, cv::INTER_AREA);  // portrait camera frame
        std::vector<double> tf, tp;
        scan::Quad q;
        for (int k = 0; k < 10; k++) {
            auto a = std::chrono::steady_clock::now();
            scan::detect(frame);
            auto b = std::chrono::steady_clock::now();
            q = scan::detect(gray);
            auto c = std::chrono::steady_clock::now();
            tf.push_back(std::chrono::duration<double, std::milli>(b - a).count());
            tp.push_back(std::chrono::duration<double, std::milli>(c - b).count());
        }
        std::string base = std::string(argv[i]);
        base = base.substr(base.find_last_of('/') + 1);
        base = base.substr(0, base.size() - 4);
        printf("%s\t%.2f\t%.2f", base.c_str(), median(tf), median(tp));
        if (q.p.empty()) { printf("\tnone\n"); continue; }
        for (auto& p : q.p) printf("\t%.1f\t%.1f", p.x, p.y);
        printf("\t%.3f\n", q.score);
        cv::Mat w = scan::warp(bgr, q.p);
        for (int f = 0; f < 5; f++) cv::imwrite(out + "/" + base + "-" + names[f] + ".jpg", scan::filter(w, (scan::Filter)f), {cv::IMWRITE_JPEG_QUALITY, 85});
    }
}

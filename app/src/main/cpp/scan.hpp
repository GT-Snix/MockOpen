// Spike G: classical document scanning (OpenCV core + imgproc). See scan.cpp.
#pragma once
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <vector>

namespace scan {

/** A detected page: corners in the input's pixels, top-left first then clockwise. Empty if none. */
struct Quad {
    std::vector<cv::Point2f> p;
    float score = 0;
};

enum class Filter { Original = 0, Auto = 1, BlackWhite = 2, Grayscale = 3, ColourBoost = 4 };

/** Finds the page in an 8-bit grey frame of any size (a camera frame's Y plane, or a photo). */
Quad detect(const cv::Mat& gray);

/** The page cut out and flattened to a rectangle, from a full-size colour image (BGR or RGBA order kept). */
cv::Mat warp(const cv::Mat& img, const std::vector<cv::Point2f>& corners);

/** Evens out shadows and uneven light (every filter starts with this). 3-channel input. */
cv::Mat removeShadow(const cv::Mat& bgr);

/** One of the five filters, shadow removal included. 3-channel in, 3-channel out. */
cv::Mat filter(const cv::Mat& warpedBgr, Filter f);

}  // namespace scan

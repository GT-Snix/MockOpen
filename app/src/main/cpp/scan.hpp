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

/**
 * Finds the page in an 8-bit grey frame of any size (a camera frame's Y plane, or a photo). [chroma], if not
 * empty, is |Cb-128| + |Cr-128| per pixel at any size (a page is unsaturated). Detection runs on the frame
 * scaled so its long side is [work] pixels.
 */
Quad detect(const cv::Mat& gray, const cv::Mat& chroma = cv::Mat(), int work = 400);

/**
 * Moves each side of [q] (corners in [gray]'s pixels) onto the strongest straight edge within a few
 * pixels of it in the full-resolution [gray], for a precise crop of the captured photo. Sides along the
 * frame border, and sides with no clear edge nearby, stay where they are.
 */
Quad refine(const cv::Mat& gray, const Quad& q);

/** |Cb-128| + |Cr-128| of a BGR image, for detect(). */
cv::Mat chromaOf(const cv::Mat& bgr);

/** The page cut out and flattened to a rectangle, from a full-size colour image (BGR or RGBA order kept). */
cv::Mat warp(const cv::Mat& img, const std::vector<cv::Point2f>& corners);

/** Evens out shadows and uneven light (every filter starts with this). 3-channel input. */
cv::Mat removeShadow(const cv::Mat& bgr);

/** One of the five filters, shadow removal included. 3-channel in, 3-channel out. */
cv::Mat filter(const cv::Mat& warpedBgr, Filter f);

}  // namespace scan

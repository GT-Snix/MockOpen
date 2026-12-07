// Spike G: classical document scanning with OpenCV core + imgproc. No ML.
// Shared by the Android library (scan_jni.cpp) and the desktop harness (tools/spike/scan_harness.cpp).
#include "scan.hpp"
#include <algorithm>
#include <cmath>

using namespace cv;

namespace scan {

static const int WORK = 400;  // detection runs on the frame scaled so its long side is this many pixels

static double cross(Point2f o, Point2f a, Point2f b) { return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x); }

static double area(const std::vector<Point2f>& q) { return std::abs(contourArea(q)); }

/** Corners in reading order: top-left (smallest x + y) first, then clockwise on screen. */
static std::vector<Point2f> order(std::vector<Point2f> q) {
    Point2f c(0, 0);
    for (auto& p : q) c += p * 0.25f;
    std::sort(q.begin(), q.end(), [&](Point2f a, Point2f b) { return std::atan2(a.y - c.y, a.x - c.x) < std::atan2(b.y - c.y, b.x - c.x); });
    int tl = 0;
    for (int i = 1; i < 4; i++) if (q[i].x + q[i].y < q[tl].x + q[tl].y) tl = i;
    std::rotate(q.begin(), q.begin() + tl, q.end());
    return q;  // atan2 order with y down is clockwise on screen: TL, TR, BR, BL
}

/** A convex quad whose corners all have interior angles between 40 and 140 degrees. */
static bool plausible(const std::vector<Point2f>& q) {
    double s = 0;
    for (int i = 0; i < 4; i++) {
        double c = cross(q[i], q[(i + 1) % 4], q[(i + 2) % 4]);
        if (s == 0) s = c; else if ((c > 0) != (s > 0)) return false;
        Point2f a = q[(i + 3) % 4] - q[i], b = q[(i + 1) % 4] - q[i];
        double ang = std::acos(std::max(-1.0, std::min(1.0, (double)a.dot(b) / (norm(a) * norm(b) + 1e-9)))) * 180 / CV_PI;
        if (ang < 40 || ang > 140) return false;
    }
    return true;
}

/** The four hull points enclosing the largest area. Hulls are small (approxPolyDP first), so brute force. */
static std::vector<Point2f> maxQuad(const std::vector<Point2f>& h) {
    int n = (int)h.size();
    std::vector<Point2f> best;
    double ba = 0;
    for (int a = 0; a < n; a++) for (int b = a + 1; b < n; b++) for (int c = b + 1; c < n; c++) for (int d = c + 1; d < n; d++) {
        std::vector<Point2f> q{h[a], h[b], h[c], h[d]};
        double ar = area(q);
        if (ar > ba) { ba = ar; best = q; }
    }
    return best;
}

/** A quad from one contour: its hull, simplified; if that isn't 4 points, the largest 4-point subset. */
static std::vector<Point2f> quadFrom(const std::vector<Point>& contour) {
    std::vector<Point> hull;
    convexHull(contour, hull);
    double peri = arcLength(hull, true);
    std::vector<Point> ap;
    for (double e = 0.01; e <= 0.05; e += 0.01) {
        approxPolyDP(hull, ap, e * peri, true);
        if (ap.size() <= 8) break;
    }
    if (ap.size() < 4) return {};
    std::vector<Point2f> pts(ap.begin(), ap.end());
    return pts.size() == 4 ? pts : maxQuad(pts);
}

/**
 * Share of the quad's sides that lie on an edge. Parts of the sides on or outside the frame border (a page
 * cut off by the frame) are left out, but at least half the outline must be inside the frame, so a shadow
 * edge plus the frame border can't pass for a page.
 */
static double support(const std::vector<Point2f>& q, const Mat& edges, bool everySide) {
    int hit = 0, in = 0, all = 0;
    for (int i = 0; i < 4; i++) {
        int sideHit = 0, sideIn = 0;
        Point2f a = q[i], b = q[(i + 1) % 4];
        int n = std::max(8, (int)(norm(b - a) / 2));
        for (int k = 1; k < n; k++) {
            Point2f p = a + (b - a) * (float)k / (float)n;
            int x = cvRound(p.x), y = cvRound(p.y);
            all++;
            if (x <= 3 || y <= 3 || x >= edges.cols - 4 || y >= edges.rows - 4) continue;
            in++; sideIn++;
            if (edges.at<uchar>(y, x)) { hit++; sideHit++; }
        }
        // for quads built from straight lines, every side inside the frame must be mostly on an edge, so one
        // stray line (a finger, a pen) can't stretch the page. Traced outlines may bow (a curled page).
        if (everySide && sideIn > 10 && sideHit < 0.4 * sideIn) return 0;
    }
    if (all == 0 || in < all / 2) return 0;
    return (double)hit / in;
}

/** Area of the quad inside the frame, as a share of the frame (corners may lie outside for cut-off pages). */
static double areaInFrame(const std::vector<Point2f>& q, Size sz) {
    std::vector<Point2f> frame{{0, 0}, {(float)sz.width, 0}, {(float)sz.width, (float)sz.height}, {0, (float)sz.height}}, inter;
    double a = intersectConvexConvex(q, frame, inter, true);
    return a / ((double)sz.width * sz.height);
}

/** Quads from straight lines (Hough): survive broken outlines, a finger over a corner, a curled edge. */
static void lineQuads(const Mat& edges, std::vector<std::vector<Point2f>>& out) {
    std::vector<Vec2f> raw, lines;
    HoughLines(edges, raw, 1, CV_PI / 180, std::min(edges.cols, edges.rows) / 5);
    for (auto& l : raw) {  // strongest first; drop near-duplicates
        bool dup = false;
        for (auto& k : lines) {
            double dt = std::abs(l[1] - k[1]);
            dt = std::min(dt, CV_PI - dt);
            if (dt < 0.10 && std::abs(std::abs(l[0]) - std::abs(k[0])) < 12) { dup = true; break; }
        }
        if (!dup) lines.push_back(l);
        if (lines.size() >= 20) break;
    }
    auto meet = [](Vec2f a, Vec2f b, Point2f& p) {
        double ca = std::cos(a[1]), sa = std::sin(a[1]), cb = std::cos(b[1]), sb = std::sin(b[1]);
        double d = ca * sb - sa * cb;
        if (std::abs(d) < 1e-3) return false;
        p = Point2f((float)((a[0] * sb - b[0] * sa) / d), (float)((ca * b[0] - cb * a[0]) / d));
        return true;
    };
    auto angle = [](Vec2f a, Vec2f b) { double d = std::abs(a[1] - b[1]); return std::min(d, CV_PI - d); };
    int n = (int)lines.size();
    float mx = edges.cols * 0.25f, my = edges.rows * 0.25f;
    for (int a = 0; a < n; a++) for (int b = a + 1; b < n; b++) {
        if (angle(lines[a], lines[b]) > 0.6) continue;  // one pair of opposite sides
        for (int c = 0; c < n; c++) for (int d = c + 1; d < n; d++) {
            if (c == a || c == b || d == a || d == b) continue;
            if (angle(lines[c], lines[d]) > 0.6) continue;
            if (angle(lines[a], lines[c]) < 0.9) continue;  // the other pair roughly across
            if (c < a) continue;  // each pair of pairs once
            Point2f p[4];
            if (!meet(lines[a], lines[c], p[0]) || !meet(lines[c], lines[b], p[1]) || !meet(lines[b], lines[d], p[2]) || !meet(lines[d], lines[a], p[3])) continue;
            bool near = true;
            for (auto& q : p) if (q.x < -mx || q.y < -my || q.x > edges.cols + mx || q.y > edges.rows + my) near = false;
            if (near) out.push_back({p[0], p[1], p[2], p[3]});
        }
    }
}

Quad detect(const Mat& gray0) {
    Quad out;
    double s = (double)WORK / std::max(gray0.cols, gray0.rows);
    Mat g;
    resize(gray0, g, Size(), s, s, INTER_AREA);
    GaussianBlur(g, g, Size(5, 5), 0);
    double frame = (double)g.cols * g.rows;

    // edges, with thresholds from the image's own gradient strength (white paper on a white desk is faint)
    Mat gx, gy, mag;
    Sobel(g, gx, CV_32F, 1, 0); Sobel(g, gy, CV_32F, 0, 1);
    magnitude(gx, gy, mag);
    Mat m8; mag.convertTo(m8, CV_8U, 0.25);
    int hist[256] = {0};
    for (int y = 0; y < m8.rows; y++) for (int x = 0; x < m8.cols; x++) hist[m8.at<uchar>(y, x)]++;
    int acc = 0, p90 = 0;
    for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= 0.90 * frame) { p90 = i; break; } }
    double hi = std::max(20.0, p90 * 4.0 * 0.9), lo = hi * 0.4;
    Mat edges, faint;
    Canny(g, edges, lo, hi);
    Canny(g, faint, 8, 24);  // white paper on a white desk: the page edge is only a few grey levels
    Mat thick, thickFaint;
    dilate(edges, thick, getStructuringElement(MORPH_RECT, Size(3, 3)));
    dilate(faint, thickFaint, getStructuringElement(MORPH_RECT, Size(3, 3)));

    std::vector<std::vector<Point2f>> cands;
    std::vector<std::vector<Point>> cs;
    // A: closed shapes in the edge map
    findContours(thick.clone(), cs, RETR_LIST, CHAIN_APPROX_SIMPLE);
    for (auto& c : cs) if (std::abs(contourArea(c)) > 0.08 * frame) cands.push_back(quadFrom(c));
    findContours(thickFaint.clone(), cs, RETR_LIST, CHAIN_APPROX_SIMPLE);
    for (auto& c : cs) if (std::abs(contourArea(c)) > 0.08 * frame) cands.push_back(quadFrom(c));
    size_t traced = cands.size();
    // C: straight lines
    lineQuads(edges, cands);
    size_t lineCount = cands.size() - traced;
    // B: the bright paper region (Otsu), cleaned up
    Mat bin;
    threshold(g, bin, 0, 255, THRESH_BINARY | THRESH_OTSU);
    morphologyEx(bin, bin, MORPH_OPEN, getStructuringElement(MORPH_RECT, Size(5, 5)));
    morphologyEx(bin, bin, MORPH_CLOSE, getStructuringElement(MORPH_RECT, Size(9, 9)));
    cs.clear();
    findContours(bin, cs, RETR_EXTERNAL, CHAIN_APPROX_SIMPLE);
    for (auto& c : cs) if (std::abs(contourArea(c)) > 0.08 * frame) cands.push_back(quadFrom(c));

    double best = 0;
    for (size_t i = 0; i < cands.size(); i++) {
        auto& q = cands[i];
        bool fromLines = i >= traced && i < traced + lineCount;
        if (q.size() != 4) continue;
        auto o = order(q);
        if (!plausible(o)) continue;
        double af = areaInFrame(o, g.size());
        if (af < 0.08 || af > 0.985) continue;
        // Lines of text make well-supported quads too, but always inside the page: among outlines that
        // are mostly on edges, the largest wins.
        double sup = std::max(support(o, thick, fromLines), 0.9 * support(o, thickFaint, fromLines));
        if (sup < 0.55) continue;
        double sc = af + 0.05 * sup;
        if (sc > best) { best = sc; out.p = o; out.score = (float)sup; }
    }
    if (out.p.empty()) return out;
    for (auto& p : out.p) p *= (float)(1 / s);
    return out;
}

Mat warp(const Mat& img, const std::vector<Point2f>& q) {
    double w = std::max(norm(q[1] - q[0]), norm(q[2] - q[3]));
    double h = std::max(norm(q[3] - q[0]), norm(q[2] - q[1]));
    std::vector<Point2f> dst{{0, 0}, {(float)w - 1, 0}, {(float)w - 1, (float)h - 1}, {0, (float)h - 1}};
    Mat out;
    warpPerspective(img, out, getPerspectiveTransform(q, dst), Size((int)w, (int)h), INTER_LINEAR, BORDER_REPLICATE);
    return out;
}

/** Divides each channel by its smoothed paper brightness, so shadows and uneven light go flat white. */
Mat removeShadow(const Mat& bgr) {
    std::vector<Mat> ch;
    split(bgr, ch);
    for (auto& c : ch) {
        Mat small, bg;
        double k = 600.0 / std::max(c.cols, c.rows);
        resize(c, small, Size(), k, k, INTER_AREA);
        dilate(small, small, getStructuringElement(MORPH_RECT, Size(7, 7)));
        medianBlur(small, small, 21);
        resize(small, bg, c.size(), 0, 0, INTER_LINEAR);
        divide(c, bg, c, 255);
    }
    Mat out;
    merge(ch, out);
    return out;
}

/** Stretches [m] so its [lo]th and [hi]th percentile become 0 and 255. */
static void stretch(Mat& m, double lo, double hi) {
    Mat gray;
    if (m.channels() == 3) cvtColor(m, gray, COLOR_BGR2GRAY); else gray = m;
    int hist[256] = {0};
    for (int y = 0; y < gray.rows; y++) for (int x = 0; x < gray.cols; x++) hist[gray.at<uchar>(y, x)]++;
    double n = (double)gray.total(), acc = 0;
    int a = 0, b = 255;
    for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc < lo * n) a = i; if (acc <= hi * n) b = i; }
    if (b <= a) return;
    m.convertTo(m, -1, 255.0 / (b - a), -a * 255.0 / (b - a));
}

Mat filter(const Mat& warpedBgr, Filter f) {
    Mat flat = removeShadow(warpedBgr);
    Mat out;
    switch (f) {
        case Filter::Original:
            return flat;
        case Filter::Auto:
            out = flat;
            stretch(out, 0.01, 0.995);
            return out;
        case Filter::Grayscale:
            cvtColor(flat, out, COLOR_BGR2GRAY);
            stretch(out, 0.01, 0.995);
            cvtColor(out, out, COLOR_GRAY2BGR);
            return out;
        case Filter::BlackWhite: {
            Mat g;
            cvtColor(flat, g, COLOR_BGR2GRAY);
            // shadow removal has already made the paper evenly white, so one threshold for the whole page
            // works, and unlike a local threshold it keeps solid areas (bold headings, photos) solid
            threshold(g, out, 0, 255, THRESH_BINARY | THRESH_OTSU);
            cvtColor(out, out, COLOR_GRAY2BGR);
            return out;
        }
        case Filter::ColourBoost: {
            Mat hsv;
            cvtColor(flat, hsv, COLOR_BGR2HSV);
            std::vector<Mat> c;
            split(hsv, c);
            c[1].convertTo(c[1], -1, 1.6, 0);
            merge(c, hsv);
            cvtColor(hsv, out, COLOR_HSV2BGR);
            stretch(out, 0.02, 0.99);
            return out;
        }
    }
    return flat;
}

}  // namespace scan

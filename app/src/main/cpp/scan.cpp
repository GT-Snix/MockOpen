// Spike G: classical document scanning with OpenCV core + imgproc. No ML.
// Shared by the Android library (scan_jni.cpp) and the desktop harness (tools/spike/scan_harness.cpp).
#include "scan.hpp"
#include <algorithm>
#include <cmath>
#ifdef SCAN_DEBUG
#include <cstdio>
#endif

using namespace cv;

namespace scan {

static const int WORK = 400;  // default: detection runs on the frame scaled so its long side is this many pixels
static const float MIN_AREA = 0.12f;   // a page covers at least this share of the frame
static const float MAX_ASPECT = 3.5f;  // and is between 1:1 and 1:3.5 (receipts)
static const float MIN_PAPER = 0.75f;  // and is mostly bright paper inside
static const int GREY_CHROMA = 24;     // |Cb-128| + |Cr-128| below this counts as unsaturated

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
 * Share of the quad's outline that lies on a page edge. A side lying along the frame border counts where
 * the paper runs into the border there (a page cut off by the frame), so the outline can follow the page
 * out to the frame instead of shrinking to a box inside it. [realSides] counts sides that are mostly on a
 * real edge inside the frame; a page needs two, so the frame border alone can't make a page.
 */
static double support(const std::vector<Point2f>& q, const Mat& edges, const Mat& paper, bool everySide, int& realSides, int& borderSamples) {
    int hit = 0, in = 0;
    realSides = 0; borderSamples = 0;
    for (int i = 0; i < 4; i++) {
        int sideHit = 0, sideIn = 0, edgeIn = 0, edgeHit = 0;
        Point2f a = q[i], b = q[(i + 1) % 4];
        int n = std::max(8, (int)(norm(b - a) / 2));
        for (int k = 1; k < n; k++) {
            Point2f p = a + (b - a) * (float)k / (float)n;
            int x = cvRound(p.x), y = cvRound(p.y);
            if (x < -2 || y < -2 || x > edges.cols + 1 || y > edges.rows + 1) continue;  // beyond the frame
            if (x <= 3 || y <= 3 || x >= edges.cols - 4 || y >= edges.rows - 4) {
                in++; edgeIn++; borderSamples++;
                if (paper.at<uchar>(std::min(std::max(y, 5), paper.rows - 6), std::min(std::max(x, 5), paper.cols - 6))) { hit++; edgeHit++; }
                continue;
            }
            in++; sideIn++;
            if (edges.at<uchar>(y, x)) { hit++; sideHit++; }
        }
        if (sideIn > 10 && sideHit >= 0.5 * sideIn) realSides++;
        // for quads built from straight lines, every side inside the frame must be mostly on an edge, so one
        // stray line (a finger, a pen) can't stretch the page. Traced outlines may bow (a curled page).
        if (everySide && sideIn > 10 && sideHit < 0.4 * sideIn) return 0;
    }
    return in == 0 ? 0 : (double)hit / in;
}

/**
 * Whether the part of [q] inside the frame looks like a page: big enough, between 1:1 and 1:2, mostly
 * bright paper ([paper]) and, if colour is known, mostly unsaturated ([chroma]). [bright] is the share
 * of paper inside, used to rank pages (an outline that takes in a strip of desk ranks lower).
 */
static bool pageLike(const std::vector<Point2f>& q, const Mat& paper, const Mat& chroma, double minPaper, double& bright) {
    std::vector<Point2f> frame{{0, 0}, {(float)paper.cols, 0}, {(float)paper.cols, (float)paper.rows}, {0, (float)paper.rows}}, in;
    double a = intersectConvexConvex(q, frame, in, true);
    if (a < MIN_AREA * paper.cols * paper.rows || in.size() < 3) return false;
    RotatedRect r = minAreaRect(in);
    double lo = std::min(r.size.width, r.size.height), hi = std::max(r.size.width, r.size.height);
    if (lo <= 0 || hi / lo > MAX_ASPECT) return false;
    std::vector<Point> poly;
    for (auto& p : in) poly.emplace_back(cvRound(p.x), cvRound(p.y));
    Rect box = boundingRect(poly) & Rect(0, 0, paper.cols, paper.rows);
    if (box.area() == 0) return false;
    Mat mask = Mat::zeros(box.size(), CV_8U);
    for (auto& p : poly) p -= box.tl();
    fillConvexPoly(mask, poly, Scalar(255));
    double total = countNonZero(mask);
    if (total == 0) return false;
    Mat t;
    bitwise_and(paper(box), mask, t);
    bright = countNonZero(t) / total;
    if (bright < minPaper) return false;
    if (!chroma.empty()) {
        Mat grey;
        threshold(chroma(box), grey, GREY_CHROMA - 1, 255, THRESH_BINARY_INV);
        bitwise_and(grey, mask, t);
        if (countNonZero(t) / total < MIN_PAPER) return false;
    }
    return true;
}

/**
 * A screen, not a page: a thin dark band (a bezel) runs just outside at least three sides, with something
 * clearly brighter beyond it. A page on a dark desk is dark at both distances; on a light desk, at neither.
 */
static bool screenLike(const std::vector<Point2f>& q, const Mat& g, int p95) {
    Point2f c(0, 0);
    for (auto& p : q) c += p * 0.25f;
    float nearD = 0.008f * std::max(g.cols, g.rows) + 2, farD = 0.04f * std::max(g.cols, g.rows);
    int bezels = 0;
    for (int i = 0; i < 4; i++) {
        Point2f a = q[i], b = q[(i + 1) % 4], d = b - a;
        Point2f n(-d.y, d.x);
        n *= (float)(1 / (norm(n) + 1e-9));
        if (n.dot((a + b) * 0.5f - c) < 0) n = -n;  // outward
        std::vector<int> nearV, farV;
        for (int k = 1; k < 12; k++) {
            Point2f m = a + d * (k / 12.0f), pn = m + n * nearD, pf = m + n * farD;
            auto inside = [&](Point2f p) { return p.x >= 0 && p.y >= 0 && p.x <= g.cols - 1 && p.y <= g.rows - 1; };
            if (!inside(pn) || !inside(pf)) continue;
            nearV.push_back(g.at<uchar>(cvRound(pn.y), cvRound(pn.x)));
            farV.push_back(g.at<uchar>(cvRound(pf.y), cvRound(pf.x)));
        }
        if (nearV.size() < 6) continue;
        std::nth_element(nearV.begin(), nearV.begin() + nearV.size() / 2, nearV.end());
        std::nth_element(farV.begin(), farV.begin() + farV.size() / 2, farV.end());
        int nm = nearV[nearV.size() / 2], fm = farV[farV.size() / 2];
        if (nm < 0.30 * p95 && fm - nm > 0.20 * p95) bezels++;
    }
    return bezels >= 3;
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
        if (lines.size() >= 14) break;
    }
    // the frame's own borders, so a page running off the frame can be closed along the border
    lines.push_back(Vec2f(0, (float)(CV_PI / 2)));
    lines.push_back(Vec2f((float)(edges.rows - 1), (float)(CV_PI / 2)));
    lines.push_back(Vec2f(0, 0));
    lines.push_back(Vec2f((float)(edges.cols - 1), 0));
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

Quad detect(const Mat& gray0, const Mat& chroma0, int work) {
    Quad out;
    double s = (double)work / std::max(gray0.cols, gray0.rows);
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
    Mat chroma;
    if (!chroma0.empty()) resize(chroma0, chroma, g.size(), 0, 0, INTER_AREA);
    // paper: brighter than 55% of the frame's bright level (Otsu would split dim paper from bright paper
    // when the page fills the frame), text and thin lines closed over
    int gh[256] = {0};
    for (int y = 0; y < g.rows; y++) for (int x = 0; x < g.cols; x++) gh[g.at<uchar>(y, x)]++;
    int p95 = 255;
    for (int i = 0, a = 0; i < 256; i++) { a += gh[i]; if (a >= 0.95 * frame) { p95 = i; break; } }
    Mat paper;
    threshold(g, paper, 0.55 * p95, 255, THRESH_BINARY);
    morphologyEx(paper, paper, MORPH_CLOSE, getStructuringElement(MORPH_RECT, Size(7, 7)));

    // Largest first: a candidate's area (capped at the frame) bounds its score, so once a page is found,
    // the smaller candidates left can't beat it and are skipped.
    std::vector<std::pair<double, size_t>> byArea;
    for (size_t i = 0; i < cands.size(); i++)
        if (cands[i].size() == 4) byArea.emplace_back(std::min(1.0, area(cands[i]) / frame), i);
    std::sort(byArea.begin(), byArea.end(), [](auto& x, auto& y) { return x.first > y.first; });
    // A page closed by four real edges ("closed") is trusted more than one that leans on the frame border: it
    // may be shadowed, and it wins over a larger border outline that contains it if it is at least half
    // its size (on a white desk the desk next to the page passes for paper along the border).
    double best = 0, bestAf = 0, closedBest = 0;
    bool bestUsesBorder = false;
    Quad closed;
    for (auto& [bound, i] : byArea) {
        if (bound < MIN_AREA) break;
        if (bound + 0.02 <= best && (!bestUsesBorder || bound < 0.5 * bestAf || !closed.p.empty())) break;
        bool fromLines = i >= traced && i < traced + lineCount;
        auto o = order(cands[i]);
        if (!plausible(o)) continue;
        double af = areaInFrame(o, g.size());
        if (af < MIN_AREA || af > 0.99) continue;
        // Lines of text and boxes make well-supported quads too, but always inside the page: among
        // page-like outlines that are mostly on edges, the largest wins, less any desk taken in.
        int real1 = 0, real2 = 0, border1 = 0, border2 = 0;
        double s1 = support(o, thick, paper, fromLines, real1, border1), s2 = 0.9 * support(o, thickFaint, paper, fromLines, real2, border2);
        double sup = std::max(s1, s2);
        int real = std::max(real1, real2), border = s1 >= s2 ? border1 : border2;
        bool isClosed = real == 4 && border == 0 && sup >= 0.85;
        bool fourEdges = real == 4 && border == 0 && sup >= 0.7;  // a shadow can break up the outline a little
        double bright = 0;
        bool page = sup >= 0.55 && real >= 2 && pageLike(o, paper, chroma, isClosed ? 0.45 : fourEdges ? 0.6 : MIN_PAPER, bright) && !screenLike(o, g, p95);
#ifdef SCAN_DEBUG
        if (af > 0.6) fprintf(stderr, "  cand %s af %.2f sup %.2f real %d/%d bright %.2f page %d  (%.0f,%.0f)(%.0f,%.0f)(%.0f,%.0f)(%.0f,%.0f)\n",
            fromLines ? "line" : (i < traced ? "trace" : "region"), af, sup, real1, real2, bright, page, o[0].x, o[0].y, o[1].x, o[1].y, o[2].x, o[2].y, o[3].x, o[3].y);
#endif
        if (!page) continue;
        if (isClosed && af > closedBest) { closedBest = af; closed.p = o; closed.score = (float)sup; }
        // desk taken into the outline lowers its paper share; a closed outline's low share is shadow, not desk
        double sc = af * (fourEdges ? 1.0 : bright * bright) + 0.02 * sup;
        if (sc > best) { best = sc; bestAf = af; bestUsesBorder = border > 0; out.p = o; out.score = (float)sup; }
    }
    if (bestUsesBorder && !closed.p.empty() && closedBest >= 0.5 * bestAf) out = closed;
    if (out.p.empty()) return out;
    for (auto& p : out.p) p *= (float)(1 / s);
    return out;
}

Quad refine(const Mat& gray0, const Quad& q0) {
    if (q0.p.size() != 4) return q0;
    const int R = 1600;  // refine on the photo scaled to this long side
    double k = std::min(1.0, (double)R / std::max(gray0.cols, gray0.rows));
    Mat g;
    if (k < 1) resize(gray0, g, Size(), k, k, INTER_AREA); else g = gray0;
    GaussianBlur(g, g, Size(3, 3), 0);
    Mat gx, gy;
    Sobel(g, gx, CV_32F, 1, 0); Sobel(g, gy, CV_32F, 0, 1);
    std::vector<Point2f> q;
    for (auto& p : q0.p) q.push_back(p * (float)k);
    float reach = 0.012f * std::max(g.cols, g.rows), border = 0.01f * std::max(g.cols, g.rows);
    auto onBorder = [&](Point2f p) { return p.x < border || p.y < border || p.x > g.cols - border || p.y > g.rows - border; };
    std::vector<Vec4f> lines(4);
    std::vector<bool> moved(4, false);
    for (int i = 0; i < 4; i++) {
        Point2f a = q[i], b = q[(i + 1) % 4], d = b - a;
        float len = (float)norm(d);
        Point2f u = d * (1 / len), nrm(-u.y, u.x);
        lines[i] = Vec4f(u.x, u.y, a.x, a.y);
        if (onBorder(a + d * 0.5f) && (onBorder(a) || onBorder(b))) continue;  // a side along the frame border
        std::vector<Point2f> pts;
        float best0 = 0;
        int n = 48;
        for (int s = 2; s < n - 2; s++) {
            Point2f c = a + d * ((float)s / n);
            float bm = 0; Point2f bp;
            for (float t = -reach; t <= reach; t += 1) {
                Point2f p = c + nrm * t;
                int x = cvRound(p.x), y = cvRound(p.y);
                if (x < 1 || y < 1 || x >= g.cols - 1 || y >= g.rows - 1) continue;
                float m = std::abs(gx.at<float>(y, x) * nrm.x + gy.at<float>(y, x) * nrm.y);  // gradient across the side
                if (m > bm) { bm = m; bp = p; }
            }
            if (bm > 40) { pts.push_back(bp); best0 += bm; }
        }
        if ((int)pts.size() < n / 2) continue;  // no clear edge along most of the side
        Vec4f l;
        fitLine(pts, l, DIST_HUBER, 0, 0.01, 0.01);
        Point2f lu(l[0], l[1]);
        if (std::abs(lu.dot(u)) < 0.995) continue;  // fitted edge turned away from the side: keep the side
        lines[i] = l; moved[i] = true;
    }
    auto meet = [](Vec4f a, Vec4f b, Point2f& p) {
        float det = a[0] * b[1] - a[1] * b[0];
        if (std::abs(det) < 1e-4) return false;
        float t = ((b[2] - a[2]) * b[1] - (b[3] - a[3]) * b[0]) / det;
        p = Point2f(a[2] + a[0] * t, a[3] + a[1] * t);
        return true;
    };
    Quad out = q0;
    for (int i = 0; i < 4; i++) {
        int prev = (i + 3) % 4;  // corner i joins side prev (into it) and side i (out of it)
        if (!moved[prev] && !moved[i]) continue;
        Point2f p;
        if (!meet(lines[prev], lines[i], p)) continue;
        if (norm(p - q[i]) > 3 * reach) continue;  // a corner shouldn't jump far
        out.p[i] = p * (float)(1 / k);
    }
    return out;
}

Mat chromaOf(const Mat& bgr) {
    Mat ycc, out;
    cvtColor(bgr, ycc, COLOR_BGR2YCrCb);
    std::vector<Mat> c;
    split(ycc, c);
    Mat a, b;
    absdiff(c[1], Scalar(128), a); absdiff(c[2], Scalar(128), b);
    add(a, b, out);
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

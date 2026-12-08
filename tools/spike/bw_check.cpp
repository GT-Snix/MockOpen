// Spike G: measures the B&W filter on a synthetic page, the same scan.cpp as the app.
//   bw_check [out.png]
// The page is 1600x2200, lit unevenly (a shadow falls across a third of it) and softened like a
// camera photo. It carries a bold heading (strokes about 48 px wide, as a bold title photographed at full resolution), body text, and a grid of thin
// grey lines (1 px, grey 150 before softening, like a printed table or a form). Prints:
//   heading: share of the heading's inner stroke pixels that come out black (solid headings: near 1)
//   lines:   share of positions along the thin lines that have black within 2 px (unbroken: near 1)
//   paper:   share of blank paper that comes out white (no shadow blotches: near 1)
#include "../../app/src/main/cpp/scan.hpp"
#include <opencv2/imgcodecs.hpp>
#include <opencv2/imgproc.hpp>
#include <cstdio>

using namespace cv;

int main(int argc, char** argv) {
    const int W = 1600, H = 2200;
    Mat ink(H, W, CV_8U, Scalar(255));  // what is printed (255 = paper)
    Mat heading(H, W, CV_8U, Scalar(0)), lines(H, W, CV_8U, Scalar(0));
    putText(heading, "Projection Notes", Point(90, 260), FONT_HERSHEY_DUPLEX, 4.6, Scalar(255), 48, LINE_AA);
    threshold(heading, heading, 127, 255, THRESH_BINARY);
    ink.setTo(20, heading);
    for (int r = 0; r < 14; r++)
        putText(ink, "Describe the above equation in terms of dot products in words", Point(90, 420 + r * 60),
                FONT_HERSHEY_SIMPLEX, 1.25, Scalar(40), 2, LINE_AA);
    // a 6 x 8 table of thin grey lines
    for (int r = 0; r <= 8; r++) line(lines, Point(120, 1360 + r * 80), Point(1480, 1360 + r * 80), Scalar(255), 1);
    for (int c = 0; c <= 6; c++) line(lines, Point(120 + c * 226, 1360), Point(120 + c * 226, 2000), Scalar(255), 1);
    ink.setTo(150, lines);

    // light: full on the right, falling to 55% in a shadow over the left third
    Mat light(H, W, CV_32F);
    for (int x = 0; x < W; x++) {
        float l = x < W / 3 ? 0.55f + 0.45f * x / (W / 3.0f) * 0.3f : 0.75f + 0.25f * (x - W / 3.0f) / (2 * W / 3.0f);
        light.col(x).setTo(l * 235.0f);
    }
    Mat f, page;
    ink.convertTo(f, CV_32F, 1 / 255.0);
    multiply(f, light, f);
    f.convertTo(page, CV_8U);
    GaussianBlur(page, page, Size(0, 0), 1.2);  // camera softness
    Mat noise(H, W, CV_8S);
    randn(noise, 0, 4);
    add(page, noise, page, noArray(), CV_8U);
    Mat bgr;
    cvtColor(page, bgr, COLOR_GRAY2BGR);

    Mat out = scan::filter(bgr, scan::Filter::BlackWhite), g;
    cvtColor(out, g, COLOR_BGR2GRAY);
    Mat black = g < 128;

    Mat inner;
    erode(heading, inner, getStructuringElement(MORPH_ELLIPSE, Size(9, 9)));
    double head = (double)countNonZero(black & inner) / countNonZero(inner);

    Mat near;
    dilate(black, near, getStructuringElement(MORPH_RECT, Size(5, 5)));
    double ln = (double)countNonZero(near & lines) / countNonZero(lines);

    Mat blank(H, W, CV_8U, Scalar(255)), used;
    dilate(ink < 250, used, getStructuringElement(MORPH_RECT, Size(25, 25)));
    blank.setTo(0, used);
    double paper = (double)countNonZero(blank & ~black) / countNonZero(blank);

    printf("heading %.3f  lines %.3f  paper %.3f\n", head, ln, paper);
    if (argc > 1) { imwrite(argv[1], out); imwrite(std::string(argv[1]) + ".in.jpg", bgr); }
    return 0;
}

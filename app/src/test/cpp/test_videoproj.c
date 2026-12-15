// The stereo picture as a projection layer: which runtime and which frames
// take it, the part of the image each eye is shown, and the surface it is
// drawn on, checked against the quad and cylinder layers it stands in for
#include <stddef.h>

#include "check.h"
#include "xr_videoproj.h"

static void testRuntime(void) {
    // The name the Galaxy XR's runtime gives, and anything that carries on
    // from it
    CHECK(videoProjRuntime("Android XR") == 1);
    CHECK(videoProjRuntime("Android XR Runtime") == 1);
    // Every other runtime keeps the per eye layers
    CHECK(videoProjRuntime("Oculus") == 0);
    CHECK(videoProjRuntime("Meta Horizon OpenXR") == 0);
    CHECK(videoProjRuntime("PICO OpenXR Runtime") == 0);
    CHECK(videoProjRuntime("Android") == 0);
    CHECK(videoProjRuntime("android xr") == 0);
    CHECK(videoProjRuntime(" Android XR") == 0);
    CHECK(videoProjRuntime("") == 0);
    CHECK(videoProjRuntime(NULL) == 0);
}

static void testRoute(void) {
    // Every combination against the rule written out: only a gated session in
    // passthrough with a stereo picture drawn as two eyes
    for (int gate = 0; gate < 2; gate++) {
        for (int pass = 0; pass < 2; pass++) {
            for (int stereo = 0; stereo < 2; stereo++) {
                for (int eyes = 1; eyes <= 2; eyes++) {
                    int want = gate && pass && stereo && eyes == 2;
                    CHECK(videoProjRoute(gate, pass, stereo, eyes) == want);
                }
            }
        }
    }
}

// The rectangle addVideoLayers worked out inline before it moved into the
// helper, kept here word for word so the move is shown to change nothing
static void oldEyeRect(int videoWidth, int stereo, int viewCount, int eyeSwap, int seamInset,
                       int eye, int* outX, int* outW) {
    int half = viewCount == 2 && eyeSwap ? (1 - eye) : eye;
    int x = stereo ? half * videoWidth : 0;
    int w = videoWidth;
    if (stereo && seamInset && w > 2 * 1) {
        x += 1;
        w -= 2 * 1;
    }
    *outX = x;
    *outW = w;
}

static void testEyeRect(void) {
    // By hand: a 1920 picture, each eye its own half less a texel at each end
    int x = -1;
    int w = -1;
    videoEyeRect(1920, 1, 2, 0, 1, 0, &x, &w);
    CHECK(x == 1 && w == 1918);
    videoEyeRect(1920, 1, 2, 0, 1, 1, &x, &w);
    CHECK(x == 1921 && w == 1918);
    // Swapped, each eye reads the other's half
    videoEyeRect(1920, 1, 2, 1, 1, 0, &x, &w);
    CHECK(x == 1921 && w == 1918);
    videoEyeRect(1920, 1, 2, 1, 1, 1, &x, &w);
    CHECK(x == 1 && w == 1918);
    // The 3D switched off: the left half to both eyes, cropped the same, and
    // the swap means nothing with one view
    videoEyeRect(1920, 1, 1, 1, 1, 0, &x, &w);
    CHECK(x == 1 && w == 1918);
    // No stereo chain at all: the whole image, no crop
    videoEyeRect(1920, 0, 1, 0, 1, 0, &x, &w);
    CHECK(x == 0 && w == 1920);
    // The seam knob off
    videoEyeRect(3840, 1, 2, 0, 0, 1, &x, &w);
    CHECK(x == 3840 && w == 3840);

    // Every case against what addVideoLayers did before, down to widths too
    // narrow to crop
    const int widths[] = { 1, 2, 3, 4, 1280, 1920, 3840 };
    for (size_t i = 0; i < sizeof(widths) / sizeof(widths[0]); i++) {
        for (int stereo = 0; stereo < 2; stereo++) {
            for (int eyes = 1; eyes <= 2; eyes++) {
                for (int swap = 0; swap < 2; swap++) {
                    for (int seam = 0; seam < 2; seam++) {
                        for (int eye = 0; eye < eyes; eye++) {
                            int ox = 0;
                            int ow = 0;
                            oldEyeRect(widths[i], stereo, eyes, swap, seam, eye, &ox, &ow);
                            videoEyeRect(widths[i], stereo, eyes, swap, seam ? 1 : 0, eye, &x,
                                         &w);
                            CHECK(x == ox && w == ow);
                        }
                    }
                }
            }
        }
    }

    // The projection route keeps each half in a texture of its own and finds
    // it as x / width: that must be the half the swap routes the eye to, with
    // the crop landing wholly inside it
    for (size_t i = 0; i < sizeof(widths) / sizeof(widths[0]); i++) {
        int width = widths[i];
        for (int swap = 0; swap < 2; swap++) {
            for (int seam = 0; seam < 2; seam++) {
                for (int eye = 0; eye < 2; eye++) {
                    videoEyeRect(width, 1, 2, swap, seam, eye, &x, &w);
                    int half = x / width;
                    int local = x - half * width;
                    CHECK(half == (swap ? 1 - eye : eye));
                    CHECK(local >= 0 && local + w <= width);
                    CHECK(local == (seam && width > 2 ? 1 : 0));
                }
            }
        }
    }
}

// A screen off to one side, turned toward the viewer and tipped down a little,
// so nothing lines up with an axis by accident
static XrPosef testScreen(void) {
    Vec3 up = { 0.0f, 1.0f, 0.0f };
    Vec3 side = { 1.0f, 0.0f, 0.0f };
    XrPosef pose;
    pose.orientation = quatMul(axisAngleQuat(up, 0.5f), axisAngleQuat(side, -0.15f));
    pose.position.x = -1.2f;
    pose.position.y = 1.4f;
    pose.position.z = -2.3f;
    return pose;
}

static Vec3 placed(XrPosef pose, Vec3 local) {
    Vec3 turned = quatRotate(pose.orientation, local);
    Vec3 out = { pose.position.x + turned.x, pose.position.y + turned.y,
                 pose.position.z + turned.z };
    return out;
}

static void checkVertex(const float* vert, Vec3 where, float s, float t) {
    CHECK_NEAR(vert[0], where.x, 1e-4);
    CHECK_NEAR(vert[1], where.y, 1e-4);
    CHECK_NEAR(vert[2], where.z, 1e-4);
    CHECK_NEAR(vert[3], s, 1e-6);
    CHECK_NEAR(vert[4], t, 1e-6);
}

static void testFlatSurface(void) {
    // The quad layer: centred on the pose, in its xy plane, width by height,
    // the image's left edge on the left and its top row on top
    XrPosef screen = testScreen();
    float width = 3.0f;
    float height = width * 9.0f / 16.0f;
    float s0 = 1921.0f / 3840.0f;
    float s1 = 3839.0f / 3840.0f;
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int count = videoProjSurface(screen, width, height, 5.0f, 0, s0, s1, verts);
    CHECK(count == 4);
    Vec3 topLeft = { -width * 0.5f, height * 0.5f, 0.0f };
    Vec3 bottomLeft = { -width * 0.5f, -height * 0.5f, 0.0f };
    Vec3 topRight = { width * 0.5f, height * 0.5f, 0.0f };
    Vec3 bottomRight = { width * 0.5f, -height * 0.5f, 0.0f };
    checkVertex(verts + 0 * VIDEO_PROJ_VERTEX_FLOATS, placed(screen, topLeft), s0, 1.0f);
    checkVertex(verts + 1 * VIDEO_PROJ_VERTEX_FLOATS, placed(screen, bottomLeft), s0, 0.0f);
    checkVertex(verts + 2 * VIDEO_PROJ_VERTEX_FLOATS, placed(screen, topRight), s1, 1.0f);
    checkVertex(verts + 3 * VIDEO_PROJ_VERTEX_FLOATS, placed(screen, bottomRight), s1, 0.0f);
}

// Where the cylinder layer addVideoLayers builds puts the image point u, v
// (v down the picture), worked from the layer's own definition: the pose a
// radius behind the surface, the visible arc centred on its -z and growing
// both ways, and a height of radius times the angle over the aspect ratio
static Vec3 cylinderLayerPoint(XrPosef screen, float width, float height, float radius,
                               float u, float v) {
    Vec3 axisLocal = { 0.0f, 0.0f, radius };
    Vec3 axisAt = placed(screen, axisLocal);
    XrPosef axis = screen;
    axis.position.x = axisAt.x;
    axis.position.y = axisAt.y;
    axis.position.z = axisAt.z;
    float centralAngle = cylinderAngle(width, radius);
    float aspectRatio = width / height;
    float layerHeight = radius * centralAngle / aspectRatio;
    float angle = (u - 0.5f) * centralAngle;
    Vec3 local = { radius * sinf(angle), (0.5f - v) * layerHeight, -radius * cosf(angle) };
    return placed(axis, local);
}

static void checkCylinder(float width, float radius) {
    XrPosef screen = testScreen();
    float height = width * 9.0f / 16.0f;
    float s0 = 1.0f / 3840.0f;
    float s1 = 1919.0f / 3840.0f;
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int count = videoProjSurface(screen, width, height, radius, 1, s0, s1, verts);
    CHECK(count == VIDEO_PROJ_MAX_VERTICES);
    for (int i = 0; i < count; i++) {
        const float* vert = verts + i * VIDEO_PROJ_VERTEX_FLOATS;
        float u = (float)(i / 2) / (float)VIDEO_PROJ_SEGMENTS;
        float v = (float)(i % 2);
        checkVertex(vert, cylinderLayerPoint(screen, width, height, radius, u, v),
                    s0 + (s1 - s0) * u, 1.0f - v);
    }
    // The middle column is the screen pose's own vertical line
    const float* mid = verts + VIDEO_PROJ_SEGMENTS * VIDEO_PROJ_VERTEX_FLOATS;
    float fit = cylinderFit(width, radius);
    Vec3 midTop = { 0.0f, height * 0.5f * fit, 0.0f };
    checkVertex(mid, placed(screen, midTop), (s0 + s1) * 0.5f, 1.0f);
}

static void testCurvedSurface(void) {
    // Gently curved, 4x the distance
    checkCylinder(3.0f, 10.0f);
    // Wrapped round at the distance itself
    checkCylinder(3.0f, 2.5f);
    // Wider than a full turn, so held under one and drawn smaller, the height
    // coming down with the width the way the cylinder layer's does
    checkCylinder(20.0f, 2.5f);
}

static void testEyeSize(void) {
    int w = -1;
    int h = -1;
    // The shipped 140 percent of a Quest 3's recommendation, well under its max
    videoProjEyeSize(1680, 1760, 4096, 4096, 1680, 1760, VIDEO_PROJ_EYE_PERCENT, &w, &h);
    CHECK(w == 2352 && h == 2464);
    // Against the standard tier's room cap, which it must never fall under
    videoProjEyeSize(2000, 2000, 4096, 4096, 1760, 1760, 140, &w, &h);
    CHECK(w == 2800 && h == 2800);
    // The max on one side brings both down by the same amount, so the
    // recommendation's shape is kept
    videoProjEyeSize(3000, 2500, 3600, 8192, 1760, 1760, 140, &w, &h);
    CHECK(w == 3600 && h == 3000);
    videoProjEyeSize(2500, 3000, 8192, 3600, 1760, 1760, 140, &w, &h);
    CHECK(w == 3000 && h == 3600);
    // Both maxes in play, the tighter one wins
    videoProjEyeSize(2000, 2000, 2400, 2200, 1000, 1000, 140, &w, &h);
    CHECK(w == 2200 && h == 2200);
    // A runtime that gives no max is not capped
    videoProjEyeSize(2000, 1000, 0, 0, 1000, 500, 300, &w, &h);
    CHECK(w == 6000 && h == 3000);
    // The knob's floor: half the recommendation, held up by the room's size
    videoProjEyeSize(1680, 1760, 4096, 4096, 1680, 1760, VIDEO_PROJ_EYE_PERCENT_MIN, &w, &h);
    CHECK(w == 1680 && h == 1760);
    videoProjEyeSize(3000, 3000, 4096, 4096, 1280, 1280, VIDEO_PROJ_EYE_PERCENT_MIN, &w, &h);
    CHECK(w == 1500 && h == 1500);
    // A max under the room's size still leaves the room's size, as the room
    // itself would be drawn
    videoProjEyeSize(1680, 1760, 1500, 1500, 1680, 1760, 140, &w, &h);
    CHECK(w == 1680 && h == 1760);
    // A runtime that recommends nothing gets the room's size
    videoProjEyeSize(0, 0, 4096, 4096, 1024, 1024, 140, &w, &h);
    CHECK(w == 1024 && h == 1024);
    videoProjEyeSize(1680, 0, 4096, 4096, 1024, 1024, 140, &w, &h);
    CHECK(w == 1024 && h == 1024);

    // Every sweep stays inside the max and over the room's size, and the
    // two sides keep the recommendation's shape to within a pixel's rounding
    const int recs[][2] = { { 1680, 1760 }, { 1920, 1920 }, { 2064, 2208 }, { 2800, 2800 },
                            { 3552, 3840 } };
    const int maxes[][2] = { { 0, 0 }, { 4096, 4096 }, { 3000, 3200 }, { 8192, 8192 } };
    for (size_t r = 0; r < sizeof(recs) / sizeof(recs[0]); r++) {
        for (size_t m = 0; m < sizeof(maxes) / sizeof(maxes[0]); m++) {
            for (int pct = VIDEO_PROJ_EYE_PERCENT_MIN; pct <= VIDEO_PROJ_EYE_PERCENT_MAX;
                    pct += 10) {
                int recW = recs[r][0];
                int recH = recs[r][1];
                int maxW = maxes[m][0];
                int maxH = maxes[m][1];
                videoProjEyeSize(recW, recH, maxW, maxH, 1280, 1280, pct, &w, &h);
                CHECK(w >= 1280 && h >= 1280);
                if (maxW > 0) {
                    CHECK(w <= maxW || w == 1280);
                    CHECK(h <= maxH || h == 1280);
                }
                if (w > 1280 && h > 1280) {
                    double shape = (double)w / h - (double)recW / recH;
                    CHECK(shape > -0.002 && shape < 0.002);
                }
                // Never more than the percent asked for
                CHECK(w <= (recW * pct + 99) / 100 || w == 1280);
            }
        }
    }
}

static void testMipLevels(void) {
    // floor(log2(the longer side)) + 1, by hand for the usual pictures
    CHECK(videoProjMipLevels(1, 1) == 1);
    CHECK(videoProjMipLevels(2, 1) == 2);
    CHECK(videoProjMipLevels(3, 3) == 2);
    CHECK(videoProjMipLevels(4, 1) == 3);
    CHECK(videoProjMipLevels(1280, 720) == 11);
    CHECK(videoProjMipLevels(1920, 1080) == 11);
    CHECK(videoProjMipLevels(2048, 1080) == 12);
    CHECK(videoProjMipLevels(2560, 1440) == 12);
    CHECK(videoProjMipLevels(3840, 2160) == 12);
    CHECK(videoProjMipLevels(4096, 2160) == 13);
    // The longer side decides whichever it is
    CHECK(videoProjMipLevels(720, 1280) == 11);
    // Against the definition for every side up to past 8K: the last level is
    // one texel and the one before it is not
    for (int side = 1; side <= 8200; side++) {
        int levels = videoProjMipLevels(side, 1);
        CHECK((side >> (levels - 1)) == 1);
        CHECK(levels == 1 || (side >> (levels - 2)) > 1);
    }
}

static const float DEG = (float)M_PI / 180.0f;

static XrFovf fovDegrees(float left, float right, float down, float up) {
    XrFovf fov = { left * DEG, right * DEG, up * DEG, down * DEG };
    return fov;
}

static XrPosef poseAt(XrQuaternionf orientation, float x, float y, float z) {
    XrPosef pose;
    pose.orientation = orientation;
    pose.position.x = x;
    pose.position.y = y;
    pose.position.z = z;
    return pose;
}

static XrQuaternionf noTurn(void) {
    XrQuaternionf q = { 0.0f, 0.0f, 0.0f, 1.0f };
    return q;
}

// A head turned and tipped, standing a little off the origin
static XrPosef testEye(void) {
    Vec3 up = { 0.0f, 1.0f, 0.0f };
    Vec3 side = { 1.0f, 0.0f, 0.0f };
    return poseAt(quatMul(axisAngleQuat(up, 0.2f), axisAngleQuat(side, -0.1f)), 0.03f, 1.6f,
                  0.1f);
}

// A headset's view, wider down and to the left than up and to the right
static XrFovf testFull(void) {
    return fovDegrees(-52.0f, 44.0f, -50.0f, 42.0f);
}

static XrFovf untouched(void) {
    XrFovf fov = { 9.0f, 9.0f, 9.0f, 9.0f };
    return fov;
}

static int isUntouched(XrFovf fov) {
    return fov.angleLeft == 9.0f && fov.angleRight == 9.0f && fov.angleUp == 9.0f
            && fov.angleDown == 9.0f;
}

// Every vertex through the very matrices the pass draws with, from a fitted
// view: all of them inside the image, and the furthest out on each side the
// margin's share in from the image's edge
static void checkFramed(const float* verts, int count, XrPosef eye, XrFovf fit, float margin) {
    float proj[16];
    float view[16];
    float viewProj[16];
    projectionFromFov(proj, fit, VIDEO_PROJ_NEAR_M, VIDEO_PROJ_FAR_M);
    viewFromPose(view, eye);
    matMul(viewProj, proj, view);
    float minX = 2.0f;
    float maxX = -2.0f;
    float minY = 2.0f;
    float maxY = -2.0f;
    for (int i = 0; i < count; i++) {
        const float* v = verts + i * VIDEO_PROJ_VERTEX_FLOATS;
        float clip[4];
        for (int row = 0; row < 4; row++) {
            clip[row] = viewProj[row] * v[0] + viewProj[4 + row] * v[1]
                    + viewProj[8 + row] * v[2] + viewProj[12 + row];
        }
        CHECK(clip[3] > 0.0f);
        float x = clip[0] / clip[3];
        float y = clip[1] / clip[3];
        minX = x < minX ? x : minX;
        maxX = x > maxX ? x : maxX;
        minY = y < minY ? y : minY;
        maxY = y > maxY ? y : maxY;
    }
    float edge = 1.0f / (1.0f + 2.0f * margin);
    CHECK_NEAR(maxX, edge, 1e-4);
    CHECK_NEAR(minX, -edge, 1e-4);
    CHECK_NEAR(maxY, edge, 1e-4);
    CHECK_NEAR(minY, -edge, 1e-4);
}

static int strictlyInside(XrFovf fit, XrFovf full) {
    return fit.angleLeft > full.angleLeft && fit.angleRight < full.angleRight
            && fit.angleDown > full.angleDown && fit.angleUp < full.angleUp;
}

static void testFitAhead(void) {
    // A 3 m screen 3 m straight ahead of an eye looking straight at it: the
    // half tangents are 0.5 across and 0.28125 up, each span then widened by
    // the margin's share of itself at both ends
    XrPosef eye = poseAt(noTurn(), 0.0f, 0.0f, 0.0f);
    XrPosef screen = poseAt(noTurn(), 0.0f, 0.0f, -3.0f);
    XrFovf full = fovDegrees(-50.0f, 50.0f, -48.0f, 48.0f);
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int count = videoProjSurface(screen, 3.0f, 3.0f * 9.0f / 16.0f, 5.0f, 0, 0.0f, 1.0f, verts);
    float margin = VIDEO_PROJ_FIT_MARGIN;
    XrFovf fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, margin, &fit) == 1);
    CHECK_NEAR(fit.angleRight, atan(0.5 + margin * 1.0), 1e-6);
    CHECK_NEAR(fit.angleLeft, -atan(0.5 + margin * 1.0), 1e-6);
    CHECK_NEAR(fit.angleUp, atan(0.28125 + margin * 0.5625), 1e-6);
    CHECK_NEAR(fit.angleDown, -atan(0.28125 + margin * 0.5625), 1e-6);
    // Symmetric, and about 55 x 33 degrees of the 100 x 96 view
    CHECK_NEAR(fit.angleLeft, -fit.angleRight, 1e-6);
    CHECK_NEAR(fit.angleDown, -fit.angleUp, 1e-6);
    CHECK(strictlyInside(fit, full));
    CHECK_NEAR((fit.angleRight - fit.angleLeft) / DEG, 54.9, 0.1);
    CHECK_NEAR((fit.angleUp - fit.angleDown) / DEG, 32.6, 0.1);
    checkFramed(verts, count, eye, fit, margin);
}

static void testFitAside(void) {
    // The screen off to the left, turned and tipped, seen from a head that is
    // itself turned and tipped through a lopsided view: the fit comes out
    // lopsided too, inside the view, and frames the screen exactly
    XrPosef eye = testEye();
    XrFovf full = testFull();
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int count = videoProjSurface(testScreen(), 3.0f, 3.0f * 9.0f / 16.0f, 5.0f, 0, 0.0f, 1.0f,
                                 verts);
    XrFovf fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 1);
    CHECK(strictlyInside(fit, full));
    // About 46 degrees left of the eye's middle to 15 right
    CHECK(fabsf(fit.angleLeft + fit.angleRight) > 10.0f * DEG);
    CHECK(fit.angleRight - fit.angleLeft < 0.7f * (full.angleRight - full.angleLeft));
    checkFramed(verts, count, eye, fit, VIDEO_PROJ_FIT_MARGIN);

    // The same screen curved round at its own distance: the strip's ends come
    // forward, and the fit still frames every piece of it
    count = videoProjSurface(testScreen(), 3.0f, 3.0f * 9.0f / 16.0f, 2.5f, 1, 0.0f, 1.0f, verts);
    CHECK(count == VIDEO_PROJ_MAX_VERTICES);
    fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 1);
    CHECK(strictlyInside(fit, full));
    checkFramed(verts, count, eye, fit, VIDEO_PROJ_FIT_MARGIN);
}

static void testFitClamped(void) {
    // Wider than the view but short: the full view across, fitted up and down
    XrPosef eye = poseAt(noTurn(), 0.0f, 0.0f, 0.0f);
    XrFovf full = testFull();
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int count = videoProjSurface(poseAt(noTurn(), 0.0f, 0.0f, -3.0f), 20.0f, 1.5f, 5.0f, 0, 0.0f,
                                 1.0f, verts);
    XrFovf fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 1);
    CHECK(fit.angleLeft == full.angleLeft);
    CHECK(fit.angleRight == full.angleRight);
    CHECK_NEAR(fit.angleUp, atan(0.25 + VIDEO_PROJ_FIT_MARGIN * 0.5), 1e-6);
    CHECK_NEAR(fit.angleDown, -atan(0.25 + VIDEO_PROJ_FIT_MARGIN * 0.5), 1e-6);

    // Running off the left of the view only, out to 56 degrees against its
    // 52: that edge alone is held
    count = videoProjSurface(poseAt(noTurn(), -3.0f, 0.0f, -3.0f), 3.0f, 1.5f, 5.0f, 0, 0.0f,
                             1.0f, verts);
    fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 1);
    CHECK(fit.angleLeft == full.angleLeft);
    CHECK_NEAR(fit.angleRight, atan(-0.5 + VIDEO_PROJ_FIT_MARGIN * 1.0), 1e-6);
    CHECK_NEAR(fit.angleUp, atan(0.25 + VIDEO_PROJ_FIT_MARGIN * 0.5), 1e-6);
    CHECK(fit.angleRight < full.angleRight);

    // Past all four edges: the screen fills the view, and the full one is drawn
    count = videoProjSurface(poseAt(noTurn(), 0.0f, 0.0f, -2.0f), 40.0f, 30.0f, 5.0f, 0, 0.0f,
                             1.0f, verts);
    fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));

    // Off the side of the view altogether, though in front of the eye
    count = videoProjSurface(poseAt(noTurn(), 10.0f, 0.0f, -1.0f), 1.0f, 0.5f, 5.0f, 0, 0.0f,
                             1.0f, verts);
    fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));

    // Edge on: no width to fit
    Vec3 up = { 0.0f, 1.0f, 0.0f };
    count = videoProjSurface(poseAt(axisAngleQuat(up, (float)M_PI * 0.5f), 0.0f, 0.0f, -3.0f),
                             3.0f, 1.5f, 5.0f, 0, 0.0f, 1.0f, verts);
    fit = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));
}

static void testFitBehind(void) {
    XrFovf full = testFull();
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int count = videoProjSurface(poseAt(noTurn(), 0.0f, 0.0f, -3.0f), 3.0f, 1.5f, 5.0f, 0, 0.0f,
                                 1.0f, verts);
    // The head turned right round, the screen behind it
    Vec3 up = { 0.0f, 1.0f, 0.0f };
    XrPosef away = poseAt(axisAngleQuat(up, (float)M_PI), 0.0f, 0.0f, 0.0f);
    XrFovf fit = untouched();
    CHECK(videoProjFitFov(verts, count, away, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));
    // A 6 m screen with the head turned 70 degrees to the left: its right end
    // is behind the eye's plane while its left end is still in sight
    count = videoProjSurface(poseAt(noTurn(), 0.0f, 0.0f, -3.0f), 6.0f, 1.5f, 5.0f, 0, 0.0f,
                             1.0f, verts);
    XrPosef turned = poseAt(axisAngleQuat(up, 70.0f * DEG), 0.0f, 0.0f, 0.0f);
    fit = untouched();
    CHECK(videoProjFitFov(verts, count, turned, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));
    // Wrapped right round the viewer
    count = videoProjSurface(poseAt(noTurn(), 0.0f, 0.0f, -2.5f), 20.0f, 4.0f, 2.5f, 1, 0.0f,
                             1.0f, verts);
    fit = untouched();
    CHECK(videoProjFitFov(verts, count, poseAt(noTurn(), 0.0f, 0.0f, 0.0f), full,
                          VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));

    // The near plane itself: a vertex on it is not in front, one just past it is
    XrPosef eye = poseAt(noTurn(), 0.0f, 0.0f, 0.0f);
    float small[4 * VIDEO_PROJ_VERTEX_FLOATS] = {
        -0.01f, 0.01f, -0.06f, 0.0f, 1.0f,
        -0.01f, -0.01f, -0.06f, 0.0f, 0.0f,
        0.01f, 0.01f, -0.06f, 1.0f, 1.0f,
        0.01f, -0.01f, -0.06f, 1.0f, 0.0f,
    };
    fit = untouched();
    CHECK(videoProjFitFov(small, 4, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 1);
    small[3 * VIDEO_PROJ_VERTEX_FLOATS + 2] = -VIDEO_PROJ_NEAR_M;
    fit = untouched();
    CHECK(videoProjFitFov(small, 4, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));
    small[3 * VIDEO_PROJ_VERTEX_FLOATS + 2] = 0.5f;
    CHECK(videoProjFitFov(small, 4, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));
    // And nothing at all
    CHECK(videoProjFitFov(small, 0, eye, full, VIDEO_PROJ_FIT_MARGIN, &fit) == 0);
    CHECK(isUntouched(fit));
}

static void testFitMargin(void) {
    // Each side moves out by the margin's share of the span, in tangents, so
    // the span grows by twice it and the middle stays put
    XrPosef eye = testEye();
    XrFovf full = testFull();
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int count = videoProjSurface(testScreen(), 2.0f, 2.0f * 9.0f / 16.0f, 5.0f, 0, 0.0f, 1.0f,
                                 verts);
    XrFovf bare = untouched();
    CHECK(videoProjFitFov(verts, count, eye, full, 0.0f, &bare) == 1);
    checkFramed(verts, count, eye, bare, 0.0f);
    double left0 = tan(bare.angleLeft);
    double right0 = tan(bare.angleRight);
    double down0 = tan(bare.angleDown);
    double up0 = tan(bare.angleUp);
    const float margins[] = { 0.01f, VIDEO_PROJ_FIT_MARGIN, 0.05f, 0.1f };
    for (size_t i = 0; i < sizeof(margins) / sizeof(margins[0]); i++) {
        float m = margins[i];
        XrFovf fit = untouched();
        CHECK(videoProjFitFov(verts, count, eye, full, m, &fit) == 1);
        CHECK(strictlyInside(fit, full));
        double spanX = right0 - left0;
        double spanY = up0 - down0;
        CHECK_NEAR(tan(fit.angleRight) - right0, m * spanX, 1e-5);
        CHECK_NEAR(left0 - tan(fit.angleLeft), m * spanX, 1e-5);
        CHECK_NEAR(tan(fit.angleUp) - up0, m * spanY, 1e-5);
        CHECK_NEAR(down0 - tan(fit.angleDown), m * spanY, 1e-5);
        CHECK_NEAR(tan(fit.angleRight) - tan(fit.angleLeft), (1.0 + 2.0 * m) * spanX, 1e-5);
        checkFramed(verts, count, eye, fit, m);
    }

    // The margin a real image gets: the fraction, plus the edge's pixels on
    // the shorter side, which still comes to nearly that many pixels once the
    // widened span is spread over the image
    CHECK_NEAR(videoProjFitMargin(2000, 2400), VIDEO_PROJ_FIT_MARGIN + 2.0 / 2000.0, 1e-7);
    CHECK_NEAR(videoProjFitMargin(2400, 2000), VIDEO_PROJ_FIT_MARGIN + 2.0 / 2000.0, 1e-7);
    CHECK_NEAR(videoProjFitMargin(0, 0), VIDEO_PROJ_FIT_MARGIN, 1e-9);
    for (int side = 800; side <= 4096; side += 8) {
        float m = videoProjFitMargin(side, side + 100);
        double plain = VIDEO_PROJ_FIT_MARGIN / (1.0 + 2.0 * VIDEO_PROJ_FIT_MARGIN) * side;
        double padPx = m / (1.0 + 2.0 * m) * side;
        CHECK(padPx - plain > VIDEO_PROJ_FIT_EDGE_PX * 0.9);
    }
}

static void testFitStrip(void) {
    // The quad, and the same flat screen cut into the 64 pieces a cylinder
    // gets: the points along its straight edges add nothing, so the fit is
    // the same
    XrPosef eye = testEye();
    XrFovf full = testFull();
    XrPosef screen = testScreen();
    float width = 3.0f;
    float height = width * 9.0f / 16.0f;
    float quad[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int quadCount = videoProjSurface(screen, width, height, 5.0f, 0, 0.0f, 1.0f, quad);
    CHECK(quadCount == 4);
    float strip[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    int stripCount = 0;
    for (int i = 0; i <= VIDEO_PROJ_SEGMENTS; i++) {
        float u = (float)i / (float)VIDEO_PROJ_SEGMENTS;
        for (int row = 0; row < 2; row++) {
            Vec3 p = screenPoint(u, (float)row, screen, width, height, 5.0f, 0);
            float* vert = strip + stripCount * VIDEO_PROJ_VERTEX_FLOATS;
            vert[0] = p.x;
            vert[1] = p.y;
            vert[2] = p.z;
            vert[3] = u;
            vert[4] = 1.0f - (float)row;
            stripCount++;
        }
    }
    CHECK(stripCount == VIDEO_PROJ_MAX_VERTICES);
    XrFovf fromQuad = untouched();
    XrFovf fromStrip = untouched();
    CHECK(videoProjFitFov(quad, quadCount, eye, full, VIDEO_PROJ_FIT_MARGIN, &fromQuad) == 1);
    CHECK(videoProjFitFov(strip, stripCount, eye, full, VIDEO_PROJ_FIT_MARGIN, &fromStrip) == 1);
    CHECK_NEAR(fromStrip.angleLeft, fromQuad.angleLeft, 1e-6);
    CHECK_NEAR(fromStrip.angleRight, fromQuad.angleRight, 1e-6);
    CHECK_NEAR(fromStrip.angleDown, fromQuad.angleDown, 1e-6);
    CHECK_NEAR(fromStrip.angleUp, fromQuad.angleUp, 1e-6);

    // And the real curved strip on a curve so slight it is all but flat
    // comes to the quad's fit
    XrFovf nearlyFlat = untouched();
    stripCount = videoProjSurface(screen, width, height, 1000.0f, 1, 0.0f, 1.0f, strip);
    CHECK(videoProjFitFov(strip, stripCount, eye, full, VIDEO_PROJ_FIT_MARGIN, &nearlyFlat) == 1);
    CHECK_NEAR(nearlyFlat.angleLeft, fromQuad.angleLeft, 1e-3);
    CHECK_NEAR(nearlyFlat.angleRight, fromQuad.angleRight, 1e-3);
    CHECK_NEAR(nearlyFlat.angleDown, fromQuad.angleDown, 1e-3);
    CHECK_NEAR(nearlyFlat.angleUp, fromQuad.angleUp, 1e-3);
}

static void testStereoInput(void) {
    int w, h;
    videoInputSize(DEPTH_MODE_FULL_SBS, 7680, 2160, &w, &h);
    CHECK(w == 3840 && h == 2160);
    CHECK_NEAR(videoInputAspect(DEPTH_MODE_FULL_SBS, 2, w, h), 9.0/16, 1e-6);
    CHECK_NEAR(videoInputAspect(DEPTH_MODE_FULL_SBS, 1, w, h), 9.0/32, 1e-6);
    videoInputSize(DEPTH_MODE_HALF_SBS, 3840, 2160, &w, &h);
    CHECK(w == 1920 && h == 2160);
    CHECK_NEAR(videoInputAspect(DEPTH_MODE_HALF_SBS, 2, w, h), 9.0/16, 1e-6);
    videoInputSize(DEPTH_MODE_TOP_BOTTOM, 3840, 2160, &w, &h);
    CHECK(w == 3840 && h == 1080);
    CHECK_NEAR(videoInputAspect(DEPTH_MODE_TOP_BOTTOM, 2, w, h), 9.0/16, 1e-6);
    float decoder[] = {1,0,0,0, 0,-1,0,0, 0,0,1,0, 0,1,0,1};
    float result[16];
    for (int mode = DEPTH_MODE_MODEL; mode <= DEPTH_MODE_TOP_BOTTOM; mode++) {
        for (int eye = 0; eye <= 1; eye++) {
            CHECK(videoInputMatrix(mode, 1, eye, decoder, result) == decoder);
            const float* m = videoInputMatrix(mode, 2, eye, decoder, result);
            if (mode == DEPTH_MODE_MODEL) {
                CHECK(m == decoder);
                continue;
            }
            int vertical = mode == DEPTH_MODE_TOP_BOTTOM;
            CHECK_NEAR(m[0], vertical ? 1 : 0.5, 1e-6);
            CHECK_NEAR(m[5], vertical ? -0.5 : -1, 1e-6);
            CHECK_NEAR(m[12], vertical ? 0 : 0.5 * eye, 1e-6);
            CHECK_NEAR(m[13], vertical ? 0.5 + 0.5 * eye : 1, 1e-6);
        }
    }
}

int main(void) {
    testStereoInput();
    testRuntime();
    testRoute();
    testEyeRect();
    testFlatSurface();
    testCurvedSurface();
    testEyeSize();
    testMipLevels();
    testFitAhead();
    testFitAside();
    testFitClamped();
    testFitBehind();
    testFitMargin();
    testFitStrip();
    return checksDone("xr_videoproj");
}

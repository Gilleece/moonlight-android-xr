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

int main(void) {
    testRuntime();
    testRoute();
    testEyeRect();
    testFlatSurface();
    testCurvedSurface();
    return checksDone("xr_videoproj");
}

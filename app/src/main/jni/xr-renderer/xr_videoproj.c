// The stereo picture as a projection layer, see xr_videoproj.h
#include <string.h>
#include "xr_videoproj.h"

#define ANDROID_XR_NAME "Android XR"

int videoProjRuntime(const char* runtimeName) {
    return runtimeName != NULL
            && strncmp(runtimeName, ANDROID_XR_NAME, sizeof(ANDROID_XR_NAME) - 1) == 0;
}

int videoProjRoute(int gate, int passthrough, int stereo, int eyes) {
    return gate && passthrough && stereo && eyes == 2;
}

void videoEyeRect(int videoWidth, int stereo, int eyes, int eyeSwap, int inset, int eye,
                  int* outX, int* outW) {
    // The swap toggle reroutes which half each eye sees. Any stereo
    // inversion bug found later is then depth or warp, not routing
    int half = eyes == 2 && eyeSwap ? (1 - eye) : eye;
    int x = stereo ? half * videoWidth : 0;
    int w = videoWidth;
    // Both eyes share one chain, side by side, and the compositor's filter
    // reads a texel past the rectangle it is given, which at the seam is
    // the other eye's picture. Both ends come in by a texel, so the two
    // eyes lose the same columns and the crop brings no disparity with it.
    // The flat picture keeps the same crop, so switching moves nothing.
    if (stereo && inset > 0 && w > 2 * inset) {
        x += inset;
        w -= 2 * inset;
    }
    *outX = x;
    *outW = w;
}

int videoProjSurface(XrPosef screen, float width, float height, float radius, int curved,
                     float s0, float s1, float* out) {
    int segments = curved ? VIDEO_PROJ_SEGMENTS : 1;
    int count = 0;
    for (int i = 0; i <= segments; i++) {
        float u = (float)i / (float)segments;
        // Top then bottom of each column, so the strip zigzags across
        for (int row = 0; row < 2; row++) {
            float v = (float)row;
            Vec3 p = screenPoint(u, v, screen, width, height, radius, curved);
            float* vert = out + count * VIDEO_PROJ_VERTEX_FLOATS;
            vert[0] = p.x;
            vert[1] = p.y;
            vert[2] = p.z;
            vert[3] = s0 + (s1 - s0) * u;
            vert[4] = 1.0f - v;
            count++;
        }
    }
    return count;
}

void videoProjEyeSize(int recW, int recH, int maxW, int maxH, int roomW, int roomH,
                      int percent, int* outW, int* outH) {
    int w = roomW;
    int h = roomH;
    if (recW > 0 && recH > 0) {
        double scale = percent / 100.0;
        if (maxW > 0 && recW * scale > maxW) {
            scale = (double)maxW / recW;
        }
        if (maxH > 0 && recH * scale > maxH) {
            scale = (double)maxH / recH;
        }
        w = (int)(recW * scale + 0.5);
        h = (int)(recH * scale + 0.5);
        // The rounding can never carry a side past the max
        if (maxW > 0 && w > maxW) {
            w = maxW;
        }
        if (maxH > 0 && h > maxH) {
            h = maxH;
        }
        if (w < roomW) {
            w = roomW;
        }
        if (h < roomH) {
            h = roomH;
        }
    }
    *outW = w;
    *outH = h;
}

int videoProjMipLevels(int w, int h) {
    int levels = 1;
    for (int side = w > h ? w : h; side > 1; side >>= 1) {
        levels++;
    }
    return levels;
}

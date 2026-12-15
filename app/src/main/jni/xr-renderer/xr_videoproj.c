// The stereo picture as a projection layer, see xr_videoproj.h
#include <math.h>
#include <string.h>
#include "xr_videoproj.h"

int packedStereo(int mode) {
    return mode == DEPTH_MODE_HALF_SBS || mode == DEPTH_MODE_FULL_SBS
            || mode == DEPTH_MODE_TOP_BOTTOM;
}

void videoInputSize(int mode, int w, int h, int* eyeW, int* eyeH) {
    *eyeW = mode == DEPTH_MODE_HALF_SBS || mode == DEPTH_MODE_FULL_SBS ? w / 2 : w;
    *eyeH = mode == DEPTH_MODE_TOP_BOTTOM ? h / 2 : h;
}

// Height divided by width, shared by the picture, furniture and pointer.
float videoInputAspect(int mode, int eyes, int eyeW, int eyeH) {
    float aspect = (float)eyeH / eyeW;
    if (mode == DEPTH_MODE_HALF_SBS || (mode == DEPTH_MODE_FULL_SBS && eyes == 1)) {
        return aspect * 0.5f;
    }
    return mode == DEPTH_MODE_TOP_BOTTOM ? aspect * 2.0f : aspect;
}

const float* videoInputMatrix(int mode, int eyes, int eye, const float* decoder, float* out) {
    if (!packedStereo(mode) || eyes != 2) {
        return decoder;
    }
    float crop[16] = {0};
    crop[0] = crop[5] = crop[10] = crop[15] = 1.0f;
    if (mode == DEPTH_MODE_TOP_BOTTOM) {
        crop[5] = 0.5f;
        // The top half is the left eye. GL texture rows run from bottom to top.
        crop[13] = eye == 0 ? 0.5f : 0.0f;
    }
    else {
        crop[0] = 0.5f;
        crop[12] = eye == 0 ? 0.0f : 0.5f;
    }
    matMul(out, decoder, crop);
    return out;
}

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

float videoProjFitMargin(int eyeW, int eyeH) {
    int side = eyeW < eyeH ? eyeW : eyeH;
    if (side <= 0) {
        return VIDEO_PROJ_FIT_MARGIN;
    }
    return VIDEO_PROJ_FIT_MARGIN + (float)VIDEO_PROJ_FIT_EDGE_PX / (float)side;
}

int videoProjFitFov(const float* verts, int count, XrPosef eyePose, XrFovf full, float margin,
                    XrFovf* out) {
    if (count <= 0) {
        return 0;
    }
    XrQuaternionf undo = quatConj(eyePose.orientation);
    float left = 0.0f;
    float right = 0.0f;
    float down = 0.0f;
    float up = 0.0f;
    for (int i = 0; i < count; i++) {
        const float* vert = verts + i * VIDEO_PROJ_VERTEX_FLOATS;
        Vec3 offset = { vert[0] - eyePose.position.x, vert[1] - eyePose.position.y,
                        vert[2] - eyePose.position.z };
        Vec3 p = quatRotate(undo, offset);
        // Behind the eye, or close enough for the near plane to cut it
        if (!(p.z < -VIDEO_PROJ_NEAR_M)) {
            return 0;
        }
        float tanX = p.x / -p.z;
        float tanY = p.y / -p.z;
        if (i == 0 || tanX < left) {
            left = tanX;
        }
        if (i == 0 || tanX > right) {
            right = tanX;
        }
        if (i == 0 || tanY < down) {
            down = tanY;
        }
        if (i == 0 || tanY > up) {
            up = tanY;
        }
    }
    float padX = (right - left) * margin;
    float padY = (up - down) * margin;
    float wantLeft = atanf(left - padX);
    float wantRight = atanf(right + padX);
    float wantDown = atanf(down - padY);
    float wantUp = atanf(up + padY);
    // The screen covers the whole view, so there is nothing to cut
    if (wantLeft <= full.angleLeft && wantRight >= full.angleRight
            && wantDown <= full.angleDown && wantUp >= full.angleUp) {
        return 0;
    }
    XrFovf fit;
    fit.angleLeft = fmaxf(wantLeft, full.angleLeft);
    fit.angleRight = fminf(wantRight, full.angleRight);
    fit.angleDown = fmaxf(wantDown, full.angleDown);
    fit.angleUp = fminf(wantUp, full.angleUp);
    // Edge on, or off to one side of the view altogether
    if (fit.angleRight - fit.angleLeft < VIDEO_PROJ_FIT_MIN_RAD
            || fit.angleUp - fit.angleDown < VIDEO_PROJ_FIT_MIN_RAD) {
        return 0;
    }
    *out = fit;
    return 1;
}

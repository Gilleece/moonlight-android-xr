// Tuning knobs read over setprop and the frame capture they can request,
// so a headset session can be A/B tested and its warp inputs taken off
// the device for work on a desktop. Debug builds only: polling the property
// store costs syscalls on the frame loop, and a knob left set from one
// session would quietly override the panel in the next, so a release build
// compiles the polling out and only keeps the capture writers.
#include "xr_renderer.h"

#ifdef XR_DEBUG_KNOBS

// Integer valued tuning property, left alone if unset or unparseable
static void propScaled(const char* name, float* target, float scale, long maxRaw) {
    char value[PROP_VALUE_MAX];
    value[0] = '\0';
    if (__system_property_get(name, value) <= 0 || value[0] == '\0') {
        return;
    }
    char* end = NULL;
    long v = strtol(value, &end, 10);
    if (end != value && v >= 0 && v <= maxRaw) {
        *target = v * scale;
    }
}

static void propPercent(const char* name, float* target) {
    propScaled(name, target, 0.01f, 100);
}

void propFlag(const char* name, int* target) {
    char value[PROP_VALUE_MAX];
    value[0] = '\0';
    if (__system_property_get(name, value) <= 0 || value[0] == '\0') {
        return;
    }
    *target = value[0] != '0';
}

// Small integer mode property, left alone if unset or unparseable
static void propInt(const char* name, int* target, long maxRaw) {
    char value[PROP_VALUE_MAX];
    value[0] = '\0';
    if (__system_property_get(name, value) <= 0 || value[0] == '\0') {
        return;
    }
    char* end = NULL;
    long v = strtol(value, &end, 10);
    if (end != value && v >= 0 && v <= maxRaw) {
        *target = (int)v;
    }
}

// The same, saying so in the log when the value moves, so the log of a
// session shows which half of an A/B each stretch of it was
static void propIntEvent(const char* name, int* target, long maxRaw, const char* label) {
    int was = *target;
    propInt(name, target, maxRaw);
    if (*target != was) {
        LOGEV("%s %d", label, *target);
    }
}

// Milliseconds a panel's fade takes, 0 for the shipped length
static void readFadeKnob(XrCtx* ctx) {
    int ms = ctx->fadeKnobMs;
    propInt(PROP_FADE_MS, &ms, FADE_KNOB_MAX_MS);
    if (ms != ctx->fadeKnobMs) {
        ctx->fadeKnobMs = ms;
        ctx->fadeNs = ms > 0 ? ms * 1000000LL : FADE_NS;
        LOGEV("fade knob %d ms", ms);
    }
}

// The knobs the session acts on as it starts, read once before it does
void readStartKnobs(XrCtx* ctx) {
    // Before the first frame, so the splash fades at the length asked for
    readFadeKnob(ctx);
    propInt(PROP_REFRESH, &ctx->refreshKnob, RATE_KNOB_MAX);
    if (ctx->refreshKnob > 0) {
        LOGEV("refresh knob %d Hz", ctx->refreshKnob);
    }
    int perf = ctx->perfLevel;
    propInt(PROP_PERF_LEVEL, &ctx->perfLevel, PERF_LEVEL_BOOST);
    if (ctx->perfLevel != perf) {
        LOGEV("performance level knob %d", ctx->perfLevel);
    }
    // 1 or 0 over the runtime's own answer, so the projection layer route can
    // be tried on a headset that does not need it
    int proj = -1;
    propInt(PROP_PROJVIDEO, &proj, 1);
    if (proj >= 0) {
        ctx->videoProjection = proj;
        ctx->videoProjKnob = 1;
    }
    // Percent of the recommended eye size that route's pass draws at
    int projScale = 0;
    propInt(PROP_PROJSCALE, &projScale, VIDEO_PROJ_EYE_PERCENT_MAX);
    if (projScale >= VIDEO_PROJ_EYE_PERCENT_MIN) {
        ctx->videoProjScalePercent = projScale;
        LOGEV("stereo picture projection scale knob %d percent", projScale);
    }
    char fail[PROP_VALUE_MAX];
    fail[0] = '\0';
    if (__system_property_get(PROP_START_FAIL, fail) > 0 && strcmp(fail, "exit") == 0) {
        ctx->exitKnob = 1;
        LOGEV("exit knob: the session will be asked to end %lld s after it is focused",
              EXIT_KNOB_DELAY_NS / 1000000000LL);
    }
}

// Whether the start is to fail for real at this step, which the step then
// brings about with a request the runtime has to refuse
int startFailKnob(const char* step) {
    char value[PROP_VALUE_MAX];
    value[0] = '\0';
    if (__system_property_get(PROP_START_FAIL, value) <= 0 || strcmp(value, step) != 0) {
        return 0;
    }
    LOGEV("start fail knob: %s will fail", step);
    return 1;
}

// Fires once each time the property is set to a value it has not seen. The
// value becomes the filename tag, so setprop 1, 2, 3 gives three captures.
void pollCaptureRequest(XrCtx* ctx) {
    if (++ctx->capturePollCounter < CAPTURE_POLL_FRAMES) {
        return;
    }
    ctx->capturePollCounter = 0;

    // Hz, 0 for the stream's rate and the frame budget
    int refresh = ctx->refreshKnob;
    propInt(PROP_REFRESH, &refresh, RATE_KNOB_MAX);
    if (refresh != ctx->refreshKnob) {
        setRefreshKnob(ctx, refresh);
    }
    // Maps a second, 0 for the setting
    int depthRate = ctx->depthRateKnob;
    propInt(PROP_DEPTH_RATE, &depthRate, DEPTH_RATE_MAX);
    if (depthRate != ctx->depthRateKnob) {
        ctx->depthRateKnob = depthRate;
        setDepthRate(ctx, depthRate > 0 ? depthRate : ctx->depthRateSetting,
                     depthRate > 0 ? "depth rate knob" : "knob cleared, back to the setting");
    }
    // 0 none, 1 sustained high, 2 boost
    int perf = ctx->perfLevel;
    propInt(PROP_PERF_LEVEL, &perf, PERF_LEVEL_BOOST);
    if (perf != ctx->perfLevel) {
        setPerfLevel(ctx, perf);
    }

    readFadeKnob(ctx);
    // Milliseconds, 0 for none. The stage thread reads them at its next map.
    propIntEvent(PROP_DEPTH_TAU, &ctx->depthTauMs, DEPTH_TAU_MAX_MS, "depth tau ms");
    propIntEvent(PROP_RANGE_TAU, &ctx->rangeTauMs, DEPTH_RANGE_TAU_MAX_MS, "depth range tau ms");
    // 0 off, 1 on, 2 on with a line per capture
    propIntEvent(PROP_DEPTH_CUT, &ctx->depthCutLevel, 2, "depth cut level");
    // The warp's edge fixes, on as shipped but the cubic read, pixels for
    // the fade
    propIntEvent(PROP_SRC_INSET, &ctx->srcInsetOn, 1, "warp source inset");
    propIntEvent(PROP_EDGE_FADE, &ctx->edgeFadePx, EDGE_FADE_MAX_PX, "warp edge fade px");
    propIntEvent(PROP_DEPTH_CUBIC, &ctx->depthCubic, 1, "warp cubic depth");
    propIntEvent(PROP_SEAM_INSET, &ctx->seamInset, 1, "eye seam inset");
    propPercent(PROP_UPSAMPLE_SIGMA, &ctx->upsampleSigmaR);
    propPercent(PROP_DEPTH_SHARP, &ctx->depthSharp);
    propFlag(PROP_OVERLAY, &ctx->overlayVisible);
    propFlag(PROP_UPSAMPLE, &ctx->upsampleEnabled);
    propFlag(PROP_OCCLUSION, &ctx->occlusionEnabled);
    propPercent(PROP_CONVERGENCE, &ctx->convergence);
    // Same tenths of a percent of frame width the preference uses
    propScaled(PROP_SEPARATION, &ctx->separationOverride, 0.001f, 50);
    // Tenths of a metre, the same units the preferences use
    propScaled(PROP_DISTANCE, &ctx->distanceOverride, 0.1f, 80);
    propScaled(PROP_SCREEN, &ctx->screenOverride, 0.1f, 120);
    propPercent(PROP_DEPTH_GLOBAL, &ctx->depthGlobal);
    propScaled(PROP_DEPTH_LOCAL, &ctx->depthLocal, 0.01f, 400);
    // Tenths of a Hz, and half units of speed sensitivity
    propScaled(PROP_POINTER_CUTOFF, &ctx->pointerMinCutoff, 0.1f, 200);
    propScaled(PROP_POINTER_BETA, &ctx->pointerBeta, 0.5f, 100);
    propScaled(PROP_AIM_CUTOFF, &ctx->aimMinCutoff, 0.1f, 200);
    propScaled(PROP_AIM_BETA, &ctx->aimBeta, 0.5f, 100);
    // Millimetres
    propScaled(PROP_BEAM_WIDTH, &ctx->beamWidth, 0.001f, 100);
    // Tenths of a second
    propScaled(PROP_POINTER_WAKE, &ctx->pointerWake, 0.1f, 100);
    propScaled(PROP_POINTER_SLEEP, &ctx->pointerSleep, 0.1f, 600);
    // 0 off, 1 normal, 2 quality, both of them
    propInt(PROP_SHARPEN, &ctx->sharpenMode, 2);
    propInt(PROP_SUPERSAMPLE, &ctx->supersampleMode, 2);
    // 0 forces the glow off, 1 to 100 forces it on at that intensity, and
    // unset leaves the panel in charge. Same trap as the rest of these: one
    // left set from an earlier session quietly overrides the panel.
    propInt(PROP_AMBILIGHT, &ctx->ambiOverride, 100);
    propPercent(PROP_AMBI_SMOOTH, &ctx->ambiSmooth);
    // 0 samples the whole frame, black bars and all, and 1 or unset crops the
    // sample to the picture inside them. Same trap again: one left at 0 from an
    // earlier session quietly turns the detection off.
    propFlag(PROP_LETTERBOX, &ctx->ambiBarDetect);
    // 1 lifts the glow to a steady luma and rolls a dark edge off, as shipped,
    // 0 draws it straight from the sample. Said in the log when it moves.
    propIntEvent(PROP_GLOW_NORM, &ctx->glowNorm, 1, "glow normalisation");
    // 0 forces the room off, a room's style forces that room (1 the home
    // theater, 2 the grand cinema, 3 synthwave), and unset leaves the picker
    // in charge. A room only comes up if it is the one resident, which is the
    // one last picked: any other leaves the void in its place.
    propInt(PROP_ROOM, &ctx->roomOverride, ROOM_STYLE_LAST);
    // Percent, both of them, and 0 hands the value back to the room. The scale
    // reaches the baked rooms only, and moving it rebuilds the geometry, so it
    // is not a knob to sit on a slider.
    propScaled(PROP_ROOM_SCALE, &ctx->roomScaleOverride, 0.01f, 400);
    propScaled(PROP_ROOM_DIM, &ctx->roomDimOverride, 0.01f, 200);

    if (ctx->captureDir[0] == '\0') {
        return;
    }

    char value[PROP_VALUE_MAX];
    value[0] = '\0';
    if (__system_property_get(CAPTURE_PROP, value) <= 0 || value[0] == '\0') {
        return;
    }
    if (strcmp(value, ctx->lastCaptureTag) == 0) {
        return;
    }
    strncpy(ctx->lastCaptureTag, value, sizeof(ctx->lastCaptureTag) - 1);
    strncpy(ctx->captureTag, value, sizeof(ctx->captureTag) - 1);
    ctx->captureRequested = 1;
    LOGI("capture: request %s", ctx->captureTag);
}

#else

// A release build reads no properties at all. Every knob keeps the value the
// panel or the preferences gave it, and a capture can only be taken from a
// debug build.
void readStartKnobs(XrCtx* ctx) {
    (void)ctx;
}

int startFailKnob(const char* step) {
    (void)step;
    return 0;
}

void propFlag(const char* name, int* target) {
    (void)name;
    (void)target;
}

void pollCaptureRequest(XrCtx* ctx) {
    (void)ctx;
}

#endif

void writeCapture(XrCtx* ctx, const char* what, const void* data, size_t bytes) {
    if (data == NULL) {
        return;
    }
    char path[512];
    snprintf(path, sizeof(path), "%s/cap_%s_%s.raw", ctx->captureDir, ctx->captureTag, what);
    FILE* f = fopen(path, "wb");
    if (f == NULL) {
        LOGE("capture: cannot write %s", path);
        return;
    }
    size_t written = fwrite(data, 1, bytes, f);
    fclose(f);
    LOGI("capture: %s %zu bytes", path, written);
}

// Reads back the depth texture the warp actually sampled this frame, so the
// captured warp can be reproduced exactly rather than approximately. Depth is
// the alpha channel, the rgb alongside it is the guide.
void writeCaptureDepthTexture(XrCtx* ctx) {
    const int w = ctx->depthTexW;
    const int h = ctx->depthTexH;
    const int count = w * h;
    unsigned char* rgba = malloc((size_t)count * 4);
    unsigned char* red = malloc((size_t)count);
    if (rgba == NULL || red == NULL) {
        free(rgba);
        free(red);
        return;
    }

    waitForDepthSlot(ctx);
    GLuint fbo = 0;
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                           ctx->depthTextures[ctx->depthReadIndex], 0);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        for (int i = 0; i < count; i++) {
            red[i] = rgba[i * 4 + 3];
        }
        writeCapture(ctx, "depthtex", red, (size_t)count);
        writeCapture(ctx, "guidetex", rgba, (size_t)count * 4);
        // The map's size, since it is no longer always square, then the part
        // of the frame it covers, which is all of it. tools/warp_lab.py reads
        // this to shape the other files.
        float shape[6] = { (float)w, (float)h, 0.0f, 0.0f, 1.0f, 1.0f };
        writeCapture(ctx, "depthrect", shape, sizeof(shape));
    }
    else {
        LOGW("capture: depth texture not readable");
    }
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDeleteFramebuffers(1, &fbo);
    free(rgba);
    free(red);
}

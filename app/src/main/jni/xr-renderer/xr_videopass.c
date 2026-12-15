// The stereo picture as one two view projection layer. Android XR shows a
// frame with a LEFT and a RIGHT layer in it without the passthrough blend,
// quads and cylinders alike, with xrEndFrame succeeding (#18), and blends a
// projection layer like any other. So on that runtime, with passthrough on
// and the 3D drawing two eyes, the warp draws into textures of its own, one
// per eye, in place of the video swapchain, and every display frame this pass
// draws each eye's picture onto the screen where the quad or the cylinder
// would have shown it, from where the eyes are, over a clear to nothing. Its
// layer goes up in the eyes' place, alpha blended, so the glow behind it and
// the room round it still show. Every other layer stays as it was.
//
// Every display frame rather than every video frame, as the controller models
// are: the compositor only turns an image with the head, so one drawn for a
// picture standing still would lag a lean, and would not follow the screen
// while it is moved. That is also why the warp draws into textures of its
// own here: this pass reads the picture on frames the warp never ran, and a
// swapchain image may not be read once it has been released.
//
// Each eye is drawn from a view cut down to the screen with a small margin,
// handed to the compositor with the image, rather than the whole field of
// view: drawn across the full view, a screen covering half of it got half the
// image's pixels and was stretched back up by the compositor, a second
// resample that softened it. Fitted, nearly all of the image goes on the
// picture. Whatever minifying is left, a 4K picture or a screen far off, is
// caught by a mip chain per eye, built once a video frame and read trilinear
// and anisotropic, and the screen's edge is drawn multisampled.
#include "xr_renderer.h"
#include "xr_shaders.h"

// Anisotropy for a screen seen at a slant, and samples for its edge, each up
// to what the driver offers
#define VIDEO_PROJ_ANISOTROPY_MAX 8.0f
#define VIDEO_PROJ_SAMPLES 4

// The fitted view goes in the log when it first comes, then when either side
// moves this far, in degrees, or it goes over to the full view or back, and
// no more often than the gap
#define VIDEO_PROJ_FIT_SAID_DEG 5.0f
#define VIDEO_PROJ_FIT_SAID_GAP_NS 2000000000LL

// Draws into a texture multisampled where the driver offers it, resolved as
// the pass ends, with no buffer of its own to make
static PFNGLFRAMEBUFFERTEXTURE2DMULTISAMPLEEXTPROC framebufferTexture2DMultisample;

int videoProjWanted(XrCtx* ctx, int eyes) {
    return !ctx->videoProjFailed
            && videoProjRoute(ctx->videoProjection, ctx->passthrough,
                              ctx->stereoMode != DEPTH_MODE_OFF, eyes);
}

// Everything the route draws with, each step able to fail. Whatever was made
// before a failure is left for the teardown.
static int setupVideoProjection(XrCtx* ctx) {
    GLuint vs = compileShader(GL_VERTEX_SHADER, VIDEO_PROJ_VERTEX_SRC);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, VIDEO_PROJ_FRAGMENT_SRC);
    if (vs == 0 || fs == 0) {
        glDeleteShader(vs);
        glDeleteShader(fs);
        return 0;
    }
    GLuint program = glCreateProgram();
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glBindAttribLocation(program, 0, "a_position");
    glBindAttribLocation(program, 1, "a_texcoord");
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint linked = 0;
    glGetProgramiv(program, GL_LINK_STATUS, &linked);
    if (!linked) {
        char log[512];
        glGetProgramInfoLog(program, sizeof(log), NULL, log);
        LOGE("stereo picture program link failed: %s", log);
        glDeleteProgram(program);
        return 0;
    }
    ctx->videoProjProgram = program;
    ctx->videoProjViewProjUniform = glGetUniformLocation(program, "u_viewproj");
    ctx->videoProjClampUniform = glGetUniformLocation(program, "u_clamp");
    glUseProgram(program);
    glUniform1i(glGetUniformLocation(program, "u_picture"), 0);

    // The two halves the video swapchain would have held, a texture each, so
    // the mip chain built under each never mixes in the other eye. Plain RGBA
    // rather than sRGB, so a sample hands back the gamma encoded values the
    // warp wrote, which go on into the sRGB swapchain unchanged as they did
    // through the quads. Trilinear and clamped.
    ctx->videoProjMipLevels = videoProjMipLevels(ctx->videoWidth, ctx->videoHeight);
    ctx->videoProjAnisotropy = ctx->anisotropyMost < VIDEO_PROJ_ANISOTROPY_MAX
            ? ctx->anisotropyMost : VIDEO_PROJ_ANISOTROPY_MAX;
    glGenTextures(ROOM_EYES, ctx->videoProjTextures);
    glActiveTexture(GL_TEXTURE0);
    for (int eye = 0; eye < ROOM_EYES; eye++) {
        glBindTexture(GL_TEXTURE_2D, ctx->videoProjTextures[eye]);
        // Whatever an earlier call left behind, so the check below is this one's
        for (int i = 0; i < 8 && glGetError() != GL_NO_ERROR; i++) {
        }
        glTexStorage2D(GL_TEXTURE_2D, ctx->videoProjMipLevels, GL_RGBA8, ctx->videoWidth,
                       ctx->videoHeight);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        if (ctx->videoProjAnisotropy > 1.0f) {
            glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT,
                            ctx->videoProjAnisotropy);
        }
        GLenum error = glGetError();
        glBindTexture(GL_TEXTURE_2D, 0);
        if (error != GL_NO_ERROR) {
            LOGE("stereo picture texture %dx%d with %d levels refused, GL error 0x%x",
                 ctx->videoWidth, ctx->videoHeight, ctx->videoProjMipLevels, error);
            return 0;
        }
        // Checked on the warp's own framebuffer, which is where it is drawn into
        glBindFramebuffer(GL_FRAMEBUFFER, ctx->fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                               ctx->videoProjTextures[eye], 0);
        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            LOGE("stereo picture texture framebuffer incomplete: 0x%x", status);
            return 0;
        }
    }

    // The layer's image, a half per eye, bigger than the room's so more of
    // the picture's texels survive across the view fitted to it
    int roomW;
    int roomH;
    worldEyeSize(ctx, &roomW, &roomH);
    int eyeW;
    int eyeH;
    videoProjEyeSize(ctx->recommendedEyeWidth, ctx->recommendedEyeHeight, ctx->maxEyeWidth,
                     ctx->maxEyeHeight, roomW, roomH, ctx->videoProjScalePercent, &eyeW, &eyeH);
    if (!createArtSwapchain(ctx, eyeW * ROOM_EYES, eyeH, "create stereo picture swapchain",
                            &ctx->videoProjSwapchain, &ctx->videoProjImages,
                            &ctx->videoProjImageCount)) {
        return 0;
    }
    LOGEV("swapchains alive %d with the stereo picture's", ctx->swapchainsAlive);
    // One surface and no depth, so the colour is all it needs, multisampled
    // where the driver can resolve straight into the swapchain's image
    glGenFramebuffers(1, &ctx->videoProjFbo);
    ctx->videoProjSamples = 0;
    const char* glExts = (const char*)glGetString(GL_EXTENSIONS);
    if (glExts != NULL && strstr(glExts, "GL_EXT_multisampled_render_to_texture") != NULL) {
        framebufferTexture2DMultisample = (PFNGLFRAMEBUFFERTEXTURE2DMULTISAMPLEEXTPROC)
                eglGetProcAddress("glFramebufferTexture2DMultisampleEXT");
        GLint most = 0;
        glGetIntegerv(GL_MAX_SAMPLES_EXT, &most);
        if (framebufferTexture2DMultisample != NULL && most > 1) {
            ctx->videoProjSamples = most < VIDEO_PROJ_SAMPLES ? most : VIDEO_PROJ_SAMPLES;
        }
    }
    if (ctx->timerSupported) {
        pfnGenQueries(2, ctx->videoProjTimerQueries);
    }
    ctx->videoProjEyeWidth = eyeW;
    ctx->videoProjEyeHeight = eyeH;
    return 1;
}

// The first frame that takes the route, before the warp's timer opens, since
// a swapchain made inside that window spoils every sample after it. A session
// that never takes the route makes none of it. One failure is enough: the
// picture stays on the per eye layers for the rest of the session.
int initVideoProjection(XrCtx* ctx) {
    if (ctx->videoProjReady) {
        return 1;
    }
    if (ctx->videoProjFailed || ctx->session == XR_NULL_HANDLE) {
        return 0;
    }
    if (!setupVideoProjection(ctx)) {
        ctx->videoProjFailed = 1;
        LOGEV("stereo picture projection pass could not be set up, the eyes stay on "
              "their own layers");
        return 0;
    }
    ctx->videoProjReady = 1;
    char msaa[16];
    if (ctx->videoProjSamples > 1) {
        snprintf(msaa, sizeof(msaa), "%dx msaa", ctx->videoProjSamples);
    }
    else {
        snprintf(msaa, sizeof(msaa), "no msaa");
    }
    LOGEV("stereo picture projection pass ready at %dx%d per eye, %s, mipmaps, anisotropy "
          "%.0f, from two %dx%d eyes with %d levels; %d percent of the recommended %dx%d",
          ctx->videoProjEyeWidth, ctx->videoProjEyeHeight, msaa,
          (double)ctx->videoProjAnisotropy, ctx->videoWidth, ctx->videoHeight,
          ctx->videoProjMipLevels, ctx->videoProjScalePercent, ctx->recommendedEyeWidth,
          ctx->recommendedEyeHeight);
    return 1;
}

// The picture is drawn where the layers will read it: the video swapchain for
// the per eye layers, or the texture above on the route. A change on a still
// picture, passthrough switched either way, moves it, so the frame already
// latched is drawn again into the other. A session without the gate never
// wants it and never has it, so nothing happens there.
void videoProjFollow(XrCtx* ctx) {
    if (ctx->everRendered && videoProjWanted(ctx, ctx->drawnEyes) != ctx->videoProjActive) {
        ctx->warpRedraw = 1;
    }
}

// Where the warp just drew, said in the log when it moves. An image from
// before the route went off is not shown when it comes back: the pass draws a
// fresh one first.
void videoProjDrawn(XrCtx* ctx, int toProjection) {
    if (toProjection != ctx->videoProjActive) {
        LOGI("stereo picture on %s", toProjection ? "one projection layer"
                                                   : "its per eye layers");
    }
    ctx->videoProjActive = toProjection;
    if (!toProjection) {
        ctx->videoProjRendered = 0;
        // Said again when the route comes back
        ctx->videoProjFitSaid = 0;
    }
}

// Each eye's mip chain, built from the picture the warp has just drawn into
// its top level, once a video frame rather than once a display frame
void videoProjMipmaps(XrCtx* ctx) {
    glActiveTexture(GL_TEXTURE0);
    for (int eye = 0; eye < ROOM_EYES; eye++) {
        glBindTexture(GL_TEXTURE_2D, ctx->videoProjTextures[eye]);
        glGenerateMipmap(GL_TEXTURE_2D);
    }
    glBindTexture(GL_TEXTURE_2D, 0);
}

// Where both eyes are this frame, in the space the picture is placed in
static int locateVideoProjViews(XrCtx* ctx, XrSpace space, XrView* views) {
    XrViewLocateInfo locateInfo = { XR_TYPE_VIEW_LOCATE_INFO };
    locateInfo.viewConfigurationType = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
    locateInfo.displayTime = ctx->predictedDisplayTime;
    locateInfo.space = space;
    XrViewState state = { XR_TYPE_VIEW_STATE };
    for (int eye = 0; eye < ROOM_EYES; eye++) {
        views[eye].type = XR_TYPE_VIEW;
        views[eye].next = NULL;
    }
    uint32_t count = 0;
    if (XR_FAILED(xrLocateViews(ctx->session, &locateInfo, &state, ROOM_EYES, &count, views))
            || count < ROOM_EYES) {
        return 0;
    }
    XrViewStateFlags needed = XR_VIEW_STATE_ORIENTATION_VALID_BIT
            | XR_VIEW_STATE_POSITION_VALID_BIT;
    return (state.viewStateFlags & needed) == needed;
}

// Picks up whichever of the pass's queries has landed, every frame whether it
// drew or not, with the same plausibility filter as the others
static void collectVideoProjTimer(XrCtx* ctx) {
    int other = ctx->videoProjTimerSlot;
    if (!ctx->videoProjTimerPending[other]) {
        return;
    }
    GLuint ready = 0;
    pfnGetQueryObjectuiv(ctx->videoProjTimerQueries[other], GL_QUERY_RESULT_AVAILABLE_EXT,
                         &ready);
    if (ready) {
        GLuint64 elapsed = 0;
        pfnGetQueryObjectui64v(ctx->videoProjTimerQueries[other], GL_QUERY_RESULT_EXT, &elapsed);
        ctx->videoProjTimerPending[other] = 0;
        ctx->videoProjTimerPendingFrames[other] = 0;
        if (elapsed > 0 && elapsed < 50000000ull) {
            ctx->videoProjGpuTotalNs += (int64_t)elapsed;
            ctx->videoProjGpuSamples++;
        }
        else {
            ctx->videoProjGpuDropped++;
        }
    }
    else if (++ctx->videoProjTimerPendingFrames[other] > 90) {
        ctx->videoProjTimerPending[other] = 0;
        ctx->videoProjTimerPendingFrames[other] = 0;
        LOGW("stereo picture: gave up on a GPU timer query that never landed");
    }
}

static float degreesOf(float radians) {
    return radians * 180.0f / (float)M_PI;
}

// The left eye's view in the log, which stands for both: the two differ only
// by the eyes' spacing
static void sayVideoProjFit(XrCtx* ctx, int fitted, XrFovf full, XrFovf drawn) {
    float w = degreesOf(drawn.angleRight - drawn.angleLeft);
    float h = degreesOf(drawn.angleUp - drawn.angleDown);
    int moved = !ctx->videoProjFitSaid || fitted != ctx->videoProjFitSaidFitted
            || fabsf(w - ctx->videoProjFitSaidW) > VIDEO_PROJ_FIT_SAID_DEG
            || fabsf(h - ctx->videoProjFitSaidH) > VIDEO_PROJ_FIT_SAID_DEG;
    if (!moved) {
        return;
    }
    // One held back by the gap is said once the gap has passed
    int64_t now = nowNs();
    if (now - ctx->videoProjFitSaidNs < VIDEO_PROJ_FIT_SAID_GAP_NS) {
        return;
    }
    ctx->videoProjFitSaid = 1;
    ctx->videoProjFitSaidFitted = fitted;
    ctx->videoProjFitSaidW = w;
    ctx->videoProjFitSaidH = h;
    ctx->videoProjFitSaidNs = now;
    float fullW = degreesOf(full.angleRight - full.angleLeft);
    float fullH = degreesOf(full.angleUp - full.angleDown);
    if (fitted) {
        LOGEV("stereo picture view fitted to the screen: %.0f x %.0f deg of %.0f x %.0f",
              (double)w, (double)h, (double)fullW, (double)fullH);
    }
    else {
        LOGEV("stereo picture view at the full %.0f x %.0f deg, the screen fills it or is "
              "out of sight", (double)fullW, (double)fullH);
    }
}

// Keep the route active until the warp has actually redrawn the picture into
// the video swapchain. videoProjFollow requests that redraw even on a still
// frame. In the meantime neither swapchain has a picture we can submit.
static void failVideoProjection(XrCtx* ctx) {
    ctx->videoProjFailed = 1;
    ctx->videoProjRendered = 0;
    LOGEV("stereo picture projection failed, returning to per eye layers");
}

// The pass, every display frame the route is on. A frame the eyes cannot be
// placed on keeps the image it has, with the poses it was drawn from.
void renderVideoProjection(XrCtx* ctx, XrSpace space, XrPosef screen, float width,
                           float height, int curved, int eyeSwap) {
    if (ctx->videoProjReady && ctx->timerSupported) {
        collectVideoProjTimer(ctx);
    }
    XrView views[ROOM_EYES];
    if (!ctx->videoProjActive || ctx->videoProjFailed || ctx->drawnEyes != 2
            || !locateVideoProjViews(ctx, space, views)) {
        return;
    }
    uint32_t index = 0;
    XrSwapchainImageAcquireInfo acquire = { XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO };
    if (!checkXr(xrAcquireSwapchainImage(ctx->videoProjSwapchain, &acquire, &index),
                 "acquire stereo picture image")) {
        failVideoProjection(ctx);
        return;
    }
    XrSwapchainImageWaitInfo wait = { XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO };
    wait.timeout = XR_INFINITE_DURATION;
    XrResult waited = xrWaitSwapchainImage(ctx->videoProjSwapchain, &wait);
    if (!checkXr(waited, "wait for stereo picture image") || waited == XR_TIMEOUT_EXPIRED) {
        // Only a successfully waited image can be drawn into or released.
        failVideoProjection(ctx);
        return;
    }
    XrSwapchainImageReleaseInfo release = { XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO };

    glBindFramebuffer(GL_FRAMEBUFFER, ctx->videoProjFbo);
    GLuint image = ctx->videoProjImages[index].image;
    if (ctx->videoProjSamples > 1) {
        framebufferTexture2DMultisample(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                                        image, 0, ctx->videoProjSamples);
    }
    else {
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, image, 0);
    }
    if (!ctx->videoProjRendered) {
        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        // A driver that offers the multisampled attachment and then refuses it
        // gets the plain one for the rest of the session
        if (status != GL_FRAMEBUFFER_COMPLETE && ctx->videoProjSamples > 1) {
            LOGW("stereo picture framebuffer with %dx msaa incomplete: 0x%x, drawing without",
                 ctx->videoProjSamples, status);
            ctx->videoProjSamples = 0;
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, image, 0);
            status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        }
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            LOGE("stereo picture framebuffer incomplete: 0x%x", status);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            checkXr(xrReleaseSwapchainImage(ctx->videoProjSwapchain, &release),
                    "release incomplete stereo picture image");
            failVideoProjection(ctx);
            return;
        }
    }

    // Open the query only once there is a usable framebuffer to draw into.
    int timing = ctx->timerSupported && !ctx->captureRequested
            && !ctx->videoProjTimerPending[ctx->videoProjTimerSlot];
    if (timing) {
        pfnBeginQuery(GL_TIME_ELAPSED_EXT, ctx->videoProjTimerQueries[ctx->videoProjTimerSlot]);
    }
    // Already gamma encoded, as the warp wrote it, so the write must not
    // encode it a second time
    if (ctx->srgbWriteControl) {
        glDisable(GL_FRAMEBUFFER_SRGB_EXT);
    }
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    glUseProgram(ctx->videoProjProgram);
    glActiveTexture(GL_TEXTURE0);
    float texW = (float)ctx->videoWidth;
    float texH = (float)ctx->videoHeight;
    int inset = ctx->seamInset ? SEAM_INSET_TEXELS : 0;
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    GLsizei stride = VIDEO_PROJ_VERTEX_FLOATS * sizeof(float);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, stride, verts);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, stride, verts + 3);
    glEnableVertexAttribArray(1);
    float margin = videoProjFitMargin(ctx->videoProjEyeWidth, ctx->videoProjEyeHeight);
    XrFovf fullFov[ROOM_EYES];
    int fitted[ROOM_EYES];
    for (int eye = 0; eye < ROOM_EYES; eye++) {
        glViewport(eye * ctx->videoProjEyeWidth, 0, ctx->videoProjEyeWidth,
                   ctx->videoProjEyeHeight);
        // The same part of the image addVideoLayers would hand this eye's
        // quad, swap and seam crop included, read from whichever half's
        // texture that falls in
        int x;
        int w;
        videoEyeRect(ctx->videoWidth, 1, 2, eyeSwap, inset, eye, &x, &w);
        int half = x / ctx->videoWidth;
        x -= half * ctx->videoWidth;
        glBindTexture(GL_TEXTURE_2D, ctx->videoProjTextures[half]);
        int count = videoProjSurface(screen, width, height, ctx->screenRadius, curved,
                                     (float)x / texW, (float)(x + w) / texW, verts);
        glUniform4f(ctx->videoProjClampUniform, ((float)x + 0.5f) / texW, 0.5f / texH,
                    ((float)(x + w) - 0.5f) / texW, 1.0f - 0.5f / texH);
        // The view cut down to the screen, drawn with and handed to the
        // compositor alike, or left whole when the fit says so. The pose stays.
        fullFov[eye] = views[eye].fov;
        fitted[eye] = videoProjFitFov(verts, count, views[eye].pose, fullFov[eye], margin,
                                      &views[eye].fov);
        float proj[16];
        float view[16];
        float viewProj[16];
        projectionFromFov(proj, views[eye].fov, VIDEO_PROJ_NEAR_M, VIDEO_PROJ_FAR_M);
        viewFromPose(view, views[eye].pose);
        matMul(viewProj, proj, view);
        glUniformMatrix4fv(ctx->videoProjViewProjUniform, 1, GL_FALSE, viewProj);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, count);
    }

    if (timing) {
        pfnEndQuery(GL_TIME_ELAPSED_EXT);
        ctx->videoProjTimerPending[ctx->videoProjTimerSlot] = 1;
        ctx->videoProjTimerPendingFrames[ctx->videoProjTimerSlot] = 0;
        ctx->videoProjTimerSlot = 1 - ctx->videoProjTimerSlot;
    }

    // Unbound, since the warp draws into these next
    glBindTexture(GL_TEXTURE_2D, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);

    if (!checkXr(xrReleaseSwapchainImage(ctx->videoProjSwapchain, &release),
                 "release stereo picture image")) {
        failVideoProjection(ctx);
        return;
    }
    for (int eye = 0; eye < ROOM_EYES; eye++) {
        ctx->videoProjViews[eye] = views[eye];
    }
    ctx->videoProjSpace = space;
    ctx->videoProjRendered = 1;
    sayVideoProjFit(ctx, fitted[0], fullFov[0], views[0].fov);
}

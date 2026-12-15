// The stereo picture as one two view projection layer. Android XR shows a
// frame with a LEFT and a RIGHT layer in it without the passthrough blend,
// quads and cylinders alike, with xrEndFrame succeeding (#18), and blends a
// projection layer like any other. So on that runtime, with passthrough on
// and the 3D drawing two eyes, the warp draws into a texture of its own in
// place of the video swapchain, and every display frame this pass draws each
// eye's half of it onto the screen where the quad or the cylinder would have
// shown it, from where the eyes are, over a clear to nothing. Its layer goes
// up in the eyes' place, alpha blended, so the glow behind it and the room
// round it still show. Every other layer stays as it was.
//
// Every display frame rather than every video frame, as the controller models
// are: the compositor only turns an image with the head, so one drawn for a
// picture standing still would lag a lean, and would not follow the screen
// while it is moved. That is also why the warp draws into a texture of its
// own here: this pass reads the picture on frames the warp never ran, and a
// swapchain image may not be read once it has been released.
#include "xr_renderer.h"
#include "xr_shaders.h"

// The clip planes. Nothing it draws is ever at the face or past these.
#define VIDEO_PROJ_NEAR_M 0.05f
#define VIDEO_PROJ_FAR_M 200.0f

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

    // The side by side image the video swapchain would have held. Plain RGBA
    // rather than sRGB, so a sample hands back the gamma encoded values the
    // warp wrote, which go on into the sRGB swapchain unchanged as they did
    // through the quads. Linear and clamped, no mipmaps.
    int texW = ctx->videoWidth * 2;
    glGenTextures(1, &ctx->videoProjTexture);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, ctx->videoProjTexture);
    // Whatever an earlier call left behind, so the check below is this one's
    for (int i = 0; i < 8 && glGetError() != GL_NO_ERROR; i++) {
    }
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, texW, ctx->videoHeight);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    GLenum error = glGetError();
    glBindTexture(GL_TEXTURE_2D, 0);
    if (error != GL_NO_ERROR) {
        LOGE("stereo picture texture %dx%d refused, GL error 0x%x", texW, ctx->videoHeight,
             error);
        return 0;
    }
    // Checked on the warp's own framebuffer, which is where it is drawn into
    glBindFramebuffer(GL_FRAMEBUFFER, ctx->fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                           ctx->videoProjTexture, 0);
    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        LOGE("stereo picture texture framebuffer incomplete: 0x%x", status);
        return 0;
    }

    // The layer's image, the room's size, a half per eye
    int eyeW;
    int eyeH;
    worldEyeSize(ctx, &eyeW, &eyeH);
    if (!createArtSwapchain(ctx, eyeW * ROOM_EYES, eyeH, "create stereo picture swapchain",
                            &ctx->videoProjSwapchain, &ctx->videoProjImages,
                            &ctx->videoProjImageCount)) {
        return 0;
    }
    LOGEV("swapchains alive %d with the stereo picture's", ctx->swapchainsAlive);
    // One surface and no depth, so the colour is all it needs
    glGenFramebuffers(1, &ctx->videoProjFbo);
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
    LOGEV("stereo picture projection pass ready at %dx%d per eye, from %dx%d",
          ctx->videoProjEyeWidth, ctx->videoProjEyeHeight, ctx->videoWidth * 2,
          ctx->videoHeight);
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
    }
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

// The pass, every display frame the route is on. A frame the eyes cannot be
// placed on keeps the image it has, with the poses it was drawn from.
void renderVideoProjection(XrCtx* ctx, XrSpace space, XrPosef screen, float width,
                           float height, int curved, int eyeSwap) {
    if (ctx->videoProjReady && ctx->timerSupported) {
        collectVideoProjTimer(ctx);
    }
    XrView views[ROOM_EYES];
    if (!ctx->videoProjActive || ctx->drawnEyes != 2
            || !locateVideoProjViews(ctx, space, views)) {
        return;
    }
    uint32_t index = 0;
    XrSwapchainImageAcquireInfo acquire = { XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO };
    if (!checkXr(xrAcquireSwapchainImage(ctx->videoProjSwapchain, &acquire, &index),
                 "acquire stereo picture image")) {
        return;
    }
    XrSwapchainImageWaitInfo wait = { XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO };
    wait.timeout = XR_INFINITE_DURATION;
    xrWaitSwapchainImage(ctx->videoProjSwapchain, &wait);

    // Opened with the image in hand, as the room's is
    int timing = ctx->timerSupported && !ctx->captureRequested
            && !ctx->videoProjTimerPending[ctx->videoProjTimerSlot];
    if (timing) {
        pfnBeginQuery(GL_TIME_ELAPSED_EXT, ctx->videoProjTimerQueries[ctx->videoProjTimerSlot]);
    }

    glBindFramebuffer(GL_FRAMEBUFFER, ctx->videoProjFbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                           ctx->videoProjImages[index].image, 0);
    if (!ctx->videoProjRendered) {
        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            LOGE("stereo picture framebuffer incomplete: 0x%x", status);
        }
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
    glBindTexture(GL_TEXTURE_2D, ctx->videoProjTexture);
    float texW = (float)(ctx->videoWidth * 2);
    float texH = (float)ctx->videoHeight;
    int inset = ctx->seamInset ? SEAM_INSET_TEXELS : 0;
    float verts[VIDEO_PROJ_MAX_VERTICES * VIDEO_PROJ_VERTEX_FLOATS];
    GLsizei stride = VIDEO_PROJ_VERTEX_FLOATS * sizeof(float);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, stride, verts);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, stride, verts + 3);
    glEnableVertexAttribArray(1);
    for (int eye = 0; eye < ROOM_EYES; eye++) {
        glViewport(eye * ctx->videoProjEyeWidth, 0, ctx->videoProjEyeWidth,
                   ctx->videoProjEyeHeight);
        // The same part of the image addVideoLayers would hand this eye's
        // quad, swap and seam crop included
        int x;
        int w;
        videoEyeRect(ctx->videoWidth, 1, 2, eyeSwap, inset, eye, &x, &w);
        int count = videoProjSurface(screen, width, height, ctx->screenRadius, curved,
                                     (float)x / texW, (float)(x + w) / texW, verts);
        glUniform4f(ctx->videoProjClampUniform, ((float)x + 0.5f) / texW, 0.5f / texH,
                    ((float)(x + w) - 0.5f) / texW, 1.0f - 0.5f / texH);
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

    // Unbound, since the warp draws into it next
    glBindTexture(GL_TEXTURE_2D, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);

    XrSwapchainImageReleaseInfo release = { XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO };
    xrReleaseSwapchainImage(ctx->videoProjSwapchain, &release);
    for (int eye = 0; eye < ROOM_EYES; eye++) {
        ctx->videoProjViews[eye] = views[eye];
    }
    ctx->videoProjSpace = space;
    ctx->videoProjRendered = 1;
}

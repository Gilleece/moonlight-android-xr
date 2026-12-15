// Where everything around the picture sits and what the ray is over: the
// handles, the buttons under the bar, the panels, and the rows and cells
// on the settings panel.
#include "xr_renderer.h"

// Whether the panels hang against the stand in screen rather than the
// picture, which they do whenever a room is up. The picker, the settings
// panel, the keyboard, the exit prompt and the sheets are all placed and sized
// off it. The bar's row is not: it hangs under the picture as drawn, see
// barFrame.
int furnitureOnStandIn(XrCtx* ctx) {
    return roomEffective(ctx) > 0;
}

// Where that screen is: the picture's own pose outside a room, and the stand
// in's inside one
XrPosef furniturePose(XrCtx* ctx) {
    return furnitureOnStandIn(ctx) ? standInPose() : ctx->screenPose;
}

float furnitureWidth(XrCtx* ctx) {
    return furnitureOnStandIn(ctx) ? STAND_IN_WIDTH_M : ctx->screenWidth;
}

// The same shape as the picture, so the furniture keeps the proportions it has
// outside a room at the same size
float furnitureHeight(XrCtx* ctx) {
    return furnitureWidth(ctx) * videoAspect(ctx);
}

// The frame the bar's row is laid out in. In a room, under the room's picture
// at the size the bar has on the stand in, so a corner drag, the Size row and
// the room's own screen all carry it. Outside one, the picture as drawn: on a
// cylinder held under a full turn that is smaller than the placement, and the
// row follows it there too.
BarFrame barFrame(XrCtx* ctx) {
    float aspect = videoAspect(ctx);
    if (roomEffective(ctx) > 0) {
        return roomBarFrame(ctx->screenPose, ctx->screenWidth * aspect, aspect);
    }
    BarFrame frame;
    memset(&frame, 0, sizeof(frame));
    frame.pose = ctx->screenPose;
    frame.curved = effectiveCurvature(ctx) > 0.01f && ctx->cylinderSupported;
    frame.radius = ctx->screenRadius;
    float fit = frame.curved ? cylinderFit(ctx->screenWidth, ctx->screenRadius) : 1.0f;
    frame.width = ctx->screenWidth * fit;
    frame.height = frame.width * aspect;
    return frame;
}

// Whether a button in the bar's row is there to be hit: the picker, cog,
// keyboard and exit buttons always, the switches once their art has arrived,
// and head aim's only while it can act, which is the only time it is drawn
static int barSlotShown(XrCtx* ctx, int slot) {
    switch (slot) {
        case BAR_SLOT_PAD:
            return ctx->padButtonReady;
        case BAR_SLOT_AIM:
            return ctx->aimButtonReady && headAimCanAct(ctx);
        case BAR_SLOT_RAY:
            return ctx->rayButtonReady;
        case BAR_SLOT_STEREO:
            return ctx->stereoButtonReady;
        default:
            return 1;
    }
}

int barButtonHit(XrCtx* ctx, int slot, float u, float v, const BarFrame* frame) {
    return barSlotShown(ctx, slot) && barSlotHit(slot, u, v, frame->width, frame->height);
}

// How big the corner brackets are, in metres, and 0 where there are none. A
// room hangs its own picture, so only a room that lets it be resized has
// corners, and they are sized off the stand in rather than the picture, so
// they look the same wherever the room hangs it and however small it is.
float cornerSide(XrCtx* ctx) {
    int style = roomEffective(ctx);
    if (style > 0) {
        if (!roomResizable(style)) {
            return 0.0f;
        }
        XrVector3f p = ctx->screenPose.position;
        return roomCornerSide(sqrtf(p.x * p.x + p.y * p.y + p.z * p.z));
    }
    return CORNER_FRAC * ctx->screenWidth;
}

// The curve in force. The panel takes over from the preference the moment it
// is touched, and hands it back when the reset button clears it.
float effectiveCurvature(XrCtx* ctx) {
    return ctx->panelCurve >= 0.0f ? ctx->panelCurve : ctx->prefCurvature;
}

// A room places and sizes its own picture, so every row on the screen tab is
// dead while one is on, and the first tab is the Room tab instead. Which rows
// the panel shows, which the input side has to agree with.
int cogFace(XrCtx* ctx) {
    return ctx->cogTab == COG_TAB_SCREEN && roomEffective(ctx) > 0 ? COG_FACE_ROOM
                                                                    : ctx->cogTab;
}

// Which sheet shows them. In a room every tab is drawn with the Room tab's
// name over the first slot, and the Room tab itself greys its size row where
// the room will not have the picture resized. Outside one, a screen not
// locked to the head has the screen and display tabs with head aim's rows
// greyed, which the room's display tab always has.
int cogArt(XrCtx* ctx) {
    if (ctx->cogTab == COG_TAB_DESKTOP) {
        if (roomEffective(ctx) > 0) return COG_ART_ROOM_DESKTOP;
        if (!ctx->desktop.slot) return COG_TAB_DESKTOP;
        return desktopCount(ctx->desktop.slot) == 2 ? COG_ART_DESKTOP_TWO : COG_ART_DESKTOP_THREE;
    }
    int style = roomEffective(ctx);
    if (style <= 0) {
        if (!ctx->headLockedPref && ctx->cogTab == COG_TAB_SCREEN) {
            return COG_ART_SCREEN_WORLD;
        }
        if (!ctx->headLockedPref && ctx->cogTab == COG_TAB_DISPLAY) {
            return COG_ART_DISPLAY_WORLD;
        }
        return ctx->cogTab;
    }
    if (ctx->cogTab == COG_TAB_DISPLAY) {
        return COG_ART_ROOM_DISPLAY;
    }
    if (ctx->cogTab == COG_TAB_3D) {
        return COG_ART_ROOM_3D;
    }
    if (ctx->cogTab == COG_TAB_PICTURE) {
        return COG_ART_ROOM_PICTURE;
    }
    if (ctx->cogTab == COG_TAB_ABOUT) {
        return COG_ART_ROOM_ABOUT;
    }
    return roomResizable(style) ? COG_ART_ROOM : COG_ART_ROOM_FIXED;
}

// The room the Room tab's rows belong to, or 0 with none up. Only ever a
// style the per room values can be read at.
static int roomFaceStyle(XrCtx* ctx) {
    int style = roomEffective(ctx);
    return style >= ROOM_STYLE_FIRST && style <= ROOM_STYLE_LAST ? style : 0;
}

// How far the screen's face is tipped up or down, in radians. Positive is
// looking up at it.
float screenPitch(XrCtx* ctx) {
    Vec3 back = { 0.0f, 0.0f, 1.0f };
    Vec3 fwd = quatRotate(ctx->screenPose.orientation, back);
    return atan2f(fwd.y, sqrtf(fwd.x * fwd.x + fwd.z * fwd.z));
}

// The three angles the screen is described by, built back into an orientation:
// yaw about world up, then pitch, then roll about the screen's own forward
// axis. Roll goes innermost on purpose. A turn about the forward axis leaves
// that axis where it is, so the pitch and yaw read back untouched however far
// the picture is rolled, which is what lets a drag hold one while recomputing
// the other. Pitch is negated for the same reason the tilt slider negates it:
// turning by +theta about local x takes the face downward.
XrQuaternionf screenOrient(float yaw, float pitch, float roll) {
    Vec3 up = { 0.0f, 1.0f, 0.0f };
    Vec3 right = { 1.0f, 0.0f, 0.0f };
    Vec3 fwd = { 0.0f, 0.0f, 1.0f };
    XrQuaternionf q = quatMul(axisAngleQuat(up, yaw), axisAngleQuat(right, -pitch));
    return quatNorm(quatMul(q, axisAngleQuat(fwd, roll)));
}

// How far the screen is twisted about the axis it faces along, in radians.
// Positive raises its right edge. Measured by undoing the yaw and pitch rather
// than by reading how high the right edge sits, since those two only agree
// while the screen is level, and this one comes back out of screenOrient
// exactly at any pitch.
float screenRoll(XrCtx* ctx) {
    XrQuaternionf q = ctx->screenPose.orientation;
    Vec3 back = { 0.0f, 0.0f, 1.0f };
    Vec3 fwd = quatRotate(q, back);
    float yaw = atan2f(fwd.x, fwd.z);
    XrQuaternionf level = screenOrient(yaw, screenPitch(ctx), 0.0f);
    XrQuaternionf twist = quatMul(quatConj(level), q);
    // A quaternion and its negation are the same rotation, and with the screen
    // turned to face behind the viewer the rebuilt yaw lands on the other one.
    // Without this the answer comes back a full turn out.
    if (twist.w < 0.0f) {
        twist.z = -twist.z;
        twist.w = -twist.w;
    }
    return 2.0f * atan2f(twist.z, twist.w);
}

// The picker floats just in front of the screen, centred on it
XrPosef pickerPose(XrCtx* ctx, float* outWidth, float* outHeight) {
    float width = furnitureWidth(ctx) * PICKER_WIDTH_FRAC;
    *outWidth = width;
    *outHeight = width * (float)PICKER_TEX_H / (float)PICKER_TEX_W;

    XrPosef pose = furniturePose(ctx);
    Vec3 local = { 0.0f, 0.0f, 0.06f };
    Vec3 offset = quatRotate(pose.orientation, local);
    pose.position.x += offset.x;
    pose.position.y += offset.y;
    pose.position.z += offset.z;
    return pose;
}

// The settings panel stands on top of the cog button that opens it, so it
// reads as belonging to that button and leaves the picture clear. The caller
// freezes what this returns for as long as the panel is open: the distance
// slider moves the screen, and a panel that followed it would drag the thumb
// out from under the ray halfway through a drag.
XrPosef cogPanelPose(XrCtx* ctx, float* outWidth, float* outHeight) {
    float frameWidth = furnitureWidth(ctx);
    float width = frameWidth * COG_WIDTH_FRAC;
    if (ctx->desktop.slot) {
        // The flanking quarter-width screens still need legible controls.
        float distance = fabsf(ctx->screenPose.position.z);
        width = fmaxf(width, 0.5f * distance);
    }
    float height = width * (float)COG_TEX_H / (float)COG_TEX_W;
    *outWidth = width;
    *outHeight = height;

    // The button hangs below the screen, so the panel is placed off it rather
    // than off the screen. In a room that is where the button would hang on
    // the stand in, which the panel stays on while the bar follows the picture.
    Vec3 button;
    float side;
    barSlotPlacement(BAR_SLOT_COG, frameWidth, furnitureHeight(ctx), &button, &side);

    Vec3 local;
    local.x = button.x;
    local.y = button.y + side * 0.5f + frameWidth * ENV_GAP_FRAC + height * 0.5f;
    local.z = 0.05f;

    XrPosef pose = furniturePose(ctx);
    Vec3 offset = quatRotate(pose.orientation, local);
    pose.position.x += offset.x;
    pose.position.y += offset.y;
    pose.position.z += offset.z;
    return pose;
}

// The keyboard hangs under the screen, centred on it, in the band the move bar
// lives in. Wider than the settings panel and squarer, so it wants the middle
// rather than a corner. Frozen while it is open, like the settings panel: the
// screen stays draggable behind it and the keys must not move under the ray.
XrPosef kbPanelPose(XrCtx* ctx, float* outWidth, float* outHeight) {
    float frameWidth = furnitureWidth(ctx);
    float width = frameWidth * KB_WIDTH_FRAC;
    float height = width * (float)KB_TEX_H / (float)KB_TEX_W;
    *outWidth = width;
    *outHeight = height;

    Vec3 local;
    local.x = 0.0f;
    // Top edge the same distance under the picture that the bar sits at
    local.y = -(furnitureHeight(ctx) * 0.5f + frameWidth * BAR_GAP_FRAC + height * 0.5f);
    local.z = 0.05f;

    XrPosef pose = furniturePose(ctx);
    Vec3 offset = quatRotate(pose.orientation, local);
    pose.position.x += offset.x;
    pose.position.y += offset.y;
    pose.position.z += offset.z;
    return pose;
}

// Which key a point on the panel is inside, or -1. The rectangles are the
// whole of what this side knows about the layout, so a row of them is all
// there is to search. A blank on the sheet showing is no key at all.
int kbKeyAt(XrCtx* ctx, float u, float v) {
    int found = -1;
    for (int i = 0; i < ctx->kbKeyCount; i++) {
        if (ctx->kbCodes[ctx->kbState][i] == 0) {
            continue;
        }
        const float* r = &ctx->kbKeyRects[i * 4];
        if (u >= r[0] && u <= r[2] && v >= r[1] && v <= r[3]) {
            found = i;
        }
    }
    return found;
}

// Relative aim and the desktop pointer have independent session switches.
static int relativeAimSpace(XrCtx* ctx) {
    return ctx->headLockedPref && roomEffective(ctx) <= 0;
}

int headAimCanAct(XrCtx* ctx) {
    return relativeAimSpace(ctx) || ctx->headPointerSetting;
}

int headControlOn(XrCtx* ctx) {
    return relativeAimSpace(ctx) ? headAimSwitchOn(ctx->headAimSetting, ctx->headAimFlipped)
            : ctx->headPointerSetting && !ctx->headPointerPaused;
}

// Head aim on or off for the rest of the session, from the bar or the Display
// tab. Nothing is stored: the setting is what the next session starts from.
void setHeadAimOn(XrCtx* ctx, int on, const char* from) {
    on = on ? 1 : 0;
    if (!relativeAimSpace(ctx)) {
        ctx->headPointerPaused = !on;
        return;
    }
    if (headControlOn(ctx) == on) {
        return;
    }
    ctx->headAimFlipped = headAimFlipFor(ctx->headAimSetting, on);
    LOGEV("head aim %s from %s", on ? "on" : "off", from);
}

// Live changes never rewrite the startup profile. Always cross a neutral
// frame before returning controls to the pointer, including the face buttons.
static void controllerMode(XrCtx* ctx, int pad, int motion, const char* from) {
    if ((ctx->padMode == pad && ctx->motionMode == motion)) return;
    ctx->play = (PadPlay){0};
    ctx->padMode = pad;
    ctx->motionMode = motion;
    ctx->pointerBlocked = 1;
    ctx->secondaryBlocked = 1;
    ctx->padPutAway = pad || motion;
    ctx->buttonsDown = 0;
    ctx->scrollCarry = 0;
    ctx->filterU.valid = ctx->filterV.valid = 0;
    motionReset(&ctx->motion);
    pointerNudgeReset(&ctx->headAimNudge);
    headAimReset(&ctx->headAim);
    LOGEV("controllers: %s from %s", pad ? "gamepad" : motion ? "motion" : "pointer", from);
    noticePush(&ctx->notices, pad ? TOAST_GAMEPAD_MODE :
               motion ? TOAST_MOTION_MODE : TOAST_POINTER_MODE, 0);
}

void setPadMode(XrCtx* ctx, int on, const char* from) {
    controllerMode(ctx, !!on, 0, from);
}

JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetMotion(JNIEnv* env, jobject thiz,
        jlong handle, jint hand, jint x, jint y, jint acceleration, jint precision,
        jint deadZone, jint precisionMask, jint clutchMask, jboolean start) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (!ctx) return;
    ctx->motionConfig = (MotionConfig){hand == HAND_LEFT ? HAND_LEFT : HAND_RIGHT,
            x, y, acceleration, precision, deadZone, precisionMask, clutchMask};
    if (start) controllerMode(ctx, 0, 1, "startup preference");
}

// The ray on or off for the rest of the session, from the bar or the Display
// tab. Nothing is stored: the setting is what the next session starts from.
void setRayOn(XrCtx* ctx, int on, const char* from) {
    on = on ? 1 : 0;
    if (raySwitchOn(ctx->raySetting, ctx->rayFlipped) == on) {
        return;
    }
    ctx->rayFlipped = rayFlipFor(ctx->raySetting, on);
    LOGEV("ray %s from %s%s", on ? "on" : "off", from,
          on ? "" : ", the dot stays and presses land as before");
}

// Whether one of the panels is up: the settings panel, the picker, the
// keyboard, the exit prompt, the report sheet, the hand lock hint or the Ko-fi
// sheet. The ray comes back for them while it is switched off.
int panelUp(XrCtx* ctx) {
    return ctx->cogOpen || ctx->pickerOpen || ctx->kbOpen || ctx->exitConfirmOpen
            || ctx->reportOpen || ctx->hintOpen || ctx->kofiOpen;
}

// The 3D on or off for the rest of the session, from the bar or the 3D tab.
// Takes effect on the next draw, which is asked for now so a picture standing
// still shows it too. Coming back on with a model running, the warp waits
// flat for a map of what is on screen now rather than picking up with the
// one left from whenever it went off.
void setStereoLive(XrCtx* ctx, int on, const char* from) {
    // Enabling depth returns to the intact source image.
    if (on && ctx->desktop.slot) desktopSwitch(ctx, 0);
    on = on ? 1 : 0;
    if (ctx->stereoMode == DEPTH_MODE_OFF || ctx->stereoLive == on) {
        return;
    }
    ctx->stereoLive = on;
    ctx->warpRedraw = 1;
    ctx->stereoWaiting = on && ctx->stereoMode == DEPTH_MODE_MODEL;
    ctx->stereoWaitIndex = atomic_load_explicit(&ctx->depthStagedIndex, memory_order_acquire);
    ctx->stereoWaitNs = nowNs();
    // The shift test measures again in the new state
    ctx->barTestFramesLogged = 0;
    LOGEV("3d %s from %s", on ? "on" : "off", from);
}

// The prompt stands on the button that opened it, the way the settings panel
// stands on the cog. Frozen for as long as it is up for the same reason: the
// screen can still be dragged behind it, and the two buttons must not move out
// from under the ray on the way to a press.
XrPosef exitPromptPose(XrCtx* ctx, float* outWidth, float* outHeight) {
    float frameWidth = furnitureWidth(ctx);
    float width = frameWidth * EXIT_WIDTH_FRAC;
    float height = width * (float)EXIT_TEX_H / (float)EXIT_TEX_W;
    *outWidth = width;
    *outHeight = height;

    Vec3 button;
    float side;
    barSlotPlacement(BAR_SLOT_EXIT, frameWidth, furnitureHeight(ctx), &button, &side);

    Vec3 local;
    local.x = button.x;
    local.y = button.y + side * 0.5f + frameWidth * ENV_GAP_FRAC + height * 0.5f;
    local.z = 0.05f;

    XrPosef pose = furniturePose(ctx);
    Vec3 offset = quatRotate(pose.orientation, local);
    pose.position.x += offset.x;
    pose.position.y += offset.y;
    pose.position.z += offset.z;
    return pose;
}

// The report sheet stands over the middle of the picture's bottom edge, just
// clear of it, so the keyboard hanging under the picture is right below it
// and the two read as one form. Frozen while it is up, like the prompt.
XrPosef reportSheetPose(XrCtx* ctx, float* outWidth, float* outHeight) {
    float frameWidth = furnitureWidth(ctx);
    float width = frameWidth * REPORT_WIDTH_FRAC;
    float height = width * (float)REPORT_TEX_H / (float)REPORT_TEX_W;
    *outWidth = width;
    *outHeight = height;

    Vec3 local;
    local.x = 0.0f;
    local.y = -furnitureHeight(ctx) * 0.5f + height * 0.5f + frameWidth * 0.01f;
    local.z = 0.06f;

    XrPosef pose = furniturePose(ctx);
    Vec3 offset = quatRotate(pose.orientation, local);
    pose.position.x += offset.x;
    pose.position.y += offset.y;
    pose.position.z += offset.z;
    return pose;
}

// The hand lock hint stands over the middle of the picture, a little in front
// of it, where it is seen whatever the hand is pointing at. Frozen while it is
// up, like the prompt.
XrPosef handHintPose(XrCtx* ctx, float* outWidth, float* outHeight) {
    float width = furnitureWidth(ctx) * HINT_WIDTH_FRAC;
    float height = width * (float)HINT_TEX_H / (float)HINT_TEX_W;
    *outWidth = width;
    *outHeight = height;

    Vec3 local = { 0.0f, 0.0f, 0.06f };
    XrPosef pose = furniturePose(ctx);
    Vec3 offset = quatRotate(pose.orientation, local);
    pose.position.x += offset.x;
    pose.position.y += offset.y;
    pose.position.z += offset.z;
    return pose;
}

// The Ko-fi sheet stands where the hint does, over the middle of the picture
// and a little in front of it. Frozen while it is up, like the prompt.
XrPosef kofiSheetPose(XrCtx* ctx, float* outWidth, float* outHeight) {
    float width = furnitureWidth(ctx) * KOFI_WIDTH_FRAC;
    float height = width * (float)KOFI_TEX_H / (float)KOFI_TEX_W;
    *outWidth = width;
    *outHeight = height;

    Vec3 local = { 0.0f, 0.0f, 0.06f };
    XrPosef pose = furniturePose(ctx);
    Vec3 offset = quatRotate(pose.orientation, local);
    pose.position.x += offset.x;
    pose.position.y += offset.y;
    pose.position.z += offset.z;
    return pose;
}

// Which of the prompt's two buttons a point is on, in the sheet's own
// coordinates. Everything else on it is a question and a background.
int exitPromptZone(float u, float v) {
    if (v < EXIT_BTN_T || v > EXIT_BTN_B) {
        return EXIT_ZONE_NONE;
    }
    if (u >= EXIT_EXIT_L && u <= EXIT_EXIT_R) {
        return EXIT_ZONE_EXIT;
    }
    if (u >= EXIT_CANCEL_L && u <= EXIT_CANCEL_R) {
        return EXIT_ZONE_CANCEL;
    }
    return EXIT_ZONE_NONE;
}

// How many rows a face has, whatever kind they are
int cogTabRowCount(int face) {
    if (face == COG_TAB_DESKTOP) return DESKTOP_ROWS;
    if (face == COG_TAB_SCREEN) {
        return COG_SCREEN_ROW_COUNT;
    }
    if (face == COG_TAB_3D) {
        return COG_ROW3D_COUNT;
    }
    if (face == COG_FACE_ROOM) {
        return COG_ROOM_ROW_COUNT;
    }
    if (face == COG_TAB_PICTURE) {
        return PICTURE_VALUES;
    }
    if (face == COG_TAB_ABOUT) {
        return 0;
    }
    // The option rows, then the glow level track under them
    return COG_DISPLAY_SLIDER_ROW + 1;
}

// Whether a row is a track to drag rather than a row of cells to press
int cogRowIsTrack(int face, int row) {
    if (face == COG_TAB_DESKTOP) return 0;
    if (face == COG_TAB_DISPLAY) {
        return row == COG_DISPLAY_SLIDER_ROW;
    }
    if (face == COG_FACE_ROOM) {
        return row != COG_ROOM_ROW_GLOW && row != COG_ROOM_ROW_LIGHT;
    }
    if (face == COG_TAB_3D) {
        return row == COG_ROW3D_SEPARATION || row == COG_ROW3D_CONVERGENCE;
    }
    return 1;
}

// How many cells a row of cells has, on whichever face it is
int cogRowCells(XrCtx* ctx, int face, int row) {
    if (face == COG_TAB_DESKTOP) {
        if (row == DESKTOP_EDIT) return desktopCount(ctx->desktop.slot);
        return row == DESKTOP_COUNT ? 2 : 3;
    }
    if (face == COG_FACE_ROOM) {
        return COG_ROOM_SWITCH_CELLS;
    }
    if (face == COG_TAB_3D) {
        return row == COG_ROW3D_PRESET ? COG_PRESET_CELLS : COG_STEREO_CELLS;
    }
    return cogOptionCells(row);
}

// Whether a row can do anything here. A dead row is drawn greyed, carries no
// thumb and takes no press, so the art, the layers and the hit test all ask.
int cogRowLive(XrCtx* ctx, int face, int row) {
    if (face == COG_TAB_DESKTOP) {
        return !packedStereo(ctx->stereoMode) && roomEffective(ctx) <= 0
                && (row != DESKTOP_EDIT || ctx->desktop.slot);
    }
    // Curving needs a layer type this runtime may not have
    if (face == COG_TAB_SCREEN && row == COG_SLIDER_CURVE) {
        return ctx->cylinderSupported;
    }
    // Head aim only acts with the screen locked to the head, which on the
    // screen tab is never in a room, since that face is the Room tab there
    if (face == COG_TAB_SCREEN
            && (row == COG_SLIDER_AIM_SENSITIVITY || row == COG_SLIDER_AIM_DEADZONE)) {
        return ctx->headLockedPref;
    }
    if (face == COG_TAB_DISPLAY && row == COG_OPTION_HEAD_AIM) {
        return headAimCanAct(ctx);
    }
    // With stereo off there is nothing for any 3D row to move or switch
    if (face == COG_TAB_3D) {
        return ctx->stereoMode != DEPTH_MODE_OFF
                && (!packedStereo(ctx->stereoMode) || row == COG_ROW3D_SWITCH);
    }
    // A room built around its picture keeps it at the whole of its anchor
    if (face == COG_FACE_ROOM && row == COG_ROOM_ROW_SIZE) {
        return roomResizable(roomFaceStyle(ctx));
    }
    return 1;
}

// Where a slider's thumb sits along its track, 0 at the left end and 1 at the
// right. Read back from the thing the slider controls rather than stored, so
// dragging the screen about cannot leave the panel disagreeing with it.
float cogSliderValue(XrCtx* ctx, int face, int slider) {
    XrVector3f p = ctx->screenPose.position;
    float t = 0.0f;

    if (face == COG_TAB_DISPLAY) {
        // Only one row on this tab has a thumb, so which one it is does not
        // need asking
        t = ctx->ambiIntensity;
    }
    else if (face == COG_FACE_ROOM) {
        // The room showing's own values, so the thumbs move when the picker
        // moves to another room
        int style = roomFaceStyle(ctx);
        if (style == 0) {
            return 0.0f;
        }
        if (slider == COG_ROOM_ROW_BRIGHTNESS) {
            t = lanePlace(ctx->roomBrightness[style], ROOM_BRIGHTNESS_MIN, ROOM_BRIGHTNESS_MAX);
        }
        else if (slider == COG_ROOM_ROW_LIGHT_LEVEL) {
            t = lanePlace(ctx->roomLightLevel[style], ROOM_LIGHT_MIN, ROOM_LIGHT_MAX);
        }
        else if (slider == COG_ROOM_ROW_SIZE) {
            // A quarter of the room's screen at the left end, all of it at the
            // right
            t = lanePlace(roomScreenPercent(ctx, style), ROOM_SCREEN_MIN, ROOM_SCREEN_MAX);
        }
    }
    else if (face == COG_TAB_3D) {
        if (slider == COG_ROW3D_SEPARATION) {
            t = ctx->separationCurrent / COG_SEP_MAX;
        }
        else if (slider == COG_ROW3D_CONVERGENCE) {
            t = ctx->convergence;
        }
    }
    else if (face == COG_TAB_PICTURE) {
        if (slider >= 0 && slider < PICTURE_VALUES) {
            t = lanePlace(ctx->pictureUnits[slider], pictureMin(slider), pictureMax(slider));
        }
    }
    else if (slider == COG_SLIDER_DISTANCE) {
        float d = sqrtf(p.x * p.x + p.y * p.y + p.z * p.z);
        t = (d - COG_DIST_MIN) / (COG_DIST_MAX - COG_DIST_MIN);
    }
    else if (slider == COG_SLIDER_HEIGHT) {
        t = (p.y - COG_HEIGHT_MIN) / (COG_HEIGHT_MAX - COG_HEIGHT_MIN);
    }
    else if (slider == COG_SLIDER_TILT) {
        // Level sits at the middle of the track
        t = (screenPitch(ctx) + COG_TILT_MAX) / (2.0f * COG_TILT_MAX);
    }
    else if (slider == COG_SLIDER_ROTATE) {
        // Reversed against the others: the right hand end turns the picture
        // clockwise, which lowers the right edge that screenRoll counts as
        // positive. Level sits at the middle either way.
        t = (COG_ROLL_MAX - screenRoll(ctx)) / (2.0f * COG_ROLL_MAX);
    }
    else if (slider == COG_SLIDER_CURVE) {
        t = effectiveCurvature(ctx);
    }
    else if (slider == COG_SLIDER_SIZE) {
        t = (ctx->screenWidth - SCREEN_MIN_WIDTH) / (SCREEN_MAX_WIDTH - SCREEN_MIN_WIDTH);
    }
    else if (slider == COG_SLIDER_AIM_SENSITIVITY) {
        t = lanePlace(ctx->headAimSensitivity, HEAD_AIM_SENSITIVITY_MIN,
                      HEAD_AIM_SENSITIVITY_MAX);
    }
    else if (slider == COG_SLIDER_AIM_DEADZONE) {
        t = lanePlace(ctx->headAimDeadZone, HEAD_AIM_DEADZONE_MIN, HEAD_AIM_DEADZONE_MAX);
    }

    return t < 0.0f ? 0.0f : (t > 1.0f ? 1.0f : t);
}

// Applies a point on the track to whatever the row controls. The run the
// thumb travels stops short of the track's ends, where the step buttons are.
void cogApplySlider(XrCtx* ctx, int face, int slider, float pu) {
    float t = cogRunPlace(pu);

    if (face == COG_FACE_ROOM) {
        // Whole units, the ones each preference is stored in, so the thumb
        // shows exactly what gets written when the drag ends. All three are
        // read afresh every frame, so the room changes under the thumb.
        int style = roomFaceStyle(ctx);
        if (style == 0) {
            return;
        }
        if (slider == COG_ROOM_ROW_BRIGHTNESS) {
            ctx->roomBrightness[style] = laneUnits(t, ROOM_BRIGHTNESS_MIN, ROOM_BRIGHTNESS_MAX);
        }
        else if (slider == COG_ROOM_ROW_LIGHT_LEVEL) {
            ctx->roomLightLevel[style] = laneUnits(t, ROOM_LIGHT_MIN, ROOM_LIGHT_MAX);
        }
        else if (slider == COG_ROOM_ROW_SIZE && roomResizable(style)) {
            // About the picture's centre, which the room keeps where it was
            ctx->roomScreen[style] = laneUnits(t, ROOM_SCREEN_MIN, ROOM_SCREEN_MAX);
        }
        return;
    }

    if (face == COG_TAB_DISPLAY) {
        // Five percent steps, so the thumb shows exactly what the preference
        // will be written with when the drag ends
        int units = (int)roundf(t * 20.0f) * 5;
        ctx->ambiIntensity = units / 100.0f;
        return;
    }

    if (face == COG_TAB_PICTURE) {
        // Whole units, so the thumb and the readout show exactly what gets
        // written when the drag ends. The grade is read every frame, so the
        // picture changes under the thumb.
        if (slider >= 0 && slider < PICTURE_VALUES) {
            pictureSet(ctx, slider, laneUnits(t, pictureMin(slider), pictureMax(slider)));
        }
        return;
    }

    if (face == COG_TAB_3D) {
        // Both tracks move something only the 3D shows, so taking hold of
        // either brings it back if it was switched off
        ctx->warpRedraw = 1;
        setStereoLive(ctx, 1, "the 3D tab's tracks");
        if (slider == COG_ROW3D_SEPARATION) {
            // Snapped to the units the preference is stored in, so what the
            // thumb shows is exactly what gets written when the drag ends
            ctx->panelSeparation = separationOf(laneUnits(t, 0, COG_SEP_STEPS));
            ctx->separationCurrent = ctx->panelSeparation;
        }
        else if (slider == COG_ROW3D_CONVERGENCE) {
            // Whole percent, same reason
            int units = (int)roundf(t * 100.0f);
            ctx->convergence = units / 100.0f;
        }
        return;
    }

    // Head aim's two, in the whole units they are stored in, read every
    // frame, so the next turn already goes at what the thumb shows
    if (slider == COG_SLIDER_AIM_SENSITIVITY) {
        ctx->headAimSensitivity = laneUnits(t, HEAD_AIM_SENSITIVITY_MIN,
                                            HEAD_AIM_SENSITIVITY_MAX);
        return;
    }
    if (slider == COG_SLIDER_AIM_DEADZONE) {
        ctx->headAimDeadZone = laneUnits(t, HEAD_AIM_DEADZONE_MIN, HEAD_AIM_DEADZONE_MAX);
        return;
    }

    if (slider == COG_SLIDER_DISTANCE) {
        XrVector3f p = ctx->screenPose.position;
        float d = sqrtf(p.x * p.x + p.y * p.y + p.z * p.z);
        float wanted = COG_DIST_MIN + t * (COG_DIST_MAX - COG_DIST_MIN);
        if (d > 0.01f) {
            // Straight out along the line it already sits on, so only how far
            // away it is changes
            float scale = wanted / d;
            ctx->screenPose.position.x = p.x * scale;
            ctx->screenPose.position.y = p.y * scale;
            ctx->screenPose.position.z = p.z * scale;
            // Keeping the arc the same shape as it moves, same reason as the
            // resize path
            ctx->screenRadius *= scale;
        }
        else {
            // Sitting on top of the viewer, so there is no line to follow and
            // straight ahead is the only sensible answer
            ctx->screenPose.position.x = 0.0f;
            ctx->screenPose.position.y = 0.0f;
            ctx->screenPose.position.z = -wanted;
        }
    }
    else if (slider == COG_SLIDER_HEIGHT) {
        // Straight up and down, so raising the screen does not also bring it
        // nearer the way an arc about the viewer would
        ctx->screenPose.position.y = COG_HEIGHT_MIN + t * (COG_HEIGHT_MAX - COG_HEIGHT_MIN);
    }
    else if (slider == COG_SLIDER_TILT) {
        float target = -COG_TILT_MAX + t * (2.0f * COG_TILT_MAX);
        // Level is worth being able to land on exactly, same as the roll row
        if (fabsf(target) < COG_TILT_SNAP) {
            target = 0.0f;
        }
        // Rebuilt from the three angles rather than turned about the local x
        // axis, which stops being horizontal once the picture has been rolled
        // and would swing it round instead of tipping it. Identical result on
        // a level screen, and it lands on the target in one step.
        Vec3 back = { 0.0f, 0.0f, 1.0f };
        Vec3 fwd = quatRotate(ctx->screenPose.orientation, back);
        float yaw = atan2f(fwd.x, fwd.z);
        float roll = screenRoll(ctx);
        // Position untouched, so it tilts about its own centre rather than
        // swinging around the viewer
        ctx->screenPose.orientation = screenOrient(yaw, target, roll);
    }
    else if (slider == COG_SLIDER_ROTATE) {
        // Dragging right turns the picture clockwise as the viewer sees it,
        // the way a rotate right button does. The forward axis points out at
        // the viewer, so a right handed turn about it reads anticlockwise, and
        // the track runs from +max down to -max to match.
        float target = COG_ROLL_MAX - t * (2.0f * COG_ROLL_MAX);
        // Level is the whole point of the row and the track is far too coarse
        // to land on it by hand, so the middle of it clips to exactly zero
        if (fabsf(target) < COG_ROLL_SNAP) {
            target = 0.0f;
        }
        float delta = target - screenRoll(ctx);
        Vec3 fwd = { 0.0f, 0.0f, 1.0f };
        Vec3 axis = quatRotate(ctx->screenPose.orientation, fwd);
        XrQuaternionf turn = axisAngleQuat(axis, delta);
        // Turning about the axis it already faces along leaves the facing
        // alone, so this only rolls: the tilt and the yaw come back unchanged
        ctx->screenPose.orientation = quatNorm(quatMul(turn, ctx->screenPose.orientation));
    }
    else if (slider == COG_SLIDER_CURVE) {
        ctx->panelCurve = t;
        // The radius updatePlacement would have picked for this curve, so a
        // reseed later agrees with what is on screen now
        XrVector3f p = ctx->screenPose.position;
        float d = sqrtf(p.x * p.x + p.y * p.y + p.z * p.z);
        ctx->screenRadius = d * (1.0f + 3.0f * (1.0f - t));
    }
    else if (slider == COG_SLIDER_SIZE) {
        float wanted = SCREEN_MIN_WIDTH + t * (SCREEN_MAX_WIDTH - SCREEN_MIN_WIDTH);
        if (ctx->screenWidth > 0.01f) {
            // Keeping the arc the same shape rather than flattening as it
            // grows, same rule the corner resize follows
            ctx->screenRadius *= wanted / ctx->screenWidth;
        }
        // Centre and facing untouched, so it grows about the middle rather
        // than away from a corner
        ctx->screenWidth = wanted;
    }
}

// The option rows on the display tab are a row of cells rather than a track
int cogOptionCells(int option) {
    if (option == COG_OPTION_SHARPEN) {
        return COG_SHARPEN_CELLS;
    }
    if (option == COG_OPTION_SUPERSAMPLE) {
        return COG_SUPERSAMPLE_CELLS;
    }
    if (option == COG_OPTION_HEAD_LOCK) {
        return COG_HEAD_LOCK_CELLS;
    }
    if (option == COG_OPTION_HEAD_AIM) {
        return COG_HEAD_AIM_CELLS;
    }
    if (option == COG_OPTION_GAMEPAD) {
        return COG_GAMEPAD_CELLS;
    }
    if (option == COG_OPTION_POINTER_SLEEP) {
        return COG_POINTER_SLEEP_CELLS;
    }
    if (option == COG_OPTION_RAY) {
        return COG_RAY_CELLS;
    }
    if (option == COG_OPTION_CONTROLLERS) {
        return COG_CONTROLLERS_CELLS;
    }
    if (option == COG_OPTION_CLICK_SOUND) {
        return COG_CLICK_SOUND_CELLS;
    }
    if (option == COG_OPTION_AMBILIGHT) {
        return COG_AMBI_CELLS;
    }
    if (option == COG_OPTION_ROOM_LIGHT) {
        return COG_ROOM_LIGHT_CELLS;
    }
    return COG_STATS_CELLS;
}

// Which cell of a row is the one in force. Head lock is the one value this side
// does not keep: it arrives with the frame, and reading it back means the ring
// still tells the truth if something outside the panel changes it.
int cogOptionValue(XrCtx* ctx, int option, int headLocked) {
    if (option == COG_OPTION_SHARPEN) {
        return ctx->sharpenMode;
    }
    if (option == COG_OPTION_SUPERSAMPLE) {
        return ctx->supersampleMode;
    }
    if (option == COG_OPTION_HEAD_LOCK) {
        return headLocked ? 1 : 0;
    }
    if (option == COG_OPTION_HEAD_AIM) {
        // The switch as it stands, whether or not it can act just now
        return headControlOn(ctx);
    }
    if (option == COG_OPTION_GAMEPAD) {
        return ctx->motionMode ? 2 : ctx->padMode ? 1 : 0;
    }
    if (option == COG_OPTION_POINTER_SLEEP) {
        return ctx->pointerSleepOn ? 1 : 0;
    }
    if (option == COG_OPTION_RAY) {
        // The switch as it stands, with no regard for the panel that is up
        // and bringing the beam back while it is
        return raySwitchOn(ctx->raySetting, ctx->rayFlipped);
    }
    if (option == COG_OPTION_CONTROLLERS) {
        return ctx->modelOn ? 1 : 0;
    }
    if (option == COG_OPTION_CLICK_SOUND) {
        return ctx->clickSoundOn ? 1 : 0;
    }
    if (option == COG_OPTION_AMBILIGHT) {
        // The switch in force, which in a room is the room's own
        return roomGlowOn(ctx, roomEffective(ctx)) ? 1 : 0;
    }
    if (option == COG_OPTION_ROOM_LIGHT) {
        return ctx->roomLightOn ? 1 : 0;
    }
    return ctx->overlayVisible ? 1 : 0;
}

// Takes effect here and now, and hands back the setting id so the frame can
// tell Java to store it too. Both of these are read fresh every frame by the
// code that acts on them, so there is nothing to restart.
int cogApplyOption(XrCtx* ctx, int option, int cell) {
    if (option == COG_OPTION_SHARPEN) {
        ctx->sharpenMode = cell;
        return SETTING_SHARPEN;
    }
    if (option == COG_OPTION_SUPERSAMPLE) {
        ctx->supersampleMode = cell;
        return SETTING_SUPERSAMPLE;
    }
    if (option == COG_OPTION_STATS) {
        ctx->overlayVisible = cell != 0;
        return SETTING_STATS;
    }
    if (option == COG_OPTION_HEAD_LOCK) {
        // Nothing to set here: Java writes the preference it already hands down
        // every frame, and the space is picked from that value on the next one.
        // Left live inside a room like the screen light row, since the picker
        // can drop the room at any moment. In one the wall wins and the screen
        // stays put whatever this says.
        LOGEV("head lock %s from the panel", cell != 0 ? "on" : "off");
        return SETTING_HEAD_LOCK;
    }
    if (option == COG_OPTION_HEAD_AIM) {
        // The bar button's switch, for this session only, so nothing goes to
        // Java to store
        setHeadAimOn(ctx, cell != 0, "the Display tab");
        return -1;
    }
    if (option == COG_OPTION_GAMEPAD) {
        // The bar button's switch too. Gamepad puts the panel away with the
        // others, since the controllers cannot reach it any more.
        controllerMode(ctx, cell == 1, cell == 2, "the Display tab");
        return -1;
    }
    if (option == COG_OPTION_POINTER_SLEEP) {
        // Set here as well as handed to Java, which hands it back down with
        // the next frame, so the ring moves on the press
        ctx->pointerSleepOn = cell != 0;
        LOGEV("pointer sleep %s from the panel", cell != 0 ? "on" : "off");
        return SETTING_POINTER_SLEEP;
    }
    if (option == COG_OPTION_RAY) {
        // The bar button's switch, for this session only, so nothing goes to
        // Java to store
        setRayOn(ctx, cell != 0, "the Display tab");
        return -1;
    }
    if (option == COG_OPTION_CONTROLLERS) {
        // Drawn from the next frame, and stored like the rows around it
        ctx->modelOn = cell != 0;
        LOGEV("controller model %s from the panel", cell != 0 ? "on" : "off");
        return SETTING_CONTROLLER_MODEL;
    }
    if (option == COG_OPTION_CLICK_SOUND) {
        // Java plays it, and takes the switch from the setting this hands it
        ctx->clickSoundOn = cell != 0;
        LOGEV("click sound %s from the panel", cell != 0 ? "on" : "off");
        return SETTING_CLICK_SOUND;
    }
    if (option == COG_OPTION_AMBILIGHT) {
        // In a room this is the same switch the Room tab's glow row is, so the
        // two can never disagree about what is on
        int style = roomFaceStyle(ctx);
        if (style != 0) {
            ctx->roomGlow[style] = cell != 0;
            LOGEV("room %d glow %s from the panel", style, cell != 0 ? "on" : "off");
            return SETTING_ROOM_GLOW;
        }
        ctx->ambilightOn = cell != 0;
        LOGEV("ambilight %s from the panel", ctx->ambilightOn ? "on" : "off");
        return SETTING_AMBILIGHT;
    }
    if (option == COG_OPTION_ROOM_LIGHT) {
        ctx->roomLightOn = cell != 0;
        LOGEV("room light %s from the panel", ctx->roomLightOn ? "on" : "off");
        return SETTING_ROOM_LIGHT;
    }
    return -1;
}

// The Room tab's two rows of cells: the room's own glow, and the screen light,
// which is one switch for every room and the same one the display tab has
int cogRoomCellValue(XrCtx* ctx, int row) {
    if (row == COG_ROOM_ROW_GLOW) {
        return roomGlowOn(ctx, roomEffective(ctx)) ? 1 : 0;
    }
    return ctx->roomLightOn ? 1 : 0;
}

// Applied here and now, and handed to Java to store in the same frame. The
// glow is written under the room showing, which IN_SETTING_ROOM names.
void cogApplyRoomCell(XrCtx* ctx, int row, int cell, float* out) {
    int id = row == COG_ROOM_ROW_GLOW ? cogApplyOption(ctx, COG_OPTION_AMBILIGHT, cell)
                                      : cogApplyOption(ctx, COG_OPTION_ROOM_LIGHT, cell);
    out[IN_SETTING] = (float)id;
    out[IN_SETTING_VALUE] = (float)cell;
}

// Which cell of a row of cells on the Room or 3D tab is in force, or -1 where
// none is. A separation dragged to somewhere between the presets is none of
// them, so their row carries no ring.
int cogCellInForce(XrCtx* ctx, int face, int row) {
    if (face == COG_TAB_DESKTOP) {
        int slot = ctx->desktop.slot;
        if (row == DESKTOP_LAYOUT) return (slot + 1) / 2;
        if (!slot) return -1;
        return row == DESKTOP_COUNT ? desktopCount(slot) - 2 : activeLayout(ctx)->selected;
    }
    if (face == COG_FACE_ROOM) {
        return cogRoomCellValue(ctx, row);
    }
    if (face == COG_TAB_3D && row == COG_ROW3D_PRESET) {
        return cogPresetAt(separationUnits(ctx->separationCurrent), ctx->presetUnits);
    }
    if (face == COG_TAB_3D && row == COG_ROW3D_SWITCH) {
        return ctx->stereoLive ? 1 : 0;
    }
    return -1;
}

// The switch is the bar button's, for this session only, so nothing goes to
// Java to store. A preset writes its separation the way letting go of the
// track there would, so it goes to the preference by the same road, and it
// brings the 3D back if it was off, since a strength is something to see.
static void cogApply3dCell(XrCtx* ctx, int row, int cell, float* out) {
    static const char* const PRESET_NAMES[COG_PRESET_CELLS] = {
        "Comfort", "Balanced", "Strong"
    };
    if (row == COG_ROW3D_SWITCH) {
        setStereoLive(ctx, cell != 0, "the 3D tab");
        return;
    }
    if (row != COG_ROW3D_PRESET || cell < 0 || cell >= COG_PRESET_CELLS) {
        return;
    }
    int units = ctx->presetUnits[cell];
    ctx->warpRedraw = 1;
    ctx->panelSeparation = separationOf(units);
    ctx->separationCurrent = ctx->panelSeparation;
    out[IN_SETTING] = (float)SETTING_SEPARATION;
    out[IN_SETTING_VALUE] = (float)units;
    LOGEV("3d preset %s from the panel, separation %d", PRESET_NAMES[cell], units);
    setStereoLive(ctx, 1, "a preset");
}

// A press on a cell, whichever tab it is on, applied here and now and handed
// to Java to store in the same frame
void cogApplyCell(XrCtx* ctx, int face, int row, int cell, float* out) {
    if (face == COG_TAB_DESKTOP) {
        Desktop* d = &ctx->desktop;
        int base = d->slot > 2 ? 3 : 1;
        if (row == DESKTOP_LAYOUT) desktopSwitch(ctx, cell ? d->last[cell - 1] : 0);
        else if (row == DESKTOP_COUNT) desktopSwitch(ctx, base + cell);
        else {
            desktopSelect(ctx, cell);
            ctx->cogTab = COG_TAB_SCREEN;
            ctx->cogHoverSlider = ctx->cogHoverCell = -1;
        }
        return;
    }
    if (face == COG_FACE_ROOM) {
        cogApplyRoomCell(ctx, row, cell, out);
        return;
    }
    if (face == COG_TAB_3D) {
        cogApply3dCell(ctx, row, cell, out);
        return;
    }
    if (face == COG_TAB_DISPLAY && row == COG_OPTION_STATS && cell == 2) {
        if (ctx->diagnostics.available) ctx->diagnostics.open = 1;
        return;
    }
    if (face == COG_TAB_DISPLAY && row == COG_OPTION_GAMEPAD && cell == 3) {
        if (ctx->diagnostics.available > 0) {
            ctx->diagnostics.open = ctx->deck.open = 1;
        }
        return;
    }
    int id = cogApplyOption(ctx, row, cell);
    if (id >= 0) {
        out[IN_SETTING] = (float)id;
        out[IN_SETTING_VALUE] = (float)cell;
    }
}

// The picture rows' settings and names, in the PICTURE_ order
static const int PICTURE_SETTINGS[PICTURE_VALUES] = {
    SETTING_PICTURE_BRIGHTNESS, SETTING_PICTURE_CONTRAST, SETTING_PICTURE_GAMMA,
    SETTING_PICTURE_SATURATION
};
static const char* const PICTURE_NAMES[PICTURE_VALUES] = {
    "brightness", "contrast", "gamma", "saturation"
};

// Letting go of a slider, either on purpose or because focus went away mid
// drag. Persisting where it ended up rather than every frame on the way there
// is the same policy a grab uses, so this is where the writing happens.
void cogDragEnded(XrCtx* ctx, float* out) {
    int slider = ctx->cogDragSlider;
    int face = ctx->cogDragFace;
    ctx->cogDragSlider = -1;
    ctx->cogDragHand = -1;
    ctx->cogDragFace = -1;
    ctx->cogDragByGaze = 0;

    if (slider < 0) {
        return;
    }
    if (face == COG_TAB_SCREEN && slider == COG_SLIDER_AIM_SENSITIVITY) {
        out[IN_SETTING] = (float)SETTING_HEAD_AIM_SENSITIVITY;
        out[IN_SETTING_VALUE] = (float)ctx->headAimSensitivity;
        LOGEV("head aim %d px a degree from the panel", ctx->headAimSensitivity);
    }
    else if (face == COG_TAB_SCREEN && slider == COG_SLIDER_AIM_DEADZONE) {
        out[IN_SETTING] = (float)SETTING_HEAD_AIM_DEADZONE;
        out[IN_SETTING_VALUE] = (float)ctx->headAimDeadZone;
        LOGEV("head aim dead zone %d deg/s from the panel", ctx->headAimDeadZone);
    }
    else if (face == COG_TAB_SCREEN) {
        // The placement is saved from the pose the frame hands back
        ctx->poseDirty = 1;
    }
    else if (face == COG_FACE_ROOM) {
        // The room's own units, written under the room showing. A room gone
        // from under the drag leaves nothing to write it to.
        int style = roomFaceStyle(ctx);
        if (style == 0) {
            return;
        }
        int setting = -1;
        int value = 0;
        const char* what = "";
        if (slider == COG_ROOM_ROW_BRIGHTNESS) {
            setting = SETTING_ROOM_BRIGHTNESS;
            value = ctx->roomBrightness[style];
            what = "brightness";
        }
        else if (slider == COG_ROOM_ROW_LIGHT_LEVEL) {
            setting = SETTING_ROOM_LIGHT_LEVEL;
            value = ctx->roomLightLevel[style];
            what = "light level";
        }
        else if (slider == COG_ROOM_ROW_SIZE) {
            setting = SETTING_ROOM_SCREEN;
            value = roomScreenPercent(ctx, style);
            what = "screen percent";
        }
        if (setting >= 0) {
            out[IN_SETTING] = (float)setting;
            out[IN_SETTING_VALUE] = (float)value;
            LOGEV("room %d %s %d from the panel", style, what, value);
        }
    }
    else if (face == COG_TAB_3D) {
        if (slider == COG_ROW3D_SEPARATION) {
            out[IN_SETTING] = (float)SETTING_SEPARATION;
            // Tenths of a percent of frame width, the preference's units
            out[IN_SETTING_VALUE] = (float)separationUnits(ctx->separationCurrent);
        }
        else if (slider == COG_ROW3D_CONVERGENCE) {
            out[IN_SETTING] = (float)SETTING_CONVERGENCE;
            out[IN_SETTING_VALUE] = roundf(ctx->convergence * 100.0f);
        }
    }
    else if (face == COG_TAB_DISPLAY) {
        out[IN_SETTING] = (float)SETTING_AMBI_LEVEL;
        // Whole percent, the preference's units
        out[IN_SETTING_VALUE] = roundf(ctx->ambiIntensity * 100.0f);
    }
    else if (face == COG_TAB_PICTURE && slider < PICTURE_VALUES) {
        out[IN_SETTING] = (float)PICTURE_SETTINGS[slider];
        out[IN_SETTING_VALUE] = (float)ctx->pictureUnits[slider];
        LOGEV("picture %s %d from the panel, grade %s", PICTURE_NAMES[slider],
              ctx->pictureUnits[slider], ctx->gradeOn ? "on" : "off");
    }
}

// A press on one of a track's step buttons: one step that way, applied at once
// the way a drag is and written at once the way letting go of one is. Held
// down it does not repeat.
void cogStepTrack(XrCtx* ctx, int face, int row, int dir, float* out) {
    int steps = cogTrackSteps(face, row);
    if (steps <= 0) {
        return;
    }
    float before = cogSliderValue(ctx, face, row);
    int step = cogStepIndex(before, steps, dir);
    cogApplySlider(ctx, face, row, cogRunU((float)step / (float)steps));
    float after = cogSliderValue(ctx, face, row);
    LOGEV("track step %s: face %d row %d, step %.2f to %.2f of %d", dir > 0 ? "up" : "down",
          face, row, before * steps, after * steps, steps);
    ctx->cogDragSlider = row;
    ctx->cogDragFace = face;
    ctx->cogDragHand = -1;
    cogDragEnded(ctx, out);
}

// Which cell of a row the ray is on, or -1 off the ends
int cogCellAt(float pu, int cells) {
    if (pu < COG_TRACK_L || pu > COG_TRACK_R) {
        return -1;
    }
    int cell = (int)((pu - COG_TRACK_L) / (COG_TRACK_R - COG_TRACK_L) * cells);
    if (cell < 0) cell = 0;
    if (cell >= cells) cell = cells - 1;
    return cell;
}

// What the strip beside the Room, Picture or Screen tab's tracks should say,
// in IN_READOUT order: which tab it is for, or -1 first while none is up, then
// a value a row and -1 past the rows. The Room tab's size says nothing in a
// room that keeps its picture whole, where its row is greyed, and the Screen
// tab says nothing while head aim's rows are.
void cogReadouts(XrCtx* ctx, int* values) {
    for (int i = 0; i < READOUT_VALUES; i++) {
        values[i] = -1;
    }
    // Still up while the panel fades out, so the strip goes with it
    int showing = ctx->cogOpen || ctx->panelFades[FADE_COG].level > 0.0f;
    if (!showing) {
        return;
    }
    int face = cogFace(ctx);
    if (face == COG_TAB_PICTURE) {
        values[0] = READOUT_PICTURE;
        for (int row = 0; row < PICTURE_VALUES; row++) {
            values[1 + row] = ctx->pictureUnits[row];
        }
        return;
    }
    // Head aim's two, while their rows are live; the placement rows have none
    if (face == COG_TAB_SCREEN) {
        if (cogRowLive(ctx, face, COG_SLIDER_AIM_SENSITIVITY)) {
            values[0] = READOUT_SCREEN;
            values[1] = ctx->headAimSensitivity;
            values[2] = ctx->headAimDeadZone;
        }
        return;
    }
    int style = roomFaceStyle(ctx);
    if (face != COG_FACE_ROOM || style == 0) {
        return;
    }
    values[0] = READOUT_ROOM;
    values[1] = lanePercent(ctx->roomBrightness[style], ROOM_BRIGHTNESS_MIN,
                            ROOM_BRIGHTNESS_MAX);
    values[2] = lanePercent(ctx->roomLightLevel[style], ROOM_LIGHT_MIN, ROOM_LIGHT_MAX);
    values[3] = roomResizable(style) ? roomScreenPercent(ctx, style) : -1;
}

// Held on the depth track, which is all the panel can show or write
static int onSeparationTrack(int units) {
    return units < 0 ? 0 : (units > COG_SEP_STEPS ? COG_SEP_STEPS : units);
}

// The running model's own pair and the separations its presets write, all in
// the preferences' units and the presets in cell order, handed down once
// before the first frame. The 3D tab's reset goes back to the pair.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetDepthDefaults(JNIEnv* env, jobject thiz,
                                                                   jlong handle, jint separation,
                                                                   jint convergence,
                                                                   jintArray presets) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL) {
        return;
    }
    int units = onSeparationTrack(separation);
    int percent = convergence < 0 ? 0 : (convergence > 100 ? 100 : convergence);
    ctx->defaultSeparation = separationOf(units);
    ctx->defaultConvergence = percent / 100.0f;
    if (presets != NULL && (*env)->GetArrayLength(env, presets) >= COG_PRESET_CELLS) {
        int values[COG_PRESET_CELLS];
        (*env)->GetIntArrayRegion(env, presets, 0, COG_PRESET_CELLS, values);
        for (int i = 0; i < COG_PRESET_CELLS; i++) {
            ctx->presetUnits[i] = onSeparationTrack(values[i]);
        }
    }
    LOGEV("3d defaults: separation %d, convergence %d, presets %d %d %d", units, percent,
          ctx->presetUnits[COG_PRESET_COMFORT], ctx->presetUnits[COG_PRESET_BALANCED],
          ctx->presetUnits[COG_PRESET_STRONG]);
}

// Whether a press ticks, which only the display tab's ring reads on this
// side. Handed down before the first frame.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetClickSound(JNIEnv* env, jobject thiz,
                                                                jlong handle, jboolean on) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx != NULL) {
        ctx->clickSoundOn = on;
    }
}

// Whether the ray shows, the setting each session starts from, which the bar
// button and the Display tab's row then turn over for the session. Handed
// down before the first frame.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetShowRay(JNIEnv* env, jobject thiz,
                                                             jlong handle, jboolean on) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL) {
        return;
    }
    ctx->raySetting = on ? 1 : 0;
    ctx->rayFlipped = 0;
    LOGEV("ray %s at the start of the session", on ? "shown" : "hidden");
}

// Head aim's setting, which each session starts from, and its pixels a degree
// and dead zone in degrees a second, each held to its lane. Handed down before
// the first frame.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetHeadAim(JNIEnv* env, jobject thiz,
                                                             jlong handle, jboolean on,
                                                             jint sensitivity, jint deadZone,
                                                             jboolean headPointer) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL) {
        return;
    }
    ctx->headPointerSetting = headPointer;
    ctx->headAimSetting = on ? 1 : 0;
    ctx->headAimFlipped = 0;
    ctx->headAimSensitivity = headAimSensitivityClamp(sensitivity);
    ctx->headAimDeadZone = headAimDeadZoneClamp(deadZone);
    LOGEV("head aim %s at the start of the session, %d px a degree, dead zone %d deg/s",
          on ? "on" : "off", ctx->headAimSensitivity, ctx->headAimDeadZone);
}

// The shortcut that switches gamepad mode, said the way the toast says it
const char* padShortcutName(int shortcut) {
    switch (shortcut) {
        case PAD_SHORTCUT_STICKS: return "both thumbsticks";
        case PAD_SHORTCUT_TRIGGERS_GRIPS: return "both triggers and both grips";
        default: return "the left menu button and grip";
    }
}

// Gamepad mode's shortcut and the sticks' dead zone in the whole percent the
// settings keep for a real pad. Initialise before the first stream frame.
// Use the ordinary mode transition so the toast explains how to get back.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetGamepad(JNIEnv* env, jobject thiz,
                                                             jlong handle, jint shortcut,
                                                             jint deadzonePercent, jint secondaryHand,
                                                             jboolean startGamepad, jintArray settings) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL) {
        return;
    }
    if (!settings || (*env)->GetArrayLength(env, settings) != PAD_FIELDS) return;
    jint values[PAD_FIELDS];
    (*env)->GetIntArrayRegion(env, settings, 0, PAD_FIELDS, values);
    if ((*env)->ExceptionCheck(env)) return;
    ctx->secondaryHand = secondaryHand;
    ctx->secondaryBlocked = 1;
    ctx->padShortcut = shortcut == PAD_SHORTCUT_STICKS || shortcut == PAD_SHORTCUT_TRIGGERS_GRIPS
            ? shortcut : PAD_SHORTCUT_MENU_GRIP;
    ctx->padDeadzone = padDeadzoneFromPercent(deadzonePercent);
    padConfigure(&ctx->padProfile, values, ctx->padDeadzone);
    setPadMode(ctx, startGamepad == JNI_TRUE, "startup preference");
    LOGEV("gamepad mode shortcut %s, stick dead zone %.0f%%",
          padShortcutName(ctx->padShortcut), ctx->padDeadzone * 100.0f);
}

// One row of the picture grade to a value in its own whole units, held to its
// lane, with the grade worked out again. Off once every row is back at its
// default, which is all the shaders look at before skipping it.
void pictureSet(XrCtx* ctx, int row, int units) {
    if (row < 0 || row >= PICTURE_VALUES) {
        return;
    }
    if (ctx->pictureUnits[row] != pictureClamp(row, units)) {
        ctx->warpRedraw = 1;
    }
    ctx->pictureUnits[row] = pictureClamp(row, units);
    ctx->grade = pictureGradeFor(ctx->pictureUnits);
    ctx->gradeOn = !pictureNeutral(ctx->pictureUnits);
}

// The Picture tab's reset: all four back to the picture as streamed, which
// turns the grade off
void pictureReset(XrCtx* ctx) {
    for (int row = 0; row < PICTURE_VALUES; row++) {
        pictureSet(ctx, row, pictureDefault(row));
    }
    LOGEV("picture reset from the panel, grade %s", ctx->gradeOn ? "on" : "off");
}

// The four picture values from the preferences, in PICTURE_ order, handed down
// before the first frame
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetPicture(JNIEnv* env, jobject thiz,
                                                             jlong handle, jintArray values) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL || values == NULL || (*env)->GetArrayLength(env, values) < PICTURE_VALUES) {
        return;
    }
    int units[PICTURE_VALUES];
    (*env)->GetIntArrayRegion(env, values, 0, PICTURE_VALUES, units);
    for (int row = 0; row < PICTURE_VALUES; row++) {
        pictureSet(ctx, row, units[row]);
    }
    LOGEV("picture: brightness %d, contrast %d, gamma %d, saturation %d, grade %s",
          ctx->pictureUnits[PICTURE_BRIGHTNESS], ctx->pictureUnits[PICTURE_CONTRAST],
          ctx->pictureUnits[PICTURE_GAMMA], ctx->pictureUnits[PICTURE_SATURATION],
          ctx->gradeOn ? "on" : "off");
}

JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeConfigureView(JNIEnv* env, jobject thiz,
        jlong handle, jfloat left, jfloat top, jfloat width, jfloat height, jfloat aspect,
        jfloat corner, jboolean edgeless, jboolean green, jboolean smoothGlow, jboolean wrist,
        jboolean stabilise, jboolean edges, jboolean adaptive) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    ctx->cropLeft = left;
    ctx->cropTop = top;
    ctx->cropWidth = width;
    ctx->cropHeight = height;
    ctx->aspectOverride = aspect;
    ctx->cornerRadius = corner;
    ctx->edgeless = edgeless;
    ctx->greenKey = green;
    ctx->smoothGlow = smoothGlow;
    ctx->wristEnabled = wrist;
    ctx->stabiliseDepth = stabilise;
    ctx->edgeGuard = edges;
    ctx->autoQuality = adaptive;
}

// The selected region occupies the existing screen controls. Copy it back
// after input, including during a drag, before drawing or changing selection.
static DesktopScreen currentScreen(XrCtx* ctx) {
    return (DesktopScreen){ctx->screenPose, ctx->screenWidth, ctx->screenRadius, ctx->panelCurve};
}

static void showScreen(XrCtx* ctx, DesktopScreen s) {
    ctx->screenPose = s.pose;
    ctx->screenWidth = s.width;
    ctx->screenRadius = s.radius;
    ctx->panelCurve = s.curve;
    ctx->placementValid = 1;
    ctx->grabMode = GRAB_NONE;
}

void desktopSync(XrCtx* ctx) {
    if (!ctx->desktop.slot) return;
    DesktopLayout* layout = activeLayout(ctx);
    ctx->screenRadius = fmaxf(ctx->screenRadius, 0.01f);
    layout->screens[layout->selected] = currentScreen(ctx);
}

void desktopShowSelected(XrCtx* ctx) {
    DesktopLayout* layout = activeLayout(ctx);
    showScreen(ctx, layout->screens[layout->selected]);
}

void desktopSelect(XrCtx* ctx, int index) {
    if (!ctx->desktop.slot || index < 0 || index >= desktopCount(ctx->desktop.slot)) return;
    DesktopLayout* layout = activeLayout(ctx);
    if (index == layout->selected) return;
    desktopSync(ctx);
    layout->selected = index;
    desktopShowSelected(ctx);
}

void desktopResetSelected(XrCtx* ctx) {
    DesktopLayout defaults;
    desktopReset(&defaults, ctx->desktop.slot, ctx->cylinderSupported);
    int i = activeLayout(ctx)->selected;
    showScreen(ctx, defaults.screens[i]);
    ctx->poseDirty = 1;
}

void desktopSwitch(XrCtx* ctx, int slot) {
    Desktop* d = &ctx->desktop;
    if (slot == d->slot || slot < 0 || slot > DESKTOP_SLOTS || packedStereo(ctx->stereoMode)) return;
    desktopSync(ctx);
    if (!d->slot) {
        d->single = currentScreen(ctx);
        d->singleValid = ctx->placementValid;
        d->stereo = ctx->stereoLive;
        setStereoLive(ctx, 0, "desktop regions");
    }
    d->slot = slot;
    if (slot) {
        d->last[(slot - 1) / 2] = slot;
        desktopShowSelected(ctx);
    } else {
        showScreen(ctx, d->single);
        ctx->placementValid = d->singleValid;
        setStereoLive(ctx, d->stereo, "single screen");
    }
    ctx->poseDirty = 0;
    ctx->filterU.valid = ctx->filterV.valid = 0;
    ctx->gazeRestNs = 0;
    d->dirty = 1;
}

// Set up every slot on the stream's render thread, before the first frame.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetDesktop(JNIEnv* env, jobject thiz,
        jlong handle, jint slot, jint work, jint gaming, jfloatArray saved) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    float values[DESKTOP_SLOTS * DESKTOP_VALUES];
    if (!ctx || !saved ||
            (*env)->GetArrayLength(env, saved) != DESKTOP_SLOTS * DESKTOP_VALUES) return;
    (*env)->GetFloatArrayRegion(env, saved, 0, DESKTOP_SLOTS * DESKTOP_VALUES, values);
    Desktop* d = &ctx->desktop;
    for (int i = 0; i < DESKTOP_SLOTS; i++) {
        desktopLoad(&d->layouts[i], i + 1, ctx->cylinderSupported, values + i * DESKTOP_VALUES);
    }
    d->last[0] = work == 2 ? 2 : 1;
    d->last[1] = gaming == 3 ? 3 : 4;
    desktopSwitch(ctx, slot);
    d->dirty = 0;
}

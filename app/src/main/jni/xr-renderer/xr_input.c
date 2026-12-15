// Controllers, hands and gaze: the actions they are read through, the ray
// they aim, and the per frame pass that turns it into hover, grab, panel
// presses and host mouse events.
#include "xr_renderer.h"

// A pinch is how these headsets click. The runtime's own pinch is used
// wherever it gives one, and where it does not the joints always are there,
// so it is measured instead: thumb tip to index tip, see xr_pinch.h.

static void initJointTracking(XrCtx* ctx) {
    if (!ctx->handTracking) {
        return;
    }
    if (XR_FAILED(xrGetInstanceProcAddr(ctx->instance, "xrCreateHandTrackerEXT",
                                        (PFN_xrVoidFunction*)&ctx->pfnCreateHandTracker))
            || XR_FAILED(xrGetInstanceProcAddr(ctx->instance, "xrDestroyHandTrackerEXT",
                                               (PFN_xrVoidFunction*)&ctx->pfnDestroyHandTracker))
            || XR_FAILED(xrGetInstanceProcAddr(ctx->instance, "xrLocateHandJointsEXT",
                                               (PFN_xrVoidFunction*)&ctx->pfnLocateHandJoints))
            || ctx->pfnCreateHandTracker == NULL || ctx->pfnLocateHandJoints == NULL) {
        LOGW("hand joint entry points missing");
        ctx->jointTracking = 0;
        return;
    }

    for (int h = 0; h < HAND_COUNT; h++) {
        XrHandTrackerCreateInfoEXT info = { XR_TYPE_HAND_TRACKER_CREATE_INFO_EXT };
        info.hand = h == HAND_LEFT ? XR_HAND_LEFT_EXT : XR_HAND_RIGHT_EXT;
        info.handJointSet = XR_HAND_JOINT_SET_DEFAULT_EXT;
        if (!checkXr(ctx->pfnCreateHandTracker(ctx->session, &info, &ctx->handTrackers[h]),
                     "create hand tracker")) {
            ctx->handTrackers[h] = XR_NULL_HANDLE;
            return;
        }
    }
    ctx->jointTracking = 1;
    ctx->handAim = ctx->handAimOffered;
    LOGI("reading hand joints for pinch%s",
         ctx->handAim ? ", with the runtime's pinch flags beside them" : "");
}

// Which kind of thing is driving each hand. Hands are never still enough for
// the movement gate to mean anything, so they wake the pointer a different way
// and need to be told apart from controllers.
void refreshInputSource(XrCtx* ctx) {
    if (ctx->session == XR_NULL_HANDLE || !ctx->inputReady) {
        return;
    }
    for (int h = 0; h < HAND_COUNT; h++) {
        XrInteractionProfileState state = { XR_TYPE_INTERACTION_PROFILE_STATE };
        if (XR_FAILED(xrGetCurrentInteractionProfile(ctx->session, ctx->handPaths[h], &state))) {
            continue;
        }
        XrPath profile = state.interactionProfile;
        int kind = profileKind(profile != XR_NULL_PATH,
                               profile == ctx->handProfile || profile == ctx->msftHandProfile);
        // Without a pinch bound there is nothing to wake the pointer with, so
        // those hands stay on the movement gate rather than becoming unusable
        ctx->usingHands[h] = ctx->handClickOk && kind == PROFILE_HANDS;
        ctx->onExtHands[h] = kind == PROFILE_HANDS && profile == ctx->handProfile;
        ctx->onMsftHands[h] = kind == PROFILE_HANDS && profile == ctx->msftHandProfile;
        if (kind != ctx->profileKind[h]) {
            ctx->profileKind[h] = kind;
            // The rest clock belongs to whatever was on that hand, so a
            // controller's last movement must not go on counting for a hand
            controllerClockReset(&ctx->aimClock[h]);
            LOGI("hand %d profile: %s", h, kind == PROFILE_CONTROLLER ? "controller"
                                           : (kind == PROFILE_HANDS ? "hands" : "none"));
        }
    }
}

static XrPath toPath(XrCtx* ctx, const char* str) {
    XrPath path = XR_NULL_PATH;
    xrStringToPath(ctx->instance, str, &path);
    return path;
}

static XrAction makeAction(XrCtx* ctx, XrActionType type, const char* name, const char* label) {
    XrActionCreateInfo info = { XR_TYPE_ACTION_CREATE_INFO };
    info.actionType = type;
    strncpy(info.actionName, name, XR_MAX_ACTION_NAME_SIZE - 1);
    strncpy(info.localizedActionName, label, XR_MAX_LOCALIZED_ACTION_NAME_SIZE - 1);
    info.countSubactionPaths = HAND_COUNT;
    info.subactionPaths = ctx->handPaths;

    XrAction action = XR_NULL_HANDLE;
    if (!checkXr(xrCreateAction(ctx->actionSet, &info, &action), name)) {
        return XR_NULL_HANDLE;
    }
    return action;
}

// How much of a controller profile is offered: aim and trigger, which every
// profile has, then everything the pointer uses, then that and the left menu
// button gamepad mode reads
#define BIND_REDUCED 0
#define BIND_FULL 1
#define BIND_MENU 2

// One unsupported path rejects a whole profile, so the full set is offered
// first and a runtime that does not recognise this controller falls back to
// aim and trigger, which every profile has. The vibration goes first of all,
// then the menu button, so a runtime that refused either would cost gamepad
// mode its rumble, or its Start and switch, rather than the pointer anything.
static void suggestBindings(XrCtx* ctx, const char* profile, int level, int haptic) {
    XrActionSuggestedBinding b[24];
    uint32_t n = 0;
    int full = level >= BIND_FULL;
    int menu = 0;
    static const char* hands[HAND_COUNT] = { "/user/hand/left", "/user/hand/right" };
    // x and y on the left controller, a and b on the right
    static const char* rightClick[HAND_COUNT] = { "input/x/click", "input/a/click" };
    static const char* middleClick[HAND_COUNT] = { "input/y/click", "input/b/click" };
    int simple = strstr(profile, "/khr/") != NULL;

    for (int h = 0; h < HAND_COUNT; h++) {
        char path[XR_MAX_PATH_LENGTH];

        snprintf(path, sizeof(path), "%s/input/aim/pose", hands[h]);
        b[n].action = ctx->aimAction;
        b[n++].binding = toPath(ctx, path);

        snprintf(path, sizeof(path), "%s/%s", hands[h],
                 simple ? "input/select/click" : "input/trigger/value");
        b[n].action = ctx->triggerAction;
        b[n++].binding = toPath(ctx, path);

        // Where the controller model is drawn. Every controller profile has
        // a grip, but it is left out of the fallback all the same, so a
        // runtime that refused it would still point.
        if (full && ctx->gripAction != XR_NULL_HANDLE) {
            snprintf(path, sizeof(path), "%s/input/grip/pose", hands[h]);
            b[n].action = ctx->gripAction;
            b[n++].binding = toPath(ctx, path);
        }

        // Every controller profile has an output for it
        if (haptic && ctx->hapticAction != XR_NULL_HANDLE) {
            snprintf(path, sizeof(path), "%s/output/haptic", hands[h]);
            b[n].action = ctx->hapticAction;
            b[n++].binding = toPath(ctx, path);
        }

        if (!full || simple) {
            continue;
        }

        snprintf(path, sizeof(path), "%s/%s", hands[h], rightClick[h]);
        b[n].action = ctx->rightClickAction;
        b[n++].binding = toPath(ctx, path);

        snprintf(path, sizeof(path), "%s/%s", hands[h], middleClick[h]);
        b[n].action = ctx->middleClickAction;
        b[n++].binding = toPath(ctx, path);

        snprintf(path, sizeof(path), "%s/input/thumbstick", hands[h]);
        b[n].action = ctx->scrollAction;
        b[n++].binding = toPath(ctx, path);

        snprintf(path, sizeof(path), "%s/input/thumbstick/click", hands[h]);
        b[n].action = ctx->toggleAction;
        b[n++].binding = toPath(ctx, path);

        snprintf(path, sizeof(path), "%s/input/squeeze/value", hands[h]);
        b[n].action = ctx->grabAction;
        b[n++].binding = toPath(ctx, path);

        // Only the left: the right controller's is the system's
        if (level >= BIND_MENU && h == HAND_LEFT && ctx->menuAction != XR_NULL_HANDLE) {
            snprintf(path, sizeof(path), "%s/input/menu/click", hands[h]);
            b[n].action = ctx->menuAction;
            b[n++].binding = toPath(ctx, path);
            menu = 1;
        }
    }

    XrInteractionProfileSuggestedBinding suggest = { XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING };
    suggest.interactionProfile = toPath(ctx, profile);
    suggest.countSuggestedBindings = n;
    suggest.suggestedBindings = b;

    int vibration = haptic && ctx->hapticAction != XR_NULL_HANDLE;
    XrResult res = xrSuggestInteractionProfileBindings(ctx->instance, &suggest);
    if (XR_SUCCEEDED(res)) {
        LOGI("bindings accepted for %s (%s%s)", profile,
             menu ? "full, with the menu button" : (full ? "full" : "reduced"),
             vibration ? ", with the vibration" : "");
        ctx->menuBound |= menu;
        ctx->hapticBound |= vibration;
    }
    else if (vibration) {
        LOGW("bindings with the vibration rejected for %s (%d), trying without it", profile, res);
        suggestBindings(ctx, profile, level, 0);
    }
    else if (menu) {
        LOGW("full bindings with the menu button rejected for %s (%d), trying without it",
             profile, res);
        suggestBindings(ctx, profile, BIND_FULL, 0);
    }
    else if (full) {
        LOGW("full bindings rejected for %s (%d), trying aim and trigger only", profile, res);
        suggestBindings(ctx, profile, BIND_REDUCED, 0);
    }
    else {
        LOGW("bindings rejected for %s (%d)", profile, res);
    }
}

// Hands have actions of their own, since some runtimes cannot serve one action
// from both a controller profile and a hand profile: bind the hands to the
// controllers' actions and a held controller reads as nothing. Each hand is
// read through the set its current profile calls for, so everything
// downstream still treats them identically: same ray, same handles, same
// picker.
static XrResult trySuggestHands(XrCtx* ctx, const char* profile, const char* aim,
                                const char* click, const char* grasp) {
    XrActionSuggestedBinding b[6];
    uint32_t n = 0;
    static const char* hands[HAND_COUNT] = { "/user/hand/left", "/user/hand/right" };

    // An action that was never made refuses the set like a wrong path would
    if (ctx->handAimAction == XR_NULL_HANDLE
            || (click != NULL && ctx->handPinchAction == XR_NULL_HANDLE)
            || (grasp != NULL && ctx->handGraspAction == XR_NULL_HANDLE)) {
        return XR_ERROR_HANDLE_INVALID;
    }

    for (int h = 0; h < HAND_COUNT; h++) {
        char path[XR_MAX_PATH_LENGTH];

        snprintf(path, sizeof(path), "%s/%s", hands[h], aim);
        b[n].action = ctx->handAimAction;
        b[n++].binding = toPath(ctx, path);

        if (click != NULL) {
            snprintf(path, sizeof(path), "%s/%s", hands[h], click);
            b[n].action = ctx->handPinchAction;
            b[n++].binding = toPath(ctx, path);
        }

        if (grasp != NULL) {
            snprintf(path, sizeof(path), "%s/%s", hands[h], grasp);
            b[n].action = ctx->handGraspAction;
            b[n++].binding = toPath(ctx, path);
        }
    }

    XrInteractionProfileSuggestedBinding suggest = { XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING };
    suggest.interactionProfile = toPath(ctx, profile);
    suggest.countSuggestedBindings = n;
    suggest.suggestedBindings = b;

    return xrSuggestInteractionProfileBindings(ctx->instance, &suggest);
}

// Runtimes that offer the hand profile do not all implement every input in it,
// and one unsupported path throws out the whole suggestion. So the inputs are
// offered up in falling order of usefulness until a set is accepted. Returns
// whether a pinch ended up bound, since without one the hands cannot wake the
// pointer and are better left to the movement gate.
static int suggestHandBindings(XrCtx* ctx, const char* profile, const char* aim,
                               const char* const* clicks, int clickCount,
                               const char* grasp) {
    XrResult res = XR_SUCCESS;
    for (int c = 0; c < clickCount; c++) {
        if (grasp != NULL) {
            res = trySuggestHands(ctx, profile, aim, clicks[c], grasp);
            if (XR_SUCCEEDED(res)) {
                LOGEV("hand bindings accepted for %s (%s and grasp)", profile, clicks[c]);
                return 1;
            }
        }
        res = trySuggestHands(ctx, profile, aim, clicks[c], NULL);
        if (XR_SUCCEEDED(res)) {
            LOGEV("hand bindings accepted for %s (%s)", profile, clicks[c]);
            return 1;
        }
    }
    res = trySuggestHands(ctx, profile, aim, NULL, NULL);
    if (XR_SUCCEEDED(res)) {
        LOGW("only the aim pose bound for %s, so hands cannot click", profile);
        return 0;
    }
    LOGW("hand bindings rejected for %s, even the aim pose alone (%d)", profile, res);
    return 0;
}

int initXrInput(XrCtx* ctx) {
    XrActionSetCreateInfo setInfo = { XR_TYPE_ACTION_SET_CREATE_INFO };
    strncpy(setInfo.actionSetName, "moonlight", XR_MAX_ACTION_SET_NAME_SIZE - 1);
    strncpy(setInfo.localizedActionSetName, "Moonlight", XR_MAX_LOCALIZED_ACTION_SET_NAME_SIZE - 1);
    if (!checkXr(xrCreateActionSet(ctx->instance, &setInfo, &ctx->actionSet), "create action set")) {
        return 0;
    }

    ctx->handPaths[HAND_LEFT] = toPath(ctx, "/user/hand/left");
    ctx->handPaths[HAND_RIGHT] = toPath(ctx, "/user/hand/right");

    ctx->aimAction = makeAction(ctx, XR_ACTION_TYPE_POSE_INPUT, "aim", "Pointer");
    ctx->triggerAction = makeAction(ctx, XR_ACTION_TYPE_FLOAT_INPUT, "trigger", "Left click");
    ctx->rightClickAction = makeAction(ctx, XR_ACTION_TYPE_BOOLEAN_INPUT, "rightclick", "Right click");
    ctx->middleClickAction = makeAction(ctx, XR_ACTION_TYPE_BOOLEAN_INPUT, "middleclick", "Middle click");
    ctx->scrollAction = makeAction(ctx, XR_ACTION_TYPE_VECTOR2F_INPUT, "scroll", "Scroll");
    ctx->grabAction = makeAction(ctx, XR_ACTION_TYPE_FLOAT_INPUT, "grab", "Move the screen");
    ctx->toggleAction = makeAction(ctx, XR_ACTION_TYPE_BOOLEAN_INPUT, "pointertoggle", "Pointer on or off");
    // The hands' own, see trySuggestHands
    ctx->handAimAction = makeAction(ctx, XR_ACTION_TYPE_POSE_INPUT, "handaim", "Hand pointer");
    ctx->handPinchAction = makeAction(ctx, XR_ACTION_TYPE_FLOAT_INPUT, "handpinch", "Pinch to click");
    ctx->handGraspAction = makeAction(ctx, XR_ACTION_TYPE_FLOAT_INPUT, "handgrasp",
                                      "Grasp to move the screen");
    // Only for drawing the controller model, which the hands never bind
    ctx->gripAction = makeAction(ctx, XR_ACTION_TYPE_POSE_INPUT, "grip", "Controller");
    ctx->menuAction = makeAction(ctx, XR_ACTION_TYPE_BOOLEAN_INPUT, "menu",
                                 "Start, or with the grip the gamepad switch");
    // Only the host's rumble in gamepad mode drives it
    ctx->hapticAction = makeAction(ctx, XR_ACTION_TYPE_VIBRATION_OUTPUT, "rumble",
                                   "Rumble from the game");

    if (ctx->aimAction == XR_NULL_HANDLE || ctx->triggerAction == XR_NULL_HANDLE) {
        return 0;
    }

    // The simple controller has no thumbstick or face buttons for the
    // pointer or the pad, so it is offered aim, trigger, grip and the
    // vibration alone
    suggestBindings(ctx, "/interaction_profiles/khr/simple_controller", BIND_FULL, 1);
    suggestBindings(ctx, "/interaction_profiles/oculus/touch_controller", BIND_MENU, 1);
    if (ctx->picoInteraction) {
        // The one extension covers both. Without its own suggestion a Pico Neo 3
        // drops to the simple controller and loses the stick and buttons.
        suggestBindings(ctx, "/interaction_profiles/bytedance/pico4_controller", BIND_MENU, 1);
        suggestBindings(ctx, "/interaction_profiles/bytedance/pico_neo3_controller", BIND_MENU, 1);
    }

    // Hands. aim_activate is the spec's own name for pointing at something out
    // of reach and pinching to act on it, which is exactly what the ray does.
    // Gaze is its own top level path rather than a hand, so it needs an action
    // of its own. There is no click on it: whatever the runtime reports as a
    // trigger, usually a pinch, does the clicking.
    if (ctx->eyeGaze) {
        XrActionCreateInfo info = { XR_TYPE_ACTION_CREATE_INFO };
        info.actionType = XR_ACTION_TYPE_POSE_INPUT;
        strncpy(info.actionName, "gaze", XR_MAX_ACTION_NAME_SIZE - 1);
        strncpy(info.localizedActionName, "Gaze pointer",
                XR_MAX_LOCALIZED_ACTION_NAME_SIZE - 1);
        if (checkXr(xrCreateAction(ctx->actionSet, &info, &ctx->gazeAction), "gaze action")) {
            XrActionSuggestedBinding b;
            b.action = ctx->gazeAction;
            b.binding = toPath(ctx, "/user/eyes_ext/input/gaze_ext/pose");

            XrInteractionProfileSuggestedBinding suggest = {
                XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING
            };
            suggest.interactionProfile = toPath(ctx,
                    "/interaction_profiles/ext/eye_gaze_interaction");
            suggest.countSuggestedBindings = 1;
            suggest.suggestedBindings = &b;
            if (XR_FAILED(xrSuggestInteractionProfileBindings(ctx->instance, &suggest))) {
                LOGW("gaze bindings rejected");
                ctx->gazeAction = XR_NULL_HANDLE;
                ctx->eyeGaze = 0;
            }
        }
        else {
            ctx->gazeAction = XR_NULL_HANDLE;
            ctx->eyeGaze = 0;
        }
    }

    // The EXT profile only where the Microsoft one is not offered. The Quest
    // offers both and its pinch was tuned on the Microsoft one, which a
    // runtime is free to drop for the EXT one once both are suggested. The
    // Pico 4 Ultra offers only the EXT one.
    if (ctx->handInteraction && !ctx->msftHandInteraction) {
        // The plain pinch first, the one proven on the Pico 4 Ultra, then
        // aim_activate, the spec's own name for the far pointer pinch.
        // Runtimes vary in which they implement. The aim pose is the one
        // input here without the _ext, and one wrong path refuses the lot.
        static const char* const clicks[] = {
            "input/pinch_ext/value", "input/aim_activate_ext/value"
        };
        const char* profile = "/interaction_profiles/ext/hand_interaction_ext";
        ctx->extHandClick = suggestHandBindings(ctx, profile, "input/aim/pose",
                                                clicks, 2, "input/grasp_ext/value");
        ctx->handClickOk |= ctx->extHandClick;
        ctx->handProfile = toPath(ctx, profile);
        LOGEV("hands on the EXT hand interaction profile, the Microsoft one not offered");
    }
    else if (ctx->handInteraction) {
        LOGEV("hands on the Microsoft hand interaction profile, the EXT one offered too "
              "and left unsuggested");
    }
    else if (ctx->msftHandInteraction) {
        LOGEV("hands on the Microsoft hand interaction profile, the only one offered");
    }
    else if (ctx->handsEnabled) {
        LOGEV("no hand interaction profile offered, hands pinch off the joints if at all");
    }
    // Older runtimes that predate the EXT profile. Same idea, fewer inputs.
    if (ctx->msftHandInteraction) {
        static const char* const clicks[] = { "input/select/value" };
        const char* profile = "/interaction_profiles/microsoft/hand_interaction";
        ctx->msftHandClick = suggestHandBindings(ctx, profile, "input/aim/pose",
                                                 clicks, 1, "input/squeeze/value");
        ctx->handClickOk |= ctx->msftHandClick;
        ctx->msftHandProfile = toPath(ctx, profile);
    }

    XrSessionActionSetsAttachInfo attach = { XR_TYPE_SESSION_ACTION_SETS_ATTACH_INFO };
    attach.countActionSets = 1;
    attach.actionSets = &ctx->actionSet;
    if (!checkXr(xrAttachSessionActionSets(ctx->session, &attach), "attach action sets")) {
        return 0;
    }

    for (int h = 0; h < HAND_COUNT; h++) {
        XrActionSpaceCreateInfo spaceInfo = { XR_TYPE_ACTION_SPACE_CREATE_INFO };
        spaceInfo.action = ctx->aimAction;
        spaceInfo.subactionPath = ctx->handPaths[h];
        spaceInfo.poseInActionSpace.orientation.w = 1.0f;
        if (!checkXr(xrCreateActionSpace(ctx->session, &spaceInfo, &ctx->aimSpaces[h]),
                     "create aim space")) {
            return 0;
        }
    }

    // A hand aim that will not make a space only loses the hand profile's ray,
    // and the joints' stands in
    for (int h = 0; h < HAND_COUNT && ctx->handAimAction != XR_NULL_HANDLE; h++) {
        XrActionSpaceCreateInfo spaceInfo = { XR_TYPE_ACTION_SPACE_CREATE_INFO };
        spaceInfo.action = ctx->handAimAction;
        spaceInfo.subactionPath = ctx->handPaths[h];
        spaceInfo.poseInActionSpace.orientation.w = 1.0f;
        if (!checkXr(xrCreateActionSpace(ctx->session, &spaceInfo, &ctx->handAimSpaces[h]),
                     "create hand aim space")) {
            ctx->handAimSpaces[h] = XR_NULL_HANDLE;
        }
    }

    // A grip that will not make a space only loses its model
    for (int h = 0; h < HAND_COUNT && ctx->gripAction != XR_NULL_HANDLE; h++) {
        XrActionSpaceCreateInfo spaceInfo = { XR_TYPE_ACTION_SPACE_CREATE_INFO };
        spaceInfo.action = ctx->gripAction;
        spaceInfo.subactionPath = ctx->handPaths[h];
        spaceInfo.poseInActionSpace.orientation.w = 1.0f;
        if (!checkXr(xrCreateActionSpace(ctx->session, &spaceInfo, &ctx->gripSpaces[h]),
                     "create grip space")) {
            ctx->gripSpaces[h] = XR_NULL_HANDLE;
        }
    }

    if (ctx->gazeAction != XR_NULL_HANDLE) {
        XrActionSpaceCreateInfo spaceInfo = { XR_TYPE_ACTION_SPACE_CREATE_INFO };
        spaceInfo.action = ctx->gazeAction;
        spaceInfo.subactionPath = XR_NULL_PATH;
        spaceInfo.poseInActionSpace.orientation.w = 1.0f;
        if (!checkXr(xrCreateActionSpace(ctx->session, &spaceInfo, &ctx->aimSpaces[SRC_GAZE]),
                     "create gaze space")) {
            ctx->aimSpaces[SRC_GAZE] = XR_NULL_HANDLE;
        }
    }

    ctx->inputReady = 1;
    ctx->pointerOn = 1;
    initJointTracking(ctx);
    refreshInputSource(ctx);
    padRumbleReset(&ctx->rumble);
    LOGI("controller input ready (pico bindings %s, hand pinch %s, menu button %s, "
         "vibration %s)",
         ctx->picoInteraction ? "offered" : "not offered by this runtime",
         ctx->handClickOk ? "bound" : (ctx->jointTracking ? "from joints" : "unavailable"),
         ctx->menuBound ? "bound" : "not bound, so gamepad mode has no Start or switch",
         ctx->hapticBound ? "bound" : "not bound, so gamepad mode has no rumble");
    LOGEV("hand lock: three pinches on one hand, the third within %ld ms of the first, the "
          "third held back from the host", TRIPLE_PINCH_WINDOW_NS / 1000000L);
    return 1;
}

static float readFloat(XrCtx* ctx, XrAction action, int hand, int* active) {
    if (active) *active = 0;
    if (action == XR_NULL_HANDLE) {
        return 0.0f;
    }
    XrActionStateGetInfo get = { XR_TYPE_ACTION_STATE_GET_INFO };
    get.action = action;
    get.subactionPath = hand < 0 ? XR_NULL_PATH : ctx->handPaths[hand];

    XrActionStateFloat state = { XR_TYPE_ACTION_STATE_FLOAT };
    if (XR_FAILED(xrGetActionStateFloat(ctx->session, &get, &state)) || !state.isActive) {
        return 0.0f;
    }
    if (active) *active = isfinite(state.currentState) && state.currentState >= 0 && state.currentState <= 1;
    return state.currentState;
}

static float actionFloat(XrCtx* ctx, XrAction action, int hand) {
    return readFloat(ctx, action, hand, NULL);
}

static int readBool(XrCtx* ctx, XrAction action, int hand, int* active) {
    if (active) *active = 0;
    if (action == XR_NULL_HANDLE) {
        return 0;
    }
    XrActionStateGetInfo get = { XR_TYPE_ACTION_STATE_GET_INFO };
    get.action = action;
    get.subactionPath = hand < 0 ? XR_NULL_PATH : ctx->handPaths[hand];

    XrActionStateBoolean state = { XR_TYPE_ACTION_STATE_BOOLEAN };
    if (XR_FAILED(xrGetActionStateBoolean(ctx->session, &get, &state)) || !state.isActive) {
        return 0;
    }
    if (active) *active = 1;
    return state.currentState != 0;
}

static int actionBool(XrCtx* ctx, XrAction action, int hand) {
    return readBool(ctx, action, hand, NULL);
}

static XrVector2f readVec2(XrCtx* ctx, XrAction action, int hand, int* active) {
    if (active) *active = 0;
    XrVector2f zero = { 0.0f, 0.0f };
    if (action == XR_NULL_HANDLE) {
        return zero;
    }
    XrActionStateGetInfo get = { XR_TYPE_ACTION_STATE_GET_INFO };
    get.action = action;
    get.subactionPath = hand < 0 ? XR_NULL_PATH : ctx->handPaths[hand];

    XrActionStateVector2f state = { XR_TYPE_ACTION_STATE_VECTOR2F };
    if (XR_FAILED(xrGetActionStateVector2f(ctx->session, &get, &state)) || !state.isActive) {
        return zero;
    }
    XrVector2f v = state.currentState;
    if (!(fabsf(v.x) <= 1 && fabsf(v.y) <= 1)) return zero;
    if (active) *active = 1;
    return v;
}

static XrVector2f actionVec2(XrCtx* ctx, XrAction action, int hand) {
    return readVec2(ctx, action, hand, NULL);
}

// Whether the runtime is actually driving a pose action on this hand. A
// controller that is off, asleep or gone leaves it inactive.
static int actionPoseActive(XrCtx* ctx, XrAction action, int hand) {
    if (action == XR_NULL_HANDLE) {
        return 0;
    }
    XrActionStateGetInfo get = { XR_TYPE_ACTION_STATE_GET_INFO };
    get.action = action;
    get.subactionPath = ctx->handPaths[hand];

    XrActionStatePose state = { XR_TYPE_ACTION_STATE_POSE };
    return XR_SUCCEEDED(xrGetActionStatePose(ctx->session, &get, &state)) && state.isActive;
}

static int stickPushed(XrVector2f stick) {
    return fabsf(stick.x) > SCROLL_DEADZONE || fabsf(stick.y) > SCROLL_DEADZONE;
}

// Whether a hand is read through the hands' own actions rather than the
// controllers', see trySuggestHands. A hand with nothing on it reads the
// controllers', as it always did.
static int onHandActions(XrCtx* ctx, int h) {
    return h < HAND_COUNT && ctx->profileKind[h] == PROFILE_HANDS;
}

// A controller's trigger, grip, stick click and stick as the pointer reads
// them: as they are, unless the gamepad shortcut chosen is a chord and is
// holding one back or replaying it as a tap. A stick reads centred while its
// click is held back, so pressing it in for the chord cannot scroll. A hand
// gives its pinch and grasp in place of the trigger and grip.
static float seenTrigger(XrCtx* ctx, int h) {
    XrAction action = onHandActions(ctx, h) ? ctx->handPinchAction : ctx->triggerAction;
    return padChordSeen(&ctx->padChord, h == HAND_LEFT ? PAD_PART_LT : PAD_PART_RT,
                        actionFloat(ctx, action, h));
}

static float seenGrip(XrCtx* ctx, int h) {
    XrAction action = onHandActions(ctx, h) ? ctx->handGraspAction : ctx->grabAction;
    return padChordSeen(&ctx->padChord, h == HAND_LEFT ? PAD_PART_LG : PAD_PART_RG,
                        actionFloat(ctx, action, h));
}

static int seenStickClick(XrCtx* ctx, int h) {
    int raw = actionBool(ctx, ctx->toggleAction, h);
    return padChordSeen(&ctx->padChord, h == HAND_LEFT ? PAD_PART_LS : PAD_PART_RS,
                        raw ? 1.0f : 0.0f) > 0.5f;
}

static XrVector2f seenStick(XrCtx* ctx, int h) {
    XrVector2f stick = actionVec2(ctx, ctx->scrollAction, h);
    if (ctx->padChord.held & (h == HAND_LEFT ? PAD_PART_LS : PAD_PART_RS)) {
        stick.x = 0.0f;
        stick.y = 0.0f;
    }
    return stick;
}

// Whether the chord has a stick click of either hand, held back or replayed
static int chordHasStickClick(XrCtx* ctx) {
    return ((ctx->padChord.held | ctx->padChord.replay) & (PAD_PART_LS | PAD_PART_RS)) != 0;
}

// A pointer ray from the joints, for runtimes that track hands but never offer
// a pointer pose. Cast from a shoulder rather than from the hand itself: a ray
// along the finger swings wildly with small movements of the wrist, while one
// through the hand from the shoulder is what the arm is actually aiming and is
// steady enough to hold on a target.
static void buildHandRay(XrCtx* ctx, int hand, const XrPosef* head,
                         const XrHandJointLocationEXT* joints) {
    const XrHandJointLocationEXT* knuckle = &joints[XR_HAND_JOINT_INDEX_PROXIMAL_EXT];
    if (!(knuckle->locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT)) {
        ctx->handRayValid[hand] = 0;
        return;
    }

    Vec3 offset = { hand == HAND_RIGHT ? 0.17f : -0.17f, -0.20f, 0.05f };
    Vec3 shoulder = quatRotate(head->orientation, offset);
    shoulder.x += head->position.x;
    shoulder.y += head->position.y;
    shoulder.z += head->position.z;

    Vec3 origin = { knuckle->pose.position.x, knuckle->pose.position.y,
                    knuckle->pose.position.z };
    Vec3 dir = vecSub(origin, shoulder);
    float len = sqrtf(dir.x * dir.x + dir.y * dir.y + dir.z * dir.z);
    if (len < 0.05f) {
        ctx->handRayValid[hand] = 0;
        return;
    }
    dir = vecNorm(dir);

    // A pose points down its own -Z, so the basis is built around that
    Vec3 worldUp = { 0.0f, 1.0f, 0.0f };
    Vec3 rayZ = { -dir.x, -dir.y, -dir.z };
    Vec3 rayX = vecCross(worldUp, rayZ);
    float side = sqrtf(rayX.x * rayX.x + rayX.y * rayX.y + rayX.z * rayX.z);
    if (side < 0.01f) {
        Vec3 fallback = { 1.0f, 0.0f, 0.0f };
        rayX = vecCross(fallback, rayZ);
    }
    rayX = vecNorm(rayX);
    Vec3 rayY = vecCross(rayZ, rayX);

    ctx->handRay[hand].orientation = quatFromBasis(rayX, rayY, rayZ);
    ctx->handRay[hand].position = knuckle->pose.position;
    ctx->handRayValid[hand] = 1;
}

// How a pose located in the local space is moved into the frame the screen is
// in. Head locked, the screen hangs in the head's frame. Every locate is still
// made against the local space, as it is with the screen in the room, and the
// pose is moved into the head's frame here by undoing the head's own pose,
// rather than asking the runtime for poses relative to the view space: the two
// paths then make exactly the same runtime calls. The pointer went missing
// head locked on the Pico 4 Ultra (#20), and locates relative to the view
// space were the only calls that path made differently. With the head not
// located nothing can be moved into its frame.
typedef struct {
    int toHead;
    int ok;
    XrPosef head;
} FrameXform;

static int intoFrame(const FrameXform* x, XrPosef* p) {
    if (!x->toHead) {
        return 1;
    }
    if (!x->ok) {
        return 0;
    }
    *p = poseInFrame(x->head, *p);
    return 1;
}

// One hand's joints: the ray built out of them, the gap between the thumb and
// index tips and where the pinch is, and the runtime's pinch flag where it
// gives one beside them
static void readJoints(XrCtx* ctx, int hand, const FrameXform* xform, const XrPosef* head,
                       int headValid) {
    ctx->deck.wristValid[hand] = ctx->deck.pinchValid[hand] = 0;
    ctx->tipsValid[hand] = 0;
    ctx->aimPinch[hand] = 0;
    if (!ctx->jointTracking || ctx->handTrackers[hand] == XR_NULL_HANDLE) {
        ctx->palmSince[hand] = 0;
        ctx->pinchPointValid[hand] = 0;
        ctx->handRayValid[hand] = 0;
        return;
    }

    XrHandJointLocationEXT joints[XR_HAND_JOINT_COUNT_EXT];
    XrHandJointLocationsEXT locations = { XR_TYPE_HAND_JOINT_LOCATIONS_EXT };
    locations.jointCount = XR_HAND_JOINT_COUNT_EXT;
    locations.jointLocations = joints;
    XrHandTrackingAimStateFB aim = { XR_TYPE_HAND_TRACKING_AIM_STATE_FB };
    if (ctx->handAim) {
        locations.next = &aim;
    }

    XrHandJointsLocateInfoEXT locate = { XR_TYPE_HAND_JOINTS_LOCATE_INFO_EXT };
    locate.baseSpace = ctx->localSpace;
    locate.time = ctx->predictedDisplayTime;
    int located = XR_SUCCEEDED(ctx->pfnLocateHandJoints(ctx->handTrackers[hand], &locate,
                                                         &locations))
            && locations.isActive;
    if (located && ctx->handAim) {
        ctx->aimPinch[hand] = (aim.status & XR_HAND_TRACKING_AIM_VALID_BIT_FB)
                && (aim.status & XR_HAND_TRACKING_AIM_INDEX_PINCHING_BIT_FB);
    }
    // Into the screen's frame, all of them, so the ray and the pinch point
    // come out where the aim poses are
    for (int j = 0; located && j < XR_HAND_JOINT_COUNT_EXT; j++) {
        located = intoFrame(xform, &joints[j].pose);
    }
    if (!located) {
        ctx->palmSince[hand] = 0;
        ctx->pinchPointValid[hand] = 0;
        ctx->handRayValid[hand] = 0;
        return;
    }

    if (ctx->deck.open || ctx->deck.blocked) {
        const XrHandJointLocationEXT* wrist = &joints[XR_HAND_JOINT_WRIST_EXT];
        unsigned flags = XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_POSITION_TRACKED_BIT;
        ctx->deck.wristValid[hand] = (wrist->locationFlags & flags) == flags;
        ctx->deck.wrist[hand] = wrist->pose.position;
        unsigned tips = joints[XR_HAND_JOINT_THUMB_TIP_EXT].locationFlags &
                joints[XR_HAND_JOINT_INDEX_TIP_EXT].locationFlags;
        ctx->deck.pinchValid[hand] = (tips & flags) == flags &&
                (!ctx->handAim || (aim.status & XR_HAND_TRACKING_AIM_VALID_BIT_FB));
    }

    if (headValid && ctx->wristEnabled && !ctx->handsLocked) {
        const XrHandJointLocationEXT* wrist = &joints[XR_HAND_JOINT_WRIST_EXT];
        const XrHandJointLocationEXT* knuckle = &joints[XR_HAND_JOINT_INDEX_PROXIMAL_EXT];
        const XrHandJointLocationEXT* little = &joints[XR_HAND_JOINT_LITTLE_PROXIMAL_EXT];
        XrPosef badge;
        if ((wrist->locationFlags & knuckle->locationFlags & little->locationFlags
                & XR_SPACE_LOCATION_POSITION_VALID_BIT)
                && wristFacing(*head, wrist->pose.position, knuckle->pose.position,
                               little->pose.position, hand == HAND_RIGHT, &badge)) {
            int64_t now = ctx->lastInputNs;
            if (!ctx->palmSince[hand]) ctx->palmSince[hand] = now;
            if (now - ctx->palmSince[hand] >= 220000000LL) {
                ctx->wristVisible = 1;
                ctx->wristPose = badge;
            }
        } else {
            ctx->palmSince[hand] = 0;
        }
    }

    if (headValid) {
        buildHandRay(ctx, hand, head, joints);
    }
    else {
        // No shoulder to cast from, and last frame's ray is stale
        ctx->handRayValid[hand] = 0;
    }

    const XrHandJointLocationEXT* thumb = &joints[XR_HAND_JOINT_THUMB_TIP_EXT];
    const XrHandJointLocationEXT* index = &joints[XR_HAND_JOINT_INDEX_TIP_EXT];
    if (!(thumb->locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT)
            || !(index->locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT)) {
        ctx->pinchPointValid[hand] = 0;
        return;
    }

    float dx = thumb->pose.position.x - index->pose.position.x;
    float dy = thumb->pose.position.y - index->pose.position.y;
    float dz = thumb->pose.position.z - index->pose.position.z;
    ctx->tipGap[hand] = sqrtf(dx * dx + dy * dy + dz * dz);
    ctx->tipsValid[hand] = 1;

    // Where the pinch happened, which is what a drag follows
    ctx->pinchPoint[hand].x = (thumb->pose.position.x + index->pose.position.x) * 0.5f;
    ctx->pinchPoint[hand].y = (thumb->pose.position.y + index->pose.position.y) * 0.5f;
    ctx->pinchPoint[hand].z = (thumb->pose.position.z + index->pose.position.z) * 0.5f;
    ctx->pinchPointValid[hand] = 1;
}

// The sliders place the screen, the grab moves it from there. Moving either
// slider is taken as the user asking for the placement back. Says whether it
// reseeded, since a room holding the screen has to know the placement waiting
// behind it has changed.
int updatePlacement(XrCtx* ctx, float distance, float quadWidth, float curvature) {
    int sliderMoved = ctx->sliderSeen
            && (fabsf(distance - ctx->lastDistance) > 1e-4f
                || fabsf(quadWidth - ctx->lastQuadWidth) > 1e-4f);
    int reseeded = !ctx->placementValid || sliderMoved;

    if (reseeded) {
        memset(&ctx->screenPose, 0, sizeof(ctx->screenPose));
        ctx->screenPose.orientation.w = 1.0f;
        ctx->screenPose.position.z = -distance;
        ctx->screenWidth = quadWidth;
        // Radius runs from 4x distance (slightly curved) down to the distance
        // itself (wrapped around the viewer) as curvature rises
        ctx->screenRadius = distance * (1.0f + 3.0f * (1.0f - curvature));
        ctx->placementValid = 1;
        ctx->grabMode = GRAB_NONE;
        ctx->poseDirty = 1;
    }

    ctx->lastDistance = distance;
    ctx->lastQuadWidth = quadWidth;
    ctx->sliderSeen = 1;
    return reseeded;
}

// Recentring is the user saying where forward is. The screen comes round to
// straight ahead of the new forward, and how far away, how big and how curved
// it is stay as they were set. A room hangs its own picture on its wall, so
// there it is the placement waiting behind the room that comes round.
void recentreScreen(XrCtx* ctx) {
    ctx->grabMode = GRAB_NONE;
    if (!ctx->placementValid) {
        // Nothing placed yet, and the first frame places it ahead anyway
        LOGI("recentred before the screen was placed");
        return;
    }
    int inRoom = ctx->roomHoldingScreen;
    XrPosef* pose = inRoom ? &ctx->savedScreenPose : &ctx->screenPose;
    XrPosef was = *pose;
    if (ctx->desktop.slot) {
        desktopSync(ctx);
        desktopRecentre(activeLayout(ctx), ctx->desktop.slot);
        desktopShowSelected(ctx);
    } else {
        *pose = poseRecentred(was);
    }
    if (inRoom) {
        // Written when the room hands it back, since what is saved from a
        // room's frames is the wall's placement rather than the user's
        ctx->recentredInRoom = 1;
    }
    else {
        ctx->poseDirty = 1;
    }
    ctx->panelDrag = 0;
    ctx->gazeRestNs = 0;
    ctx->filterU.valid = ctx->filterV.valid = 0;
    memset(ctx->anchoredUntil, 0, sizeof(ctx->anchoredUntil));
    if (ctx->cogOpen) ctx->cogPose = cogPanelPose(ctx, &ctx->cogW, &ctx->cogH);
    if (ctx->kbOpen) ctx->kbPose = kbPanelPose(ctx, &ctx->kbW, &ctx->kbH);
    if (ctx->reportOpen) ctx->reportPose = reportSheetPose(ctx, &ctx->reportW, &ctx->reportH);
    if (ctx->exitConfirmOpen) ctx->exitPose = exitPromptPose(ctx, &ctx->exitW, &ctx->exitH);
    Vec3 back = { 0.0f, 0.0f, 1.0f };
    Vec3 fwd = quatRotate(was.orientation, back);
    XrVector3f p = pose->position;
    LOGEV("recentred%s: screen from %.2f %.2f %.2f, turned %.1f deg, to %.2f %.2f %.2f;"
          " kept distance %.2f m, width %.2f m, radius %.2f m, curve %.2f, head lock %d",
          inRoom ? " behind the room" : "", was.position.x, was.position.y, was.position.z,
          atan2f(fwd.x, fwd.z) * 180.0f / (float)M_PI, p.x, p.y, p.z,
          sqrtf(p.x * p.x + p.y * p.y + p.z * p.z),
          inRoom ? ctx->savedScreenWidth : ctx->screenWidth,
          inRoom ? ctx->savedScreenRadius : ctx->screenRadius, effectiveCurvature(ctx),
          ctx->headLockedPref);
}

// Handed back only when a grab ends, so preferences are written once per move
// rather than every frame of it
static void writeInputPose(XrCtx* ctx, float* out) {
    if (!ctx->poseDirty) {
        return;
    }
    ctx->poseDirty = 0;
    if (ctx->desktop.slot) {
        ctx->desktop.dirty = 1;
        return;
    }
    out[IN_POSE_DIRTY] = 1.0f;
    out[IN_POSE + 0] = ctx->screenPose.position.x;
    out[IN_POSE + 1] = ctx->screenPose.position.y;
    out[IN_POSE + 2] = ctx->screenPose.position.z;
    out[IN_POSE + 3] = ctx->screenPose.orientation.x;
    out[IN_POSE + 4] = ctx->screenPose.orientation.y;
    out[IN_POSE + 5] = ctx->screenPose.orientation.z;
    out[IN_POSE + 6] = ctx->screenPose.orientation.w;
    out[IN_POSE + 7] = ctx->screenWidth;
    out[IN_POSE + 8] = ctx->screenRadius;
    out[IN_POSE + 9] = ctx->panelCurve;
}

// How far along the half diagonal to the held corner a point on the picture
// is, as it stood when the grab began: 0 at the centre, 1 on the corner.
// Measured from the centre, since that is what holds. The half diagonal is the
// held corner's own position, so projecting onto it keeps that corner under
// the ray. Measuring from the far corner along the whole diagonal, as this did
// when that corner was the anchor, would leave the bracket creeping out at half
// the speed of the hand.
static float diagonalReachAt(XrCtx* ctx, float px, float py) {
    float halfX = -ctx->grabOppX;
    float halfY = -ctx->grabOppY;
    float halfLen = halfX * halfX + halfY * halfY;
    return halfLen > 0.0f ? (px * halfX + py * halfY) / halfLen : 1.0f;
}

static float diagonalReach(XrCtx* ctx, float u, float v) {
    return diagonalReachAt(ctx, (u - 0.5f) * ctx->grabWidth, (0.5f - v) * ctx->grabHeight);
}

// Gaze clicks with a pinch, so the source that pointed says nothing about
// which hand pressed. This is that hand: the one pinching now, right first.
static int pinchingHand(XrCtx* ctx) {
    if (ctx->triggerEdge[HAND_RIGHT]) {
        return HAND_RIGHT;
    }
    if (ctx->triggerEdge[HAND_LEFT]) {
        return HAND_LEFT;
    }
    if (ctx->triggerDown[HAND_RIGHT]) {
        return HAND_RIGHT;
    }
    if (ctx->triggerDown[HAND_LEFT]) {
        return HAND_LEFT;
    }
    return -1;
}

// Whether the joints are still giving a pinch to follow. Where the runtime
// says what a pinch is, the pinch is whatever it says, and the joints only
// give the point.
static int pinchTracked(XrCtx* ctx, int hand) {
    if (hand < 0 || hand >= HAND_COUNT || !ctx->pinchPointValid[hand]) {
        return 0;
    }
    if (ctx->pinchSrc[hand] != PINCH_SRC_JOINTS) {
        return ctx->triggerDown[hand];
    }
    return ctx->pinchDown[hand];
}

// Where the hand carrying a drag is: the pinch itself, since that is the part
// the user feels moving, and the aim only where the joints give no pinch
static Vec3 gazeHandPos(XrCtx* ctx, const XrPosef* aims, int hand) {
    if (pinchTracked(ctx, hand)) {
        return ctx->pinchPoint[hand];
    }
    Vec3 p = { aims[hand].position.x, aims[hand].position.y, aims[hand].position.z };
    return p;
}

// The eyes chose the target, the hand that pinched moves it. Hands back that
// hand, with where it started and how much the target is geared up by, or -1
// if nothing is pinching.
static int gazeDragHand(XrCtx* ctx, const XrPosef* aims, const int* valid, Vec3 target,
                        Vec3* outStart, float* outScale) {
    int hand = pinchingHand(ctx);
    if (hand < 0 || (!valid[hand] && !pinchTracked(ctx, hand))) {
        return -1;
    }
    Vec3 handPos = gazeHandPos(ctx, aims, hand);
    Vec3 head = { ctx->headPos.x, ctx->headPos.y, ctx->headPos.z };
    *outStart = handPos;
    *outScale = dragScale(head, target, handPos);
    return hand;
}

// How far the hand carrying a drag the eyes started has taken it, eased in
// from the pinch and held while the head turns
static Vec3 gazeDragCarry(XrCtx* ctx, DragRamp* ramp, Vec3 travel, int64_t nowNs) {
    int held = 0;
    Vec3 carry = dragRampStep(ramp, travel, ctx->headTurnRate, nowNs, &held);
    if (held && !ctx->dragHeldByHead) {
        LOGI("drag held, head turning %.0f deg/s", ctx->headTurnRate);
    }
    ctx->dragHeldByHead = held;
    return carry;
}

// Move and resize both work off the handle the ray was over when the grip
// closed. Gripping the picture itself does nothing, which keeps the panel from
// being dragged by accident while pointing at something.
static void applyGrab(XrCtx* ctx, XrPosef* aims, const int* valid, const float* grab, int hand,
                      int hover, int corner, int offPicture, float height, int curved) {
    for (int h = 0; h < HAND_COUNT; h++) {
        int wasDown = ctx->grabDown[h];
        ctx->grabDown[h] = grab[h] > (wasDown ? PRESS_OFF : PRESS_ON);
        ctx->gripEdge[h] = ctx->grabDown[h] && !wasDown;
    }

    if (ctx->grabMode != GRAB_NONE) {
        int stillHeld = ctx->grabByTrigger ? ctx->triggerDown[ctx->grabHand]
                                           : ctx->grabDown[ctx->grabHand];
        // A grab the eyes started is carried by the pinch, which the joints
        // keep reporting where the hand's own ray has dropped out
        int stillThere = valid[ctx->grabHand]
                || (ctx->grabByGaze && pinchTracked(ctx, ctx->grabHand));
        if (!stillHeld || !stillThere) {
            // Persist where it ended up, not every frame of the drag
            ctx->grabMode = GRAB_NONE;
            ctx->grabByGaze = 0;
            ctx->poseDirty = 1;
            return;
        }
    }

    if (ctx->grabMode == GRAB_NONE) {
        // A 3d room holds the picture on its wall and forces the pose every
        // frame, so a move could only fight it and the bar is not drawn there.
        // A room that lets its picture be resized has corners, and those set
        // how much of the room's screen the picture fills; in any other room
        // the corners are not even hovered.
        int roomStyle = roomEffective(ctx);
        if (roomStyle > 0 && (hover != HOVER_CORNER || !roomResizable(roomStyle))) {
            return;
        }
        if (hand < 0 || (hover != HOVER_BAR && hover != HOVER_CORNER)) {
            return;
        }

        // Apps disagree about which button grabs, so both do. The trigger only
        // counts where the handle hangs outside the picture, since inside it is
        // a left click and the bottom corners of a desktop are worth clicking.
        int byGrip = ctx->gripEdge[hand];
        int byTrigger = ctx->triggerEdge[hand] && offPicture;
        if (!byGrip && !byTrigger) {
            return;
        }
        ctx->grabByTrigger = !byGrip;

        // Eyes pick the handle up, a hand carries it. Run off the eye ray the
        // picture would follow wherever the user looked next.
        int mover = hand;
        ctx->grabByGaze = hand == SRC_GAZE;
        if (ctx->grabByGaze) {
            float gu, gv;
            if (!screenProject(aims[hand], ctx->screenPose, ctx->screenWidth, height,
                               ctx->screenRadius, curved, &gu, &gv)) {
                ctx->grabByGaze = 0;
                return;
            }
            Vec3 target = screenPoint(gu, gv, ctx->screenPose, ctx->screenWidth, height,
                                      ctx->screenRadius, curved);
            mover = gazeDragHand(ctx, aims, valid, target, &ctx->grabHandStart,
                                 &ctx->grabScale);
            if (mover < 0) {
                ctx->grabByGaze = 0;
                return;
            }
            dragRampStart(&ctx->grabRamp, ctx->lastInputNs);
            LOGI("gaze grab: %s by hand %d, scale %.2f", hover == HOVER_BAR ? "move" : "resize",
                 mover, ctx->grabScale);
        }

        ctx->grabHand = mover;
        ctx->grabAim = aims[mover];
        ctx->grabScreen = ctx->screenPose;
        ctx->grabWidth = ctx->screenWidth;
        ctx->grabHeight = height;
        ctx->grabRadius = ctx->screenRadius;

        if (hover == HOVER_BAR) {
            ctx->grabMode = GRAB_MOVE;
            // Read once here rather than every frame of the drag. grabScreen
            // is the pose these come off, and it was just set from screenPose.
            // Re-extracting each frame would let the rounding walk the tilt
            // away over a long move.
            ctx->grabPitch = screenPitch(ctx);
            ctx->grabRoll = screenRoll(ctx);
            return;
        }

        // Outside a room the hit itself is not needed any more, but a ray that
        // misses the plane has nothing to measure the drag against
        float u, v;
        if (!screenProject(aims[hand], ctx->grabScreen, ctx->screenWidth, height,
                           ctx->screenRadius, curved, &u, &v)) {
            return;
        }

        // The centre is the anchor, and the drag runs along the half diagonal
        // out to the corner being held
        int right = (corner == 1 || corner == 3);
        int bottom = (corner >= 2);
        ctx->grabOppX = (right ? -0.5f : 0.5f) * ctx->grabWidth;
        ctx->grabOppY = (bottom ? 0.5f : -0.5f) * ctx->grabHeight;
        // A room's drag is measured from where the ray met that diagonal now.
        // A hand carrying it starts from the corner itself.
        ctx->grabRoomPercent = roomStyle > 0 ? roomScreenPercent(ctx, roomStyle) : 0;
        ctx->grabRoomReach = ctx->grabByGaze ? 1.0f : diagonalReach(ctx, u, v);
        ctx->grabMode = GRAB_RESIZE;
        return;
    }

    int h = ctx->grabHand;
    if (ctx->grabMode == GRAB_MOVE) {
        if (ctx->grabByGaze) {
            // Nothing to attach to, since the eyes did the pointing. The
            // picture slides by however far the hand has carried it.
            Vec3 travel = vecSub(gazeHandPos(ctx, aims, h), ctx->grabHandStart);
            Vec3 carry = gazeDragCarry(ctx, &ctx->grabRamp, travel, ctx->lastInputNs);
            ctx->screenPose.position.x = ctx->grabScreen.position.x + carry.x * ctx->grabScale;
            ctx->screenPose.position.y = ctx->grabScreen.position.y + carry.y * ctx->grabScale;
            ctx->screenPose.position.z = ctx->grabScreen.position.z + carry.z * ctx->grabScale;
        }
        else {
            // Where it goes is still the rigid attach: the offset from the
            // hand is carried round by the full hand turn, so the screen swings
            // with the same leverage it always did rather than sliding flat.
            XrQuaternionf turn = quatMul(aims[h].orientation,
                                         quatConj(ctx->grabAim.orientation));
            Vec3 offset = { ctx->grabScreen.position.x - ctx->grabAim.position.x,
                            ctx->grabScreen.position.y - ctx->grabAim.position.y,
                            ctx->grabScreen.position.z - ctx->grabAim.position.z };
            Vec3 moved = quatRotate(turn, offset);

            ctx->screenPose.position.x = aims[h].position.x + moved.x;
            ctx->screenPose.position.y = aims[h].position.y + moved.y;
            ctx->screenPose.position.z = aims[h].position.z + moved.z;
        }

        // Which way it faces does not. Inheriting the wrist tumbled the
        // picture on all three axes, so instead it keeps the tilt and roll it
        // was picked up with and turns to face the viewer from wherever it has
        // been dragged to.
        float hx = ctx->headPos.x - ctx->screenPose.position.x;
        float hz = ctx->headPos.z - ctx->screenPose.position.z;
        // Dragged directly over or under the head there is no sensible way to
        // face, and the yaw would spin on noise. Keep last frame's.
        if (hx * hx + hz * hz > 0.0025f) {
            ctx->screenPose.orientation = screenOrient(atan2f(hx, hz), ctx->grabPitch,
                                                       ctx->grabRoll);
        }
        return;
    }

    // Resize. Everything is measured against the pose the grab started from,
    // so growing the screen cannot feed back into where the ray lands on it.
    float reach;
    if (ctx->grabByGaze) {
        // The hand runs the corner out from where it was, along the screen's
        // own axes, rather than a ray landing on the plane
        Vec3 travel = vecSub(gazeHandPos(ctx, aims, h), ctx->grabHandStart);
        Vec3 carry = gazeDragCarry(ctx, &ctx->grabRamp, travel, ctx->lastInputNs);
        Vec3 xAxis = { 1.0f, 0.0f, 0.0f };
        Vec3 yAxis = { 0.0f, 1.0f, 0.0f };
        Vec3 right = quatRotate(ctx->grabScreen.orientation, xAxis);
        Vec3 up = quatRotate(ctx->grabScreen.orientation, yAxis);
        reach = diagonalReachAt(ctx, -ctx->grabOppX + vecDot(carry, right) * ctx->grabScale,
                                -ctx->grabOppY + vecDot(carry, up) * ctx->grabScale);
    }
    else {
        float u, v;
        if (!screenProject(aims[h], ctx->grabScreen, ctx->grabWidth, ctx->grabHeight,
                           ctx->grabRadius, curved, &u, &v)) {
            return;
        }
        reach = diagonalReach(ctx, u, v);
    }
    float scale = reach < 0.05f ? 0.05f : reach;

    int roomStyle = roomEffective(ctx);
    if (roomStyle > 0) {
        // In a room the drag sets how much of the room's screen the picture
        // fills, a quarter of it to all of it, in the whole percent the size
        // row shows, from where the ray was when the grip closed. The room
        // keeps the centre where it hangs it, and the share goes to the
        // preference once the hand lets go.
        int percent = roomResizePercent(ctx->grabRoomPercent, ctx->grabRoomReach, reach);
        if (percent != ctx->roomScreen[roomStyle]) {
            ctx->roomScreen[roomStyle] = percent;
            ctx->roomScreenUnsaved = roomStyle;
        }
        // Hung now rather than at the end of the frame, so the ray and the
        // bracket it ends on move with the picture
        applyRoomPlacement(ctx, roomStyle, videoAspect(ctx), 0);
        return;
    }

    float width = ctx->grabWidth * scale;
    if (width < SCREEN_MIN_WIDTH) width = SCREEN_MIN_WIDTH;
    if (width > SCREEN_MAX_WIDTH) width = SCREEN_MAX_WIDTH;

    // Keeping the arc the same shape rather than flattening as it grows
    ctx->screenRadius = ctx->grabRadius * (width / ctx->grabWidth);
    ctx->screenWidth = width;

    // The centre stays where it was, so the screen grows evenly about the spot
    // it was placed on rather than walking off towards one corner
    ctx->screenPose.position = ctx->grabScreen.position;
    ctx->screenPose.orientation = ctx->grabScreen.orientation;
}

// The press was meant for the thing that is open, not for the host behind it.
// Gaze has no button of its own, so swallowing a gaze press means swallowing
// the pinch that stood in for it.
static void swallowTrigger(XrCtx* ctx, int src) {
    if (src < 0 || src >= SRC_COUNT) {
        return;
    }
    ctx->triggerSwallowed[src] = 1;
    if (src == SRC_GAZE) {
        for (int h = 0; h < HAND_COUNT; h++) {
            if (ctx->triggerDown[h]) {
                ctx->triggerSwallowed[h] = 1;
            }
        }
    }
}

// Whether a hover is one of the pieces hung against the furniture's frame
// rather than the picture itself
static int onFurniture(int hover) {
    return hover == HOVER_BAR || hover == HOVER_ENVBUTTON || hover == HOVER_COGBUTTON
            || hover == HOVER_KBBUTTON || hover == HOVER_EXITBUTTON
            || hover == HOVER_STEREOBUTTON || hover == HOVER_RAYBUTTON
            || hover == HOVER_AIMBUTTON || hover == HOVER_PADBUTTON;
}

// Where the ray lands on furniture rather than on the picture. The grid and the
// panels have planes of their own, and the bar and its buttons sit on the bar's
// frame under the picture. Everything else sits on the screen.
static Vec3 furniturePoint(XrCtx* ctx, int hover, float u, float v, XrPosef screenPose,
                           float height, float radius, int curved, const BarFrame* bar) {
    if (onFurniture(hover)) {
        return screenPoint(u, v, bar->pose, bar->width, bar->height, bar->radius, bar->curved);
    }
    if (hover == HOVER_PICKER) {
        float pickW, pickH;
        XrPosef pose = pickerPose(ctx, &pickW, &pickH);
        return screenPoint(u, v, pose, pickW, pickH, 0.0f, 0);
    }
    if (hover == HOVER_COGPANEL) {
        return screenPoint(u, v, ctx->cogPose, ctx->cogW, ctx->cogH, 0.0f, 0);
    }
    if (hover == HOVER_KBPANEL) {
        return screenPoint(u, v, ctx->kbPose, ctx->kbW, ctx->kbH, 0.0f, 0);
    }
    if (hover == HOVER_EXITPROMPT) {
        return screenPoint(u, v, ctx->exitPose, ctx->exitW, ctx->exitH, 0.0f, 0);
    }
    if (hover == HOVER_REPORT) {
        return screenPoint(u, v, ctx->reportPose, ctx->reportW, ctx->reportH, 0.0f, 0);
    }
    if (hover == HOVER_HINT) {
        return screenPoint(u, v, ctx->hintPose, ctx->hintW, ctx->hintH, 0.0f, 0);
    }
    if (hover == HOVER_KOFI) {
        return screenPoint(u, v, ctx->kofiPose, ctx->kofiW, ctx->kofiH, 0.0f, 0);
    }
    return screenPoint(u, v, screenPose, ctx->screenWidth, height, radius, curved);
}

void destroyXrInput(XrCtx* ctx) {
    for (int h = 0; h < HAND_COUNT; h++) {
        if (ctx->handTrackers[h] != XR_NULL_HANDLE && ctx->pfnDestroyHandTracker != NULL) {
            ctx->pfnDestroyHandTracker(ctx->handTrackers[h]);
            ctx->handTrackers[h] = XR_NULL_HANDLE;
        }
    }
    for (int h = 0; h < SRC_COUNT; h++) {
        if (ctx->aimSpaces[h] != XR_NULL_HANDLE) {
            xrDestroySpace(ctx->aimSpaces[h]);
            ctx->aimSpaces[h] = XR_NULL_HANDLE;
        }
    }
    for (int h = 0; h < HAND_COUNT; h++) {
        if (ctx->handAimSpaces[h] != XR_NULL_HANDLE) {
            xrDestroySpace(ctx->handAimSpaces[h]);
            ctx->handAimSpaces[h] = XR_NULL_HANDLE;
        }
        if (ctx->gripSpaces[h] != XR_NULL_HANDLE) {
            xrDestroySpace(ctx->gripSpaces[h]);
            ctx->gripSpaces[h] = XR_NULL_HANDLE;
        }
    }
    if (ctx->actionSet != XR_NULL_HANDLE) {
        // Takes its actions with it
        xrDestroyActionSet(ctx->actionSet);
        ctx->actionSet = XR_NULL_HANDLE;
    }
    ctx->inputReady = 0;
}

// Everything one pass over the sources works out before deciding what the
// ray is on, shared between the stages below
typedef struct {
    // The IN_ slots handed back to Java
    float* out;
    int64_t now;
    float dt;
    // Into the frame the screen is in, which is the head's while it is head
    // locked and the local space's otherwise
    FrameXform xform;
    int roomOn;
    int curved;
    float height;
    float radius;
    // How big the picture's corner brackets are, 0 where it has none
    float cornerSide;
    XrPosef screenPose;
    // Where the bar's row hangs, under the picture as drawn
    BarFrame bar;
    // The head in that frame, which head locked is where it always is
    XrPosef headPose;
    int headValid;
    XrPosef aimPoses[SRC_COUNT];
    int aimValid[SRC_COUNT];
    int region[SRC_COUNT];
    float hitU[SRC_COUNT];
    float hitV[SRC_COUNT];
    int hovers[SRC_COUNT];
    int corners[SRC_COUNT];
    int moved;
    // The same per hand, for each controller's own clock
    int handMoved[HAND_COUNT];
    int pinching;
    // A hand that only pinches while the eyes point: aimed, but hovering
    // nothing, so it neither claims a press the eyes aimed nor draws a ray
    int pinchOnly[HAND_COUNT];
    int deckValid[HAND_COUNT];
    // Each hand's grip and thumbstick this frame
    float grab[HAND_COUNT];
    XrVector2f stick[HAND_COUNT];
    // Whether the gaze was asked for this frame, and came back usable
    int gazeAsked;
    int gazeUsable;
    // The source doing the pointing, or -1, and what it is over
    int hand;
    int hover;
} InputFrame;

// Whether the eyes are what is doing the pointing. A controller in use takes
// it, and so do the hands while the eyes are missing.
static int gazePointing(XrCtx* ctx) {
    return ctx->eyeGaze && ctx->gazeEnabled && !ctx->controllerAwake
            && !ctx->gazeBridge.bridged;
}

// Whether the eyes would be pointing but for the bridge, which is when the
// gaze is still asked for: the bridge has to see them come back
static int gazeWanted(XrCtx* ctx) {
    return ctx->eyeGaze && ctx->gazeEnabled && !ctx->controllerAwake;
}

static int handInUse(XrCtx* ctx, int h) {
    return controllerInUse(ctx->profileKind[h], ctx->aimTracked[h], ctx->aimClock[h].awake);
}

// A mapped controller uses the same exclusion from pointing as a gamepad.
// Hand tracking is independent of the controller on that side.
static int padHand(XrCtx* ctx, int h) {
    return !ctx->diagnostics.open && (ctx->padMode || ctx->secondaryHand == h) && ctx->profileKind[h] == PROFILE_CONTROLLER;
}

// The pad's controller is off the pointer whole: no ray, nothing pressed and
// nothing to point with, and its filters forget it, so when it comes back to
// the pointer its ray does not sweep in from where it last was
static void padHandAway(XrCtx* ctx, int h) {
    ctx->triggerDown[h] = 0;
    ctx->triggerEdge[h] = 0;
    ctx->triggerValue[h] = 0.0f;
    ctx->pinchDown[h] = 0;
    ctx->aimTracked[h] = 0;
    ctx->aimFilterPos[h][0].valid = 0;
    ctx->aimFilterPos[h][1].valid = 0;
    ctx->aimFilterPos[h][2].valid = 0;
    ctx->aimFilterRot[h].valid = 0;
    ctx->poseSeen[h] = 0;
}

// A drag the eyes started, which finishes as theirs
static int gazeHoldingPress(XrCtx* ctx) {
    return (ctx->grabMode != GRAB_NONE && (ctx->grabByGaze || ctx->grabHand == SRC_GAZE))
            || (ctx->cogDragSlider >= 0
                && (ctx->cogDragByGaze || ctx->cogDragHand == SRC_GAZE));
}

// Who points, settled once at the top of the frame off the last frame's
// clocks, so nothing in a frame disagrees about it
static void updateControllerAwake(XrCtx* ctx) {
    int awake = handInUse(ctx, HAND_LEFT) || handInUse(ctx, HAND_RIGHT);
    // A controller picked up in the middle of a drag the eyes are holding
    // would take the pointer away and leave the drag half done
    if (awake && !ctx->controllerAwake && gazeHoldingPress(ctx)) {
        awake = 0;
    }
    if (awake == ctx->controllerAwake) {
        return;
    }
    ctx->controllerAwake = awake;
    // Only worth saying where there are eyes to hand it back to
    if (ctx->eyeGaze && ctx->gazeEnabled) {
        LOGEV("pointer: %s", awake ? "controller" : ctx->gazeBridge.bridged ? "hands" : "eyes");
    }
}

// Anything the last frame left held. The bridge only switches with none, so a
// press always ends with the source that started it.
static int pressHeld(XrCtx* ctx) {
    return ctx->triggerDown[HAND_LEFT] || ctx->triggerDown[HAND_RIGHT]
            || ctx->grabMode != GRAB_NONE || ctx->cogDragSlider >= 0;
}

// The hands pointing for eyes gone GAZE_BRIDGE_SEC, and giving it back the
// moment usable eyes return. Settled at the top of the frame after the
// controllers, off the last frame's gaze, for the same reason.
static void updateGazeBridge(XrCtx* ctx) {
    float sec = 0.0f;
    int event = gazeBridgeUpdate(&ctx->gazeBridge, ctx->eyeGaze && ctx->gazeEnabled,
                                 ctx->controllerAwake,
                                 ctx->sessionState == XR_SESSION_STATE_FOCUSED,
                                 pressHeld(ctx), nowNs(), GAZE_BRIDGE_SEC, &sec);
    if (event == BRIDGE_ON) {
        LOGEV("gaze bridge on after %.1f s, the hands point until the eyes are back", sec);
    }
    else if (event == BRIDGE_OFF) {
        LOGEV("gaze bridge off after %.1f s", sec);
    }
}

// Whether a source may point at a panel or the grid: the ones the pointing
// source is picked from, so not a hand that only pinches, not a sleeping
// pointer, and not a controller lying down while the eyes point
static int canPoint(XrCtx* ctx, const InputFrame* f, int h) {
    if (!f->aimValid[h] || !ctx->pointerAwake) {
        return 0;
    }
    if (h >= HAND_COUNT) {
        return 1;
    }
    return !f->pinchOnly[h] && !(gazePointing(ctx) && !handInUse(ctx, h));
}

// Gaze has no button of its own, so a pinch from either hand clicks wherever
// the eyes have landed
static void gazeTrigger(XrCtx* ctx, const InputFrame* f) {
    if (f->aimValid[SRC_GAZE]) {
        ctx->triggerDown[SRC_GAZE] = ctx->triggerDown[HAND_LEFT] || ctx->triggerDown[HAND_RIGHT];
        ctx->triggerEdge[SRC_GAZE] = ctx->triggerEdge[HAND_LEFT] || ctx->triggerEdge[HAND_RIGHT];
        ctx->usingHands[SRC_GAZE] = 1;
    }
    else {
        ctx->triggerDown[SRC_GAZE] = 0;
        ctx->triggerEdge[SRC_GAZE] = 0;
        ctx->usingHands[SRC_GAZE] = 0;
    }
}

// Drops whatever the pointer was holding once it stops being watched
static void releaseInput(XrCtx* ctx, float* out) {
    ctx->kbMods = 0;
    ctx->kbShiftTime = 0;
    ctx->panelDrag = ctx->wristVisible = 0;
    ctx->gazeRestNs = 0;
    memset(ctx->handPoseAt, 0, sizeof(ctx->handPoseAt));
    memset(ctx->palmSince, 0, sizeof(ctx->palmSince));
    memset(ctx->kbRepeats, 0, sizeof(ctx->kbRepeats));
    ctx->buttonsDown = 0;
    ctx->beamVisible = 0;
    // Nothing is being read, so last frame's answer must not stand
    ctx->aimTracked[HAND_LEFT] = 0;
    ctx->aimTracked[HAND_RIGHT] = 0;
    // And the eyes are not being asked for, which is not their going missing
    gazeBridgeTrack(&ctx->gazeBridge, 0, 0, 0);
    if (ctx->grabMode != 0) {
        // Dropping focus mid grab has to count as letting go, or the
        // anchor is stale when focus comes back and the screen jumps
        ctx->grabMode = 0;
        ctx->grabByGaze = 0;
        ctx->poseDirty = 1;
    }
    if (ctx->cogDragSlider >= 0) {
        // Same for a slider: a drag must not survive the trigger it
        // was being held with going unwatched. Ending it here still
        // writes the value, since out is flushed on the way out.
        cogDragEnded(ctx, out);
    }
}

// The buttons along the bar, claimed off what the hover test said about the
// same point. u and v are on the bar's frame, which is the picture outside a
// room and a frame under the room's picture inside one.
static int furnitureHover(XrCtx* ctx, int hover, float u, float v, const BarFrame* bar) {
    // The button reaches past the left end of the bar's zone, so it is tested
    // here rather than after a hand has been picked. Otherwise the part of it
    // outside that zone belongs to no hand at all.
    if ((hover == HOVER_NONE || hover == HOVER_BAR)
            && barButtonHit(ctx, BAR_SLOT_ENV, u, v, bar)) {
        hover = HOVER_ENVBUTTON;
    }
    // The cog is the same button on the other side of the bar, so it is
    // claimed the same way
    if ((hover == HOVER_NONE || hover == HOVER_BAR)
            && barButtonHit(ctx, BAR_SLOT_COG, u, v, bar)) {
        hover = HOVER_COGBUTTON;
    }
    // The rest sit further out, past the ends of the bar's zone entirely.
    // That is halo ground, so each has to claim the halo back or the ray
    // never reaches it: the keyboard and the exit button one place out, then
    // gamepad mode and the ray's switch, then head aim and the 3D switch.
    static const int OUTER[6] = {
        BAR_SLOT_KB, BAR_SLOT_EXIT, BAR_SLOT_PAD, BAR_SLOT_AIM, BAR_SLOT_RAY, BAR_SLOT_STEREO
    };
    static const int HOVERS[6] = {
        HOVER_KBBUTTON, HOVER_EXITBUTTON, HOVER_PADBUTTON, HOVER_AIMBUTTON, HOVER_RAYBUTTON,
        HOVER_STEREOBUTTON
    };
    for (int i = 0; i < 6; i++) {
        if ((hover == HOVER_NONE || hover == HOVER_BAR || hover == HOVER_HALO)
                && barButtonHit(ctx, OUTER[i], u, v, bar)) {
            hover = HOVERS[i];
        }
    }
    return hover;
}

// In a room the picture is on the room's wall and the bar hangs under it in
// the same plane, larger than the picture's own share would make it. The
// picture keeps what lands on it, then the buttons take theirs, then the
// corner brackets, then the bar's zone, and anything else is the picture's
// margin or nothing. The buttons go before the brackets because on a small
// picture the row is wider than the picture and its outer buttons sit under
// the bottom corners: a button is a small target, and a bracket still has the
// rest of its zone and the top corners do the same. The hit is left in the
// coordinates of whichever of the two claimed it.
static void roomHover(XrCtx* ctx, InputFrame* f, int h) {
    float pu = 0.0f, pv = 0.0f;
    int picture = HOVER_NONE;
    if (screenProject(f->aimPoses[h], f->screenPose, ctx->screenWidth, f->height,
                      f->radius, f->curved, &pu, &pv)) {
        picture = hoverTest(pu, pv, ctx->screenWidth, f->height, f->cornerSide,
                            &f->corners[h]);
    }
    if (picture == HOVER_SCREEN) {
        f->hovers[h] = picture;
        f->hitU[h] = pu;
        f->hitV[h] = pv;
        return;
    }

    float su, sv;
    const BarFrame* bar = &f->bar;
    int row = HOVER_NONE;
    if (screenProject(f->aimPoses[h], bar->pose, bar->width, bar->height, bar->radius,
                      bar->curved, &su, &sv)) {
        int unused;
        row = furnitureHover(ctx, hoverTest(su, sv, bar->width, bar->height, 0.0f, &unused),
                             su, sv, bar);
    }
    if (onFurniture(row) && row != HOVER_BAR) {
        f->hovers[h] = row;
        f->hitU[h] = su;
        f->hitV[h] = sv;
        return;
    }
    if (picture == HOVER_CORNER) {
        f->hovers[h] = picture;
        f->hitU[h] = pu;
        f->hitV[h] = pv;
        return;
    }
    if (row == HOVER_BAR) {
        f->hovers[h] = row;
        f->hitU[h] = su;
        f->hitV[h] = sv;
        return;
    }

    // The picture's own bar zone means nothing here, the frame's does
    f->hovers[h] = picture == HOVER_BAR ? HOVER_HALO : picture;
    f->hitU[h] = pu;
    f->hitV[h] = pv;
}

// Pictures take priority over neighbouring controls. In the gaps the
// first actual handle wins over any margin, in compositor stacking order.
static void desktopHover(XrCtx* ctx, InputFrame* f, int h) {
    Desktop* d = &ctx->desktop;
    DesktopRegion r;
    float u, v;
    if (desktopHit(d, ctx->videoWidth, streamAspect(ctx), ctx->cylinderSupported,
                   f->aimPoses[h], &r, &u, &v)) {
        f->region[h] = r.index;
        f->hitU[h] = u;
        f->hitV[h] = v;
        f->hovers[h] = HOVER_SCREEN;
        return;
    }
    for (int layer = desktopCount(d->slot) - 1; layer >= 0; layer--) {
        r = screenRegion(ctx, desktopIndex(d, layer));
        DesktopScreen s = r.screen;
        if (!screenProject(f->aimPoses[h], s.pose, s.width, r.height, s.radius, r.curved, &u, &v)) continue;
        float fit = r.curved ? cylinderFit(s.width, s.radius) : 1;
        BarFrame bar = {.pose = s.pose, .width = s.width * fit, .height = r.height * fit,
                        .radius = s.radius, .curved = r.curved};
        int corner = 0;
        int hover = hoverTest(u, v, s.width, r.height, CORNER_FRAC * s.width, &corner);
        hover = furnitureHover(ctx, hover, u, v, &bar);
        if (hover == HOVER_NONE || (hover == HOVER_HALO && f->hovers[h] != HOVER_NONE)) continue;
        f->region[h] = r.index;
        f->hitU[h] = u;
        f->hitV[h] = v;
        f->corners[h] = corner;
        f->hovers[h] = hover;
        if (hover != HOVER_HALO) return;
    }
}

// Where a source's ray lands: the keyboard, the picture and its furniture, or
// in a room the picture and the stand in
static void hoverSource(XrCtx* ctx, InputFrame* f, int h) {
    // The keyboard is not modal, but it does own the ground it covers: it
    // hangs in front of the bar, so a ray that lands on it must not reach the
    // picture or the furniture behind.
    float kbU, kbV;
    int onKeyboard = ctx->kbOpen
            && screenProject(f->aimPoses[h], ctx->kbPose, ctx->kbW, ctx->kbH, 0.0f, 0,
                             &kbU, &kbV)
            && kbU >= 0.0f && kbU <= 1.0f && kbV >= 0.0f && kbV <= 1.0f;
    if (onKeyboard) {
        f->hovers[h] = HOVER_KBPANEL;
        f->hitU[h] = kbU;
        f->hitV[h] = kbV;
    }
    else if (ctx->desktop.slot) {
        desktopHover(ctx, f, h);
    }
    else if (!f->roomOn) {
        if (screenProject(f->aimPoses[h], f->screenPose, ctx->screenWidth, f->height,
                          f->radius, f->curved, &f->hitU[h], &f->hitV[h])) {
            int hover = hoverTest(f->hitU[h], f->hitV[h], ctx->screenWidth, f->height,
                                  f->cornerSide, &f->corners[h]);
            f->hovers[h] = furnitureHover(ctx, hover, f->hitU[h], f->hitV[h], &f->bar);
        }
    }
    else {
        roomHover(ctx, f, h);
    }
}

// How fast the head is turning in the world, for the guard on a drag the eyes
// started. Head locked, a still hand stays put in the room while the head
// turns, so the world is the frame that matters either way.
static void updateHeadTurn(XrCtx* ctx, InputFrame* f) {
    if (!f->xform.ok) {
        ctx->headTurnLastValid = 0;
        ctx->headTurnRate = 0.0f;
        return;
    }
    ctx->headTurnRate = ctx->headTurnLastValid
            ? turnRateDegS(f->xform.head.orientation, ctx->headTurnLast, f->dt) : 0.0f;
    ctx->headTurnLast = f->xform.head.orientation;
    ctx->headTurnLastValid = 1;
}

// Says which source a hand's pinch is read from, the first time a hand uses
// it in the session: on a hand profile, or with no profile at all and the
// joints finding a hand
static void sayPinchSource(XrCtx* ctx, int h) {
    int src = ctx->pinchSrc[h];
    int seen = ctx->profileKind[h] == PROFILE_HANDS
            || (ctx->profileKind[h] == PROFILE_NONE && ctx->tipsValid[h]);
    if (!seen || (ctx->pinchSrcSaid & (1u << src))) {
        return;
    }
    ctx->pinchSrcSaid |= 1u << src;
    switch (src) {
        case PINCH_SRC_VALUE: {
            float on, off;
            pinchValuePair(ctx->onExtHands[h], &on, &off);
            LOGEV("pinch: the runtime's pinch value (%s), on %.2f, off %.2f", ctx->onExtHands[h]
                  ? "hand_interaction_ext" : "microsoft hand_interaction select", on, off);
            break;
        }
        case PINCH_SRC_AIM:
            LOGEV("pinch: the runtime's pinching flag (XR_FB_hand_tracking_aim), no hand "
                  "profile with a pinch on hand %d", h);
            break;
        case PINCH_SRC_JOINTS:
            LOGEV("pinch: thumb to index tip off the joints, on %.0f mm, off %.0f mm, the "
                  "runtime giving no pinch on hand %d", PINCH_ON_M * 1000.0f,
                  PINCH_OFF_M * 1000.0f, h);
            break;
        default:
            LOGEV("pinch: nothing to read one from on hand %d", h);
            break;
    }
}

// Reads every source: the triggers, the aim poses and where each ray lands
static void readSources(XrCtx* ctx, InputFrame* f) {
    int gazeSpace = ctx->aimSpaces[SRC_GAZE] != XR_NULL_HANDLE;
    // A controller that is the pad's points at nothing and presses nothing, so
    // it is never read here
    for (int h = 0; h < HAND_COUNT; h++) {
        if (padHand(ctx, h)) {
            padHandAway(ctx, h);
        }
    }
    // The eyes point and the hands only pinch, which is the rule while gaze
    // is on and no controller is in use
    int gazeMode = gazePointing(ctx) && gazeSpace;
    // The bridge still asks for the gaze, since it has to see the eyes come
    // back, but gives it nothing to point with
    int gazeWatch = gazeWanted(ctx) && gazeSpace;
    for (int h = 0; h < SRC_COUNT; h++) {
        if (h < HAND_COUNT && padHand(ctx, h)) {
            continue;
        }
        if (h < HAND_COUNT) {
            f->grab[h] = seenGrip(ctx, h);
            f->stick[h] = seenStick(ctx, h);
            int wasDown = ctx->triggerDown[h];
            int gated = ctx->deck.open || (ctx->deck.blocked & (1 << h));
            float value = gated ? readFloat(ctx,
                    onHandActions(ctx, h) ? ctx->handPinchAction : ctx->triggerAction, h, &f->deckValid[h])
                    : seenTrigger(ctx, h);
            // The joints are read whatever is on the hand, since the ray and
            // the point a drag follows come out of them too
            readJoints(ctx, h, &f->xform, &f->headPose, f->headValid);
            if (ctx->profileKind[h] == PROFILE_CONTROLLER) {
                ctx->pinchDown[h] = 0;
                ctx->triggerDown[h] = pressHysteresis(value, wasDown, PRESS_ON, PRESS_OFF);
            }
            else {
                // A hand's pinch comes from one source, the runtime's own
                // where it gives one, and is a press the frame it crosses.
                // Runtimes that offer nothing leave it at rest, which is what
                // a headset with nothing in its hands should report.
                int bound = (ctx->extHandClick && ctx->onExtHands[h])
                        || (ctx->msftHandClick && ctx->onMsftHands[h]);
                ctx->pinchSrc[h] = pinchSource(bound, ctx->handAim, ctx->jointTracking);
                if (gated && ctx->pinchSrc[h] != PINCH_SRC_VALUE)
                    f->deckValid[h] = ctx->deck.pinchValid[h];
                ctx->pinchDown[h] = pinchStep(ctx->pinchSrc[h], ctx->onExtHands[h],
                                              ctx->pinchDown[h], value, ctx->aimPinch[h],
                                              ctx->tipsValid[h], ctx->tipGap[h]);
                ctx->triggerDown[h] = ctx->pinchDown[h];
                sayPinchSource(ctx, h);
            }
            ctx->triggerEdge[h] = ctx->triggerDown[h] && !wasDown;

            // Diagnostics only. A press held from a pinch reads zero here, so
            // a hand click shows as a hold that never leaves 0.00.
            ctx->triggerValue[h] = value;
            if (ctx->triggerEdge[h]) {
                ctx->triggerHoldMin[h] = value;
                ctx->triggerDipFrames[h] = 0;
                ctx->triggerRetaps[h] = 0;
                ctx->triggerDipping[h] = 0;
            }
            else if (ctx->triggerDown[h]) {
                if (value < ctx->triggerHoldMin[h]) {
                    ctx->triggerHoldMin[h] = value;
                }
                if (value < PRESS_ON) {
                    ctx->triggerDipFrames[h]++;
                    ctx->triggerDipping[h] = 1;
                }
                else if (ctx->triggerDipping[h]) {
                    ctx->triggerRetaps[h]++;
                    ctx->triggerDipping[h] = 0;
                }
            }
        }
        else if (!gazeWatch) {
            // No eyes, or a controller is doing the pointing: the gaze ray is
            // not built at all, so it hovers nothing and the pinch that stands
            // in for its button is left to the hands' own rays
            continue;
        }

        XrSpaceLocation loc = { XR_TYPE_SPACE_LOCATION };
        const XrSpaceLocationFlags needed = XR_SPACE_LOCATION_POSITION_VALID_BIT
                | XR_SPACE_LOCATION_ORIENTATION_VALID_BIT;
        // Never the controller's on a hand: once the runtime has moved the
        // hand over, that can go on reporting a pose, fully valid, from
        // wherever the controller was put down
        int handActions = onHandActions(ctx, h);
        XrSpace space = handActions ? ctx->handAimSpaces[h] : ctx->aimSpaces[h];
        int ok = space != XR_NULL_HANDLE
                && XR_SUCCEEDED(xrLocateSpace(space, ctx->localSpace,
                                              ctx->predictedDisplayTime, &loc))
                && intoFrame(&f->xform, &loc.pose);
        int located = ok && (loc.locationFlags & needed) == needed;
        if (h == SRC_GAZE) {
            // Tracked as well as valid. Untracked takes the not located path
            // below and leaves the gaze invalid for the frame.
            located = ok && gazeUsable((unsigned)loc.locationFlags);
            f->gazeAsked = 1;
            f->gazeUsable = located;
        }
        else {
            // A hand the runtime has lost still reports a last known pose, and
            // taking that for a controller in use is what made the pointing
            // flap between it and the eyes
            ctx->aimTracked[h] = located && aimFullyTracked((unsigned)loc.locationFlags)
                    && actionPoseActive(ctx, handActions ? ctx->handAimAction : ctx->aimAction,
                                        h);
        }
        int fromJoints = 0;
        if (!located) {
            // No controller and no pointer pose from the runtime, so the ray
            // built out of the joints stands in. This is what makes hand
            // pointing work on runtimes that refuse the hand profile.
            if (h < HAND_COUNT && ctx->handRayValid[h]) {
                loc.pose = ctx->handRay[h];
                fromJoints = 1;
            }
            else {
                // Filtering across a tracking gap would sweep the ray in
                // from wherever the hand was last seen
                if (h < HAND_COUNT) {
                    ctx->aimFilterPos[h][0].valid = 0;
                    ctx->aimFilterPos[h][1].valid = 0;
                    ctx->aimFilterPos[h][2].valid = 0;
                    ctx->aimFilterRot[h].valid = 0;
                }
                continue;
            }
        }
        // The eyes are back but the bridge keeps the pointer with the hands
        // until the pinches let go, so the pose goes no further
        if (h == SRC_GAZE && !gazeMode) {
            continue;
        }
        // Hands and controllers go through the pose filter. Gaze does not:
        // eyes move in saccades and the cursor is already smoothed downstream.
        if (h < HAND_COUNT) {
            XrPosef filtered = loc.pose;
            filtered.position.x = euroFilter(&ctx->aimFilterPos[h][0], filtered.position.x,
                                             f->dt, ctx->aimMinCutoff, ctx->aimBeta);
            filtered.position.y = euroFilter(&ctx->aimFilterPos[h][1], filtered.position.y,
                                             f->dt, ctx->aimMinCutoff, ctx->aimBeta);
            filtered.position.z = euroFilter(&ctx->aimFilterPos[h][2], filtered.position.z,
                                             f->dt, ctx->aimMinCutoff, ctx->aimBeta);
            filtered.orientation = euroFilterQuat(&ctx->aimFilterRot[h], filtered.orientation,
                                                  f->dt, ctx->aimMinCutoff, ctx->aimBeta);
            // The fingers close towards each other on a pinch. Briefly
            // anchor the hit before that motion, then allow a deliberate drag.
            if (ctx->usingHands[h] || fromJoints) {
                if (ctx->triggerEdge[h] && ctx->handPoseAt[h] &&
                        f->now - ctx->handPoseAt[h] < 60000000LL &&
                        aimNear(filtered.orientation, ctx->lastHandPose[h].orientation)) {
                    ctx->pinchAnchor[h] = ctx->lastHandPose[h];
                    ctx->anchoredUntil[h] = f->now + 70000000LL;
                }
                ctx->lastHandPose[h] = filtered;
                ctx->handPoseAt[h] = f->now;
                if (!ctx->triggerDown[h]) ctx->anchoredUntil[h] = 0;
                if (f->now < ctx->anchoredUntil[h]) filtered = ctx->pinchAnchor[h];
            } else {
                ctx->handPoseAt[h] = ctx->anchoredUntil[h] = 0;
            }
            f->aimPoses[h] = filtered;
        }
        else {
            f->aimPoses[h] = loc.pose;
        }
        f->aimValid[h] = 1;
        if (h < HAND_COUNT && (ctx->deck.open || ctx->deck.blocked)) {
            f->deckValid[h] &= fromJoints ? ctx->profileKind[h] != PROFILE_CONTROLLER &&
                    ctx->deck.wristValid[h] : ctx->aimTracked[h];
        }

        if (ctx->poseSeen[h] && f->dt > 0.0f) {
            Vec3 now3 = { loc.pose.position.x, loc.pose.position.y, loc.pose.position.z };
            Vec3 was3 = { ctx->lastAim[h].position.x, ctx->lastAim[h].position.y,
                          ctx->lastAim[h].position.z };
            Vec3 step = vecSub(now3, was3);
            float speed = sqrtf(step.x * step.x + step.y * step.y + step.z * step.z) / f->dt;

            // Angle between the two orientations, from the dot product of the
            // quaternions, which is half the rotation
            XrQuaternionf a = loc.pose.orientation, b = ctx->lastAim[h].orientation;
            float dot = fabsf(a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w);
            if (dot > 1.0f) {
                dot = 1.0f;
            }
            float turn = 2.0f * acosf(dot) / f->dt;

            // Hands and eyes are never still, so their motion says nothing
            // about intent and the gate would just hold the pointer on forever.
            // A locked hand's is taken back out once the lock is applied.
            if (!ctx->usingHands[h] && h != SRC_GAZE
                    && (speed > POINTER_MOVE_SPEED || turn > POINTER_TURN_SPEED)) {
                f->moved = 1;
                f->handMoved[h] = 1;
            }
        }
        ctx->lastAim[h] = loc.pose;
        ctx->poseSeen[h] = 1;

        // A tracked hand's ray is a guess drawn from the shoulder through the
        // knuckle, so left pointing while the eyes do it would claim every
        // press they aimed and drag whatever it lay across
        if (gazeMode && h < HAND_COUNT && (ctx->usingHands[h] || fromJoints)) {
            f->pinchOnly[h] = 1;
            continue;
        }
        if (h == SRC_GAZE) {
            if (!ctx->gazeRestNs || !aimNear(ctx->gazeRestDirection, loc.pose.orientation)) {
                ctx->gazeRestDirection = loc.pose.orientation;
                ctx->gazeRestNs = f->now;
            }
            // Keep tracking alive for the hand fallback, but do not light
            // controls that the eyes are merely passing over.
            if (f->now - ctx->gazeRestNs < 40000000LL && !ctx->triggerDown[h]) {
                f->aimValid[h] = 0;
                continue;
            }
        }
        hoverSource(ctx, f, h);
    }
}

// Puts the hand lock hint away, for good when asked, which Java stores so later
// sessions skip it
static void closeHandHint(XrCtx* ctx, InputFrame* f, int forGood, const char* by) {
    ctx->hintOpen = 0;
    ctx->hintHoverZone = HINT_ZONE_NONE;
    if (forGood) {
        f->out[IN_HINT] = 1.0f;
    }
    LOGEV("hand lock hint put away by %s, %s", by,
          forGood ? "not shown again" : "back next session");
}

// Locks the hands out or lets them back in, from the triple pinch
static void setHandsLocked(XrCtx* ctx, int locked, const char* from) {
    ctx->handsLocked = locked;
    LOGEV("hands %s by %s", locked ? "locked" : "unlocked", from);
    if (locked) {
        // Put the ray away and let go of anything held, so locking mid drag
        // does not leave the screen stuck to a hand or a button down on the
        // host
        ctx->pointerAwake = 0;
        ctx->buttonsDown = 0;
        ctx->stillFor = 0.0f;
        ctx->movingFor = 0.0f;
        if (ctx->grabMode != GRAB_NONE) {
            ctx->grabMode = GRAB_NONE;
            ctx->grabByGaze = 0;
            ctx->poseDirty = 1;
        }
    }
}

// The triple pinch, which is what turns the lock. Read before the lock is
// applied, since a locked hand has to be able to use it to get back, and off
// the press the pinch makes, whichever way the runtime reports it. The first
// two presses are left alone, so a click is never late; the third is held
// back from everything until it lets go, whichever way the lock went.
static void updateLockGesture(XrCtx* ctx, InputFrame* f) {
    for (int h = 0; h < HAND_COUNT; h++) {
        if (!ctx->handsEnabled || ctx->profileKind[h] == PROFILE_CONTROLLER) {
            triplePinchReset(&ctx->triplePinch[h]);
            continue;
        }
        if (triplePinchStep(&ctx->triplePinch[h], ctx->triggerDown[h], f->now)) {
            // Trying what the hint says puts the hint away too
            if (ctx->hintOpen) {
                closeHandHint(ctx, f, 0, "the triple pinch");
            }
            setHandsLocked(ctx, !ctx->handsLocked, "the triple pinch");
            // Nothing in view moves when a gesture locks the hands, so the
            // toast says so
            noticePush(&ctx->notices, ctx->handsLocked ? TOAST_HANDS_LOCKED
                                                       : TOAST_HANDS_UNLOCKED, 0);
        }
        if (triplePinchHeld(&ctx->triplePinch[h])) {
            ctx->triggerDown[h] = 0;
            ctx->triggerEdge[h] = 0;
        }
    }
}

// Keeps locked hands off everything, and gives gaze the pinch it clicks with
static void applyHandLock(XrCtx* ctx, InputFrame* f) {
    // Locked hands reach nothing. Everything is dropped at once, the aim as
    // well as the pinch, so there is no ray to chase, no click to land and no
    // grab to start, and their movement wakes nothing either. Every hand
    // that is not a controller, the test the triple pinch reads by, so a
    // hand pinching off the joints or the aim flag is locked as surely as
    // one on a hand profile. The triple pinch is read before this, so it
    // still gets them back. Controllers are untouched: they never had the
    // problem.
    int locked = 0;
    for (int h = 0; h < HAND_COUNT; h++) {
        if (!ctx->handsLocked || ctx->profileKind[h] == PROFILE_CONTROLLER) {
            continue;
        }
        f->hovers[h] = HOVER_NONE;
        f->aimValid[h] = 0;
        f->handMoved[h] = 0;
        ctx->triggerDown[h] = 0;
        ctx->triggerEdge[h] = 0;
        locked = 1;
    }
    // Movement is only ever a hand's, so what is left of it is the hands
    // still free
    if (locked) {
        f->moved = f->handMoved[HAND_LEFT] || f->handMoved[HAND_RIGHT];
    }

    gazeTrigger(ctx, f);
}

// Whether a button is down on this controller. Each is read on this hand's
// own path, since a press on the other controller says nothing about this one.
static int controllerPressed(XrCtx* ctx, const InputFrame* f, int h) {
    return ctx->triggerDown[h] || f->grab[h] > PRESS_ON || stickPushed(f->stick[h])
            || actionBool(ctx, ctx->rightClickAction, h)
            || actionBool(ctx, ctx->middleClickAction, h)
            || seenStickClick(ctx, h);
}

// The pointer's clock again, one per controller. The shared one is held on by
// the other hand and the eyes, so on its own it never retires a controller
// that was put down, and while the eyes point a controller has to be awake on
// this one to take the pointer off them.
static void updateControllerClocks(XrCtx* ctx, InputFrame* f) {
    int eyesPoint = ctx->eyeGaze && ctx->gazeEnabled;
    int swallowed = 0;
    for (int h = 0; h < HAND_COUNT; h++) {
        // The pad's controllers are never in use as pointers, so the eyes keep
        // the pointer however the buttons are pressed
        if (ctx->profileKind[h] != PROFILE_CONTROLLER || padHand(ctx, h)) {
            controllerClockReset(&ctx->aimClock[h]);
            continue;
        }
        // Where the eyes point, movement alone never wakes a controller: one
        // lying on a lap and nudged took the pointing off them for five
        // seconds at a time, often with its ray on nothing
        int pressWakes = eyesPoint;
        int pressed = pressWakes && controllerPressed(ctx, f, h);
        int holding = ctx->triggerDown[h] || stickPushed(f->stick[h]);
        int swallow = 0;
        int event = controllerClockStep(&ctx->aimClock[h], f->dt, f->handMoved[h], pressed,
                                        holding, ctx->triggerDown[h], pressWakes,
                                        ctx->pointerSleepOn, ctx->pointerWake,
                                        ctx->pointerSleep, &swallow);
        if (event == CLOCK_PRESSED || event == CLOCK_PICKED_UP) {
            LOGI("controller %d %s, its ray is back", h,
                 event == CLOCK_PRESSED ? "pressed" : "picked up");
            // The shared pointer comes with it, or nothing would hover
            ctx->pointerAwake = 1;
            ctx->stillFor = 0.0f;
        }
        else if (event == CLOCK_PUT_DOWN) {
            LOGI("controller %d put down, its ray is gone", h);
        }
        // The press that woke it is held back for as long as it is held: its
        // ray was hidden, so there was nothing to aim it with
        if (swallow) {
            ctx->triggerDown[h] = 0;
            ctx->triggerEdge[h] = 0;
            swallowed = 1;
        }
    }
    // The eyes were already handed whatever trigger was down, so one held
    // back here has to come off them too
    if (swallowed && ctx->usingHands[SRC_GAZE]) {
        gazeTrigger(ctx, f);
    }
}

// Wakes the pointer on a pinch or a deliberate move and retires it once the
// controller has been still a while
static void updatePointerWake(XrCtx* ctx, InputFrame* f) {
    // A pinch is what a hand has instead of deliberate movement: it turns the
    // pointer on, and keeps it on for as long as pinches keep arriving. The
    // one that does the waking is swallowed rather than passed on as a click,
    // since the user was reaching for the pointer and not for the screen.
    for (int h = 0; h < SRC_COUNT; h++) {
        if (!ctx->usingHands[h]) {
            ctx->pinchSwallowed[h] = 0;
            continue;
        }
        if (ctx->triggerDown[h]) {
            f->pinching = 1;
            if (!ctx->pointerAwake) {
                ctx->pointerAwake = 1;
                ctx->pinchSwallowed[h] = 1;
            }
        }
        else {
            ctx->pinchSwallowed[h] = 0;
        }
        if (ctx->pinchSwallowed[h]) {
            ctx->triggerDown[h] = 0;
            ctx->triggerEdge[h] = 0;
        }
    }

    // A press taken by the grid, the panel or the keyboard stays taken for as
    // long as it is held, and letting go is what hands the trigger back
    for (int h = 0; h < SRC_COUNT; h++) {
        if (!ctx->triggerDown[h]) {
            ctx->triggerSwallowed[h] = 0;
        }
    }

    // The thumbstick is as deliberate as a pinch: a controller held still
    // while a long page scrolled used to be retired mid scroll, and the stick
    // did nothing until it was waved about. A push wakes the pointer at once
    // and holds it up for the usual time after the last one.
    int stick = stickPushed(f->stick[HAND_LEFT]) || stickPushed(f->stick[HAND_RIGHT]);
    if (stick) {
        ctx->pointerAwake = 1;
    }

    // Deliberate movement wakes the pointer, a controller put down retires it
    if (f->pinching || stick) {
        // Only the pinch clock matters while hands are in charge
        ctx->stillFor = 0.0f;
        ctx->movingFor = 0.0f;
    }
    else if (f->moved) {
        ctx->movingFor += f->dt;
        ctx->stillFor = 0.0f;
        if (ctx->movingFor >= ctx->pointerWake) {
            ctx->pointerAwake = 1;
        }
    }
    else {
        ctx->stillFor += f->dt;
        ctx->movingFor = 0.0f;
        if (ctx->stillFor >= ctx->pointerSleep) {
            ctx->pointerAwake = 0;
        }
    }

    // With the pause switched off a controller in the hand keeps the pointer
    // up however still it is held, so the stick and the trigger always work.
    // Hands keep their own rule, since a resting hand points at the screen.
    if (!ctx->pointerSleepOn && (ctx->profileKind[HAND_LEFT] == PROFILE_CONTROLLER
                                 || ctx->profileKind[HAND_RIGHT] == PROFILE_CONTROLLER)) {
        ctx->pointerAwake = 1;
        ctx->stillFor = 0.0f;
    }

    // The hand lock hint and the Ko-fi sheet wait on a press, so the pointer
    // stays up under them. Retiring there would cost the press that puts one
    // away as a waking pinch.
    if (ctx->hintOpen || ctx->kofiOpen) {
        ctx->pointerAwake = 1;
        ctx->stillFor = 0.0f;
    }

    updateControllerClocks(ctx, f);
}

// Chooses the source doing the pointing, and what it is over
static void pickPointingSource(XrCtx* ctx, InputFrame* f) {
    // The hand holding the trigger wins, so a drag is never stolen by the other
    // one drifting across the screen. Right hand otherwise.
    static const int order[SRC_COUNT] = { HAND_RIGHT, HAND_LEFT, SRC_GAZE };

    // While the eyes point, a controller has to be in use to take the pointer
    // off them. One put down goes on reporting a pose, and lying with its ray
    // across a button it lit the button and ate every pinch aimed elsewhere.
    if (gazePointing(ctx)) {
        for (int h = 0; h < HAND_COUNT; h++) {
            if (!handInUse(ctx, h)) {
                f->hovers[h] = HOVER_NONE;
            }
        }
    }

    f->hand = -1;
    for (int i = 0; i < SRC_COUNT; i++) {
        int h = order[i];
        if (f->hovers[h] == HOVER_SCREEN && ctx->triggerDown[h]) {
            f->hand = h;
            break;
        }
    }
    // A hand on something beats one merely near it, so a controller resting in
    // the margin never takes the pointer off the one being aimed
    for (int pass = 0; pass < 2 && f->hand < 0; pass++) {
        for (int i = 0; i < SRC_COUNT && f->hand < 0; i++) {
            int h = order[i];
            if (f->hovers[h] == HOVER_NONE || (pass == 0 && f->hovers[h] == HOVER_HALO)) {
                continue;
            }
            f->hand = h;
        }
    }

    if (!ctx->pointerAwake && ctx->grabMode == GRAB_NONE) {
        f->hand = -1;
        for (int h = 0; h < SRC_COUNT; h++) {
            f->hovers[h] = HOVER_NONE;
        }
    }

    f->hover = f->hand >= 0 ? f->hovers[f->hand] : HOVER_NONE;
    if (f->hover == HOVER_CORNER) {
        ctx->hoverCorner = f->corners[f->hand];
    }
}

// Puts every button and hover mark back to rest, for this frame to relight
// whichever the ray is on
static void clearHotState(XrCtx* ctx) {
    ctx->pickerHover = -1;
    ctx->envButtonHot = 0;
    ctx->cogButtonHot = 0;
    ctx->cogHoverSlider = -1;
    ctx->cogHoverCell = -1;
    ctx->cogHoverStep = 0;
    ctx->pickerPick = -1;
    ctx->kbButtonHot = 0;
    ctx->kbHoverKey = -1;
    ctx->kbKeyDown = 0;
    ctx->exitButtonHot = 0;
    ctx->exitHoverZone = EXIT_ZONE_NONE;
    ctx->stereoButtonHot = 0;
    ctx->rayButtonHot = 0;
    ctx->aimButtonHot = 0;
    ctx->padButtonHot = 0;
    ctx->reportHoverZone = REPORT_ZONE_NONE;
    ctx->cogReportHot = 0;
    ctx->cogKofiHot = 0;
}

// The picker is modal: while it is open the ray belongs to it and nothing
// reaches the picture behind
static void updatePicker(XrCtx* ctx, InputFrame* f) {
    f->hover = HOVER_PICKER;
    // Anything the hands were pointing at before belongs to the screen,
    // and reading those coordinates as grid coordinates would land the
    // ray somewhere it never was
    f->hand = -1;
    float pickW, pickH;
    XrPosef pose = pickerPose(ctx, &pickW, &pickH);
    for (int h = 0; h < SRC_COUNT; h++) {
        float pu, pv;
        if (!canPoint(ctx, f, h)) {
            continue;
        }
        if (!screenProject(f->aimPoses[h], pose, pickW, pickH, 0.0f, 0, &pu, &pv)) {
            continue;
        }
        if (pu < 0.0f || pu > 1.0f || pv < 0.0f || pv > 1.0f) {
            continue;
        }
        // Each band is a header strip over a row of cells. The strip is a
        // label and nothing else, so pointing at one is pointing at
        // nothing and a press there closes the grid like a press outside.
        int band = (int)(pv * PICKER_ROWS);
        if (band >= PICKER_ROWS) band = PICKER_ROWS - 1;
        float inBand = pv * PICKER_TEX_H - band * PICKER_BAND_PX;
        if (inBand < PICKER_HEADER_PX) {
            continue;
        }
        int col = (int)(pu * PICKER_COLS);
        if (col >= PICKER_COLS) col = PICKER_COLS - 1;
        // The grid is drawn full whatever shipped, so a cell past the last
        // real one is a blank tile: pointing at nothing, like a header strip
        int cell = band * PICKER_COLS + col;
        if (cell >= ctx->pickerCells) {
            continue;
        }
        ctx->pickerHover = cell;
        f->hand = h;
        f->hitU[h] = pu;
        f->hitV[h] = pv;

        if (ctx->triggerEdge[h]) {
            ctx->pickerPick = ctx->pickerHover;
            ctx->pickerChoice = ctx->pickerHover;
            ctx->pickerOpen = 0;
            ctx->clickPending = 1;
            swallowTrigger(ctx, h);
        }
        break;
    }

    // A press that lands on no cell, whether on a header strip or nowhere
    // near the grid at all, closes it
    if (ctx->pickerOpen && ctx->pickerHover < 0) {
        for (int h = 0; h < SRC_COUNT; h++) {
            if (ctx->triggerEdge[h]) {
                ctx->pickerOpen = 0;
                swallowTrigger(ctx, h);
            }
        }
    }
}

// Puts the settings panel away for the report sheet, with the keyboard up
// under it on its letters and nothing held. The sheet shows once Java has
// drawn it for this opening, which the event says to do.
static void openReport(XrCtx* ctx, InputFrame* f) {
    ctx->cogOpen = 0;
    ctx->reportOpen = 1;
    ctx->reportReady = 0;
    ctx->reportSendReady = 0;
    ctx->reportHoverZone = REPORT_ZONE_NONE;
    ctx->reportPose = reportSheetPose(ctx, &ctx->reportW, &ctx->reportH);
    ctx->kbOpen = 1;
    ctx->kbState = KB_STATE_LOWER;
    ctx->kbMods = 0;
    ctx->kbPose = kbPanelPose(ctx, &ctx->kbW, &ctx->kbH);
    f->out[IN_REPORT] = (float)REPORT_OPENED;
    LOGEV("report sheet open");
}

// A press on a key: the sheet it leaves showing and what it types, one key a
// frame, which is as fast as anyone presses them. Into the report sheet
// nothing is held, since nothing there would act on Ctrl, Alt or Win and the
// host must not be left holding one.
static void pressKey(XrCtx* ctx, InputFrame* f, int key, int intoReport, int source) {
    int code = ctx->kbCodes[ctx->kbState][key];
    if (!intoReport && (code == KB_CODE_CAPS || (code == KB_CODE_SHIFT
            && ctx->kbShiftTime && f->now - ctx->kbShiftTime < 400000000LL))) {
        ctx->kbCaps = !ctx->kbCaps;
        ctx->kbState = ctx->kbCaps ? KB_STATE_UPPER : KB_STATE_LOWER;
        ctx->kbShiftTime = 0;
        ctx->kbMods = 0;
        return;
    }
    ctx->kbShiftTime = code == KB_CODE_SHIFT ? f->now : 0;
    if (code == KB_CODE_SHIFT && ctx->kbCaps) ctx->kbCaps = 0;
    KbPress press = kbPress(ctx->kbState, intoReport ? 0 : ctx->kbMods, code);
    if (intoReport) {
        press.mods = 0;
        press.codeMods = 0;
    }
    if (press.code > 0) {
        int second = f->out[IN_KEY] >= 0;
        f->out[second ? IN_KEY_TWO : IN_KEY] = (float)press.code;
        f->out[second ? IN_KEY_TWO_MODS : IN_KEY_MODS] = (float)press.codeMods;
        f->out[second ? IN_KEY_TWO_INDEX : IN_KEY_INDEX] = (float)key;
        f->out[second ? IN_KEY_TWO_SOURCE : IN_KEY_SOURCE] = (float)source;
    }
    if (press.mods != ctx->kbMods) {
        LOGI("keyboard modifiers %d -> %d%s", ctx->kbMods, press.mods,
             press.code > 0 ? ", let go after the key" : "");
    }
    ctx->kbState = ctx->kbCaps && !intoReport && press.sheet == KB_STATE_LOWER
            ? KB_STATE_UPPER : press.sheet;
    ctx->kbMods = press.mods;
    if (press.hide) {
        ctx->kbOpen = 0;
        LOGI("keyboard closed");
    }
}

// A press on a part of the report sheet. A field takes the keys, bringing
// the keyboard back if it was hidden. Send goes only once Java has said the
// note and the address will do, and closes the sheet along with Cancel.
static void pressReport(XrCtx* ctx, InputFrame* f, int zone) {
    if (zone == REPORT_ZONE_NONE || (zone == REPORT_ZONE_SEND && !ctx->reportSendReady)) {
        if (zone == REPORT_ZONE_SEND) {
            LOGI("report send pressed before the note will do");
        }
        return;
    }
    ctx->clickPending = 1;
    f->out[IN_REPORT] = (float)zone;
    if (zone == REPORT_ZONE_NOTE || zone == REPORT_ZONE_EMAIL) {
        if (!ctx->kbOpen) {
            ctx->kbOpen = 1;
            ctx->kbState = KB_STATE_LOWER;
            ctx->kbPose = kbPanelPose(ctx, &ctx->kbW, &ctx->kbH);
        }
        LOGI("report field %s takes the keys", zone == REPORT_ZONE_NOTE ? "note" : "address");
        return;
    }
    ctx->reportOpen = 0;
    ctx->kbOpen = 0;
    LOGEV("report sheet %s", zone == REPORT_ZONE_SEND ? "sent" : "cancelled");
}

// Puts the settings panel away for the Ko-fi sheet. Its art is drawn at the
// start of the session; until it has arrived the button does nothing, since a
// modal nobody can see would eat every press.
static void openKofi(XrCtx* ctx) {
    if (!ctx->kofiReady) {
        LOGI("Ko-fi pressed on the About tab before its sheet's art arrived");
        return;
    }
    ctx->cogOpen = 0;
    ctx->kofiOpen = 1;
    ctx->kofiHoverZone = KOFI_ZONE_NONE;
    ctx->kofiPose = kofiSheetPose(ctx, &ctx->kofiW, &ctx->kofiH);
    LOGEV("Ko-fi sheet open from the About tab");
}

// A press on a slider. The eyes only choose the row, so a gaze press hands the
// drag to the hand that pinched and remembers where the thumb was put.
static void cogStartDrag(XrCtx* ctx, InputFrame* f, int h, int face, int row, float pu,
                         float pv) {
    ctx->cogDragByGaze = 0;
    ctx->cogDragHand = h;
    if (h == SRC_GAZE) {
        Vec3 target = screenPoint(pu, pv, ctx->cogPose, ctx->cogW, ctx->cogH, 0.0f, 0);
        int hand = gazeDragHand(ctx, f->aimPoses, f->aimValid, target,
                                &ctx->cogDragHandStart, &ctx->cogDragScale);
        if (hand < 0) {
            // No hand to carry it, so the press sets the value where it
            // landed and the drag ends on the next frame, which is what
            // writes the value
            ctx->cogDragHand = -1;
            ctx->cogDragSlider = row;
            ctx->cogDragFace = face;
            cogApplySlider(ctx, face, row, pu);
            return;
        }
        ctx->cogDragByGaze = 1;
        ctx->cogDragHand = hand;
        ctx->cogDragStartU = pu;
        dragRampStart(&ctx->cogDragRamp, f->now);
        LOGI("gaze drag: slider %d by hand %d, scale %.2f", row, hand, ctx->cogDragScale);
    }
    ctx->cogDragSlider = row;
    ctx->cogDragFace = face;
    // Jumps to where the press landed rather than waiting for the first bit
    // of movement
    cogApplySlider(ctx, face, row, pu);
}

// Modal in the same way the grid is, and against the pose frozen when
// it opened rather than wherever the screen has since been dragged to
static void updateCogPanel(XrCtx* ctx, InputFrame* f) {
    f->hover = HOVER_COGPANEL;
    f->hand = -1;
    int face = cogFace(ctx);

    // A drag keeps the hand that started it, and keeps it even once the
    // ray has wandered off the panel, so a slider can be run to either end
    // in one go. The display and Room tabs are cells apart from their tracks.
    if (ctx->cogDragSlider >= 0 && ctx->cogDragFace != face) {
        // A room came or went mid drag, which only a debug property can do,
        // and the row under the thumb is another row now
        cogDragEnded(ctx, f->out);
    }
    else if (ctx->cogDragSlider >= 0 && cogRowIsTrack(face, ctx->cogDragSlider)) {
        int h = ctx->cogDragHand;
        float pu = 0.0f, pv = 0.0f;
        int held = h >= 0 && ctx->triggerDown[h]
                && (f->aimValid[h] || (ctx->cogDragByGaze && pinchTracked(ctx, h)));
        if (held && ctx->cogDragByGaze) {
            // The eyes picked the row, the hand runs the thumb along it: its
            // travel across the panel's own width, past a dead zone, since at
            // the gearing a far panel asks for a shaking pinch would slide it
            Vec3 travel = vecSub(gazeHandPos(ctx, f->aimPoses, h), ctx->cogDragHandStart);
            Vec3 carry = gazeDragCarry(ctx, &ctx->cogDragRamp,
                                       dragDeadZone(travel, GAZE_DRAG_DEAD_M), f->now);
            Vec3 xAxis = { 1.0f, 0.0f, 0.0f };
            Vec3 right = quatRotate(ctx->cogPose.orientation, xAxis);
            pu = ctx->cogDragStartU + vecDot(carry, right) * ctx->cogDragScale / ctx->cogW;
            if (pu < 0.0f) pu = 0.0f;
            if (pu > 1.0f) pu = 1.0f;
            pv = cogRowV(face, ctx->cogDragSlider);
        }
        else if (held) {
            held = screenProject(f->aimPoses[h], ctx->cogPose, ctx->cogW, ctx->cogH,
                                 0.0f, 0, &pu, &pv);
        }
        if (held) {
            // Still the eyes' drag as far as the rest of the frame goes, so no
            // ray is drawn out of the hand that happens to be carrying it
            f->hand = ctx->cogDragByGaze ? SRC_GAZE : h;
            f->hitU[f->hand] = pu;
            f->hitV[f->hand] = pv;
            ctx->cogHoverSlider = ctx->cogDragSlider;
            cogApplySlider(ctx, face, ctx->cogDragSlider, pu);
        }
        else {
            cogDragEnded(ctx, f->out);
        }
    }

    for (int h = 0; f->hand < 0 && h < SRC_COUNT; h++) {
        float pu, pv;
        if (!canPoint(ctx, f, h)) {
            continue;
        }
        if (!screenProject(f->aimPoses[h], ctx->cogPose, ctx->cogW, ctx->cogH,
                           0.0f, 0, &pu, &pv)) {
            continue;
        }
        if (pu < 0.0f || pu > 1.0f || pv < 0.0f || pv > 1.0f) {
            continue;
        }
        f->hand = h;
        f->hitU[h] = pu;
        f->hitV[h] = pv;

        // The tab bar runs across the top, one even slot per tab. A press
        // up here changes tab and reaches nothing else.
        if (pv < COG_TAB_BAR_B) {
            if (ctx->triggerEdge[h]) {
                int t = (int)(pu * COG_TAB_COUNT);
                if (t >= COG_TAB_COUNT) t = COG_TAB_COUNT - 1;
                ctx->cogTab = t;
                ctx->clickPending = 1;
                ctx->cogDragSlider = -1;
                ctx->cogDragHand = -1;
                ctx->cogDragFace = -1;
                ctx->cogDragByGaze = 0;
            }
            break;
        }

        // A row that can do nothing here is drawn greyed, and the ray
        // passes over it as if it were not there
        int rowCount = cogTabRowCount(face);
        int row = -1;
        for (int s = 0; s < rowCount; s++) {
            if (!cogRowLive(ctx, face, s)) {
                continue;
            }
            if (fabsf(pv - cogRowV(face, s)) < cogRowHalf(face)) {
                row = s;
                break;
            }
        }

        if (row >= 0 && !cogRowIsTrack(face, row)) {
            // Cells, so a press picks one rather than starting a drag
            int cell = cogCellAt(pu, cogRowCells(ctx, face, row));
            ctx->cogHoverSlider = cell >= 0 ? row : -1;
            ctx->cogHoverCell = cell;
            if (cell >= 0 && ctx->triggerEdge[h]) {
                cogApplyCell(ctx, face, row, cell, f->out);
                ctx->clickPending = 1;
            }
            break;
        }

        // Sliders: a step button at each end, then the run between them,
        // which stops where a button starts so a press on one is never a
        // jump along the track
        int part = row >= 0 ? cogTrackPart(pu) : TRACK_PART_NONE;
        if (part == TRACK_PART_NONE) {
            row = -1;
        }
        ctx->cogHoverSlider = row;
        if (part == TRACK_PART_DOWN || part == TRACK_PART_UP) {
            int dir = part == TRACK_PART_UP ? 1 : -1;
            ctx->cogHoverStep = dir;
            if (ctx->triggerEdge[h]) {
                cogStepTrack(ctx, face, row, dir, f->out);
                ctx->clickPending = 1;
            }
            break;
        }

        // The About tab has no rows, only the two buttons that open the
        // report sheet and the Ko-fi sheet in the panel's place
        if (face == COG_TAB_ABOUT) {
            ctx->cogReportHot = cogReportButtonAt(pu, pv);
            ctx->cogKofiHot = cogKofiButtonAt(pu, pv);
            if (ctx->cogReportHot && ctx->triggerEdge[h]) {
                ctx->clickPending = 1;
                openReport(ctx, f);
                swallowTrigger(ctx, h);
            }
            else if (ctx->cogKofiHot && ctx->triggerEdge[h]) {
                ctx->clickPending = 1;
                openKofi(ctx);
                swallowTrigger(ctx, h);
            }
            break;
        }

        // The screen, 3D and Picture tabs have a reset button under their
        // rows
        int onReset = (face == COG_TAB_SCREEN || face == COG_TAB_PICTURE
                || (face == COG_TAB_3D && !packedStereo(ctx->stereoMode)))
                && pu >= COG_RESET_L && pu <= COG_RESET_R
                && pv >= COG_RESET_T && pv <= COG_RESET_B;
        if (onReset && ctx->triggerEdge[h]) {
            ctx->clickPending = 1;
        }
        if (onReset && ctx->triggerEdge[h] && face == COG_TAB_3D) {
            // The running model's own pair, handed down when the session
            // started, so the button works the same way whatever the
            // preferences were left on. Still allowed while stereo is off,
            // where it does no harm and keeps the button from being a dead
            // rectangle.
            ctx->panelSeparation = ctx->defaultSeparation;
            ctx->separationCurrent = ctx->defaultSeparation;
            ctx->convergence = ctx->defaultConvergence;
            ctx->warpRedraw = 1;
            f->out[IN_SETTING] = (float)SETTING_RESET_3D;
            f->out[IN_SETTING_VALUE] = 0.0f;
            LOGEV("3d settings reset from the panel to separation %d, convergence %d",
                  separationUnits(ctx->defaultSeparation),
                  (int)roundf(ctx->defaultConvergence * 100.0f));
        }
        else if (onReset && ctx->triggerEdge[h] && face == COG_TAB_PICTURE) {
            // All four at once, written by the same road
            pictureReset(ctx);
            f->out[IN_SETTING] = (float)SETTING_RESET_PICTURE;
            f->out[IN_SETTING_VALUE] = 0.0f;
        }
        else if (onReset && ctx->triggerEdge[h] && ctx->desktop.slot) {
            desktopResetSelected(ctx);
        }
        else if (onReset && ctx->triggerEdge[h]) {
            // Hands the curve back to the preference and drops the
            // placement, which is all it takes: updatePlacement reseeds
            // from the preferences on the next frame and marks the pose
            // dirty itself, so the reset persists with nothing else to do.
            // The panel stays open so the jump is visible.
            ctx->panelCurve = -1.0f;
            ctx->placementValid = 0;
            LOGI("screen placement reset from the panel");
        }
        else if (row >= 0 && ctx->triggerEdge[h]) {
            cogStartDrag(ctx, f, h, face, row, pu, pv);
            ctx->clickPending = 1;
        }
    }

    // A press that lands off the panel closes it, which is also how the
    // cog button shuts what it opened. One inside that hits nothing is
    // swallowed, so a near miss does not put the panel away.
    if (f->hand < 0) {
        for (int h = 0; h < SRC_COUNT; h++) {
            if (ctx->triggerEdge[h]) {
                ctx->cogOpen = 0;
                swallowTrigger(ctx, h);
            }
        }
    }
}

// Modal like the grid and the panel, and against the pose frozen when
// it opened. Ending the stream is not something to do by accident, so
// nothing outside the prompt is reachable while it is up.
static void updateExitPrompt(XrCtx* ctx, InputFrame* f) {
    f->hover = HOVER_EXITPROMPT;
    f->hand = -1;

    for (int h = 0; h < SRC_COUNT; h++) {
        float pu, pv;
        if (!canPoint(ctx, f, h)) {
            continue;
        }
        if (!screenProject(f->aimPoses[h], ctx->exitPose, ctx->exitW, ctx->exitH,
                           0.0f, 0, &pu, &pv)) {
            continue;
        }
        if (pu < 0.0f || pu > 1.0f || pv < 0.0f || pv > 1.0f) {
            continue;
        }
        f->hand = h;
        f->hitU[h] = pu;
        f->hitV[h] = pv;
        ctx->exitHoverZone = exitPromptZone(pu, pv);

        if (ctx->triggerEdge[h]) {
            // The two buttons tick, and the rest of the sheet only closes it
            if (ctx->exitHoverZone != EXIT_ZONE_NONE) {
                ctx->clickPending = 1;
            }
            if (ctx->exitHoverZone == EXIT_ZONE_EXIT) {
                // Said once. Java takes the session down from here, and
                // the prompt closes either way so a refused exit leaves
                // the button usable.
                f->out[IN_EXIT] = 1.0f;
                LOGI("exit confirmed from the prompt");
            }
            ctx->exitConfirmOpen = 0;
            swallowTrigger(ctx, h);
        }
        break;
    }

    // A press anywhere off the sheet puts it away, the way one off the
    // grid closes that
    if (f->hand < 0) {
        for (int h = 0; h < SRC_COUNT; h++) {
            if (ctx->triggerEdge[h]) {
                ctx->exitConfirmOpen = 0;
                swallowTrigger(ctx, h);
            }
        }
    }
}

// Modal like the prompt, but with the keyboard under it reachable too, since
// that is what fills it in. Keys go to Java in the key slot as ever, and Java
// puts them in the field that has them rather than sending them to the host.
// Losing a typed note to a stray press would be worse than the other panels'
// way of closing on one, so only Cancel and Send put it away.
static void updateReport(XrCtx* ctx, InputFrame* f) {
    f->hover = HOVER_REPORT;
    f->hand = -1;

    for (int h = 0; h < SRC_COUNT; h++) {
        float pu, pv;
        if (!canPoint(ctx, f, h)) {
            continue;
        }
        if (screenProject(f->aimPoses[h], ctx->reportPose, ctx->reportW, ctx->reportH,
                          0.0f, 0, &pu, &pv)
                && pu >= 0.0f && pu <= 1.0f && pv >= 0.0f && pv <= 1.0f) {
            f->hand = h;
            f->hitU[h] = pu;
            f->hitV[h] = pv;
            ctx->reportHoverZone = reportZone(pu, pv);
            if (ctx->triggerEdge[h]) {
                pressReport(ctx, f, ctx->reportHoverZone);
                swallowTrigger(ctx, h);
            }
            break;
        }
        // The keyboard under it, which this source's hover already found
        if (ctx->kbOpen && f->hovers[h] == HOVER_KBPANEL) {
            f->hand = h;
            f->hover = HOVER_KBPANEL;
            int key = kbKeyAt(ctx, f->hitU[h], f->hitV[h]);
            ctx->kbHoverKey = key;
            ctx->kbKeyDown = key >= 0 && ctx->triggerDown[h];
            if (key >= 0 && ctx->triggerEdge[h]) {
                ctx->clickPending = 1;
                pressKey(ctx, f, key, 1, h);
                swallowTrigger(ctx, h);
            }
            break;
        }
    }

    // Anywhere else a press does nothing, and reaches nothing behind
    if (f->hand < 0) {
        for (int h = 0; h < SRC_COUNT; h++) {
            if (ctx->triggerEdge[h]) {
                swallowTrigger(ctx, h);
            }
        }
    }
}

// The hand lock hint comes up the first time in a session a hand is doing the
// pointing, once it has for a moment, with nothing else up, nothing held and
// the hands not locked, and only once its art has arrived: a modal nobody can
// see would eat every press
static void updateHintOpening(XrCtx* ctx, InputFrame* f) {
    if (!ctx->hintWanted || ctx->hintShown || !ctx->hintReady) {
        return;
    }
    int hand = -1;
    for (int h = 0; h < HAND_COUNT && hand < 0; h++) {
        if (ctx->usingHands[h] && f->aimValid[h] && !f->pinchOnly[h]) {
            hand = h;
        }
    }
    int clear = !panelUp(ctx) && !ctx->panelFadingOut && !ctx->handsLocked
            && !ctx->controllerAwake && !pressHeld(ctx);
    if (hand < 0 || !clear) {
        ctx->hintPointingNs = 0;
        return;
    }
    if (ctx->hintPointingNs == 0) {
        ctx->hintPointingNs = f->now;
    }
    if (f->now - ctx->hintPointingNs < HINT_POINTING_NS) {
        return;
    }
    ctx->hintOpen = 1;
    ctx->hintShown = 1;
    ctx->hintHoverZone = HINT_ZONE_NONE;
    ctx->hintPose = handHintPose(ctx, &ctx->hintW, &ctx->hintH);
    // The press that puts it away wants a ray to aim with
    ctx->pointerAwake = 1;
    ctx->stillFor = 0.0f;
    LOGEV("hand lock hint up: hand %d is pointing", hand);
}

// Modal like the exit prompt, against the pose frozen when it opened. All it
// asks is to be read, so any press puts it away: on "Don't show this again"
// for good, anywhere else for this session.
static void updateHandHint(XrCtx* ctx, InputFrame* f) {
    f->hover = HOVER_HINT;
    f->hand = -1;
    int zone = HINT_ZONE_NONE;
    for (int h = 0; h < SRC_COUNT; h++) {
        float pu, pv;
        if (!canPoint(ctx, f, h)) {
            continue;
        }
        if (!screenProject(f->aimPoses[h], ctx->hintPose, ctx->hintW, ctx->hintH,
                           0.0f, 0, &pu, &pv)) {
            continue;
        }
        if (pu < 0.0f || pu > 1.0f || pv < 0.0f || pv > 1.0f) {
            continue;
        }
        f->hand = h;
        f->hitU[h] = pu;
        f->hitV[h] = pv;
        zone = handHintZone(pu, pv);
        break;
    }
    ctx->hintHoverZone = zone;

    // The source on the sheet first, so a pinch the eyes aimed at a button
    // lands on it rather than reading as a press off it from the hand
    int pressed = f->hand >= 0 && ctx->triggerEdge[f->hand] ? f->hand : -1;
    for (int h = 0; h < SRC_COUNT && pressed < 0; h++) {
        if (ctx->triggerEdge[h]) {
            pressed = h;
        }
    }
    if (pressed < 0) {
        return;
    }
    int on = pressed == f->hand ? zone : HINT_ZONE_NONE;
    if (on != HINT_ZONE_NONE) {
        ctx->clickPending = 1;
    }
    closeHandHint(ctx, f, on == HINT_ZONE_NEVER,
                  on == HINT_ZONE_NEVER ? "\"Don't show this again\""
                  : on == HINT_ZONE_OK ? "OK" : "a press off its buttons");
    // The press was the sheet's, not the host's behind it
    for (int h = 0; h < SRC_COUNT; h++) {
        if (ctx->triggerEdge[h]) {
            swallowTrigger(ctx, h);
        }
    }
}

// Modal like the hint, against the pose frozen when it opened. It is there to
// be read and scanned, so any press or pinch puts it away, on its Close
// button, anywhere else on or off it, or on the cog button that stays up
// beside it, and reaches nothing behind.
static void updateKofiSheet(XrCtx* ctx, InputFrame* f) {
    f->hover = HOVER_KOFI;
    f->hand = -1;
    int zone = KOFI_ZONE_NONE;
    for (int h = 0; h < SRC_COUNT; h++) {
        float pu, pv;
        if (!canPoint(ctx, f, h)) {
            continue;
        }
        if (!screenProject(f->aimPoses[h], ctx->kofiPose, ctx->kofiW, ctx->kofiH,
                           0.0f, 0, &pu, &pv)) {
            continue;
        }
        if (pu < 0.0f || pu > 1.0f || pv < 0.0f || pv > 1.0f) {
            continue;
        }
        f->hand = h;
        f->hitU[h] = pu;
        f->hitV[h] = pv;
        zone = kofiSheetZone(pu, pv);
        break;
    }
    ctx->kofiHoverZone = zone;

    int pressed = -1;
    for (int h = 0; h < SRC_COUNT && pressed < 0; h++) {
        if (ctx->triggerEdge[h]) {
            pressed = h;
        }
    }
    if (pressed < 0) {
        return;
    }
    int onClose = pressed == f->hand && zone == KOFI_ZONE_CLOSE;
    if (onClose) {
        ctx->clickPending = 1;
    }
    ctx->kofiOpen = 0;
    ctx->kofiHoverZone = KOFI_ZONE_NONE;
    int byHand = pressed == SRC_GAZE
            || (pressed < HAND_COUNT && ctx->profileKind[pressed] != PROFILE_CONTROLLER);
    LOGEV("Ko-fi sheet put away by %s", onClose ? "Close" : byHand ? "a pinch" : "a press");
    for (int h = 0; h < SRC_COUNT; h++) {
        if (ctx->triggerEdge[h]) {
            swallowTrigger(ctx, h);
        }
    }
}

// Lights whichever piece of furniture the ray is on, and acts on a press there.
// A press on any of them, a key included, ticks.
static void updateFurniture(XrCtx* ctx, InputFrame* f) {
    int pressed = f->hand >= 0 && ctx->triggerEdge[f->hand];
    if (pressed && (f->hover == HOVER_ENVBUTTON || f->hover == HOVER_COGBUTTON
            || f->hover == HOVER_KBBUTTON || f->hover == HOVER_EXITBUTTON
            || f->hover == HOVER_STEREOBUTTON || f->hover == HOVER_RAYBUTTON
            || f->hover == HOVER_AIMBUTTON || f->hover == HOVER_PADBUTTON
            || (f->hover == HOVER_KBPANEL
                && kbKeyAt(ctx, f->hitU[f->hand], f->hitV[f->hand]) >= 0))) {
        ctx->clickPending = 1;
    }
    if (f->hover == HOVER_ENVBUTTON) {
        ctx->envButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            ctx->pickerOpen = 1;
        }
    }
    else if (f->hover == HOVER_COGBUTTON) {
        ctx->cogButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            ctx->cogOpen = !ctx->cogOpen;
            if (ctx->cogOpen) {
                // Always opens on the first tab, so the button does the same
                // thing every time
                ctx->cogTab = COG_TAB_SCREEN;
                ctx->cogPose = cogPanelPose(ctx, &ctx->cogW, &ctx->cogH);
            }
        }
    }
    else if (f->hover == HOVER_KBBUTTON) {
        ctx->kbButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            ctx->kbOpen = !ctx->kbOpen;
            if (ctx->kbOpen) {
                // Always comes up in lowercase, so the first key is where the
                // eye expects it however it was left last time
                ctx->kbState = KB_STATE_LOWER;
                ctx->kbPose = kbPanelPose(ctx, &ctx->kbW, &ctx->kbH);
            }
            LOGI("keyboard %s", ctx->kbOpen ? "open" : "closed");
        }
    }
    else if (f->hover == HOVER_EXITBUTTON) {
        ctx->exitButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            ctx->exitConfirmOpen = 1;
            ctx->exitHoverZone = EXIT_ZONE_NONE;
            ctx->exitPose = exitPromptPose(ctx, &ctx->exitW, &ctx->exitH);
            // The press belonged to the button, not to the host behind it
            swallowTrigger(ctx, f->hand);
            LOGI("exit prompt open");
        }
    }
    else if (f->hover == HOVER_STEREOBUTTON) {
        ctx->stereoButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            setStereoLive(ctx, !ctx->stereoLive, "the bar button");
            // The 3D tab rings its switch, but from the bar the only sign
            // is the picture going flat, which is easy to miss
            noticePush(&ctx->notices, ctx->stereoLive ? TOAST_3D_ON : TOAST_3D_OFF, 0);
        }
    }
    else if (f->hover == HOVER_RAYBUTTON) {
        ctx->rayButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            // The beam going or coming back under the hand is the feedback
            setRayOn(ctx, !raySwitchOn(ctx->raySetting, ctx->rayFlipped), "the bar button");
        }
    }
    else if (f->hover == HOVER_AIMBUTTON) {
        ctx->aimButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            int on = !headControlOn(ctx);
            setHeadAimOn(ctx, on, "the bar button");
            // Nothing shows it until the head turns, by which time the game
            // has turned with it
            noticePush(&ctx->notices, on ? TOAST_HEAD_AIM_ON : TOAST_HEAD_AIM_OFF, 0);
        }
    }
    else if (f->hover == HOVER_PADBUTTON) {
        ctx->padButtonHot = 1;
        if (ctx->triggerEdge[f->hand]) {
            // Pressed with a controller this is the way into gamepad mode, the
            // press held back from the pad; the way out is the hands, the eyes
            // or the switch on the controllers. Says which with a toast.
            setPadMode(ctx, !ctx->padMode, "the bar button");
        }
    }
    else if (f->hover == HOVER_KBPANEL) {
        int key = kbKeyAt(ctx, f->hitU[f->hand], f->hitV[f->hand]);
        ctx->kbHoverKey = key;
        ctx->kbKeyDown = key >= 0 && ctx->triggerDown[f->hand];
        // Both hands can type. The winning ray only determines the highlight.
    }
}

static void typeWithHands(XrCtx* ctx, InputFrame* f) {
    if (!ctx->kbOpen || ctx->reportOpen || ctx->pickerOpen || ctx->cogOpen ||
            ctx->hintOpen || ctx->exitConfirmOpen || ctx->kofiOpen) {
        memset(ctx->kbRepeats, 0, sizeof(ctx->kbRepeats));
        if (!ctx->kbOpen) {
            ctx->kbCaps = 0;
            ctx->kbShiftTime = 0;
        }
        return;
    }
    f->out[IN_KB_ACTIVE] = 1;
    int held = 0;
    for (int h = 0; h < SRC_COUNT && ctx->kbOpen; h++) {
        int over = canPoint(ctx, f, h) && f->hovers[h] == HOVER_KBPANEL;
        int key = over ? kbKeyAt(ctx, f->hitU[h], f->hitV[h]) : -1;
        if (!ctx->triggerDown[h]) key = -1;
        if (key >= 0) held |= 1 << h;
        int code = key < 0 ? 0 : ctx->kbCodes[ctx->kbState][key];
        if (kbRepeatStep(&ctx->kbRepeats[h], key, code, ctx->triggerEdge[h], f->now)) {
            pressKey(ctx, f, key, 0, h);
            ctx->clickPending = 1;
            swallowTrigger(ctx, h);
        }
    }
    f->out[IN_KB_HELD] = held;
}

// A grip over a floating keyboard or settings sheet carries the panel
// around the viewer. Use the original pose for every sample to avoid drift.
static int movePanel(XrCtx* ctx, InputFrame* f) {
    if (!f->headValid || ctx->grabMode != GRAB_NONE || ctx->cogDragSlider >= 0 ||
            ctx->reportOpen || ctx->exitConfirmOpen || ctx->pickerOpen || ctx->padMode ||
            (!ctx->cogOpen && !ctx->kbOpen)) {
        ctx->panelDrag = 0;
        return 0;
    }
    int kind = ctx->cogOpen ? 1 : 2;
    XrPosef* pose = kind == 1 ? &ctx->cogPose : &ctx->kbPose;
    if (ctx->panelDrag && ctx->panelDrag != kind) ctx->panelDrag = 0;
    if (!ctx->panelDrag) {
        for (int h = 0; h < HAND_COUNT; h++) {
            if (!canPoint(ctx, f, h) || f->grab[h] <= PRESS_ON || ctx->grabDown[h]
                    || ctx->triggerDown[h]) continue;
            float u, v;
            if (!screenProject(f->aimPoses[h], *pose, kind == 1 ? ctx->cogW : ctx->kbW,
                    kind == 1 ? ctx->cogH : ctx->kbH, 0, 0, &u, &v) ||
                    u < 0 || u > 1 || v < 0 || v > 1) continue;
            ctx->panelDrag = kind;
            ctx->panelHand = h;
            ctx->panelOrigin = *pose;
            ctx->panelPivot = f->headPose.position;
            ctx->panelAim = f->aimPoses[h].orientation;
            break;
        }
    }
    if (!ctx->panelDrag) return 0;
    int h = ctx->panelHand;
    if (!f->aimValid[h] || f->grab[h] <= PRESS_OFF) {
        ctx->panelDrag = 0;
        return 0;
    }
    XrQuaternionf turn = quatMul(f->aimPoses[h].orientation, quatConj(ctx->panelAim));
    *pose = orbitPanel(ctx->panelOrigin, ctx->panelPivot, turn);
    if (ctx->triggerDown[h]) swallowTrigger(ctx, h);
    return 1;
}

// A press that lands on nothing at all puts the keyboard away, the same way
// one off the grid or the settings panel closes those. Only empty ground
// counts: a press on the picture is a mouse click and stays one, and the
// furniture and the keys themselves keep their own meanings. Every source
// is checked rather than the one doing the pointing, so a second hand can
// dismiss it while the first is still on the screen.
static void dismissKeyboard(XrCtx* ctx, InputFrame* f) {
    if (ctx->kbOpen && !ctx->pickerOpen && !ctx->cogOpen && !ctx->exitConfirmOpen
            && !ctx->reportOpen && !ctx->hintOpen && !ctx->kofiOpen) {
        for (int h = 0; h < SRC_COUNT; h++) {
            if (!canPoint(ctx, f, h) || !ctx->triggerEdge[h]) {
                continue;
            }
            // The halo is the invisible fringe around the picture, so it reads
            // as empty space too
            if (f->hovers[h] == HOVER_NONE || f->hovers[h] == HOVER_HALO) {
                ctx->kbOpen = 0;
                swallowTrigger(ctx, h);
                LOGI("keyboard closed");
                break;
            }
        }
    }
}

// One line that says whether gaze is tracking, whether it is the thing
// doing the pointing, and whether a pinch is reaching us at all. Logged
// only when it changes, so it costs nothing while it sits still.
static void logInputSnapshot(XrCtx* ctx, InputFrame* f) {
    int snapshot = (f->aimValid[SRC_GAZE] ? 1 : 0) | (f->hand == SRC_GAZE ? 2 : 0)
            | ((ctx->triggerDown[HAND_LEFT] || ctx->triggerDown[HAND_RIGHT]) ? 4 : 0)
            | (ctx->pointerAwake ? 8 : 0);
    if (snapshot != ctx->lastSnapshot) {
        ctx->lastSnapshot = snapshot;
        LOGI("input: gaze tracked %d, pointing by gaze %d, pinch %d, awake %d",
             (snapshot & 1) != 0, (snapshot & 2) != 0, (snapshot & 4) != 0,
             (snapshot & 8) != 0);
    }
}

// Nothing goes to the host mid drag, and the ray ends on the handle
// being held rather than wherever it is now pointing
static void beamToHandle(XrCtx* ctx, InputFrame* f) {
    ctx->buttonsDown = 0;
    ctx->scrollCarry = 0.0f;
    ctx->filterU.valid = 0;
    ctx->filterV.valid = 0;

    if (f->headValid) {
        Vec3 local;
        local.z = 0.0f;
        if (ctx->grabMode == GRAB_MOVE) {
            // Where the bar is drawn, under the picture as drawn
            local.x = 0.0f;
            local.y = -(f->bar.height * 0.5f + BAR_DROP_FRAC * f->bar.width);
        }
        else {
            // The bracket being held sits a half bracket outside the
            // corner, so the ray has to end out there with it
            float side = cornerSide(ctx);
            local.x = (ctx->grabOppX > 0.0f ? -0.5f : 0.5f) * (ctx->screenWidth + side);
            local.y = (ctx->grabOppY > 0.0f ? -0.5f : 0.5f) * (f->height + side);
        }
        curveLocal(&local, f->radius, f->curved, NULL);
        Vec3 handle = quatRotate(f->screenPose.orientation, local);
        ctx->beamStart = f->aimPoses[ctx->grabHand].position;
        ctx->beamEnd.x = f->screenPose.position.x + handle.x;
        ctx->beamEnd.y = f->screenPose.position.y + handle.y;
        ctx->beamEnd.z = f->screenPose.position.z + handle.z;
        ctx->beamVisible = 1;
    }
}

// Ends the ray on the furniture under it, whichever plane that sits on
static void beamToFurniture(XrCtx* ctx, InputFrame* f) {
    Vec3 end;
    if (ctx->desktop.slot && f->hover == HOVER_HALO) {
        DesktopRegion r = screenRegion(ctx, f->region[f->hand]);
        end = screenPoint(f->hitU[f->hand], f->hitV[f->hand], r.screen.pose, r.screen.width,
                          r.height, r.screen.radius, r.curved);
    } else {
        end = furniturePoint(ctx, f->hover, f->hitU[f->hand], f->hitV[f->hand],
                             f->screenPose, f->height, f->radius, f->curved, &f->bar);
    }
    ctx->beamStart = f->aimPoses[f->hand].position;
    ctx->beamEnd.x = end.x;
    ctx->beamEnd.y = end.y;
    ctx->beamEnd.z = end.z;
    ctx->beamVisible = f->headValid;
}

// Smooths the hit point, hands it to Java and ends the ray on it
static void sendPointer(XrCtx* ctx, InputFrame* f, int hit) {
    if (!hit) {
        return;
    }
    // Filtering across a gap or a change of hands would slide the cursor
    // in from wherever it used to be
    if (f->hand != ctx->lastHand || f->now - ctx->lastHitNs > POINTER_RESET_NS) {
        ctx->filterU.valid = 0;
        ctx->filterV.valid = 0;
    }
    ctx->lastHand = f->hand;
    ctx->lastHitNs = f->now;

    // Filter in desktop coordinates. Filtering local coordinates across
    // a seam would interpolate from 1 to 0 across an entire screen.
    float rawU = f->hitU[f->hand];
    DesktopRegion r = {0};
    if (ctx->desktop.slot) {
        r = screenRegion(ctx, f->region[f->hand]);
        rawU = desktopU(r, ctx->videoWidth, rawU);
    }
    float u = euroFilter(&ctx->filterU, rawU, f->dt, ctx->pointerMinCutoff,
                         ctx->pointerBeta);
    float v = euroFilter(&ctx->filterV, f->hitV[f->hand], f->dt, ctx->pointerMinCutoff,
                         ctx->pointerBeta);
    if (ctx->desktop.slot) {
        u = fmaxf(desktopU(r, ctx->videoWidth, 0), fminf(desktopU(r, ctx->videoWidth, 1), u));
        v = fmaxf(0, fminf(1, v));
    }
    if (ctx->headAimActive) {
        // The head is turning the host's mouse, so a position from the ray
        // would fight it. The ray moves the cursor by how far its point moved
        // instead, on top of the head's turn.
        int dx, dy;
        pointerNudge(&ctx->headAimNudge, f->hand, u, v, ctx->inputFrames, ctx->videoWidth,
                     ctx->videoHeight, &dx, &dy);
        f->out[IN_MOUSE_DX] += (float)dx;
        f->out[IN_MOUSE_DY] += (float)dy;
    }
    else {
        f->out[IN_HIT] = 1.0f;
        f->out[IN_U] = u;
        f->out[IN_V] = v;
    }

    // The ray is only drawn when it lands on something, which is what
    // makes a laser readable rather than a light show
    Vec3 endPoint;
    if (ctx->desktop.slot) {
        float local = (u * ctx->videoWidth - r.x) / r.pixels;
        endPoint = screenPoint(local, v, r.screen.pose, r.screen.width, r.height, r.screen.radius, r.curved);
    } else {
        endPoint = screenPoint(u, v, f->screenPose, ctx->screenWidth, f->height, f->radius, f->curved);
    }
    ctx->beamStart = f->aimPoses[f->hand].position;
    ctx->beamEnd.x = endPoint.x;
    ctx->beamEnd.y = endPoint.y;
    ctx->beamEnd.z = endPoint.z;
    ctx->beamVisible = f->headValid;
}

// Works out which host buttons are down, and logs each trigger transition
static void updateButtons(XrCtx* ctx, InputFrame* f, int hit) {
    int mask = 0;
    for (int h = 0; h < HAND_COUNT; h++) {
        // Per hand rather than either hand, so a trigger spent on the grid or a
        // panel is out of the count while the other one still clicks
        if (ctx->triggerDown[h] && !ctx->triggerSwallowed[h]) {
            mask |= VR_BUTTON_LEFT;
        }
    }
    // Only a controller has these, and in gamepad mode they are the pad's
    int primary = ctx->secondaryHand < 0 ? -1 : 1 - ctx->secondaryHand;
    if (!ctx->padMode && actionBool(ctx, ctx->rightClickAction, primary)) {
        mask |= VR_BUTTON_RIGHT;
    }
    if (!ctx->padMode && actionBool(ctx, ctx->middleClickAction, primary)) {
        mask |= VR_BUTTON_MIDDLE;
    }
    // A press only counts while aimed at the screen, but a release always
    // does, so walking the pointer off the edge mid drag still lets go
    ctx->buttonsDown = (ctx->buttonsDown & mask) | (hit ? mask : 0);
    f->out[IN_BUTTONS] = (float)ctx->buttonsDown;

    // Diagnostics for the click path, one line per transition, so an ordinary
    // click costs two. A release carries the low water mark of the analog
    // value and how many frames it spent under the press threshold, which is
    // what tells a genuine pair of taps from two that merged into one press.
    int rawNow = ctx->triggerDown[HAND_LEFT] || ctx->triggerDown[HAND_RIGHT];
    int leftNow = (ctx->buttonsDown & VR_BUTTON_LEFT) ? 1 : 0;
    if (rawNow != ctx->trigLogRaw || leftNow != ctx->trigLogLeft
            || ctx->triggerDown[HAND_LEFT] != ctx->trigLogDown[HAND_LEFT]
            || ctx->triggerDown[HAND_RIGHT] != ctx->trigLogDown[HAND_RIGHT]) {
        char rel[80];
        rel[0] = '\0';
        for (int h = 0; h < HAND_COUNT; h++) {
            if (ctx->trigLogDown[h] && !ctx->triggerDown[h]) {
                snprintf(rel, sizeof(rel),
                         " up hand=%d holdMin=%.2f dipFrames=%d retaps=%d",
                         h, ctx->triggerHoldMin[h], ctx->triggerDipFrames[h],
                         ctx->triggerRetaps[h]);
            }
        }
        LOGI("trig: raw=%d%d val=%.2f,%.2f swal=%d%d edge=%d%d hit=%d awake=%d left=%d%s",
             ctx->triggerDown[HAND_LEFT], ctx->triggerDown[HAND_RIGHT],
             ctx->triggerValue[HAND_LEFT], ctx->triggerValue[HAND_RIGHT],
             ctx->triggerSwallowed[HAND_LEFT], ctx->triggerSwallowed[HAND_RIGHT],
             ctx->triggerEdge[HAND_LEFT], ctx->triggerEdge[HAND_RIGHT],
             hit ? 1 : 0, ctx->pointerAwake, leftNow, rel);

        ctx->trigLogRaw = rawNow;
        ctx->trigLogLeft = leftNow;
        ctx->trigLogDown[HAND_LEFT] = ctx->triggerDown[HAND_LEFT];
        ctx->trigLogDown[HAND_RIGHT] = ctx->triggerDown[HAND_RIGHT];
    }
}

// Winds the thumbstick into scroll clicks while the pointer is on the picture.
// With the pause off it scrolls with the ray off the picture as well, wherever
// the host's cursor was left, the way a wheel does, as long as the ray is not
// on something of ours.
static void updateScroll(XrCtx* ctx, InputFrame* f, int hit) {
    // The sticks are the pad's in gamepad mode, and pressed in for the
    // gamepad shortcut they scroll nothing
    XrVector2f stick = { 0.0f, 0.0f };
    if (!ctx->padMode && !chordHasStickClick(ctx)) {
        stick = actionVec2(ctx, ctx->scrollAction, ctx->secondaryHand < 0 ? -1 : 1 - ctx->secondaryHand);
    }
    int offPicture = !ctx->pointerSleepOn
            && (f->hover == HOVER_NONE || f->hover == HOVER_HALO);
    if ((hit || offPicture) && fabsf(stick.y) > SCROLL_DEADZONE) {
        float past = (fabsf(stick.y) - SCROLL_DEADZONE) / (1.0f - SCROLL_DEADZONE);
        ctx->scrollCarry += copysignf(past * SCROLL_CLICKS_PER_SEC * f->dt, stick.y);
    }
    else {
        ctx->scrollCarry = 0.0f;
    }
    float clicks = truncf(ctx->scrollCarry);
    ctx->scrollCarry -= clicks;
    f->out[IN_SCROLL] = clicks;
}

// Aimed at nothing at all, so the ray runs off into the room rather than
// blinking out. A laser that comes and goes is harder to aim than one that
// always shows where the hand is looking, so the only thing that retires it
// is the controller being put down.
static void beamIntoRoom(XrCtx* ctx, InputFrame* f) {
    if (!ctx->beamVisible && ctx->pointerAwake && f->headValid && !ctx->beamGaze) {
        int free = f->hand;
        if (free < 0) {
            // Never a hand that only pinches, nor a controller lying down
            // while the eyes point
            free = canPoint(ctx, f, HAND_RIGHT) ? HAND_RIGHT
                    : (canPoint(ctx, f, HAND_LEFT) ? HAND_LEFT : -1);
        }
        if (free >= 0) {
            Vec3 forward = { 0.0f, 0.0f, -1.0f };
            Vec3 d = quatRotate(f->aimPoses[free].orientation, forward);
            ctx->beamStart = f->aimPoses[free].position;
            ctx->beamEnd.x = ctx->beamStart.x + d.x * FREE_BEAM_M;
            ctx->beamEnd.y = ctx->beamStart.y + d.y * FREE_BEAM_M;
            ctx->beamEnd.z = ctx->beamStart.z + d.z * FREE_BEAM_M;
            ctx->beamVisible = 1;
            // No target, so no cursor. The dot is what says a click would
            // land somewhere.
            ctx->beamFree = 1;
        }
    }
}

// The head's yaw against the screen, which the virtual surround turns its
// speakers by so the sound stays with the picture. A screen locked to the head
// turns with it, so there the answer is always 0; a room hangs the picture on
// its wall whatever the lock says. A frame that cannot place the head keeps
// the last answer rather than snapping the sound back to the front.
static void updateAudioYaw(XrCtx* ctx, int headLocked) {
    if (headLocked && roomEffective(ctx) <= 0) {
        ctx->audioYaw = 0.0f;
        return;
    }
    if (!ctx->sessionRunning || !ctx->placementValid) {
        return;
    }
    XrSpaceLocation head = { XR_TYPE_SPACE_LOCATION };
    if (XR_SUCCEEDED(xrLocateSpace(ctx->viewSpace, ctx->localSpace,
                                   ctx->predictedDisplayTime, &head))
            && (head.locationFlags & XR_SPACE_LOCATION_ORIENTATION_VALID_BIT) != 0) {
        ctx->audioYaw = yawBetween(head.pose.orientation, ctx->screenPose.orientation);
    }
}

// What head aim is doing, as the log says it. A frame dropped for a jump or a
// recentre, or one turning slower than the dead zone, is still head aim on.
static int headAimDoing(int what) {
    return what == HEAD_AIM_OFF || what == HEAD_AIM_PAUSED || what == HEAD_AIM_LOST
            ? what : HEAD_AIM_SENT;
}

// Head aim: with the screen locked to the head, the head's turn since the last
// frame goes to the host as relative mouse motion, in IN_MOUSE_DX and DY.
// Measured off the head in the local space, since the screen turns with it.
// Ahead of the early returns in the input pass, as it needs neither the
// pointer nor the controllers, but paused while a panel is up, so the panel
// can be looked at without turning the game, and while the session is not
// focused or the splash is up.
static void updateHeadAim(XrCtx* ctx, int headLocked, float* out) {
    int locked = headLocked && roomEffective(ctx) <= 0;
    int controllerMouse = ctx->motionMode ||
            (ctx->padMode && (ctx->padProfile.gyro || ctx->padProfile.mouse));
    int active = !controllerMouse && headControlOn(ctx) && locked;
    int desktop = !controllerMouse && headControlOn(ctx) && !locked;
    int paused = !ctx->sessionRunning || ctx->sessionState != XR_SESSION_STATE_FOCUSED
            || ctx->splash.phase != SPLASH_GONE || !ctx->placementValid || panelUp(ctx);
    int tracked = 0;
    float yaw = 0.0f;
    float pitch = 0.0f;
    if ((active || desktop) && !paused) {
        // A held orientation is not a tracked one, and turning from it to the
        // real one when tracking comes back would read as a turn
        const XrSpaceLocationFlags needed = XR_SPACE_LOCATION_ORIENTATION_VALID_BIT
                | XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT;
        XrSpaceLocation head = { XR_TYPE_SPACE_LOCATION };
        tracked = XR_SUCCEEDED(xrLocateSpace(ctx->viewSpace, ctx->localSpace,
                                             ctx->predictedDisplayTime, &head))
                && (head.locationFlags & needed) == needed;
        if (tracked && desktop && !ctx->headAimRecentring && ctx->grabMode == GRAB_NONE
                && (head.locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT)) {
            int curved = roomEffective(ctx) <= 0 && effectiveCurvature(ctx) > 0.01f
                    && ctx->cylinderSupported;
            if (ctx->desktop.slot) {
                DesktopRegion r;
                float u, v;
                if (desktopHit(&ctx->desktop, ctx->videoWidth, streamAspect(ctx), ctx->cylinderSupported,
                               head.pose, &r, &u, &v)) {
                    out[IN_HIT] = 1;
                    out[IN_U] = desktopU(r, ctx->videoWidth, u);
                    out[IN_V] = v;
                }
            }
            else if (headPointerHit(head.pose, ctx->screenPose, ctx->screenWidth,
                               ctx->screenWidth * videoAspect(ctx), ctx->screenRadius, curved,
                               &out[IN_U], &out[IN_V])) {
                out[IN_HIT] = 1.0f;
            }
        }
        else if (tracked && active) {
            headAimAngles(head.pose.orientation, &yaw, &pitch);
        }
    }
    // Every frame up to the one shown once the recentre has landed is
    // dropped, whether or not head aim is on to see it
    int recentred = ctx->headAimRecentring;
    if (recentred && ctx->predictedDisplayTime >= ctx->headAimRecentreAt) {
        ctx->headAimRecentring = 0;
    }

    int dx = 0;
    int dy = 0;
    int what = headAimStep(&ctx->headAim, headAimBlocked(active, paused, tracked, recentred),
                           yaw, pitch, ctx->predictedDisplayTime,
                           (float)ctx->headAimSensitivity, (float)ctx->headAimDeadZone,
                           &dx, &dy);
    ctx->headAimActive = active;
    out[IN_HEAD_AIM] = active ? 1.0f : 0.0f;
    out[IN_MOUSE_DX] = (float)dx;
    out[IN_MOUSE_DY] = (float)dy;

    // On and off go in the file, the comings and goings in between only to
    // logcat, since a panel opening pauses it every time
    int doing = headAimDoing(what);
    if (doing != ctx->headAimSaid) {
        int wasOn = ctx->headAimSaid >= 0 && ctx->headAimSaid != HEAD_AIM_OFF;
        if (doing == HEAD_AIM_OFF) {
            if (wasOn) {
                LOGEV("head aim off");
            }
        }
        else {
            if (!wasOn) {
                LOGEV("head aim on: %d px a degree, dead zone %d deg/s",
                      ctx->headAimSensitivity, ctx->headAimDeadZone);
            }
            LOGI("head aim %s", doing == HEAD_AIM_SENT ? "measuring the head"
                                : doing == HEAD_AIM_PAUSED
                                ? "paused while a panel is up or the session is not focused"
                                : "waiting for the head to be tracked");
        }
        ctx->headAimSaid = doing;
        ctx->headAimSentX = 0;
        ctx->headAimSentY = 0;
        ctx->headAimCountNs = ctx->predictedDisplayTime;
    }
    if (what == HEAD_AIM_JUMPED) {
        LOGI("head aim dropped a frame turning faster than a head can");
    }
    if (doing == HEAD_AIM_SENT) {
        ctx->headAimSentX += dx;
        ctx->headAimSentY += dy;
        if (ctx->predictedDisplayTime - ctx->headAimCountNs >= HEAD_AIM_COUNT_NS) {
            if (ctx->headAimSentX != 0 || ctx->headAimSentY != 0) {
                LOGI("head aim moved the mouse %ld, %ld px in %.0f s", ctx->headAimSentX,
                     ctx->headAimSentY,
                     (ctx->predictedDisplayTime - ctx->headAimCountNs) / 1e9);
            }
            ctx->headAimSentX = 0;
            ctx->headAimSentY = 0;
            ctx->headAimCountNs = ctx->predictedDisplayTime;
        }
    }
}

// One controller as the pad reads it, all zero for a hand without one. Read
// whole in pointer mode too, since the shortcuts are made of its controls.
static int readPadHand(XrCtx* ctx, int h, PadHand* p) {
    memset(p, 0, sizeof(*p));
    if (ctx->profileKind[h] != PROFILE_CONTROLLER) return 0;
    // Reduced profiles may never supply some actions. A change in the set
    // invalidates the whole sample, particularly Menu going inactive mid-hold.
    int grip, menu = 0, trigger, stickActive, click, lower, upper;
    p->grip = readFloat(ctx, ctx->grabAction, h, &grip);
    p->menu = h == HAND_LEFT && readBool(ctx, ctx->menuAction, h, &menu);
    p->trigger = readFloat(ctx, ctx->triggerAction, h, &trigger);
    XrVector2f stick = readVec2(ctx, ctx->scrollAction, h, &stickActive);
    p->stickX = stick.x;
    p->stickY = stick.y;
    p->stickClick = readBool(ctx, ctx->toggleAction, h, &click);
    p->lower = readBool(ctx, ctx->rightClickAction, h, &lower);
    p->upper = readBool(ctx, ctx->middleClickAction, h, &upper);
    return trigger | (grip << 1) | (menu << 2) | (stickActive << 3) |
            (click << 4) | (lower << 5) | (upper << 6);
}

// The pad is plugged in on the host in gamepad mode while a controller is in
// either hand. Put both down and the hands take over, and it comes out until
// one is picked up again.
static int padPlugged(XrCtx* ctx) {
    return ctx->padMode && (ctx->profileKind[HAND_LEFT] == PROFILE_CONTROLLER
                            || ctx->profileKind[HAND_RIGHT] == PROFILE_CONTROLLER);
}

// The pad as it goes to Java: at rest unless live, with anything still held
// from before it was live kept off until let go, and the comings and goings
// logged
static void settlePad(XrCtx* ctx, int plugged, int live, PadState* s, const char* why) {
    if (!plugged || !live) {
        padRest(s);
        if (plugged && !ctx->padResting) {
            LOGI("gamepad resting: %s", why);
        }
        ctx->padResting = 1;
    }
    else if (ctx->padResting) {
        // A press that was for a panel or for the switch, or for the pointer
        // before it, is not the game's
        ctx->padHeld = padHeldIn(s);
        ctx->padResting = 0;
        LOGI("gamepad live%s", ctx->padHeld != 0 ? ", holding back what is still down" : "");
    }
    padHoldBack(&ctx->padHeld, s);

    if (plugged != ctx->padAttached) {
        if (plugged) {
            LOGEV("gamepad plugged in: the controllers are one Xbox pad on the host");
        }
        else {
            LOGEV("gamepad unplugged: %s", ctx->padMode ? "no controller in either hand"
                                                        : "pointer mode");
        }
        ctx->padAttached = plugged;
    }
    // Only the buttons, since the sticks and triggers move every frame
    if (s->buttons != ctx->padButtonsSaid) {
        LOGI("gamepad buttons 0x%04x, triggers %d %d", s->buttons, s->leftTrigger,
             s->rightTrigger);
        ctx->padButtonsSaid = s->buttons;
    }
    ctx->pad = *s;
}

// Nothing is read this frame, so the pad lets go of everything and the switch
// starts again, but stays plugged in: a moment without focus is no reason for
// a game to lose its pad
static void restPad(XrCtx* ctx, const char* why) {
    PadState s;
    padRest(&s);
    motionReset(&ctx->motion);
    headAimReset(&ctx->headAim);
    ctx->pointerBlocked = 1;
    padToggleReset(&ctx->padToggle);
    ctx->play = (PadPlay){0};
    ctx->padGrip[0] = ctx->padGrip[1] = 0;
    padChordReset(&ctx->padChord, ctx->padChord.parts);
    settlePad(ctx, padPlugged(ctx), 0, &s, why);
}

// One controller's vibration as the frame asks: a pulse at the host's level,
// or stopped. The first pulse on each controller after the host starts a
// rumble says how the runtime took it, and so does any failure.
static void hapticOut(XrCtx* ctx, int h, int action, float amp) {
    XrHapticActionInfo info = { XR_TYPE_HAPTIC_ACTION_INFO };
    info.action = ctx->hapticAction;
    info.subactionPath = ctx->handPaths[h];
    const char* side = h == HAND_LEFT ? "left" : "right";
    if (action == PAD_RUMBLE_APPLY) {
        XrHapticVibration vibration = { XR_TYPE_HAPTIC_VIBRATION };
        vibration.duration = PAD_RUMBLE_PULSE_NS;
        vibration.frequency = XR_FREQUENCY_UNSPECIFIED;
        vibration.amplitude = amp;
        XrResult res = xrApplyHapticFeedback(ctx->session, &info,
                                             (const XrHapticBaseHeader*)&vibration);
        ctx->rumblePulses++;
        if (!ctx->rumbleResultSaid[h]) {
            ctx->rumbleResultSaid[h] = 1;
            LOGI("rumble on the %s controller at %.2f for %ld ms: runtime said %s", side, amp,
                 (long)(PAD_RUMBLE_PULSE_NS / 1000000LL), xrResultName(res));
        }
        else if (XR_FAILED(res)) {
            LOGW("rumble pulse on the %s controller refused: %s", side, xrResultName(res));
        }
        return;
    }
    XrResult res = xrStopHapticFeedback(ctx->session, &info);
    LOGI("rumble stopped on the %s controller: runtime said %s", side, xrResultName(res));
}

// The host's rumble onto whichever controllers are the pad's this frame, live
// being 0 where nothing is read this frame, which stops them. What the host
// asked for is discarded on suspension. Resuming requires a fresh request.
static void updateRumble(XrCtx* ctx, int live) {
    if (ctx->hapticAction == XR_NULL_HANDLE || !ctx->hapticBound) {
        return;
    }
    int on[HAND_COUNT];
    int action[HAND_COUNT];
    float amp[HAND_COUNT];
    for (int h = 0; h < HAND_COUNT; h++) {
        on[h] = live && ctx->padAttached && ctx->profileKind[h] == PROFILE_CONTROLLER;
    }
    padRumbleStep(&ctx->rumble, on, nowNs(), action, amp);
    for (int h = 0; h < HAND_COUNT; h++) {
        if (action[h] != PAD_RUMBLE_KEEP) {
            hapticOut(ctx, h, action[h], amp[h]);
        }
    }
    if ((!live || !ctx->padAttached) && ctx->rumbleOn) {
        LOGI("rumble from the host dropped after %ld pulses: the pad is inactive", ctx->rumblePulses);
        ctx->rumbleOn = 0;
        padRumbleReset(&ctx->rumble);
    }
}

// The parts of a chord as the log names them
static const char* chordPartNames(int parts, char* buf, size_t size) {
    static const char* names[PAD_PART_COUNT] = { "L3", "R3", "LT", "RT", "left grip",
                                                 "right grip" };
    size_t used = 0;
    buf[0] = '\0';
    for (int i = 0; i < PAD_PART_COUNT && used < size; i++) {
        if (parts & (1 << i)) {
            used += snprintf(buf + used, size - used, "%s%s", used > 0 ? ", " : "", names[i]);
        }
    }
    return parts != 0 ? buf : "nothing";
}

// The chord shortcuts in the log, so a held back press can be told from one
// that never came
static void logChord(XrCtx* ctx, int event, const PadState* rawPad) {
    char held[64], tapped[64];
    const PadChord* c = &ctx->padChord;
    if (event == PAD_CHORD_FORMING) {
        LOGI("gamepad shortcut: holding back %s while it may be %s (%s mode)",
             chordPartNames(c->held, held, sizeof(held)), padShortcutName(ctx->padShortcut),
             ctx->padMode ? "gamepad" : "pointer");
    }
    else if (event == PAD_CHORD_ABANDONED) {
        LOGI("gamepad shortcut given up after %ld ms: %s goes through now, %s as a tap; "
             "the pad as read 0x%04x, triggers %d %d",
             (long)((nowNs() - c->startNs) / 1000000L),
             chordPartNames(c->stirred, held, sizeof(held)),
             chordPartNames(c->replay, tapped, sizeof(tapped)), rawPad->buttons,
             rawPad->leftTrigger, rawPad->rightTrigger);
    }
    else if (event == PAD_CHORD_FIRED) {
        LOGI("gamepad shortcut held %ld ms, %s kept back until let go",
             (long)(PAD_CHORD_HOLD_NS / 1000000L), chordPartNames(c->taken, held, sizeof(held)));
    }
}

// A valid but inferred pose cannot drive controller input.
static int trackedController(XrCtx* ctx, int h, XrQuaternionf* rotation) {
    if (ctx->profileKind[h] != PROFILE_CONTROLLER || !ctx->aimSpaces[h] ||
            !actionPoseActive(ctx, ctx->aimAction, h)) return 0;
    XrSpaceLocation loc = { XR_TYPE_SPACE_LOCATION };
    const XrSpaceLocationFlags valid = XR_SPACE_LOCATION_ORIENTATION_VALID_BIT |
            XR_SPACE_LOCATION_POSITION_VALID_BIT;
    if (xrLocateSpace(ctx->aimSpaces[h], ctx->localSpace, ctx->predictedDisplayTime, &loc)
            != XR_SUCCESS || (loc.locationFlags & valid) != valid ||
            !aimFullyTracked((unsigned)loc.locationFlags)) return 0;
    *rotation = loc.pose.orientation;
    return 1;
}

// Gamepad mode's pass, after the actions are synced and before anything
// points. The shortcut chosen switches modes in either one, and only that one:
// the left menu button held with the left grip, or a chord, whose parts are
// held back from the pad and the pointer while it forms. In gamepad mode both
// controllers become the pad, which rests while a panel is up: the
// controllers cannot reach one, and whatever reaches it must not land in the
// game.
static void updatePad(XrCtx* ctx, int recentering) {
    PadHand* raw = ctx->padRead;
    PadProfile* config = &ctx->padProfile;
    XrQuaternionf rotation = {0};
    int sources = 0, valid = 1;
    for (int h = 0; h < HAND_COUNT; h++) {
        int actions = readPadHand(ctx, h, &raw[h]);
        if (!ctx->padMode || ctx->profileKind[h] != PROFILE_CONTROLLER) continue;
        XrQuaternionf q;
        if (!(actions & 1) || !trackedController(ctx, h, &q)) {
            valid = 0;
            continue;
        }
        sources |= (1 << h) | (actions << (2 + h * 7));
        if (h == ctx->motionConfig.hand) rotation = q;
    }
    int64_t time = ctx->predictedDisplayTime;
    if (ctx->padMode) {
        if (!valid || recentering || !ctx->shouldRender || panelUp(ctx) ||
                !padReady(&ctx->play, config, raw, sources, time)) {
            restPad(ctx, "waiting for tracking and neutral controls");
            return;
        }
        // Start the shortcut recognisers from the same neutral sample.
        if (ctx->play.time == time) {
            padToggleReset(&ctx->padToggle);
            padChordReset(&ctx->padChord, ctx->padChord.parts);
            ctx->padGrip[0] = ctx->padGrip[1] = 0;
        }
    }
    // A chord needs a controller in each hand, and holds nothing back without
    int parts = ctx->profileKind[HAND_LEFT] == PROFILE_CONTROLLER
            && ctx->profileKind[HAND_RIGHT] == PROFILE_CONTROLLER
            ? padChordParts(ctx->padShortcut) : 0;
    if (parts != ctx->padChord.parts) {
        padChordReset(&ctx->padChord, parts);
    }
    int64_t now = nowNs();
    int chord = ctx->padMode ? padChordThresholds(&ctx->padChord, raw, raw + 1, now,
            fminf(config->threshold[0], PAD_TRIGGER_DEADZONE),
            fminf(config->threshold[1], PAD_TRIGGER_DEADZONE))
            : padChordStep(&ctx->padChord, raw, raw + 1, now);
    PadHand* seen = ctx->padSeen;
    padChordApply(&ctx->padChord, &raw[HAND_LEFT], &raw[HAND_RIGHT], &seen[HAND_LEFT],
                  &seen[HAND_RIGHT]);
    for (int h = 0; h < HAND_COUNT; h++) {
        ctx->padGrip[h] = padGripDown(seen[h].grip, ctx->padGrip[h]);
    }
    if (chord != PAD_CHORD_NOTHING) {
        PadState rawPad;
        int rawGrips[HAND_COUNT] = { raw[HAND_LEFT].grip >= PAD_GRIP_ON,
                                     raw[HAND_RIGHT].grip >= PAD_GRIP_ON };
        padMap(&raw[HAND_LEFT], &raw[HAND_RIGHT], rawGrips, 1, ctx->padDeadzone, &rawPad);
        logChord(ctx, chord, &rawPad);
    }

    // The menu button is Start unless its own shortcut is the one chosen and
    // has it
    int startOk = 1;
    int menuGrip = (ctx->padMode || !ctx->pointerBlocked) && (!ctx->motionMode || ctx->motion.armed)
            && ctx->padShortcut == PAD_SHORTCUT_MENU_GRIP
            && padToggleStep(&ctx->padToggle, raw[HAND_LEFT].menu, ctx->padGrip[HAND_LEFT], now,
                             &startOk);
    if (menuGrip || chord == PAD_CHORD_FIRED) {
        setPadMode(ctx, !ctx->padMode, padShortcutName(ctx->padShortcut));
    }

    if (ctx->secondaryHand >= 0) {
        ctx->secondaryHeld = secondaryButtons(&seen[ctx->secondaryHand], ctx->secondaryHeld);
    }

    PadState s = {0};
    if (ctx->padMode && ctx->play.armed) {
        padPlayStep(&ctx->play, config, &ctx->motionConfig, rotation, seen,
                    ctx->padGrip, startOk, time, &s);
        if (!ctx->play.armed) {
            restPad(ctx, "controller rotation discontinuity");
            return;
        }
    }
    settlePad(ctx, padPlugged(ctx), ctx->play.armed, &s, "waiting for neutral controls");
}

// The panels go when the controllers go to the pad, since nothing on them can
// reach a panel any more, and whatever the pointer was holding is let go
static void padPutPanelsAway(XrCtx* ctx, float* out) {
    if (!ctx->padPutAway) {
        return;
    }
    ctx->padPutAway = 0;
    if (ctx->cogDragSlider >= 0) {
        cogDragEnded(ctx, out);
    }
    if (ctx->grabMode != GRAB_NONE) {
        ctx->grabMode = GRAB_NONE;
        ctx->grabByGaze = 0;
        ctx->poseDirty = 1;
    }
    if (panelUp(ctx)) {
        LOGI("controller mode put the panels away");
    }
    ctx->cogOpen = 0;
    ctx->pickerOpen = 0;
    ctx->kbOpen = 0;
    ctx->exitConfirmOpen = 0;
    ctx->reportOpen = 0;
    ctx->hintOpen = 0;
    ctx->kofiOpen = 0;
    ctx->buttonsDown = 0;
}

// The aim space in LOCAL is independent of screen geometry, head lock and
// pointer smoothing. A valid but inferred controller is not a tracked one.
static void updateMotion(XrCtx* ctx, float* out) {
    int tracked = 0;
    XrQuaternionf rotation = {0};
    for (int h = 0; h < HAND_COUNT; h++) {
        padHandAway(ctx, h);
        XrQuaternionf q;
        if (!trackedController(ctx, h, &q)) continue;
        tracked |= 1 << h;
        if (ctx->motionConfig.hand == h) rotation = q;
    }
    MotionConfig* config = &ctx->motionConfig;
    MotionOutput move = motionStep(&ctx->motion, config, tracked, rotation,
            ctx->predictedDisplayTime, ctx->padRead, ctx->padSeen);
    if (!ctx->motion.armed) {
        padToggleReset(&ctx->padToggle);
        padChordReset(&ctx->padChord, ctx->padChord.parts);
    }
    out[IN_MOTION] = move.buttons;
    out[IN_MOUSE_DX] = move.dx;
    out[IN_MOUSE_DY] = move.dy;
    if (move.tuned) {
        out[IN_MOTION_X] = config->x;
        out[IN_MOTION_Y] = config->y;
        out[IN_MOTION_ACCEL] = config->acceleration;
        noticePush(&ctx->notices, TOAST_MOTION_TUNE, 0);
    }
}

// A room's size left by a corner goes to the preference once the grab is over,
// however it ended, on the first frame with the setting slot free. A room gone
// from under it in the meantime leaves nothing to write it to.
static void emitRoomScreen(XrCtx* ctx, float* out) {
    int style = ctx->roomScreenUnsaved;
    if (style == 0 || ctx->grabMode == GRAB_RESIZE || out[IN_SETTING] >= 0.0f) {
        return;
    }
    ctx->roomScreenUnsaved = 0;
    if (style != roomEffective(ctx)) {
        return;
    }
    out[IN_SETTING] = (float)SETTING_ROOM_SCREEN;
    out[IN_SETTING_VALUE] = (float)roomScreenPercent(ctx, style);
    LOGEV("room %d screen percent %d from a corner", style, roomScreenPercent(ctx, style));
}

// Keep the live input mode, but give the whole frame to the panel, including
// entry and dismissal. In particular no controller shortcut is queued for later.
static void diagnosticsOwnInput(XrCtx* ctx, float* out) {
    ctx->buttonsDown = ctx->kbOpen = ctx->kbMods = ctx->wristVisible = 0;
    ctx->scrollCarry = 0;
    ctx->filterU.valid = ctx->filterV.valid = 0;
    pointerNudgeReset(&ctx->headAimNudge);
    restPad(ctx, "diagnostics");
    out[IN_HIT] = out[IN_MOUSE_DX] = out[IN_MOUSE_DY] = 0;
    out[ctx->deck.open ? IN_DECK : IN_DIAGNOSTIC] = 1;
}

static void closeDiagnostics(XrCtx* ctx, float* out) {
    // After an interruption, an absent hand can come back still pinching.
    ctx->deck = (Deck){.blocked = ctx->deck.open ? 3 : ctx->deck.blocked};
    out[IN_DECK] = out[IN_DECK_HELD] = 0;
    ctx->diagnostics = (Diagnostics){.available = 1, .returning = 1};
    ctx->cogOpen = ctx->panelDrag = ctx->beamVisible = 0;
    ctx->panelFades[FADE_COG].level = 0;
    out[IN_DIAGNOSTIC] = -1;
}

// Only a real, tracked release may complete a shortcut. Inactive actions,
// inferred poses and missing pinch data must never look like a trigger up.
static void pointDeck(XrCtx* ctx, InputFrame* f) {
    Deck* deck = &ctx->deck;
    Diagnostics* panel = &ctx->diagnostics;
    ctx->beamVisible = ctx->beamFree = 0;
    panel->hover = 0;
    for (int h = 0; h < HAND_COUNT; h++) {
        if (ctx->triggerDown[h]) swallowTrigger(ctx, h);
    }
    if (!deck->count || !f->headValid || !f->xform.ok) {
        deck->press = (DeckPress){0};
        return;
    }

    if (deck->attached && deck->attached != deck->mount) {
        ctx->cogPose = deck->floating;
        ctx->cogW = deck->width;
        ctx->cogH = ctx->cogW * COG_TEX_H / COG_TEX_W;
        deck->attached = 0;
    }
    if (deck->mount) {
        int h = deck->mount - 1;
        if (!deck->attached) {
            deck->floating = ctx->cogPose;
            deck->width = ctx->cogW;
        }
        ctx->panelDrag = 0;
        int controller = ctx->profileKind[h] == PROFILE_CONTROLLER;
        XrVector3f wrist = controller ? f->aimPoses[h].position : deck->wrist[h];
        if (!(controller ? ctx->aimTracked[h] : deck->wristValid[h] && !ctx->handsLocked)
                || !f->aimValid[1 - h] || !deckPose(f->headPose, wrist, &ctx->cogPose, &ctx->cogW)) {
            // Fall back without rewriting the user's preferred hand.
            ctx->cogPose = deck->floating;
            ctx->cogW = deck->width;
            deck->attached = deck->mount = deck->count = 0;
            deck->press = (DeckPress){0};
            f->out[IN_DECK] = 1 + DECK_FALLBACK;
        } else deck->attached = deck->mount;
        ctx->cogH = ctx->cogW * COG_TEX_H / COG_TEX_W;
        if (!deck->count) return;
    } else if (movePanel(ctx, f)) {
        deck->press = (DeckPress){0};
        return;
    }

    int down = ctx->triggerDown[0] || ctx->triggerDown[1];
    int source = 0, target = 0, neutral = 0, best = 0;
    if (!(ctx->triggerDown[0] && ctx->triggerDown[1])) {
        for (int h = 0; h < HAND_COUNT; h++) {
            if (deck->mount == h + 1 || !f->deckValid[h] || (down && !ctx->triggerDown[h])) continue;
            // Remember which pinch owned a gaze press, even if both hands
            // stay in view. Switching between gaze and a hand cancels too.
            int ray = f->pinchOnly[h] ? SRC_GAZE : h;
            if (!f->aimValid[ray]) continue;
            float u, v;
            if (!screenProject(f->aimPoses[ray], ctx->cogPose, ctx->cogW, ctx->cogH,
                    0, 0, &u, &v) || u < 0 || u > 1 || v < 0 || v > 1) continue;
            int id = h + 1 + (ray == SRC_GAZE ? 2 : 0);
            if (!down) neutral |= 1 << id;
            int score = deck->press.target && deck->press.source == id ? 4 :
                    f->handMoved[h] ? 3 : deck->press.source == id ? 2 : 1;
            if (score <= best) continue;
            best = score;
            source = id;
            target = deckHit(deck, u, v);
            f->hand = ray;
            f->hover = HOVER_COGPANEL;
            f->hitU[ray] = u;
            f->hitV[ray] = v;
        }
    }
    if (source) {
        ctx->beamGaze = f->hand == SRC_GAZE;
        beamToFurniture(ctx, f);
    }
    panel->hover = target;
    int before = deckHeld(deck);
    int released = deckStep(&deck->press, source, target, down, neutral);
    int held = deckHeld(deck);
    f->out[IN_DECK_HELD] = held;
    if (held && !before) ctx->clickPending = 1;
    if (released && !before) {
        int action = deck->rects[(released - 1) * DECK_STRIDE + 4];
        ctx->clickPending = 1;
        if (action == DECK_CLOSE) closeDiagnostics(ctx, f->out);
        else {
            f->out[IN_DECK] = 1 + action;
            // A navigation action retires the old hit map immediately.
            if (action > DECK_SLOTS) {
                deck->count = panel->hover = 0;
                deck->press = (DeckPress){0};
            }
        }
    }
}

static void pointDiagnostics(XrCtx* ctx, InputFrame* f) {
    Diagnostics* d = &ctx->diagnostics;
    ctx->beamVisible = ctx->beamFree = 0;
    for (int h = 0; h < HAND_COUNT; h++) {
        if (ctx->triggerDown[h]) swallowTrigger(ctx, h);
    }
    int both = ctx->triggerDown[0] && ctx->triggerDown[1];
    int source = 0, target = 0, down = 0, neutral = 0, priority = 0;
    if (!both && f->headValid && !movePanel(ctx, f)) {
        for (int h = 0; h < SRC_COUNT; h++) {
            float u, v;
            if (!canPoint(ctx, f, h) || (h < HAND_COUNT &&
                    ctx->profileKind[h] == PROFILE_CONTROLLER && !ctx->aimTracked[h])) continue;
            if (!screenProject(f->aimPoses[h], ctx->cogPose, ctx->cogW, ctx->cogH,
                    0, 0, &u, &v) || u < 0 || u > 1 || v < 0 || v > 1) continue;
            // Both rays may rest on the sheet. A neutral hand can take
            // over immediately, but never complete the other hand's press.
            if (!ctx->triggerDown[h]) neutral |= 1 << (h + 1);
            int score = ctx->triggerDown[h] ? 5 : d->pressed && d->source == h + 1 ? 4 :
                    h < HAND_COUNT && f->handMoved[h] ? 3 : d->source == h + 1 ? 2 : 1;
            if (score <= priority) continue;
            priority = score;
            source = h + 1;
            target = diagnosticTarget(u, v);
            down = ctx->triggerDown[h];
            f->hand = h;
            f->hover = HOVER_COGPANEL;
            f->hitU[h] = u;
            f->hitV[h] = v;
            if (down) break;
        }
        if (source) {
            ctx->beamGaze = f->hand == SRC_GAZE;
            beamToFurniture(ctx, f);
        }
    }
    int action = diagnosticPress(d, source, target, down);
    d->neutral = neutral;
    if (action) {
        ctx->clickPending = 1;
        if (action == DIAG_CLOSE) closeDiagnostics(ctx, f->out);
        else if (action == DIAG_DECK) {
            *d = (Diagnostics){.available = 1, .open = 1};
            ctx->deck.open = 1;
            ctx->beamVisible = 0;
            f->out[IN_DIAGNOSTIC] = -1;
            f->out[IN_DECK] = 1;
        }
        else {
            f->out[IN_DIAGNOSTIC] = 1 + action;
            d->mask = 0; // Wait for the sheet matching this action.
        }
    }
}

// The slots read off state rather than written as things happen, filled last
// so they say what this frame left, then the lot to Java
static void handBack(JNIEnv* env, XrCtx* ctx, float* out, jfloatArray outArr) {
    // Only the normal pointer path writes a mask. Early exits release the
    // held keys and require the controller to return to neutral.
    if (out[IN_SECONDARY] < 0.0f) {
        out[IN_SECONDARY] = 0;
        if (ctx) ctx->secondaryBlocked = 1;
    }
    int readouts[READOUT_VALUES];
    for (int i = 0; i < READOUT_VALUES; i++) {
        readouts[i] = -1;
    }
    out[IN_SETTING_ROOM] = -1.0f;
    out[IN_STEREO] = 0.0f;
    out[IN_TOAST] = -1.0f;
    out[IN_TOAST_ARG] = 0.0f;
    out[IN_CLICK] = 0.0f;
    out[IN_MARKS] = -1.0f;
    out[IN_COG_OPEN] = 0.0f;
    out[IN_KB_MODS] = 0.0f;
    out[IN_KB_SHEET] = -1.0f;
    out[IN_REPORT_ZONE] = -1.0f;
    if (ctx != NULL) {
        // Also runs on focus loss and recovery, when releaseInput may
        // have just ended a drag. Never write a region to the single pose.
        desktopSync(ctx);
        if (ctx->desktop.slot) writeInputPose(ctx, out);
        if (ctx->desktop.dirty) {
            ctx->desktop.dirty = 0;
            out[IN_DESKTOP_DIRTY] = 1;
            out[IN_DESKTOP_SLOT] = ctx->desktop.slot;
            if (ctx->desktop.slot) desktopSave(activeLayout(ctx), ctx->desktop.slot, out + IN_DESKTOP_POSES);
        }
        // A hand or gaze can bring up a panel after the controllers were
        // read. Settle the report and mouse together, including that frame.
        if (!ctx->padMode && ctx->padAttached) restPad(ctx, "left gamepad mode");
        if (ctx->padMode && ctx->play.armed && panelUp(ctx)) restPad(ctx, "panel opened");
        if (ctx->padMode && (ctx->padAttached || padPlugged(ctx))) {
            if (!ctx->play.armed || ctx->padProfile.mouse || ctx->padProfile.gyro) {
                out[IN_HIT] = out[IN_SCROLL] = 0;
                out[IN_MOUSE_DX] = ctx->play.dx;
                out[IN_MOUSE_DY] = ctx->play.dy;
                out[IN_BUTTONS] = ctx->play.mouseButtons;
            } else out[IN_BUTTONS] = (int)out[IN_BUTTONS] | ctx->play.mouseButtons;
        }
        updateRumble(ctx, ctx->play.armed);
        out[IN_PAD] = !ctx->padAttached ? 0 : ctx->play.armed ? 1 : -1;
        out[IN_PAD_BUTTONS] = (float)ctx->pad.buttons;
        out[IN_PAD_LT] = (float)ctx->pad.leftTrigger;
        out[IN_PAD_RT] = (float)ctx->pad.rightTrigger;
        out[IN_PAD_LX] = (float)ctx->pad.leftX;
        out[IN_PAD_LY] = (float)ctx->pad.leftY;
        out[IN_PAD_RX] = (float)ctx->pad.rightX;
        out[IN_PAD_RY] = (float)ctx->pad.rightY;
        out[IN_REPORT_ZONE] = ctx->reportOpen ? (float)ctx->reportHoverZone : -1.0f;
        // However the keyboard went away, it lets go of what it held
        if (!ctx->kbOpen && ctx->kbMods != 0) {
            LOGI("keyboard modifiers %d -> 0, keyboard closed", ctx->kbMods);
            ctx->kbMods = 0;
        }
        out[IN_KB_MODS] = (float)ctx->kbMods;
        out[IN_KB_SHEET] = ctx->kbOpen ? (float)ctx->kbState : -1.0f;
        out[IN_CLICK] = ctx->clickPending ? 1.0f : 0.0f;
        ctx->clickPending = 0;
        // The display tab's choices while it is up, fading out included
        int showing = ctx->cogOpen || ctx->panelFades[FADE_COG].level > 0.0f;
        out[IN_COG_OPEN] = showing ? 1.0f : 0.0f;
        if (showing && !ctx->diagnostics.open && cogFace(ctx) == COG_TAB_DISPLAY) {
            for (int m = 0; m < COG_OPTION_COUNT; m++) {
                // A greyed row has nothing in force to ring
                out[IN_MARKS + m] = cogRowLive(ctx, COG_TAB_DISPLAY, m)
                        ? (float)cogOptionValue(ctx, m, ctx->headLockedPref) : -1.0f;
            }
        }
        // The next notice goes up once its turn comes and the splash has
        // gone, and Java draws it the same frame
        Notice up;
        if (noticeAdvance(&ctx->notices, nowNs(), ctx->splash.phase != SPLASH_GONE, &up)) {
            out[IN_TOAST] = (float)up.kind;
            out[IN_TOAST_ARG] = (float)up.arg;
        }
        emitRoomScreen(ctx, out);
        // Every room keeps its own values, so a room setting says whose it is
        out[IN_SETTING_ROOM] = (float)roomCellForStyle(roomEffective(ctx));
        cogReadouts(ctx, readouts);
        out[IN_STEREO] = ctx->stereoMode != DEPTH_MODE_OFF && ctx->stereoLive ? 1.0f : 0.0f;
    }
    for (int i = 0; i < READOUT_VALUES; i++) {
        out[IN_READOUT + i] = (float)readouts[i];
    }
    (*env)->SetFloatArrayRegion(env, outArr, 0, IN_SLOTS, out);
}

// Reads the controllers and works out where they are pointing on the screen.
// Java turns the result into host mouse events, so nothing here knows about
// the connection.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeUpdateInput(JNIEnv* env, jobject thiz,
                                                              jlong handle, jfloat distance,
                                                              jfloat quadWidth, jfloat curvature,
                                                              jboolean headLocked,
                                                              jboolean pointerEnabled,
                                                              jboolean gazeEnabled,
                                                              jboolean pointerSleep,
                                                              jboolean recovering, jboolean suspended,
                                                              jfloatArray outArr) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    int recentering = ctx && ctx->headAimRecentring;
    float out[IN_SLOTS];
    memset(out, 0, sizeof(out));
    if (ctx != NULL) {
        if (!recovering && ctx->toastDrawnKind == TOAST_RECOVERY) ctx->toastDrawnKind = -1;
        ctx->gazeEnabled = gazeEnabled;
        ctx->pointerSleepOn = pointerSleep;
        ctx->headLockedPref = headLocked;
        // Before anything asks who is pointing, off the last frame's clocks and
        // gaze, which are the only ones there are until the sources are read
        updateControllerAwake(ctx);
        updateGazeBridge(ctx);
        ctx->prefCurvature = curvature;
        // Ahead of every early return below, none of which clear it, so the
        // sound follows the head with the pointer off or focus lost too
        updateAudioYaw(ctx, headLocked);
        out[IN_HEAD_YAW] = ctx->audioYaw;
        // The same for head aim, which turns the game with the pointer off
        ctx->inputFrames++;
        updateHeadAim(ctx, headLocked, out);
        if (recovering || ctx->recoveryHeld || suspended || ctx->inputInterrupted) {
            out[IN_HIT] = out[IN_MOUSE_DX] = out[IN_MOUSE_DY] = 0;
        }
    }
    // Zero is a real cell, so "nothing picked" has to be said explicitly. Every
    // early return below would otherwise read as a press on the first one. Same
    // for the setting id, and nothing clears it again once a row has written
    // one, so the early returns carry it out too.
    out[IN_SECONDARY] = -1.0f;
    out[IN_PICKER_PICK] = -1.0f;
    out[IN_SETTING] = -1.0f;
    // Backspace is 8, so a zeroed slot would type one every frame
    out[IN_KEY] = -1.0f;
    out[IN_KEY_TWO] = -1.0f;
    out[IN_REPORT] = -1.0f;

    if (ctx && (recovering || suspended || ctx->inputInterrupted ||
            ctx->sessionState != XR_SESSION_STATE_FOCUSED || ctx->diagnostics.available < 0 ||
            (ctx->deck.open && (recentering || !ctx->inputReady || !ctx->placementValid ||
                    ctx->splash.phase != SPLASH_GONE || !ctx->shouldRender)))) {
        ctx->diagnostics.menuSince = 0;
        if (ctx->diagnostics.open) closeDiagnostics(ctx, out);
    }

    // Anything held has to come back up when pointing stops, or the host is
    // left with a stuck button. Nothing is pointed at under the splash either:
    // it hides everything a press could land on. The pad lets go the same way.
    if (ctx == NULL || !ctx->inputReady || ctx->sessionState != XR_SESSION_STATE_FOCUSED
            || suspended || ctx->inputInterrupted
            || (!recovering && (!ctx->placementValid || ctx->splash.phase != SPLASH_GONE))) {
        if (ctx != NULL) {
            releaseInput(ctx, out);
            ctx->inputInterrupted = 0;
            restPad(ctx, "the session is not focused");
        }
        handBack(env, ctx, out, outArr);
        return;
    }

    XrActiveActionSet active;
    active.actionSet = ctx->actionSet;
    active.subactionPath = XR_NULL_PATH;

    XrActionsSyncInfo sync = { XR_TYPE_ACTIONS_SYNC_INFO };
    sync.countActiveActionSets = 1;
    sync.activeActionSets = &active;
    if (xrSyncActions(ctx->session, &sync) != XR_SUCCESS) {
        out[IN_HIT] = out[IN_MOUSE_DX] = out[IN_MOUSE_DY] = 0;
        releaseInput(ctx, out);
        if (ctx->diagnostics.open) closeDiagnostics(ctx, out);
        ctx->diagnostics.menuSince = 0;
        restPad(ctx, "the controllers could not be read");
        handBack(env, ctx, out, outArr);
        return;
    }
    // The controller models read their grips off this sync
    ctx->actionsSynced = 1;

    // Recovery owns the triggers even in gamepad mode or with pointing off.
    // Wait for release before handing them back to the game or a panel.
    if (recovering || ctx->recoveryHeld) {
        releaseInput(ctx, out);
        restPad(ctx, "stream interrupted");
        int mask = 0;
        for (int h = 0; h < HAND_COUNT; h++) {
            float value = seenTrigger(ctx, h);
            int down = value >= PRESS_ON;
            if (ctx->profileKind[h] != PROFILE_CONTROLLER && ctx->handsEnabled) {
                FrameXform local = {0};
                readJoints(ctx, h, &local, NULL, 0);
                int bound = (ctx->extHandClick && ctx->onExtHands[h])
                        || (ctx->msftHandClick && ctx->onMsftHands[h]);
                int source = pinchSource(bound, ctx->handAim, ctx->jointTracking);
                down = pinchStep(source, ctx->onExtHands[h], ctx->pinchDown[h], value,
                                 ctx->aimPinch[h], ctx->tipsValid[h], ctx->tipGap[h]);
                ctx->pinchDown[h] = down;
            }
            if (down) mask |= 1 << h;
        }
        ctx->recoveryHeld = mask;
        out[IN_RECOVERY] = 1 + mask;
        handBack(env, ctx, out, outArr);
        return;
    }

    // The pad before anything points, so a switch between the two lands
    // before the controllers are read for the pointer
    Diagnostics* d = &ctx->diagnostics;
    if (d->returning) {
        PadHand raw[HAND_COUNT];
        for (int h = 0; h < HAND_COUNT; h++) readPadHand(ctx, h, &raw[h]);
        if (motionNeutral(raw)) d->returning = 0;
        releaseInput(ctx, out);
        restPad(ctx, "leaving diagnostics");
        out[IN_HIT] = out[IN_MOUSE_DX] = out[IN_MOUSE_DY] = 0;
        handBack(env, ctx, out, outArr);
        return;
    }
    if (!d->open) {
        updatePad(ctx, recentering);
        // Left Menu alone is unused in motion aim. The grip chord retains
        // priority. Require a tracked, armed aim before starting the hold.
        if (d->available && diagnosticHold(d, ctx->motionMode && ctx->motion.armed &&
                ctx->padRead[HAND_LEFT].menu && !ctx->padGrip[HAND_LEFT] &&
                !ctx->padToggle.menuTaken && !recentering, ctx->predictedDisplayTime)) {
            ctx->cogPose = cogPanelPose(ctx, &ctx->cogW, &ctx->cogH);
            ctx->cogTab = COG_TAB_DISPLAY;
            ctx->cogOpen = d->open = 1;
        }
    }
    if (d->open) diagnosticsOwnInput(ctx, out);

    if (!d->open && ctx->motionMode) {
        // A panel opened by hands must close before controllers take over.
        if (panelUp(ctx) && (ctx->profileKind[0] == PROFILE_CONTROLLER ||
                ctx->profileKind[1] == PROFILE_CONTROLLER)) ctx->padPutAway = 1;
        padPutPanelsAway(ctx, out);
        int click = ctx->padSeen[0].stickClick || ctx->padSeen[1].stickClick;
        // Keep either stick as a way out, even with a missing aim hand.
        if (!ctx->pointerBlocked && click && !recentering) {
            setPadMode(ctx, 0, "thumbstick");
            ctx->pointerOn = 1;
        } else if (!ctx->padRead[0].stickClick && !ctx->padRead[1].stickClick) {
            ctx->pointerBlocked = 0;
        }
        if (!ctx->motionMode || ctx->profileKind[0] == PROFILE_CONTROLLER ||
                ctx->profileKind[1] == PROFILE_CONTROLLER || !pointerEnabled) {
            releaseInput(ctx, out);
            if (ctx->motionMode && !recentering) updateMotion(ctx, out);
            else motionReset(&ctx->motion);
            handBack(env, ctx, out, outArr);
            return;
        }
        // Hands alone can reach the Display tab. Never fall through to host
        // pointer dispatch when the controllers disappear.
        motionReset(&ctx->motion);
    }
    if (!d->open && !ctx->padMode && ctx->pointerBlocked) {
        if (motionNeutral(ctx->padRead) && motionNeutral(ctx->padSeen)) {
            ctx->pointerBlocked = 0;
            ctx->togglePrev = 0;
        }
        releaseInput(ctx, out);
        out[IN_HIT] = out[IN_MOUSE_DX] = out[IN_MOUSE_DY] = 0;
        handBack(env, ctx, out, outArr);
        return;
    }
    if (!d->open && !pointerEnabled) {
        // The pointer is switched off in the settings, so only the pad and
        // the switch to it are read
        releaseInput(ctx, out);
        padPutPanelsAway(ctx, out);
        handBack(env, ctx, out, outArr);
        return;
    }

    // In gamepad mode the stick clicks are the pad's, and while the gamepad
    // shortcut has one each hand is read as the shortcut leaves it
    int toggle = ctx->secondaryHand >= 0 ? seenStickClick(ctx, 1 - ctx->secondaryHand)
            : chordHasStickClick(ctx) ? seenStickClick(ctx, HAND_LEFT) || seenStickClick(ctx, HAND_RIGHT)
            : actionBool(ctx, ctx->toggleAction, -1);
    if (!d->open && toggle && !ctx->togglePrev && !ctx->padMode) {
        ctx->pointerOn = !ctx->pointerOn;
        LOGI("pointer %s", ctx->pointerOn ? "on" : "off");
    }
    ctx->togglePrev = toggle;
    out[IN_POINTER] = ctx->pointerOn ? 1.0f : 0.0f;

    InputFrame f;
    memset(&f, 0, sizeof(f));
    f.out = out;
    // Both of these have to agree with what endFrame submits, or the ray lands
    // somewhere other than where the picture is drawn. A room world locks it
    // and flattens it whatever the preference and the panel say.
    f.roomOn = roomEffective(ctx) > 0;
    f.xform.toHead = headLocked && !f.roomOn;
    f.height = ctx->screenWidth * videoAspect(ctx);
    f.curved = !f.roomOn && effectiveCurvature(ctx) > 0.01f && ctx->cylinderSupported;
    f.radius = ctx->screenRadius;
    f.cornerSide = cornerSide(ctx);
    f.screenPose = ctx->screenPose;
    f.bar = barFrame(ctx);

    f.now = nowNs();
    f.dt = ctx->lastInputNs != 0 ? (f.now - ctx->lastInputNs) / 1e9f : 0.0f;
    ctx->lastInputNs = f.now;
    if (ctx->deck.open && f.dt > .25f) ctx->deck.press = (DeckPress){0};
    if (f.dt > 0.1f) {
        f.dt = 0.1f;
    }

    // The head in the local space, the one locate every frame makes whether
    // the screen is head locked or not
    XrSpaceLocation head = { XR_TYPE_SPACE_LOCATION };
    int headOk = XR_SUCCEEDED(xrLocateSpace(ctx->viewSpace, ctx->localSpace,
                                            ctx->predictedDisplayTime, &head));
    const XrSpaceLocationFlags placed = XR_SPACE_LOCATION_POSITION_VALID_BIT
            | XR_SPACE_LOCATION_ORIENTATION_VALID_BIT;
    f.xform.ok = headOk && (head.locationFlags & placed) == placed;
    f.xform.head = head.pose;
    if (f.xform.toHead) {
        // In its own frame the head is always at the origin looking down -z
        memset(&f.headPose, 0, sizeof(f.headPose));
        f.headPose.orientation.w = 1.0f;
        f.headValid = f.xform.ok;
    }
    else {
        f.headPose = head.pose;
        f.headValid = headOk && (head.locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT) != 0;
    }
    if (f.headValid) {
        ctx->headPos = f.headPose.position;
    }
    updateHeadTurn(ctx, &f);

    ctx->wristVisible = 0;
    readSources(ctx, &f);
    if (!ctx->deck.open && ctx->deck.blocked) {
        for (int h = 0; h < HAND_COUNT; h++) {
            if (!(ctx->deck.blocked & (1 << h))) continue;
            if (f.aimValid[h] && f.deckValid[h] && !ctx->triggerDown[h]) ctx->deck.blocked &= ~(1 << h);
            ctx->triggerDown[h] = ctx->triggerEdge[h] = 0;
        }
    }
    // A settling gaze deliberately has no pointer yet. Only losing
    // tracking resets its fixation timer.
    if (!f.gazeUsable) ctx->gazeRestNs = 0;
    gazeBridgeTrack(&ctx->gazeBridge, f.gazeAsked, f.gazeUsable, f.now);
    updateLockGesture(ctx, &f);
    applyHandLock(ctx, &f);
    if (ctx->handsLocked || panelUp(ctx)) ctx->wristVisible = 0;
    out[IN_WRIST] = ctx->wristVisible;
    if (d->open) ctx->pointerAwake = 1;
    // A swallowed wake trigger cannot serve as the up edge of a deck tap.
    if (!ctx->deck.open) updatePointerWake(ctx, &f);
    if (d->open) {
        clearHotState(ctx);
        ctx->pointerAwake = 1;
        if (ctx->deck.open) {
            if (!aimFullyTracked((unsigned)head.locationFlags)) f.headValid = 0;
            pointDeck(ctx, &f);
        }
        else pointDiagnostics(ctx, &f);
        handBack(env, ctx, out, outArr);
        return;
    }
    pickPointingSource(ctx, &f);
    clearHotState(ctx);
    updateHintOpening(ctx, &f);
    if (movePanel(ctx, &f)) {
        ctx->beamVisible = ctx->buttonsDown = 0;
        out[IN_HIT] = 0;
        writeInputPose(ctx, out);
        handBack(env, ctx, out, outArr);
        return;
    }
    if (ctx->pickerOpen) {
        updatePicker(ctx, &f);
    }
    else if (ctx->cogOpen) {
        updateCogPanel(ctx, &f);
        if (d->open) {
            diagnosticsOwnInput(ctx, out);
            ctx->beamVisible = 0;
            handBack(env, ctx, out, outArr);
            return;
        }
    }
    else if (ctx->exitConfirmOpen) {
        updateExitPrompt(ctx, &f);
    }
    else if (ctx->reportOpen) {
        updateReport(ctx, &f);
    }
    else if (ctx->hintOpen) {
        updateHandHint(ctx, &f);
    }
    else if (ctx->kofiOpen) {
        updateKofiSheet(ctx, &f);
    }
    else {
        if (ctx->desktop.slot && f.hand >= 0 && ctx->grabMode == GRAB_NONE &&
                (onFurniture(f.hover) || f.hover == HOVER_CORNER)) {
            desktopSelect(ctx, f.region[f.hand]);
            f.height = ctx->screenWidth * videoAspect(ctx);
            f.curved = effectiveCurvature(ctx) > 0.01f && ctx->cylinderSupported;
        }
        updateFurniture(ctx, &f);
    }
    typeWithHands(ctx, &f);
    dismissKeyboard(ctx, &f);
    // Gamepad mode just came on, from the switch, the bar or the Display tab
    padPutPanelsAway(ctx, out);
    if (ctx->motionMode && (ctx->profileKind[0] == PROFILE_CONTROLLER ||
            ctx->profileKind[1] == PROFILE_CONTROLLER)) {
        releaseInput(ctx, out);
        handBack(env, ctx, out, outArr);
        return;
    }
    logInputSnapshot(ctx, &f);

    // Where the handle is clear of the picture, so a trigger press there cannot
    // have been meant as a click
    int offPicture = f.hand >= 0 && (f.hitU[f.hand] < 0.0f || f.hitU[f.hand] > 1.0f
                                     || f.hitV[f.hand] < 0.0f || f.hitV[f.hand] > 1.0f);
    applyGrab(ctx, f.aimPoses, f.aimValid, f.grab, f.hand, f.hover, ctx->hoverCorner,
              offPicture, f.height, f.curved);
    f.screenPose = ctx->screenPose;
    f.height = ctx->screenWidth * videoAspect(ctx);
    f.radius = ctx->screenRadius;
    f.bar = barFrame(ctx);

    // A handle stays lit while it is being dragged, however far the ray has
    // wandered from it in the meantime
    if (ctx->grabMode == GRAB_MOVE) {
        ctx->hoverKind = HOVER_BAR;
    }
    else if (ctx->grabMode == GRAB_RESIZE) {
        ctx->hoverKind = HOVER_CORNER;
    }
    else {
        ctx->hoverKind = f.hover;
    }

    ctx->screenOrientation = f.screenPose.orientation;
    ctx->beamVisible = 0;
    ctx->beamFree = 0;
    // Eyes aim by looking, so a ray out of the face would be nonsense, and a
    // cursor riding on them shakes too much to be anything but a distraction.
    // Gaze draws nothing: the handle lighting up is the feedback.
    // A grab the eyes started counts as theirs though a hand carries it
    ctx->beamGaze = ctx->grabMode != GRAB_NONE
            ? (ctx->grabByGaze || ctx->grabHand == SRC_GAZE) : f.hand == SRC_GAZE;

    if (ctx->grabMode != GRAB_NONE) {
        out[IN_HIT] = 0.0f;
        beamToHandle(ctx, &f);
        writeInputPose(ctx, out);
        handBack(env, ctx, out, outArr);
        return;
    }

    if (!ctx->pointerOn || ctx->motionMode || (!ctx->padMode && ctx->pointerBlocked)) {
        // The ray still shows on the handles and the grid, so the screen can
        // be tidied and the environment changed with the mouse switched off
        if (f.hand >= 0 && f.hover != HOVER_NONE && f.hover != HOVER_SCREEN) {
            beamToFurniture(ctx, &f);
        }
        ctx->buttonsDown = 0;
        writeInputPose(ctx, out);
        handBack(env, ctx, out, outArr);
        return;
    }

    // The bar, the button and the picker all sit off the picture, so pointing
    // at them must not drag the host cursor to the edge
    int hit = ctx->desktop.slot ? f.hover == HOVER_SCREEN
            : (f.hover == HOVER_SCREEN || f.hover == HOVER_CORNER) && f.hand != SRC_GAZE;
    if ((f.hover == HOVER_BAR || f.hover == HOVER_ENVBUTTON || f.hover == HOVER_PICKER
            || f.hover == HOVER_HINT || f.hover == HOVER_HALO || f.hover == HOVER_COGBUTTON
            || f.hover == HOVER_COGPANEL || f.hover == HOVER_KBBUTTON
            || f.hover == HOVER_KBPANEL || f.hover == HOVER_EXITBUTTON
            || f.hover == HOVER_EXITPROMPT || f.hover == HOVER_STEREOBUTTON
            || f.hover == HOVER_RAYBUTTON || f.hover == HOVER_AIMBUTTON
            || f.hover == HOVER_PADBUTTON || f.hover == HOVER_REPORT || f.hover == HOVER_KOFI)
            && f.headValid && f.hand >= 0) {
        beamToFurniture(ctx, &f);
    }
    // A controller on the picture takes precedence. Away from the picture
    // its trigger can click the head target, but never through a panel.
    if (ctx->desktop.slot && f.hover == HOVER_CORNER && f.hand >= 0) beamToFurniture(ctx, &f);
    sendPointer(ctx, &f, hit);
    if (panelUp(ctx)) {
        out[IN_HIT] = 0.0f;
    }
    hit = hit || (out[IN_HIT] != 0.0f && f.hover == HOVER_NONE);
    if (ctx->secondaryHand >= 0 && !ctx->padMode && !panelUp(ctx) && !ctx->padPutAway
            && ctx->profileKind[ctx->secondaryHand] == PROFILE_CONTROLLER) {
        if (!ctx->secondaryHeld) ctx->secondaryBlocked = 0;
        out[IN_SECONDARY] = ctx->secondaryBlocked ? 0 : ctx->secondaryHeld;
    }
    updateButtons(ctx, &f, hit);
    updateScroll(ctx, &f, hit);
    beamIntoRoom(ctx, &f);

    writeInputPose(ctx, out);
    out[IN_PICKER_PICK] = (float)ctx->pickerPick;
    handBack(env, ctx, out, outArr);
}

// The host's rumble on gamepad mode's pad, the two motors as the host sent
// them, each word arming a pulse on the next input pass. Frame loop only.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetRumble(JNIEnv* env, jobject thiz,
                                                            jlong handle, jint lowMotor,
                                                            jint highMotor) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL) {
        return;
    }
    if (!ctx->play.armed || !ctx->padAttached) return;
    padRumbleAsk(&ctx->rumble, lowMotor, highMotor);
    for (int i = 0; i < 2; i++) ctx->rumble.want[i] *= ctx->padProfile.vibration[i];
    int on = ctx->rumble.want[HAND_LEFT] > 0.0f || ctx->rumble.want[HAND_RIGHT] > 0.0f;
    if (on && !ctx->rumbleOn) {
        ctx->rumblePulses = 0;
        for (int h = 0; h < HAND_COUNT; h++) {
            ctx->rumbleResultSaid[h] = 0;
        }
        LOGI("rumble from the host: low %.2f on the left, high %.2f on the right%s",
             ctx->rumble.want[HAND_LEFT], ctx->rumble.want[HAND_RIGHT],
             !ctx->hapticBound ? ", but no vibration is bound"
                               : (ctx->padAttached ? "" : ", the pad not plugged in"));
    }
    else if (!on && ctx->rumbleOn) {
        LOGI("rumble from the host stopped after %ld pulses", ctx->rumblePulses);
    }
    ctx->rumbleOn = on;
}

// Puts back a placement saved from a previous session. Marking the sliders as
// already seen stops the first frame taking the screen straight back off it.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetScreenPose(JNIEnv* env, jobject thiz,
                                                                jlong handle, jfloatArray poseArr) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL || poseArr == NULL) {
        return;
    }
    float p[POSE_VALUES];
    if ((*env)->GetArrayLength(env, poseArr) < POSE_VALUES) {
        return;
    }
    (*env)->GetFloatArrayRegion(env, poseArr, 0, POSE_VALUES, p);

    if (p[7] < SCREEN_MIN_WIDTH || p[7] > SCREEN_MAX_WIDTH || p[8] <= 0.0f) {
        LOGW("stored screen placement out of range, ignoring it");
        return;
    }
    // Anything below zero means the panel never set a curve, and anything else
    // out of range is not worth trusting either
    ctx->panelCurve = (p[9] >= 0.0f && p[9] <= 1.0f) ? p[9] : -1.0f;

    ctx->screenPose.position.x = p[0];
    ctx->screenPose.position.y = p[1];
    ctx->screenPose.position.z = p[2];
    ctx->screenPose.orientation.x = p[3];
    ctx->screenPose.orientation.y = p[4];
    ctx->screenPose.orientation.z = p[5];
    ctx->screenPose.orientation.w = p[6];
    ctx->screenPose.orientation = quatNorm(ctx->screenPose.orientation);
    ctx->screenWidth = p[7];
    ctx->screenRadius = p[8];
    ctx->placementValid = 1;
    ctx->sliderSeen = 0;
    LOGI("restored screen placement %.2f %.2f %.2f, %.2f m wide",
         p[0], p[1], p[2], p[7]);
}

// Whether this session may show the hand lock hint: hands on, and the hint not
// put away for good in an earlier one. Handed down before the first frame.
JNIEXPORT void JNICALL
Java_com_limelight_binding_video_XrRenderer_nativeSetHandHint(JNIEnv* env, jobject thiz,
                                                              jlong handle, jboolean wanted) {
    XrCtx* ctx = (XrCtx*)(intptr_t)handle;
    if (ctx == NULL) {
        return;
    }
    ctx->hintWanted = wanted && ctx->handsEnabled;
    LOGI("hand lock hint %s", ctx->hintWanted ? "shows the first time a hand points"
                              : ctx->handsEnabled ? "put away for good in an earlier session"
                                                  : "not wanted, hands are off");
}

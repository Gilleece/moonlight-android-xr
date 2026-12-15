#ifndef XR_MOTION_H
#define XR_MOTION_H

#include "xr_gamepad.h"
#include "xr_headaim.h"

// Bindings are relative to the chosen hand. Four buttons on each controller
// (trigger, grip, lower, upper), then up/down/left/right on the other stick.
typedef struct {
    int hand, x, y, acceleration, precision, deadZone;
    int precisionMask, clutchMask;
} MotionConfig;

typedef struct {
    int tracked, armed, buttons, clutched, tuneReady;
    int64_t time;
    float yaw, pitch, carryX, carryY;
} MotionAim;

typedef struct {
    int dx, dy, buttons, tuned;
} MotionOutput;

void motionReset(MotionAim* state);
int motionNeutral(const PadHand hands[2]);
MotionOutput motionStep(MotionAim* state, MotionConfig* config, int tracked,
                        XrQuaternionf rotation, int64_t time,
                        const PadHand raw[2], const PadHand seen[2]);

#endif

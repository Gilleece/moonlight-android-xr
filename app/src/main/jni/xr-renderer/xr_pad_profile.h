#ifndef XR_PAD_PROFILE_H
#define XR_PAD_PROFILE_H

#include "xr_motion.h"

typedef struct {
    int target[PAD_ZONE_L];
    float zone[2], threshold[2], vibration[2];
    int curve[2], gyro, mouse, speed;
} PadProfile;

typedef struct {
    int64_t time;
    int sources, armed, gripBlocked, triggerDown[2];
    float carryX, carryY;
    MotionAim rotation;
    PadMenu menu;
    int dx, dy, mouseButtons;
} PadPlay;

void padConfigure(PadProfile* profile, const int* values, float inheritedZone);
// Check the physical sample before the shortcut recognisers can consume,
// hide or replay any part. A change of sources includes action availability.
int padReady(PadPlay* play, const PadProfile* profile, const PadHand raw[2],
             int sources, int64_t time);
void padPlayStep(PadPlay* play, const PadProfile* profile, const MotionConfig* aim,
                 XrQuaternionf rotation, const PadHand seen[2], const int grips[2],
                 int startOk, int64_t time, PadState* out);

#endif

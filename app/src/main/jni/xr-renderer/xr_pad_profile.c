#include "xr_pad_profile.h"
#include <math.h>
#include <string.h>

void padConfigure(PadProfile* p, const int* v, float inheritedZone) {
    memcpy(p->target, v, sizeof(p->target));
    for (int i = 0; i < 2; i++) {
        p->zone[i] = v[PAD_ZONE_L+i] ? v[PAD_ZONE_L+i] / 100.f : inheritedZone;
        p->threshold[i] = v[PAD_THRESHOLD_L+i] / 100.f;
        p->curve[i] = v[PAD_CURVE_L+i];
        p->vibration[i] = v[PAD_VIBRATION_L+i] / 100.f;
    }
    p->gyro = v[PAD_GYRO];
    p->mouse = v[PAD_MOUSE];
    p->speed = v[PAD_SPEED];
}

int padReady(PadPlay* s, const PadProfile* p, const PadHand raw[2], int sources, int64_t time) {
    if (s->armed) {
        if (sources && s->sources == sources && time > s->time && time - s->time < 100000000LL)
            return 1;
        *s = (PadPlay){0};
        return 0;
    }
    if (!sources) return 0;
    for (int i = 0; i < 2; i++) {
        const PadHand* h = &raw[i];
        if (h->menu || h->lower || h->upper || h->stickClick ||
                !(h->grip <= PAD_GRIP_OFF &&
                  h->trigger <= fminf(PAD_TRIGGER_DEADZONE, p->threshold[i] * .8f) &&
                  hypotf(h->stickX, h->stickY) <= fminf(.25f, p->zone[i]))) return 0;
    }
    s->armed = 1;
    s->sources = sources;
    s->time = time;
    return 1;
}

// Merge multiple sources bound to one output before dispatch. A remap
// replaces the physical control, so a mouse click never doubles as RT.
static void emit(PadPlay* s, PadState* out, int target, int strength) {
    if (!strength) return;
    if (target == PAD_TARGET_LT) {
        if (strength > out->leftTrigger) out->leftTrigger = strength;
    } else if (target == PAD_TARGET_RT) {
        if (strength > out->rightTrigger) out->rightTrigger = strength;
    } else if (target >= -3 && target < 0) s->mouseButtons |= 1 << (-target - 1);
    else out->buttons |= target & PAD_BUTTONS;
}

static int pixels(float* carry, float d) {
    *carry += d;
    int n = (int)roundf(*carry);
    *carry -= n;
    return n;
}

static void stick(PadPlay* s, const PadProfile* p, int hand, float x, float y,
                  float dt, int* axisX, int* axisY) {
    float r = hypotf(x, y);
    if (r <= p->zone[hand] || p->zone[hand] >= 1) return;
    int mouse = p->mouse == hand + 1;
    float magnitude = fminf(1, r);
    // The host applies its own dead zone to pad axes. For the mouse,
    // start at zero speed just outside the user's chosen dead zone.
    if (mouse) magnitude = (magnitude - p->zone[hand]) / (1 - p->zone[hand]);
    float scale = p->curve[hand] == PAD_CURVE_PRECISE ? magnitude :
                  p->curve[hand] == PAD_CURVE_FAST ? 2 - magnitude : 1;
    if (mouse) {
        float gain = magnitude * scale * p->speed * dt / r;
        s->dx += pixels(&s->carryX, x * gain);
        s->dy += pixels(&s->carryY, -y * gain);
    } else {
        padStick(x * scale, y * scale, 0, axisX, axisY);
    }
}

void padPlayStep(PadPlay* s, const PadProfile* p, const MotionConfig* aim,
                 XrQuaternionf rotation, const PadHand seen[2], const int grips[2],
                 int startOk, int64_t time, PadState* out) {
    padRest(out);
    s->dx = s->dy = s->mouseButtons = 0;
    if (!s->armed) return;
    float dt = (time - s->time) * 1e-9f;
    s->time = time;
    const PadHand* l = &seen[0];
    const PadHand* r = &seen[1];

    // Resolve the fixed Menu layer on physical controls before remapping.
    // Never turn a held D-pad direction into movement or a mouse nudge.
    int keepStick = (s->menu.blocked & PAD_LS_CLICK) &&
            (l->stickClick || hypotf(l->stickX, l->stickY) > p->zone[0]);
    padMenuStep(&s->menu, l, startOk, time, out);
    if (keepStick) s->menu.blocked |= PAD_LS_CLICK;
    if (!startOk) s->gripBlocked = 1;
    if (l->grip <= PAD_GRIP_OFF && startOk) s->gripBlocked = 0;
    int blocked = s->menu.blocked;
    int down[] = {l->lower && !(blocked & PAD_X), l->upper && !(blocked & PAD_Y),
                  r->lower, r->upper, grips[0] && !s->gripBlocked, grips[1],
                  l->stickClick && !(blocked & PAD_LS_CLICK), r->stickClick};
    for (int i = 0; i < 8; i++) if (down[i]) emit(s, out, p->target[i], PAD_TRIGGER_FULL);
    for (int i = 0; i < 2; i++) {
        float t = seen[i].trigger;
        int target = p->target[8+i];
        s->triggerDown[i] = t > p->threshold[i] * (s->triggerDown[i] ? .8f : 1);
        int analog = target == PAD_TARGET_LT || target == PAD_TARGET_RT;
        int value = analog ? (t > p->threshold[i] ? (int)(t * PAD_TRIGGER_FULL) : 0)
                           : (s->triggerDown[i] ? PAD_TRIGGER_FULL : 0);
        emit(s, out, target, value);
    }
    if (!(blocked & PAD_LS_CLICK))
        stick(s, p, 0, l->stickX, l->stickY, dt, &out->leftX, &out->leftY);
    stick(s, p, 1, r->stickX, r->stickY, dt, &out->rightX, &out->rightY);

    // Reuse the game's motion calibration and rotation filter. No motion
    // bindings or live tuning in pad mode. Seed while idle, including LT up.
    if (p->gyro && (s->sources & (1 << aim->hand))) {
        MotionConfig config = *aim;
        config.precisionMask = config.clutchMask = 0;
        const PadHand idle[2] = {0};
        MotionOutput move = motionStep(&s->rotation, &config, 1 << aim->hand,
                                       rotation, time, idle, idle);
        if (!s->rotation.armed) {
            *s = (PadPlay){0};
            padRest(out);
            return;
        }
        if (p->gyro == PAD_GYRO_ALWAYS || s->triggerDown[0]) {
            s->dx += move.dx;
            s->dy += move.dy;
        }
    }
}

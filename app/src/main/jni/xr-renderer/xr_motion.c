#include "xr_motion.h"
#include <math.h>

#define DEG_PER_RAD 57.295779513f

void motionReset(MotionAim* state) {
    *state = (MotionAim){0};
}

int motionNeutral(const PadHand hands[2]) {
    for (int i = 0; i < 2; i++) {
        const PadHand* h = &hands[i];
        if (h->lower || h->upper || h->menu || h->stickClick ||
                !(h->trigger <= PAD_GRIP_OFF && h->grip <= PAD_GRIP_OFF &&
                  fabsf(h->stickX) <= .35f && fabsf(h->stickY) <= .35f)) return 0;
    }
    return 1;
}

static int buttons(const PadHand* hand, int previous) {
    return (hand->trigger >= ((previous & 1) ? .35f : .60f)) |
            (padGripDown(hand->grip, previous & 2) << 1) |
            (!!hand->lower << 2) | (!!hand->upper << 3);
}

static int bound(int value, int min, int max) {
    return value < min ? min : value > max ? max : value;
}

// Require a deliberate excursion from centre while already clutched. One
// notch per excursion, never a repeated edit from a stick held to one side.
static int tune(MotionAim* s, MotionConfig* c, const PadHand* h) {
    float x = h->stickX, y = h->stickY;
    if (fabsf(x) < .3f && fabsf(y) < .3f) s->tuneReady = 1;
    if (!s->tuneReady || fmaxf(fabsf(x), fabsf(y)) < .8f) return 0;
    s->tuneReady = 0;
    if (fabsf(x) > fabsf(y)) {
        c->acceleration = bound(c->acceleration + (x > 0 ? 10 : -10), 0, MOTION_ACCEL_MAX);
    } else {
        int d = y > 0 ? 1 : -1;
        c->x = bound(c->x + d, 1, MOTION_GAIN_MAX);
        c->y = bound(c->y + d, 1, MOTION_GAIN_MAX);
    }
    return 1;
}

static int pixels(float* carry, float delta) {
    *carry += delta;
    int whole = (int)roundf(*carry);
    *carry -= whole;
    return whole;
}

MotionOutput motionStep(MotionAim* s, MotionConfig* c, int tracked, XrQuaternionf q,
                        int64_t time, const PadHand raw[2], const PadHand seen[2]) {
    MotionOutput out = {0};
    float norm = q.x*q.x + q.y*q.y + q.z*q.z + q.w*q.w;
    if (!(tracked & (1 << c->hand)) || !(norm > .98f && norm < 1.02f)) {
        motionReset(s);
        return out;
    }
    float yaw, pitch;
    headAimAngles(q, &yaw, &pitch);
    // Never transfer a held control across a tracking change, stalled frame
    // or mode switch, even if the shortcut is temporarily hiding the press.
    if (!s->armed || tracked != s->tracked || time <= s->time || time - s->time >= 100000000LL) {
        motionReset(s);
        s->armed = motionNeutral(raw) && motionNeutral(seen);
        s->tracked = tracked;
        s->time = time;
        s->yaw = yaw;
        s->pitch = pitch;
        return out;
    }

    float dt = (time - s->time) * 1e-9f;
    float x = headAimWrap(s->yaw - yaw) * DEG_PER_RAD;
    float y = (s->pitch - pitch) * DEG_PER_RAD;
    if (fmaxf(fabsf(pitch), fabsf(s->pitch)) * DEG_PER_RAD > 80) x = 0;
    s->time = time;
    s->yaw = yaw;
    s->pitch = pitch;

    const PadHand* aim = &seen[c->hand];
    const PadHand* other = &seen[1 - c->hand];
    int mask = buttons(aim, s->buttons);
    if (tracked & (1 << (1 - c->hand))) {
        mask |= buttons(other, s->buttons >> 4) << 4;
        mask |= (secondaryButtons(other, s->buttons >> 4) & 0xf0) << 4;
    }
    s->buttons = mask;
    int clutch = (mask & c->clutchMask) != 0;
    // The trigger/grip shortcut can delay a grip. Stop measuring as soon
    // as a physical clutch is squeezed, without replaying a host press.
    int physical = buttons(&raw[c->hand], s->buttons);
    if (tracked & (1 << (1 - c->hand)))
        physical |= buttons(&raw[1 - c->hand], s->buttons >> 4) << 4;
    if (physical & c->clutchMask) clutch = 1;
    if (clutch || s->clutched) {
        // A clutch acts like lifting a mouse. Keep intentional drags and
        // movement keys held, but discard even the release frame's rotation.
        s->clutched = clutch;
        s->carryX = s->carryY = 0;
        if (clutch) out.tuned = tune(s, c, aim);
        else s->tuneReady = 0;
        out.buttons = mask;
        return out;
    }

    float speed = hypotf(x, y) / dt;
    if (speed > 1800 || speed * dt > 35) {
        motionReset(s);
        return out;
    }
    out.buttons = mask;
    if (speed <= c->deadZone) return out;
    // Gain reaches its configured bonus at 240 degrees/s. Slow corrections
    // remain linear. Precision bypasses acceleration entirely.
    float gain = (speed - c->deadZone) / speed;
    float fast = fminf(1, fmaxf(0, (speed - 30) / 210));
    gain *= (mask & c->precisionMask) ? c->precision * .01f : 1 + fast * c->acceleration * .01f;
    out.dx = pixels(&s->carryX, x * c->x * gain);
    out.dy = pixels(&s->carryY, y * c->y * gain);
    return out;
}

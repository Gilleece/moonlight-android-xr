#include "check.h"
#include "xr_motion.h"

static MotionConfig defaults = {1, 10, 20, 0, 40, 0, 32, 2};
static MotionConfig config;
static MotionAim aim;
static int64_t timeNs;
static PadHand hands[2];

static void reset(void) {
    config = defaults;
    motionReset(&aim);
    hands[0] = hands[1] = (PadHand){0};
    timeNs = 0;
}

static XrQuaternionf at(float yaw, float pitch, float roll) {
    float r = .01745329252f;
    return quatMul(quatMul(axisAngleQuat((Vec3){0,1,0}, yaw * r),
                           axisAngleQuat((Vec3){1,0,0}, pitch * r)),
                   axisAngleQuat((Vec3){0,0,1}, roll * r));
}

static MotionOutput frame(int tracked, float yaw, float pitch) {
    timeNs += 10000000;
    return motionStep(&aim, &config, tracked, at(yaw, pitch, 0), timeNs, hands, hands);
}

static int quiet(MotionOutput o) {
    return !o.dx && !o.dy && !o.buttons && !o.tuned;
}

static void turns(void) {
    reset();
    CHECK(quiet(frame(3, 179, 0)));
    MotionOutput m = frame(3, -179, -2);
    CHECK(m.dx == -20 && m.dy == 40);
    CHECK(quiet(motionStep(&aim, &config, 3, at(-179, -2, 92), timeNs += 10000000, hands, hands)));
    reset();
    frame(3, 0, 85);
    CHECK(quiet(frame(3, 165, 85)));
    reset();
    config.deadZone = 2;
    frame(3, 0, 0);
    for (int i = 1; i <= 100; i++) CHECK(quiet(frame(3, i * .01f, 0)));
    config.deadZone = 0;
    config.acceleration = 100;
    CHECK(frame(3, -2, 0).dx == 60);
    hands[0].grip = 1;
    CHECK(frame(3, -5, 0).dx == 12);
    hands[0].grip = .4f;
    CHECK(frame(3, -8, 0).dx == 12);
    hands[0].grip = .3f;
    CHECK(frame(3, -11, 0).dx == 60);
    for (int hz = 60; hz <= 144; hz++) {
        reset();
        config.acceleration = 100;
        int moved = 0;
        for (int i = 0; i <= hz; i++) {
            m = motionStep(&aim, &config, 3, at(-135.f*i/hz, 0, 0),
                           1000000000LL*i/hz, hands, hands);
            moved += m.dx;
            CHECK(m.dy == 0);
        }
        CHECK(moved == 2025);
        reset();
        for (int i = 0; i <= hz; i++) moved -= frame(3, -1.f*i/hz, 0).dx;
        CHECK(moved == 2015);
    }
}

static void holds(void) {
    reset();
    frame(3, 0, 0);
    hands[0].stickY = .72f;
    hands[0].stickX = -.65f;
    hands[1].trigger = .8f;
    CHECK(frame(3, 1, 0).buttons == (1 | 256 | 1024));
    hands[0].stickY = .41f;
    hands[0].stickX = -.4f;
    hands[1].grip = .8f;
    MotionOutput m = frame(3, 6, 9);
    CHECK(m.buttons == (3 | 256 | 1024) && !m.dx && !m.dy);
    hands[1].stickY = 1;
    CHECK(frame(3, 90, 10).tuned && config.x == 11 && config.y == 21);
    CHECK(!frame(3, 80, 10).tuned && config.x == 11);
    hands[1].stickY = 0;
    frame(3, 80, 10);
    hands[1].stickX = .9f;
    CHECK(frame(3, 80, 10).tuned && config.acceleration == 10);
    hands[1].grip = 0;
    hands[0].stickY = hands[0].stickX = .2f;
    m = frame(3, 23, 0);
    CHECK(m.buttons == 1 && !m.dx && !m.dy);
    CHECK(frame(3, 22.8f, 0).dx == 2);
    reset();
    config.hand = 0;
    frame(3, 0, 0);
    hands[0].upper = hands[1].lower = 1;
    hands[1].trigger = .7f;
    hands[1].stickY = -.7f;
    hands[1].stickX = .65f;
    CHECK(frame(3, 0, 0).buttons == (8 | 64 | 16 | 512 | 2048));
}

static void delayedClutch(void) {
    reset();
    config.acceleration = MOTION_ACCEL_MAX;
    config.x = 1;
    config.y = MOTION_GAIN_MAX;
    frame(3, 0, 0);
    PadHand hidden[2] = {0};
    hands[1].grip = .9f;
    MotionOutput m = motionStep(&aim, &config, 3, at(10, 10, 0), timeNs += 10000000, hands, hidden);
    CHECK(quiet(m) && aim.clutched);
    hands[1].stickX = 1;
    CHECK(frame(3, 20, 20).tuned && config.acceleration == MOTION_ACCEL_MAX);
    hands[1].stickX = 0;
    frame(3, 20, 20);
    hands[1].stickY = 1;
    CHECK(frame(3, 20, 20).tuned && config.y == MOTION_GAIN_MAX);
    hands[1].stickY = 0;
    hands[1].grip = 0;
    CHECK(quiet(frame(3, 35, 30)));
    CHECK(!aim.clutched && aim.armed);
}

static void interruptions(void) {
    for (int i = 0; i < 9; i++) {
        reset();
        CHECK(quiet(frame(3, 0, 0)));
        hands[1].trigger = .8f;
        hands[0].stickY = .9f;
        CHECK(frame(3, 1, 1).buttons == 257);
        switch (i) {
            case 0: motionReset(&aim); break;
            case 1: CHECK(quiet(frame(1, 0, 0))); break;
            case 2: CHECK(quiet(frame(2, 0, 0))); break;
            case 3: CHECK(quiet(frame(0, 0, 0))); break;
            case 4: timeNs += 120000000; break;
            case 5: timeNs = 0; break;
            case 6: CHECK(quiet(frame(3, 100, 0))); break;
            case 7: CHECK(quiet(motionStep(&aim, &config, 3, (XrQuaternionf){0},
                                          timeNs + 1000, hands, hands))); break;
            case 8: CHECK(quiet(frame(3, NAN, 0))); break;
        }
        CHECK(quiet(frame(3, -11, 0)));
        PadHand hidden[2] = {0};
        CHECK(quiet(motionStep(&aim, &config, 3, at(0,0,0), timeNs += 10000000, hands, hidden)));
        CHECK(!aim.armed);
        hands[1].trigger = hands[0].stickY = 0;
        CHECK(quiet(frame(3, 130, 0)));
        hands[1].trigger = 1;
        MotionOutput m = frame(3, 129, 0);
        CHECK(m.buttons == 1 && m.dx == 10);
    }
    reset();
    CHECK(quiet(frame(2, 0, 0)));
    hands[0].trigger = 1;
    CHECK(frame(2, 1, 0).buttons == 0);
    CHECK(quiet(frame(3, 2, 0)));
    CHECK(!aim.armed);
}

int main(void) {
    turns();
    holds();
    delayedClutch();
    interruptions();
    return checksDone("motion");
}

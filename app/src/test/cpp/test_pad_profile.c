#include "check.h"
#include "xr_pad_profile.h"

static const int defaults[PAD_FIELDS] = { PAD_X, PAD_Y, PAD_A, PAD_B, PAD_LB, PAD_RB,
        PAD_LS_CLICK, PAD_RS_CLICK, PAD_TARGET_LT, PAD_TARGET_RT, 0,0,0,0,13,13,100,100,0,0,1200 };
static PadProfile p;
static PadPlay play;
static PadHand h[2];
static int grips[2];
static MotionConfig aim = {1,10,20,0,40,0,32,2};
static int64_t now;
static PadState pad;
static float yaw;

static void step(int mask, int64_t time, int allow) {
    padRest(&pad);
    if (!padReady(&play, &p, h, mask, time)) return;
    XrQuaternionf q = axisAngleQuat((Vec3){0,1,0}, yaw * .01745329252f);
    padPlayStep(&play, &p, &aim, q, h, grips, allow, time, &pad);
}

static void frame(void) {
    now += 10000000;
    step(3, now, 1);
}

static void reset(void) {
    padConfigure(&p, defaults, .07f);
    h[0] = h[1] = (PadHand){0};
    grips[0] = grips[1] = 0;
    play = (PadPlay){0};
    now = yaw = 0;
    frame();
    CHECK(play.armed && padAtRest(&pad));
}

static void mapping(void) {
    reset();
    for (int i = 0; i < 1024; i++) {
        h[0].lower = i & 1;
        h[0].upper = i & 2;
        h[1].lower = i & 4;
        h[1].upper = i & 8;
        grips[0] = i & 16;
        grips[1] = i & 32;
        h[0].stickClick = i & 64;
        h[1].stickClick = i & 128;
        h[0].trigger = (i & 256) ? .56f : 0;
        h[1].trigger = (i & 512) ? .9f : 0;
        h[0].stickX = (i - 512) / 512.f;
        h[1].stickY = -h[0].stickX;
        PadState original;
        padMap(h,h+1,grips,1,.07f,&original);
        frame();
        CHECK(padSame(&original,&pad));
        CHECK(!play.mouseButtons && !play.dx && !play.dy);
    }
    reset();
    p.target[0] = p.target[1] = -1;
    p.target[2] = p.target[3] = PAD_BACK;
    p.target[4] = -2;
    p.target[5] = 0;
    p.target[6] = PAD_TARGET_RT;
    p.target[8] = PAD_TARGET_RT;
    p.target[9] = PAD_UP;
    h[0].lower = h[0].upper = h[1].lower = h[1].upper = 1;
    h[0].stickClick = grips[0] = grips[1] = 1;
    h[0].trigger = h[1].trigger = .5f;
    frame();
    CHECK(play.mouseButtons == 3 && pad.buttons == (PAD_BACK|PAD_UP));
    CHECK(pad.rightTrigger == 255 && !pad.leftTrigger);
    h[0].lower = h[1].lower = h[0].stickClick = grips[0] = 0;
    frame();
    CHECK(play.mouseButtons == 1 && pad.buttons == (PAD_BACK|PAD_UP));
    CHECK(pad.rightTrigger == 127);
    h[0].upper = h[1].upper = 0;
    h[0].trigger = h[1].trigger = .12f;
    frame();
    CHECK(!play.mouseButtons && !pad.rightTrigger && pad.buttons == PAD_UP);
    h[1].trigger = .1f;
    frame();
    CHECK(padAtRest(&pad));
}

static void menu(void) {
    reset();
    p.target[0] = -3;
    p.target[1] = PAD_TARGET_LT;
    p.mouse = 1;
    h[0].menu = h[0].lower = h[0].upper = h[0].stickClick = 1;
    h[0].stickY = .7f;
    frame();
    CHECK(pad.buttons == (PAD_BACK|PAD_GUIDE|PAD_UP));
    CHECK(!play.mouseButtons && !pad.leftTrigger && !play.dy);
    h[0].menu = 0;
    h[0].stickY = .17f;
    frame();
    CHECK(padAtRest(&pad) && !play.mouseButtons && !play.dy);
    h[0] = (PadHand){0};
    frame();
    h[0].lower = h[0].upper = 1;
    h[0].stickY = .5f;
    frame();
    CHECK(pad.leftTrigger == 255 && play.mouseButtons == 4 && play.dy == -6);
    h[0] = (PadHand){.menu=1,.grip=1};
    grips[0] = 1;
    step(3, now+=10000000, 0);
    CHECK(padAtRest(&pad));
    h[0].menu = 0;
    frame();
    CHECK(padAtRest(&pad));
    h[0].grip = grips[0] = 0;
    frame();
    h[0].menu = 1;
    frame();
    h[0].menu = 0;
    frame();
    CHECK(pad.buttons == PAD_START);
}

static void curves(void) {
    reset();
    p.zone[0] = .2f;
    p.curve[0] = PAD_CURVE_PRECISE;
    p.curve[1] = PAD_CURVE_FAST;
    h[0].stickX = h[1].stickX = .2f;
    frame();
    CHECK(!pad.leftX && pad.rightX == (int)(.36f*PAD_STICK_FULL));
    h[0].stickX = .3f;
    h[0].stickY = .4f;
    frame();
    CHECK_NEAR(pad.leftX, .15f*PAD_STICK_FULL,1);
    CHECK_NEAR(pad.leftY, .2f*PAD_STICK_FULL,1);
    int last = 0;
    for (int i=0; i<=1000; i++) {
        h[1].stickX = i/1000.f;
        frame();
        CHECK(pad.rightX >= last && pad.rightX <= PAD_STICK_FULL);
        last = pad.rightX;
    }
    CHECK(last == PAD_STICK_FULL);
    for (int hz=60; hz<=144; hz++) {
        reset();
        p.mouse = 2;
        h[1].stickX = .25f;
        h[1].stickY = -.5f;
        int x = 0, y = 0;
        for (int i=1; i<=hz; i++) {
            step(3, now + 1000000000LL*i/hz, 1);
            x += play.dx;
            y += play.dy;
            CHECK(padAtRest(&pad));
        }
        float radius = hypotf(.25f,.5f);
        float factor = (radius - .07f) / .93f / radius;
        CHECK_NEAR(x, 300 * factor, .51);
        CHECK_NEAR(y, 600 * factor, .51);
    }
}

static void guards(void) {
    reset();
    p.gyro = PAD_GYRO_LT;
    p.mouse = 2;
    p.threshold[0] = .05f;
    p.target[8] = -1;
    frame();
    yaw = 3;
    frame();
    CHECK(!play.dx);
    h[0].trigger = .06f;
    h[1].stickX = .5f;
    yaw = 2;
    frame();
    CHECK(play.dx == 16 && play.mouseButtons && padAtRest(&pad));
    for (int i=0; i<5; i++) {
        h[0].menu = 1;
        frame();
        step(i==0 ? 0 : i==1 ? 1 : i==2 ? 7 : 3,
             now + (i < 3 ? 10000000 : i == 3 ? 0 : 100000000), 1);
        CHECK(!play.armed && !play.dx && !play.mouseButtons && padAtRest(&pad));
        h[0].menu = 0;
        now += 200000000;
        frame();
        CHECK(!play.armed && !play.dx && !play.mouseButtons && padAtRest(&pad));
        h[0].trigger = 0;
        frame();
        CHECK(!play.armed);
        h[1].stickX = 0;
        yaw += 50;
        frame();
        CHECK(play.armed && padAtRest(&pad) && !play.dx);
        h[0].trigger = .06f;
        h[1].stickX = .5f;
        yaw -= 1;
        frame();
        CHECK(play.dx == 16 && play.mouseButtons);
    }
    yaw += 80;
    frame();
    CHECK(!play.armed && !play.dx && !play.mouseButtons && padAtRest(&pad));
    PadChord c;
    padChordReset(&c, padChordParts(PAD_SHORTCUT_TRIGGERS_GRIPS));
    h[0] = h[1] = (PadHand){0};
    padChordThresholds(&c,h,h+1,now,.05f,.13f);
    h[0].trigger = .06f;
    CHECK(padChordThresholds(&c,h,h+1,now+1,.05f,.13f)==PAD_CHORD_FORMING);
    CHECK(padChordSeen(&c,PAD_PART_LT,.06f)==0);
}

static void settings(void) {
    int v[PAD_FIELDS] = {0};
    v[PAD_ZONE_L] = 12;
    v[PAD_CURVE_L] = PAD_CURVE_FAST;
    v[PAD_THRESHOLD_L] = 21;
    v[PAD_THRESHOLD_R] = 78;
    v[PAD_VIBRATION_R] = 60;
    v[PAD_GYRO] = PAD_GYRO_ALWAYS;
    v[PAD_MOUSE] = 1;
    v[PAD_SPEED] = 2400;
    padConfigure(&p, v, .09f);
    CHECK_NEAR(p.zone[0], .12, 1e-6);
    CHECK_NEAR(p.zone[1], .09, 1e-6);
    CHECK(p.curve[0] == PAD_CURVE_FAST && p.curve[1] == 0);
    CHECK_NEAR(p.threshold[0], .21, 1e-6);
    CHECK_NEAR(p.threshold[1], .78, 1e-6);
    CHECK_NEAR(p.vibration[1], .6, 1e-6);
    CHECK(!p.vibration[0] && p.gyro == PAD_GYRO_ALWAYS && p.mouse == 1 && p.speed == 2400);

    reset();
    p.mouse = 1;
    p.zone[0] = .4f;
    h[0].stickY = .401f;
    int total = 0;
    for (int i = 0; i < 100; i++) {
        frame();
        total += play.dy;
        CHECK(padAtRest(&pad));
    }
    CHECK(total == -2);
    h[0].stickX = h[0].stickY = 1;
    frame();
    CHECK(hypotf(play.dx, play.dy) <= 13 && padAtRest(&pad));

    reset();
    p.gyro = PAD_GYRO_ALWAYS;
    aim.hand = 0;
    frame();
    yaw -= 2;
    frame();
    CHECK(play.dx == 20);
    step(2, now+=10000000, 1);
    CHECK(!play.armed && !play.dx);
    step(2, now+=10000000, 1);
    yaw += 2;
    step(2, now+=10000000, 1);
    CHECK(play.armed && !play.dx);
    step(3, now+=10000000, 1);
    CHECK(!play.armed && !play.dx);
    yaw += 140;
    frame();
    CHECK(play.armed && !play.dx);
    aim.hand = 1;
}

int main(void) {
    settings();
    mapping();
    menu();
    curves();
    guards();
    return checksDone("pad profile");
}

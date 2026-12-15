#include "check.h"
#include "xr_desktop.h"
#include <stdlib.h>
#include <string.h>

static XrPosef rayTo(Vec3 p) {
    Vec3 z = vecNorm((Vec3){-p.x, -p.y, -p.z});
    Vec3 x = vecNorm(vecCross((Vec3){0, 1, 0}, z));
    return (XrPosef){.orientation = quatFromBasis(x, vecCross(z, x), z)};
}

static void partitions(void) {
    CHECK(desktopCount(0) == 1 && desktopCount(5) == 1);
    const int widths[] = {1280, 1920, 2560, 3440, 3840, 4097, 5120, 7680};
    for (int slot = 1; slot <= DESKTOP_SLOTS; slot++) {
        Desktop d = {.slot = slot};
        DesktopLayout* layout = &d.layouts[slot - 1];
        int count = desktopCount(slot);
        CHECK(count == (slot % 2 ? 2 : 3));
        for (int cylinders = 0; cylinders <= 1; cylinders++) {
            desktopReset(layout, slot, cylinders);
            for (int w = 0; w < sizeof(widths)/sizeof(widths[0]); w++) {
                int width = widths[w], end = 0;
                float aspect = 1440.0f / width;
                float previous = 0;
                for (int i = 0; i < count; i++) {
                    DesktopRegion r = desktopRegion(&d, i, width, aspect, cylinders);
                    CHECK(r.index == i && r.x == end && r.pixels > 0);
                    CHECK_NEAR(desktopU(r, width, 0), previous, 1e-7);
                    if (slot == 4 && i == 1) CHECK(abs(2 * r.pixels - width) <= 1);
                    end += r.pixels;
                    previous = desktopU(r, width, 1);
                    DesktopScreen s = r.screen;
                    CHECK(s.width >= SCREEN_MIN_WIDTH && s.width <= SCREEN_MAX_WIDTH);
                    CHECK_NEAR(r.height/s.width, 1440.0f/r.pixels, 1e-6);
                    CHECK(r.curved == (slot >= 3 && cylinders));
                    for (int j = 0; j <= 10; j++) {
                        float u = 0.001f + 0.0998f * j, v = 0.9f - j * 0.08f;
                        Vec3 point = screenPoint(u, v, s.pose, s.width, r.height, s.radius, r.curved);
                        DesktopRegion hit = {0};
                        float a = -1, b = -1;
                        CHECK(desktopHit(&d, width, aspect, cylinders, rayTo(point), &hit, &a, &b));
                        CHECK(hit.index == i);
                        CHECK_NEAR(desktopU(hit, width, a), (r.x + u*r.pixels)/width, 1e-5);
                        CHECK_NEAR(b, v, 1e-5);
                    }
                }
                CHECK(end == width);
                CHECK_NEAR(previous, 1, 1e-7);
            }
        }
    }
}

static void overlapAndGaps(void) {
    Desktop d = {.slot = 2};
    DesktopLayout* layout = &d.layouts[1];
    desktopReset(layout, d.slot, 1);
    layout->screens[0] = layout->screens[2] = layout->screens[1];
    DesktopRegion hit;
    float u, v;
    for (int i = 0; i < 3; i++) {
        layout->selected = i;
        int mask = 0;
        for (int j = 0; j < 3; j++) mask |= 1 << desktopIndex(&d, j);
        CHECK(mask == 7);
        CHECK(desktopHit(&d, 3440, .42f, 1, rayTo((Vec3){0,0,-1}), &hit, &u, &v));
        CHECK(hit.index == i);
        CHECK_NEAR(desktopU(hit, 3440, u), (i + .5f)/3, .0003f);
        CHECK(!desktopHit(&d, 3440, .42f, 1, rayTo((Vec3){1,0,-1}), &hit, &u, &v));
    }
    layout->screens[1].pose.position.x = 3;
    layout->screens[1].width = 2;
    layout->screens[1].curve = 0.7f;
    layout->screens[1].radius = 4;
    DesktopRegion r = desktopRegion(&d, 1, 5120, .25f, 1);
    Vec3 point = screenPoint(.37f, .42f, r.screen.pose, 2, r.height, 4, 1);
    CHECK(desktopHit(&d, 5120, .25f, 1, rayTo(point), &hit, &u, &v));
    CHECK(hit.index == 1 && hit.curved);
    CHECK_NEAR(u, .37f, 1e-5);
    CHECK_NEAR(v, .42f, 1e-5);
    CHECK(!desktopRegion(&d, 1, 5120, .25f, 0).curved);
    CHECK(!desktopRegion(&d, 0, 5120, .25f, 1).curved);
    desktopRecentre(layout, 2);
    CHECK_NEAR(layout->screens[0].pose.position.x * 2 + layout->screens[1].pose.position.x, 0, 1e-5);
    CHECK_NEAR(layout->screens[1].curve, .7f, 1e-6);
    CHECK_NEAR(layout->screens[1].width, 2, 1e-6);
}

static void storage(void) {
    float saved[DESKTOP_VALUES] = {0};
    DesktopLayout layout, restored;
    desktopReset(&layout, 4, 1);
    layout.screens[1].width = 3;
    layout.screens[1].radius = 7;
    layout.screens[1].curve = .35f;
    layout.screens[1].pose.position.y = .5f;
    desktopSave(&layout, 4, saved);
    desktopLoad(&restored, 4, 1, saved);
    float back[DESKTOP_VALUES];
    desktopSave(&restored, 4, back);
    for (int i = 0; i < DESKTOP_VALUES; i++) CHECK_NEAR(saved[i], back[i], 1e-6);
    for (int j = 0; j < POSE_VALUES; j++) {
        float bad[DESKTOP_VALUES];
        memcpy(bad, saved, sizeof(bad));
        bad[j + POSE_VALUES] = NAN;
        desktopLoad(&restored, 4, 1, bad);
        CHECK(restored.screens[1].width != 3);
        CHECK(restored.screens[0].width == layout.screens[0].width);
    }
    saved[7] = 0;
    saved[POSE_VALUES + 6] = 0;
    saved[2 * POSE_VALUES + 8] = -1;
    desktopLoad(&restored, 4, 1, saved);
    CHECK(restored.screens[0].width > 0 && restored.screens[1].width != 3 && restored.screens[2].radius > 0);
}

int main(void) {
    partitions();
    overlapAndGaps();
    storage();
    return checksDone("desktop");
}

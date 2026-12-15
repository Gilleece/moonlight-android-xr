// Every view samples the same decoded image. Keep the pixel cuts, hit
// testing and compositor order together so even odd widths agree exactly.
#include "xr_desktop.h"
#include <string.h>

int desktopCount(int slot) {
    return slot < 1 || slot > DESKTOP_SLOTS ? 1 : 2 + (slot - 1) % 2;
}

static int edge(int slot, int i, int width) {
    int count = desktopCount(slot);
    // Gaming leaves the centre half intact, with a quarter on either side.
    if (slot == 4 && (i == 1 || i == 2)) return (2 * i - 1) * width / 4;
    return i * width / count;
}

void desktopReset(DesktopLayout* layout, int slot, int cylinders) {
    memset(layout, 0, sizeof(*layout));
    int count = desktopCount(slot);
    layout->selected = count == 3 ? 1 : 0;
    // Arrange adjacent arcs around the seat. A runtime without cylinders
    // gets tangent panels whose projected edges meet at the same angles.
    float distance = 2.2f;
    float span = count == 3 ? 1.86f : 1.48f;
    for (int i = 0; i < count; i++) {
        DesktopScreen* s = &layout->screens[i];
        float left = span * (edge(slot, i, 12) / 12.0f - 0.5f);
        float right = span * (edge(slot, i + 1, 12) / 12.0f - 0.5f);
        float yaw = -(left + right) * 0.5f;
        s->pose.orientation = axisAngleQuat((Vec3){0, 1, 0}, yaw);
        s->pose.position = (XrVector3f){-distance * sinf(yaw), 0, -distance * cosf(yaw)};
        s->radius = distance;
        s->curve = cylinders && slot >= 3 ? 1 : 0;
        s->width = distance * (s->curve ? right - left : 2 * tanf((right - left) * 0.5f));
    }
}

void desktopLoad(DesktopLayout* layout, int slot, int cylinders, const float* values) {
    desktopReset(layout, slot, cylinders);
    for (int i = 0; i < desktopCount(slot); i++) {
        const float* p = values + i * POSE_VALUES;
        int valid = 1;
        for (int j = 0; j < POSE_VALUES; j++) valid &= isfinite(p[j]) && fabsf(p[j]) <= 1000;
        if (!valid || p[7] < SCREEN_MIN_WIDTH || p[7] > SCREEN_MAX_WIDTH ||
                p[8] < 0.01f || p[9] < 0 || p[9] > 1) continue;
        float norm = p[3]*p[3] + p[4]*p[4] + p[5]*p[5] + p[6]*p[6];
        if (norm < 0.99f || norm > 1.01f) continue;
        DesktopScreen* s = &layout->screens[i];
        s->pose.position = (XrVector3f){p[0], p[1], p[2]};
        s->pose.orientation = quatNorm((XrQuaternionf){p[3], p[4], p[5], p[6]});
        s->width = p[7];
        s->radius = p[8];
        s->curve = p[9];
    }
}

void desktopSave(const DesktopLayout* layout, int slot, float* values) {
    for (int i = 0; i < desktopCount(slot); i++) {
        const DesktopScreen* s = &layout->screens[i];
        XrVector3f v = s->pose.position;
        XrQuaternionf q = s->pose.orientation;
        float p[POSE_VALUES] = {v.x, v.y, v.z, q.x, q.y, q.z, q.w, s->width, s->radius, s->curve};
        memcpy(values + i * POSE_VALUES, p, sizeof(p));
    }
}

DesktopRegion desktopRegion(const Desktop* d, int i, int width, float aspect, int cylinders) {
    DesktopRegion r = {0};
    r.screen = d->layouts[d->slot - 1].screens[i];
    r.index = i;
    r.x = edge(d->slot, i, width);
    r.pixels = edge(d->slot, i + 1, width) - r.x;
    r.height = r.screen.width * aspect * width / r.pixels;
    r.curved = cylinders && r.screen.curve > 0.01f;
    return r;
}

// The selected screen goes up last. Rays test the identical stack front to
// back, including when two independently placed screens overlap.
int desktopIndex(const Desktop* d, int layer) {
    int selected = d->layouts[d->slot - 1].selected;
    if (layer == desktopCount(d->slot) - 1) return selected;
    return layer < selected ? layer : layer + 1;
}

float desktopU(DesktopRegion r, int width, float u) {
    return (r.x + r.pixels * fminf(1, fmaxf(0, u))) / width;
}

int desktopHit(const Desktop* d, int width, float aspect, int cylinders, XrPosef aim,
               DesktopRegion* region, float* u, float* v) {
    for (int layer = desktopCount(d->slot) - 1; layer >= 0; layer--) {
        DesktopRegion r = desktopRegion(d, desktopIndex(d, layer), width, aspect, cylinders);
        DesktopScreen s = r.screen;
        if (screenProject(aim, s.pose, s.width, r.height, s.radius, r.curved, u, v)
                && *u >= 0 && *u <= 1 && *v >= 0 && *v <= 1) {
            *region = r;
            return 1;
        }
    }
    return 0;
}

// Bring the whole arrangement back in one turn, preserving the gaps.
void desktopRecentre(DesktopLayout* layout, int slot) {
    float x = 0, z = 0;
    for (int i = 0; i < desktopCount(slot); i++) {
        x += layout->screens[i].pose.position.x;
        z += layout->screens[i].pose.position.z;
    }
    if (x*x + z*z < 1e-6f) return;
    XrQuaternionf turn = axisAngleQuat((Vec3){0, 1, 0}, atan2f(x, -z));
    for (int i = 0; i < desktopCount(slot); i++) {
        XrPosef* p = &layout->screens[i].pose;
        Vec3 v = quatRotate(turn, (Vec3){p->position.x, p->position.y, p->position.z});
        p->position = (XrVector3f){v.x, v.y, v.z};
        p->orientation = quatNorm(quatMul(turn, p->orientation));
    }
}

#ifndef XR_DESKTOP_H
#define XR_DESKTOP_H

#include "xr_math.h"
#include "xr_shared.h"

#define SCREEN_MIN_WIDTH 0.8f
#define SCREEN_MAX_WIDTH 8.0f

typedef struct {
    XrPosef pose;
    float width, radius, curve;
} DesktopScreen;

typedef struct {
    DesktopScreen screens[DESKTOP_MAX];
    int selected;
} DesktopLayout;

typedef struct {
    DesktopLayout layouts[DESKTOP_SLOTS];
    DesktopScreen single;
    int slot, last[2], dirty, singleValid, stereo;
} Desktop;

typedef struct {
    DesktopScreen screen;
    int index, x, pixels, curved;
    float height;
} DesktopRegion;

int desktopCount(int slot);
void desktopReset(DesktopLayout* layout, int slot, int cylinders);
void desktopLoad(DesktopLayout* layout, int slot, int cylinders, const float* values);
void desktopSave(const DesktopLayout* layout, int slot, float* values);
DesktopRegion desktopRegion(const Desktop* desktop, int index, int width, float aspect, int cylinders);
int desktopIndex(const Desktop* desktop, int layer);
float desktopU(DesktopRegion region, int width, float u);
int desktopHit(const Desktop* desktop, int width, float aspect, int cylinders, XrPosef aim,
               DesktopRegion* region, float* u, float* v);
void desktopRecentre(DesktopLayout* layout, int slot);

#endif

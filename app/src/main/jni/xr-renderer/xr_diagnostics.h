#ifndef XR_DIAGNOSTICS_H
#define XR_DIAGNOSTICS_H
#include <stdint.h>
#include "xr_shared.h"

typedef struct {
    int available, open, ready, mask, hover, returning;
    int source, armed, pressed, neutral;
    int64_t menuSince;
} Diagnostics;

static inline int diagnosticTarget(float u, float v) {
    float x = u * COG_TEX_W, y = v * COG_TEX_H;
    if (!(x >= DIAG_X && x < COG_TEX_W - DIAG_X)) return 0;
    if (y >= DIAG_TOP && y < DIAG_TOP + DIAG_H) {
        return 1 + (int)((x - DIAG_X) / DIAG_TAB_W);
    }
    if (y >= DIAG_BOTTOM && y < DIAG_BOTTOM + DIAG_H) {
        return DIAG_PREV + (int)((x - DIAG_X) / DIAG_BUTTON_W);
    }
    return 0;
}

// A neutral sample, press and release on the same visible control with
// the same source. A tracking gap, drag out or second hand cancels.
static inline int diagnosticPress(Diagnostics* d, int source, int target, int down) {
    d->hover = target && (d->mask & (1 << target)) ? target : 0;
    if (!source || source != d->source) {
        d->source = source;
        d->armed = !d->pressed && source && (d->neutral & (1 << source));
        d->pressed = 0;
    }
    if (!down) {
        int action = d->pressed == d->hover ? d->pressed : 0;
        d->pressed = 0;
        d->armed = source != 0;
        return action;
    }
    if (d->armed) d->pressed = d->hover;
    d->armed = 0;
    if (d->pressed != d->hover) d->pressed = 0;
    return 0;
}

static inline int diagnosticHold(Diagnostics* d, int menuOnly, int64_t now) {
    if (!menuOnly) d->menuSince = 0;
    else if (!d->menuSince) d->menuSince = now;
    return menuOnly && now - d->menuSince >= 800000000LL;
}
#endif

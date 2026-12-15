#ifndef XR_DECK_H
#define XR_DECK_H
#include "xr_math.h"
#include "xr_shared.h"

typedef struct {
    int source, target, neutral;
} DeckPress;

typedef struct {
    int open, count, holdMask, mount, attached;
    // x, y, width, height, action. Installed together with the visible pixels.
    int rects[DECK_TARGETS * DECK_STRIDE];
    DeckPress press;
    XrPosef floating;
    float width;
    int wristValid[2], pinchValid[2], blocked;
    XrVector3f wrist[2];
} Deck;

static inline int deckHit(const Deck* deck, float u, float v) {
    float x = u * COG_TEX_W, y = v * COG_TEX_H;
    for (int i = 0; i < deck->count; i++) {
        const int* r = deck->rects + i * DECK_STRIDE;
        if (x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3]) return i + 1;
    }
    return 0;
}

// A down edge belongs to one tracked ray on one visible control. Loss of
// either invalidates the entire gesture, including the release of a tap.
static inline int deckStep(DeckPress* p, int source, int target, int down, int neutral) {
    int action = 0;
    if (p->target) {
        if (p->source != source || p->target != target) p->target = 0;
        else if (!down) {
            action = target;
            p->target = 0;
        }
    } else if (source && down && (p->neutral & (1 << source))) {
        p->target = target;
        p->source = source;
    }
    p->neutral = down ? 0 : neutral;
    return action;
}

static inline int deckHeld(const Deck* deck) {
    if (!deck->press.target) return 0;
    int id = deck->rects[(deck->press.target - 1) * DECK_STRIDE + 4];
    return id > 0 && id <= DECK_SLOTS && (deck->holdMask & (1 << id)) ? id : 0;
}

// Keep the sheet upright, facing the viewer, with its bottom above the wrist.
// Too close, behind the viewer or inaccessible with the other hand → float.
static inline int deckPose(XrPosef head, XrVector3f wrist, XrPosef* pose, float* width) {
    XrVector3f p = poseInFrame(head, (XrPosef){.position = wrist, .orientation.w = 1}).position;
    if (!(p.z < -.20f && p.z > -1.1f && fabsf(p.x) < -p.z * 1.2f && fabsf(p.y) < -p.z * 1.4f)) return 0;
    *width = fminf(.32f, fmaxf(.18f, -.57f * p.z));
    pose->position = wrist;
    pose->position.y += *width * .48f;
    pose->orientation = head.orientation;
    *pose = orbitPanel(*pose, head.position, (XrQuaternionf){.w = 1});
    return 1;
}
#endif

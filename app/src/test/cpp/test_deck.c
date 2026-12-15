#include "check.h"
#include "xr_deck.h"

int main(void) {
    Deck d = {.count = 2, .rects = {20,99,236,136,1, 266,99,236,136,DECK_CLOSE},
              .holdMask = 1 << 1};
    for (int y = 0; y < COG_TEX_H; y += 5) {
        for (int x = 0; x < COG_TEX_W; x += 3) {
            int hit = deckHit(&d, (x + .5f) / COG_TEX_W, (y + .5f) / COG_TEX_H);
            int expected = y < 99 || y >= 235 ? 0 : x >= 20 && x < 256 ? 1 : x >= 266 && x < 502 ? 2 : 0;
            CHECK(hit == expected);
        }
    }
    CHECK(!deckHit(&d, NAN, .2f));
    CHECK(!deckHit(&d, .2f, INFINITY));
    for (int h = 1; h <= 4; h++) {
        DeckPress* p = &d.press;
        *p = (DeckPress){0};
        int neutral = 1 << h;
        CHECK(!deckStep(p, h, 1, 1, 0)); // held on entry
        CHECK(!deckHeld(&d));
        CHECK(!deckStep(p, h, 1, 0, neutral));
        for (int i = 0; i < 50; i++) {
            CHECK(!deckStep(p, h, 1, 1, 0));
            CHECK(deckHeld(&d) == 1);
        }
        CHECK(deckStep(p, h, 1, 0, neutral) == 1);
        CHECK(!deckHeld(&d));
        CHECK(!deckStep(p, h, 1, 0, neutral));
        // Leaving the tile, losing tracking, dragging in from a gap,
        // or swapping hand / gaze without a release cancels the press.
        for (int cancel = 0; cancel < 4; cancel++) {
            CHECK(!deckStep(p, h, cancel == 2 ? 0 : 1, 1, 0));
            CHECK(!deckStep(p, cancel == 1 ? 0 : cancel == 3 ? h%4+1 : h,
                    cancel ? 1 : 2, 1, 0));
            CHECK(!deckHeld(&d));
            CHECK(!deckStep(p, h, 1, 1, 0));
            CHECK(!deckHeld(&d));
            CHECK(!deckStep(p, h, 1, 0, neutral));
        }
        CHECK(!deckStep(p, h, 2, 1, 0));
        CHECK(!deckHeld(&d));
        CHECK(deckStep(p, h, 2, 0, neutral) == 2);
    }
    XrPosef head = {.orientation.w = 1}, pose;
    float width;
    for (int sign = -1; sign <= 1; sign += 2) {
        XrVector3f wrist = {.x = sign * .22f, .y = -.2f, .z = -.5f};
        CHECK(deckPose(head, wrist, &pose, &width));
        CHECK_NEAR(width, .285, 1e-5);
        CHECK(pose.position.y > wrist.y);
        XrPosef view = poseInFrame(pose, head);
        CHECK_NEAR(view.position.x, 0, 1e-5);
        CHECK_NEAR(view.position.y, 0, 1e-5);
        CHECK(view.position.z > 0);
    }
    CHECK(!deckPose(head, (XrVector3f){.z = .1f}, &pose, &width));
    CHECK(!deckPose(head, (XrVector3f){.z = -.1f}, &pose, &width));
    CHECK(!deckPose(head, (XrVector3f){.z = NAN}, &pose, &width));
    return checksDone("deck");
}

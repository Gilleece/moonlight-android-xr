#include "check.h"
#include "xr_diagnostics.h"

int main(void) {
    for (int y = 0; y < COG_TEX_H; y += 8) {
        for (int x = 0; x < COG_TEX_W; x += 8) {
            int id = diagnosticTarget((x + .5f) / COG_TEX_W, (y + .5f) / COG_TEX_H);
            int expected = 0;
            if (x >= 16 && x < 752) {
                if (y >= 16 && y < 84) expected = 1 + (x - 16) / 128;
                if (y >= 556 && y < 624) expected = 7 + (x - 16) / 184;
            }
            CHECK(id == expected);
        }
    }
    CHECK(!diagnosticTarget(NAN, .1f));
    Diagnostics d = {.mask = (1 << DIAG_COPY) | (1 << DIAG_CLEAR)};
    CHECK(!diagnosticPress(&d, 1, DIAG_COPY, 1));
    CHECK(!diagnosticPress(&d, 1, DIAG_COPY, 0));
    for (int h = 1; h <= 3; h++) {
        CHECK(!diagnosticPress(&d, h, DIAG_COPY, 0));
        CHECK(!diagnosticPress(&d, h, DIAG_COPY, 1));
        CHECK(diagnosticPress(&d, h, DIAG_COPY, 0) == DIAG_COPY);
        CHECK(!diagnosticPress(&d, h, DIAG_COPY, 1));
        CHECK(!diagnosticPress(&d, h, DIAG_CLEAR, 1));
        CHECK(!diagnosticPress(&d, h, DIAG_COPY, 0));
        CHECK(!diagnosticPress(&d, h, DIAG_CLEAR, 1));
        CHECK(!diagnosticPress(&d, 0, 0, 0));
        CHECK(!diagnosticPress(&d, h, DIAG_CLEAR, 0));
        CHECK(!diagnosticPress(&d, h, DIAG_CLEAR, 1));
        CHECK(!diagnosticPress(&d, h % 3 + 1, DIAG_CLEAR, 0));
        CHECK(!diagnosticPress(&d, h, DIAG_PREV, 0));
        CHECK(!diagnosticPress(&d, h, DIAG_PREV, 1));
        CHECK(!diagnosticPress(&d, h, DIAG_PREV, 0));
    }
    // Both rays were on the panel with triggers up. The second hand
    // need not wake the beam with a throwaway click.
    diagnosticPress(&d, 1, DIAG_COPY, 0);
    d.neutral = (1 << 1) | (1 << 2);
    CHECK(!diagnosticPress(&d, 2, DIAG_COPY, 1));
    CHECK(diagnosticPress(&d, 2, DIAG_COPY, 0) == DIAG_COPY);
    CHECK(!diagnosticHold(&d, 1, 100));
    CHECK(!diagnosticHold(&d, 1, 800000099));
    CHECK(!diagnosticHold(&d, 0, 800000100));
    CHECK(!diagnosticHold(&d, 1, 800000101));
    CHECK(diagnosticHold(&d, 1, 1600000101));
    return checksDone("diagnostics");
}

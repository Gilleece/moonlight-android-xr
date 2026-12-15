#ifndef MOONLIGHT_RTP_GAPS_H
#define MOONLIGHT_RTP_GAPS_H

#include <stdint.h>

// Count holes in the video RTP sequence space, including parity packets.
// Allow reordering up to 63 positions behind the newest packet. A bit is
// set for each sequence number already seen, so duplicates cannot heal gaps.
typedef struct {
    uint64_t seen;
    uint32_t expected;
    uint32_t missing;
    uint16_t newest;
} RtpGaps;

static inline void observeRtp(RtpGaps* s, uint16_t seq) {
    if (!s->expected) {
        s->expected = 1;
        s->newest = seq;
        s->seen = 1;
        return;
    }
    int delta = (int16_t)(seq - s->newest);
    if (delta > 0) {
        s->seen = delta >= 64 ? 1 : (s->seen << delta) | 1;
        s->expected += delta;
        s->missing += delta - 1;
        s->newest = seq;
    } else if (delta > -64 && (uint32_t)-delta < s->expected) {
        uint64_t bit = UINT64_C(1) << -delta;
        if (!(s->seen & bit)) {
            s->seen |= bit;
            s->missing--;
        }
    }
}
#endif

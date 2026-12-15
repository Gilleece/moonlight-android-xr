#include "check.h"
#include "../../main/jni/moonlight-core/rtp_gaps.h"

int main(void) {
    RtpGaps s = {0};
    observeRtp(&s, 65534);
    observeRtp(&s, 65533);
    CHECK(s.expected == 1 && !s.missing);
    observeRtp(&s, 1);
    CHECK(s.expected == 4 && s.missing == 2);
    observeRtp(&s, 65535);
    observeRtp(&s, 65535);
    CHECK(s.missing == 1);
    observeRtp(&s, 0);
    CHECK(!s.missing);
    observeRtp(&s, 101);
    CHECK(s.expected == 104 && s.missing == 99);
    observeRtp(&s, 37);
    CHECK(s.missing == 99);
    observeRtp(&s, 38);
    CHECK(s.missing == 98);
    for (int i = 102; i <= 200000; i++) observeRtp(&s, i);
    CHECK(s.expected == 200003 && s.missing == 98);
    return checksDone("RTP video gaps");
}

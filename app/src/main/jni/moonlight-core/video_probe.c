#include <Limelight-internal.h>
#include <jni.h>
#include <stdatomic.h>
#include "rtp_gaps.h"

// Only the receive thread touches the counter while the stream is running.
// Begin/end are called under exclusive connection ownership outside its lifetime.
static RtpGaps gaps;
static bool enabled;
static _Atomic uint64_t snapshot;

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_enableVideoProbe(JNIEnv* env, jclass clazz, jboolean enable) {
    gaps = (RtpGaps){0};
    atomic_store(&snapshot, 0);
    enabled = enable;
}

JNIEXPORT jlong JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_getVideoPackets(JNIEnv* env, jclass clazz) {
    return atomic_load_explicit(&snapshot, memory_order_relaxed);
}

uint32_t __real_RtpvGetCurrentFrameNumber(PRTP_VIDEO_QUEUE);

// VideoStream.c skips decryption of late parity for already complete frames.
// During measurement let those packets through authentication too. The queue
// still rejects obsolete frames, but their sequence numbers are now visible.
uint32_t __wrap_RtpvGetCurrentFrameNumber(PRTP_VIDEO_QUEUE queue) {
    return enabled ? 0 : __real_RtpvGetCurrentFrameNumber(queue);
}

int __real_RtpvAddPacket(PRTP_VIDEO_QUEUE, PRTP_PACKET, int, PRTPV_QUEUE_ENTRY);

// Observe decrypted packets before recovery without modifying moonlight-common-c.
// Its video stats currently populate block totals but no loss counters.
int __wrap_RtpvAddPacket(PRTP_VIDEO_QUEUE queue, PRTP_PACKET packet, int length, PRTPV_QUEUE_ENTRY entry) {
    if (enabled) {
        observeRtp(&gaps, packet->sequenceNumber);
        atomic_store_explicit(&snapshot, ((uint64_t)gaps.expected << 32) | gaps.missing, memory_order_relaxed);
    }
    return __real_RtpvAddPacket(queue, packet, length, entry);
}

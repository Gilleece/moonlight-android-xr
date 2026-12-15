#pragma once

#include <stdint.h>

// All stream sockets in the bundled common library (including ENet) are
// created synchronously inside LiStartConnection. The sockets keep their
// network marks when handed to the receive threads. Do not redirect STUN,
// port tests or unrelated work on other threads.
void streamNetwork(uint64_t handle);

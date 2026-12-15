#include "check.h"
#include "stream_network.h"

#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <pthread.h>
#include <string.h>
#include <unistd.h>

extern int __wrap_socket(int, int, int);
extern int __wrap_resolveHostName(const char *, int, int, struct sockaddr_storage *, socklen_t *);
static int binds, lastFd;
static uint64_t lastNetwork;
static const uint64_t handle = 0x123456789ABCDEF0ULL;

int __real_socket(int family, int type, int protocol) {
    return socket(family, type, protocol);
}

int __real_resolveHostName(const char *host, int family, int port, struct sockaddr_storage *out, socklen_t *len) {
    return 77;
}

static int mark(uint64_t n, int fd) {
    binds++;
    lastNetwork = n;
    lastFd = fd;
    if (n == handle) return 0;
    errno = ENETDOWN;
    return -1;
}

int (*bindSocket)(uint64_t, int) = mark;

static void *ordinary(void *unused) {
    int fd = __wrap_socket(AF_INET, SOCK_DGRAM, 0);
    CHECK(fd >= 0);
    close(fd);
    CHECK(__wrap_resolveHostName("example.invalid", AF_UNSPEC, 0, NULL, NULL) == 77);
    return NULL;
}

int main(void) {
    streamNetwork(handle);
    struct sockaddr_storage addr;
    socklen_t size = 0;
    CHECK(!__wrap_resolveHostName("fe80::b%14", AF_UNSPEC, 48010, &addr, &size));
    CHECK(addr.ss_family == AF_INET6 && size == sizeof(struct sockaddr_in6));
    CHECK(((struct sockaddr_in6 *)&addr)->sin6_scope_id == 14);
    CHECK(((struct sockaddr_in6 *)&addr)->sin6_addr.s6_addr[15] == 11);
    CHECK(!__wrap_resolveHostName("fe80::b%42", AF_INET6, 0, &addr, &size));
    CHECK(((struct sockaddr_in6 *)&addr)->sin6_scope_id == 42);
    const char *bad[] = {"fe80::b", "fe80::b%", "fe80::b%0", "fe80::b%-2", "fe80::b%42abc",
                         "fe80::b%9999999999999999999999", "::1%2", "pc.local", "1.2.3.4%3", "fe80::b%usb0"};
    for (int i = 0; i < 10; ++i)
        CHECK(__wrap_resolveHostName(bad[i], AF_UNSPEC, 0, &addr, &size) != 0);
    CHECK(!__wrap_resolveHostName("192.168.4.50", AF_UNSPEC, 0, &addr, &size));
    CHECK(addr.ss_family == AF_INET && size == sizeof(struct sockaddr_in));
    for (int i = 0; i < 4; i++) {
        int fd = __wrap_socket(i & 1 ? AF_INET : AF_INET6, i & 2 ? SOCK_DGRAM : SOCK_STREAM, 0);
        CHECK(fd >= 0 && lastFd == fd && lastNetwork == handle);
        close(fd);
    }
    pthread_t thread;
    CHECK(!pthread_create(&thread, NULL, ordinary, NULL));
    pthread_join(thread, NULL);
    CHECK(binds == 4);
    streamNetwork(8);
    CHECK(__wrap_socket(AF_INET, SOCK_DGRAM, 0) == -1 && errno == ENETDOWN);
    CHECK(fcntl(lastFd, F_GETFD) == -1 && errno == EBADF);
    bindSocket = NULL;
    CHECK(__wrap_socket(AF_INET6, SOCK_STREAM, 0) == -1 && errno == ENOSYS);
    streamNetwork(0);
    ordinary(NULL);
    CHECK(binds == 5);
    return checksDone("stream network");
}

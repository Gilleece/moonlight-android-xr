#include "stream_network.h"

#include <arpa/inet.h>
#include <errno.h>
#include <netdb.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <dlfcn.h>
#include <pthread.h>

typedef int (*BindSocket)(uint64_t, int);
static BindSocket bindSocket;
static pthread_once_t once = PTHREAD_ONCE_INIT;

// android_setsocknetwork was added in API 23. Keep ordinary play on 21/22.
static void loadBinder(void) {
    void *lib = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    if (lib) bindSocket = (BindSocket)dlsym(lib, "android_setsocknetwork");
}
#else
extern int (*bindSocket)(uint64_t, int);
#endif

static _Thread_local uint64_t network;

void streamNetwork(uint64_t handle) {
#ifdef __ANDROID__
    if (handle) pthread_once(&once, loadBinder);
#endif
    network = handle;
}

extern int __real_socket(int, int, int);

int __wrap_socket(int domain, int type, int protocol) {
    int fd = __real_socket(domain, type, protocol);
    if (fd < 0 || !network || (domain != AF_INET && domain != AF_INET6)) return fd;
    if (bindSocket && bindSocket(network, fd) == 0) return fd;
    int error = bindSocket ? errno : ENOSYS;
    close(fd);
    errno = error;
    return -1;
}

// AI_ADDRCONFIG can exclude an IPv6-only secondary interface. For a
// dedicated route we already have one numeric peer. Preserve its scope
// all the way into RemoteAddr, without asking the default resolver.
extern int __real_resolveHostName(const char *, int, int, struct sockaddr_storage *, socklen_t *);

int __wrap_resolveHostName(const char *host, int family, int port,
                           struct sockaddr_storage *out, socklen_t *len) {
    if (!network) return __real_resolveHostName(host, family, port, out, len);
    memset(out, 0, sizeof(*out));
    const char *zone = strchr(host, '%');
    if (zone) {
        char literal[INET6_ADDRSTRLEN];
        size_t n = zone - host;
        if (!n || n >= sizeof(literal) || !zone[1] || strspn(zone + 1, "0123456789") != strlen(zone + 1))
            return EAI_NONAME;
        unsigned long index = strtoul(zone + 1, NULL, 10);
        if (!index || index > INT32_MAX || family == AF_INET) return EAI_NONAME;
        memcpy(literal, host, n);
        literal[n] = 0;
        struct sockaddr_in6 *v6 = (struct sockaddr_in6 *)out;
        if (inet_pton(AF_INET6, literal, &v6->sin6_addr) != 1 ||
                !IN6_IS_ADDR_LINKLOCAL(&v6->sin6_addr)) return EAI_NONAME;
        v6->sin6_family = AF_INET6;
        v6->sin6_scope_id = (uint32_t)index;
        *len = sizeof(*v6);
    } else {
        struct sockaddr_in *v4 = (struct sockaddr_in *)out;
        if (family == AF_INET6 || inet_pton(AF_INET, host, &v4->sin_addr) != 1) return EAI_NONAME;
        v4->sin_family = AF_INET;
        *len = sizeof(*v4);
    }
    return 0;
}

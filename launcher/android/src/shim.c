/* What glibc has and bionic calls differently. Built without _GNU_SOURCE: strerror_r is the POSIX one then. */
#include <string.h>
#include <stddef.h>
int __xpg_strerror_r(int e, char *b, size_t n) { return strerror_r(e, b, n); }

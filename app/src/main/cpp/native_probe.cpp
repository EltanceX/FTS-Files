#include <jni.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <cerrno>
#include <cstdio>
#include <fstream>
#include <string>

namespace {

int CountMountEntries() {
    std::ifstream mountinfo("/proc/self/mountinfo");
    if (!mountinfo.is_open()) {
        return -1;
    }
    int count = 0;
    std::string line;
    while (std::getline(mountinfo, line)) {
        if (!line.empty()) {
            ++count;
        }
    }
    return count;
}

bool ProbeStatxAvailable() {
#ifdef __NR_statx
    struct stat st {};
    // Probe baseline fstat/stat plus syscall availability indicator.
    return stat("/", &st) == 0 || errno == EACCES;
#else
    return false;
#endif
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativeProbe_probeSummaryNative(
    JNIEnv* env,
    jobject /* this */) {
    const uid_t uid = getuid();
    const uid_t euid = geteuid();
    const pid_t pid = getpid();
    const int mounts = CountMountEntries();
    const bool statxReady = ProbeStatxAvailable();

    char buffer[256];
    std::snprintf(
        buffer,
        sizeof(buffer),
        "uid=%u euid=%u pid=%d mounts=%d statx=%s",
        static_cast<unsigned>(uid),
        static_cast<unsigned>(euid),
        static_cast<int>(pid),
        mounts,
        statxReady ? "yes" : "no"
    );
    return env->NewStringUTF(buffer);
}

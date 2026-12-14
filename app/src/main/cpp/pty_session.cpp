#include "pty_session.h"

#include <dirent.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <string>

namespace fts {
namespace {

constexpr int kStillRunning = -1000;

void closeExtraFdsInChild() {
    // Prefer /proc/self/fd so we don't miss high FDs or waste cycles up to RLIMIT_NOFILE.
    DIR* dir = ::opendir("/proc/self/fd");
    if (dir != nullptr) {
        const int dirFd = ::dirfd(dir);
        struct dirent* ent = nullptr;
        while ((ent = ::readdir(dir)) != nullptr) {
            char* endPtr = nullptr;
            const long fdVal = std::strtol(ent->d_name, &endPtr, 10);
            if (endPtr == nullptr || *endPtr != '\0') continue;
            if (fdVal > STDERR_FILENO && fdVal != dirFd && fdVal <= 65535) {
                ::close(static_cast<int>(fdVal));
            }
        }
        ::closedir(dir);
        return;
    }
    for (int fd = 3; fd < 256; ++fd) {
        ::close(fd);
    }
}

std::string jstringToUtf8(JNIEnv* env, jstring input) {
    if (input == nullptr) return {};
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(input, chars);
    return out;
}

}  // namespace

PtySpawnResult spawnPtyProcess(
    const std::string& cwd,
    const std::string& shellPath,
    const std::string& termEnv,
    int cols,
    int rows
) {
    PtySpawnResult result{};

    int masterFd = ::posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (masterFd < 0) {
        masterFd = ::open("/dev/ptmx", O_RDWR | O_NOCTTY | O_CLOEXEC);
    }
    if (masterFd < 0) {
        result.errnoCode = errno;
        return result;
    }

    if (::grantpt(masterFd) != 0 || ::unlockpt(masterFd) != 0) {
        result.errnoCode = errno;
        ::close(masterFd);
        return result;
    }

    char slaveName[128] = {};
    if (::ptsname_r(masterFd, slaveName, sizeof(slaveName)) != 0) {
        result.errnoCode = errno;
        ::close(masterFd);
        return result;
    }

    const int safeCols = std::clamp(cols, 16, 400);
    const int safeRows = std::clamp(rows, 4, 200);
    struct winsize ws{};
    ws.ws_col = static_cast<unsigned short>(safeCols);
    ws.ws_row = static_cast<unsigned short>(safeRows);
    ws.ws_xpixel = 0;
    ws.ws_ypixel = 0;
    ::ioctl(masterFd, TIOCSWINSZ, &ws);

    const std::string targetShell = shellPath.empty() ? "/system/bin/sh" : shellPath;
    const std::string targetTerm = termEnv.empty() ? "xterm-256color" : termEnv;
    const std::string targetCwd = cwd.empty() ? "/" : cwd;

    const pid_t pid = ::fork();
    if (pid < 0) {
        result.errnoCode = errno;
        ::close(masterFd);
        return result;
    }

    if (pid == 0) {
        // Child process: detach into new session & controlling PTY.
        ::signal(SIGPIPE, SIG_DFL);
        ::signal(SIGINT, SIG_DFL);
        ::signal(SIGQUIT, SIG_DFL);
        ::signal(SIGTERM, SIG_DFL);
        ::signal(SIGTSTP, SIG_DFL);
        ::signal(SIGTTIN, SIG_DFL);
        ::signal(SIGTTOU, SIG_DFL);
        ::signal(SIGCHLD, SIG_DFL);

        ::setsid();

        const int slaveFd = ::open(slaveName, O_RDWR);
        if (slaveFd < 0) {
            ::_exit(126);
        }

        ::ioctl(slaveFd, TIOCSCTTY, 0);
        ::ioctl(slaveFd, TIOCSWINSZ, &ws);

        ::dup2(slaveFd, STDIN_FILENO);
        ::dup2(slaveFd, STDOUT_FILENO);
        ::dup2(slaveFd, STDERR_FILENO);

        ::close(masterFd);
        if (slaveFd > STDERR_FILENO) {
            ::close(slaveFd);
        }
        closeExtraFdsInChild();

        if (::chdir(targetCwd.c_str()) != 0) {
            if (::chdir("/storage/emulated/0") != 0) {
                (void)::chdir("/");
            }
        }

        char resolvedCwd[4096] = {};
        const char* activeCwd = ::getcwd(resolvedCwd, sizeof(resolvedCwd));
        if (activeCwd != nullptr && activeCwd[0] != '\0') {
            ::setenv("PWD", activeCwd, 1);
        }
        ::setenv("TERM", targetTerm.c_str(), 1);
        ::setenv("COLORTERM", "truecolor", 1);
        ::setenv("LANG", "C.UTF-8", 1);
        if (::getenv("HOME") == nullptr) {
            ::setenv("HOME", activeCwd != nullptr ? activeCwd : "/storage/emulated/0", 1);
        }
        if (::getenv("PATH") == nullptr) {
            ::setenv(
                "PATH",
                "/product/bin:/apex/com.android.runtime/bin:/apex/com.android.art/bin:"
                "/system_ext/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin:/vendor/xbin",
                1
            );
        }

        char* const argv[] = {
            const_cast<char*>(targetShell.c_str()),
            nullptr,
        };
        ::execv(targetShell.c_str(), argv);
        ::_exit(127);
    }

    result.masterFd = masterFd;
    result.childPid = static_cast<int>(pid);
    result.errnoCode = 0;
    return result;
}

int resizePtyMaster(int masterFd, int cols, int rows) {
    if (masterFd < 0) return -EBADF;
    struct winsize ws{};
    ws.ws_col = static_cast<unsigned short>(std::clamp(cols, 16, 400));
    ws.ws_row = static_cast<unsigned short>(std::clamp(rows, 4, 200));
    ws.ws_xpixel = 0;
    ws.ws_ypixel = 0;
    if (::ioctl(masterFd, TIOCSWINSZ, &ws) != 0) {
        return -errno;
    }
    return 0;
}

int waitPtyChildNoHang(int childPid) {
    if (childPid <= 0) return -1;
    int status = 0;
    const pid_t rc = ::waitpid(static_cast<pid_t>(childPid), &status, WNOHANG);
    if (rc == 0) return kStillRunning;
    if (rc < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return 0;
}

int terminatePtyChild(int childPid) {
    if (childPid <= 0) return 0;
    const pid_t pid = static_cast<pid_t>(childPid);
    ::kill(-pid, SIGHUP);
    ::kill(pid, SIGHUP);

    int status = 0;
    for (int i = 0; i < 6; ++i) {
        const pid_t rc = ::waitpid(pid, &status, WNOHANG);
        if (rc == pid || rc < 0) return 0;
        ::usleep(10000);
    }

    ::kill(-pid, SIGKILL);
    ::kill(pid, SIGKILL);
    (void)::waitpid(pid, &status, 0);
    return 0;
}

}  // namespace fts

extern "C" JNIEXPORT jintArray JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePtyBridge_nativeSpawnPty(
    JNIEnv* env,
    jobject /* thiz */,
    jstring cwd,
    jstring shellPath,
    jstring termEnv,
    jint cols,
    jint rows
) {
    const auto res = fts::spawnPtyProcess(
        fts::jstringToUtf8(env, cwd),
        fts::jstringToUtf8(env, shellPath),
        fts::jstringToUtf8(env, termEnv),
        static_cast<int>(cols),
        static_cast<int>(rows)
    );
    jintArray arr = env->NewIntArray(3);
    if (arr == nullptr) {
        if (res.masterFd >= 0) ::close(res.masterFd);
        if (res.childPid > 0) fts::terminatePtyChild(res.childPid);
        return nullptr;
    }
    const jint values[3] = {
        static_cast<jint>(res.masterFd),
        static_cast<jint>(res.childPid),
        static_cast<jint>(res.errnoCode),
    };
    env->SetIntArrayRegion(arr, 0, 3, values);
    return arr;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePtyBridge_nativeResizePty(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint masterFd,
    jint cols,
    jint rows
) {
    return static_cast<jint>(fts::resizePtyMaster(
        static_cast<int>(masterFd),
        static_cast<int>(cols),
        static_cast<int>(rows)
    ));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePtyBridge_nativeWaitProcessNoHang(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint childPid
) {
    return static_cast<jint>(fts::waitPtyChildNoHang(static_cast<int>(childPid)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePtyBridge_nativeTerminateProcess(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint childPid
) {
    return static_cast<jint>(fts::terminatePtyChild(static_cast<int>(childPid)));
}

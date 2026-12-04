#include "dir_watcher.h"

#include <jni.h>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/inotify.h>
#include <unistd.h>

#include <atomic>
#include <cerrno>
#include <cstdint>
#include <memory>
#include <mutex>
#include <unordered_map>

namespace fts {
namespace {

struct WatcherHandle {
    int inotifyFd = -1;
    int wakeFd = -1;
    int wd = -1;
    std::atomic<bool> closed{false};

    ~WatcherHandle() {
        if (inotifyFd >= 0) {
            if (wd >= 0) ::inotify_rm_watch(inotifyFd, wd);
            ::close(inotifyFd);
        }
        if (wakeFd >= 0) {
            ::close(wakeFd);
        }
    }
};

std::mutex gWatchersMutex;
std::unordered_map<std::int64_t, std::shared_ptr<WatcherHandle>> gWatchers;
std::atomic<std::int64_t> gNextWatcherId{1};

constexpr std::uint32_t kWatchMask =
    IN_CREATE | IN_DELETE | IN_MOVED_FROM | IN_MOVED_TO |
    IN_CLOSE_WRITE | IN_ATTRIB | IN_DELETE_SELF | IN_MOVE_SELF;

}  // namespace

std::int64_t createDirWatcher(const std::string& dirPath) {
    if (dirPath.empty()) return 0;

    int inotifyFd = ::inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
    if (inotifyFd < 0) return 0;

    int wakeFd = ::eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (wakeFd < 0) {
        ::close(inotifyFd);
        return 0;
    }

    int wd = ::inotify_add_watch(inotifyFd, dirPath.c_str(), kWatchMask);
    if (wd < 0) {
        ::close(wakeFd);
        ::close(inotifyFd);
        return 0;
    }

    auto handle = std::make_shared<WatcherHandle>();
    handle->inotifyFd = inotifyFd;
    handle->wakeFd = wakeFd;
    handle->wd = wd;

    const std::int64_t id = gNextWatcherId.fetch_add(1, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> lock(gWatchersMutex);
        gWatchers.emplace(id, std::move(handle));
    }
    return id;
}

int pollDirWatcher(std::int64_t handleId, int timeoutMs) {
    std::shared_ptr<WatcherHandle> handle;
    {
        std::lock_guard<std::mutex> lock(gWatchersMutex);
        auto it = gWatchers.find(handleId);
        if (it == gWatchers.end()) return -1;
        handle = it->second;
    }

    if (handle->closed.load(std::memory_order_acquire)) {
        return -1;
    }

    struct pollfd fds[2];
    fds[0].fd = handle->inotifyFd;
    fds[0].events = POLLIN;
    fds[0].revents = 0;
    fds[1].fd = handle->wakeFd;
    fds[1].events = POLLIN;
    fds[1].revents = 0;

    int rc = ::poll(fds, 2, timeoutMs);
    if (rc == 0) return 0;
    if (rc < 0) {
        return (errno == EINTR) ? 0 : -1;
    }

    if (handle->closed.load(std::memory_order_acquire) || (fds[1].revents & POLLIN) != 0) {
        return -1;
    }

    if ((fds[0].revents & POLLIN) != 0) {
        alignas(struct inotify_event) char buf[4096];
        bool selfRemoved = false;
        while (true) {
            const ssize_t len = ::read(handle->inotifyFd, buf, sizeof(buf));
            if (len <= 0) break;
            ssize_t offset = 0;
            while (offset < len) {
                const auto* ev = reinterpret_cast<const struct inotify_event*>(buf + offset);
                if ((ev->mask & (IN_DELETE_SELF | IN_MOVE_SELF | IN_UNMOUNT | IN_IGNORED)) != 0) {
                    selfRemoved = true;
                }
                offset += static_cast<ssize_t>(sizeof(struct inotify_event) + ev->len);
            }
        }
        return selfRemoved ? -2 : 1;
    }

    return 0;
}

void closeDirWatcher(std::int64_t handleId) {
    std::shared_ptr<WatcherHandle> handle;
    {
        std::lock_guard<std::mutex> lock(gWatchersMutex);
        auto it = gWatchers.find(handleId);
        if (it == gWatchers.end()) return;
        handle = std::move(it->second);
        gWatchers.erase(it);
    }
    handle->closed.store(true, std::memory_order_release);
    const std::uint64_t one = 1;
    [[maybe_unused]] const ssize_t ignored = ::write(handle->wakeFd, &one, sizeof(one));
}

}  // namespace fts

namespace {

std::string jstringToUtf8(JNIEnv* env, jstring input) {
    if (!input) return {};
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(input, chars);
    return out;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_createDirWatcherNative(
    JNIEnv* env,
    jobject /* this */,
    jstring dirPath) {
    return static_cast<jlong>(fts::createDirWatcher(jstringToUtf8(env, dirPath)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_pollDirWatcherNative(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong handleId,
    jint timeoutMs) {
    return static_cast<jint>(fts::pollDirWatcher(static_cast<std::int64_t>(handleId), static_cast<int>(timeoutMs)));
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_closeDirWatcherNative(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong handleId) {
    fts::closeDirWatcher(static_cast<std::int64_t>(handleId));
}

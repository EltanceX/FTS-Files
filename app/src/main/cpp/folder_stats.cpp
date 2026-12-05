#include "folder_stats.h"

#include <dirent.h>
#include <fcntl.h>
#include <jni.h>
#include <poll.h>
#include <sys/stat.h>
#include <unistd.h>

#include <chrono>
#include <cerrno>
#include <cstring>
#include <mutex>
#include <unordered_set>
#include <vector>

namespace fts {
namespace {

std::mutex gCancelMutex;
std::unordered_set<std::int64_t> gCancelledMeasureIds;

bool isMeasureCancelled(std::int64_t measureId) {
    if (measureId == 0) return false;
    std::lock_guard<std::mutex> lock(gCancelMutex);
    return gCancelledMeasureIds.find(measureId) != gCancelledMeasureIds.end();
}

void clearCancelledId(std::int64_t measureId) {
    if (measureId == 0) return;
    std::lock_guard<std::mutex> lock(gCancelMutex);
    gCancelledMeasureIds.erase(measureId);
}

struct DevInoKey {
    std::uint64_t dev;
    std::uint64_t ino;
    bool operator==(const DevInoKey& o) const noexcept {
        return dev == o.dev && ino == o.ino;
    }
};

struct DevInoHash {
    std::size_t operator()(const DevInoKey& k) const noexcept {
        const std::uint64_t h1 = std::hash<std::uint64_t>{}(k.dev);
        const std::uint64_t h2 = std::hash<std::uint64_t>{}(k.ino);
        return static_cast<std::size_t>(h1 ^ (h2 + 0x9e3779b97f4a7c15ULL + (h1 << 6) + (h1 >> 2)));
    }
};

struct alignas(8) Fts3Frame {
    std::uint32_t magic;
    std::uint32_t flags;
    std::int32_t errnoCode;
    std::int32_t reserved;
    std::int64_t logicalBytes;
    std::int64_t allocatedBytes;
    std::int64_t fileCount;
    std::int64_t dirCount;
    std::int64_t symlinkCount;
    std::int64_t errorCount;
};

static_assert(sizeof(Fts3Frame) == 64, "FTS3 frame must be exactly 64 bytes");

bool isPipeBroken(int fd) {
    if (fd < 0) return false;
    struct pollfd pfd{};
    pfd.fd = fd;
    pfd.events = POLLOUT;
    const int rc = ::poll(&pfd, 1, 0);
    if (rc < 0) return false;
    return (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) != 0;
}

bool emitFrame(int outFd, const FolderSizeSummary& summary) {
    if (outFd < 0) return true;
    if (isPipeBroken(outFd)) return false;

    Fts3Frame frame{};
    frame.magic = kFts3Magic;
    frame.flags = summary.flags;
    frame.errnoCode = summary.errnoCode;
    frame.reserved = 0;
    frame.logicalBytes = summary.logicalBytes;
    frame.allocatedBytes = summary.allocatedBytes;
    frame.fileCount = summary.fileCount;
    frame.dirCount = summary.dirCount;
    frame.symlinkCount = summary.symlinkCount;
    frame.errorCount = summary.errorCount;

    const auto* ptr = reinterpret_cast<const std::uint8_t*>(&frame);
    std::size_t remaining = sizeof(frame);
    while (remaining > 0) {
        if (isPipeBroken(outFd)) return false;
        const ssize_t written = ::write(outFd, ptr, remaining);
        if (written > 0) {
            ptr += written;
            remaining -= static_cast<std::size_t>(written);
        } else if (written < 0 && errno == EINTR) {
            continue;
        } else {
            return false;
        }
    }
    return true;
}

struct DirFrame {
    DIR* dir = nullptr;
    int fd = -1;
};

void closeDirStack(std::vector<DirFrame>& stack) {
    while (!stack.empty()) {
        DirFrame f = stack.back();
        stack.pop_back();
        if (f.dir != nullptr) {
            ::closedir(f.dir);
        } else if (f.fd >= 0) {
            ::close(f.fd);
        }
    }
}

}  // namespace

void cancelMeasureDirectory(std::int64_t measureId) {
    if (measureId == 0) return;
    std::lock_guard<std::mutex> lock(gCancelMutex);
    gCancelledMeasureIds.insert(measureId);
}

FolderSizeSummary measureDirectoryStream(
    const std::string& rootPath,
    std::int64_t measureId,
    int outFd
) {
    FolderSizeSummary summary{};

    struct stat rootSt{};
    if (::lstat(rootPath.c_str(), &rootSt) != 0) {
        summary.errnoCode = errno;
        summary.flags = kFts3FlagDone | kFts3FlagError;
        emitFrame(outFd, summary);
        clearCancelledId(measureId);
        return summary;
    }

    if (!S_ISDIR(rootSt.st_mode)) {
        if (S_ISLNK(rootSt.st_mode)) {
            summary.symlinkCount = 1;
        } else {
            summary.fileCount = 1;
        }
        summary.logicalBytes = rootSt.st_size >= 0 ? static_cast<std::int64_t>(rootSt.st_size) : 0;
        summary.allocatedBytes = rootSt.st_blocks >= 0 ? static_cast<std::int64_t>(rootSt.st_blocks) * 512LL : 0;
        summary.flags = kFts3FlagDone;
        emitFrame(outFd, summary);
        clearCancelledId(measureId);
        return summary;
    }

    const int rootFd = ::open(rootPath.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    if (rootFd < 0) {
        summary.errnoCode = errno;
        summary.errorCount = 1;
        summary.flags = kFts3FlagDone | kFts3FlagError;
        emitFrame(outFd, summary);
        clearCancelledId(measureId);
        return summary;
    }

    DIR* rootDir = ::fdopendir(rootFd);
    if (rootDir == nullptr) {
        summary.errnoCode = errno;
        summary.errorCount = 1;
        ::close(rootFd);
        summary.flags = kFts3FlagDone | kFts3FlagError;
        emitFrame(outFd, summary);
        clearCancelledId(measureId);
        return summary;
    }

    std::unordered_set<DevInoKey, DevInoHash> visitedDirs;
    std::unordered_set<DevInoKey, DevInoHash> seenHardLinks;
    visitedDirs.reserve(256);
    visitedDirs.insert(DevInoKey{
        static_cast<std::uint64_t>(rootSt.st_dev),
        static_cast<std::uint64_t>(rootSt.st_ino),
    });

    std::vector<DirFrame> stack;
    stack.reserve(64);
    stack.push_back(DirFrame{rootDir, rootFd});

    auto lastEmit = std::chrono::steady_clock::now();
    std::uint64_t opsSinceCheck = 0;
    bool cancelled = false;

    while (!stack.empty()) {
        DirFrame& top = stack.back();
        errno = 0;
        struct dirent* ent = ::readdir(top.dir);
        if (ent == nullptr) {
            if (errno != 0) {
                summary.errorCount++;
            }
            ::closedir(top.dir);
            stack.pop_back();
            continue;
        }

        const char* name = ent->d_name;
        if (name[0] == '.' && (name[1] == '\0' || (name[1] == '.' && name[2] == '\0'))) {
            continue;
        }

        if ((++opsSinceCheck & 0xFFu) == 0u) {
            if (isMeasureCancelled(measureId) || isPipeBroken(outFd)) {
                cancelled = true;
                break;
            }
            const auto now = std::chrono::steady_clock::now();
            if (now - lastEmit >= std::chrono::milliseconds(64)) {
                if (!emitFrame(outFd, summary)) {
                    cancelled = true;
                    break;
                }
                lastEmit = now;
            }
        }

        struct stat st{};
        if (::fstatat(top.fd, name, &st, AT_SYMLINK_NOFOLLOW) != 0) {
            summary.errorCount++;
            continue;
        }

        if (S_ISDIR(st.st_mode)) {
            summary.dirCount++;
            const DevInoKey dirKey{
                static_cast<std::uint64_t>(st.st_dev),
                static_cast<std::uint64_t>(st.st_ino),
            };
            if (visitedDirs.insert(dirKey).second) {
                const int subFd = ::openat(top.fd, name, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
                if (subFd >= 0) {
                    DIR* subDir = ::fdopendir(subFd);
                    if (subDir != nullptr) {
                        stack.push_back(DirFrame{subDir, subFd});
                    } else {
                        ::close(subFd);
                        summary.errorCount++;
                    }
                } else {
                    summary.errorCount++;
                }
            }
        } else if (S_ISLNK(st.st_mode)) {
            summary.symlinkCount++;
            bool countBytes = true;
            if (st.st_nlink > 1) {
                const DevInoKey linkKey{
                    static_cast<std::uint64_t>(st.st_dev),
                    static_cast<std::uint64_t>(st.st_ino),
                };
                countBytes = seenHardLinks.insert(linkKey).second;
            }
            if (countBytes) {
                if (st.st_size > 0) summary.logicalBytes += static_cast<std::int64_t>(st.st_size);
                if (st.st_blocks > 0) summary.allocatedBytes += static_cast<std::int64_t>(st.st_blocks) * 512LL;
            }
        } else {
            summary.fileCount++;
            bool countBytes = true;
            if (st.st_nlink > 1) {
                const DevInoKey fileKey{
                    static_cast<std::uint64_t>(st.st_dev),
                    static_cast<std::uint64_t>(st.st_ino),
                };
                countBytes = seenHardLinks.insert(fileKey).second;
            }
            if (countBytes) {
                if (st.st_size > 0) summary.logicalBytes += static_cast<std::int64_t>(st.st_size);
                if (st.st_blocks > 0) summary.allocatedBytes += static_cast<std::int64_t>(st.st_blocks) * 512LL;
            }
        }
    }

    closeDirStack(stack);

    summary.flags = kFts3FlagDone | (cancelled ? kFts3FlagCancelled : 0u);
    emitFrame(outFd, summary);
    clearCancelledId(measureId);
    return summary;
}

}  // namespace fts

extern "C" {

JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_measureDirectoryToFdNative(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jlong measureId,
    jint outFd
) {
    if (jPath == nullptr) return EINVAL;
    const char* raw = env->GetStringUTFChars(jPath, nullptr);
    if (raw == nullptr) return ENOMEM;
    std::string path(raw);
    env->ReleaseStringUTFChars(jPath, raw);

    const fts::FolderSizeSummary summary = fts::measureDirectoryStream(
        path,
        static_cast<std::int64_t>(measureId),
        static_cast<int>(outFd)
    );
    return static_cast<jint>(summary.errnoCode);
}

JNIEXPORT jlongArray JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_measureDirectorySyncNative(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jlong measureId
) {
    if (jPath == nullptr) return nullptr;
    const char* raw = env->GetStringUTFChars(jPath, nullptr);
    if (raw == nullptr) return nullptr;
    std::string path(raw);
    env->ReleaseStringUTFChars(jPath, raw);

    const fts::FolderSizeSummary s = fts::measureDirectoryStream(
        path,
        static_cast<std::int64_t>(measureId),
        -1
    );
    jlongArray arr = env->NewLongArray(8);
    if (arr == nullptr) return nullptr;
    const jlong vals[8] = {
        static_cast<jlong>(s.errnoCode),
        static_cast<jlong>(s.flags),
        static_cast<jlong>(s.logicalBytes),
        static_cast<jlong>(s.allocatedBytes),
        static_cast<jlong>(s.fileCount),
        static_cast<jlong>(s.dirCount),
        static_cast<jlong>(s.symlinkCount),
        static_cast<jlong>(s.errorCount),
    };
    env->SetLongArrayRegion(arr, 0, 8, vals);
    return arr;
}

JNIEXPORT void JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_cancelMeasureDirectoryNative(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong measureId
) {
    fts::cancelMeasureDirectory(static_cast<std::int64_t>(measureId));
}

}  // extern "C"

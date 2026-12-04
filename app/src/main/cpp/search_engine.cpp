#include "search_engine.h"

#include <dirent.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <cstring>
#include <deque>
#include <limits>
#include <memory>
#include <regex>
#include <unordered_set>

namespace fts {
namespace {

constexpr std::uint32_t kFts2Magic = 0x32535446u;  // "FTS2" little-endian
std::atomic<std::int64_t> gCancelledSearchId{0};

template <typename T>
void appendLe(std::vector<std::uint8_t>& out, T value) {
    const auto* bytes = reinterpret_cast<const std::uint8_t*>(&value);
    out.insert(out.end(), bytes, bytes + sizeof(T));
}

void writeLe32At(std::vector<std::uint8_t>& out, std::size_t offset, std::uint32_t value) {
    std::memcpy(out.data() + offset, &value, sizeof(value));
}

std::uint8_t classifyMode(mode_t mode) {
    if (S_ISDIR(mode)) return 0;
    if (S_ISREG(mode)) return 1;
    if (S_ISLNK(mode)) return 2;
    return 3;
}

std::int64_t mtimeMillis(const struct stat& st) {
    return static_cast<std::int64_t>(st.st_mtim.tv_sec) * 1000LL +
           static_cast<std::int64_t>(st.st_mtim.tv_nsec) / 1000000LL;
}

std::string toLowerAscii(std::string_view input) {
    std::string out;
    out.reserve(input.size());
    for (unsigned char c : input) {
        out.push_back(static_cast<char>(std::tolower(c)));
    }
    return out;
}

bool matchGlob(std::string_view pattern, std::string_view text) {
    std::size_t pi = 0;
    std::size_t ti = 0;
    std::size_t starIdx = std::string_view::npos;
    std::size_t matchIdx = 0;

    while (ti < text.size()) {
        if (pi < pattern.size() && (pattern[pi] == '?' || pattern[pi] == text[ti])) {
            ++pi;
            ++ti;
        } else if (pi < pattern.size() && pattern[pi] == '*') {
            starIdx = pi++;
            matchIdx = ti;
        } else if (starIdx != std::string_view::npos) {
            pi = starIdx + 1;
            ti = ++matchIdx;
        } else {
            return false;
        }
    }
    while (pi < pattern.size() && pattern[pi] == '*') {
        ++pi;
    }
    return pi == pattern.size();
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

class ScopedFd {
public:
    explicit ScopedFd(int fd) : fd_(fd) {}
    ~ScopedFd() {
        if (fd_ >= 0) ::close(fd_);
    }
    ScopedFd(const ScopedFd&) = delete;
    ScopedFd& operator=(const ScopedFd&) = delete;
    int get() const { return fd_; }
    int release() {
        int f = fd_;
        fd_ = -1;
        return f;
    }
private:
    int fd_;
};

std::string normalizeRoot(const std::string& raw) {
    if (raw.empty()) return "/";
    std::string out = raw;
    while (out.size() > 1 && out.back() == '/') {
        out.pop_back();
    }
    return out;
}

std::string joinPath(const std::string& parent, const char* child) {
    if (parent == "/") {
        std::string res;
        res.reserve(1 + std::strlen(child));
        res.push_back('/');
        res.append(child);
        return res;
    }
    std::string res;
    res.reserve(parent.size() + 1 + std::strlen(child));
    res.append(parent);
    res.push_back('/');
    res.append(child);
    return res;
}

bool shouldSkipVirtualPath(const std::string& root, const std::string& candidate) {
    // Only auto-skip /proc, /sys, /dev when traversing from "/"
    if (root != "/") return false;
    return candidate == "/proc" || candidate == "/sys" || candidate == "/dev";
}

struct QueueItem {
    std::string path;
    int depth;
};

}  // namespace

void cancelNativeSearch(std::int64_t searchId) {
    gCancelledSearchId.store(searchId, std::memory_order_release);
}

std::vector<std::uint8_t> searchDirectoryPacked(const SearchOptions& opts) {
    const auto startTime = std::chrono::steady_clock::now();

    std::vector<std::uint8_t> out;
    out.reserve(8192);
    appendLe<std::uint32_t>(out, kFts2Magic);
    appendLe<std::int32_t>(out, 0);   // [4] err
    appendLe<std::uint32_t>(out, 0);  // [8] count
    appendLe<std::uint32_t>(out, 0);  // [12] scannedCount
    appendLe<std::uint32_t>(out, 0);  // [16] elapsedMs
    appendLe<std::uint32_t>(out, 0);  // [20] flags

    const std::string root = normalizeRoot(opts.rootPath);
    const bool hasQuery = !opts.query.empty();
    const std::string loweredQuery = opts.caseSensitive ? opts.query : toLowerAscii(opts.query);

    std::unique_ptr<std::regex> compiledRegex;
    if (hasQuery && opts.matchMode == 2) {
        try {
            auto rxFlags = std::regex::ECMAScript | std::regex::optimize;
            if (!opts.caseSensitive) rxFlags |= std::regex::icase;
            compiledRegex = std::make_unique<std::regex>(opts.query, rxFlags);
        } catch (const std::regex_error&) {
            writeLe32At(out, 4, static_cast<std::uint32_t>(EINVAL));
            return out;
        }
    }

    auto nameMatches = [&](const char* name, std::size_t nameLen) -> bool {
        if (!hasQuery) return true;
        const std::string_view sv(name, nameLen);
        if (opts.matchMode == 2 && compiledRegex) {
            return std::regex_search(sv.begin(), sv.end(), *compiledRegex);
        }
        if (opts.matchMode == 1) {
            if (opts.caseSensitive) {
                return matchGlob(opts.query, sv);
            }
            const std::string lowered = toLowerAscii(sv);
            return matchGlob(loweredQuery, lowered);
        }
        if (opts.caseSensitive) {
            return sv.find(opts.query) != std::string_view::npos;
        }
        const std::string lowered = toLowerAscii(sv);
        return lowered.find(loweredQuery) != std::string::npos;
    };

    struct stat rootSt {};
    if (::lstat(root.c_str(), &rootSt) != 0) {
        writeLe32At(out, 4, static_cast<std::uint32_t>(errno));
        return out;
    }

    std::unordered_set<DevInoKey, DevInoHash> visitedDirs;
    visitedDirs.reserve(512);
    visitedDirs.insert(DevInoKey{static_cast<std::uint64_t>(rootSt.st_dev), static_cast<std::uint64_t>(rootSt.st_ino)});

    std::deque<QueueItem> queue;
    queue.push_back(QueueItem{root, 0});

    std::uint32_t matchedCount = 0;
    std::uint32_t scannedCount = 0;
    std::uint32_t flags = 0;
    const std::uint32_t maxResults = opts.maxResults > 0 ? opts.maxResults : 2000u;
    const int maxDepth = opts.maxDepth > 0 ? opts.maxDepth : 24;
    char linkBuf[4096];

    auto isCancelled = [&]() -> bool {
        return opts.searchId != 0 &&
               gCancelledSearchId.load(std::memory_order_acquire) == opts.searchId;
    };

    while (!queue.empty()) {
        if (isCancelled()) {
            flags |= 2u;
            break;
        }
        if (matchedCount >= maxResults) {
            flags |= 1u;
            break;
        }

        QueueItem current = std::move(queue.front());
        queue.pop_front();

        ScopedFd dirFd(::open(current.path.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC));
        if (dirFd.get() < 0) {
            if (current.depth == 0) {
                writeLe32At(out, 4, static_cast<std::uint32_t>(errno));
                return out;
            }
            continue;
        }

        const int rawDirFd = dirFd.get();
        std::unique_ptr<DIR, decltype(&closedir)> dir(::fdopendir(dirFd.release()), &::closedir);
        if (!dir) {
            continue;
        }

        while (true) {
            if ((scannedCount & 0xFFu) == 0u && isCancelled()) {
                flags |= 2u;
                break;
            }
            struct dirent* ent = ::readdir(dir.get());
            if (!ent) break;

            const char* name = ent->d_name;
            if (name[0] == '.' && (name[1] == '\0' || (name[1] == '.' && name[2] == '\0'))) {
                continue;
            }
            if (!opts.includeHidden && name[0] == '.') {
                continue;
            }

            ++scannedCount;
            const std::size_t nameLen = std::strlen(name);
            if (nameLen == 0) continue;

            const bool hitName = nameMatches(name, nameLen);
            const unsigned char dtype = ent->d_type;

            // Fast path: non-matching regular file or symlink never needs fstatat or directory descent!
            if (!hitName && (dtype == DT_REG || dtype == DT_LNK || dtype == DT_FIFO || dtype == DT_SOCK)) {
                continue;
            }

            // Need stat if it's a match, a directory to descend, or unknown d_type
            const bool mightBeDir = (dtype == DT_DIR || dtype == DT_UNKNOWN);
            if (!hitName && !mightBeDir) {
                continue;
            }

            struct stat st {};
            if (::fstatat(rawDirFd, name, &st, AT_SYMLINK_NOFOLLOW) != 0) {
                continue;
            }

            const std::uint8_t kind = classifyMode(st.st_mode);
            const bool isDir = (kind == 0);
            const std::string fullPath = joinPath(current.path, name);

            if (isDir && current.depth < maxDepth && !shouldSkipVirtualPath(root, fullPath)) {
                const DevInoKey key{static_cast<std::uint64_t>(st.st_dev), static_cast<std::uint64_t>(st.st_ino)};
                if (visitedDirs.insert(key).second) {
                    queue.push_back(QueueItem{fullPath, current.depth + 1});
                }
            }

            if (!hitName) continue;
            if (opts.kindFilter == 1 && isDir) continue;
            if (opts.kindFilter == 2 && !isDir) continue;

            const std::int64_t sizeBytes = isDir ? -1LL : static_cast<std::int64_t>(st.st_size);
            if (opts.minSizeBytes >= 0 && (isDir || sizeBytes < opts.minSizeBytes)) continue;
            if (opts.maxSizeBytes >= 0 && (isDir || sizeBytes > opts.maxSizeBytes)) continue;

            if (fullPath.size() > std::numeric_limits<std::uint16_t>::max()) continue;

            std::string linkTarget;
            if (kind == 2) {
                const ssize_t n = ::readlinkat(rawDirFd, name, linkBuf, sizeof(linkBuf) - 1);
                if (n > 0) {
                    const std::size_t clamped = std::min<std::size_t>(
                        static_cast<std::size_t>(n),
                        std::numeric_limits<std::uint16_t>::max()
                    );
                    linkTarget.assign(linkBuf, clamped);
                }
            }

            appendLe<std::uint8_t>(out, kind);
            appendLe<std::uint32_t>(out, static_cast<std::uint32_t>(st.st_mode));
            appendLe<std::uint32_t>(out, static_cast<std::uint32_t>(st.st_uid));
            appendLe<std::uint32_t>(out, static_cast<std::uint32_t>(st.st_gid));
            appendLe<std::int64_t>(out, sizeBytes);
            appendLe<std::int64_t>(out, mtimeMillis(st));
            appendLe<std::uint16_t>(out, static_cast<std::uint16_t>(fullPath.size()));
            out.insert(
                out.end(),
                reinterpret_cast<const std::uint8_t*>(fullPath.data()),
                reinterpret_cast<const std::uint8_t*>(fullPath.data()) + fullPath.size()
            );
            appendLe<std::uint16_t>(out, static_cast<std::uint16_t>(linkTarget.size()));
            if (!linkTarget.empty()) {
                out.insert(
                    out.end(),
                    reinterpret_cast<const std::uint8_t*>(linkTarget.data()),
                    reinterpret_cast<const std::uint8_t*>(linkTarget.data()) + linkTarget.size()
                );
            }

            ++matchedCount;
            if (matchedCount >= maxResults) {
                flags |= 1u;
                break;
            }
        }
    }

    const auto elapsedMs = static_cast<std::uint32_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - startTime
        ).count()
    );

    writeLe32At(out, 8, matchedCount);
    writeLe32At(out, 12, scannedCount);
    writeLe32At(out, 16, elapsedMs);
    writeLe32At(out, 20, flags);
    return out;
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

extern "C" JNIEXPORT jbyteArray JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_searchDirectoryPackedNative(
    JNIEnv* env,
    jobject /* this */,
    jstring rootPath,
    jstring query,
    jint matchMode,
    jboolean caseSensitive,
    jboolean includeHidden,
    jint kindFilter,
    jlong minSizeBytes,
    jlong maxSizeBytes,
    jint maxDepth,
    jint maxResults,
    jlong searchId) {
    fts::SearchOptions opts;
    opts.rootPath = jstringToUtf8(env, rootPath);
    opts.query = jstringToUtf8(env, query);
    opts.matchMode = static_cast<int>(matchMode);
    opts.caseSensitive = (caseSensitive == JNI_TRUE);
    opts.includeHidden = (includeHidden == JNI_TRUE);
    opts.kindFilter = static_cast<int>(kindFilter);
    opts.minSizeBytes = static_cast<std::int64_t>(minSizeBytes);
    opts.maxSizeBytes = static_cast<std::int64_t>(maxSizeBytes);
    opts.maxDepth = static_cast<int>(maxDepth);
    opts.maxResults = maxResults > 0 ? static_cast<std::uint32_t>(maxResults) : 2000u;
    opts.searchId = static_cast<std::int64_t>(searchId);

    const std::vector<std::uint8_t> packed = fts::searchDirectoryPacked(opts);
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(packed.size()));
    if (!arr) return nullptr;
    if (!packed.empty()) {
        env->SetByteArrayRegion(
            arr,
            0,
            static_cast<jsize>(packed.size()),
            reinterpret_cast<const jbyte*>(packed.data())
        );
    }
    return arr;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_cancelNativeSearchNative(
    JNIEnv* /* env */,
    jobject /* this */,
    jlong searchId) {
    fts::cancelNativeSearch(static_cast<std::int64_t>(searchId));
}

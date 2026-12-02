#include "posix_fs.h"

#include <dirent.h>
#include <fcntl.h>
#include <jni.h>
#include <linux/fs.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/syscall.h>
#include <sys/xattr.h>
#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <cstring>
#include <fstream>
#include <limits>
#include <memory>
#include <sstream>

namespace fts {
namespace {

constexpr std::uint32_t kFts1Magic = 0x31535446u;  // "FTS1" little-endian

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

}  // namespace

std::vector<std::uint8_t> listDirectoryPacked(const std::string& dirPath, std::size_t maxEntries) {
    std::vector<std::uint8_t> out;
    out.reserve(4096);
    appendLe<std::uint32_t>(out, kFts1Magic);
    appendLe<std::int32_t>(out, 0);  // err placeholder
    appendLe<std::int32_t>(out, 0);  // count placeholder

    ScopedFd dirFd(::open(dirPath.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC));
    if (dirFd.get() < 0) {
        writeLe32At(out, 4, static_cast<std::uint32_t>(errno));
        return out;
    }

    int rawDirFd = dirFd.get();
    std::unique_ptr<DIR, decltype(&closedir)> dir(::fdopendir(dirFd.release()), &::closedir);
    if (!dir) {
        writeLe32At(out, 4, static_cast<std::uint32_t>(errno));
        return out;
    }

    std::uint32_t count = 0;
    char linkBuf[4096];

    while (count < maxEntries) {
        errno = 0;
        struct dirent* ent = ::readdir(dir.get());
        if (!ent) {
            if (errno != 0 && count == 0) {
                writeLe32At(out, 4, static_cast<std::uint32_t>(errno));
            }
            break;
        }
        const char* name = ent->d_name;
        if (name[0] == '.' && (name[1] == '\0' || (name[1] == '.' && name[2] == '\0'))) {
            continue;
        }

        const std::size_t nameLen = std::strlen(name);
        if (nameLen == 0 || nameLen > std::numeric_limits<std::uint16_t>::max()) {
            continue;
        }

        struct stat st {};
        std::uint8_t kind = 3;
        std::uint32_t mode = 0;
        std::uint32_t uid = 0;
        std::uint32_t gid = 0;
        std::int64_t sizeBytes = -1;
        std::int64_t modMs = 0;
        std::uint64_t dev = 0;
        std::uint64_t ino = static_cast<std::uint64_t>(ent->d_ino);
        std::uint32_t nlink = 0;
        std::string linkTarget;

        if (::fstatat(rawDirFd, name, &st, AT_SYMLINK_NOFOLLOW) == 0) {
            kind = classifyMode(st.st_mode);
            mode = static_cast<std::uint32_t>(st.st_mode);
            uid = static_cast<std::uint32_t>(st.st_uid);
            gid = static_cast<std::uint32_t>(st.st_gid);
            sizeBytes = S_ISDIR(st.st_mode) ? -1LL : static_cast<std::int64_t>(st.st_size);
            modMs = mtimeMillis(st);
            dev = static_cast<std::uint64_t>(st.st_dev);
            ino = static_cast<std::uint64_t>(st.st_ino);
            nlink = static_cast<std::uint32_t>(st.st_nlink);

            if (S_ISLNK(st.st_mode)) {
                const ssize_t n = ::readlinkat(rawDirFd, name, linkBuf, sizeof(linkBuf) - 1);
                if (n > 0) {
                    const std::size_t clamped = std::min<std::size_t>(
                        static_cast<std::size_t>(n),
                        std::numeric_limits<std::uint16_t>::max()
                    );
                    linkTarget.assign(linkBuf, clamped);
                }
            }
        } else {
            if (ent->d_type == DT_DIR) kind = 0;
            else if (ent->d_type == DT_REG) kind = 1;
            else if (ent->d_type == DT_LNK) kind = 2;
        }

        appendLe<std::uint8_t>(out, kind);
        appendLe<std::uint32_t>(out, mode);
        appendLe<std::uint32_t>(out, uid);
        appendLe<std::uint32_t>(out, gid);
        appendLe<std::int64_t>(out, sizeBytes);
        appendLe<std::int64_t>(out, modMs);
        appendLe<std::uint64_t>(out, dev);
        appendLe<std::uint64_t>(out, ino);
        appendLe<std::uint32_t>(out, nlink);
        appendLe<std::uint16_t>(out, static_cast<std::uint16_t>(nameLen));
        out.insert(
            out.end(),
            reinterpret_cast<const std::uint8_t*>(name),
            reinterpret_cast<const std::uint8_t*>(name) + nameLen
        );
        appendLe<std::uint16_t>(out, static_cast<std::uint16_t>(linkTarget.size()));
        if (!linkTarget.empty()) {
            out.insert(
                out.end(),
                reinterpret_cast<const std::uint8_t*>(linkTarget.data()),
                reinterpret_cast<const std::uint8_t*>(linkTarget.data()) + linkTarget.size()
            );
        }
        ++count;
    }

    writeLe32At(out, 8, count);
    return out;
}

MountSpaceInfo statMountAndSpace(const std::string& path) {
    MountSpaceInfo info{};
    struct statvfs vfs {};
    if (::statvfs(path.c_str(), &vfs) != 0) {
        info.err = errno;
        return info;
    }
    const std::uint64_t unit = vfs.f_frsize > 0 ? static_cast<std::uint64_t>(vfs.f_frsize)
                                                : static_cast<std::uint64_t>(vfs.f_bsize);
    info.readOnly = (vfs.f_flag & ST_RDONLY) != 0;
    info.totalBytes = static_cast<std::int64_t>(unit * static_cast<std::uint64_t>(vfs.f_blocks));
    info.availableBytes = static_cast<std::int64_t>(unit * static_cast<std::uint64_t>(vfs.f_bavail));
    return info;
}

BriefStatResult statBriefPosix(const std::string& path) {
    BriefStatResult res{};
    struct stat st {};
    if (::lstat(path.c_str(), &st) != 0) {
        res.err = errno;
        return res;
    }
    res.kind = classifyMode(st.st_mode);
    res.mode = static_cast<std::uint32_t>(st.st_mode);
    res.uid = static_cast<std::uint32_t>(st.st_uid);
    res.gid = static_cast<std::uint32_t>(st.st_gid);
    res.sizeBytes = S_ISDIR(st.st_mode) ? -1LL : static_cast<std::int64_t>(st.st_size);
    res.dev = static_cast<std::int64_t>(st.st_dev);
    return res;
}

std::string readSymlinkTargetPosix(const std::string& path) {
    char buf[4096];
    const ssize_t n = ::readlink(path.c_str(), buf, sizeof(buf) - 1);
    if (n <= 0) return {};
    return std::string(buf, static_cast<std::size_t>(n));
}

std::string readSelinuxContext(const std::string& path) {
    char buf[512];
    const ssize_t n = ::lgetxattr(path.c_str(), "security.selinux", buf, sizeof(buf) - 1);
    if (n <= 0) {
        return {};
    }
    std::size_t len = static_cast<std::size_t>(n);
    while (len > 0 && buf[len - 1] == '\0') {
        --len;
    }
    return std::string(buf, len);
}

BoundedPreviewResult readBoundedTextPreview(const std::string& path, std::size_t maxBytes) {
    BoundedPreviewResult res{};
    ScopedFd fd(::open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC | O_NONBLOCK));
    if (fd.get() < 0) {
        res.err = errno;
        return res;
    }
    struct stat st {};
    if (::fstat(fd.get(), &st) != 0) {
        res.err = errno;
        return res;
    }
    if (!S_ISREG(st.st_mode)) {
        res.err = EINVAL;
        return res;
    }

    std::string data;
    data.resize(maxBytes);
    std::size_t totalRead = 0;
    while (totalRead < maxBytes) {
        const ssize_t n = ::read(fd.get(), data.data() + totalRead, maxBytes - totalRead);
        if (n < 0) {
            if (errno == EINTR) continue;
            res.err = errno;
            return res;
        }
        if (n == 0) break;
        totalRead += static_cast<std::size_t>(n);
    }
    data.resize(totalRead);
    res.truncated = static_cast<std::int64_t>(totalRead) < st.st_size;

    std::size_t controlCount = 0;
    for (unsigned char c : data) {
        if (c == 0) {
            res.isBinary = true;
            return res;
        }
        if (c < 0x09 || (c > 0x0D && c < 0x20)) {
            ++controlCount;
        }
    }
    if (!data.empty() && controlCount * 20 > data.size()) {
        res.isBinary = true;
        return res;
    }

    if (res.truncated && !data.empty()) {
        while (!data.empty() && (static_cast<unsigned char>(data.back()) & 0xC0u) == 0x80u) {
            data.pop_back();
        }
        if (!data.empty() && (static_cast<unsigned char>(data.back()) & 0x80u) != 0u) {
            data.pop_back();
        }
    }

    res.text = std::move(data);
    return res;
}

std::string readMountInfoRaw() {
    std::ifstream input("/proc/self/mountinfo");
    if (!input.is_open()) return {};
    std::ostringstream buffer;
    buffer << input.rdbuf();
    return buffer.str();
}

int createDirectoryPosix(const std::string& path, std::uint32_t mode) {
    if (::mkdir(path.c_str(), static_cast<mode_t>(mode)) == 0) {
        return 0;
    }
    return errno;
}

int createEmptyFilePosix(const std::string& path, std::uint32_t mode) {
    ScopedFd fd(::open(path.c_str(), O_CREAT | O_EXCL | O_WRONLY | O_CLOEXEC, static_cast<mode_t>(mode)));
    if (fd.get() < 0) {
        return errno;
    }
    return 0;
}

int renameEntryPosix(const std::string& srcPath, const std::string& dstPath, bool replaceExisting) {
    if (!replaceExisting) {
#if defined(__NR_renameat2) && defined(RENAME_NOREPLACE)
        const long rc = ::syscall(
            __NR_renameat2,
            AT_FDCWD,
            srcPath.c_str(),
            AT_FDCWD,
            dstPath.c_str(),
            static_cast<unsigned int>(RENAME_NOREPLACE)
        );
        if (rc == 0) {
            return 0;
        }
        if (errno != ENOSYS && errno != EINVAL && errno != EOPNOTSUPP) {
            return errno;
        }
#endif
        struct stat existing {};
        if (::lstat(dstPath.c_str(), &existing) == 0) {
            return EEXIST;
        }
    }
    if (::rename(srcPath.c_str(), dstPath.c_str()) == 0) {
        return 0;
    }
    return errno;
}

int unlinkSingleEntryPosix(const std::string& path) {
    struct stat st {};
    if (::lstat(path.c_str(), &st) != 0) {
        return errno;
    }
    if (S_ISDIR(st.st_mode)) {
        return ::rmdir(path.c_str()) == 0 ? 0 : errno;
    }
    return ::unlink(path.c_str()) == 0 ? 0 : errno;
}

int createSymlinkPosix(const std::string& target, const std::string& linkPath) {
    return ::symlink(target.c_str(), linkPath.c_str()) == 0 ? 0 : errno;
}

int copyTimestampsPosix(const std::string& srcPath, const std::string& dstPath) {
    struct stat st {};
    if (::lstat(srcPath.c_str(), &st) != 0) {
        return errno;
    }
    struct timespec times[2];
    times[0] = st.st_atim;
    times[1] = st.st_mtim;
    return ::utimensat(AT_FDCWD, dstPath.c_str(), times, AT_SYMLINK_NOFOLLOW) == 0 ? 0 : errno;
}

std::int64_t statDeviceIdPosix(const std::string& path) {
    struct stat st {};
    if (::lstat(path.c_str(), &st) != 0) {
        return -1;
    }
    return static_cast<std::int64_t>(st.st_dev);
}

int chmodEntryPosix(const std::string& path, std::uint32_t mode) {
    struct stat st {};
    if (::lstat(path.c_str(), &st) != 0) {
        return errno;
    }
    if (S_ISLNK(st.st_mode)) {
        return EOPNOTSUPP;
    }
    return ::chmod(path.c_str(), static_cast<mode_t>(mode & 07777u)) == 0 ? 0 : errno;
}

int chownEntryPosix(const std::string& path, std::int32_t uid, std::int32_t gid) {
    const uid_t u = uid < 0 ? static_cast<uid_t>(-1) : static_cast<uid_t>(uid);
    const gid_t g = gid < 0 ? static_cast<gid_t>(-1) : static_cast<gid_t>(gid);
    return ::lchown(path.c_str(), u, g) == 0 ? 0 : errno;
}

int setSelinuxContextPosix(const std::string& path, const std::string& context) {
    if (context.empty()) return EINVAL;
    return ::lsetxattr(
        path.c_str(),
        "security.selinux",
        context.c_str(),
        context.size() + 1,
        0
    ) == 0 ? 0 : errno;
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
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_listDirectoryPackedNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path,
    jint maxEntries) {
    const std::string nativePath = jstringToUtf8(env, path);
    const std::size_t limit = maxEntries > 0 ? static_cast<std::size_t>(maxEntries) : 200000u;
    const std::vector<std::uint8_t> packed = fts::listDirectoryPacked(nativePath, limit);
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

extern "C" JNIEXPORT jlongArray JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_statMountAndSpaceNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path) {
    const fts::MountSpaceInfo info = fts::statMountAndSpace(jstringToUtf8(env, path));
    jlong values[4] = {
        static_cast<jlong>(info.err),
        info.readOnly ? 1L : 0L,
        static_cast<jlong>(info.totalBytes),
        static_cast<jlong>(info.availableBytes),
    };
    jlongArray arr = env->NewLongArray(4);
    if (!arr) return nullptr;
    env->SetLongArrayRegion(arr, 0, 4, values);
    return arr;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_statBriefNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path) {
    const fts::BriefStatResult res = fts::statBriefPosix(jstringToUtf8(env, path));
    jlong values[7] = {
        static_cast<jlong>(res.err),
        static_cast<jlong>(res.kind),
        static_cast<jlong>(res.mode),
        static_cast<jlong>(res.uid),
        static_cast<jlong>(res.gid),
        static_cast<jlong>(res.sizeBytes),
        static_cast<jlong>(res.dev),
    };
    jlongArray arr = env->NewLongArray(7);
    if (!arr) return nullptr;
    env->SetLongArrayRegion(arr, 0, 7, values);
    return arr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_readSymlinkTargetNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path) {
    const std::string target = fts::readSymlinkTargetPosix(jstringToUtf8(env, path));
    if (target.empty()) return nullptr;
    return env->NewStringUTF(target.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_readSelinuxContextNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path) {
    const std::string ctx = fts::readSelinuxContext(jstringToUtf8(env, path));
    if (ctx.empty()) return nullptr;
    return env->NewStringUTF(ctx.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_readBoundedPreviewNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path,
    jint maxBytes) {
    const std::size_t limit = maxBytes > 0 ? static_cast<std::size_t>(maxBytes) : 32768u;
    const fts::BoundedPreviewResult res = fts::readBoundedTextPreview(jstringToUtf8(env, path), limit);
    if (res.err != 0 || res.isBinary) {
        return nullptr;
    }
    if (res.truncated) {
        const std::string annotated = res.text + "\n\n... (已截断，仅展示前 " + std::to_string(limit / 1024) + " KiB)";
        return env->NewStringUTF(annotated.c_str());
    }
    return env->NewStringUTF(res.text.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_readMountInfoRawNative(
    JNIEnv* env,
    jobject /* this */) {
    const std::string raw = fts::readMountInfoRaw();
    return env->NewStringUTF(raw.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_createDirectoryNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path,
    jint mode) {
    return static_cast<jint>(fts::createDirectoryPosix(jstringToUtf8(env, path), static_cast<std::uint32_t>(mode)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_createEmptyFileNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path,
    jint mode) {
    return static_cast<jint>(fts::createEmptyFilePosix(jstringToUtf8(env, path), static_cast<std::uint32_t>(mode)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_renameEntryNative(
    JNIEnv* env,
    jobject /* this */,
    jstring srcPath,
    jstring dstPath,
    jboolean replaceExisting) {
    return static_cast<jint>(fts::renameEntryPosix(
        jstringToUtf8(env, srcPath),
        jstringToUtf8(env, dstPath),
        replaceExisting == JNI_TRUE
    ));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_unlinkSingleEntryNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path) {
    return static_cast<jint>(fts::unlinkSingleEntryPosix(jstringToUtf8(env, path)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_createSymlinkNative(
    JNIEnv* env,
    jobject /* this */,
    jstring target,
    jstring linkPath) {
    return static_cast<jint>(fts::createSymlinkPosix(
        jstringToUtf8(env, target),
        jstringToUtf8(env, linkPath)
    ));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_copyTimestampsNative(
    JNIEnv* env,
    jobject /* this */,
    jstring srcPath,
    jstring dstPath) {
    return static_cast<jint>(fts::copyTimestampsPosix(
        jstringToUtf8(env, srcPath),
        jstringToUtf8(env, dstPath)
    ));
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_statDeviceIdNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path) {
    return static_cast<jlong>(fts::statDeviceIdPosix(jstringToUtf8(env, path)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_chmodEntryNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path,
    jint mode) {
    return static_cast<jint>(fts::chmodEntryPosix(jstringToUtf8(env, path), static_cast<std::uint32_t>(mode)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_chownEntryNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path,
    jint uid,
    jint gid) {
    return static_cast<jint>(fts::chownEntryPosix(jstringToUtf8(env, path), static_cast<std::int32_t>(uid), static_cast<std::int32_t>(gid)));
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_eltancex_ftsfilemanager_nativebridge_NativePosixFs_setSelinuxContextNative(
    JNIEnv* env,
    jobject /* this */,
    jstring path,
    jstring context) {
    return static_cast<jint>(fts::setSelinuxContextPosix(jstringToUtf8(env, path), jstringToUtf8(env, context)));
}

#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace fts {

struct MountSpaceInfo {
    int err = 0;
    bool readOnly = false;
    std::int64_t totalBytes = -1;
    std::int64_t availableBytes = -1;
};

struct BoundedPreviewResult {
    int err = 0;
    bool isBinary = false;
    bool truncated = false;
    std::string text;
};

struct BriefStatResult {
    int err = 0;
    std::uint8_t kind = 3;  // 0=dir, 1=file, 2=symlink, 3=other
    std::uint32_t mode = 0;
    std::uint32_t uid = 0;
    std::uint32_t gid = 0;
    std::int64_t sizeBytes = -1;
    std::int64_t dev = -1;
};

std::vector<std::uint8_t> listDirectoryPacked(const std::string& dirPath, std::size_t maxEntries = 200000);

MountSpaceInfo statMountAndSpace(const std::string& path);

BriefStatResult statBriefPosix(const std::string& path);

std::string readSymlinkTargetPosix(const std::string& path);

std::string readSelinuxContext(const std::string& path);

BoundedPreviewResult readBoundedTextPreview(const std::string& path, std::size_t maxBytes = 32768);

std::string readMountInfoRaw();

// Phase 3 POSIX write primitives
int createDirectoryPosix(const std::string& path, std::uint32_t mode = 0775);
int createEmptyFilePosix(const std::string& path, std::uint32_t mode = 0664);
int renameEntryPosix(const std::string& srcPath, const std::string& dstPath, bool replaceExisting);
int unlinkSingleEntryPosix(const std::string& path);
int createSymlinkPosix(const std::string& target, const std::string& linkPath);
int copyTimestampsPosix(const std::string& srcPath, const std::string& dstPath);
std::int64_t statDeviceIdPosix(const std::string& path);

// Phase 4 developer attribute primitives
int chmodEntryPosix(const std::string& path, std::uint32_t mode);
int chownEntryPosix(const std::string& path, std::int32_t uid, std::int32_t gid);
int setSelinuxContextPosix(const std::string& path, const std::string& context);

}  // namespace fts

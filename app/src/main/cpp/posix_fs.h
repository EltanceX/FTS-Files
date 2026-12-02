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

/**
 * Lists directory entries without following symlinks and encodes into the compact FTS1 binary format.
 */
std::vector<std::uint8_t> listDirectoryPacked(const std::string& dirPath, std::size_t maxEntries = 200000);

MountSpaceInfo statMountAndSpace(const std::string& path);

std::string readSelinuxContext(const std::string& path);

BoundedPreviewResult readBoundedTextPreview(const std::string& path, std::size_t maxBytes = 32768);

// Phase 3 POSIX write primitives (return 0 on success, positive errno on failure)
int createDirectoryPosix(const std::string& path, std::uint32_t mode = 0775);
int createEmptyFilePosix(const std::string& path, std::uint32_t mode = 0664);
int renameEntryPosix(const std::string& srcPath, const std::string& dstPath, bool replaceExisting);
int unlinkSingleEntryPosix(const std::string& path);
int createSymlinkPosix(const std::string& target, const std::string& linkPath);
int copyTimestampsPosix(const std::string& srcPath, const std::string& dstPath);
std::int64_t statDeviceIdPosix(const std::string& path);

}  // namespace fts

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
 * Lists directory entries without following symlinks and encodes into the compact FTS1 binary format:
 *   Header (12 bytes): [uint32 magic=0x31535446 ('FTS1')] [int32 err] [int32 entryCount]
 *   Repeated entryCount times:
 *     [uint8 kind: 0=dir, 1=file, 2=symlink, 3=other]
 *     [uint32 st_mode]
 *     [uint32 st_uid]
 *     [uint32 st_gid]
 *     [int64 st_size]
 *     [int64 mtimeEpochMs]
 *     [uint64 st_dev]
 *     [uint64 st_ino]
 *     [uint32 st_nlink]
 *     [uint16 nameByteLen] + name bytes
 *     [uint16 symlinkTargetByteLen] + symlink target bytes
 */
std::vector<std::uint8_t> listDirectoryPacked(const std::string& dirPath, std::size_t maxEntries = 200000);

MountSpaceInfo statMountAndSpace(const std::string& path);

std::string readSelinuxContext(const std::string& path);

BoundedPreviewResult readBoundedTextPreview(const std::string& path, std::size_t maxBytes = 32768);

}  // namespace fts

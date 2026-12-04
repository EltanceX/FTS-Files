#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace fts {

struct SearchOptions {
    std::string rootPath;
    std::string query;
    int matchMode = 0;         // 0 = substring, 1 = glob (*?), 2 = regex
    bool caseSensitive = false;
    bool includeHidden = false;
    int kindFilter = 0;        // 0 = all, 1 = files only, 2 = dirs only
    std::int64_t minSizeBytes = -1;
    std::int64_t maxSizeBytes = -1;
    int maxDepth = 24;
    std::uint32_t maxResults = 2000;
    std::int64_t searchId = 0;
};

/**
 * Recursively searches rootPath using iterative BFS, fstatat(AT_SYMLINK_NOFOLLOW),
 * lazy stat skipping for non-matching regular files, and (st_dev, st_ino) cycle detection.
 * Encodes results into compact little-endian FTS2 binary packet.
 */
std::vector<std::uint8_t> searchDirectoryPacked(const SearchOptions& opts);

void cancelNativeSearch(std::int64_t searchId);

}  // namespace fts

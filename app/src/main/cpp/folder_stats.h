#pragma once

#include <cstdint>
#include <string>

namespace fts {

struct FolderSizeSummary {
    std::int32_t errnoCode = 0;
    std::uint32_t flags = 0;  // bit0=done, bit1=cancelled, bit2=error
    std::int64_t logicalBytes = 0;
    std::int64_t allocatedBytes = 0;
    std::int64_t fileCount = 0;
    std::int64_t dirCount = 0;
    std::int64_t symlinkCount = 0;
    std::int64_t errorCount = 0;
};

constexpr std::uint32_t kFts3Magic = 0x33535446u;  // "FTS3" little-endian
constexpr std::uint32_t kFts3FlagDone = 1u << 0;
constexpr std::uint32_t kFts3FlagCancelled = 1u << 1;
constexpr std::uint32_t kFts3FlagError = 1u << 2;

FolderSizeSummary measureDirectoryStream(
    const std::string& rootPath,
    std::int64_t measureId,
    int outFd
);

void cancelMeasureDirectory(std::int64_t measureId);

}  // namespace fts

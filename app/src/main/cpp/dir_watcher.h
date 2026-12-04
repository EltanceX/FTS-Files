#pragma once

#include <cstdint>
#include <string>

namespace fts {

/**
 * Starts a non-blocking Linux inotify watch on dirPath backed by an eventfd wake channel.
 * Returns a positive watcher handle ID, or 0 on error.
 */
std::int64_t createDirWatcher(const std::string& dirPath);

/**
 * Polls the watcher up to timeoutMs.
 * Returns:
 *   1  -> filesystem mutation event received (buffer drained)
 *   0  -> timed out with no events
 *  -1  -> watcher closed / woken for shutdown
 *  -2  -> watched directory deleted, moved, or unmounted
 */
int pollDirWatcher(std::int64_t handleId, int timeoutMs);

/**
 * Signals any blocked pollDirWatcher() to wake immediately and releases resources safely.
 */
void closeDirWatcher(std::int64_t handleId);

}  // namespace fts

#pragma once

#include <cstdint>
#include <string>

namespace fts {

struct PtySpawnResult {
    int masterFd = -1;
    int childPid = -1;
    int errnoCode = 0;
};

PtySpawnResult spawnPtyProcess(
    const std::string& cwd,
    const std::string& shellPath,
    const std::string& termEnv,
    int cols,
    int rows
);

int resizePtyMaster(int masterFd, int cols, int rows);

// Returns -1000 if still running, >= 0 exit/signal status if exited, -1 on ECHILD/error.
int waitPtyChildNoHang(int childPid);

// Sends SIGHUP then SIGKILL to process group and reaps child to prevent zombies.
int terminatePtyChild(int childPid);

}  // namespace fts

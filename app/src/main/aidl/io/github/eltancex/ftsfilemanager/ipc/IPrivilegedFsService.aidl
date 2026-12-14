package io.github.eltancex.ftsfilemanager.ipc;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

interface IPrivilegedFsService {
    Bundle inspect() = 1;
    void listDirectoryToPipe(String path, int maxEntries, in ParcelFileDescriptor writePipe) = 2;
    long[] statMountAndSpace(String path) = 3;
    long[] statBrief(String path) = 4;
    String readSymlinkTarget(String path) = 5;
    String readSelinuxContext(String path) = 6;
    String readBoundedPreview(String path, int maxBytes) = 7;
    ParcelFileDescriptor openFileRead(String path) = 8;
    ParcelFileDescriptor openFileWrite(String path, boolean truncate) = 9;
    int createDirectory(String path, int mode) = 10;
    int createEmptyFile(String path, int mode) = 11;
    int renameEntry(String srcPath, String dstPath, boolean replaceExisting) = 12;
    int unlinkSingleEntry(String path) = 13;
    int createSymlink(String target, String linkPath) = 14;
    int copyTimestamps(String srcPath, String dstPath) = 15;
    int chmodEntry(String path, int mode) = 16;
    int chownEntry(String path, int uid, int gid) = 17;
    int setSelinuxContext(String path, String context) = 18;
    void searchDirectoryToPipe(
        String rootPath,
        String query,
        int matchMode,
        boolean caseSensitive,
        boolean includeHidden,
        int kindFilter,
        long minSizeBytes,
        long maxSizeBytes,
        int maxDepth,
        int maxResults,
        long searchId,
        in ParcelFileDescriptor writePipe
    ) = 19;
    void cancelNativeSearch(long searchId) = 20;
    void measureDirectoryToPipe(String path, long measureId, in ParcelFileDescriptor writePipe) = 21;
    void cancelMeasureDirectory(long measureId) = 22;
    void installApkToPipe(
        String apkPath,
        boolean replaceExisting,
        boolean allowTest,
        boolean allowDowngrade,
        boolean grantPermissions,
        in ParcelFileDescriptor writePipe
    ) = 23;
    void readMountInfoToPipe(in ParcelFileDescriptor writePipe) = 24;
    ParcelFileDescriptor openFileReadWrite(String path) = 25;
    ParcelFileDescriptor openPtySession(long sessionId, String cwd, int cols, int rows) = 26;
    int resizePtySession(long sessionId, int cols, int rows) = 27;
    void closePtySession(long sessionId) = 28;
    void destroy() = 16777114;
}

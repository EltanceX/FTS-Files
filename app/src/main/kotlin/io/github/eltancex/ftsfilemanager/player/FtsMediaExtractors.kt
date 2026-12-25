package io.github.eltancex.ftsfilemanager.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

/**
 * Shared Media3 extractors factory tuned for real-world local & LAN media files,
 * specifically fixing live-stream recorded MPEG-TS (`.ts` / `.m2ts`) files (e.g. Huya / Bilibili / OBS)
 * whose sparse GOP-interval PCRs (150–480 KiB apart) exceed Media3's default `112,800 B` search window
 * and otherwise report `00:00` duration with `SeekMap.Unseekable`.
 */
@OptIn(UnstableApi::class)
object FtsMediaExtractors {
    /**
     * 2 MiB PCR search window covers ~6–20 seconds of high-bitrate 1080p/4K live-stream TS recordings
     * while remaining fast (<15 ms on flash storage or LAN SMB).
     */
    const val TS_TIMESTAMP_SEARCH_BYTES = 2 * 1024 * 1024

    fun createExtractorsFactory(): DefaultExtractorsFactory =
        DefaultExtractorsFactory()
            .setTsExtractorTimestampSearchBytes(TS_TIMESTAMP_SEARCH_BYTES)
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
            )
}

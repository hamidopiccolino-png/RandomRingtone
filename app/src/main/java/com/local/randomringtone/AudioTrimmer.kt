package com.local.randomringtone

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs

object AudioTrimmer {

    data class TrimOutput(
        val file: File,
        val extension: String,
        val mimeType: String,
        val method: String
    )

    fun extractWaveformPeaks(context: Context, uri: Uri, barCount: Int = 72): FloatArray {
        val fallback = FloatArray(barCount) { idx ->
            val phase = idx / barCount.toFloat()
            0.25f + 0.45f * abs(kotlin.math.sin(phase * 14f))
        }
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        return try {
            extractor.setDataSource(context, uri, null)
            val trackIdx = findAudioTrackIndex(extractor) ?: return fallback
            extractor.selectTrack(trackIdx)
            val fmt = extractor.getTrackFormat(trackIdx)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return fallback
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                fmt.getLong(MediaFormat.KEY_DURATION)
            } else {
                MediaStoreCopier.queryDurationMs(context, uri) * 1000L
            }
            if (durUs <= 0L) return fallback

            val peaks = FloatArray(barCount)
            val startWallMs = System.currentTimeMillis()
            val maxWallMs = 3000L

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                var pcmEnc = fmt.getIntOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                val buf = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
                while (System.currentTimeMillis() - startWallMs < maxWallMs) {
                    buf.clear()
                    val size = extractor.readSampleData(buf, 0)
                    if (size <= 0) break
                    val pts = extractor.sampleTime.coerceAtLeast(0L)
                    val bucket = ((pts * barCount) / durUs).toInt().coerceIn(0, barCount - 1)
                    val amp = computeBufferPeak(buf, 0, size, pcmEnc)
                    if (amp > peaks[bucket]) peaks[bucket] = amp
                    extractor.advance()
                }
            } else {
                decoder = MediaCodec.createDecoderByType(mime)
                decoder.configure(fmt, null, null, 0)
                decoder.start()

                var pcmEnc = fmt.getIntOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var idle = 0

                while (!outputDone && System.currentTimeMillis() - startWallMs < maxWallMs) {
                    var progress = false
                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(3_000L)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val pts = extractor.sampleTime.coerceAtLeast(0L)
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                            progress = true
                        }
                    }

                    val outIdx = decoder.dequeueOutputBuffer(info, 3_000L)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        pcmEnc = decoder.outputFormat.getIntOrDefault(
                            MediaFormat.KEY_PCM_ENCODING,
                            AudioFormat.ENCODING_PCM_16BIT
                        )
                        progress = true
                    } else if (outIdx >= 0) {
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            val bucket = ((info.presentationTimeUs.coerceAtLeast(0L) * barCount) / durUs)
                                .toInt()
                                .coerceIn(0, barCount - 1)
                            val amp = computeBufferPeak(outBuf, info.offset, info.size, pcmEnc)
                            if (amp > peaks[bucket]) peaks[bucket] = amp
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                        progress = true
                    }

                    if (progress) idle = 0 else if (++idle > 120) break
                }
            }

            val maxVal = peaks.maxOrNull() ?: 0f
            if (maxVal <= 0.001f) return fallback

            // Fill empty gaps lightly from neighbor and normalize
            for (i in 0 until barCount) {
                if (peaks[i] <= 0.0001f) {
                    val left = if (i > 0) peaks[i - 1] else maxVal * 0.2f
                    val right = if (i < barCount - 1) peaks[i + 1] else left
                    peaks[i] = ((left + right) / 2f).coerceAtLeast(maxVal * 0.12f)
                }
            }
            FloatArray(barCount) { i -> (peaks[i] / maxVal).coerceIn(0.10f, 1f) }
        } catch (_: Exception) {
            fallback
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun computeBufferPeak(buffer: ByteBuffer, offset: Int, size: Int, pcmEnc: Int): Float {
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(offset)
        buffer.limit(offset + size)
        var peak = 0f
        if (pcmEnc == AudioFormat.ENCODING_PCM_FLOAT) {
            val step = 16
            var pos = offset
            while (pos + 4 <= offset + size) {
                val v = abs(buffer.getFloat(pos))
                if (v > peak) peak = v
                pos += step
            }
        } else {
            val step = 16
            var pos = offset
            while (pos + 2 <= offset + size) {
                val s = abs(buffer.getShort(pos).toInt()) / 32768f
                if (s > peak) peak = s
                pos += step
            }
        }
        return peak
    }

    fun trimToTempFile(
        context: Context,
        sourceUri: Uri,
        originalName: String,
        rawMime: String,
        startMs: Long,
        endMs: Long
    ): TrimOutput {
        val safeStartMs = startMs.coerceAtLeast(0L)
        val safeEndMs = endMs.coerceAtLeast(safeStartMs + 500L)
        val ext = MediaStoreCopier.resolveExtension(originalName, rawMime).lowercase(Locale.ROOT)
        val srcFile = File(context.cacheDir, "trim_src_${System.currentTimeMillis()}.tmp")

        try {
            context.contentResolver.openInputStream(sourceUri).use { input ->
                if (input == null) throw IllegalStateException("Impossibile leggere il file audio.")
                FileOutputStream(srcFile).use { output -> input.copyTo(output) }
            }

            if (ext == "m4a" || ext == "mp4" || rawMime.contains("mp4")) {
                val outFile = File(context.cacheDir, "trim_out_${System.currentTimeMillis()}.m4a")
                val ok = runCatching {
                    trimMp4Lossless(srcFile, outFile, safeStartMs * 1000L, safeEndMs * 1000L)
                }.getOrDefault(false)
                if (ok && outFile.length() > 0L) {
                    return TrimOutput(outFile, "m4a", "audio/mp4", "lossless M4A")
                }
                outFile.delete()
            }

            if (ext == "mp3" || rawMime == "audio/mpeg") {
                val outFile = File(context.cacheDir, "trim_out_${System.currentTimeMillis()}.mp3")
                val ok = runCatching {
                    trimMp3Frames(srcFile, outFile, safeStartMs.toDouble(), safeEndMs.toDouble())
                }.getOrDefault(false)
                if (ok && outFile.length() > 0L) {
                    return TrimOutput(outFile, "mp3", "audio/mpeg", "lossless MP3")
                }
                outFile.delete()
            }

            val outFile = File(context.cacheDir, "trim_out_${System.currentTimeMillis()}.m4a")
            try {
                transcodeToM4a(srcFile, outFile, safeStartMs * 1000L, safeEndMs * 1000L)
                if (outFile.length() <= 0L) throw IllegalStateException("Output audio vuoto.")
                return TrimOutput(outFile, "m4a", "audio/mp4", "conversione locale M4A")
            } catch (e: Exception) {
                outFile.delete()
                throw IllegalStateException(
                    "Formato non tagliabile su questo dispositivo: ${e.message ?: "errore codec"}"
                )
            }
        } finally {
            srcFile.delete()
        }
    }

    private fun trimMp4Lossless(srcFile: File, dstFile: File, startUs: Long, endUs: Long): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var wroteSamples = 0

        try {
            extractor.setDataSource(srcFile.absolutePath)
            val audioTrackIndex = findAudioTrackIndex(extractor) ?: return false
            extractor.selectTrack(audioTrackIndex)
            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
            if (mime != MediaFormat.MIMETYPE_AUDIO_AAC) return false

            val maxInputSize = format.getIntOrDefault(MediaFormat.KEY_MAX_INPUT_SIZE, 256 * 1024)
            val buffer = ByteBuffer.allocate(maxOf(maxInputSize, 512 * 1024))
            val info = MediaCodec.BufferInfo()

            muxer = MediaMuxer(dstFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstTrack = muxer.addTrack(format)
            muxer.start()
            muxerStarted = true

            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var firstPtsUs = -1L
            var lastPtsUs = -1L

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0) break
                if (sampleTimeUs > endUs && wroteSamples > 0) break

                if (sampleTimeUs >= startUs || wroteSamples == 0) {
                    if (firstPtsUs < 0L) firstPtsUs = sampleTimeUs
                    var relPtsUs = (sampleTimeUs - firstPtsUs).coerceAtLeast(0L)
                    if (lastPtsUs >= 0L && relPtsUs <= lastPtsUs) relPtsUs = lastPtsUs + 1L
                    lastPtsUs = relPtsUs

                    val flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0

                    buffer.position(0)
                    buffer.limit(sampleSize)
                    info.set(0, sampleSize, relPtsUs, flags)
                    muxer.writeSampleData(dstTrack, buffer, info)
                    wroteSamples++
                }
                extractor.advance()
            }
            return wroteSamples > 0
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun trimMp3Frames(srcFile: File, dstFile: File, startMs: Double, endMs: Double): Boolean {
        val bitrateMpeg1L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
        val bitrateMpeg2L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
        val srMpeg1 = intArrayOf(44100, 48000, 32000)
        val srMpeg2 = intArrayOf(22050, 24000, 16000)
        val srMpeg25 = intArrayOf(11025, 12000, 8000)

        RandomAccessFile(srcFile, "r").use { raf ->
            BufferedOutputStream(FileOutputStream(dstFile)).use { out ->
                val fileLen = raf.length()
                if (fileLen < 128) return false

                var fileEnd = fileLen
                if (fileLen > 128) {
                    raf.seek(fileLen - 128)
                    val tail = ByteArray(3)
                    if (raf.read(tail) == 3 &&
                        tail[0] == 'T'.code.toByte() &&
                        tail[1] == 'A'.code.toByte() &&
                        tail[2] == 'G'.code.toByte()
                    ) {
                        fileEnd = fileLen - 128
                    }
                }

                var pos = 0L
                raf.seek(0L)
                val id3Header = ByteArray(10)
                if (raf.read(id3Header) == 10 &&
                    id3Header[0] == 'I'.code.toByte() &&
                    id3Header[1] == 'D'.code.toByte() &&
                    id3Header[2] == '3'.code.toByte()
                ) {
                    val size = ((id3Header[6].toInt() and 0x7F) shl 21) or
                        ((id3Header[7].toInt() and 0x7F) shl 14) or
                        ((id3Header[8].toInt() and 0x7F) shl 7) or
                        (id3Header[9].toInt() and 0x7F)
                    val footer = if ((id3Header[5].toInt() and 0x10) != 0) 10 else 0
                    pos = (10L + size + footer).coerceAtMost(fileEnd)
                }

                val hdr = ByteArray(4)
                var elapsedMs = 0.0
                var sawFirstFrame = false
                var wroteFrames = 0

                while (pos + 4L <= fileEnd) {
                    raf.seek(pos)
                    if (raf.read(hdr) != 4) break

                    val b0 = hdr[0].toInt() and 0xFF
                    val b1 = hdr[1].toInt() and 0xFF
                    val b2 = hdr[2].toInt() and 0xFF

                    val validSync = b0 == 0xFF && (b1 and 0xE0) == 0xE0
                    val version = (b1 shr 3) and 0x03
                    val layer = (b1 shr 1) and 0x03
                    val bitrateIdx = (b2 shr 4) and 0x0F
                    val srIdx = (b2 shr 2) and 0x03
                    val padding = (b2 shr 1) and 0x01

                    if (!validSync || version == 1 || layer != 1 || bitrateIdx == 0 || bitrateIdx == 15 || srIdx == 3) {
                        pos++
                        continue
                    }

                    val bitrateKbps = if (version == 3) bitrateMpeg1L3[bitrateIdx] else bitrateMpeg2L3[bitrateIdx]
                    val sampleRate = when (version) {
                        3 -> srMpeg1[srIdx]
                        2 -> srMpeg2[srIdx]
                        else -> srMpeg25[srIdx]
                    }
                    if (bitrateKbps <= 0 || sampleRate <= 0) {
                        pos++
                        continue
                    }

                    val samplesPerFrame = if (version == 3) 1152 else 576
                    val coeff = if (version == 3) 144 else 72
                    val frameLen = (coeff * bitrateKbps * 1000) / sampleRate + padding
                    if (frameLen < 16 || pos + frameLen > fileEnd) {
                        pos++
                        continue
                    }

                    if (!sawFirstFrame && pos + frameLen + 2L <= fileEnd) {
                        raf.seek(pos + frameLen)
                        val n0 = raf.read()
                        val n1 = raf.read()
                        if (n0 != 0xFF || (n1 and 0xE0) != 0xE0) {
                            pos++
                            continue
                        }
                    }

                    val frameBytes = ByteArray(frameLen)
                    raf.seek(pos)
                    raf.readFully(frameBytes)

                    val isMetadataFrame = !sawFirstFrame && containsXingTag(frameBytes)
                    sawFirstFrame = true

                    if (!isMetadataFrame) {
                        val frameDurMs = samplesPerFrame * 1000.0 / sampleRate
                        val nextMs = elapsedMs + frameDurMs
                        if (nextMs >= startMs && elapsedMs <= endMs) {
                            out.write(frameBytes)
                            wroteFrames++
                        }
                        elapsedMs = nextMs
                        if (elapsedMs > endMs && wroteFrames > 0) break
                    }

                    pos += frameLen
                }

                out.flush()
                return wroteFrames >= 5
            }
        }
    }

    private fun containsXingTag(frame: ByteArray): Boolean {
        val text = String(frame, 0, minOf(frame.size, 64), Charsets.ISO_8859_1)
        return text.contains("Xing") || text.contains("Info") || text.contains("VBRI")
    }

    private fun transcodeToM4a(srcFile: File, dstFile: File, startUs: Long, endUs: Long) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var muxerTrack = -1
        var wroteSamples = 0

        try {
            extractor.setDataSource(srcFile.absolutePath)
            val trackIdx = findAudioTrackIndex(extractor)
                ?: throw IllegalStateException("Nessuna traccia audio trovata.")
            extractor.selectTrack(trackIdx)
            val inputFormat = extractor.getTrackFormat(trackIdx)
            val inputMime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("MIME audio mancante.")

            val isRawPcm = inputMime == MediaFormat.MIMETYPE_AUDIO_RAW
            var sampleRate = inputFormat.getIntOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channels = inputFormat.getIntOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var pcmEncoding = inputFormat.getIntOrDefault(
                MediaFormat.KEY_PCM_ENCODING,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (!isRawPcm) {
                decoder = MediaCodec.createDecoderByType(inputMime)
                decoder.configure(inputFormat, null, null, 0)
                decoder.start()
            }

            fun ensureEncoderReady() {
                if (encoder != null) return
                if (channels !in 1..2) throw IllegalStateException("Supportati solo audio mono o stereo.")
                if (sampleRate < 8000 || sampleRate > 96000) {
                    throw IllegalStateException("Frequenza campionamento non supportata ($sampleRate Hz).")
                }
                val encFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    sampleRate,
                    channels
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, if (channels == 1) 96_000 else 128_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                }
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                enc.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                enc.start()
                encoder = enc
                muxer = MediaMuxer(dstFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }

            val pcmQueue = PcmChunkQueue()
            val rawBuffer = if (isRawPcm) ByteBuffer.allocate(256 * 1024) else null
            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()

            var extractorDone = false
            var decoderDone = false
            var encoderInputEosSent = false
            var encoderDone = false
            var encodedFrames = 0L
            var idleCycles = 0

            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            fun pushPcmBytes(raw: ByteArray, ptsUs: Long) {
                val pcm16 = when (pcmEncoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> raw
                    AudioFormat.ENCODING_PCM_FLOAT -> floatToPcm16(raw)
                    else -> throw IllegalStateException("Codifica PCM non supportata.")
                }
                val frameBytes = channels * 2
                val totalFrames = pcm16.size / frameBytes
                if (totalFrames <= 0) return

                val chunkDurUs = totalFrames * 1_000_000L / sampleRate
                if (ptsUs + chunkDurUs <= startUs) return
                if (ptsUs >= endUs) {
                    decoderDone = true
                    extractorDone = true
                    return
                }

                val startFrame = if (ptsUs < startUs) {
                    ((startUs - ptsUs) * sampleRate / 1_000_000L).toInt().coerceIn(0, totalFrames)
                } else 0
                val effectivePtsUs = maxOf(ptsUs, startUs)
                val maxFrames = ((endUs - effectivePtsUs) * sampleRate / 1_000_000L)
                    .toInt()
                    .coerceIn(0, totalFrames - startFrame)

                val sliceStart = startFrame * frameBytes
                val sliceLen = maxFrames * frameBytes
                if (sliceLen > 0 && sliceStart + sliceLen <= pcm16.size) {
                    pcmQueue.add(pcm16.copyOfRange(sliceStart, sliceStart + sliceLen))
                }
                if (ptsUs + chunkDurUs >= endUs) {
                    decoderDone = true
                    extractorDone = true
                }
            }

            while (!encoderDone) {
                var madeProgress = false

                if (!extractorDone && !decoderDone) {
                    if (isRawPcm && rawBuffer != null) {
                        rawBuffer.clear()
                        val readBytes = extractor.readSampleData(rawBuffer, 0)
                        if (readBytes < 0) {
                            extractorDone = true
                            decoderDone = true
                            madeProgress = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            ensureEncoderReady()
                            val chunk = ByteArray(readBytes)
                            rawBuffer.position(0)
                            rawBuffer.get(chunk, 0, readBytes)
                            pushPcmBytes(chunk, pts)
                            extractor.advance()
                            madeProgress = true
                        }
                    } else if (decoder != null) {
                        val inIdx = decoder.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                extractorDone = true
                            } else {
                                val pts = extractor.sampleTime.coerceAtLeast(0L)
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                if (pts > endUs) {
                                    extractorDone = true
                                }
                                extractor.advance()
                            }
                            madeProgress = true
                        }
                    }
                }

                if (decoder != null && !decoderDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = decoder.outputFormat
                            sampleRate = outFmt.getIntOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                            channels = outFmt.getIntOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels)
                            pcmEncoding = outFmt.getIntOrDefault(
                                MediaFormat.KEY_PCM_ENCODING,
                                AudioFormat.ENCODING_PCM_16BIT
                            )
                            ensureEncoderReady()
                            madeProgress = true
                        }
                        outIdx >= 0 -> {
                            val outFmt = decoder.outputFormat
                            sampleRate = outFmt.getIntOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                            channels = outFmt.getIntOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels)
                            pcmEncoding = outFmt.getIntOrDefault(
                                MediaFormat.KEY_PCM_ENCODING,
                                AudioFormat.ENCODING_PCM_16BIT
                            )
                            ensureEncoderReady()

                            val outBuf = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null && decInfo.size > 0) {
                                val bytes = ByteArray(decInfo.size)
                                outBuf.position(decInfo.offset)
                                outBuf.limit(decInfo.offset + decInfo.size)
                                outBuf.get(bytes)
                                pushPcmBytes(bytes, decInfo.presentationTimeUs)
                            }
                            decoder.releaseOutputBuffer(outIdx, false)
                            if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                decoderDone = true
                            }
                            madeProgress = true
                        }
                    }
                }

                val enc = encoder
                if (enc != null && !encoderInputEosSent) {
                    if (pcmQueue.totalBytes > 0) {
                        val encInIdx = enc.dequeueInputBuffer(5_000L)
                        if (encInIdx >= 0) {
                            val encInBuf = enc.getInputBuffer(encInIdx)!!
                            encInBuf.clear()
                            val frameBytes = channels * 2
                            val maxWrite = (minOf(encInBuf.remaining(), pcmQueue.totalBytes) / frameBytes) * frameBytes
                            if (maxWrite > 0) {
                                val slice = pcmQueue.poll(maxWrite)
                                encInBuf.put(slice)
                                val ptsUs = encodedFrames * 1_000_000L / sampleRate
                                enc.queueInputBuffer(encInIdx, 0, slice.size, ptsUs, 0)
                                encodedFrames += (slice.size / frameBytes)
                                madeProgress = true
                            } else {
                                enc.queueInputBuffer(encInIdx, 0, 0, 0L, 0)
                            }
                        }
                    } else if (decoderDone) {
                        val encInIdx = enc.dequeueInputBuffer(5_000L)
                        if (encInIdx >= 0) {
                            val ptsUs = encodedFrames * 1_000_000L / sampleRate
                            enc.queueInputBuffer(encInIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            encoderInputEosSent = true
                            madeProgress = true
                        }
                    }
                } else if (enc == null && decoderDone) {
                    throw IllegalStateException("Impossibile decodificare i dati audio.")
                }

                if (enc != null) {
                    val encOutIdx = enc.dequeueOutputBuffer(encInfo, 5_000L)
                    when {
                        encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val mx = muxer!!
                            if (!muxerStarted) {
                                muxerTrack = mx.addTrack(enc.outputFormat)
                                mx.start()
                                muxerStarted = true
                            }
                            madeProgress = true
                        }
                        encOutIdx >= 0 -> {
                            val outBuf = enc.getOutputBuffer(encOutIdx)
                            val isConfig = (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (!isConfig && outBuf != null && encInfo.size > 0) {
                                val mx = muxer!!
                                if (!muxerStarted) {
                                    muxerTrack = mx.addTrack(enc.outputFormat)
                                    mx.start()
                                    muxerStarted = true
                                }
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                mx.writeSampleData(muxerTrack, outBuf, encInfo)
                                wroteSamples++
                            }
                            enc.releaseOutputBuffer(encOutIdx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encoderDone = true
                            }
                            madeProgress = true
                        }
                    }
                }

                if (madeProgress) {
                    idleCycles = 0
                } else {
                    idleCycles++
                    if (extractorDone && !decoderDone && idleCycles > 25) {
                        decoderDone = true
                    }
                    if (idleCycles > 600) {
                        throw IllegalStateException("Timeout elaborazione audio.")
                    }
                }
            }

            if (wroteSamples <= 0) throw IllegalStateException("Nessun campione audio generato.")
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun floatToPcm16(src: ByteArray): ByteArray {
        val count = src.size / 4
        val inBuf = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteArray(count * 2)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            val sample = inBuf.float.coerceIn(-1f, 1f)
            outBuf.putShort((sample * 32767f).toInt().toShort())
        }
        return out
    }

    private fun MediaFormat.getIntOrDefault(key: String, default: Int): Int =
        if (containsKey(key)) getInteger(key) else default

    private class PcmChunkQueue {
        private val chunks = ArrayDeque<ByteArray>()
        private var headOffset = 0
        var totalBytes = 0
            private set

        fun add(data: ByteArray) {
            if (data.isEmpty()) return
            chunks.addLast(data)
            totalBytes += data.size
        }

        fun poll(length: Int): ByteArray {
            val take = minOf(length, totalBytes)
            val result = ByteArray(take)
            var written = 0
            while (written < take && chunks.isNotEmpty()) {
                val head = chunks.first()
                val avail = head.size - headOffset
                val copyLen = minOf(avail, take - written)
                System.arraycopy(head, headOffset, result, written, copyLen)
                written += copyLen
                headOffset += copyLen
                if (headOffset >= head.size) {
                    chunks.removeFirst()
                    headOffset = 0
                }
            }
            totalBytes -= take
            return result
        }
    }
}
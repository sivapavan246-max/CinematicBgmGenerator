package com.cinematic.bgm.audio;

import de.sciss.jump3r.lowlevel.LameEncoder;

import javax.sound.sampled.AudioFormat;
import java.io.ByteArrayOutputStream;

/**
 * Pure-Java LAME MP3 encoder powered by io.github.raphimc:jump3r (LGPL v2.1+).
 * Converts 16-bit signed little-endian stereo PCM frames into MP3 without external binaries.
 */
public final class Mp3Encoder {

    private Mp3Encoder() {}

    public static byte[] encodePcmToMp3(byte[] pcmBytes, int sampleRate, int channels, int bitrateKbps) {
        if (pcmBytes == null || pcmBytes.length == 0) {
            return new byte[0];
        }
        AudioFormat pcmFormat = new AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            sampleRate,
            16,
            channels,
            channels * 2,
            sampleRate,
            false
        );

        int clampedBitrate = clampBitrate(bitrateKbps);
        int channelMode = channels == 1
            ? LameEncoder.CHANNEL_MODE_MONO
            : LameEncoder.CHANNEL_MODE_JOINT_STEREO;

        LameEncoder encoder = new LameEncoder(
            pcmFormat,
            clampedBitrate,
            channelMode,
            LameEncoder.QUALITY_HIGH,
            false
        );

        try {
            int chunkSize = Math.max(4096, encoder.getPCMBufferSize());
            int mp3BufSize = Math.max(8192, encoder.getMP3BufferSize());
            byte[] mp3Buf = new byte[mp3BufSize];
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(16384, pcmBytes.length / 6));

            int offset = 0;
            while (offset < pcmBytes.length) {
                int toEncode = Math.min(chunkSize, pcmBytes.length - offset);
                int encoded = encoder.encodeBuffer(pcmBytes, offset, toEncode, mp3Buf);
                if (encoded > 0) {
                    out.write(mp3Buf, 0, encoded);
                }
                offset += toEncode;
            }

            int tail = encoder.encodeFinish(mp3Buf);
            if (tail > 0) {
                out.write(mp3Buf, 0, tail);
            }
            return out.toByteArray();
        } finally {
            encoder.close();
        }
    }

    private static int clampBitrate(int bitrateKbps) {
        int[] standard = {96, 112, 128, 160, 192, 224, 256, 320};
        int best = 192;
        int bestDiff = Integer.MAX_VALUE;
        for (int b : standard) {
            int diff = Math.abs(b - bitrateKbps);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = b;
            }
        }
        return best;
    }
}

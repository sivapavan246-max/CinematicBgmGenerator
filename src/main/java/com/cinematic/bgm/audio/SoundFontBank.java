package com.cinematic.bgm.audio;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Pure-Java SoundFont 2.04 (RIFF sfbk) parser and preset/instrument zone resolver.
 * Keeps the 16-bit PCM sample pool in a single primitive short[] for minimal GC overhead.
 */
public final class SoundFontBank {

    // SF2 Generator Operators (subset covering orchestral presets)
    private static final int OP_START_ADDRS_OFFSET = 0;
    private static final int OP_END_ADDRS_OFFSET = 1;
    private static final int OP_STARTLOOP_OFFSET = 2;
    private static final int OP_ENDLOOP_OFFSET = 3;
    private static final int OP_START_COARSE = 4;
    private static final int OP_INITIAL_FILTER_FC = 8;
    private static final int OP_END_COARSE = 12;
    private static final int OP_CHORUS_SEND = 15;
    private static final int OP_REVERB_SEND = 16;
    private static final int OP_PAN = 17;
    private static final int OP_VIB_LFO_FREQ = 24;
    private static final int OP_DELAY_VOL_ENV = 33;
    private static final int OP_ATTACK_VOL_ENV = 34;
    private static final int OP_HOLD_VOL_ENV = 35;
    private static final int OP_DECAY_VOL_ENV = 36;
    private static final int OP_SUSTAIN_VOL_ENV = 37;
    private static final int OP_RELEASE_VOL_ENV = 38;
    private static final int OP_INSTRUMENT = 41;
    private static final int OP_KEY_RANGE = 43;
    private static final int OP_VEL_RANGE = 44;
    private static final int OP_STARTLOOP_COARSE = 45;
    private static final int OP_INITIAL_ATTENUATION = 48;
    private static final int OP_ENDLOOP_COARSE = 50;
    private static final int OP_COARSE_TUNE = 51;
    private static final int OP_FINE_TUNE = 52;
    private static final int OP_SAMPLE_ID = 53;
    private static final int OP_SAMPLE_MODES = 54;
    private static final int OP_SCALE_TUNING = 56;
    private static final int OP_EXCLUSIVE_CLASS = 57;
    private static final int OP_OVERRIDING_ROOT_KEY = 58;

    private final String bankName;
    private final String copyright;
    private final short[] samples;
    private final Map<Long, PresetDef> presets;

    private SoundFontBank(String bankName, String copyright, short[] samples, Map<Long, PresetDef> presets) {
        this.bankName = bankName;
        this.copyright = copyright;
        this.samples = samples;
        this.presets = presets;
    }

    public String bankName() {
        return bankName;
    }

    public String copyright() {
        return copyright;
    }

    public short[] samplePool() {
        return samples;
    }

    public List<String> listPresetSummaries() {
        List<String> list = new ArrayList<>();
        presets.values().stream()
            .sorted(Comparator.comparingInt((PresetDef p) -> p.bank).thenComparingInt(p -> p.program))
            .forEach(p -> list.add(String.format("%03d:%03d %s", p.bank, p.program, p.name)));
        return list;
    }

    public boolean hasPreset(int bank, int program) {
        return presets.containsKey(presetKey(bank, program));
    }

    /**
     * Resolves matching sample zones for a given GM/percussion bank, preset program, MIDI pitch and velocity.
     */
    public List<ResolvedZone> resolveZones(int bank, int program, int midiKey, int velocity) {
        PresetDef preset = presets.get(presetKey(bank, program));
        if (preset == null && bank == 128) {
            // Percussion bank: fall back to GM Orchestra Kit (128:048) or any percussion kit, never Bank 0 piano
            preset = presets.get(presetKey(128, 48));
            if (preset == null) {
                preset = presets.values().stream()
                    .filter(p -> p.bank == 128)
                    .min(Comparator.comparingInt(p -> p.program))
                    .orElse(null);
            }
        } else if (preset == null && bank != 0) {
            preset = presets.get(presetKey(0, program));
        }
        if (preset == null) {
            return List.of();
        }

        List<ResolvedZone> matched = new ArrayList<>(4);
        for (PresetZone pz : preset.zones) {
            if (midiKey < pz.keyLo || midiKey > pz.keyHi) continue;
            if (velocity < pz.velLo || velocity > pz.velHi) continue;

            for (InstZone iz : pz.instrument.zones) {
                int kLo = Math.max(pz.keyLo, iz.keyLo);
                int kHi = Math.min(pz.keyHi, iz.keyHi);
                int vLo = Math.max(pz.velLo, iz.velLo);
                int vHi = Math.min(pz.velHi, iz.velHi);
                if (midiKey < kLo || midiKey > kHi) continue;
                if (velocity < vLo || velocity > vHi) continue;

                matched.add(combineZone(pz, iz));
            }
        }
        return matched;
    }

    private ResolvedZone combineZone(PresetZone pz, InstZone iz) {
        SampleHeader sh = iz.sample;
        int start = Math.max(0, Math.min(samples.length, sh.start + iz.startOffset));
        int end = Math.max(start, Math.min(samples.length, sh.end + iz.endOffset));
        int loopStart = Math.max(start, Math.min(end, sh.loopStart + iz.startLoopOffset));
        int loopEnd = Math.max(loopStart, Math.min(end, sh.loopEnd + iz.endLoopOffset));

        int rootKey = iz.overridingRootKey >= 0 ? iz.overridingRootKey : (sh.originalPitch & 0xFF);
        if (rootKey >= 128) rootKey = 60;

        int coarseTune = iz.coarseTune + pz.coarseTune;
        int fineTune = iz.fineTune + pz.fineTune + sh.pitchCorrection;
        int scaleTuning = iz.scaleTuning;

        double panRaw = Math.max(-500.0, Math.min(500.0, iz.pan + pz.pan));
        double panNorm = panRaw / 500.0; // -1 (left) .. +1 (right)

        // FluidR3 / EMU attenuation convention (centibels * 0.04 = dB) preserves dynamic layering cleanly
        double attenDb = Math.max(0.0, (iz.initialAttenuation + pz.initialAttenuation) * 0.04);
        double gain = Math.pow(10.0, -attenDb / 20.0);

        double delaySec = tcToSeconds(iz.delayVolEnv + pz.delayVolEnv, 0.0, 2.0);
        double attackSec = tcToSeconds(iz.attackVolEnv + pz.attackVolEnv, 0.002, 4.0);
        double holdSec = tcToSeconds(iz.holdVolEnv + pz.holdVolEnv, 0.0, 4.0);
        double decaySec = tcToSeconds(iz.decayVolEnv + pz.decayVolEnv, 0.01, 12.0);
        double releaseSec = tcToSeconds(iz.releaseVolEnv + pz.releaseVolEnv, 0.03, 5.0);

        int sustainCb = Math.max(0, Math.min(1000, iz.sustainVolEnv + pz.sustainVolEnv));
        double sustainLevel = Math.pow(10.0, -sustainCb / 200.0);

        int filterCents = iz.initialFilterFc + pz.initialFilterFc;
        double cutoffHz = Math.max(120.0, Math.min(18000.0, 8.176 * Math.pow(2.0, filterCents / 1200.0)));

        double reverbSend = Math.max(0.0, Math.min(1.0, (iz.reverbSend + pz.reverbSend) / 1000.0));
        int sampleRate = sh.sampleRate > 0 ? sh.sampleRate : 44100;

        return new ResolvedZone(
            start, end, loopStart, loopEnd, iz.sampleModes,
            sampleRate, rootKey, coarseTune, fineTune, scaleTuning,
            panNorm, gain, delaySec, attackSec, holdSec, decaySec, sustainLevel, releaseSec,
            cutoffHz, reverbSend, iz.exclusiveClass
        );
    }

    private static double tcToSeconds(int timecents, double minSec, double maxSec) {
        if (timecents <= -12000) {
            return minSec;
        }
        double sec = Math.pow(2.0, timecents / 1200.0);
        return Math.max(minSec, Math.min(maxSec, sec));
    }

    /**
     * Loads a SoundFont 2.04 stream using chunked streaming so sdta.smpl PCM data is read
     * directly into the primitive short[] pool without buffering the full SF2 file in RAM.
     */
    public static SoundFontBank load(InputStream in) throws IOException {
        BufferedInputStream bin = (in instanceof BufferedInputStream b) ? b : new BufferedInputStream(in, 65536);
        byte[] hdr12 = readFullyOrThrow(bin, 12);
        String riff = readTag(hdr12, 0);
        int riffSize = leInt(hdr12, 4);
        String sfbk = readTag(hdr12, 8);
        if (!"RIFF".equals(riff) || !"sfbk".equals(sfbk) || riffSize < 4) {
            throw new IOException("Invalid SoundFont header: expected RIFF/sfbk.");
        }

        String bankName = "SoundFont Bank";
        String copyright = "";
        short[] samplePool = new short[0];
        Map<String, byte[]> pdta = new HashMap<>();

        long remainingRiff = riffSize - 4L;
        byte[] chunkHdr = new byte[8];
        while (remainingRiff >= 8L) {
            readFully(bin, chunkHdr, 8);
            remainingRiff -= 8L;
            String cid = readTag(chunkHdr, 0);
            int size = leInt(chunkHdr, 4);
            if (size < 0 || size > remainingRiff) {
                throw new IOException("Corrupt SF2 chunk length for " + cid + ": " + size);
            }
            int pad = size & 1;

            if ("LIST".equals(cid) && size >= 4) {
                byte[] listTag = readFullyOrThrow(bin, 4);
                String ltype = readTag(listTag, 0);
                long listRem = size - 4L;
                while (listRem >= 8L) {
                    readFully(bin, chunkHdr, 8);
                    listRem -= 8L;
                    String scid = readTag(chunkHdr, 0);
                    int ssize = leInt(chunkHdr, 4);
                    if (ssize < 0 || ssize > listRem) {
                        throw new IOException("Corrupt SF2 subchunk length for " + scid + ": " + ssize);
                    }
                    int spad = ssize & 1;

                    if ("INFO".equals(ltype)) {
                        if (("INAM".equals(scid) || "ICOP".equals(scid)) && ssize <= 16384) {
                            byte[] infoBytes = readFullyOrThrow(bin, ssize);
                            String val = readNullStr(infoBytes, 0, ssize);
                            if ("INAM".equals(scid)) bankName = val;
                            else copyright = val;
                        } else {
                            skipExactly(bin, ssize);
                        }
                    } else if ("sdta".equals(ltype) && "smpl".equals(scid)) {
                        samplePool = streamSamplePool(bin, ssize);
                    } else if ("pdta".equals(ltype) && !"pmod".equals(scid) && !"imod".equals(scid)) {
                        pdta.put(scid, readFullyOrThrow(bin, ssize));
                    } else {
                        skipExactly(bin, ssize);
                    }

                    if (spad > 0) skipExactly(bin, spad);
                    listRem -= (long) ssize + spad;
                }
                if (listRem > 0) {
                    skipExactly(bin, listRem);
                }
                if (pad > 0) skipExactly(bin, pad);
                remainingRiff -= (long) size + pad;
            } else {
                skipExactly(bin, (long) size + pad);
                remainingRiff -= (long) size + pad;
            }
        }

        if (samplePool.length == 0 || !pdta.containsKey("phdr") || !pdta.containsKey("shdr")
                || !pdta.containsKey("pbag") || !pdta.containsKey("pgen")
                || !pdta.containsKey("inst") || !pdta.containsKey("ibag") || !pdta.containsKey("igen")) {
            throw new IOException("Incomplete SoundFont: missing sample pool or preset metadata.");
        }

        List<SampleHeader> shdrs = parseSamples(pdta.get("shdr"));
        List<GenPair> igens = parseGens(pdta.get("igen"));
        List<int[]> ibags = parseBags(pdta.get("ibag"));
        List<InstDef> insts = parseInstruments(pdta.get("inst"), ibags, igens, shdrs);

        List<GenPair> pgens = parseGens(pdta.get("pgen"));
        List<int[]> pbags = parseBags(pdta.get("pbag"));
        Map<Long, PresetDef> presetMap = parsePresets(pdta.get("phdr"), pbags, pgens, insts);

        return new SoundFontBank(bankName, copyright, samplePool, presetMap);
    }

    private static short[] streamSamplePool(InputStream in, int smplBytes) throws IOException {
        int nShorts = smplBytes / 2;
        short[] pool = new short[nShorts];
        byte[] buf = new byte[65536];
        int byteTotal = nShorts * 2;
        int bytesDone = 0;
        int shortIdx = 0;
        while (bytesDone < byteTotal) {
            int toRead = Math.min(buf.length, byteTotal - bytesDone);
            readFully(in, buf, toRead);
            for (int i = 0; i < toRead; i += 2) {
                pool[shortIdx++] = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
            }
            bytesDone += toRead;
        }
        if ((smplBytes & 1) != 0) {
            skipExactly(in, 1);
        }
        return pool;
    }

    private static List<SampleHeader> parseSamples(byte[] data) {
        int recSize = 46;
        int count = data.length / recSize;
        List<SampleHeader> out = new ArrayList<>(count);
        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            int base = i * recSize;
            String name = readNullStr(data, base, 20);
            int start = bb.getInt(base + 20);
            int end = bb.getInt(base + 24);
            int loopStart = bb.getInt(base + 28);
            int loopEnd = bb.getInt(base + 32);
            int rate = bb.getInt(base + 36);
            int origPitch = data[base + 40] & 0xFF;
            int corr = data[base + 41];
            out.add(new SampleHeader(name, start, end, loopStart, loopEnd, rate, origPitch, corr));
        }
        return out;
    }

    private static List<GenPair> parseGens(byte[] data) {
        int count = data.length / 4;
        List<GenPair> out = new ArrayList<>(count);
        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            int op = bb.getShort(i * 4) & 0xFFFF;
            int raw = bb.getShort(i * 4 + 2) & 0xFFFF;
            out.add(new GenPair(op, raw));
        }
        return out;
    }

    private static List<int[]> parseBags(byte[] data) {
        int count = data.length / 4;
        List<int[]> out = new ArrayList<>(count);
        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            int gNdx = bb.getShort(i * 4) & 0xFFFF;
            int mNdx = bb.getShort(i * 4 + 2) & 0xFFFF;
            out.add(new int[]{gNdx, mNdx});
        }
        return out;
    }

    private static List<InstDef> parseInstruments(
            byte[] data, List<int[]> ibags, List<GenPair> igens, List<SampleHeader> shdrs) {
        int recSize = 22;
        int count = data.length / recSize;
        List<InstDef> out = new ArrayList<>(Math.max(0, count - 1));
        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);

        for (int i = 0; i < count - 1; i++) {
            int base = i * recSize;
            String name = readNullStr(data, base, 20);
            int bag0 = bb.getShort(base + 20) & 0xFFFF;
            int bag1 = bb.getShort((i + 1) * recSize + 20) & 0xFFFF;

            ZoneAccum global = new ZoneAccum(true);
            List<InstZone> zones = new ArrayList<>();

            for (int bi = bag0; bi < bag1 && bi + 1 < ibags.size(); bi++) {
                int g0 = ibags.get(bi)[0];
                int g1 = ibags.get(bi + 1)[0];
                List<GenPair> zgens = igens.subList(Math.min(g0, igens.size()), Math.min(g1, igens.size()));
                boolean hasSample = zgens.stream().anyMatch(g -> g.op == OP_SAMPLE_ID);

                if (bi == bag0 && !hasSample) {
                    global.applyAll(zgens);
                } else if (hasSample) {
                    ZoneAccum acc = global.copy();
                    acc.applyAll(zgens);
                    int sidx = acc.sampleId;
                    if (sidx >= 0 && sidx < shdrs.size() - 1) {
                        zones.add(acc.toInstZone(shdrs.get(sidx)));
                    }
                }
            }
            out.add(new InstDef(name, zones));
        }
        return out;
    }

    private static Map<Long, PresetDef> parsePresets(
            byte[] data, List<int[]> pbags, List<GenPair> pgens, List<InstDef> insts) {
        int recSize = 38;
        int count = data.length / recSize;
        Map<Long, PresetDef> map = new HashMap<>();
        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);

        for (int i = 0; i < count - 1; i++) {
            int base = i * recSize;
            String name = readNullStr(data, base, 20);
            int program = bb.getShort(base + 20) & 0xFFFF;
            int bank = bb.getShort(base + 22) & 0xFFFF;
            int bag0 = bb.getShort(base + 24) & 0xFFFF;
            int bag1 = bb.getShort((i + 1) * recSize + 24) & 0xFFFF;

            ZoneAccum global = new ZoneAccum(false);
            List<PresetZone> zones = new ArrayList<>();

            for (int bi = bag0; bi < bag1 && bi + 1 < pbags.size(); bi++) {
                int g0 = pbags.get(bi)[0];
                int g1 = pbags.get(bi + 1)[0];
                List<GenPair> zgens = pgens.subList(Math.min(g0, pgens.size()), Math.min(g1, pgens.size()));
                boolean hasInst = zgens.stream().anyMatch(g -> g.op == OP_INSTRUMENT);

                if (bi == bag0 && !hasInst) {
                    global.applyAll(zgens);
                } else if (hasInst) {
                    ZoneAccum acc = global.copy();
                    acc.applyAll(zgens);
                    int iidx = acc.instrumentId;
                    if (iidx >= 0 && iidx < insts.size()) {
                        zones.add(acc.toPresetZone(insts.get(iidx)));
                    }
                }
            }
            map.put(presetKey(bank, program), new PresetDef(name, bank, program, zones));
        }
        return map;
    }

    private static long presetKey(int bank, int program) {
        return (((long) bank) << 16) | (program & 0xFFFFL);
    }

    private static String readTag(byte[] data, int off) {
        return new String(data, off, 4, StandardCharsets.US_ASCII);
    }

    private static String readNullStr(byte[] data, int off, int maxLen) {
        int end = off;
        int limit = Math.min(data.length, off + maxLen);
        while (end < limit && data[end] != 0) {
            end++;
        }
        return new String(data, off, end - off, StandardCharsets.ISO_8859_1).trim();
    }

    private static byte[] readFullyOrThrow(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        readFully(in, buf, len);
        return buf;
    }

    private static void readFully(InputStream in, byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) {
                throw new EOFException("Unexpected end of SoundFont stream.");
            }
            off += n;
        }
    }

    private static void skipExactly(InputStream in, long bytes) throws IOException {
        long rem = bytes;
        byte[] discard = null;
        while (rem > 0) {
            long skipped = in.skip(rem);
            if (skipped > 0) {
                rem -= skipped;
            } else {
                if (discard == null) discard = new byte[8192];
                int n = in.read(discard, 0, (int) Math.min(discard.length, rem));
                if (n < 0) throw new EOFException("Unexpected EOF while skipping SoundFont chunk.");
                rem -= n;
            }
        }
    }

    private static int leInt(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    private record GenPair(int op, int u16) {
        int s16() { return (short) u16; }
        int loByte() { return u16 & 0xFF; }
        int hiByte() { return (u16 >>> 8) & 0xFF; }
    }

    private record SampleHeader(
        String name, int start, int end, int loopStart, int loopEnd,
        int sampleRate, int originalPitch, int pitchCorrection
    ) {}

    private record InstDef(String name, List<InstZone> zones) {}
    private record PresetDef(String name, int bank, int program, List<PresetZone> zones) {}

    private record InstZone(
        SampleHeader sample, int keyLo, int keyHi, int velLo, int velHi,
        int startOffset, int endOffset, int startLoopOffset, int endLoopOffset,
        int overridingRootKey, int coarseTune, int fineTune, int scaleTuning,
        int sampleModes, int pan, int initialAttenuation,
        int delayVolEnv, int attackVolEnv, int holdVolEnv, int decayVolEnv,
        int sustainVolEnv, int releaseVolEnv, int initialFilterFc, int reverbSend, int exclusiveClass
    ) {}

    private record PresetZone(
        InstDef instrument, int keyLo, int keyHi, int velLo, int velHi,
        int coarseTune, int fineTune, int pan, int initialAttenuation,
        int delayVolEnv, int attackVolEnv, int holdVolEnv, int decayVolEnv,
        int sustainVolEnv, int releaseVolEnv, int initialFilterFc, int reverbSend
    ) {}

    public record ResolvedZone(
        int startSample,
        int endSample,
        int loopStartSample,
        int loopEndSample,
        int sampleModes,
        int sampleRate,
        int rootKey,
        int coarseTune,
        int fineTuneCents,
        int scaleTuning,
        double panNorm,
        double gain,
        double delaySec,
        double attackSec,
        double holdSec,
        double decaySec,
        double sustainLevel,
        double releaseSec,
        double filterCutoffHz,
        double reverbSend,
        int exclusiveClass
    ) {}

    private static final class ZoneAccum {
        int keyLo = 0, keyHi = 127;
        int velLo = 0, velHi = 127;
        int startOffset = 0, endOffset = 0, startLoopOffset = 0, endLoopOffset = 0;
        int overridingRootKey = -1;
        int coarseTune = 0, fineTune = 0, scaleTuning = 100;
        int sampleModes = 0;
        int pan = 0, initialAttenuation = 0;
        int delayVolEnv, attackVolEnv, holdVolEnv, decayVolEnv, sustainVolEnv, releaseVolEnv;
        int initialFilterFc;
        int reverbSend = 0;
        int exclusiveClass = 0;
        int instrumentId = -1;
        int sampleId = -1;

        ZoneAccum(boolean instrumentLevel) {
            if (instrumentLevel) {
                delayVolEnv = -12000;
                attackVolEnv = -12000;
                holdVolEnv = -12000;
                decayVolEnv = -12000;
                sustainVolEnv = 0;
                releaseVolEnv = -12000;
                initialFilterFc = 13500;
            } else {
                // Preset level defaults are relative offsets (0 = add nothing)
                delayVolEnv = 0;
                attackVolEnv = 0;
                holdVolEnv = 0;
                decayVolEnv = 0;
                sustainVolEnv = 0;
                releaseVolEnv = 0;
                initialFilterFc = 0;
            }
        }

        ZoneAccum copy() {
            ZoneAccum c = new ZoneAccum(false);
            c.keyLo = keyLo; c.keyHi = keyHi; c.velLo = velLo; c.velHi = velHi;
            c.startOffset = startOffset; c.endOffset = endOffset;
            c.startLoopOffset = startLoopOffset; c.endLoopOffset = endLoopOffset;
            c.overridingRootKey = overridingRootKey;
            c.coarseTune = coarseTune; c.fineTune = fineTune; c.scaleTuning = scaleTuning;
            c.sampleModes = sampleModes;
            c.pan = pan; c.initialAttenuation = initialAttenuation;
            c.delayVolEnv = delayVolEnv; c.attackVolEnv = attackVolEnv; c.holdVolEnv = holdVolEnv;
            c.decayVolEnv = decayVolEnv; c.sustainVolEnv = sustainVolEnv; c.releaseVolEnv = releaseVolEnv;
            c.initialFilterFc = initialFilterFc;
            c.reverbSend = reverbSend;
            c.exclusiveClass = exclusiveClass;
            c.instrumentId = instrumentId;
            c.sampleId = sampleId;
            return c;
        }

        void applyAll(List<GenPair> gens) {
            for (GenPair g : gens) {
                switch (g.op) {
                    case OP_START_ADDRS_OFFSET -> startOffset += g.s16();
                    case OP_END_ADDRS_OFFSET -> endOffset += g.s16();
                    case OP_STARTLOOP_OFFSET -> startLoopOffset += g.s16();
                    case OP_ENDLOOP_OFFSET -> endLoopOffset += g.s16();
                    case OP_START_COARSE -> startOffset += g.s16() * 32768;
                    case OP_END_COARSE -> endOffset += g.s16() * 32768;
                    case OP_STARTLOOP_COARSE -> startLoopOffset += g.s16() * 32768;
                    case OP_ENDLOOP_COARSE -> endLoopOffset += g.s16() * 32768;
                    case OP_INITIAL_FILTER_FC -> initialFilterFc = g.s16();
                    case OP_CHORUS_SEND -> { /* tracked globally if needed */ }
                    case OP_REVERB_SEND -> reverbSend = g.s16();
                    case OP_PAN -> pan = g.s16();
                    case OP_VIB_LFO_FREQ -> { /* handled cleanly per instrument */ }
                    case OP_DELAY_VOL_ENV -> delayVolEnv = g.s16();
                    case OP_ATTACK_VOL_ENV -> attackVolEnv = g.s16();
                    case OP_HOLD_VOL_ENV -> holdVolEnv = g.s16();
                    case OP_DECAY_VOL_ENV -> decayVolEnv = g.s16();
                    case OP_SUSTAIN_VOL_ENV -> sustainVolEnv = g.s16();
                    case OP_RELEASE_VOL_ENV -> releaseVolEnv = g.s16();
                    case OP_INSTRUMENT -> instrumentId = g.u16;
                    case OP_KEY_RANGE -> { keyLo = g.loByte(); keyHi = g.hiByte(); }
                    case OP_VEL_RANGE -> { velLo = g.loByte(); velHi = g.hiByte(); }
                    case OP_INITIAL_ATTENUATION -> initialAttenuation = g.s16();
                    case OP_COARSE_TUNE -> coarseTune = g.s16();
                    case OP_FINE_TUNE -> fineTune = g.s16();
                    case OP_SAMPLE_ID -> sampleId = g.u16;
                    case OP_SAMPLE_MODES -> sampleModes = g.u16;
                    case OP_SCALE_TUNING -> scaleTuning = g.u16;
                    case OP_EXCLUSIVE_CLASS -> exclusiveClass = g.u16;
                    case OP_OVERRIDING_ROOT_KEY -> overridingRootKey = g.s16();
                    default -> { /* ignore non-essential SF2 mod/envelope operators safely */ }
                }
            }
        }

        InstZone toInstZone(SampleHeader sh) {
            return new InstZone(
                sh, keyLo, keyHi, velLo, velHi,
                startOffset, endOffset, startLoopOffset, endLoopOffset,
                overridingRootKey, coarseTune, fineTune, scaleTuning, sampleModes,
                pan, initialAttenuation, delayVolEnv, attackVolEnv, holdVolEnv, decayVolEnv,
                sustainVolEnv, releaseVolEnv, initialFilterFc, reverbSend, exclusiveClass
            );
        }

        PresetZone toPresetZone(InstDef inst) {
            return new PresetZone(
                inst, keyLo, keyHi, velLo, velHi,
                coarseTune, fineTune, pan, initialAttenuation,
                delayVolEnv, attackVolEnv, holdVolEnv, decayVolEnv,
                sustainVolEnv, releaseVolEnv, initialFilterFc, reverbSend
            );
        }
    }
}

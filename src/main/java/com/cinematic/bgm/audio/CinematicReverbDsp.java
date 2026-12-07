package com.cinematic.bgm.audio;

import com.cinematic.bgm.audio.AudioModels.AudioEffectsSettings;

/**
 * Stereo Schroeder/Freeverb spatial hall reverberator, mid/side stereo width matrix,
 * and soft-knee master peak limiter designed for orchestral cinematic cues.
 */
public final class CinematicReverbDsp {

    private static final int[] COMB_TUNINGS_44K = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617};
    private static final int[] ALLPASS_TUNINGS_44K = {556, 441, 341, 225};
    private static final int STEREO_SPREAD_44K = 23;

    private CinematicReverbDsp() {}

    /**
     * Memory-efficient float32 stereo hall reverb, mid/side stereo width shaping, master gain,
     * and transparent soft-knee peak limiting using a shared mono reverb send buffer.
     *
     * @return post-limit peak sample magnitude across left/right buffers (<= 0.99).
     */
    public static double processMasterBus(
            float[] dryLeft,
            float[] dryRight,
            float[] reverbSendMono,
            int totalSamples,
            int sampleRate,
            AudioEffectsSettings effects) {

        AudioEffectsSettings cfg = (effects != null ? effects : AudioEffectsSettings.defaults()).sanitized();
        double rateScale = sampleRate / 44100.0;

        float feedback = (float) (0.72 + 0.24 * cfg.roomSize());
        float damp = 0.28f;
        float wetGain = (float) (cfg.reverbWet() * 0.42);

        Comb[] combsL = createCombs(rateScale, 0, feedback, damp);
        Comb[] combsR = createCombs(rateScale, STEREO_SPREAD_44K, feedback, damp);
        Allpass[] allpassL = createAllpasses(rateScale, 0);
        Allpass[] allpassR = createAllpasses(rateScale, STEREO_SPREAD_44K);
        DcBlocker dcL = new DcBlocker(sampleRate);
        DcBlocker dcR = new DcBlocker(sampleRate);

        double masterLinearGain = Math.pow(10.0, cfg.masterGainDb() / 20.0);
        double width = cfg.stereoWidth();
        double maxPeak = 0.0;

        for (int i = 0; i < totalSamples; i++) {
            float sendMono = reverbSendMono[i];
            float wetL = 0f;
            float wetR = 0f;

            for (int c = 0; c < combsL.length; c++) {
                wetL += combsL[c].process(sendMono);
                wetR += combsR[c].process(sendMono);
            }
            for (int a = 0; a < allpassL.length; a++) {
                wetL = allpassL[a].process(wetL);
                wetR = allpassR[a].process(wetR);
            }

            double mixedL = dryLeft[i] + wetL * wetGain;
            double mixedR = dryRight[i] + wetR * wetGain;

            double mid = 0.5 * (mixedL + mixedR);
            double side = 0.5 * (mixedL - mixedR) * width;
            double busL = dcL.process((mid + side) * masterLinearGain);
            double busR = dcR.process((mid - side) * masterLinearGain);
            double outL = softLimit(busL);
            double outR = softLimit(busR);

            dryLeft[i] = (float) outL;
            dryRight[i] = (float) outR;

            double absPeak = Math.max(Math.abs(outL), Math.abs(outR));
            if (absPeak > maxPeak) {
                maxPeak = absPeak;
            }
        }
        return maxPeak;
    }

    /**
     * Backward-compatible double[] overload delegating identically to the master DSP chain.
     */
    public static double processMasterBus(
            double[] dryLeft,
            double[] dryRight,
            double[] reverbSendLeft,
            double[] reverbSendRight,
            int totalSamples,
            int sampleRate,
            AudioEffectsSettings effects) {

        AudioEffectsSettings cfg = (effects != null ? effects : AudioEffectsSettings.defaults()).sanitized();
        double rateScale = sampleRate / 44100.0;

        float feedback = (float) (0.72 + 0.24 * cfg.roomSize());
        float damp = 0.28f;
        float wetGain = (float) (cfg.reverbWet() * 0.42);

        Comb[] combsL = createCombs(rateScale, 0, feedback, damp);
        Comb[] combsR = createCombs(rateScale, STEREO_SPREAD_44K, feedback, damp);
        Allpass[] allpassL = createAllpasses(rateScale, 0);
        Allpass[] allpassR = createAllpasses(rateScale, STEREO_SPREAD_44K);
        DcBlocker dcL = new DcBlocker(sampleRate);
        DcBlocker dcR = new DcBlocker(sampleRate);

        double masterLinearGain = Math.pow(10.0, cfg.masterGainDb() / 20.0);
        double width = cfg.stereoWidth();
        double maxPeak = 0.0;

        for (int i = 0; i < totalSamples; i++) {
            float sendMono = (float) ((reverbSendLeft[i] + reverbSendRight[i]) * 0.5);
            float wetL = 0f;
            float wetR = 0f;

            for (int c = 0; c < combsL.length; c++) {
                wetL += combsL[c].process(sendMono);
                wetR += combsR[c].process(sendMono);
            }
            for (int a = 0; a < allpassL.length; a++) {
                wetL = allpassL[a].process(wetL);
                wetR = allpassR[a].process(wetR);
            }

            double mixedL = dryLeft[i] + wetL * wetGain;
            double mixedR = dryRight[i] + wetR * wetGain;

            // Mid/Side stereo width adjustment + subsonic DC-offset removal
            double mid = 0.5 * (mixedL + mixedR);
            double side = 0.5 * (mixedL - mixedR) * width;
            double outL = dcL.process((mid + side) * masterLinearGain);
            double outR = dcR.process((mid - side) * masterLinearGain);

            // Transparent soft-knee peak limiter above 0.78 to preserve orchestral headroom (ceiling 0.94)
            outL = softLimit(outL);
            outR = softLimit(outR);

            dryLeft[i] = outL;
            dryRight[i] = outR;

            double absPeak = Math.max(Math.abs(outL), Math.abs(outR));
            if (absPeak > maxPeak) {
                maxPeak = absPeak;
            }
        }
        return maxPeak;
    }

    private static double softLimit(double x) {
        double abs = Math.abs(x);
        if (abs <= 0.78) {
            return x;
        }
        double excess = (abs - 0.78) / 0.16;
        double limited = 0.78 + 0.16 * Math.tanh(excess);
        return x >= 0 ? Math.min(0.94, limited) : -Math.min(0.94, limited);
    }

    /**
     * Subsonic 1st-order DC-blocking filter (~5.5 Hz high-pass at 44.1 kHz).
     * Eliminates sustained-chord / reverb DC accumulation while keeping >98% energy at 30 Hz sub-bass.
     */
    private static final class DcBlocker {
        private final double poleR;
        private double prevIn = 0.0;
        private double prevOut = 0.0;

        DcBlocker(int sampleRate) {
            double cutoffHz = 5.5;
            double sr = Math.max(8000, sampleRate);
            this.poleR = Math.max(0.985, Math.min(0.9996, 1.0 - (2.0 * Math.PI * cutoffHz) / sr));
        }

        double process(double in) {
            double out = in - prevIn + poleR * prevOut;
            prevIn = in;
            prevOut = out;
            return out;
        }
    }

    private static Comb[] createCombs(double scale, int offset, float feedback, float damp) {
        Comb[] arr = new Comb[COMB_TUNINGS_44K.length];
        for (int i = 0; i < COMB_TUNINGS_44K.length; i++) {
            int len = Math.max(32, (int) Math.round((COMB_TUNINGS_44K[i] + offset) * scale));
            arr[i] = new Comb(len, feedback, damp);
        }
        return arr;
    }

    private static Allpass[] createAllpasses(double scale, int offset) {
        Allpass[] arr = new Allpass[ALLPASS_TUNINGS_44K.length];
        for (int i = 0; i < ALLPASS_TUNINGS_44K.length; i++) {
            int len = Math.max(16, (int) Math.round((ALLPASS_TUNINGS_44K[i] + offset) * scale));
            arr[i] = new Allpass(len, 0.5f);
        }
        return arr;
    }

    private static final class Comb {
        private final float[] buf;
        private final float feedback;
        private final float damp1;
        private final float damp2;
        private float filterStore = 0f;
        private int idx = 0;

        Comb(int size, float feedback, float damp) {
            this.buf = new float[size];
            this.feedback = feedback;
            this.damp1 = damp;
            this.damp2 = 1.0f - damp;
        }

        float process(float input) {
            float output = buf[idx];
            filterStore = (output * damp2) + (filterStore * damp1);
            buf[idx] = input + (filterStore * feedback);
            idx++;
            if (idx >= buf.length) idx = 0;
            return output;
        }
    }

    private static final class Allpass {
        private final float[] buf;
        private final float feedback;
        private int idx = 0;

        Allpass(int size, float feedback) {
            this.buf = new float[size];
            this.feedback = feedback;
        }

        float process(float input) {
            float bufOut = buf[idx];
            float output = -input + bufOut;
            buf[idx] = input + (bufOut * feedback);
            idx++;
            if (idx >= buf.length) idx = 0;
            return output;
        }
    }
}

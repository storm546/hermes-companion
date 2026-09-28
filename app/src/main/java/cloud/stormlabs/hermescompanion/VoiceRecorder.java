package cloud.stormlabs.hermescompanion;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;

import java.io.ByteArrayOutputStream;

/**
 * Records 16 kHz mono PCM for Whisper with a simple energy-based end-of-speech detector:
 * once speech has been heard, a stretch of silence ends the take on its own, so hands-free
 * voice works without a button press.
 */
final class VoiceRecorder {
    interface Listener {
        /** 0..1 loudness, about 20 times a second, on the recording thread. */
        void onLevel(float level);
        /** Recording finished (silence, stop() or the time limit), on the recording thread. */
        void onDone(byte[] pcm, boolean heardSpeech);
        void onError(String message);
    }

    private static final int RATE = WhisperClient.RATE;
    private volatile boolean running, cancelled;
    private Thread thread;
    private final boolean autoStop;
    private final int silenceMs, maxMs;

    VoiceRecorder(boolean autoStop) { this(autoStop, 1300, 60_000); }
    VoiceRecorder(boolean autoStop, int silenceMs, int maxMs) { this.autoStop = autoStop; this.silenceMs = silenceMs; this.maxMs = maxMs; }

    boolean running() { return running; }

    void start(Listener l) {
        if (running) return;
        running = true; cancelled = false;
        thread = new Thread(() -> record(l), "voice-recorder");
        thread.start();
    }

    /** Finish now and deliver what was recorded. */
    void stop() { running = false; }
    /** Finish now and drop the audio. */
    void cancel() { cancelled = true; running = false; }

    private void record(Listener l) {
        WakeWordService.suspendAndWait();
        try { recordNow(l); } finally { WakeWordService.resume(); }
    }

    @SuppressWarnings("MissingPermission")
    private void recordNow(Listener l) {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = null; NoiseSuppressor ns = null; AutomaticGainControl agc = null;
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) { running = false; l.onError("Microphone unavailable"); return; }
            try { if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(rec.getAudioSessionId()); if (ns != null) ns.setEnabled(true); } } catch (Throwable ignored) {}
            try { if (AutomaticGainControl.isAvailable()) { agc = AutomaticGainControl.create(rec.getAudioSessionId()); if (agc != null) agc.setEnabled(true); } } catch (Throwable ignored) {}
            rec.startRecording();
            short[] buf = new short[RATE / 20]; // 50 ms frames
            byte[] bytes = new byte[buf.length * 2];
            Endpointer ep = new Endpointer(silenceMs, 9000);
            long start = System.currentTimeMillis();
            while (running && System.currentTimeMillis() - start < maxMs) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) continue;
                for (int i = 0; i < n; i++) { bytes[2 * i] = (byte) (buf[i] & 0xff); bytes[2 * i + 1] = (byte) ((buf[i] >> 8) & 0xff); }
                pcm.write(bytes, 0, n * 2);
                boolean done = ep.feed(buf, n);
                l.onLevel(ep.level);
                if (autoStop && done) break;
            }
            boolean heard = ep.speech;
            running = false;
            if (cancelled) return;
            l.onDone(pcm.toByteArray(), heard);
        } catch (Throwable t) {
            running = false;
            l.onError(t.getMessage() == null ? "Recording failed" : t.getMessage());
        } finally {
            try { if (rec != null) { rec.stop(); rec.release(); } } catch (Throwable ignored) {}
            try { if (ns != null) ns.release(); if (agc != null) agc.release(); } catch (Throwable ignored) {}
        }
    }

    /**
     * Energy-based end of speech on 16 kHz frames: learns the room's noise floor from the first
     * 300 ms, then a stretch of silence after speech (or no speech at all) ends the take.
     */
    static final class Endpointer {
        private final int silenceMs, noSpeechMs;
        private long elapsedMs, lastVoiceMs;
        private double noise;
        private int frames;
        boolean speech;
        float level;

        Endpointer(int silenceMs, int noSpeechMs) { this(silenceMs, noSpeechMs, 0); }
        /** {@code noiseFloor} > 0 skips learning, for audio that starts mid-speech (right after a wake word). */
        Endpointer(int silenceMs, int noSpeechMs, double noiseFloor) {
            this.silenceMs = silenceMs; this.noSpeechMs = noSpeechMs;
            if (noiseFloor > 0) { noise = noiseFloor; frames = 6; }
        }

        /** True once the take should end. */
        boolean feed(short[] buf, int n) {
            double sum = 0;
            for (int i = 0; i < n; i++) sum += buf[i] * (double) buf[i];
            double rms = Math.sqrt(sum / n);
            elapsedMs += n * 1000L / RATE;
            frames++;
            if (frames <= 6) noise = frames == 1 ? rms : (noise * (frames - 1) + rms) / frames;
            else if (rms < noise * 1.5) noise = noise * 0.95 + rms * 0.05;
            if (rms > Math.max(350, noise * 2.6)) { lastVoiceMs = elapsedMs; speech = true; }
            level = (float) Math.min(1.0, rms / 6000.0);
            return speech ? elapsedMs - lastVoiceMs > silenceMs : elapsedMs > noSpeechMs;
        }
    }
}

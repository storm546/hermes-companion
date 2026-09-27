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

    @SuppressWarnings("MissingPermission")
    private void record(Listener l) {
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
            long start = System.currentTimeMillis(), lastVoice = 0;
            double noise = 0; int frames = 0; boolean speech = false;
            while (running && System.currentTimeMillis() - start < maxMs) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) continue;
                double sum = 0;
                for (int i = 0; i < n; i++) { sum += buf[i] * (double) buf[i]; bytes[2 * i] = (byte) (buf[i] & 0xff); bytes[2 * i + 1] = (byte) ((buf[i] >> 8) & 0xff); }
                pcm.write(bytes, 0, n * 2);
                double rms = Math.sqrt(sum / n);
                frames++;
                // Learn the room's noise floor from the first 300 ms, then track it slowly.
                if (frames <= 6) noise = frames == 1 ? rms : (noise * (frames - 1) + rms) / frames;
                else if (rms < noise * 1.5) noise = noise * 0.95 + rms * 0.05;
                double threshold = Math.max(350, noise * 2.6);
                long now = System.currentTimeMillis();
                if (rms > threshold) { lastVoice = now; speech = true; }
                l.onLevel((float) Math.min(1.0, rms / 6000.0));
                if (autoStop && speech && now - lastVoice > silenceMs) break;
                if (autoStop && !speech && now - start > 9000) break; // nothing said at all
            }
            boolean heard = speech;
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
}

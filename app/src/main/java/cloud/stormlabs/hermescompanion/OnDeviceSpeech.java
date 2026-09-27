package cloud.stormlabs.hermescompanion;

import android.content.Context;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;

import java.io.File;

final class OnDeviceSpeech implements SpeechToText {
    private final Context context;
    OnDeviceSpeech(Context context) { this.context = context.getApplicationContext(); }

    @Override public String transcribe(byte[] pcm, String language) throws Exception {
        if (!OnDeviceModel.installed(context)) throw new IllegalStateException("On-device model is not installed");
        File dir = OnDeviceModel.directory(context);
        OfflineWhisperModelConfig whisper = new OfflineWhisperModelConfig();
        whisper.setEncoder(new File(dir, "tiny-encoder.int8.onnx").getAbsolutePath());
        whisper.setDecoder(new File(dir, "tiny-decoder.int8.onnx").getAbsolutePath());
        whisper.setLanguage(language == null || "auto".equals(language) ? "" : language);
        whisper.setTask("transcribe");
        OfflineModelConfig model = new OfflineModelConfig();
        model.setWhisper(whisper);
        model.setTokens(new File(dir, "tiny-tokens.txt").getAbsolutePath());
        model.setNumThreads(2);
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setModelConfig(model);
        OfflineRecognizer recognizer = new OfflineRecognizer(null, config);
        try {
            OfflineStream stream = recognizer.createStream();
            try {
                float[] samples = new float[pcm.length / 2];
                for (int i = 0; i < samples.length; i++)
                    samples[i] = (short) ((pcm[2 * i] & 255) | (pcm[2 * i + 1] << 8)) / 32768f;
                stream.acceptWaveform(samples, WhisperClient.RATE);
                recognizer.decode(stream);
                return recognizer.getResult(stream).getText().trim();
            } finally { stream.release(); }
        } finally { recognizer.release(); }
    }
}

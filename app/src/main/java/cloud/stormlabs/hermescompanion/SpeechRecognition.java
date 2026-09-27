package cloud.stormlabs.hermescompanion;

import android.content.Context;
import java.io.IOException;

/** One entry point for voice sheet, assistant, and dictation. */
final class SpeechRecognition {
    private SpeechRecognition() {}

    static String transcribe(Context context, SettingsStore store, byte[] pcm) throws Exception {
        return transcribe(store.speechRecognition(), OnDeviceModel.installed(context),
                WhisperClient.parse(store.whisperAddress()),
                new OnDeviceSpeech(context), pcm, store.speechLanguage());
    }

    /** Package-private so selection and fallback can be tested without loading native code. */
    static String transcribe(String mode, boolean installed, SpeechToText server,
                             SpeechToText phone, byte[] pcm, String language) throws Exception {
        if ("phone".equals(mode)) {
            if (!installed) throw new IllegalStateException("Download the on-device model in Settings › Voice");
            return phone.transcribe(pcm, language);
        }
        if ("auto".equals(mode) && installed) return phone.transcribe(pcm, language);
        try { return server.transcribe(pcm, language); }
        catch (IOException e) {
            if (installed) return phone.transcribe(pcm, language);
            throw e;
        }
    }

    static String source(String mode, boolean installed) {
        return "phone".equals(mode) || ("auto".equals(mode) && installed) ? "On this phone" : "Whisper server";
    }
}

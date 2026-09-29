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
            return clean(phone.transcribe(pcm, language));
        }
        if ("auto".equals(mode) && installed) return clean(phone.transcribe(pcm, language));
        try { return clean(server.transcribe(pcm, language)); }
        catch (IOException e) {
            if (installed) return clean(phone.transcribe(pcm, language));
            throw e;
        }
    }

    private static String clean(String result) {
        StringBuilder text = new StringBuilder();
        boolean space = false;
        boolean hasSpeech = false;
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            char close = c == '[' ? ']' : c == '(' ? ')' : c == '*' ? '*' : 0;
            if (close != 0) {
                int end = result.indexOf(close, i + 1);
                if (end >= 0) {
                    space = text.length() > 0;
                    i = end;
                    continue;
                }
            }
            if (c == '♪' || Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                space = text.length() > 0;
            } else {
                if (space) text.append(' ');
                text.append(c);
                hasSpeech |= Character.isLetterOrDigit(result.codePointAt(i));
                space = false;
            }
        }
        return hasSpeech ? text.toString() : "";
    }

    static String source(String mode, boolean installed) {
        return "phone".equals(mode) || ("auto".equals(mode) && installed) ? "On this phone" : "Whisper server";
    }
}

package cloud.stormlabs.hermescompanion;

import org.junit.Test;
import static org.junit.Assert.*;

public class SpeechRecognitionTest {
    private final byte[] pcm = {0, 0};
    private final SpeechToText server = (audio, language) -> "server";
    private final SpeechToText phone = (audio, language) -> "phone";

    @Test public void autoUsesInstalledModelAndServerOtherwise() throws Exception {
        assertEquals("phone", SpeechRecognition.transcribe("auto", true, server, phone, pcm, "el"));
        assertEquals("server", SpeechRecognition.transcribe("auto", false, server, phone, pcm, "en"));
    }

    @Test public void explicitModesDoNotChangeEngine() throws Exception {
        assertEquals("server", SpeechRecognition.transcribe("server", true, server, phone, pcm, "en"));
        assertEquals("phone", SpeechRecognition.transcribe("phone", true, server, phone, pcm, "en"));
        assertThrows(IllegalStateException.class, () -> SpeechRecognition.transcribe("phone", false, server, phone, pcm, "en"));
    }

    @Test public void autoFallsBackOnlyWhenModelIsInstalled() throws Exception {
        SpeechToText unreachable = (audio, language) -> { throw new java.io.IOException("offline"); };
        assertEquals("phone", SpeechRecognition.transcribe("auto", true, unreachable, phone, pcm, "en"));
        assertThrows(java.io.IOException.class, () -> SpeechRecognition.transcribe("auto", false, unreachable, phone, pcm, "en"));
        assertEquals("phone", SpeechRecognition.transcribe("server", true, unreachable, phone, pcm, "en"));
        SpeechToText badReply = (audio, language) -> { throw new IllegalStateException("protocol"); };
        assertThrows(IllegalStateException.class, () -> SpeechRecognition.transcribe("server", true, badReply, phone, pcm, "en"));
    }

    @Test public void autoNeverSendsAudioToServerWithInstalledModel() throws Exception {
        SpeechToText brokenPhone = (audio, language) -> { throw new IllegalStateException("model"); };
        assertThrows(IllegalStateException.class, () -> SpeechRecognition.transcribe("auto", true, server, brokenPhone, pcm, "en"));
    }
}

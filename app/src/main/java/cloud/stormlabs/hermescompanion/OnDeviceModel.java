package cloud.stormlabs.hermescompanion;

import android.content.Context;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

final class OnDeviceModel {
    static final String NAME = "Whisper tiny (multilingual, int8)";
    static final long DOWNLOAD_SIZE = 116204861L;
    private static final String URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2";
    private static final String SHA256 = "c46116994e539aa165266d96b325252728429c12535eb9d8b6a2b10f129e66b1";
    private static final String[] FILES = {"tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt"};

    interface Progress { void update(int percent); }
    static File directory(Context context) { return new File(context.getFilesDir(), "whisper-tiny"); }
    static boolean installed(Context context) {
        for (String name : FILES) if (!new File(directory(context), name).isFile()) return false;
        return true;
    }

    static void install(Context context, Progress progress) throws Exception {
        File archive = new File(context.getCacheDir(), "whisper-tiny.tar.bz2");
        File staging = new File(context.getFilesDir(), "whisper-tiny.download");
        delete(staging);
        if (!staging.mkdirs()) throw new IllegalStateException("Cannot create model directory");
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(URL).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            try {
                if (conn.getResponseCode() != 200) throw new IllegalStateException("Model download: HTTP " + conn.getResponseCode());
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                long received = 0;
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(archive)) {
                    byte[] buffer = new byte[65536]; int n;
                    while ((n = in.read(buffer)) != -1) {
                        out.write(buffer, 0, n); digest.update(buffer, 0, n); received += n;
                        progress.update((int) Math.min(99, received * 100 / DOWNLOAD_SIZE));
                    }
                }
                StringBuilder hash = new StringBuilder();
                for (byte b : digest.digest()) hash.append(String.format(java.util.Locale.US, "%02x", b & 255));
                if (!SHA256.equals(hash.toString())) throw new IllegalStateException("Model checksum mismatch");
            } finally { conn.disconnect(); }
            try (TarArchiveInputStream tar = new TarArchiveInputStream(new BZip2CompressorInputStream(new java.io.BufferedInputStream(new FileInputStream(archive), 1 << 16)))) {
                TarArchiveEntry entry; int found = 0;
                while (found < FILES.length && (entry = tar.getNextTarEntry()) != null) {
                    String name = entry.getName();
                    for (String expected : FILES) if (name.equals(expected) || name.endsWith("/" + expected)) {
                        if (!entry.isFile()) throw new IllegalStateException("Invalid model file");
                        try (FileOutputStream out = new FileOutputStream(new File(staging, expected))) {
                            byte[] buffer = new byte[65536]; int n;
                            while ((n = tar.read(buffer)) != -1) out.write(buffer, 0, n);
                        }
                        found++;
                    }
                }
            }
            for (String name : FILES) if (!new File(staging, name).isFile()) throw new IllegalStateException("Model archive is incomplete");
            delete(directory(context));
            if (!staging.renameTo(directory(context))) throw new IllegalStateException("Cannot install model");
            progress.update(100);
        } finally { archive.delete(); delete(staging); }
    }

    static void delete(Context context) { delete(directory(context)); }
    private static void delete(File path) {
        if (path.isDirectory()) {
            File[] children = path.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        path.delete();
    }
}

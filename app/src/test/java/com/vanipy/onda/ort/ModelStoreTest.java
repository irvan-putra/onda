package com.vanipy.onda.ort;

import static org.junit.Assert.*;
import android.content.Context;
import android.os.Looper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** Where the models live and how a download ends: done, error, size mismatch, and already there. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ModelStoreTest {
    private Context ctx() { return RuntimeEnvironment.getApplication(); }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    /** Runs the download and drains the main looper until a callback lands. */
    private static final class Recorder implements ModelStore.Callback {
        final AtomicBoolean done = new AtomicBoolean();
        final AtomicReference<File> dir = new AtomicReference<>();
        final AtomicReference<String> error = new AtomicReference<>();
        final List<long[]> progress = new ArrayList<>();
        public void onProgress(long d, long t) { progress.add(new long[]{d, t}); }
        public void onDone(File d) { dir.set(d); done.set(true); }
        public void onError(String m) { error.set(m); done.set(true); }
        void await() throws Exception {
            for (int i = 0; i < 600 && !done.get(); i++) { idle(); Thread.sleep(10); }
            idle();
            assertTrue("a callback landed", done.get());
        }
    }

    @Test public void theModelListAddsUpAndTheFolderIsAppPrivate() {
        assertEquals(10124990L + 30461071L + 29220476L + 2480466L + 3772L,
                ModelStore.totalBytes(ModelStore.WHISPER));
        assertEquals(14246826L, ModelStore.totalBytes(ModelStore.MOBILENET));
        File d = ModelStore.dir(ctx());
        assertTrue(d.isDirectory());
        assertEquals("models", d.getName());
        assertTrue(d.getAbsolutePath().startsWith(ctx().getFilesDir().getAbsolutePath()));
    }

    @Test public void downloadedMeansPresentAndTheRightSize() throws Exception {
        ModelStore.RemoteFile[] files = {new ModelStore.RemoteFile("a.bin", "http://example/a", 4)};
        assertFalse(ModelStore.isDownloaded(ctx(), files));
        File a = ModelStore.file(ctx(), "a.bin");
        try (FileOutputStream o = new FileOutputStream(a)) { o.write(new byte[]{1, 2, 3, 4}); }
        assertTrue(ModelStore.isDownloaded(ctx(), files));
        try (FileOutputStream o = new FileOutputStream(a)) { o.write(new byte[]{1}); }
        assertFalse("a short file is not downloaded", ModelStore.isDownloaded(ctx(), files));
        ModelStore.delete(ctx(), files);
        assertFalse(a.exists());
        // an unknown expected size is not checked
        ModelStore.RemoteFile[] unknown = {new ModelStore.RemoteFile("b.bin", "http://example/b", 0)};
        assertFalse(ModelStore.isDownloaded(ctx(), unknown));
        try (FileOutputStream o = new FileOutputStream(ModelStore.file(ctx(), "b.bin"))) { o.write(new byte[]{9}); }
        assertTrue(ModelStore.isDownloaded(ctx(), unknown));
    }

    /** A one-shot local HTTP server: it answers every request with the same status and body. */
    private static final class TinyServer implements AutoCloseable {
        private final ServerSocket socket;
        private final byte[] body;
        private final int status;
        private final Thread thread;

        TinyServer(int status, byte[] body) throws Exception {
            this.status = status;
            this.body = body;
            this.socket = new ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"));
            this.thread = new Thread(() -> {
                while (!socket.isClosed()) {
                    try (Socket c = socket.accept()) {
                        BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream()));
                        String line = in.readLine();
                        while (line != null && !line.isEmpty()) line = in.readLine();
                        String reason = status == 200 ? "OK" : status == 404 ? "Not Found" : "Error";
                        OutputStream o = c.getOutputStream();
                        o.write(("HTTP/1.1 " + status + " " + reason + "\r\n"
                                + "Content-Length: " + body.length + "\r\n"
                                + "Connection: close\r\n\r\n").getBytes("UTF-8"));
                        o.write(body);
                        o.flush();
                    } catch (Exception ignored) {
                        return;
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        int port() { return socket.getLocalPort(); }

        public void close() {
            try { socket.close(); } catch (Exception ignored) { }
        }
    }

    @Test public void aGoodDownloadEndsWithTheFolder() throws Exception {
        byte[] payload = new byte[2 * 1024 * 1024];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i % 251);
        TinyServer s = new TinyServer(200, payload);
        try {
            String url = "http://127.0.0.1:" + s.port() + "/m.bin";
            ModelStore.RemoteFile[] files = {new ModelStore.RemoteFile("m.bin", url, payload.length)};
            Recorder r = new Recorder();
            ModelStore.download(ctx(), files, r);
            r.await();
            assertNull(r.error.get());
            assertNotNull(r.dir.get());
            assertEquals(payload.length, ModelStore.file(ctx(), "m.bin").length());
            assertTrue("progress was reported", !r.progress.isEmpty());
            assertTrue(ModelStore.isDownloaded(ctx(), files));
        } finally { s.close(); }
    }

    @Test public void aFileAlreadyThereIsNotFetchedAgain() throws Exception {
        byte[] payload = {1, 2, 3, 4};
        TinyServer s = new TinyServer(200, payload);
        try {
            String url = "http://127.0.0.1:" + s.port() + "/k.bin";
            ModelStore.RemoteFile[] files = {new ModelStore.RemoteFile("k.bin", url, 4)};
            try (FileOutputStream o = new FileOutputStream(ModelStore.file(ctx(), "k.bin"))) { o.write(payload); }
            Recorder r = new Recorder();
            ModelStore.download(ctx(), files, r);
            r.await();
            assertNull(r.error.get());
            assertTrue("nothing was downloaded, so nothing was reported", r.progress.isEmpty());
        } finally { s.close(); }
    }

    @Test public void anHttpErrorEndsInAnError() throws Exception {
        TinyServer s = new TinyServer(404, new byte[]{0});
        try {
            String url = "http://127.0.0.1:" + s.port() + "/x.bin";
            ModelStore.RemoteFile[] files = {new ModelStore.RemoteFile("x.bin", url, 10)};
            Recorder r = new Recorder();
            ModelStore.download(ctx(), files, r);
            r.await();
            assertNotNull(r.error.get());
            assertTrue(r.error.get().contains("404"));
            assertFalse(ModelStore.file(ctx(), "x.bin").exists());
        } finally { s.close(); }
    }

    @Test public void aShortFileIsThrownAwayNotKept() throws Exception {
        byte[] payload = {1, 2, 3};
        TinyServer s = new TinyServer(200, payload);
        try {
            String url = "http://127.0.0.1:" + s.port() + "/s.bin";
            ModelStore.RemoteFile[] files = {new ModelStore.RemoteFile("s.bin", url, 999)};
            Recorder r = new Recorder();
            ModelStore.download(ctx(), files, r);
            r.await();
            assertNotNull(r.error.get());
            assertTrue(r.error.get().contains("Size mismatch"));
            assertFalse(ModelStore.file(ctx(), "s.bin").exists());
        } finally { s.close(); }
    }
}

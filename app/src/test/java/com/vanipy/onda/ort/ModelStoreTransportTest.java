package com.vanipy.onda.ort;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import android.content.Context;
import android.os.Looper;

/**
 * What {@link ModelStore} does when a download goes wrong: a file that arrives short, a body that
 * dies mid-read, a server that refuses, and a file already on disk.
 *
 * <p>The transport is the seam, because the network is where a download fails. Everything else - the
 * .part file, the size check, the progress steps, the messages - is the real code.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ModelStoreTransportTest {

    private Context ctx;
    private final Recorder recorder = new Recorder();

    static class Recorder implements ModelStore.Callback {
        final List<long[]> progress = new ArrayList<>();
        File done;
        String error;

        @Override public synchronized void onProgress(long d, long t) { progress.add(new long[]{d, t}); }
        @Override public synchronized void onDone(File dir) { done = dir; notifyAll(); }
        @Override public synchronized void onError(String message) { error = message; notifyAll(); }

        synchronized void await() {
            for (int i = 0; i < 500 && done == null && error == null; i++) {
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                try { wait(10); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Before
    public void clean() {
        ctx = org.robolectric.RuntimeEnvironment.getApplication();
        for (File f : ModelStore.dir(ctx).listFiles()) f.delete();
    }

    private static ModelStore.RemoteFile file(String name, long bytes) {
        return new ModelStore.RemoteFile(name, "https://example.invalid/" + name, bytes);
    }

    private static ModelStore.Transfer transfer(InputStream body, long declared) {
        return new ModelStore.Transfer(body, declared, null);
    }

    @Test
    public void aFileAlreadyAtItsExpectedSizeIsNotFetchedAgain() throws Exception {
        ModelStore.RemoteFile f = file("done.onnx", 4);
        java.nio.file.Files.write(new File(ModelStore.dir(ctx), f.name).toPath(),
                new byte[]{1, 2, 3, 4});
        final boolean[] fetched = {false};
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{f}, recorder, asked -> {
            fetched[0] = true;
            return transfer(new ByteArrayInputStream(new byte[4]), 4);
        });

        recorder.await();
        assertFalse("the transport was never asked for a file that is already here", fetched[0]);
        assertNotNull("and the download still reports success", recorder.done);
    }

    @Test
    public void aBodyThatArrivesShortIsDeletedAndNamedWithBothSizes() {
        ModelStore.RemoteFile f = file("short.onnx", 10);
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{f}, recorder, x ->
                transfer(new ByteArrayInputStream(new byte[4]), 4));

        recorder.await();
        assertNull("no success is claimed", recorder.done);
        assertEquals("Size mismatch for short.onnx: got 4, expected 10", recorder.error);
        assertFalse("the short file is not left behind",
                new File(ModelStore.dir(ctx), "short.onnx").exists());
        assertFalse("and neither is its .part",
                new File(ModelStore.dir(ctx), "short.onnx.part").exists());
    }

    @Test
    public void aBodyThatDiesMidReadIsReportedAndNothingIsInstalled() {
        ModelStore.RemoteFile f = file("broken.onnx", 200_000);
        InputStream dies = new InputStream() {
            int sent;
            @Override public int read() throws IOException {
                if (sent++ > 100) throw new IOException("connection reset by peer");
                return 7;
            }
        };
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{f}, recorder, x -> transfer(dies, 200_000));

        recorder.await();
        assertEquals("connection reset by peer", recorder.error);
        assertFalse("nothing half-written is installed",
                new File(ModelStore.dir(ctx), "broken.onnx").exists());
    }

    @Test
    public void aServerThatRefusesIsReportedWithItsOwnWords() {
        ModelStore.RemoteFile f = file("gone.onnx", 10);
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{f}, recorder, x -> {
            throw new IOException("HTTP 404 for gone.onnx");
        });

        recorder.await();
        assertEquals("HTTP 404 for gone.onnx", recorder.error);
    }

    @Test
    public void aCompleteFileIsSkippedWhileItsNeighbourIsFetched() throws Exception {
        ModelStore.RemoteFile kept = file("kept.onnx", 4);
        ModelStore.RemoteFile missing = file("new.onnx", 4);
        java.nio.file.Files.write(new File(ModelStore.dir(ctx), kept.name).toPath(),
                new byte[]{1, 2, 3, 4});
        final List<String> asked = new ArrayList<>();
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{kept, missing}, recorder, f -> {
            asked.add(f.name);
            return transfer(new ByteArrayInputStream(new byte[4]), 4);
        });

        recorder.await();
        assertEquals("only the file that is not here is fetched",
                java.util.Collections.singletonList("new.onnx"), asked);
        assertNotNull("and the download still reports success", recorder.done);
    }

    @Test
    public void anUnknownSizeFallsBackToWhatTheServerDeclares() {
        ModelStore.RemoteFile f = file("unpinned.bin", 0);
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{f}, recorder, x ->
                transfer(new ByteArrayInputStream(new byte[600_000]), 600_000));

        recorder.await();
        assertNotNull("the file lands", recorder.done);
        assertEquals(600_000, new File(ModelStore.dir(ctx), f.name).length());
        long[] last = recorder.progress.get(recorder.progress.size() - 1);
        assertEquals("with no pinned size the declared length is the total", 600_000, last[1]);
    }

    @Test
    public void aFailureWithNoMessageIsReportedByItsClassName() {
        ModelStore.RemoteFile f = file("quiet.onnx", 4);
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{f}, recorder, x -> {
            throw new IOException();
        });

        recorder.await();
        assertEquals("an error with nothing to say is still named", "java.io.IOException", recorder.error);
    }

    @Test
    public void aTransferClosesItsBodyAndTheStoreCanBeHeld() throws Exception {
        final boolean[] closed = {false};
        InputStream body = new ByteArrayInputStream(new byte[4]) {
            @Override public void close() throws IOException {
                closed[0] = true;
                super.close();
            }
        };
        try (ModelStore.Transfer t = transfer(body, 4)) {
            assertEquals(4, t.declaredLength);
        }
        assertTrue("the body is closed with the transfer", closed[0]);
        assertNotNull("the store itself is a plain object", new ModelStore());
    }

    @Test
    public void aBodyThatFailsToCloseDoesNotEscapeTheTransfer() throws Exception {
        // A response body whose socket is already gone throws on close. The transfer swallows that:
        // the download has already decided what to report, and a close failure would replace it.
        InputStream body = new InputStream() {
            @Override public int read() { return -1; }
            @Override public void close() throws IOException {
                throw new IOException("socket already closed");
            }
        };
        try (ModelStore.Transfer t = transfer(body, 4)) {
            assertEquals(4, t.declaredLength);
        }
    }

    @Test
    public void aLongFileReportsProgressAsItArrives() {
        ModelStore.RemoteFile f = file("long.onnx", 700_000);
        ModelStore.download(ctx, new ModelStore.RemoteFile[]{f}, recorder, x ->
                transfer(new ByteArrayInputStream(new byte[700_000]), 700_000));

        recorder.await();
        assertNotNull("the file lands", recorder.done);
        assertEquals(700_000, new File(ModelStore.dir(ctx), f.name).length());
        assertFalse("progress was reported before the end", recorder.progress.isEmpty());
        long[] last = recorder.progress.get(recorder.progress.size() - 1);
        assertEquals("against the expected size, not an unknown one", 700_000, last[1]);
        assertTrue("and it counts bytes, not files", last[0] > 512 * 1024);
    }

    @Test
    public void theRealTransportTurnsARefusalIntoAReason() throws Exception {
        okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
                .addInterceptor(chain -> new okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body(okhttp3.ResponseBody.create("", okhttp3.MediaType.parse("text/plain")))
                        .build())
                .build();
        ModelStore.HttpTransport t = new ModelStore.HttpTransport(client);
        try {
            t.open(file("gone.onnx", 10));
            fail("a refused request must not come back as a body");
        } catch (Exception e) {
            assertEquals("HTTP 404 for gone.onnx", e.getMessage());
        }
    }

}

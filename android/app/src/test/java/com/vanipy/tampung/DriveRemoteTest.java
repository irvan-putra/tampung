package com.vanipy.tampung;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.vanipy.tampung.core.SnapshotCodec;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * The Drive transport against a stub server on the loopback interface.
 *
 * <p>No account, no Google, no internet: the class under test is the part that decides what is
 * asked for, what is accepted back, and what is refused, so the server's answers are the test input.
 * Robolectric is here only because the response bodies are parsed with Android's {@code org.json}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class DriveRemoteTest {

  private static final String REAL_ENDPOINT = "https://www.googleapis.com";
  private static final String MARKER = "tampung-synthetic-v1";

  private StubServer server;

  @Before
  public void pointAtTheStub() throws Exception {
    server = new StubServer();
    DriveRemote.apiBase = server.base();
  }

  @After
  public void restoreTheEndpoint() throws Exception {
    DriveRemote.apiBase = REAL_ENDPOINT;
    server.close();
  }

  @Test
  public void theScopeIsTheAppDataFolderAndTheBudgetIsOneMebibyte() {
    assertEquals("https://www.googleapis.com/auth/drive.appdata", DriveRemote.SCOPE);
    assertEquals(1024 * 1024, DriveRemote.BUDGET_BYTES);
  }

  @Test
  public void listKeepsOnlyThisAppsMarkedSnapshots() throws Exception {
    server.reply(
        200,
        "{\"files\":["
            + "{\"id\":\"kept\",\"name\":\"tampung-1.bin\",\"size\":\"10\",\"appProperties\":{\"kind\":\""
            + MARKER
            + "\"}},"
            + "{\"id\":\"unmarked\",\"name\":\"other.bin\",\"size\":\"5\"},"
            + "{\"id\":\"foreign\",\"name\":\"foreign.bin\",\"size\":\"7\",\"appProperties\":{\"kind\":\"other\"}}"
            + "]}");

    List<DriveRemote.Entry> entries = new DriveRemote("token").list();

    assertEquals(1, entries.size());
    assertEquals("kept", entries.get(0).id);
    assertEquals("tampung-1.bin", entries.get(0).name);
    assertEquals(10, entries.get(0).size);
  }

  @Test
  public void listAsksForTheAppDataFolderWithTheFieldsItParses() throws Exception {
    server.reply(200, "{\"files\":[]}");

    new DriveRemote("token").list();

    String request = server.requestLines.get(0);
    assertTrue(request, request.contains("spaces=appDataFolder"));
    assertTrue(request, request.contains("pageSize=100"));
    assertTrue(request, request.contains("fields=nextPageToken"));
  }

  @Test
  public void listPutsTheNewestNameFirst() throws Exception {
    server.reply(
        200,
        "{\"files\":["
            + marked("a", "tampung-a.bin", 1)
            + ","
            + marked("b", "tampung-b.bin", 2)
            + "]}");

    List<DriveRemote.Entry> entries = new DriveRemote("token").list();

    assertEquals("tampung-b.bin", entries.get(0).name);
    assertEquals("tampung-a.bin", entries.get(1).name);
  }

  @Test
  public void listFollowsTheNextPageToken() throws Exception {
    server.reply(200, "{\"files\":[" + marked("a", "tampung-a.bin", 1) + "],\"nextPageToken\":\"page two\"}");
    server.reply(200, "{\"files\":[" + marked("b", "tampung-b.bin", 2) + "]}");

    List<DriveRemote.Entry> entries = new DriveRemote("token").list();

    assertEquals(2, entries.size());
    assertEquals(2, server.requestLines.size());
    assertTrue(server.requestLines.get(1), server.requestLines.get(1).contains("pageToken=page+two"));
  }

  @Test
  public void listRefusesAHistoryThatPagesForever() throws Exception {
    server.reply(200, "{\"files\":[],\"nextPageToken\":\"same\"}");
    server.reply(200, "{\"files\":[],\"nextPageToken\":\"same\"}");

    expectRefusal(() -> new DriveRemote("token").list(), "Repeated history page");
  }

  @Test
  public void listRefusesMoreHistoryThanTheExperimentAllows() throws Exception {
    // One page cannot hold more than the response limit allows, so the count is reached across
    // pages: the same run that fills a page with entries is the one that has to stop.
    server.reply(200, "{\"files\":[" + manyMarked(5000) + "],\"nextPageToken\":\"two\"}");
    server.reply(200, "{\"files\":[" + manyMarked(5000) + "],\"nextPageToken\":\"three\"}");
    server.reply(200, "{\"files\":[" + manyMarked(1) + "]}");

    expectRefusal(() -> new DriveRemote("token").list(), "History too large");
  }

  /** Marked snapshots with the shortest fields the parser accepts, to fit many in one page. */
  private static String manyMarked(int count) {
    StringBuilder files = new StringBuilder();
    for (int i = 0; i < count; i++) {
      if (i > 0) files.append(',');
      files
          .append("{\"id\":\"s")
          .append(i)
          .append("\",\"size\":\"1\",\"appProperties\":{\"kind\":\"")
          .append(MARKER)
          .append("\"}}");
    }
    return files.toString();
  }

  @Test
  public void listRefusesAPageCountThatNeverSettles() throws Exception {
    for (int i = 0; i < 201; i++) {
      server.reply(200, "{\"files\":[],\"nextPageToken\":\"page-" + i + "\"}");
    }

    expectRefusal(() -> new DriveRemote("token").list(), "History too large");
  }

  @Test
  public void createSnapshotUploadsTheBytesAndReturnsTheIdGoogleGave() throws Exception {
    server.reply(200, "{\"files\":[]}");
    server.reply(200, "{\"id\":\"new-id\"}");
    byte[] bytes = SnapshotCodec.encode(LocalStore.fixtures());

    String id = new DriveRemote("token").createSnapshot(bytes);

    assertEquals("new-id", id);
    String upload = server.requestLines.get(1);
    assertTrue(upload, upload.startsWith("POST /upload/drive/v3/files?uploadType=multipart"));
    String body = server.requestBodies.get(1);
    assertTrue(body, body.contains(MARKER));
    assertTrue(body, body.contains("appDataFolder"));
    assertTrue(body, body.contains("application/octet-stream"));
  }

  @Test
  public void createSnapshotRefusesBytesThatAreNotASnapshot() throws Exception {
    expectRefusal(() -> new DriveRemote("token").createSnapshot(new byte[] {1, 2, 3}), "Invalid snapshot size");
    assertTrue(server.requestLines.isEmpty());
  }

  @Test
  public void createSnapshotRefusesToGoPastTheBudget() throws Exception {
    server.reply(200, "{\"files\":[" + marked("big", "tampung-big.bin", DriveRemote.BUDGET_BYTES) + "]}");

    expectRefusal(
        () -> new DriveRemote("token").createSnapshot(SnapshotCodec.encode(LocalStore.fixtures())),
        "1 MiB experiment budget reached");
  }

  @Test
  public void createSnapshotRefusesAHistoryEntryWithNoRealSize() throws Exception {
    server.reply(200, "{\"files\":[" + marked("odd", "tampung-odd.bin", -1) + "]}");

    expectRefusal(
        () -> new DriveRemote("token").createSnapshot(SnapshotCodec.encode(LocalStore.fixtures())),
        "Invalid history size");
  }

  @Test
  public void downloadRefusesASnapshotThatIsNotInTheHistory() throws Exception {
    server.reply(200, "{\"files\":[]}");

    expectRefusal(() -> new DriveRemote("token").download("missing"), "Snapshot not found");
  }

  @Test
  public void downloadReturnsTheBytesForAKnownSnapshot() throws Exception {
    byte[] bytes = SnapshotCodec.encode(LocalStore.fixtures());
    server.reply(
        200,
        "{\"files\":["
            + marked("earlier", "tampung-zzz-earlier.bin", 3)
            + ","
            + marked("known", "tampung-known.bin", bytes.length)
            + "]}");
    server.replyBytes(200, bytes);

    assertArrayEqualsInFull(bytes, new DriveRemote("token").download("known"));
    assertTrue(server.requestLines.get(1), server.requestLines.get(1).contains("alt=media"));
  }

  @Test
  public void downloadStopsAtTheSizeLimit() throws Exception {
    server.reply(200, "{\"files\":[" + marked("big", "tampung-big.bin", 1) + "]}");
    server.replyBytes(200, new byte[SnapshotCodec.MAX_BYTES + 1]);

    expectRefusal(() -> new DriveRemote("token").download("big"), "Download exceeds the allowed size");
  }

  @Test
  public void aDeniedAuthorizationIsReportedWithItsCode() throws Exception {
    server.reply(401, "{}");

    expectRefusal(() -> new DriveRemote("token").list(), "Google denied access (401)");
  }

  @Test
  public void aForbiddenAuthorizationIsReportedTheSameWay() throws Exception {
    server.reply(403, "{}");

    expectRefusal(() -> new DriveRemote("token").list(), "Google denied access (403)");
  }

  @Test
  public void aRateLimitIsNotRetried() throws Exception {
    server.reply(429, "{}");

    expectRefusal(() -> new DriveRemote("token").list(), "Google rate limit");
  }

  @Test
  public void anyOtherRefusalSaysAnUploadMayHaveArrived() throws Exception {
    server.reply(500, "{}");

    expectRefusal(() -> new DriveRemote("token").list(), "Google request failed (500)");
  }

  @Test
  public void theBearerTokenTravelsInTheHeaderRatherThanTheUrl() throws Exception {
    server.reply(200, "{\"files\":[]}");

    new DriveRemote("secret-token").list();

    String headers = String.join("\n", server.requestHeaders.get(0));
    assertTrue(headers, headers.contains("Authorization: Bearer secret-token"));
    assertFalse(server.requestLines.get(0).contains("secret-token"));
  }

  @Test
  public void aResponseWithNoFileListReadsAsNoSnapshots() throws Exception {
    server.reply(200, "{}");

    assertTrue(new DriveRemote("token").list().isEmpty());
  }

  @Test
  public void aStatusBelowTwoHundredIsRefusedRatherThanRead() throws Exception {
    server.reply(199, "{}");

    expectRefusal(() -> new DriveRemote("token").list(), "Google request failed (199)");
  }

  private static String marked(String id, String name, long size) {
    return "{\"id\":\""
        + id
        + "\",\"name\":\""
        + name
        + "\",\"size\":\""
        + size
        + "\",\"appProperties\":{\"kind\":\""
        + MARKER
        + "\"}}";
  }

  private static void assertArrayEqualsInFull(byte[] expected, byte[] actual) {
    assertEquals(expected.length, actual.length);
    for (int i = 0; i < expected.length; i++) {
      if (expected[i] != actual[i]) fail("Byte " + i + " differs");
    }
  }

  private interface Checked {
    void run() throws Exception;
  }

  private static void expectRefusal(Checked action, String messagePart) throws Exception {
    try {
      action.run();
    } catch (IOException expected) {
      assertTrue(expected.getMessage(), expected.getMessage().contains(messagePart));
      return;
    }
    fail("Expected the transport to refuse");
  }

  /** A loopback HTTP server that answers in the order the test queued its replies. */
  static final class StubServer implements Closeable {
    private final ServerSocket socket;
    private final Thread thread;
    final List<String> requestLines = Collections.synchronizedList(new ArrayList<>());
    final List<List<String>> requestHeaders = Collections.synchronizedList(new ArrayList<>());
    final List<String> requestBodies = Collections.synchronizedList(new ArrayList<>());
    private final BlockingQueue<Reply> replies = new LinkedBlockingQueue<>();
    private volatile boolean closed;

    StubServer() throws IOException {
      socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
      thread = new Thread(this::serve, "stub-server");
      thread.setDaemon(true);
      thread.start();
    }

    String base() {
      return "http://127.0.0.1:" + socket.getLocalPort();
    }

    void reply(int code, String body) {
      replies.add(new Reply(code, body.getBytes(StandardCharsets.UTF_8)));
    }

    void replyBytes(int code, byte[] body) {
      replies.add(new Reply(code, body));
    }

    @Override
    public void close() throws IOException {
      closed = true;
      socket.close();
    }

    private void serve() {
      while (!closed) {
        try (Socket client = socket.accept()) {
          handle(client);
        } catch (IOException stopped) {
          return;
        }
      }
    }

    private void handle(Socket client) throws IOException {
      InputStream in = client.getInputStream();
      String requestLine = readLine(in);
      int contentLength = 0;
      List<String> headers = new ArrayList<>();
      String line;
      while (!(line = readLine(in)).isEmpty()) {
        headers.add(line);
        if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
          contentLength = Integer.parseInt(line.substring("content-length:".length()).trim());
        }
      }
      byte[] body = new byte[contentLength];
      int read = 0;
      while (read < contentLength) {
        int n = in.read(body, read, contentLength - read);
        if (n < 0) break;
        read += n;
      }
      requestLines.add(requestLine);
      requestHeaders.add(headers);
      requestBodies.add(new String(body, StandardCharsets.UTF_8));
      Reply reply;
      try {
        reply = replies.poll(10, TimeUnit.SECONDS);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return;
      }
      if (reply == null) reply = new Reply(500, "no reply queued".getBytes(StandardCharsets.UTF_8));
      OutputStream out = client.getOutputStream();
      out.write(
          ("HTTP/1.1 "
                  + reply.code
                  + " STUB\r\nContent-Type: application/json\r\nContent-Length: "
                  + reply.body.length
                  + "\r\nConnection: close\r\n\r\n")
              .getBytes(StandardCharsets.UTF_8));
      out.write(reply.body);
      out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
      StringBuilder line = new StringBuilder();
      int c;
      while ((c = in.read()) != -1) {
        if (c == '\n') break;
        if (c != '\r') line.append((char) c);
      }
      return line.toString();
    }

    private static final class Reply {
      final int code;
      final byte[] body;

      Reply(int code, byte[] body) {
        this.code = code;
        this.body = body;
      }
    }
  }
}

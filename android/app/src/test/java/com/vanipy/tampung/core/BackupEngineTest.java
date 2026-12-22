package com.vanipy.tampung.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/**
 * The backup semantics, moved from `tests/CoreTest.java` into the measured suite.
 *
 * <p>The transport is a fake on purpose: this layer's job is what happens to the local notes when the
 * remote answers, refuses, corrupts or is absent, and none of that needs an account or a network.
 */
public class BackupEngineTest {

  private static List<SnapshotCodec.Note> sample() {
    return Arrays.asList(
        new SnapshotCodec.Note("dummy-1", "Synthetic note only"),
        new SnapshotCodec.Note("dummy-2", "Uji cadangan \uD83D\uDCE6\nbaris dua"));
  }

  /** A remote and a local store in memory, with the failure modes the engine has to survive. */
  private static class Fake implements BackupEngine.Remote, BackupEngine.Local {
    List<SnapshotCodec.Note> local = sample();
    final Map<String, byte[]> remote = new HashMap<>();
    boolean offline, corrupt, deny, localFailure;
    int writes;

    @Override
    public String createSnapshot(byte[] bytes) throws Exception {
      if (offline || deny) throw new IOException("Unavailable or consent revoked");
      String id = "fake-" + (remote.size() + 1);
      remote.put(id, bytes.clone());
      return id;
    }

    @Override
    public byte[] download(String id) throws Exception {
      if (offline || deny) throw new IOException("Unavailable or consent revoked");
      byte[] result = remote.get(id);
      if (result == null) throw new IOException("Not found");
      result = result.clone();
      if (corrupt) result[result.length - 1] ^= 1;
      return result;
    }

    @Override
    public List<SnapshotCodec.Note> read() {
      return local;
    }

    @Override
    public void replaceAtomically(List<SnapshotCodec.Note> notes) throws Exception {
      if (localFailure) throw new IOException("Storage write failed before commit");
      local = new ArrayList<>(notes);
      writes++;
    }

    BackupEngine engine() {
      return new BackupEngine(this, this);
    }
  }

  @Test
  public void aSnapshotRoundTripsThroughUtf8() throws Exception {
    assertEquals(sample(), SnapshotCodec.decode(SnapshotCodec.encode(sample())));
  }

  @Test
  public void anEmptySnapshotRoundTrips() throws Exception {
    assertTrue(SnapshotCodec.decode(SnapshotCodec.encode(Collections.emptyList())).isEmpty());
  }

  @Test
  public void corruptedBytesAreRefused() throws Exception {
    byte[] bytes = SnapshotCodec.encode(sample());
    bytes[16] ^= 1;
    expectRefusal(() -> SnapshotCodec.decode(bytes));
  }

  @Test
  public void truncatedBytesAreRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.decode(new byte[20]));
  }

  @Test
  public void oversizedInputIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.decode(new byte[65537]));
  }

  @Test
  public void duplicateIdsAreRefused() throws Exception {
    expectRefusal(
        () ->
            SnapshotCodec.encode(
                Arrays.asList(
                    new SnapshotCodec.Note("same", "one"), new SnapshotCodec.Note("same", "two"))));
  }

  @Test
  public void moreNotesThanTheFormatAllowsIsRefused() throws Exception {
    List<SnapshotCodec.Note> notes = new ArrayList<>();
    for (int i = 0; i < 101; i++) notes.add(new SnapshotCodec.Note("n" + i, "x"));
    expectRefusal(() -> SnapshotCodec.encode(notes));
  }

  @Test
  public void anUnsupportedSchemaIsRefusedEvenWithAValidChecksum() throws Exception {
    byte[] bytes = SnapshotCodec.encode(sample());
    bytes[7] = 2;
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(bytes, bytes.length - 32));
    System.arraycopy(digest, 0, bytes, bytes.length - 32, 32);
    expectRefusal(() -> SnapshotCodec.decode(bytes));
  }

  @Test
  public void aBackupAndRestoreBringsEveryFieldBack() throws Exception {
    Fake fake = new Fake();
    String id = fake.engine().backup();
    fake.local = Collections.emptyList();

    fake.engine().restore(id);

    assertEquals(sample(), fake.local);
    assertEquals(1, fake.writes);
  }

  @Test
  public void eachBackupIsItsOwnSnapshot() throws Exception {
    Fake fake = new Fake();

    String one = fake.engine().backup();
    String two = fake.engine().backup();

    assertNotEquals(one, two);
    assertEquals(2, fake.remote.size());
  }

  @Test
  public void anOfflineBackupLeavesTheLocalNotesAlone() throws Exception {
    Fake fake = new Fake();
    fake.offline = true;

    expectRefusal(() -> fake.engine().backup());

    assertEquals(sample(), fake.local);
    assertTrue(fake.remote.isEmpty());
  }

  @Test
  public void aRestoreWithConsentRevokedLeavesTheLocalNotesAlone() throws Exception {
    Fake fake = new Fake();
    String id = fake.engine().backup();
    fake.deny = true;

    expectRefusal(() -> fake.engine().restore(id));

    assertEquals(0, fake.writes);
    assertEquals(sample(), fake.local);
  }

  @Test
  public void aCorruptRestoreLeavesTheLocalNotesAlone() throws Exception {
    Fake fake = new Fake();
    String id = fake.engine().backup();
    fake.corrupt = true;

    expectRefusal(() -> fake.engine().restore(id));

    assertEquals(0, fake.writes);
  }

  @Test
  public void aCorruptUploadIsCaughtBeforeItIsTrusted() throws Exception {
    Fake fake = new Fake();
    fake.corrupt = true;

    expectRefusal(() -> fake.engine().backup());

    assertEquals(sample(), fake.local);
  }

  @Test
  public void aFailedLocalWriteLeavesTheOldNotesInPlace() throws Exception {
    Fake fake = new Fake();
    String id = fake.engine().backup();
    fake.local = Collections.emptyList();
    fake.localFailure = true;

    expectRefusal(() -> fake.engine().restore(id));

    assertTrue(fake.local.isEmpty());
    assertEquals(0, fake.writes);
  }

  @Test
  public void aSnapshotThatIsNotThereLeavesTheLocalNotesAlone() throws Exception {
    Fake fake = new Fake();

    expectRefusal(() -> fake.engine().restore("missing"));

    assertEquals(0, fake.writes);
  }

  private interface Checked {
    void run() throws Exception;
  }

  private static void expectRefusal(Checked action) throws Exception {
    try {
      action.run();
    } catch (IOException expected) {
      return;
    }
    fail("Expected the engine to refuse");
  }

  /** The codec's own refusal, used where the engine is not in the way. */
  private static void expectCodecRefusal(Checked action) throws Exception {
    try {
      action.run();
    } catch (IOException expected) {
      return;
    }
    fail("Expected the codec to refuse");
  }

  @Test
  public void theCodecRefusesAnEmptyInput() throws Exception {
    expectCodecRefusal(() -> SnapshotCodec.decode(new byte[0]));
  }

  @Test
  public void aNoteIsComparedByItsFields() {
    assertEquals(new SnapshotCodec.Note("a", "b"), new SnapshotCodec.Note("a", "b"));
    assertNotEquals(new SnapshotCodec.Note("a", "b"), new SnapshotCodec.Note("a", "c"));
  }

  @Test
  public void anEmptySnapshotEncodesToBytesTheDecoderAccepts() throws Exception {
    byte[] bytes = SnapshotCodec.encode(Collections.emptyList());
    assertTrue(bytes.length > 32);
    assertArrayEquals(bytes, SnapshotCodec.encode(SnapshotCodec.decode(bytes)));
  }
}

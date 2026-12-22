package com.vanipy.tampung.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

/**
 * The codec's refusals, one case per way a byte array can be wrong.
 *
 * <p>The format is a 12 byte header, the note bodies, and a SHA-256 over both. Every refusal here is
 * a payload built by hand and sealed with a correct checksum, so the refusal comes from the field
 * being wrong rather than from the checksum hiding it. That is the difference between a snapshot
 * this app refuses and one an attacker could steer past the size and count limits.
 */
public class SnapshotCodecTest {

  private static final int MAGIC = 0x44535031;
  private static final int VERSION = 1;

  @Test
  public void theCodecIsNotInstantiable() throws Exception {
    java.lang.reflect.Constructor<SnapshotCodec> constructor =
        SnapshotCodec.class.getDeclaredConstructor();
    constructor.setAccessible(true);

    try {
      constructor.newInstance();
      fail("Expected the codec to refuse construction");
    } catch (java.lang.reflect.InvocationTargetException expected) {
      assertTrue(expected.getCause() instanceof AssertionError);
    }
  }

  @Test
  public void aNoteIsNotEqualToOneThatIsNotANote() {
    SnapshotCodec.Note note = new SnapshotCodec.Note("a", "b");

    assertFalse(note.equals("not a note"));
    assertFalse(note.equals(null));
    assertNotEquals(note, new SnapshotCodec.Note("other", "b"));
    assertNotEquals(note, new SnapshotCodec.Note("a", "other"));
    assertEquals(note, note);
  }

  @Test
  public void twoEqualNotesCollapseInASet() {
    Set<SnapshotCodec.Note> notes = new HashSet<>();

    notes.add(new SnapshotCodec.Note("a", "b"));
    notes.add(new SnapshotCodec.Note("a", "b"));

    assertEquals(1, notes.size());
    assertEquals(
        new SnapshotCodec.Note("a", "b").hashCode(), new SnapshotCodec.Note("a", "b").hashCode());
  }

  @Test
  public void aMissingInputIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.decode(null));
  }

  @Test
  public void anInputShorterThanTheHeaderAndChecksumIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.decode(new byte[43]));
  }

  @Test
  public void anInputLargerThanTheFormatAllowsIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.decode(new byte[SnapshotCodec.MAX_BYTES + 1]));
  }

  @Test
  public void aWrongMagicIsRefused() throws Exception {
    byte[] snapshot = seal(header(MAGIC + 1, VERSION, 0));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void aWrongVersionIsRefused() throws Exception {
    byte[] snapshot = seal(header(MAGIC, VERSION + 1, 0));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void aNegativeNoteCountIsRefused() throws Exception {
    byte[] snapshot = seal(header(MAGIC, VERSION, -1));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void aNoteCountAboveTheLimitIsRefused() throws Exception {
    byte[] snapshot = seal(header(MAGIC, VERSION, SnapshotCodec.MAX_NOTES + 1));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void bytesAfterTheLastNoteAreRefused() throws Exception {
    byte[] payload = concat(header(MAGIC, VERSION, 0), new byte[] {7});
    byte[] snapshot = seal(payload);

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void aTextLengthBelowZeroIsRefused() throws Exception {
    byte[] snapshot = seal(concat(header(MAGIC, VERSION, 1), int32(-1)));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void aTextLengthAboveTheLimitIsRefused() throws Exception {
    byte[] body = new byte[8193];
    Arrays.fill(body, (byte) 'x');
    byte[] snapshot = seal(concat(header(MAGIC, VERSION, 1), int32(8193), body));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void aTextLengthLongerThanTheBytesLeftIsRefused() throws Exception {
    byte[] snapshot = seal(concat(header(MAGIC, VERSION, 1), int32(5), new byte[] {'a', 'b'}));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void textThatIsNotUtf8IsRefused() throws Exception {
    byte[] body = new byte[] {(byte) 0xff, (byte) 0xfe};
    byte[] snapshot = seal(concat(header(MAGIC, VERSION, 1), int32(2), body));

    expectRefusal(() -> SnapshotCodec.decode(snapshot));
  }

  @Test
  public void aNullNoteListIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.encode(null));
  }

  @Test
  public void aNullNoteInTheListIsRefused() throws Exception {
    List<SnapshotCodec.Note> notes = new ArrayList<>();
    notes.add(new SnapshotCodec.Note("dummy-1", "text"));
    notes.add(null);

    expectRefusal(() -> SnapshotCodec.encode(notes));
  }

  @Test
  public void aNoteWithNoIdIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.encode(list(new SnapshotCodec.Note(null, "text"))));
  }

  @Test
  public void aNoteWithNoTextIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.encode(list(new SnapshotCodec.Note("dummy-1", null))));
  }

  @Test
  public void aNoteWithAnEmptyIdIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.encode(list(new SnapshotCodec.Note("", "text"))));
  }

  @Test
  public void anIdLongerThanTheLimitIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.encode(list(new SnapshotCodec.Note(repeat('i', 129), "t"))));
  }

  @Test
  public void aTextLongerThanTheLimitIsRefused() throws Exception {
    expectRefusal(() -> SnapshotCodec.encode(list(new SnapshotCodec.Note("dummy-1", repeat('t', 8193)))));
  }

  @Test
  public void aSnapshotThatExceedsTheSizeLimitIsRefused() throws Exception {
    List<SnapshotCodec.Note> notes = new ArrayList<>();
    for (int i = 0; i < SnapshotCodec.MAX_NOTES; i++) {
      notes.add(new SnapshotCodec.Note("note-" + i, repeat('x', 8000)));
    }

    expectRefusal(() -> SnapshotCodec.encode(notes));
  }

  @Test
  public void aNoteAtTheTextLimitRoundTrips() throws Exception {
    SnapshotCodec.Note note = new SnapshotCodec.Note(repeat('i', 128), repeat('t', 8192));

    List<SnapshotCodec.Note> decoded = SnapshotCodec.decode(SnapshotCodec.encode(list(note)));

    assertEquals(list(note), decoded);
  }

  @Test
  public void theDecodedListCannotBeChanged() throws Exception {
    List<SnapshotCodec.Note> decoded =
        SnapshotCodec.decode(SnapshotCodec.encode(list(new SnapshotCodec.Note("a", "b"))));

    try {
      decoded.add(new SnapshotCodec.Note("c", "d"));
      fail("Expected the decoded list to be unmodifiable");
    } catch (UnsupportedOperationException expected) {
      assertEquals(1, decoded.size());
      assertTrue(decoded.get(0).id.equals("a"));
    }
  }

  private static List<SnapshotCodec.Note> list(SnapshotCodec.Note note) {
    return new ArrayList<>(Arrays.asList(note));
  }

  private static String repeat(char c, int count) {
    char[] chars = new char[count];
    Arrays.fill(chars, c);
    return new String(chars);
  }

  private static byte[] header(int magic, int version, int count) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(bytes);
    out.writeInt(magic);
    out.writeInt(version);
    out.writeInt(count);
    out.flush();
    return bytes.toByteArray();
  }

  private static byte[] int32(int value) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    new DataOutputStream(bytes).writeInt(value);
    return bytes.toByteArray();
  }

  private static byte[] concat(byte[]... parts) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    for (byte[] part : parts) bytes.write(part);
    return bytes.toByteArray();
  }

  /** The payload with a correct checksum, so only the field under test can be what is refused. */
  private static byte[] seal(byte[] payload) throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(payload);
    byte[] snapshot = Arrays.copyOf(payload, payload.length + 32);
    System.arraycopy(digest, 0, snapshot, payload.length, 32);
    return snapshot;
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
    fail("Expected the codec to refuse");
  }
}

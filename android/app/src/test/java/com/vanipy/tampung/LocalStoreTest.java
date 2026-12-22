package com.vanipy.tampung;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.util.AtomicFile;

import com.vanipy.tampung.core.SnapshotCodec;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * The local store: a single atomic file, replaced whole or not at all.
 *
 * <p>Robolectric is here for {@link AtomicFile}, which is the Android class that gives the replace
 * its all-or-nothing property. The file itself lives in a temporary directory, so these tests read
 * and write real bytes rather than a mock of them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LocalStoreTest {

  @Rule public TemporaryFolder folder = new TemporaryFolder();

  private static List<SnapshotCodec.Note> notes() {
    return Arrays.asList(
        new SnapshotCodec.Note("dummy-1", "Synthetic note: green box"),
        new SnapshotCodec.Note("dummy-2", "Uji cadangan. Dummy data only."));
  }

  @Test
  public void aDirectoryWithNoFileReadsAsEmpty() throws Exception {
    LocalStore store = new LocalStore(folder.newFolder("fresh"));

    assertTrue(store.read().isEmpty());
  }

  @Test
  public void whatIsWrittenIsWhatIsReadBack() throws Exception {
    LocalStore store = new LocalStore(folder.newFolder("store"));

    store.replaceAtomically(notes());

    assertEquals(notes(), store.read());
  }

  @Test
  public void replacingWithNothingLeavesAReadableEmptyStore() throws Exception {
    LocalStore store = new LocalStore(folder.newFolder("store"));
    store.replaceAtomically(notes());

    store.replaceAtomically(Collections.emptyList());

    assertTrue(store.read().isEmpty());
  }

  @Test
  public void theSecondWriteReplacesTheFirstRatherThanAppending() throws Exception {
    LocalStore store = new LocalStore(folder.newFolder("store"));
    store.replaceAtomically(notes());

    store.replaceAtomically(Collections.singletonList(new SnapshotCodec.Note("only", "one")));

    assertEquals(Collections.singletonList(new SnapshotCodec.Note("only", "one")), store.read());
  }

  @Test
  public void aCorruptFileIsRefusedRatherThanReadAsNotes() throws Exception {
    File dir = folder.newFolder("store");
    LocalStore store = new LocalStore(dir);
    store.replaceAtomically(notes());
    File file = new File(dir, "dummy-notes.bin");
    byte[] bytes = java.nio.file.Files.readAllBytes(file.toPath());
    bytes[20] ^= 1;
    java.nio.file.Files.write(file.toPath(), bytes);

    try {
      store.read();
      fail("Expected the store to refuse a corrupt file");
    } catch (IOException expected) {
      assertTrue(expected.getMessage().contains("checksum"));
    }
  }

  @Test
  public void anEmptyFileIsRefused() throws Exception {
    File dir = folder.newFolder("store");
    assertTrue(new File(dir, "dummy-notes.bin").createNewFile());

    try {
      new LocalStore(dir).read();
      fail("Expected the store to refuse an empty file");
    } catch (IOException expected) {
      assertEquals("Invalid snapshot size", expected.getMessage());
    }
  }

  @Test
  public void aWriteThatCannotStartIsRefusedBeforeAnythingIsOpened() throws Exception {
    File dir = folder.newFolder("store");
    AtomicFile refusing =
        new AtomicFile(new File(dir, "dummy-notes.bin")) {
          @Override
          public FileOutputStream startWrite() throws IOException {
            throw new IOException("no space left");
          }
        };
    LocalStore store = new LocalStore(refusing);

    try {
      store.replaceAtomically(notes());
      fail("Expected the write to fail");
    } catch (IOException expected) {
      assertEquals("no space left", expected.getMessage());
    }

    assertTrue(store.read().isEmpty());
  }

  @Test
  public void aWriteThatFailsAtTheEndIsRolledBack() throws Exception {
    File dir = folder.newFolder("store");
    AtomicFile failing =
        new AtomicFile(new File(dir, "dummy-notes.bin")) {
          @Override
          public void finishWrite(FileOutputStream out) {
            throw new IllegalStateException("sync failed");
          }
        };
    LocalStore store = new LocalStore(failing);

    try {
      store.replaceAtomically(notes());
      fail("Expected the write to fail");
    } catch (IllegalStateException expected) {
      assertEquals("sync failed", expected.getMessage());
    }

    // The rollback deletes the half-written file, so the store still reads as empty, not corrupt.
    assertTrue(store.read().isEmpty());
  }

  @Test
  public void aReadStopsAtTheByteLimit() throws Exception {
    byte[] oversized = new byte[SnapshotCodec.MAX_BYTES + 1];

    try {
      LocalStore.readBounded(new ByteArrayInputStream(oversized), SnapshotCodec.MAX_BYTES);
      fail("Expected the read to stop at the limit");
    } catch (IOException expected) {
      assertEquals("Download exceeds the allowed size", expected.getMessage());
    }
  }

  @Test
  public void aReadOfExactlyTheLimitIsAccepted() throws Exception {
    byte[] exact = new byte[SnapshotCodec.MAX_BYTES];

    assertArrayEquals(exact, LocalStore.readBounded(new ByteArrayInputStream(exact), exact.length));
  }

  @Test
  public void aReadOfNothingIsEmpty() throws Exception {
    assertArrayEquals(new byte[0], LocalStore.readBounded(new ByteArrayInputStream(new byte[0]), 16));
  }

  @Test
  public void theFixturesAreTheTwoDummyNotes() throws Exception {
    List<SnapshotCodec.Note> fixtures = LocalStore.fixtures();

    assertEquals(2, fixtures.size());
    assertEquals("dummy-1", fixtures.get(0).id);
    assertEquals("dummy-2", fixtures.get(1).id);
    assertTrue(SnapshotCodec.encode(new ArrayList<>(fixtures)).length > 32);
  }
}

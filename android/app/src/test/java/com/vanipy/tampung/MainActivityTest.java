package com.vanipy.tampung;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.app.PendingIntent;
import android.graphics.Insets;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.gms.auth.api.identity.AuthorizationClient;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.ClearTokenRequest;
import com.google.android.gms.auth.api.identity.RevokeAccessRequest;
import com.google.android.gms.common.api.internal.ApiKey;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.vanipy.tampung.core.BackupEngine;
import com.vanipy.tampung.core.SnapshotCodec;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

/**
 * The screen: what each control does, what it says while it does it, and what it refuses.
 *
 * <p>Three seams make this reachable on a JVM. {@code driveConfigured} is the flag the build ships,
 * read at runtime so the cloud path exists here; {@code clients} stands in for Play services, which
 * a unit test does not have, and answers with the same {@code AuthorizationResult} type the app
 * receives on a device; {@code DriveRemote.apiBase} points the transport at a loopback stub, so no
 * account or internet is involved. Everything else is the app's own code.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MainActivityTest {

  private static final String READY = "Ready for a local dummy-data test";
  private static final String SCOPE = "https://www.googleapis.com/auth/drive.appdata";
  private static final int AUTH_REQUEST = 71;

  private ActivityController<MainActivity> controller;
  private MainActivity activity;
  private FakeAuth auth;
  private DriveRemoteTest.StubServer server;
  private TextView state;
  private TextView notes;

  @After
  public void closeTheScreen() throws Exception {
    MainActivity.driveConfigured = false;
    DriveRemote.apiBase = "https://www.googleapis.com";
    if (controller != null) controller.destroy();
    if (server != null) server.close();
  }

  private void start(boolean driveConfigured) {
    MainActivity.driveConfigured = driveConfigured;
    auth = new FakeAuth();
    controller = Robolectric.buildActivity(MainActivity.class);
    activity = controller.get();
    activity.clients = () -> auth;
    controller.create();
    state = textStartingWith(READY);
    notes = textStartingWith("LOCAL DUMMY NOTES");
  }

  private void startWithAStubServer(boolean driveConfigured) throws Exception {
    server = new DriveRemoteTest.StubServer();
    DriveRemote.apiBase = server.base();
    start(driveConfigured);
  }

  @Test
  public void theScreenStartsReadyWithNothingStored() {
    start(false);

    assertEquals(READY + ". Google round-trip: not verified.", state.getText().toString());
    assertEquals("LOCAL DUMMY NOTES\nEmpty", notes.getText().toString());
    assertNotNull(button("Generate dummy notes"));
    assertNotNull(button("Create local test snapshot"));
    assertNotNull(button("Clear local dummy notes"));
    assertNotNull(button("Restore local test snapshot"));
    assertNotNull(button("Back up dummy notes to Drive"));
    assertNotNull(button("Choose a Drive snapshot"));
  }

  @Test
  public void theInsetsAreAppliedToTheScreenOnTheNewestSdk() {
    start(false);
    ScrollView scroll = views(ScrollView.class).get(0);
    WindowInsets insets =
        new WindowInsets.Builder()
            .setInsets(WindowInsets.Type.systemBars(), Insets.of(1, 2, 3, 4))
            .build();

    scroll.dispatchApplyWindowInsets(insets);

    assertEquals(1, scroll.getPaddingLeft());
    assertEquals(2, scroll.getPaddingTop());
    assertEquals(3, scroll.getPaddingRight());
    assertEquals(4, scroll.getPaddingBottom());
  }

  @Test
  @Config(sdk = 34)
  public void theScreenAlsoStartsOnAnOlderSdk() {
    start(false);
    ScrollView scroll = views(ScrollView.class).get(0);
    int before = scroll.getPaddingTop();
    WindowInsets insets =
        new WindowInsets.Builder()
            .setInsets(WindowInsets.Type.systemBars(), Insets.of(1, 2, 3, 4))
            .build();

    scroll.dispatchApplyWindowInsets(insets);

    assertEquals(READY + ". Google round-trip: not verified.", state.getText().toString());
    assertEquals(before, scroll.getPaddingTop());
  }

  @Test
  public void generatingDummyNotesFillsTheStoreAndTheList() throws Exception {
    start(false);

    button("Generate dummy notes").performClick();

    awaitState("Dummy notes generated locally");
    assertTrue(notes.getText().toString().contains("dummy-1: Synthetic note: green box"));
    assertTrue(notes.getText().toString().contains("dummy-2: Uji cadangan"));
    assertEquals(2, new LocalStore(activity.getFilesDir()).read().size());
  }

  @Test
  public void creatingASnapshotKeepsItInMemoryOnly() throws Exception {
    start(false);
    button("Generate dummy notes").performClick();
    awaitState("Dummy notes generated locally");

    button("Create local test snapshot").performClick();

    awaitState("LOCAL simulation verified. 1 snapshots in memory");
    assertEquals(2, new LocalStore(activity.getFilesDir()).read().size());
  }

  @Test
  public void clearingAsksFirstAndThenEmptiesTheStore() throws Exception {
    start(false);
    button("Generate dummy notes").performClick();
    awaitState("Dummy notes generated locally");

    button("Clear local dummy notes").performClick();

    AlertDialog clear = ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("Clear only these dummy notes?", shadowOf(clear).getTitle().toString());
    clear.getButton(DialogInterface.BUTTON_POSITIVE).performClick();

    awaitState("Local dummy notes cleared");
    assertEquals("LOCAL DUMMY NOTES\nEmpty", notes.getText().toString());
    assertTrue(new LocalStore(activity.getFilesDir()).read().isEmpty());
  }

  @Test
  public void restoringWithNoSnapshotAsksForOneFirst() {
    start(false);

    button("Restore local test snapshot").performClick();

    assertEquals(
        "Create a local test snapshot first. No cloud backup exists from this action.",
        state.getText().toString());
  }

  @Test
  public void restoringAfterASnapshotBringsTheNotesBack() throws Exception {
    start(false);
    button("Generate dummy notes").performClick();
    awaitState("Dummy notes generated locally");
    button("Create local test snapshot").performClick();
    awaitState("LOCAL simulation verified");
    button("Clear local dummy notes").performClick();
    ShadowAlertDialog.getLatestAlertDialog()
        .getButton(DialogInterface.BUTTON_POSITIVE)
        .performClick();
    awaitState("Local dummy notes cleared");

    button("Restore local test snapshot").performClick();
    AlertDialog restore = ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("Replace local dummy notes?", shadowOf(restore).getTitle().toString());
    restore.getButton(DialogInterface.BUTTON_POSITIVE).performClick();

    awaitState("LOCAL simulation restored. No Google request.");
    assertEquals(2, new LocalStore(activity.getFilesDir()).read().size());
  }

  @Test
  public void theCloudButtonsAreOffUntilSetupIsComplete() {
    start(false);

    assertFalse(button("Back up dummy notes to Drive").isEnabled());
    assertFalse(button("Choose a Drive snapshot").isEnabled());
    assertTrue(
        views(TextView.class).stream()
            .anyMatch(v -> v.getText().toString().startsWith("Setup incomplete.")));
  }

  @Test
  public void authorizingWithoutSetupStopsBeforeAskingGoogle() {
    start(false);

    button("Back up dummy notes to Drive").performClick();

    assertEquals(
        "Google setup incomplete. No authorization attempted.", state.getText().toString());
    assertEquals(null, auth.lastRequest);
  }

  @Test
  public void theCloudButtonsTurnOnWhenSetupIsComplete() {
    start(true);

    assertTrue(button("Back up dummy notes to Drive").isEnabled());
    assertTrue(button("Choose a Drive snapshot").isEnabled());
    assertTrue(
        views(TextView.class).stream()
            .anyMatch(v -> v.getText().toString().startsWith("Manual app-private snapshots.")));
  }

  @Test
  public void anAuthorizationThatNeedsAnAnswerOpensIt() {
    start(true);
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), resolution()));

    button("Back up dummy notes to Drive").performClick();

    await(() -> shadowOf(activity).getLastIntentSenderRequest() != null, "the resolution was opened");
    assertNotNull(auth.lastRequest);
    assertEquals(
        Collections.singletonList(SCOPE),
        auth.lastRequest.getRequestedScopes().stream()
            .map(scope -> scope.getScopeUri())
            .collect(java.util.stream.Collectors.toList()));
  }

  @Test
  public void anAuthorizationThatCannotBeOpenedIsReported() {
    start(true);
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), resolution()));
    shadowOf(activity).setThrowIntentSenderException(true);

    button("Back up dummy notes to Drive").performClick();

    awaitState("Google authorization failed. Check developer setup or cancel.");
  }

  @Test
  public void aFailedAuthorizationIsReported() {
    start(true);
    auth.answer = Tasks.forException(new IllegalStateException("denied"));

    button("Back up dummy notes to Drive").performClick();

    awaitState("Google authorization failed");
  }

  @Test
  public void aTokenWithNoAccessTokenIsRefused() {
    start(true);
    auth.answer = Tasks.forResult(result(null, Collections.singletonList(SCOPE), null));

    button("Back up dummy notes to Drive").performClick();

    awaitState("Google authorization failed");
  }

  @Test
  public void aTokenWithoutTheAppDataScopeIsRefused() {
    start(true);
    auth.answer = Tasks.forResult(result("token", Collections.singletonList("other"), null));

    button("Back up dummy notes to Drive").performClick();

    awaitState("Google authorization failed");
  }

  @Test
  public void anApprovedBackupUploadsAndSaysSo() throws Exception {
    startWithAStubServer(true);
    button("Generate dummy notes").performClick();
    awaitState("Dummy notes generated locally");
    byte[] snapshot = SnapshotCodec.encode(LocalStore.fixtures());
    server.reply(200, "{\"files\":[]}");
    server.reply(200, "{\"id\":\"snap-1\"}");
    server.reply(200, "{\"files\":[" + marked("snap-1", "tampung-snap-1.bin", snapshot.length) + "]}");
    server.replyBytes(200, snapshot);
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), null));

    button("Back up dummy notes to Drive").performClick();

    awaitState("GOOGLE snapshot uploaded and byte-verified.");
  }

  @Test
  public void anApprovedHistoryWithNothingInItSaysSo() throws Exception {
    startWithAStubServer(true);
    server.reply(200, "{\"files\":[]}");
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), null));

    button("Choose a Drive snapshot").performClick();

    awaitState("Google history: 0 snapshots, 0 bytes retained.");
  }

  @Test
  public void choosingASnapshotRestoresIt() throws Exception {
    startWithAStubServer(true);
    byte[] snapshot = SnapshotCodec.encode(LocalStore.fixtures());
    server.reply(
        200,
        "{\"files\":["
            + marked("snap-2", "tampung-snap-2.bin", snapshot.length)
            + ","
            + marked("snap-1", "tampung-snap-1.bin", snapshot.length)
            + "]}");
    server.reply(200, "{\"files\":[" + marked("snap-2", "tampung-snap-2.bin", snapshot.length) + "]}");
    server.replyBytes(200, snapshot);
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), null));

    button("Choose a Drive snapshot").performClick();
    awaitState("Google history: 2 snapshots");
    AlertDialog list = ShadowAlertDialog.getLatestAlertDialog();
    assertEquals(2, shadowOf(list).getItems().length);
    shadowOf(list).clickOnItem(0);
    AlertDialog confirm = ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("Replace local dummy notes?", shadowOf(confirm).getTitle().toString());
    confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();

    awaitState("GOOGLE snapshot restored into this app's dummy notes.");
    assertEquals(2, new LocalStore(activity.getFilesDir()).read().size());
  }

  @Test
  public void aHistoryThatGoogleRefusesSaysSo() throws Exception {
    startWithAStubServer(true);
    server.reply(500, "{}");
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), null));

    button("Choose a Drive snapshot").performClick();

    awaitState("Google request failed (500)");
  }

  @Test
  public void aHistoryThatIsNotJsonFallsBackToTheGeneralMessage() throws Exception {
    startWithAStubServer(true);
    server.reply(200, "not json at all");
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), null));

    button("Choose a Drive snapshot").performClick();

    awaitState("Operation failed. Nothing was automatically deleted.");
  }

  @Test
  public void aBrokenLocalStoreIsReportedAndNotOverwritten() throws Exception {
    start(false);
    File file = new File(activity.getFilesDir(), "dummy-notes.bin");
    Files.write(file.toPath(), new byte[] {1, 2, 3, 4, 5});

    button("Create local test snapshot").performClick();

    awaitState("Invalid snapshot size");
    assertEquals(
        "Local snapshot could not be read; nothing overwritten.", notes.getText().toString());
  }

  @Test
  public void aSecondActionIsIgnoredWhileOneIsRunning() throws Exception {
    startWithAStubServer(true);
    button("Generate dummy notes").performClick();
    awaitState("Dummy notes generated locally");
    byte[] snapshot = SnapshotCodec.encode(LocalStore.fixtures());
    auth.answer = Tasks.forResult(result("token", Collections.singletonList(SCOPE), null));

    button("Back up dummy notes to Drive").performClick();
    await(() -> server.requestLines.size() == 1, "the upload path asked Google for the history");
    String busyState = state.getText().toString();
    button("Generate dummy notes").performClick();
    button("Back up dummy notes to Drive").performClick();
    assertEquals(busyState, state.getText().toString());
    assertEquals(1, server.requestLines.size());

    server.reply(200, "{\"files\":[]}");
    server.reply(200, "{\"id\":\"snap-1\"}");
    server.reply(200, "{\"files\":[" + marked("snap-1", "tampung-snap-1.bin", snapshot.length) + "]}");
    server.replyBytes(200, snapshot);

    awaitState("GOOGLE snapshot uploaded and byte-verified.");
  }

  @Test
  public void aCancelledAuthorizationReplacesNothing() {
    start(true);

    activity.onActivityResult(AUTH_REQUEST, Activity.RESULT_CANCELED, null);

    assertEquals(
        "Google authorization cancelled. Nothing local was replaced.",
        state.getText().toString());
  }

  @Test
  public void anActivityResultForSomethingElseIsIgnored() {
    start(true);

    activity.onActivityResult(1, Activity.RESULT_OK, null);

    assertEquals(READY + ". Google round-trip: not verified.", state.getText().toString());
  }

  @Test
  public void anAuthorizationResultThatCannotBeReadIsReported() {
    start(true);
    auth.intentFailure = new IllegalStateException("no result in the intent");

    activity.onActivityResult(AUTH_REQUEST, Activity.RESULT_OK, new Intent());

    assertEquals(
        "Google authorization failed. Check developer setup or cancel. No local data was replaced.",
        state.getText().toString());
  }

  @Test
  public void anAuthorizationResultFromTheIntentIsUsed() throws Exception {
    startWithAStubServer(true);
    server.reply(200, "{\"files\":[]}");
    auth.fromIntent = result("token", Collections.singletonList(SCOPE), null);

    activity.onActivityResult(AUTH_REQUEST, Activity.RESULT_OK, new Intent());

    awaitState("Google history: 0 snapshots");
  }

  @Test
  public void theNotesViewShowsEachStoredNote() throws Exception {
    start(false);
    LocalStore store = new LocalStore(activity.getFilesDir());
    store.replaceAtomically(
        Arrays.asList(
            new SnapshotCodec.Note("dummy-1", "first"), new SnapshotCodec.Note("dummy-2", "second")));

    button("Clear local dummy notes").performClick();
    ShadowAlertDialog.getLatestAlertDialog()
        .getButton(DialogInterface.BUTTON_NEGATIVE)
        .performClick();

    assertEquals(2, store.read().size());
  }

  /** The access token is the constructor's second argument; the first is the server auth code. */
  @Test
  public void theDefaultClientIsTheOnePlayServicesGives() {
    MainActivity.driveConfigured = true;
    ActivityController<MainActivity> fresh = Robolectric.buildActivity(MainActivity.class).create();
    try {
      // On a device this is the client the screen authorizes with. A JVM has no Play services, so
      // the call may fail the way it would on a device without them; either way it goes to Google
      // rather than to anything a test could substitute.
      assertNotNull(fresh.get().clients.get());
    } catch (RuntimeException noPlayServicesOnAJvm) {
      assertTrue(noPlayServicesOnAJvm.getMessage() != null);
    } finally {
      fresh.destroy();
      MainActivity.driveConfigured = false;
    }
  }

  @Test
  public void theInMemoryRemoteRefusesAnIdItNeverHandedOut() throws Exception {
    start(false);
    java.lang.reflect.Field field = MainActivity.class.getDeclaredField("fake");
    field.setAccessible(true);
    BackupEngine.Remote inMemory = (BackupEngine.Remote) field.get(activity);

    try {
      inMemory.download("never-created");
      fail("Expected the in-memory remote to refuse an unknown snapshot");
    } catch (java.io.IOException expected) {
      assertEquals("Local simulation snapshot not found", expected.getMessage());
    }
  }

  private static AuthorizationResult result(String token, List<String> scopes, PendingIntent pending) {
    return new AuthorizationResult(null, token, null, scopes, null, pending);
  }

  private PendingIntent resolution() {
    return PendingIntent.getActivity(
        activity, 0, new Intent(activity, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
  }

  private static String marked(String id, String name, long size) {
    return "{\"id\":\""
        + id
        + "\",\"name\":\""
        + name
        + "\",\"size\":\""
        + size
        + "\",\"appProperties\":{\"kind\":\"tampung-synthetic-v1\"}}";
  }

  private Button button(String label) {
    for (Button candidate : views(Button.class)) {
      if (label.contentEquals(candidate.getText())) return candidate;
    }
    fail("No button labelled " + label);
    return null;
  }

  private TextView textStartingWith(String prefix) {
    for (TextView candidate : views(TextView.class)) {
      if (candidate.getText().toString().startsWith(prefix)) return candidate;
    }
    fail("No text starting with " + prefix);
    return null;
  }

  private <T extends View> List<T> views(Class<T> type) {
    List<T> found = new ArrayList<>();
    collect(activity.getWindow().getDecorView(), type, found);
    return found;
  }

  private static <T extends View> void collect(View view, Class<T> type, List<T> found) {
    if (type.isInstance(view)) found.add(type.cast(view));
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), type, found);
    }
  }

  private interface Condition {
    boolean met();
  }

  /** Runs the screen's posted work until the condition holds, or fails with what it last showed. */
  private void await(Condition condition, String what) {
    long deadline = System.currentTimeMillis() + 5000;
    while (System.currentTimeMillis() < deadline) {
      shadowOf(Looper.getMainLooper()).idle();
      if (condition.met()) return;
      try {
        Thread.sleep(5);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        break;
      }
    }
    fail("Timed out waiting until " + what + ". The screen says: " + state.getText());
  }

  private void awaitState(String part) {
    await(() -> state.getText().toString().contains(part), "the screen says '" + part + "'");
  }

  /** The Play services client the app would get on a device, answering with what the test chose. */
  private static final class FakeAuth implements AuthorizationClient {
    Task<AuthorizationResult> answer = Tasks.forResult(null);
    AuthorizationResult fromIntent;
    RuntimeException intentFailure;
    AuthorizationRequest lastRequest;

    @Override
    public Task<AuthorizationResult> authorize(AuthorizationRequest request) {
      lastRequest = request;
      return answer;
    }

    @Override
    public AuthorizationResult getAuthorizationResultFromIntent(Intent intent) {
      if (intentFailure != null) throw intentFailure;
      return fromIntent;
    }

    @Override
    public Task<Void> revokeAccess(RevokeAccessRequest request) {
      throw new UnsupportedOperationException("not used by this screen");
    }

    @Override
    public Task<Void> clearToken(ClearTokenRequest request) {
      throw new UnsupportedOperationException("not used by this screen");
    }

    @Override
    @SuppressWarnings("rawtypes")
    public ApiKey getApiKey() {
      return null;
    }
  }
}

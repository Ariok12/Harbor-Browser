package dev.harbor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.Formatter;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public final class DownloadService extends Service {
 public static final String CHANNEL_ID = "harbor_downloads";
 public static final int NOTIFICATION_ID = 4101;
 public static final String ACTION_PAUSE_ALL = "dev.harbor.PAUSE_ALL";
 public static final String ACTION_OPEN = "dev.harbor.OPEN_DOWNLOADS";
 private static final long POLL_MS = 1000L;

 private final Handler handler = new Handler(Looper.getMainLooper());
 private final Runnable poll = this::tick;
 // Maps each active Transfer to {lastBytes, lastElapsedMs, smoothedBps}.
 private final Map<Transfer, long[]> speeds = new IdentityHashMap<>();
 private boolean foreground;
 private boolean destroyed;

 public static void sync(Context ctx) {
  if (ctx == null || !hasActiveJobs()) return;
  Context app = ctx.getApplicationContext();
  Intent intent = new Intent(app, DownloadService.class);
  try {
   app.startForegroundService(intent);
  } catch (IllegalStateException | SecurityException ignored) {
   // Covers ForegroundServiceStartNotAllowedException (subclass of IllegalStateException on API 31+).
  }
 }

 static boolean hasActiveJobs() {
  for (Transfer t : Transfer.jobs) {
   if (isActive(t)) return true;
  }
  return false;
 }

 static boolean isActive(Transfer t) {
  if (t == null || t.cancel || t.result != null) return false;
  String s = t.state;
  return s != null && !s.startsWith("Paused") && !s.startsWith("Failed") && !s.equals("Saved");
 }

 @Override
 public void onCreate() {
  super.onCreate();
  ensureChannel();
 }

 @Override
 public int onStartCommand(Intent intent, int flags, int startId) {
  if (intent != null && ACTION_PAUSE_ALL.equals(intent.getAction())) {
   pauseAllActive();
  }
  handler.removeCallbacks(poll);
  tick();
  return START_NOT_STICKY;
 }

 @Override
 public void onTimeout(int startId,int fgsType){pauseAllActive();finish();}

 @Override
 public void onDestroy() {
  destroyed = true;
  handler.removeCallbacks(poll);
  speeds.clear();
  foreground = false;
  super.onDestroy();
 }

 @Override
 public IBinder onBind(Intent intent) {
  return null;
 }

 private void ensureChannel() {
  NotificationManager nm = getSystemService(NotificationManager.class);
  if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) return;
  NotificationChannel channel = new NotificationChannel(
   CHANNEL_ID,
   "Downloads",
   NotificationManager.IMPORTANCE_LOW
  );
  channel.setDescription("Active download progress");
  channel.setSound(null, null);
  channel.enableVibration(false);
  channel.setShowBadge(false);
  nm.createNotificationChannel(channel);
 }

 private void pauseAllActive() {
  for (Transfer t : Transfer.jobs) {
   if (isActive(t)) t.stop(false);
  }
 }

 private void tick() {
  if (destroyed) return;
  List<Transfer> active = new ArrayList<>();
  for (Transfer t : Transfer.jobs) {
   if (isActive(t)) {
    if(!t.pause&&DownloadPrefs.isMeteredBlocked(this))t.waitForWifi();
    if(isActive(t))active.add(t);
   }
  }
  if (active.isEmpty()) {
   // Satisfy startForegroundService contract before stopping if started right as the last job ended.
   if (!foreground) promoteForeground(buildPlaceholder());
   finish();
   return;
  }
  Notification notification = buildNotification(active);
  postNotification(notification);
  handler.removeCallbacks(poll);
  handler.postDelayed(poll, POLL_MS);
 }

 private void promoteForeground(Notification notification) {
  try {
   startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
   foreground = true;
  } catch (IllegalStateException | SecurityException ignored) {
   // Degrade gracefully when background start restrictions or missing FGS permission apply.
   foreground = false;
  }
 }

 private void postNotification(Notification notification) {
  if (!foreground) {
   promoteForeground(notification);
   return;
  }
  NotificationManager nm = getSystemService(NotificationManager.class);
  if (nm == null) return;
  try {
   nm.notify(NOTIFICATION_ID, notification);
  } catch (SecurityException ignored) {
   // POST_NOTIFICATIONS may be revoked on API 33+.
  }
 }

 private void finish() {
  handler.removeCallbacks(poll);
  speeds.clear();
  if (foreground) {
   try {
    stopForeground(STOP_FOREGROUND_REMOVE);
   } catch (RuntimeException ignored) {
   }
   foreground = false;
  }
  stopSelf();
 }

 private Notification buildPlaceholder() {
  return new Notification.Builder(this, CHANNEL_ID)
   .setSmallIcon(R.drawable.ic_download)
   .setContentTitle("Downloads")
   .setOngoing(true)
   .setOnlyAlertOnce(true)
   .setCategory(Notification.CATEGORY_PROGRESS)
   .build();
 }

 private Notification buildNotification(List<Transfer> active) {
  long now = SystemClock.elapsedRealtime();
  long totalDone = 0;
  long totalSize = 0;
  long totalSpeedBps = 0;
  boolean allKnown = true;
  boolean allPausing = true;

  Iterator<Transfer> it = speeds.keySet().iterator();
  while (it.hasNext()) {
   if (!active.contains(it.next())) it.remove();
  }

  for (Transfer t : active) {
   long d = t.done;
   Transfer child = t.child;
   if (child != null) d += child.done;
   totalDone += Math.max(0, d);
   if (t.total > 0) totalSize += t.total;
   else allKnown = false;
   if (!t.pause) allPausing = false;
   totalSpeedBps += sampleSpeed(t, d, now);
  }

  int count = active.size();
  String title;
  if (count == 1) {
   String name = active.get(0).name;
   title = name != null && !name.isEmpty() ? name : "Downloading 1 file";
  } else {
   title = "Downloading " + count + " file(s)";
  }

  boolean indeterminate = !allKnown || totalSize <= 0;
  int pct = indeterminate ? 0 : (int) Math.min(100, Math.max(0, Math.round(100.0 * totalDone / totalSize)));

  StringBuilder text = new StringBuilder();
  if (allPausing) {
   text.append("Pausing…");
  } else if (count == 1 && isPhaseState(active.get(0).state)) {
   text.append(active.get(0).state);
  } else {
   text.append(Formatter.formatFileSize(this, totalDone));
   if (!indeterminate) {
    text.append(" of ").append(Formatter.formatFileSize(this, totalSize)).append(" · ").append(pct).append('%');
   }
   if (totalSpeedBps > 0) {
    text.append(" · ").append(Formatter.formatFileSize(this, totalSpeedBps)).append("/s");
    if (!indeterminate && totalSize > totalDone) {
     String eta = DownloadPrefs.etaText(totalSize - totalDone, totalSpeedBps);
     if (!eta.isEmpty()) text.append(" · ").append(eta);
    }
   }
  }

  Intent openIntent = new Intent(this, Main.class)
   .setAction(ACTION_OPEN)
   .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
  PendingIntent contentPi = PendingIntent.getActivity(
   this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
  );

  Intent pauseIntent = new Intent(this, DownloadService.class).setAction(ACTION_PAUSE_ALL);
  PendingIntent pausePi = PendingIntent.getService(
   this, 1, pauseIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
  );
  Notification.Action pauseAction = new Notification.Action.Builder(
   Icon.createWithResource(this, android.R.drawable.ic_media_pause),
   "Pause all",
   pausePi
  ).build();

  Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
   .setSmallIcon(R.drawable.ic_download)
   .setContentTitle(title)
   .setContentText(text.toString())
   .setContentIntent(contentPi)
   .addAction(pauseAction)
   .setOngoing(true)
   .setOnlyAlertOnce(true)
   .setCategory(Notification.CATEGORY_PROGRESS)
   .setProgress(indeterminate ? 0 : 100, indeterminate ? 0 : pct, indeterminate);

  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
   builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
  }
  return builder.build();
 }

 private long sampleSpeed(Transfer t, long bytes, long nowMs) {
  if (t.pause || isPhaseState(t.state)) {
   speeds.remove(t);
   return 0;
  }
  t.recordSpeed(bytes, nowMs);
  long[] s = speeds.get(t);
  if (s == null || bytes < s[0]) {
   speeds.put(t, new long[]{bytes, nowMs, 0});
   return 0;
  }
  long dt = nowMs - s[1];
  if (dt >= 450) {
   long instant = (long) ((bytes - s[0]) * 1000.0 / dt);
   s[2] = s[2] == 0 ? instant : (s[2] * 2 + instant) / 3;
   s[0] = bytes;
   s[1] = nowMs;
  }
  return s[2];
 }

 private static boolean isPhaseState(String s) {
  return s == null || s.equals("Queued") || s.equals("Connecting") || s.equals("Saving")
   || s.equals("Creating MP4") || s.equals("Checking full video")
   || s.equals("Combining audio and video") || s.equals("Checking saved segments");
 }
}

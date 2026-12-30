package dev.vermilion10.belfastserver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Runs the Belfast server binary as a child process inside a foreground
 * service, so it keeps running while the app is in the background.
 */
public class BelfastService extends Service {

    public static final String ACTION_START = "dev.vermilion10.belfastserver.START";
    public static final String ACTION_STOP = "dev.vermilion10.belfastserver.STOP";

    public static final String PREFS = "settings";
    public static final String PREF_PORT = "port";
    public static final String PREF_PASSWORD = "password";
    public static final String PREF_ADMIN_REMOTE = "admin_remote";
    public static final String PREF_DETAILED_LOG = "detailed_log";
    public static final int DEFAULT_PORT = 8080;
    public static final int ADMIN_PORT = 8081;

    private static final String CHANNEL_ID = "server";
    private static final int NOTIFICATION_ID = 1;
    private static final int LOG_LINES = 300;
    private static final long LOG_FILE_LIMIT = 5L * 1024 * 1024;

    // State shared with the activity.
    private static final ArrayDeque<String> logLines = new ArrayDeque<>();
    private static File logFile;
    private static OutputStream logOut;
    private static long logSize;
    private static volatile boolean running;
    private static volatile String serverAddress = "";

    private Process process;
    private volatile boolean stopping;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public static boolean isRunning() {
        return running;
    }

    public static String serverAddress() {
        return serverAddress;
    }

    public static String logText() {
        synchronized (logLines) {
            return String.join("\n", logLines);
        }
    }

    static void log(String line) {
        String time = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(new Date());
        append(line, time + " | APP | " + line);
    }

    private static void append(String shown, String written) {
        synchronized (logLines) {
            logLines.addLast(shown);
            while (logLines.size() > LOG_LINES) {
                logLines.removeFirst();
            }
            writeLogFile(written);
        }
    }

    static void openLogFile(Context context) {
        synchronized (logLines) {
            if (logFile == null) {
                logFile = new File(context.getFilesDir(), "belfast.log");
            }
        }
    }

    private static File previousLogFile() {
        return new File(logFile.getParentFile(), "belfast.previous.log");
    }

    private static void writeLogFile(String line) {
        if (logFile == null) {
            return;
        }
        try {
            if (logOut == null) {
                logOut = new FileOutputStream(logFile, true);
                logSize = logFile.length();
            }
            if (logSize > LOG_FILE_LIMIT) {
                logOut.close();
                logOut = null;
                if (!logFile.renameTo(previousLogFile())) {
                    logFile.delete();
                }
                logOut = new FileOutputStream(logFile, true);
                logSize = 0;
            }
            byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
            logOut.write(bytes);
            logSize += bytes.length;
        } catch (IOException e) {
            logOut = null;
        }
    }

    static void exportLog(Context context, OutputStream out) throws IOException {
        openLogFile(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE);
        String header = "Belfast Server " + BuildConfig.VERSION_NAME
                + "\nGame data: " + gameVersion(context)
                + "\nDevice: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE
                + "\nExported: " + new SimpleDateFormat("dd/MM/yyyy HH:mm:ss Z", Locale.US).format(new Date())
                + "\nServer running: " + (running ? "yes" : "no")
                + "\nDetailed log: " + (prefs.getBoolean(PREF_DETAILED_LOG, false) ? "on" : "off")
                + "\n\n";
        File current;
        File previous;
        synchronized (logLines) {
            current = logFile;
            previous = previousLogFile();
        }
        out.write(header.getBytes(StandardCharsets.UTF_8));
        copyTail(previous, out);
        copyTail(current, out);
    }

    private static void copyTail(File file, OutputStream out) throws IOException {
        if (!file.exists()) {
            return;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            long skipped = in.getChannel().size() - LOG_FILE_LIMIT - 64 * 1024;
            if (skipped > 0) {
                in.getChannel().position(skipped);
                out.write("[older lines left out]\n".getBytes(StandardCharsets.UTF_8));
            }
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
        }
    }

    static String gameVersion(Context context) {
        try {
            return readAsset(context, "game.version").trim();
        } catch (IOException e) {
            return "unknown";
        }
    }

    /** The device's IPv4 address on Wi-Fi (or another LAN interface). */
    public static String lanAddress() {
        String fallback = null;
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(nif.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || !address.isSiteLocalAddress()) {
                        continue;
                    }
                    if (nif.getName().startsWith("wlan")) {
                        return address.getHostAddress();
                    }
                    if (fallback == null) {
                        fallback = address.getHostAddress();
                    }
                }
            }
        } catch (IOException ignored) {
            // no address
        }
        return fallback;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        openLogFile(this);
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            stopServer();
            return START_NOT_STICKY;
        }
        if (!running) {
            startForegroundNotification("Starting...");
            new Thread(this::runServer, "belfast").start();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopServer();
        super.onDestroy();
    }

    private void runServer() {
        running = true;
        acquireLocks();
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            int port = prefs.getInt(PREF_PORT, DEFAULT_PORT);
            String password = prefs.getString(PREF_PASSWORD, "");
            boolean adminRemote = prefs.getBoolean(PREF_ADMIN_REMOTE, false);
            boolean detailedLog = prefs.getBoolean(PREF_DETAILED_LOG, false);
            log("Belfast Server " + BuildConfig.VERSION_NAME + ", game data " + gameVersion(this));

            String host = lanAddress();
            if (host == null) {
                log("No Wi-Fi address found. Connect to Wi-Fi and start again.");
                return;
            }
            extractData();

            File binary = new File(getApplicationInfo().nativeLibraryDir, "libbelfast.so");
            List<String> command = new ArrayList<>();
            command.add(binary.getAbsolutePath());
            command.add("--listen");
            command.add("0.0.0.0:" + port);
            command.add("--server-host");
            command.add(host);
            command.add("--server-port");
            command.add(String.valueOf(port));
            command.add("--admin");
            command.add((adminRemote ? "0.0.0.0:" : "127.0.0.1:") + ADMIN_PORT);

            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(getFilesDir())
                    .redirectErrorStream(true);
            Map<String, String> env = builder.environment();
            env.put("BELFAST_DATA", new File(getFilesDir(), "data").getAbsolutePath());
            env.put("HOME", getFilesDir().getAbsolutePath());
            env.put("TMPDIR", getCacheDir().getAbsolutePath());
            if (detailedLog) {
                env.put("LOG_LEVEL", "debug");
            }
            if (!password.isEmpty()) {
                env.put("BELFAST_ADMIN_PASSWORD", password);
            }

            serverAddress = host + ":" + port;
            log("Starting Belfast, clients connect to " + serverAddress);
            updateNotification("Running on " + serverAddress);
            stopping = false;
            process = builder.start();
            try {
                pipeOutput(process.getInputStream());
            } catch (IOException e) {
                // Stopping closes the output stream under the reader.
                if (!stopping) {
                    throw e;
                }
            }
            int code = process.waitFor();
            log(stopping ? "Belfast stopped." : "Belfast exited (code " + code + ").");
        } catch (IOException e) {
            log("Error: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            process = null;
            serverAddress = "";
            running = false;
            releaseLocks();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private void stopServer() {
        Process current = process;
        if (current != null) {
            log("Stopping Belfast...");
            stopping = true;
            current.destroy();
        }
    }

    private void pipeOutput(InputStream stream) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                append(line, line);
            }
        }
    }

    /** Extracts the bundled game data when it is missing or out of date. */
    private void extractData() throws IOException {
        String version = readAsset(this, "data.version").trim();
        File dataDir = new File(getFilesDir(), "data");
        File marker = new File(dataDir, ".version");
        if (marker.exists() && version.equals(readFile(marker).trim())) {
            return;
        }
        log("Extracting game data...");
        updateNotification("Extracting game data...");
        deleteRecursively(dataDir);
        File base = getFilesDir();
        String basePath = base.getCanonicalPath() + File.separator;
        byte[] buffer = new byte[64 * 1024];
        try (ZipInputStream zip = new ZipInputStream(getAssets().open("data.zip"))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                File target = new File(base, entry.getName());
                if (!target.getCanonicalPath().startsWith(basePath)) {
                    throw new IOException("Bad entry in data.zip: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    target.mkdirs();
                    continue;
                }
                target.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(target)) {
                    int n;
                    while ((n = zip.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                    }
                }
            }
        }
        try (OutputStream out = new FileOutputStream(marker)) {
            out.write(version.getBytes(StandardCharsets.UTF_8));
        }
        log("Game data ready.");
    }

    private static String readAsset(Context context, String name) throws IOException {
        try (InputStream in = context.getAssets().open(name)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static String readFile(File file) throws IOException {
        try (InputStream in = new java.io.FileInputStream(file)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    private void acquireLocks() {
        PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BelfastServer::server");
        wakeLock.acquire();
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        int mode = Build.VERSION.SDK_INT >= 29
                ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
        wifiLock = wifi.createWifiLock(mode, "BelfastServer::wifi");
        wifiLock.acquire();
    }

    private void releaseLocks() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
        }
    }

    private void startForegroundNotification(String text) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(
                new NotificationChannel(CHANNEL_ID, "Server", NotificationManager.IMPORTANCE_LOW));
        Notification notification = buildNotification(text);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification(String text) {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification(text));
    }

    private Notification buildNotification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, BelfastService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("Belfast server")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .build();
    }
}

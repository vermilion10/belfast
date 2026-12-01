package dev.vermilion10.belfastserver;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class MainActivity extends Activity {

    private static final int REQUEST_IMPORT = 1;
    private static final int REQUEST_EXPORT = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private TextView status;
    private EditText portField;
    private EditText passwordField;
    private CheckBox adminRemote;
    private Button startButton;
    private Button stopButton;
    private TextView logView;
    private ScrollView logScroll;
    private String shownLog = "";

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(BelfastService.PREFS, MODE_PRIVATE);
        setContentView(buildLayout());
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0);
        }
        if (savedInstanceState == null) {
            checkForUpdate(false);
        }
    }

    /**
     * Looks for a newer build among the repository's releases (tagged
     * RELEASE_TAG_PREFIX + build number, the build number being the
     * versionCode) and offers to download its APK.
     */
    private void checkForUpdate(boolean manual) {
        if (manual) {
            toast("Checking for updates...");
        }
        new Thread(() -> {
            try {
                Release latest = latestRelease();
                runOnUiThread(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    if (latest != null && latest.build > BuildConfig.VERSION_CODE) {
                        showUpdate(latest);
                    } else if (manual) {
                        toast("You have the latest build (" + BuildConfig.VERSION_NAME + ").");
                    }
                });
            } catch (IOException | JSONException e) {
                if (manual) {
                    runOnUiThread(() -> toast("Update check failed: " + e.getMessage()));
                }
            }
        }, "update-check").start();
    }

    private static final class Release {
        int build;
        String name;
        String apkUrl;
        String pageUrl;
    }

    private static Release latestRelease() throws IOException, JSONException {
        URL url = new URL("https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases?per_page=30");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(10_000);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub answered " + connection.getResponseCode());
            }
            String body;
            try (InputStream in = connection.getInputStream()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            JSONArray releases = new JSONArray(body);
            Release best = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.getJSONObject(i);
                String tag = release.optString("tag_name");
                if (release.optBoolean("draft") || !tag.startsWith(BuildConfig.RELEASE_TAG_PREFIX)) {
                    continue;
                }
                int build;
                try {
                    build = Integer.parseInt(tag.substring(BuildConfig.RELEASE_TAG_PREFIX.length()));
                } catch (NumberFormatException e) {
                    continue;
                }
                if (best != null && build <= best.build) {
                    continue;
                }
                Release candidate = new Release();
                candidate.build = build;
                candidate.name = release.optString("name", tag);
                candidate.pageUrl = release.optString("html_url");
                JSONArray assets = release.optJSONArray("assets");
                for (int j = 0; assets != null && j < assets.length(); j++) {
                    JSONObject asset = assets.getJSONObject(j);
                    if (asset.optString("name").endsWith(".apk")) {
                        candidate.apkUrl = asset.optString("browser_download_url");
                        break;
                    }
                }
                best = candidate;
            }
            return best;
        } finally {
            connection.disconnect();
        }
    }

    private void showUpdate(Release release) {
        String target = release.apkUrl != null && !release.apkUrl.isEmpty() ? release.apkUrl : release.pageUrl;
        new AlertDialog.Builder(this)
                .setTitle("Update available")
                .setMessage(release.name + "\n\nYou have " + BuildConfig.VERSION_NAME
                        + ". Download the new APK and open it to install. Stop the server first.")
                .setPositiveButton("Download", (dialog, which) ->
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target))))
                .setNegativeButton("Later", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    private View buildLayout() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setFitsSystemWindows(true);

        TextView title = new TextView(this);
        title.setText("Belfast Server " + BuildConfig.VERSION_NAME);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(15);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        portField = new EditText(this);
        portField.setHint("Game port");
        portField.setInputType(InputType.TYPE_CLASS_NUMBER);
        portField.setText(String.valueOf(prefs.getInt(BelfastService.PREF_PORT, BelfastService.DEFAULT_PORT)));
        root.addView(labeled("Game port (1024 or higher)", portField));

        passwordField = new EditText(this);
        passwordField.setHint("Admin panel password");
        passwordField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordField.setText(prefs.getString(BelfastService.PREF_PASSWORD, ""));
        root.addView(labeled("Admin panel password", passwordField));

        adminRemote = new CheckBox(this);
        adminRemote.setText("Admin panel reachable from other devices");
        adminRemote.setChecked(prefs.getBoolean(BelfastService.PREF_ADMIN_REMOTE, false));
        root.addView(adminRemote);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        startButton = button("Start", v -> startServer());
        stopButton = button("Stop", v -> stopServer());
        row.addView(startButton, weight());
        row.addView(stopButton, weight());
        root.addView(row);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(button("Admin panel", v -> openAdmin()), weight());
        row2.addView(button("Import DB", v -> importDatabase()), weight());
        row2.addView(button("Export DB", v -> exportDatabase()), weight());
        root.addView(row2);

        root.addView(button("Check for updates", v -> checkForUpdate(true)));

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextIsSelectable(true);
        logScroll = new ScrollView(this);
        logScroll.addView(logView);
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        logParams.topMargin = dp(8);
        root.addView(logScroll, logParams);
        return root;
    }

    private View labeled(String label, View field) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(12);
        box.addView(text);
        box.addView(field);
        return box;
    }

    private Button button(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        return button;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refresh() {
        boolean running = BelfastService.isRunning();
        String address = BelfastService.serverAddress();
        if (running && !address.isEmpty()) {
            status.setText("Running. Clients connect to " + address
                    + "\nAdmin panel: http://127.0.0.1:" + BelfastService.ADMIN_PORT);
        } else if (running) {
            status.setText("Starting...");
        } else {
            String lan = BelfastService.lanAddress();
            status.setText("Stopped. Wi-Fi address: " + (lan != null ? lan : "not connected"));
        }
        startButton.setEnabled(!running);
        stopButton.setEnabled(running);
        portField.setEnabled(!running);
        passwordField.setEnabled(!running);
        adminRemote.setEnabled(!running);

        String text = BelfastService.logText();
        if (!text.equals(shownLog)) {
            shownLog = text;
            logView.setText(text);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void startServer() {
        int port;
        try {
            port = Integer.parseInt(portField.getText().toString().trim());
        } catch (NumberFormatException e) {
            port = -1;
        }
        if (port < 1024 || port > 65535 || port == BelfastService.ADMIN_PORT) {
            toast("Pick a port from 1024 to 65535, other than " + BelfastService.ADMIN_PORT + ".");
            return;
        }
        String password = passwordField.getText().toString();
        if (adminRemote.isChecked() && password.isEmpty()) {
            toast("Set an admin password before opening the panel to other devices.");
            return;
        }
        prefs.edit()
                .putInt(BelfastService.PREF_PORT, port)
                .putString(BelfastService.PREF_PASSWORD, password)
                .putBoolean(BelfastService.PREF_ADMIN_REMOTE, adminRemote.isChecked())
                .apply();
        startForegroundService(new Intent(this, BelfastService.class).setAction(BelfastService.ACTION_START));
    }

    private void stopServer() {
        startService(new Intent(this, BelfastService.class).setAction(BelfastService.ACTION_STOP));
    }

    private void openAdmin() {
        startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("http://127.0.0.1:" + BelfastService.ADMIN_PORT)));
    }

    private File databaseFile() {
        return new File(new File(getFilesDir(), ".cache"), "belfast.db");
    }

    private void importDatabase() {
        if (BelfastService.isRunning()) {
            toast("Stop the server first.");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        startActivityForResult(intent, REQUEST_IMPORT);
    }

    private void exportDatabase() {
        if (BelfastService.isRunning()) {
            toast("Stop the server first.");
            return;
        }
        if (!databaseFile().exists()) {
            toast("There is no database yet. Start the server once first.");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, "belfast.db");
        startActivityForResult(intent, REQUEST_EXPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        try {
            if (requestCode == REQUEST_IMPORT) {
                File db = databaseFile();
                db.getParentFile().mkdirs();
                File backup = new File(db.getParentFile(), "belfast.before-import.db");
                if (db.exists()) {
                    checkpoint(db);
                    copy(new FileInputStream(db), new FileOutputStream(backup));
                }
                copy(getContentResolver().openInputStream(uri), new FileOutputStream(db));
                new File(db.getPath() + "-wal").delete();
                new File(db.getPath() + "-shm").delete();
                BelfastService.log("Imported database (previous one kept as " + backup.getName() + ").");
                toast("Database imported.");
            } else if (requestCode == REQUEST_EXPORT) {
                checkpoint(databaseFile());
                copy(new FileInputStream(databaseFile()), getContentResolver().openOutputStream(uri));
                toast("Database exported.");
            }
        } catch (IOException e) {
            toast("Failed: " + e.getMessage());
        }
    }

    /**
     * Moves everything in the database's write-ahead log into the main file,
     * so a copy of that file alone holds all of it (the server exits without
     * doing this).
     */
    private static void checkpoint(File db) throws IOException {
        try (SQLiteDatabase sqlite = SQLiteDatabase.openDatabase(db.getPath(), null,
                SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING);
             Cursor cursor = sqlite.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
            cursor.moveToFirst();
        } catch (RuntimeException e) {
            throw new IOException("could not prepare the database: " + e.getMessage(), e);
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        try (InputStream source = in; OutputStream target = out) {
            if (source == null || target == null) {
                throw new IOException("could not open the file");
            }
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = source.read(buffer)) > 0) {
                target.write(buffer, 0, n);
            }
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}

package dev.vermilion10.belfastserver;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.Switch;
import android.widget.EditText;
import android.widget.FrameLayout;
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
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class MainActivity extends Activity {

    private static final int REQUEST_IMPORT = 1;
    private static final int REQUEST_EXPORT = 2;
    private static final int REQUEST_ASSETS = 3;
    private static final int REQUEST_LOG = 4;
    private static final Pattern PACK_ENTRY = Pattern.compile("[0-9a-f]{32}");
    private boolean importingAssets;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private TextView status;
    private EditText portField;
    private EditText passwordField;
    private CompoundButton adminRemote;
    private CompoundButton detailedLog;
    private Button startButton;
    private Button stopButton;
    private TextView logView;
    private ScrollView logScroll;
    private String shownLog = "";
    private Button logTab;
    private Button consoleTab;
    private LinearLayout consolePane;
    private TextView consoleView;
    private ScrollView consoleScroll;
    private EditText commandField;
    private final StringBuilder consoleText = new StringBuilder();
    private final ExecutorService commands = Executors.newSingleThreadExecutor();
    private CommandConsole console;
    private String consolePassword;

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
        BelfastService.openLogFile(this);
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
                body = new String(BelfastService.readAll(in), StandardCharsets.UTF_8);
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

    @Override
    protected void onDestroy() {
        commands.shutdownNow();
        super.onDestroy();
    }

    private static final int COLOR_CARD = 0xE014182A;
    private static final int COLOR_PANEL = 0xFF0D1018;
    private static final int COLOR_FIELD = 0xFF1E2230;
    private static final int COLOR_CYAN = 0xFF2FB9F2;
    private static final int COLOR_RED = 0xFFE4524A;
    private static final int COLOR_GREY = 0xFF3A3F4C;
    private static final int COLOR_GREEN = 0xFF4CD07D;
    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_SOFT = 0xFFC9D2E3;
    private static final int COLOR_DIM = 0xFF8A95AD;

    private View statusDot;
    private TextView statusTitle;
    private LinearLayout settingsCard;
    private LinearLayout headerRow;
    private LinearLayout statusCard;
    private boolean typingCommand;

    private View buildLayout() {
        getWindow().setStatusBarColor(0xFF2C3550);
        getWindow().setNavigationBarColor(0xFF171C2B);
        int pad = dp(14);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        FrameLayout frame = new FrameLayout(this);
        frame.setFitsSystemWindows(true);
        frame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF2C3550, 0xFF171C2B}));
        frame.addView(root, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        frame.setOnApplyWindowInsetsListener((v, insets) -> {
            boolean keyboard;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                keyboard = insets.isVisible(WindowInsets.Type.ime());
            } else {
                keyboard = insets.getSystemWindowInsetBottom() > dp(160);
            }
            boolean typing = keyboard && commandField != null && commandField.hasFocus();
            if (typing != typingCommand) {
                typingCommand = typing;
                v.post(this::applyCompact);
            }
            return v.onApplyWindowInsets(insets);
        });

        LinearLayout header = new LinearLayout(this);
        headerRow = header;
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Belfast Server", 24, COLOR_TEXT, true);
        header.addView(title);
        TextView version = text(BuildConfig.VERSION_NAME, 12, COLOR_SOFT, true);
        version.setPadding(dp(10), dp(3), dp(10), dp(3));
        version.setBackground(rounded(0xFF1E2026, dp(12)));
        LinearLayout.LayoutParams versionParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        versionParams.leftMargin = dp(10);
        header.addView(version, versionParams);
        View spacer = new View(this);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        header.addView(iconButton("\u21BB", "Check for updates", v -> checkForUpdate(true)));
        root.addView(header);

        statusCard = card();
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new View(this);
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        statusTitle = text("", 18, COLOR_TEXT, true);
        LinearLayout.LayoutParams statusTitleParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusTitleParams.leftMargin = dp(10);
        statusRow.addView(statusTitle, statusTitleParams);
        statusCard.addView(statusRow);
        status = text("", 14, COLOR_SOFT, false);
        status.setPadding(0, dp(6), 0, 0);
        status.setTextIsSelectable(true);
        statusCard.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        startButton = button("Start", COLOR_CYAN, v -> startServer());
        stopButton = button("Stop", COLOR_RED, v -> stopServer());
        row.addView(startButton, weight());
        row.addView(stopButton, weight());
        statusCard.addView(row, topMargin(dp(12)));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(button("Admin panel", COLOR_GREY, v -> openAdmin()), weight());
        row2.addView(button("Import assets", COLOR_GREY, v -> importAssets()), weight());
        statusCard.addView(row2, topMargin(dp(8)));

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.addView(button("Import DB", COLOR_GREY, v -> importDatabase()), weight());
        row3.addView(button("Export DB", COLOR_GREY, v -> exportDatabase()), weight());
        row3.addView(button("Export log", COLOR_GREY, v -> exportLog()), weight());
        statusCard.addView(row3, topMargin(dp(8)));
        root.addView(statusCard, topMargin(dp(12)));

        settingsCard = card();
        settingsCard.addView(text("SETTINGS", 11, COLOR_DIM, true));
        portField = field("8080");
        portField.setInputType(InputType.TYPE_CLASS_NUMBER);
        portField.setText(String.valueOf(prefs.getInt(BelfastService.PREF_PORT, BelfastService.DEFAULT_PORT)));
        settingsCard.addView(labeled("Game port (1024 or higher)", portField), topMargin(dp(8)));
        passwordField = field("None, the panel stays on this phone");
        passwordField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordField.setText(prefs.getString(BelfastService.PREF_PASSWORD, ""));
        settingsCard.addView(labeled("Admin panel password", passwordField), topMargin(dp(8)));
        adminRemote = toggle("Admin panel reachable from other devices", BelfastService.PREF_ADMIN_REMOTE);
        settingsCard.addView(adminRemote, topMargin(dp(10)));
        detailedLog = toggle("Detailed log, for tracking down a problem", BelfastService.PREF_DETAILED_LOG);
        settingsCard.addView(detailedLog, topMargin(dp(10)));
        root.addView(settingsCard, topMargin(dp(10)));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabs.setBackground(rounded(0xE01E2128, dp(24)));
        logTab = tab("Server log", v -> showConsole(false));
        consoleTab = tab("Console", v -> showConsole(true));
        tabs.addView(logTab, new LinearLayout.LayoutParams(0, dp(40), 1f));
        tabs.addView(consoleTab, new LinearLayout.LayoutParams(0, dp(40), 1f));
        root.addView(tabs, topMargin(dp(12)));

        logView = text("", 11, 0xFFD5DCEA, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setDefaultFocusHighlightEnabled(false);
        logScroll = new ScrollView(this);
        logScroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        logScroll.setBackground(rounded(COLOR_PANEL, dp(10)));
        logScroll.addView(logView);
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        logParams.topMargin = dp(8);
        root.addView(logScroll, logParams);

        consolePane = new LinearLayout(this);
        consolePane.setOrientation(LinearLayout.VERTICAL);
        consoleView = text("", 12, 0xFFD5DCEA, false);
        consoleView.setTypeface(Typeface.MONOSPACE);
        consoleView.setTextIsSelectable(true);
        consoleView.setDefaultFocusHighlightEnabled(false);
        consoleText.append("Type a command, or tap Cheatsheet. help lists them all.\n");
        consoleView.setText(consoleText);
        consoleScroll = new ScrollView(this);
        consoleScroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        consoleScroll.setBackground(rounded(COLOR_PANEL, dp(10)));
        consoleScroll.addView(consoleView);
        consolePane.addView(consoleScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        commandField = field("Command, for example gems 1000");
        commandField.setSingleLine(true);
        commandField.setTypeface(Typeface.MONOSPACE);
        commandField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        commandField.setImeOptions(EditorInfo.IME_ACTION_SEND);
        commandField.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEND || enter) {
                runCommand();
                return true;
            }
            return false;
        });
        LinearLayout commandRow = new LinearLayout(this);
        commandRow.setOrientation(LinearLayout.HORIZONTAL);
        commandRow.setGravity(Gravity.CENTER_VERTICAL);
        commandRow.addView(commandField, new LinearLayout.LayoutParams(0, dp(48), 1f));
        Button run = button("Run", COLOR_CYAN, v -> runCommand());
        LinearLayout.LayoutParams runParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        runParams.leftMargin = dp(8);
        commandRow.addView(run, runParams);
        consolePane.addView(commandRow, topMargin(dp(8)));

        LinearLayout consoleButtons = new LinearLayout(this);
        consoleButtons.setOrientation(LinearLayout.HORIZONTAL);
        consoleButtons.addView(button("Cheatsheet", COLOR_GREY, v -> showCheatsheet()), weight());
        consoleButtons.addView(button("Clear", COLOR_GREY, v -> clearConsole()), weight());
        consolePane.addView(consoleButtons, topMargin(dp(6)));
        LinearLayout.LayoutParams consoleParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        consoleParams.topMargin = dp(8);
        root.addView(consolePane, consoleParams);

        showConsole(prefs.getBoolean(PREF_CONSOLE, false));
        return frame;
    }

    private static final String PREF_CONSOLE = "console_open";
    private static final String PREF_PACK_URL = "asset_pack_url";

    private void applyCompact() {
        int shown = typingCommand ? View.GONE : View.VISIBLE;
        headerRow.setVisibility(shown);
        statusCard.setVisibility(shown);
        settingsCard.setVisibility(typingCommand || BelfastService.isRunning() ? View.GONE : View.VISIBLE);
    }

    private void showConsole(boolean open) {
        logScroll.setVisibility(open ? View.GONE : View.VISIBLE);
        consolePane.setVisibility(open ? View.VISIBLE : View.GONE);
        styleTab(logTab, !open);
        styleTab(consoleTab, open);
        prefs.edit().putBoolean(PREF_CONSOLE, open).apply();
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        card.setBackground(rounded(COLOR_CARD, dp(12)));
        card.setElevation(dp(4));
        return card;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private EditText field(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setTextColor(COLOR_TEXT);
        field.setHintTextColor(0xFF6B7386);
        field.setTextSize(15);
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable shape = rounded(COLOR_FIELD, dp(8));
        shape.setStroke(dp(1), 0x26FFFFFF);
        field.setBackground(shape);
        return field;
    }

    private LinearLayout.LayoutParams topMargin(int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = margin;
        return params;
    }

    private View labeled(String label, View field) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView text = text(label, 12, COLOR_DIM, false);
        text.setPadding(dp(2), 0, 0, dp(4));
        box.addView(text);
        box.addView(field);
        return box;
    }

    private Switch toggle(String label, String preference) {
        Switch toggle = new Switch(this);
        toggle.setText(label);
        toggle.setTextColor(COLOR_SOFT);
        toggle.setTextSize(14);
        toggle.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{COLOR_CYAN, 0xFFB1B5BD}));
        toggle.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{0x882FB9F2, 0x55FFFFFF}));
        toggle.setChecked(prefs.getBoolean(preference, false));
        return toggle;
    }

    private Button button(String text, int color, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextColor(COLOR_TEXT);
        button.setTextSize(15);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setStateListAnimator(null);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setPadding(dp(14), 0, dp(14), 0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), rounded(color, dp(8)), null));
        button.setOnClickListener(listener);
        return button;
    }

    private Button tab(String text, View.OnClickListener listener) {
        Button tab = button(text, 0x00000000, listener);
        tab.setMinHeight(0);
        tab.setMinimumHeight(0);
        return tab;
    }

    private void styleTab(Button tab, boolean selected) {
        tab.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), rounded(selected ? 0xFFFFFFFF : 0x00000000, dp(20)), null));
        tab.setTextColor(selected ? 0xFF2A2E36 : COLOR_TEXT);
    }

    private Button iconButton(String glyph, String description, View.OnClickListener listener) {
        Button button = button(glyph, 0xE01E2026, listener);
        button.setContentDescription(description);
        button.setTextSize(20);
        button.setPadding(0, 0, 0, 0);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xE01E2026);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), circle, null));
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        button.setMinWidth(dp(42));
        button.setMinimumWidth(dp(42));
        return button;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        params.leftMargin = dp(3);
        params.rightMargin = dp(3);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void runCommand() {
        String line = commandField.getText().toString();
        if (line.trim().isEmpty()) {
            return;
        }
        commandField.setText("");
        String password = prefs.getString(BelfastService.PREF_PASSWORD, "");
        if (console == null || !password.equals(consolePassword)) {
            console = new CommandConsole(BelfastService.ADMIN_PORT, password);
            consolePassword = password;
        }
        CommandConsole target = console;
        commands.execute(() -> target.run(line, text -> handler.post(() -> printConsole(text))));
    }

    private void printConsole(String text) {
        consoleText.append(text).append('\n');
        if (consoleText.length() > 60000) {
            consoleText.delete(0, consoleText.length() - 50000);
        }
        consoleView.setText(consoleText);
        consoleScroll.post(() -> consoleScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void clearConsole() {
        consoleText.setLength(0);
        consoleView.setText("");
    }

    private void showCheatsheet() {
        CharSequence[] items = new CharSequence[CommandConsole.CHEATSHEET.length];
        for (int i = 0; i < items.length; i++) {
            String command = CommandConsole.CHEATSHEET[i][0];
            SpannableString item = new SpannableString(command + "\n" + CommandConsole.CHEATSHEET[i][1]);
            int end = command.length();
            item.setSpan(new TypefaceSpan("monospace"), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            item.setSpan(new StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            item.setSpan(new ForegroundColorSpan(COLOR_CYAN), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            item.setSpan(new ForegroundColorSpan(COLOR_SOFT), end, item.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            item.setSpan(new RelativeSizeSpan(0.85f), end, item.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            items[i] = item;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Commands")
                .setItems(items, (dialog, which) -> {
                    String template = CommandConsole.CHEATSHEET[which][0];
                    int cut = template.indexOf(" <");
                    int optional = template.indexOf(" [");
                    if (cut < 0 || (optional >= 0 && optional < cut)) {
                        cut = optional;
                    }
                    String prefix = cut < 0 ? template : template.substring(0, cut) + " ";
                    showConsole(true);
                    commandField.setText(prefix);
                    commandField.setSelection(prefix.length());
                    commandField.requestFocus();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void refresh() {
        boolean running = BelfastService.isRunning();
        String address = BelfastService.serverAddress();
        int dot;
        if (running && !address.isEmpty()) {
            statusTitle.setText("Running");
            status.setText("Clients connect to " + address
                    + "\nAdmin panel: http://127.0.0.1:" + BelfastService.ADMIN_PORT);
            dot = COLOR_GREEN;
        } else if (running) {
            statusTitle.setText("Starting");
            status.setText("Starting the server...");
            dot = 0xFFFF9F2E;
        } else {
            String lan = BelfastService.lanAddress();
            statusTitle.setText("Stopped");
            status.setText("Wi-Fi address: " + (lan != null ? lan : "not connected"));
            dot = 0xFF6B7386;
        }
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(dot);
        statusDot.setBackground(circle);
        startButton.setEnabled(!running);
        stopButton.setEnabled(running);
        startButton.setAlpha(running ? 0.4f : 1f);
        stopButton.setAlpha(running ? 1f : 0.4f);
        applyCompact();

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
                .putBoolean(BelfastService.PREF_DETAILED_LOG, detailedLog.isChecked())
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

    private void exportLog() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "belfast-log-" + stamp + ".txt");
        startActivityForResult(intent, REQUEST_LOG);
    }

    private void writeLog(Uri uri) {
        new Thread(() -> {
            String result;
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("could not open the file");
                }
                BelfastService.exportLog(this, out);
                result = "Log exported.";
            } catch (IOException e) {
                result = "Log export failed: " + e.getMessage();
            }
            String message = result;
            runOnUiThread(() -> toast(message));
        }, "log-export").start();
    }

    private File assetPackDir() {
        return new File(new File(databaseFile().getParentFile(), "assets"), "pack");
    }

    private void importAssets() {
        if (importingAssets) {
            toast("An asset pack is already being imported.");
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Import the asset pack")
                .setItems(new CharSequence[]{"Choose a file", "Download from a URL"}, (dialog, which) -> {
                    if (which == 0) {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("*/*");
                        startActivityForResult(intent, REQUEST_ASSETS);
                    } else {
                        askPackUrl();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void askPackUrl() {
        EditText urlField = field("https://example.com/assetpack.zip");
        urlField.setSingleLine(true);
        urlField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlField.setText(prefs.getString(PREF_PACK_URL, ""));
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(urlField);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Asset pack URL")
                .setMessage("A direct link to the pack's zip file. Keep the app open until the import ends.")
                .setView(box)
                .setPositiveButton("Import", (dialog, which) -> importPackFrom(urlField.getText().toString().trim()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void importPackFrom(String address) {
        URL url;
        try {
            url = new URL(address);
        } catch (MalformedURLException e) {
            url = null;
        }
        if (url == null || url.getHost().isEmpty() || !(url.getProtocol().equals("https") || url.getProtocol().equals("http"))) {
            toast("Enter a full link that starts with https:// or http://.");
            return;
        }
        prefs.edit().putString(PREF_PACK_URL, address).apply();
        URL source = url;
        importAssetPack("from " + url.getHost(), () -> new PackDownload(source));
    }

    private interface PackSource {
        InputStream open() throws IOException;
    }

    private void importAssetPack(String origin, PackSource source) {
        importingAssets = true;
        toast("Importing the asset pack...");
        BelfastService.log("Importing the asset pack " + origin + "...");
        new Thread(() -> {
            String result;
            try {
                File dir = assetPackDir();
                dir.mkdirs();
                int count = 0;
                byte[] buffer = new byte[64 * 1024];
                try (InputStream raw = source.open()) {
                    if (raw == null) {
                        throw new IOException("could not open the file");
                    }
                    ZipInputStream zip = new ZipInputStream(raw);
                    ZipEntry entry;
                    while ((entry = zip.getNextEntry()) != null) {
                        if (entry.isDirectory() || !PACK_ENTRY.matcher(entry.getName()).matches()) {
                            continue;
                        }
                        File target = new File(dir, entry.getName());
                        File part = new File(dir, entry.getName() + ".part");
                        try (OutputStream out = new FileOutputStream(part)) {
                            int n;
                            while ((n = zip.read(buffer)) > 0) {
                                out.write(buffer, 0, n);
                            }
                        }
                        if (!part.renameTo(target)) {
                            part.delete();
                            throw new IOException("could not write " + target.getName());
                        }
                        count++;
                        if (count % 2000 == 0) {
                            BelfastService.log("Asset pack: " + count + " bundles imported" + downloaded(raw) + "...");
                        }
                    }
                }
                if (count == 0) {
                    result = "No bundles found. Use a pack made by the assetpack tool.";
                } else {
                    result = "Asset pack imported: " + count + " bundles.";
                }
            } catch (IOException e) {
                result = "Asset pack import failed: " + e.getMessage();
            }
            String message = result;
            BelfastService.log(message);
            runOnUiThread(() -> {
                importingAssets = false;
                toast(message);
            });
        }).start();
    }

    private static String downloaded(InputStream source) {
        if (!(source instanceof PackDownload) || ((PackDownload) source).length() <= 0) {
            return "";
        }
        PackDownload download = (PackDownload) source;
        return ", " + download.position() * 100 / download.length() + "% downloaded";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQUEST_ASSETS) {
            importAssetPack("from a file", () -> getContentResolver().openInputStream(uri));
            return;
        }
        if (requestCode == REQUEST_LOG) {
            writeLog(uri);
            return;
        }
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

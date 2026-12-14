package com.clgmate.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.app.ProgressDialog;
import android.app.AlarmManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import android.os.Build;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.os.Bundle;
import android.os.Handler;
import android.os.Environment;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ProgressBar;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.HorizontalScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.auth.api.identity.RevokeAccessRequest;
import com.google.android.gms.common.api.Scope;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;
import java.io.File;

public class MainActivity extends Activity {
    private static int BG = Color.rgb(246, 248, 252);
    private static int CARD = Color.rgb(255, 255, 255);
    private static int CARD_ALT = Color.rgb(238, 242, 250);
    private static int CYAN = Color.rgb(79, 70, 229);
    private static int WHITE = Color.rgb(24, 34, 53);
    private static int MUTED = Color.rgb(104, 117, 139);
    private static int PAPER = Color.rgb(255, 255, 255);
    private static int PAPER_LINE = Color.rgb(211, 221, 232);
    private static int GREEN = Color.rgb(22, 163, 110);
    private static int RED = Color.rgb(220, 68, 88);
    private static int AMBER = Color.rgb(204, 139, 35);
    private static int DEEP = Color.rgb(28, 38, 68);
    private static int LINE = Color.rgb(226, 231, 241);
    private static final String[] DAY_NAMES = {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};

    private AppDb db;
    private LinearLayout root;
    private LinearLayout body;
    private ScrollView mainScroll;
    private FrameLayout shellFrame;
    private LinearLayout bottomNav;
    private boolean imeVisible = false;
    private String lastFailedAssistantPrompt = "";
    private LinearLayout assistantComposer;
    private EditText assistantInput;
    private final List<ChatLine> assistantChat = new ArrayList<>();
    private JSONArray pendingAssistantActions;
    private boolean assistantBusy = false;
    private String activeTab = "Today";
    private String lastRenderedTab = "Today";
    private final Deque<String> tabHistory = new ArrayDeque<>();
    private boolean suppressTabHistory = false;
    private OnBackInvokedCallback systemBackCallback;
    private Calendar selectedDate = Calendar.getInstance();
    private Calendar rangeStart = Calendar.getInstance();
    private Calendar rangeEnd = Calendar.getInstance();
    private Spinner timetableDaySpinner;
    private SharedPreferences preferences;
    private long pendingPromptClassId = -1;
    private String pendingPromptDate;
    private static final int REQUEST_ROUTINE_IMAGE = 2046;
    private static final int REQUEST_ROUTINE_EXPORT = 2047;
    private static final int REQUEST_ROUTINE_CAMERA = 2048;
    private static final int REQUEST_PROFILE_IMAGE = 2049;
    private static final int REQUEST_DRIVE_AUTH = 2050;
    private static final int REQUEST_BACKUP_EXPORT = 2051;
    private static final int REQUEST_BACKUP_IMPORT = 2052;
    private static final int REQUEST_GOOGLE_SIGN_IN = 2053;
    private String pendingBackupAction = "connect";
    private Uri cameraOutputUri;
    private final ExecutorService aiExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private LinearLayout routineRowsContainer;
    private final List<RoutineSheetRow> routineSheetRows = new ArrayList<>();
    private final Set<Long> routineOriginalIds = new HashSet<>();

    private static class ChatLine {
        final boolean fromUser;
        final String message;
        ChatLine(boolean fromUser, String message) { this.fromUser = fromUser; this.message = message; }
    }

    private static class RoutineSheetRow {
        long id;
        int day;
        EditText date, start, end, subject, teacher, room;
        LinearLayout view;
    }

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        db = new AppDb(this);
        preferences = getSharedPreferences("clg_mate_preferences", MODE_PRIVATE);
        boolean systemSnapshotExists = BackupArchive.hasSystemBackupSnapshot(this);
        boolean systemSnapshotRestored = BackupArchive.restoreSystemSnapshotIfPresent(this, db);
        // Never overwrite a restored snapshot if validation/recovery failed on a fresh device.
        if (!systemSnapshotExists || systemSnapshotRestored || db.hasAnyBackupData() || BackupArchive.wasSystemSnapshotApplied(this)) {
            try { BackupArchive.refreshAutoBackupSnapshot(this, db); } catch (Exception ignored) { }
        }
        applyThemePalette();
        ReminderReceiver.createChannel(this);
        AlarmScheduler.scheduleAll(this);
        BackupWorkScheduler.configure(this);
        AppCheckHelper.init(this);
        FirestoreSyncWorker.schedulePeriodic(this);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
        }
        String dateFromIntent = getIntent().getStringExtra("selected_date");
        if (dateFromIntent != null) setCalendarDate(selectedDate, dateFromIntent);
        pendingPromptClassId = getIntent().getLongExtra("prompt_class_id", -1);
        pendingPromptDate = getIntent().getStringExtra("selected_date");
        buildShell();
        render();
        registerSystemBackHandler();
        if (systemSnapshotExists && !systemSnapshotRestored && !db.hasAnyBackupData() && !BackupArchive.wasSystemSnapshotApplied(this)) {
            root.postDelayed(() -> Toast.makeText(this, "Android backup was found but could not be restored. The original backup snapshot was kept; use Cloud Backup or Import to recover your data.", Toast.LENGTH_LONG).show(), 700);
        }
        showStartupAnimation();
        if (studentName().isEmpty()) root.postDelayed(this::showWelcomeSetup, 1450);
        else if (pendingPromptClassId > 0) root.postDelayed(() -> showAttendancePrompt(pendingPromptClassId, pendingPromptDate), 300);
    }

    @Override protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && systemBackCallback != null) {
            try { getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(systemBackCallback); } catch (Exception ignored) { }
        }
        aiExecutor.shutdownNow();
        if (db != null) db.close();
        super.onDestroy();
    }

    private void registerSystemBackHandler() {
        if (Build.VERSION.SDK_INT >= 33) {
            systemBackCallback = this::handleBackPressed;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, systemBackCallback);
        }
    }

    /**
     * Predictable Android Back behaviour:
     * 1) dismiss the keyboard first;
     * 2) navigate to the previously visited app section;
     * 3) return to Home when no tab history remains;
     * 4) ask before exiting from Home.
     */
    @Override public void onBackPressed() {
        handleBackPressed();
    }

    private void handleBackPressed() {
        if (hideKeyboardIfVisible()) return;

        if (!"Today".equals(activeTab)) {
            String destination = null;
            while (!tabHistory.isEmpty() && destination == null) {
                String candidate = tabHistory.removeLast();
                if (!candidate.equals(activeTab) && isKnownTab(candidate)) destination = candidate;
            }
            if (destination == null) destination = "Today";
            suppressTabHistory = true;
            activeTab = destination;
            render();
            suppressTabHistory = false;
            return;
        }

        showExitConfirmation();
    }

    private boolean hideKeyboardIfVisible() {
        boolean inputHasFocus = assistantInput != null && assistantInput.hasFocus();
        if (!imeVisible && !inputHasFocus) return false;
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (focus == null && assistantInput != null) focus = assistantInput;
            if (focus != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            if (assistantInput != null) assistantInput.clearFocus();
        } catch (Exception ignored) { }
        return true;
    }

    private boolean isKnownTab(String tab) {
        return "Today".equals(tab) || "Timetable".equals(tab) || "Gemini".equals(tab)
                || "Dates".equals(tab) || "Stats".equals(tab) || "Notes".equals(tab);
    }

    private void showExitConfirmation() {
        new AlertDialog.Builder(this)
                .setTitle("Exit CLG MATE?")
                .setMessage("Do you want to close the app? Your saved routine and attendance data will remain on this device.")
                .setNegativeButton("Stay in app", null)
                .setPositiveButton("Exit", (dialog, which) -> finish())
                .show();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        long id = intent.getLongExtra("prompt_class_id", -1);
        String date = intent.getStringExtra("selected_date");
        if (id > 0) root.post(() -> showAttendancePrompt(id, date));
        else if (intent.getStringExtra("selected_date") != null) {
            setCalendarDate(selectedDate, intent.getStringExtra("selected_date"));
            activeTab = "Today";
            render();
        }
    }

    private SharedPreferences prefs() {
        if (preferences == null) preferences = getSharedPreferences("clg_mate_preferences", MODE_PRIVATE);
        return preferences;
    }

    private String studentName() { return prefs().getString("student_name", "").trim(); }
    private String studentGroup() { return prefs().getString("student_group", "D").trim(); }
    private int attendanceGoal() { return Math.max(1, Math.min(100, prefs().getInt("attendance_goal", 75))); }

    private boolean isDarkTheme() {
        String mode = prefs().getString("appearance_theme", "light");
        if ("dark".equals(mode)) return true;
        if ("system".equals(mode)) {
            int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return night == Configuration.UI_MODE_NIGHT_YES;
        }
        return false;
    }

    private void applyThemePalette() {
        try {
            getTheme().applyStyle(isDarkTheme() ? android.R.style.Theme_Material_NoActionBar
                    : android.R.style.Theme_Material_Light_NoActionBar, true);
        } catch (Exception ignored) { }
        if (isDarkTheme()) {
            BG = Color.rgb(13, 19, 32); CARD = Color.rgb(23, 32, 50); CARD_ALT = Color.rgb(35, 48, 70);
            CYAN = Color.rgb(143, 151, 255); WHITE = Color.rgb(238, 243, 251); MUTED = Color.rgb(160, 174, 195);
            PAPER = Color.rgb(27, 37, 56); PAPER_LINE = Color.rgb(57, 70, 92); GREEN = Color.rgb(54, 204, 144);
            RED = Color.rgb(255, 105, 125); AMBER = Color.rgb(245, 190, 83); DEEP = Color.rgb(28, 39, 72); LINE = Color.rgb(47, 61, 83);
        } else {
            BG = Color.rgb(246, 248, 252); CARD = Color.rgb(255, 255, 255); CARD_ALT = Color.rgb(238, 242, 250);
            CYAN = Color.rgb(79, 70, 229); WHITE = Color.rgb(24, 34, 53); MUTED = Color.rgb(104, 117, 139);
            PAPER = Color.rgb(255, 255, 255); PAPER_LINE = Color.rgb(211, 221, 232); GREEN = Color.rgb(22, 163, 110);
            RED = Color.rgb(220, 68, 88); AMBER = Color.rgb(204, 139, 35); DEEP = Color.rgb(28, 38, 68); LINE = Color.rgb(226, 231, 241);
        }
        if (getWindow() != null) {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
    }

    private boolean use24HourTime() { return prefs().getBoolean("time_format_24", true); }

    private String formatTime(String stored) {
        String value = normalizeTime(stored);
        if (value.isEmpty()) return safe(stored);
        try {
            int hour = Integer.parseInt(value.substring(0, 2));
            int minute = Integer.parseInt(value.substring(3, 5));
            if (use24HourTime()) return String.format(Locale.US, "%02d:%02d", hour, minute);
            int displayHour = hour % 12; if (displayHour == 0) displayHour = 12;
            return String.format(Locale.US, "%d:%02d %s", displayHour, minute, hour < 12 ? "AM" : "PM");
        } catch (Exception ignored) { return safe(stored); }
    }

    private void buildShell() {
        // Android 15+ draws app content edge-to-edge. Apply system and IME insets
        // ourselves so the header never sits under the status icons and the
        // Gemini composer remains directly above the keyboard.
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setStatusBarContrastEnforced(false);
        }

        shellFrame = new FrameLayout(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        shellFrame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(shellFrame);

        if (Build.VERSION.SDK_INT >= 23) {
            int flags = 0;
            if (!isDarkTheme()) flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(11), dp(18), dp(11));
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setBackgroundColor(CARD);
        ImageView logo = new ImageView(this);
        logo.setImageResource(com.clgmate.app.R.drawable.clg_mate_logo);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        logo.setBackground(rounded(CARD, 15, 0, 0, 0));
        header.addView(logo, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(dp(11), 0, 0, 0);
        TextView title = text("CLG MATE", 19, WHITE, true);
        TextView sub = text("COLLEGE • ROUTINE • ATTENDANCE", 9, MUTED, true);
        titleBox.addView(title); titleBox.addView(sub);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, -2, 1));
        TextView alarm = text("◷", 21, CYAN, true);
        alarm.setGravity(Gravity.CENTER);
        alarm.setBackground(rounded(CARD_ALT, 14, 0, 0, 0));
        header.addView(alarm, new LinearLayout.LayoutParams(dp(44), dp(44)));
        alarm.setOnClickListener(v -> openReminderSettings());
        FrameLayout avatar = new FrameLayout(this);
        avatar.setBackground(rounded(CYAN, 24, 0, 0, 0));
        avatar.setClipToOutline(true);
        String savedPhoto = prefs().getString("profile_photo_uri", "");
        ImageView photo = new ImageView(this);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        boolean photoLoaded = false;
        if (!savedPhoto.isEmpty()) {
            try { photoLoaded = loadProfilePhoto(photo, Uri.parse(savedPhoto), 44); } catch (Exception ignored) { }
        }
        if (photoLoaded) {
            avatar.addView(photo, new FrameLayout.LayoutParams(-1, -1));
        } else {
            TextView initials = text(profileInitials(), 14, Color.WHITE, true);
            initials.setGravity(Gravity.CENTER);
            avatar.addView(initials, new FrameLayout.LayoutParams(-1, -1));
        }
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(44), dp(44));
        avatarParams.leftMargin = dp(10);
        header.addView(avatar, avatarParams);
        avatar.setOnClickListener(v -> openProfileSettings());
        root.addView(header);
        View headerLine = new View(this); headerLine.setBackgroundColor(LINE);
        root.addView(headerLine, new LinearLayout.LayoutParams(-1, dp(1)));

        mainScroll = new ScrollView(this);
        mainScroll.setFillViewport(false);
        mainScroll.setClipToPadding(false);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(17), dp(15), dp(17), dp(20));
        mainScroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        assistantComposer = buildAssistantComposer();
        assistantComposer.setVisibility(View.GONE);
        root.addView(assistantComposer, new LinearLayout.LayoutParams(-1, -2));

        bottomNav = new LinearLayout(this);
        bottomNav.setGravity(Gravity.CENTER);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(CARD);
        bottomNav.setElevation(dp(12));
        bottomNav.setPadding(dp(4), dp(5), dp(4), dp(5));
        rebuildNavSelection();
        root.addView(bottomNav, new LinearLayout.LayoutParams(-1, dp(78)));

        ViewCompat.setOnApplyWindowInsetsListener(shellFrame, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            boolean keyboardVisible = windowInsets.isVisible(WindowInsetsCompat.Type.ime());
            int bottom = Math.max(bars.bottom, ime.bottom);
            root.setPadding(bars.left, bars.top, bars.right, bottom);
            boolean hideNavigation = keyboardVisible && "Gemini".equals(activeTab);
            bottomNav.setVisibility(hideNavigation ? View.GONE : View.VISIBLE);
            if (keyboardVisible && !imeVisible && "Gemini".equals(activeTab)) {
                mainScroll.post(() -> mainScroll.fullScroll(View.FOCUS_DOWN));
            }
            imeVisible = keyboardVisible;
            return windowInsets;
        });
        shellFrame.post(() -> ViewCompat.requestApplyInsets(shellFrame));
    }

    private LinearLayout buildAssistantComposer() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(CARD);
        panel.setElevation(dp(10));
        View line = new View(this); line.setBackgroundColor(LINE);
        panel.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.HORIZONTAL);
        shell.setGravity(Gravity.CENTER_VERTICAL);
        shell.setPadding(dp(12), dp(9), dp(12), dp(10));
        TextView attach = text("＋", 24, CYAN, true);
        attach.setGravity(Gravity.CENTER);
        attach.setBackground(rounded(CARD_ALT, 16, 0, 0, 0));
        shell.addView(attach, new LinearLayout.LayoutParams(dp(50), dp(58)));
        attach.setOnClickListener(v -> openRoutineImagePicker());

        assistantInput = new EditText(this);
        assistantInput.setTextSize(16);
        assistantInput.setTextColor(WHITE);
        assistantInput.setHintTextColor(MUTED);
        assistantInput.setHint("Write a command for Gemini…");
        assistantInput.setMinLines(1);
        assistantInput.setMaxLines(4);
        assistantInput.setMinHeight(dp(58));
        assistantInput.setMaxHeight(dp(126));
        assistantInput.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        assistantInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        assistantInput.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        assistantInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        assistantInput.setBackground(rounded(BG, 18, 0, 0, 0));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(0, -2, 1);
        inputParams.leftMargin = dp(8); inputParams.rightMargin = dp(8);
        shell.addView(assistantInput, inputParams);

        Button send = new Button(this);
        send.setText("➤"); send.setTextSize(19); send.setTextColor(Color.WHITE); send.setAllCaps(false);
        send.setMinWidth(0); send.setMinimumWidth(0); send.setPadding(0, 0, 0, 0);
        send.setBackground(rounded(CYAN, 16, 0, 0, 0));
        shell.addView(send, new LinearLayout.LayoutParams(dp(56), dp(58)));
        send.setOnClickListener(v -> sendAssistantPrompt());
        assistantInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendAssistantPrompt(); return true; }
            return false;
        });
        assistantInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && mainScroll != null) mainScroll.post(() -> mainScroll.fullScroll(View.FOCUS_DOWN));
        });
        panel.addView(shell);
        return panel;
    }

    private void showStartupAnimation() {
        if (shellFrame == null) return;
        FrameLayout splash = new FrameLayout(this);
        View decor = getWindow().getDecorView();
        int originalSystemUiFlags = decor.getSystemUiVisibility();
        decor.setSystemUiVisibility(originalSystemUiFlags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(24, 34, 75), Color.rgb(45, 57, 130), Color.rgb(79, 70, 229)});
        splash.setBackground(background);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        ImageView logo = new ImageView(this);
        logo.setImageResource(com.clgmate.app.R.drawable.clg_mate_logo);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(104), dp(104));
        lp.bottomMargin = dp(20);
        center.addView(logo, lp);
        TextView title = text("CLG MATE", 29, Color.WHITE, true); title.setGravity(Gravity.CENTER);
        TextView line = text("YOUR COLLEGE DAY, UNDER CONTROL", 10, Color.rgb(221, 229, 255), true);
        line.setGravity(Gravity.CENTER); line.setPadding(0, dp(7), 0, 0);
        center.addView(title); center.addView(line);
        ProgressBar progress = new ProgressBar(this);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(72), dp(4)); pp.topMargin = dp(28);
        center.addView(progress, pp);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        splash.addView(center, cp);
        splash.setAlpha(0f); splash.setScaleX(0.96f); splash.setScaleY(0.96f);
        shellFrame.addView(splash, new FrameLayout.LayoutParams(-1, -1));
        splash.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new DecelerateInterpolator()).start();
        logo.setScaleX(0.76f); logo.setScaleY(0.76f);
        logo.animate().scaleX(1f).scaleY(1f).setStartDelay(120).setDuration(520).setInterpolator(new android.view.animation.OvershootInterpolator()).start();
        mainHandler.postDelayed(() -> splash.animate().alpha(0f).scaleX(1.035f).scaleY(1.035f).setDuration(300)
                .withEndAction(() -> {
                    shellFrame.removeView(splash);
                    decor.setSystemUiVisibility(originalSystemUiFlags);
                }).start(), 1050);
    }

    private void render() {
        if (!"Gemini".equals(activeTab) && assistantInput != null && (imeVisible || assistantInput.hasFocus())) {
            hideKeyboardIfVisible();
        }
        if (!activeTab.equals(lastRenderedTab)) {
            if (!suppressTabHistory && isKnownTab(lastRenderedTab)) {
                tabHistory.addLast(lastRenderedTab);
                while (tabHistory.size() > 20) tabHistory.removeFirst();
            }
            lastRenderedTab = activeTab;
        }
        body.removeAllViews();
        if ("Today".equals(activeTab)) renderToday();
        else if ("Timetable".equals(activeTab)) renderTimetable();
        else if ("Gemini".equals(activeTab)) renderGemini();
        else if ("Dates".equals(activeTab)) renderDates();
        else if ("Stats".equals(activeTab)) renderStats();
        else renderNotes();
        assistantComposer.setVisibility("Gemini".equals(activeTab) ? View.VISIBLE : View.GONE);
        rebuildNavSelection();
        if (shellFrame != null) ViewCompat.requestApplyInsets(shellFrame);
        body.setAlpha(0.72f); body.setTranslationY(dp(7));
        body.animate().alpha(1f).translationY(0).setDuration(180).start();
        if ("Gemini".equals(activeTab) && !assistantChat.isEmpty() && mainScroll != null) {
            mainScroll.post(() -> mainScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void rebuildNavSelection() {
        if (bottomNav == null) return;
        String[] tabs = {"Today", "Timetable", "Gemini", "Dates", "Stats", "Notes"};
        String[] labels = {"Home", "Routine", "Gemini", "Dates", "Stats", "Notes"};
        String[] icons = {"⌂", "▦", "✦", "▣", "◔", "✎"};
        bottomNav.removeAllViews();
        for (int i = 0; i < tabs.length; i++) {
            final String tab = tabs[i];
            boolean selected = tab.equals(activeTab);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(2), dp(5), dp(2), dp(5));
            item.setBackground(rounded(selected ? CARD_ALT : CARD, 14, 0, 0, 0));
            TextView glyph = text(icons[i], 25, selected ? CYAN : MUTED, true);
            glyph.setGravity(Gravity.CENTER);
            TextView label = text(labels[i], 12, selected ? CYAN : MUTED, selected);
            label.setGravity(Gravity.CENTER);
            item.addView(glyph);
            item.addView(label);
            item.setContentDescription(labels[i]);
            item.setMinimumHeight(dp(68));
            item.setOnClickListener(v -> {
                if (tab.equals(activeTab)) return;
                if (!"Gemini".equals(tab)) hideKeyboardIfVisible();
                activeTab = tab;
                render();
            });
            bottomNav.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
    }

    private void renderToday() {
        String name = studentName();
        TextView eyebrow = text("YOUR COLLEGE OVERVIEW", 10, CYAN, true); eyebrow.setPadding(0, dp(1), 0, dp(5)); body.addView(eyebrow);
        addHeading(name.isEmpty() ? "Welcome to CLG MATE" : "Hello, " + name, "Your routine, attendance and study plan in one place");
        addGoalCard();

        LinearLayout dateCard = card();
        dateCard.setBackground(rounded(DEEP, 21, 0, 0, 0));
        LinearLayout dateRow = horizontal();
        LinearLayout dateTitles = new LinearLayout(this); dateTitles.setOrientation(LinearLayout.VERTICAL);
        dateTitles.addView(text(new SimpleDateFormat("EEEE", Locale.getDefault()).format(selectedDate.getTime()).toUpperCase(Locale.getDefault()), 10, Color.rgb(186, 198, 255), true));
        dateTitles.addView(text(formatDate(selectedDate), 18, Color.WHITE, true));
        dateRow.addView(dateTitles, new LinearLayout.LayoutParams(0, -2, 1));
        Button choose = actionButton("Choose date  ▾", Color.rgb(61, 75, 132), Color.WHITE, v -> pickDate(selectedDate, d -> { selectedDate = d; render(); }));
        dateRow.addView(choose, new LinearLayout.LayoutParams(dp(132), dp(48)));
        dateCard.addView(dateRow); body.addView(dateCard);

        String date = formatIso(selectedDate);
        String holiday = db.getHolidayKind(date);
        if (holiday != null) {
            LinearLayout off = card();
            off.addView(text("DAY OFF", 10, AMBER, true));
            off.addView(text("OFFICIAL".equals(holiday) ? "Official holiday" : "College closed", 18, WHITE, true));
            off.addView(text("No regular classes are scheduled for this date.", 12, MUTED, false));
            off.addView(actionButton("Remove day-off setting", CARD_ALT, CYAN, v -> { db.clearHoliday(date); render(); }));
            body.addView(off);
        } else {
            List<AppDb.ClassItem> classes = db.getClassesForDate(date, selectedDate.get(Calendar.DAY_OF_WEEK));
            LinearLayout section = horizontal();
            section.addView(text("Today's classes", 16, WHITE, true), new LinearLayout.LayoutParams(0, dp(34), 1));
            section.addView(text(classes.size() + " scheduled", 11, MUTED, true));
            body.addView(section);
            if (classes.isEmpty()) {
                LinearLayout empty = card();
                empty.addView(text("No classes scheduled", 16, WHITE, true));
                empty.addView(text("Add a class here or create your weekly routine.", 12, MUTED, false));
                empty.addView(actionButton("Open routine sheet", CARD_ALT, CYAN, v -> { activeTab = "Timetable"; render(); }));
                body.addView(empty);
            } else {
                for (AppDb.ClassItem item : classes) addSessionCard(item, date);
            }
        }

        addHeading("Quick actions", "The tools you use most");
        LinearLayout actions1 = horizontal();
        actions1.addView(actionButton("＋ Add class", CYAN, Color.WHITE, v -> openClassDialog(null, true)), new LinearLayout.LayoutParams(0, dp(56), 1));
        actions1.addView(actionButton("▦ Weekly routine", CARD_ALT, WHITE, v -> { activeTab = "Timetable"; render(); }), new LinearLayout.LayoutParams(0, dp(56), 1));
        body.addView(actions1);
        LinearLayout actions2 = horizontal();
        actions2.addView(actionButton("✦ Ask Gemini", Color.rgb(236, 234, 255), CYAN, v -> { activeTab = "Gemini"; render(); }), new LinearLayout.LayoutParams(0, dp(56), 1));
        actions2.addView(actionButton("＋ Quick note", CARD_ALT, WHITE, v -> openNoteDialog(null)), new LinearLayout.LayoutParams(0, dp(56), 1));
        body.addView(actions2);

        LinearLayout tip = card();
        tip.addView(text("Make your week smarter", 14, WHITE, true));
        tip.addView(text("Upload a timetable photo or tell Gemini how you want to organize your class periods.", 12, MUTED, false));
        tip.addView(actionButton("Open Gemini workspace  →", CARD_ALT, CYAN, v -> { activeTab = "Gemini"; render(); }));
        body.addView(tip);
    }

    private void addSessionCard(AppDb.ClassItem item, String date) {
        LinearLayout c = card();
        LinearLayout top = horizontal();
        LinearLayout labels = new LinearLayout(this); labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(formatTime(item.startTime) + " – " + formatTime(item.endTime), 13, CYAN, true));
        labels.addView(text(item.subject, 18, WHITE, true));
        String detail = (item.teacher == null || item.teacher.trim().isEmpty() ? "Teacher not set" : item.teacher);
        if (item.room != null && !item.room.trim().isEmpty()) detail += "  •  " + item.room;
        labels.addView(text(detail, 12, MUTED, false));
        top.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        String source = item.dayOfWeek == 0 ? "ONE-DAY" : "WEEKLY";
        top.addView(text(source, 9, AMBER, true));
        c.addView(top);
        if (db.isClassCancelled(date, item.id)) {
            c.addView(text("Cancelled for this date", 12, RED, true));
            c.addView(actionButton("Restore this class", CARD_ALT, CYAN, v -> { db.restoreClassOnDate(date, item.id); render(); }));
        } else {
            int status = db.getStatus(date, item.id);
            TextView current = text(statusLabel(status), 12, statusColor(status), true);
            current.setPadding(0, dp(8), 0, dp(5));
            c.addView(current);
            LinearLayout mark = horizontal();
            mark.addView(actionButton("✓ Attended", GREEN, Color.WHITE, v -> { db.setStatus(date, item.id, AppDb.ATTENDED); render(); }), new LinearLayout.LayoutParams(0, dp(54), 1));
            mark.addView(actionButton("Not attended", RED, Color.WHITE, v -> { db.setStatus(date, item.id, AppDb.MISSED); render(); }), new LinearLayout.LayoutParams(0, dp(54), 1));
            mark.addView(actionButton("Officially off", AMBER, Color.rgb(30, 25, 10), v -> { db.setStatus(date, item.id, AppDb.OFF); render(); }), new LinearLayout.LayoutParams(0, dp(54), 1));
            c.addView(mark);
            if (status != 0) {
                c.addView(actionButton("↶ Unmark attendance", CARD_ALT, AMBER, v -> {
                    new AlertDialog.Builder(this).setTitle("Remove attendance mark?")
                            .setMessage("This class will return to Not marked. Its class note will be kept.")
                            .setNegativeButton("Keep mark", null)
                            .setPositiveButton("Unmark", (dialog, which) -> { db.clearStatus(date, item.id); render(); })
                            .show();
                }));
            }
            LinearLayout actions = horizontal();
            actions.addView(actionButton("Edit", CARD_ALT, WHITE, v -> openClassDialog(item, item.dayOfWeek == 0)), new LinearLayout.LayoutParams(0, dp(54), 1));
            actions.addView(actionButton("Cancel this class", CARD_ALT, AMBER, v -> new AlertDialog.Builder(this).setTitle("Cancel this class?").setMessage("Only " + item.subject + " on " + formatDate(selectedDate) + " will be cancelled. The weekly timetable will remain unchanged.").setNegativeButton("Keep class", null).setPositiveButton("Cancel class", (d,w) -> { db.cancelClassOnDate(date, item.id); render(); }).show()), new LinearLayout.LayoutParams(0, dp(54), 1));
            actions.addView(actionButton("Note", CARD_ALT, CYAN, v -> openClassNote(item, date)), new LinearLayout.LayoutParams(0, dp(54), 1));
            c.addView(actions);
        }
        body.addView(c);
    }

    private void renderTimetable() {
        addHeading("My weekly routine", "Edit your classes one by one. Each day is shown as a simple mobile-friendly list.");

        LinearLayout aiCard = card();
        aiCard.addView(text("SMART ROUTINE IMPORT", 10, CYAN, true));
        aiCard.addView(text("Upload a timetable photo and Gemini will prepare class entries for you to review. You can also edit every field manually below.", 12, MUTED, false));
        aiCard.addView(actionButton("✦ Scan routine photo", CYAN, Color.WHITE, v -> openRoutineImagePicker()));
        aiCard.addView(actionButton("Open Gemini assistant", CARD_ALT, WHITE, v -> { activeTab = "Gemini"; render(); }));
        body.addView(aiCard);

        LinearLayout guide = card();
        guide.addView(text("HOW TO EDIT", 10, CYAN, true));
        guide.addView(text("1. Edit the subject and time fields.  2. Leave Date blank for a weekly class, or enter a date in YYYY-MM-DD format for a one-day class.  3. Tap Save routine.", 12, MUTED, false));
        guide.addView(text("Times are stored safely in 24-hour format. Your selected 12/24-hour setting only changes how times are displayed.", 11, MUTED, false));
        guide.addView(text("Careful: removing an existing class row and saving the routine also removes that class's attendance history.", 11, AMBER, false));
        body.addView(guide);

        routineSheetRows.clear();
        routineOriginalIds.clear();
        routineRowsContainer = new LinearLayout(this);
        routineRowsContainer.setOrientation(LinearLayout.VERTICAL);
        List<AppDb.ClassItem> saved = db.getAllClasses();
        Collections.sort(saved, (a, b) -> {
            int da = routineDayForClass(a), dbb = routineDayForClass(b);
            if (da != dbb) return Integer.compare(dayOrderIndex(da), dayOrderIndex(dbb));
            return safe(a.startTime).compareTo(safe(b.startTime));
        });
        int[] dayOrder = {2, 3, 4, 5, 6, 7, 1};
        for (int day : dayOrder) {
            int count = 0;
            for (AppDb.ClassItem item : saved) {
                if (routineDayForClass(item) == day) {
                    routineOriginalIds.add(item.id);
                    addRoutineSheetRow(day, item);
                    count++;
                }
            }
            if (count == 0) addRoutineSheetRow(day, null);
        }
        body.addView(routineRowsContainer);

        LinearLayout sheetActions = horizontal();
        sheetActions.addView(actionButton("＋ Add row", CARD_ALT, CYAN, v -> chooseRoutineDay()), new LinearLayout.LayoutParams(0, dp(56), 1));
        sheetActions.addView(actionButton("Save routine", CYAN, Color.WHITE, v -> saveRoutineSheet()), new LinearLayout.LayoutParams(0, dp(56), 1));
        body.addView(sheetActions);
        body.addView(actionButton("Export to Excel / WPS  ↓", CARD_ALT, CYAN, v -> exportRoutineSheet()));
        body.addView(actionButton("Browse class templates", CARD_ALT, WHITE, v -> openTemplateDialog(false)));
    }

    private int dayOrderIndex(int day) {
        int[] order = {2, 3, 4, 5, 6, 7, 1};
        for (int i = 0; i < order.length; i++) if (order[i] == day) return i;
        return 7;
    }

    private int routineDayForClass(AppDb.ClassItem item) {
        if (item.dayOfWeek >= Calendar.SUNDAY && item.dayOfWeek <= Calendar.SATURDAY) return item.dayOfWeek;
        if (item.specificDate != null && !item.specificDate.trim().isEmpty()) {
            try {
                Date date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(item.specificDate);
                Calendar c = Calendar.getInstance(); c.setTime(date); return c.get(Calendar.DAY_OF_WEEK);
            } catch (Exception ignored) { }
        }
        return Calendar.MONDAY;
    }

    private void addRoutineSheetRow(int day, AppDb.ClassItem existing) {
        RoutineSheetRow data = new RoutineSheetRow();
        data.id = existing == null ? 0 : existing.id;
        data.day = day;
        data.view = card();
        LinearLayout heading = horizontal();
        TextView dayLabel = text(DAY_NAMES[day - 1], 15, CYAN, true);
        heading.addView(dayLabel, new LinearLayout.LayoutParams(0, dp(40), 1));
        Button remove = actionButton("Remove row", Color.rgb(253, 235, 237), RED, v -> {
            routineSheetRows.remove(data);
            if (routineRowsContainer != null) routineRowsContainer.removeView(data.view);
        });
        remove.setTextSize(12);
        remove.setLayoutParams(new LinearLayout.LayoutParams(dp(112), dp(40)));
        heading.addView(remove);
        data.view.addView(heading);

        data.subject = routineCell("Subject / class name *", existing == null ? "" : safe(existing.subject));
        data.view.addView(data.subject);

        LinearLayout times = horizontal();
        data.start = routineCell("Start time (e.g. 09:20 or 9:20 AM)", existing == null ? "" : formatTime(existing.startTime));
        data.end = routineCell("End time (e.g. 10:15 or 10:15 AM)", existing == null ? "" : formatTime(existing.endTime));
        data.start.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        data.end.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(0, -2, 1);
        timeParams.rightMargin = dp(4);
        times.addView(data.start, timeParams);
        LinearLayout.LayoutParams endParams = new LinearLayout.LayoutParams(0, -2, 1);
        endParams.leftMargin = dp(4);
        times.addView(data.end, endParams);
        data.view.addView(times);

        data.date = routineCell("Specific date (optional: YYYY-MM-DD)", existing == null ? "" : safe(existing.specificDate));
        data.view.addView(data.date);

        LinearLayout details = horizontal();
        data.teacher = routineCell("Teacher / faculty", existing == null ? "" : safe(existing.teacher));
        data.room = routineCell("Room / lab", existing == null ? "" : safe(existing.room));
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(0, -2, 1);
        detailParams.rightMargin = dp(4);
        details.addView(data.teacher, detailParams);
        LinearLayout.LayoutParams roomParams = new LinearLayout.LayoutParams(0, -2, 1);
        roomParams.leftMargin = dp(4);
        details.addView(data.room, roomParams);
        data.view.addView(details);
        routineRowsContainer.addView(data.view);
        routineSheetRows.add(data);
    }

    private EditText routineCell(String hint, String value) {
        EditText e = edit(hint, value);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setMinHeight(dp(52));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        return e;
    }

    private void chooseRoutineDay() {
        new AlertDialog.Builder(this).setTitle("Choose a fixed day")
                .setItems(DAY_NAMES, (dialog, which) -> addRoutineSheetRow(which + 1, null))
                .setNegativeButton("Cancel", null).show();
    }

    private void saveRoutineSheet() {
        Set<Long> retained = new HashSet<>();
        int savedCount = 0;
        for (RoutineSheetRow row : routineSheetRows) {
            String subject = row.subject.getText().toString().trim();
            String teacher = row.teacher.getText().toString().trim();
            String room = row.room.getText().toString().trim();
            String date = row.date.getText().toString().trim();
            String startInput = row.start.getText().toString().trim();
            String endInput = row.end.getText().toString().trim();
            String start = normalizeTime(startInput);
            String end = normalizeTime(endInput);
            boolean any = !subject.isEmpty() || !teacher.isEmpty() || !room.isEmpty() || !date.isEmpty() || !start.isEmpty() || !end.isEmpty();
            if (!any) continue;
            if (subject.isEmpty()) { row.subject.setError("Subject is required"); row.subject.requestFocus(); return; }
            if (!isValidTime(start) || !isValidTime(end) || start.compareTo(end) >= 0) {
                row.start.setError("Enter valid times; e.g. 09:20 or 9:20 AM. End must be later."); row.start.requestFocus(); return;
            }
            if (!date.isEmpty()) {
                int dateDay = dayFromIso(date);
                if (dateDay < 1) { row.date.setError("Use YYYY-MM-DD"); row.date.requestFocus(); return; }
                if (dateDay != row.day) { row.date.setError("Date must match " + DAY_NAMES[row.day - 1]); row.date.requestFocus(); return; }
            }
            AppDb.ClassItem item = new AppDb.ClassItem();
            item.id = row.id;
            item.dayOfWeek = date.isEmpty() ? row.day : 0;
            item.specificDate = date.isEmpty() ? null : date;
            item.subject = subject;
            item.teacher = teacher;
            item.room = room;
            item.startTime = start;
            item.endTime = end;
            item.reminderMinutes = prefs().getInt("default_reminder_minutes", 20);
            long id = db.saveClass(item);
            retained.add(id);
            savedCount++;
        }
        for (Long oldId : routineOriginalIds) {
            if (!retained.contains(oldId)) {
                db.deleteClass(oldId);
                AlarmScheduler.cancel(this, oldId);
            }
        }
        AlarmScheduler.scheduleAll(this);
        Toast.makeText(this, savedCount + " routine row(s) saved", Toast.LENGTH_LONG).show();
        render();
    }

    private boolean isValidTime(String value) {
        if (value == null || !value.matches("\\d{2}:\\d{2}")) return false;
        try { int h = Integer.parseInt(value.substring(0, 2)); int m = Integer.parseInt(value.substring(3, 5)); return h >= 0 && h <= 23 && m >= 0 && m <= 59; }
        catch (Exception e) { return false; }
    }

    private int dayFromIso(String value) {
        try {
            if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) return -1;
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US); f.setLenient(false);
            Date d = f.parse(value);
            Calendar c = Calendar.getInstance(); c.setTime(d); return c.get(Calendar.DAY_OF_WEEK);
        } catch (Exception e) { return -1; }
    }

    private Calendar parseIsoCalendar(String value) {
        try {
            if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) return null;
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            format.setLenient(false);
            Date date = format.parse(value);
            if (date == null) return null;
            Calendar result = Calendar.getInstance();
            result.setTime(date);
            result.set(Calendar.HOUR_OF_DAY, 0);
            result.set(Calendar.MINUTE, 0);
            result.set(Calendar.SECOND, 0);
            result.set(Calendar.MILLISECOND, 0);
            return result;
        } catch (Exception ignored) { return null; }
    }

    private void exportRoutineSheet() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/csv");
        intent.putExtra(Intent.EXTRA_TITLE, "CLG-MATE-Routine.csv");
        startActivityForResult(intent, REQUEST_ROUTINE_EXPORT);
    }

    private void writeRoutineCsv(Uri destination) {
        try {
            StringBuilder csv = new StringBuilder("\uFEFFDay,Date,Start,End,Subject,Teacher,Room\r\n");
            List<AppDb.ClassItem> items = db.getAllClasses();
            Collections.sort(items, new Comparator<AppDb.ClassItem>() {
                @Override public int compare(AppDb.ClassItem a, AppDb.ClassItem b) {
                    int da = dayOrderIndex(routineDayForClass(a)), dbb = dayOrderIndex(routineDayForClass(b));
                    if (da != dbb) return Integer.compare(da, dbb);
                    return safe(a.startTime).compareTo(safe(b.startTime));
                }
            });
            if (items.isEmpty()) {
                int[] order = {2, 3, 4, 5, 6, 7, 1};
                for (int day : order) csv.append(csvCell(DAY_NAMES[day - 1])).append(",,,,,,").append("\r\n");
            } else {
                for (AppDb.ClassItem item : items) {
                    int day = routineDayForClass(item);
                    csv.append(csvCell(DAY_NAMES[day - 1])).append(',')
                            .append(csvCell(safe(item.specificDate))).append(',')
                            .append(csvCell(safe(item.startTime))).append(',')
                            .append(csvCell(safe(item.endTime))).append(',')
                            .append(csvCell(safe(item.subject))).append(',')
                            .append(csvCell(safe(item.teacher))).append(',')
                            .append(csvCell(safe(item.room))).append("\r\n");
                }
            }
            try (java.io.OutputStream out = getContentResolver().openOutputStream(destination)) {
                if (out == null) throw new Exception("Could not open the selected file location.");
                out.write(csv.toString().getBytes("UTF-8"));
                out.flush();
            }
            Toast.makeText(this, "Routine exported. Open the CSV with Excel or WPS Office.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            new AlertDialog.Builder(this).setTitle("Export failed").setMessage(e.getMessage() == null ? "Could not export the routine." : e.getMessage()).setPositiveButton("OK", null).show();
        }
    }

    private String csvCell(String value) {
        String v = value == null ? "" : value;
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private void openRoutineImagePicker() {
        if (GeminiKeyVault.load(this).isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Gemini API key required")
                    .setMessage("Add your Gemini API key first. The key is stored encrypted on this device.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Set API key", (d, w) -> openGeminiSettings()).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Add your routine photo")
                .setItems(new String[]{"Take a photo with camera", "Choose from gallery / files"}, (dialog, which) -> {
                    if (which == 0) launchRoutineCamera();
                    else launchRoutineGallery();
                }).setNegativeButton("Cancel", null).show();
    }

    private void launchRoutineGallery() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, REQUEST_ROUTINE_IMAGE);
    }

    private void launchRoutineCamera() {
        try {
            Intent capture = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            File directory = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
            if (directory == null) throw new Exception("Private picture storage is not available.");
            if (!directory.exists() && !directory.mkdirs()) throw new Exception("Could not create a camera image folder.");
            File image = new File(directory, "clg-mate-routine-" + System.currentTimeMillis() + ".jpg");
            cameraOutputUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", image);
            capture.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, cameraOutputUri);
            capture.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            capture.setClipData(android.content.ClipData.newRawUri("Routine photo", cameraOutputUri));
            startActivityForResult(capture, REQUEST_ROUTINE_CAMERA);
        } catch (Exception e) {
            cameraOutputUri = null;
            new AlertDialog.Builder(this).setTitle("Could not open camera")
                    .setMessage(e.getMessage() == null ? "Check whether a camera app is installed." : e.getMessage())
                    .setPositiveButton("OK", null).show();
        }
    }

    private void openGeminiSettings() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(8), dp(18), dp(4));
        EditText key = edit("Paste Gemini API key", "");
        key.setSingleLine(true);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(text("Gemini 3.8 Flash + automatic Flash-Lite backup", 13, WHITE, true));
        form.addView(text("Your key is encrypted with Android Keystore and saved on this phone. Never share it. Gemini uses an internet connection when you ask it to read or edit a routine.", 12, MUTED, false));
        form.addView(key);
        form.addView(actionButton("Get / manage API key in Google AI Studio", CARD_ALT, CYAN, v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))); }
            catch (Exception e) { Toast.makeText(this, "Could not open browser", Toast.LENGTH_SHORT).show(); }
        }));
        TextView status = text(GeminiKeyVault.load(this).isEmpty() ? "Status: no API key saved" : "Status: API key saved on this device", 11, MUTED, true);
        form.addView(status);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Gemini AI settings")
                .setView(form).setNegativeButton("Close", null)
                .setNeutralButton("Remove key", (d, w) -> { GeminiKeyVault.clear(this); Toast.makeText(this, "Gemini API key removed", Toast.LENGTH_SHORT).show(); })
                .setPositiveButton("Save key", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = key.getText().toString().trim();
            if (value.length() < 15) { key.setError("Enter a valid Gemini API key"); return; }
            try {
                GeminiKeyVault.save(this, value);
                dialog.dismiss();
                Toast.makeText(this, "Gemini API key saved securely on this device", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                key.setError("Could not encrypt and save the key on this device");
            }
        }));
        dialog.show();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_GOOGLE_SIGN_IN) {
            handleGoogleSignInResult(resultCode, data);
            return;
        }
        if (requestCode == REQUEST_ROUTINE_EXPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) writeRoutineCsv(data.getData());
            return;
        }
        if (requestCode == REQUEST_DRIVE_AUTH) {
            if (resultCode == RESULT_OK && data != null) {
                try {
                    AuthorizationResult authorization = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
                    if (authorization != null && !authorization.hasResolution() && authorization.getAccessToken() != null) onDriveAuthorized(authorization.getAccessToken(), pendingBackupAction);
                    else Toast.makeText(this, "Google Drive permission was not granted.", Toast.LENGTH_LONG).show();
                } catch (Exception e) { showBackupError("Google Drive authorization failed", e); }
            } else Toast.makeText(this, "Google Drive connection was cancelled.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (requestCode == REQUEST_BACKUP_EXPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) exportEncryptedBackup(data.getData());
            return;
        }
        if (requestCode == REQUEST_BACKUP_IMPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) promptImportPassword(data.getData());
            return;
        }
        if (requestCode == REQUEST_ROUTINE_CAMERA) {
            Uri captured = cameraOutputUri;
            cameraOutputUri = null;
            if (resultCode == RESULT_OK && captured != null) processRoutineImage(captured);
            else Toast.makeText(this, "Routine photo capture cancelled", Toast.LENGTH_SHORT).show();
            return;
        }
        if (requestCode == REQUEST_PROFILE_IMAGE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri imageUri = data.getData();
                try {
                    ProfilePhotoStore.importFromUri(this, imageUri);
                    refreshAutoBackupSnapshot();
                    BackupWorkScheduler.enqueueAfterChange(this);
                    buildShell(); render();
                    Toast.makeText(this, "Profile photo saved securely on this device", Toast.LENGTH_SHORT).show();
                } catch (Exception e) { showBackupError("Profile photo could not be saved", e); }
            }
            return;
        }
        if (requestCode == REQUEST_ROUTINE_IMAGE) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            Uri imageUri = data.getData();
            try { getContentResolver().takePersistableUriPermission(imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
            processRoutineImage(imageUri);
        }
    }

    private void processRoutineImage(Uri imageUri) {
        String apiKey = GeminiKeyVault.load(this);
        if (apiKey.isEmpty()) { openGeminiSettings(); return; }
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Gemini is reading your routine photo…");
        progress.setCancelable(false);
        progress.show();
        aiExecutor.execute(() -> {
            try {
                JSONArray rows = RoutineAiClient.readRoutine(this, imageUri, apiKey);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progress.dismiss();
                    confirmAiRoutineImport(rows);
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Could not read this image." : e.getMessage();
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progress.dismiss();
                    new AlertDialog.Builder(this).setTitle("Routine scan failed").setMessage(message + "\n\nCheck your API key, internet connection and photo clarity, then try again.")
                            .setPositiveButton("OK", null).show();
                });
            }
        });
    }

    private void confirmAiRoutineImport(JSONArray rows) {
        List<AppDb.ClassItem> proposed = new ArrayList<>();
        StringBuilder preview = new StringBuilder();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject json = rows.optJSONObject(i);
            if (json == null) continue;
            int day = parseWeekday(json.optString("day", ""));
            String subject = json.optString("subject", "").trim();
            String start = normalizeTime(json.optString("start_time", ""));
            String end = normalizeTime(json.optString("end_time", ""));
            String date = json.optString("date", "").trim();
            if (day < 1 || subject.isEmpty() || !isValidTime(start) || !isValidTime(end) || start.compareTo(end) >= 0) continue;
            if (!date.isEmpty() && dayFromIso(date) != day) continue;
            AppDb.ClassItem item = new AppDb.ClassItem();
            item.dayOfWeek = date.isEmpty() ? day : 0;
            item.specificDate = date.isEmpty() ? null : date;
            item.subject = subject;
            item.teacher = json.optString("teacher", "").trim();
            item.room = json.optString("room", "").trim();
            item.startTime = start;
            item.endTime = end;
            item.reminderMinutes = prefs().getInt("default_reminder_minutes", 20);
            proposed.add(item);
            if (preview.length() < 1800) {
                preview.append(DAY_NAMES[day - 1]).append("  ").append(formatTime(start)).append("–").append(formatTime(end)).append("  ").append(subject);
                String teacherPreview = json.optString("teacher", "").trim();
                String roomPreview = json.optString("room", "").trim();
                if (!teacherPreview.isEmpty()) preview.append("  •  ").append(teacherPreview);
                if (!roomPreview.isEmpty()) preview.append("  •  ").append(roomPreview);
                preview.append("\n");
            }
        }
        if (proposed.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("No usable classes found")
                    .setMessage("Gemini could not confidently identify class day, time and subject together. Try a clearer photo with the full table visible.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        preview.insert(0, proposed.size() + " class row(s) detected. Review the list before importing:\n\n");
        new AlertDialog.Builder(this).setTitle("Review Gemini result")
                .setMessage(preview.toString())
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Import to routine sheet", (dialog, which) -> {
                    int imported = 0;
                    List<AppDb.ClassItem> existing = db.getAllClasses();
                    for (AppDb.ClassItem candidate : proposed) {
                        boolean duplicate = false;
                        for (AppDb.ClassItem saved : existing) {
                            if (routineDayForClass(saved) == routineDayForClass(candidate) && safe(saved.subject).equalsIgnoreCase(candidate.subject)
                                    && safe(saved.startTime).equals(candidate.startTime) && safe(saved.specificDate).equals(safe(candidate.specificDate))) {
                                duplicate = true; break;
                            }
                        }
                        if (!duplicate) { db.saveClass(candidate); imported++; }
                    }
                    AlarmScheduler.scheduleAll(this);
                    activeTab = "Timetable";
                    render();
                    Toast.makeText(this, imported + " class row(s) imported. Check and edit the white routine sheet, then save changes.", Toast.LENGTH_LONG).show();
                }).show();
    }

    private int parseWeekday(String value) {
        String day = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < DAY_NAMES.length; i++) {
            String full = DAY_NAMES[i].toLowerCase(Locale.ROOT);
            if (full.equals(day) || (day.length() >= 3 && full.startsWith(day.substring(0, 3)))) return i + 1;
        }
        if (day.startsWith("রবি")) return Calendar.SUNDAY;
        if (day.startsWith("সোম")) return Calendar.MONDAY;
        if (day.startsWith("মঙ্গল")) return Calendar.TUESDAY;
        if (day.startsWith("বুধ")) return Calendar.WEDNESDAY;
        if (day.startsWith("বৃহস্পতি")) return Calendar.THURSDAY;
        if (day.startsWith("শুক্র")) return Calendar.FRIDAY;
        if (day.startsWith("শনি")) return Calendar.SATURDAY;
        return -1;
    }

    private String normalizeTime(String value) {
        String s = value == null ? "" : value.trim().toUpperCase(Locale.ROOT).replace('.', ':');
        boolean pm = s.endsWith("PM"), am = s.endsWith("AM");
        if (pm || am) {
            s = s.substring(0, s.length() - 2).trim();
            if (s.matches("\\d{1,2}")) s += ":00";
            if (s.matches("\\d{1,2}:\\d{2}")) {
                try {
                    String[] parts = s.split(":");
                    int hour = Integer.parseInt(parts[0]);
                    int minute = Integer.parseInt(parts[1]);
                    if (hour < 1 || hour > 12 || minute > 59) return "";
                    if (pm && hour < 12) hour += 12;
                    if (am && hour == 12) hour = 0;
                    s = String.format(Locale.US, "%02d:%02d", hour, minute);
                } catch (Exception ignored) { return ""; }
            }
        }
        if (s.matches("\\d{1}:\\d{2}")) s = "0" + s;
        return isValidTime(s) ? s : "";
    }

    private void renderGemini() {
        addHeading("Gemini workspace", "Talk naturally. Ask questions, import a routine photo or adjust class periods.");

        LinearLayout aiHeader = card();
        LinearLayout head = horizontal();
        LinearLayout badgeWrap = new LinearLayout(this); badgeWrap.setOrientation(LinearLayout.VERTICAL);
        badgeWrap.addView(text("✦ GEMINI ASSISTANT", 11, CYAN, true));
        badgeWrap.addView(text("Gemini 3.8 Flash • Auto backup: 3.5 Flash-Lite", 11, MUTED, false));
        head.addView(badgeWrap, new LinearLayout.LayoutParams(0, -2, 1));
        TextView settings = text("⚙", 20, CYAN, true); settings.setGravity(Gravity.CENTER);
        settings.setBackground(rounded(CARD_ALT, 14, 0, 0, 0));
        head.addView(settings, new LinearLayout.LayoutParams(dp(42), dp(42)));
        settings.setOnClickListener(v -> openGeminiSettings());
        aiHeader.addView(head);
        aiHeader.addView(text("Your timetable stays on this phone. When you press Send, your prompt plus timetable and attendance summary are sent to Google Gemini for a response.", 11, MUTED, false));
        aiHeader.addView(actionButton("＋ Upload timetable photo", CARD_ALT, CYAN, v -> openRoutineImagePicker()));
        body.addView(aiHeader);

        if (assistantChat.isEmpty()) {
            LinearLayout welcome = card();
            welcome.addView(text("Hi " + (studentName().isEmpty() ? "there" : studentName()) + "! 👋", 18, WHITE, true));
            welcome.addView(text("I can manage your routine, attendance, holidays, notes and target. Every change is shown for your approval first:", 13, MUTED, false));
            body.addView(welcome);
            body.addView(actionButton("Move Monday's periods 30 minutes later", CARD_ALT, WHITE, v -> sendAssistantPrompt("Move Monday's periods 30 minutes later.")));
            body.addView(actionButton("Make every class period 50 minutes", CARD_ALT, WHITE, v -> sendAssistantPrompt("Please suggest a 50-minute period plan for my existing classes. Do not change class days or subjects.")));
            body.addView(actionButton("Show me which subjects are below my attendance goal", CARD_ALT, WHITE, v -> sendAssistantPrompt("Review my timetable context and tell me how to keep my attendance above my goal.")));
        }

        for (ChatLine line : assistantChat) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(line.fromUser ? Gravity.RIGHT : Gravity.LEFT);
            TextView bubble = text(line.message, 14, line.fromUser ? Color.WHITE : WHITE, false);
            bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.80f));
            bubble.setPadding(dp(14), dp(12), dp(14), dp(12));
            bubble.setBackground(rounded(line.fromUser ? CYAN : CARD, 17, 0, 0, 0));
            row.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.bottomMargin = dp(9);
            body.addView(row, rp);
        }
        if (assistantBusy) {
            LinearLayout busy = card();
            busy.addView(text("Gemini is thinking…", 13, CYAN, true));
            ProgressBar progress = new ProgressBar(this);
            busy.addView(progress, new LinearLayout.LayoutParams(dp(34), dp(34)));
            body.addView(busy);
        }
        if (!lastFailedAssistantPrompt.isEmpty() && !assistantBusy) {
            body.addView(actionButton("↻ Retry last command", CARD_ALT, CYAN, v -> {
                if (assistantInput != null) assistantInput.setText(lastFailedAssistantPrompt);
                sendAssistantPrompt();
            }));
        }
        if (pendingAssistantActions != null && pendingAssistantActions.length() > 0) {
            LinearLayout review = card();
            review.addView(text("TIMETABLE CHANGES READY", 10, GREEN, true));
            review.addView(text(summarizeAssistantActions(pendingAssistantActions), 13, WHITE, false));
            review.addView(actionButton("Review & apply changes", CYAN, Color.WHITE, v -> reviewAssistantChanges()));
            review.addView(actionButton("Discard suggestions", CARD_ALT, RED, v -> { pendingAssistantActions = null; Toast.makeText(this, "Suggestions discarded", Toast.LENGTH_SHORT).show(); render(); }));
            body.addView(review);
        }
        TextView foot = text("Tip: be specific. Example: ‘Move Monday Pharmaceutics from 09:00 to 09:30 and keep the same duration.’", 11, MUTED, false);
        foot.setPadding(dp(2), dp(7), dp(2), dp(8)); body.addView(foot);
    }

    private void sendAssistantPrompt(String preset) {
        if (assistantInput != null) assistantInput.setText(preset);
        sendAssistantPrompt();
    }

    private void sendAssistantPrompt() {
        if (assistantBusy) { Toast.makeText(this, "Gemini is still preparing an answer", Toast.LENGTH_SHORT).show(); return; }
        String prompt = assistantInput == null ? "" : assistantInput.getText().toString().trim();
        if (prompt.isEmpty()) { Toast.makeText(this, "Write a message first", Toast.LENGTH_SHORT).show(); return; }
        String key = GeminiKeyVault.load(this);
        if (key.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Gemini API key required")
                    .setMessage("Add your Google AI Studio API key to start the Gemini assistant.")
                    .setNegativeButton("Not now", null).setPositiveButton("Set API key", (d, w) -> openGeminiSettings()).show();
            return;
        }
        assistantChat.add(new ChatLine(true, prompt));
        assistantInput.setText("");
        pendingAssistantActions = null;
        assistantBusy = true;
        render();
        JSONObject context = buildAssistantContext();
        aiExecutor.execute(() -> {
            JSONObject result = null;
            String error = null;
            try { result = GeminiAssistantClient.ask(key, prompt, context); }
            catch (Exception e) { error = e.getMessage() == null ? "Gemini request failed." : e.getMessage(); }
            final JSONObject finalResult = result;
            final String finalError = error;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                assistantBusy = false;
                if (finalError != null) {
                    lastFailedAssistantPrompt = prompt;
                    assistantChat.add(new ChatLine(false, "I couldn't complete that request. " + finalError));
                } else if (finalResult != null) {
                    lastFailedAssistantPrompt = "";
                    assistantChat.add(new ChatLine(false, finalResult.optString("reply", "I reviewed your request.")));
                    JSONArray actions = finalResult.optJSONArray("actions");
                    if (actions != null && actions.length() > 0) pendingAssistantActions = actions;
                }
                render();
            });
        });
    }

    private JSONObject buildAssistantContext() {
        JSONArray schedule = new JSONArray();
        List<AppDb.ClassItem> items = db.getAllClasses();
        Collections.sort(items, (a, b) -> {
            int dayCompare = Integer.compare(dayOrderIndex(routineDayForClass(a)), dayOrderIndex(routineDayForClass(b)));
            return dayCompare != 0 ? dayCompare : safe(a.startTime).compareTo(safe(b.startTime));
        });
        for (AppDb.ClassItem item : items) {
            int day = routineDayForClass(item);
            JSONObject row = new JSONObject();
            try {
                row.put("class_id", item.id);
                row.put("day", DAY_NAMES[day - 1]);
                row.put("date", safe(item.specificDate));
                row.put("start_time", safe(item.startTime));
                row.put("end_time", safe(item.endTime));
                row.put("subject", safe(item.subject));
                row.put("teacher", safe(item.teacher));
                row.put("room", safe(item.room));
                schedule.put(row);
            } catch (Exception ignored) { }
        }
        JSONObject context = new JSONObject();
        try {
            context.put("schedule", schedule);
            context.put("today_date", formatIso(Calendar.getInstance()));
            context.put("selected_date", formatIso(selectedDate));
            context.put("student_name", studentName());
            context.put("student_group", studentGroup());
            context.put("holiday_on_selected_date", db.getHolidayKind(formatIso(selectedDate)) != null);
            context.put("reminders_enabled", prefs().getBoolean("reminders_enabled", true));
            context.put("attendance_prompt_enabled", prefs().getBoolean("attendance_prompt_enabled", true));
            context.put("default_reminder_minutes", prefs().getInt("default_reminder_minutes", 20));
            JSONArray selectedClasses = new JSONArray();
            for (AppDb.ClassItem selectedClass : db.getClassesForDate(formatIso(selectedDate), selectedDate.get(Calendar.DAY_OF_WEEK))) {
                JSONObject selectedRow = new JSONObject();
                selectedRow.put("class_id", selectedClass.id);
                selectedRow.put("subject", safe(selectedClass.subject));
                selectedRow.put("start_time", safe(selectedClass.startTime));
                selectedRow.put("end_time", safe(selectedClass.endTime));
                selectedRow.put("attendance_status", db.getStatus(formatIso(selectedDate), selectedClass.id));
                selectedRow.put("cancelled", db.isClassCancelled(formatIso(selectedDate), selectedClass.id));
                selectedClasses.put(selectedRow);
            }
            context.put("selected_date_classes", selectedClasses);
            context.put("attendance_goal_percent", attendanceGoal());
            int[] counts = db.getAttendanceCounts();
            JSONObject totals = new JSONObject();
            totals.put("attended", counts[0]); totals.put("not_attended", counts[1]); totals.put("officially_off", counts[2]);
            context.put("attendance_totals", totals);
            JSONArray subjects = new JSONArray();
            for (AppDb.SubjectStats subject : db.getSubjectAttendance()) {
                JSONObject stat = new JSONObject();
                stat.put("subject", subject.subject); stat.put("attended", subject.attended);
                stat.put("not_attended", subject.missed); stat.put("officially_off", subject.off);
                stat.put("attendance_percent", subject.percentage());
                subjects.put(stat);
            }
            context.put("subject_attendance", subjects);
        } catch (Exception ignored) { }
        return context;
    }

    private String summarizeAssistantActions(JSONArray actions) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < actions.length(); i++) {
            JSONObject action = actions.optJSONObject(i);
            if (action == null) continue;
            String type = action.optString("type", "");
            String day = action.optString("day", "selected day");

            if ("set_period_duration".equals(type)) {
                String dayLabel = action.optString("day", "All").trim();
                int duration = action.optInt("duration_minutes", 0);
                out.append(dayLabel.isEmpty() || dayLabel.equalsIgnoreCase("All") || dayLabel.equalsIgnoreCase("Every day") ? "Every day" : dayLabel)
                        .append(": set each class period to ").append(duration).append(" minutes");
            } else if ("shift_day_times".equals(type)) {
                int offset = action.optInt("offset_minutes", 0);
                out.append(day).append(": move every period ").append(offset >= 0 ? "later by " : "earlier by ")
                        .append(Math.abs(offset)).append(" minutes");
            } else if ("update_class".equals(type)) {
                out.append(day).append(": update ").append(action.optString("match_subject", "selected subject"));
                if (action.has("match_class_id")) out.append(" [ID ").append(action.optLong("match_class_id")).append("]");
                if (action.has("start_time")) out.append(" → ").append(action.optString("start_time"));
                if (action.has("end_time")) out.append("–").append(action.optString("end_time"));
                if (action.has("subject")) out.append("; subject: ").append(action.optString("subject"));
                if (action.has("teacher")) out.append("; teacher: ").append(action.optString("teacher"));
                if (action.has("room")) out.append("; room: ").append(action.optString("room"));
                if (action.has("new_day")) out.append("; move to ").append(action.optString("new_day"));
                if (action.has("new_date")) out.append(" ").append(action.optString("new_date"));
            } else if ("add_class".equals(type)) {
                out.append(day).append(": add ").append(action.optString("subject", "new class"));
                out.append(" (").append(action.optString("start_time", "")).append("–").append(action.optString("end_time", "")).append(")");
                if (action.has("teacher")) out.append("; teacher: ").append(action.optString("teacher"));
                if (action.has("room")) out.append("; room: ").append(action.optString("room"));
            } else if ("move_class".equals(type)) {
                out.append(day).append(": move ").append(action.optString("match_subject", "class"));
                if (action.has("match_class_id")) out.append(" [ID ").append(action.optLong("match_class_id")).append("]");
                out.append(" to ").append(action.optString("new_day", "new day"));
                String newDate = action.optString("new_date", "").trim();
                if (!newDate.isEmpty()) out.append(" on ").append(newDate);
            } else if ("clear_attendance".equals(type)) {
                out.append("Remove the attendance mark for ").append(action.optString("match_subject", "selected class"))
                        .append(" on ").append(action.optString("date", ""));
            } else if ("mark_attendance".equals(type)) {
                String status = action.optString("status", "").toUpperCase(Locale.ROOT);
                String subject = action.optString("match_subject", "");
                out.append("Mark ").append(subject.equals("*") ? "ALL classes" : subject)
                        .append(" on ").append(action.optString("date", ""))
                        .append(" as ").append(status);
            } else if ("set_holiday".equals(type)) {
                out.append("Mark ").append(action.optString("date", "")).append(" as a holiday");
            } else if ("clear_holiday".equals(type)) {
                out.append("Remove holiday marker from ").append(action.optString("date", ""));
            } else if ("set_holiday_range".equals(type) || "clear_holiday_range".equals(type)) {
                out.append("set_holiday_range".equals(type) ? "Mark " : "Remove holiday markers from ")
                        .append(action.optString("start_date", "")).append(" to ").append(action.optString("end_date", ""));
            } else if ("cancel_class".equals(type) || "restore_class".equals(type)) {
                out.append(" ").append("cancel_class".equals(type) ? "Cancel " : "Restore ")
                        .append(action.optString("match_subject", "class"))
                        .append(" on ").append(action.optString("date", ""));
            } else if ("add_note".equals(type)) {
                out.append("Add note: ").append(action.optString("title", "Untitled"));
            } else if ("set_attendance_goal".equals(type)) {
                out.append("Set attendance target to ").append(action.optInt("percentage", 75)).append("%");
            } else if ("set_student_group".equals(type)) {
                out.append("Set practical subgroup to Group ").append(action.optString("group", "D"));
            } else if ("set_reminder_minutes".equals(type)) {
                out.append("Set class reminders to ").append(action.optInt("minutes_before", 20)).append(" minutes before class");
            } else if ("set_reminders_enabled".equals(type)) {
                out.append(action.optBoolean("enabled", true) ? "Enable class reminders" : "Disable class reminders");
            } else if ("set_attendance_prompt_enabled".equals(type)) {
                out.append(action.optBoolean("enabled", true) ? "Enable attendance prompts" : "Disable attendance prompts");
            } else {
                out.append("Unsupported change (will not be applied)");
            }
            if (i < actions.length() - 1) out.append("\n");
        }
        return out.toString();
    }

    private void reviewAssistantChanges() {
        if (pendingAssistantActions == null || pendingAssistantActions.length() == 0) return;
        String details = summarizeAssistantActions(pendingAssistantActions);
        new AlertDialog.Builder(this).setTitle("Review Gemini app changes")
                .setMessage(details + "\n\nNothing will change until you tap Apply. Existing attendance history is preserved when classes are edited; attendance marks change only when specifically listed above.")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Discard", (d, w) -> { pendingAssistantActions = null; render(); })
                .setPositiveButton("Apply changes", (d, w) -> {
                    int applied = applyAssistantActions(pendingAssistantActions);
                    pendingAssistantActions = null;
                    AlarmScheduler.scheduleAll(this);
                    assistantChat.add(new ChatLine(false, applied > 0
                            ? applied + " change(s) saved. Check the relevant Routine, Attendance, Dates or Notes section to verify."
                            : "No changes were applied. I could not match or validate the requested class changes against the saved routine. Please include the exact weekday and subject code/name, then try again."));
                    activeTab = "Gemini";
                    render();
                    Toast.makeText(this, applied + " change(s) saved", Toast.LENGTH_LONG).show();
                }).show();
    }

    private boolean isWeeklyOrFutureClass(AppDb.ClassItem item) {
        String date = safe(item.specificDate).trim();
        return date.isEmpty() || date.compareTo(formatIso(Calendar.getInstance())) >= 0;
    }

    /** Conservative conflict check for a weekly or date-specific class slot. */
    private boolean hasClassTimeConflict(int targetDay, String targetDate, String startTime, String endTime, long ignoreId) {
        int proposedStart = timeToMinutes(startTime);
        int proposedEnd = timeToMinutes(endTime);
        if (targetDay < 1 || proposedStart < 0 || proposedEnd <= proposedStart) return true;
        String date = safe(targetDate).trim();
        String today = formatIso(Calendar.getInstance());
        for (AppDb.ClassItem existing : db.getAllClasses()) {
            if (existing.id == ignoreId || routineDayForClass(existing) != targetDay) continue;
            String existingDate = safe(existing.specificDate).trim();
            if (!date.isEmpty() && !existingDate.isEmpty() && !date.equals(existingDate)) continue;
            if (date.isEmpty() && !existingDate.isEmpty() && existingDate.compareTo(today) < 0) continue;
            int existingStart = timeToMinutes(existing.startTime);
            int existingEnd = timeToMinutes(existing.endTime);
            if (existingStart < 0 || existingEnd <= existingStart) continue;
            if (proposedStart < existingEnd && existingStart < proposedEnd) return true;
        }
        return false;
    }

    private int applyAssistantActions(JSONArray actions) {
        int applied = 0;
        for (int i = 0; i < actions.length(); i++) {
            JSONObject action = actions.optJSONObject(i);
            if (action == null) continue;
            String type = action.optString("type", "");
            String dayLabel = action.optString("day", "").trim();
            int day = parseWeekday(dayLabel);

            if ("set_attendance_goal".equals(type)) {
                int goal = action.optInt("percentage", -1);
                if (goal < 1 || goal > 100) continue;
                prefs().edit().putInt("attendance_goal", goal).apply();
                applied++;
                continue;
            }

            if ("set_student_group".equals(type)) {
                String group = action.optString("group", "").trim().toUpperCase(Locale.ROOT);
                if (!(group.equals("A") || group.equals("B") || group.equals("C") || group.equals("D"))) continue;
                prefs().edit().putString("student_group", group).apply();
                applied++;
                continue;
            }

            if ("set_reminder_minutes".equals(type)) {
                int minutes = action.optInt("minutes_before", -1);
                if (!(minutes == 0 || minutes == 5 || minutes == 10 || minutes == 15 || minutes == 20 || minutes == 30 || minutes == 60)) continue;
                prefs().edit().putInt("default_reminder_minutes", minutes).apply();
                int updatedClasses = 0;
                String scope = action.optString("scope", "all");
                if ("all".equalsIgnoreCase(scope)) {
                    for (AppDb.ClassItem classItem : db.getAllClasses()) {
                        classItem.reminderMinutes = minutes;
                        db.saveClass(classItem);
                        updatedClasses++;
                    }
                }
                applied += Math.max(1, updatedClasses);
                continue;
            }

            if ("set_reminders_enabled".equals(type)) {
                prefs().edit().putBoolean("reminders_enabled", action.optBoolean("enabled", true)).apply();
                applied++;
                continue;
            }

            if ("set_attendance_prompt_enabled".equals(type)) {
                prefs().edit().putBoolean("attendance_prompt_enabled", action.optBoolean("enabled", true)).apply();
                applied++;
                continue;
            }

            if ("set_holiday".equals(type) || "clear_holiday".equals(type)) {
                String date = action.optString("date", "").trim();
                if (dayFromIso(date) < 1) continue;
                if ("set_holiday".equals(type)) {
                    db.setHoliday(date, "OFFICIAL", action.optString("note", "Added by Gemini"));
                } else {
                    db.clearHoliday(date);
                }
                applied++;
                continue;
            }

            if ("set_holiday_range".equals(type) || "clear_holiday_range".equals(type)) {
                String startDate = action.optString("start_date", "").trim();
                String endDate = action.optString("end_date", "").trim();
                Calendar first = parseIsoCalendar(startDate);
                Calendar last = parseIsoCalendar(endDate);
                if (first == null || last == null || last.before(first)) continue;
                long dayCount = (last.getTimeInMillis() - first.getTimeInMillis()) / 86400000L + 1L;
                if (dayCount > 90) continue;
                Calendar cursor = (Calendar) first.clone();
                while (!cursor.after(last)) {
                    String date = formatIso(cursor);
                    if ("set_holiday_range".equals(type)) db.setHoliday(date, "OFFICIAL", action.optString("note", "Added by Gemini"));
                    else db.clearHoliday(date);
                    applied++;
                    cursor.add(Calendar.DAY_OF_YEAR, 1);
                }
                continue;
            }

            if ("add_note".equals(type)) {
                String title = action.optString("title", "").trim();
                String bodyText = action.optString("body", "").trim();
                String date = action.optString("date", "").trim();
                if (title.isEmpty() || bodyText.isEmpty() || (!date.isEmpty() && dayFromIso(date) < 1)) continue;
                db.addNote(title, bodyText, date, action.optString("subject", "").trim());
                applied++;
                continue;
            }

            if ("mark_attendance".equals(type) || "clear_attendance".equals(type) || "cancel_class".equals(type) || "restore_class".equals(type)) {
                String date = action.optString("date", "").trim();
                int dateDay = dayFromIso(date);
                if (dateDay < 1) continue;
                if ("mark_attendance".equals(type) && date.compareTo(formatIso(Calendar.getInstance())) > 0) continue;
                long matchClassId = action.optLong("match_class_id", -1);
                String matchSubject = action.optString("match_subject", "").trim();
                String matchStart = normalizeTime(action.optString("match_start_time", ""));
                if (matchClassId <= 0 && matchSubject.isEmpty()) continue;
                List<AppDb.ClassItem> matches = new ArrayList<>();
                for (AppDb.ClassItem candidate : db.getClassesForDate(date, dateDay)) {
                    if (("mark_attendance".equals(type) || "clear_attendance".equals(type)) && db.isClassCancelled(date, candidate.id)) continue;
                    if (matchClassId > 0 && candidate.id != matchClassId) continue;
                    if (!matchSubject.isEmpty() && !"*".equals(matchSubject)
                            && !safe(candidate.subject).toLowerCase(Locale.ROOT).contains(matchSubject.toLowerCase(Locale.ROOT))) continue;
                    if (!matchStart.isEmpty() && !safe(candidate.startTime).equals(matchStart)) continue;
                    matches.add(candidate);
                }
                // Wildcard can only affect every class when the model explicitly returned it;
                // all non-wildcard operations must match exactly one class.
                if (matches.isEmpty() || (matchClassId <= 0 && !"*".equals(matchSubject) && matches.size() != 1)
                        || (matchClassId > 0 && matches.size() != 1)) continue;
                if ("clear_attendance".equals(type)) {
                    for (AppDb.ClassItem match : matches) { db.clearStatus(date, match.id); applied++; }
                } else if ("mark_attendance".equals(type)) {
                    String statusText = action.optString("status", "").trim().toLowerCase(Locale.ROOT);
                    int status = -1;
                    if ("attended".equals(statusText) || "present".equals(statusText)) status = AppDb.ATTENDED;
                    else if ("missed".equals(statusText) || "absent".equals(statusText) || "not attended".equals(statusText)) status = AppDb.MISSED;
                    else if ("off".equals(statusText) || "officially_off".equals(statusText) || "cancelled".equals(statusText)) status = AppDb.OFF;
                    if (status < 1) continue;
                    for (AppDb.ClassItem match : matches) { db.setStatus(date, match.id, status); applied++; }
                } else if (matches.size() == 1) {
                    if ("cancel_class".equals(type)) db.cancelClassOnDate(date, matches.get(0).id);
                    else db.restoreClassOnDate(date, matches.get(0).id);
                    applied++;
                }
                continue;
            }

            if ("move_class".equals(type)) {
                int newDay = parseWeekday(action.optString("new_day", ""));
                long matchClassId = action.optLong("match_class_id", -1);
                String matchSubject = action.optString("match_subject", "").trim();
                String matchStart = normalizeTime(action.optString("match_start_time", ""));
                String matchDate = action.optString("match_date", "").trim();
                if (newDay < 1 || (matchClassId <= 0 && (day < 1 || matchSubject.isEmpty()))) continue;
                List<AppDb.ClassItem> matches = new ArrayList<>();
                for (AppDb.ClassItem candidate : db.getAllClasses()) {
                    if (!isWeeklyOrFutureClass(candidate)) continue;
                    if (matchClassId > 0) { if (candidate.id != matchClassId) continue; }
                    else if (routineDayForClass(candidate) != day) continue;
                    if (!matchSubject.isEmpty() && !safe(candidate.subject).toLowerCase(Locale.ROOT).contains(matchSubject.toLowerCase(Locale.ROOT))) continue;
                    if (!matchStart.isEmpty() && !safe(candidate.startTime).equals(matchStart)) continue;
                    if (!matchDate.isEmpty() && !safe(candidate.specificDate).equals(matchDate)) continue;
                    matches.add(candidate);
                }
                if (matches.size() != 1) continue;
                AppDb.ClassItem item = matches.get(0);
                String newDate = action.optString("new_date", "").trim();
                if (item.specificDate != null && !item.specificDate.trim().isEmpty()) {
                    if (dayFromIso(newDate) != newDay) continue;
                    item.dayOfWeek = 0;
                    item.specificDate = newDate;
                } else if (!newDate.isEmpty()) {
                    if (dayFromIso(newDate) != newDay) continue;
                    item.dayOfWeek = 0;
                    item.specificDate = newDate;
                } else {
                    item.dayOfWeek = newDay;
                    item.specificDate = null;
                }
                String newStart = action.has("start_time") ? normalizeTime(action.optString("start_time", "")) : item.startTime;
                String newEnd = action.has("end_time") ? normalizeTime(action.optString("end_time", "")) : item.endTime;
                if (!isValidTime(newStart) || !isValidTime(newEnd) || newStart.compareTo(newEnd) >= 0) continue;
                String targetDate = safe(item.specificDate);
                if (hasClassTimeConflict(newDay, targetDate, newStart, newEnd, item.id)) continue;
                item.startTime = newStart;
                item.endTime = newEnd;
                db.saveClass(item);
                applied++;
                continue;
            }


            if ("set_period_duration".equals(type)) {
                String normalizedDay = dayLabel.toLowerCase(Locale.ROOT);
                boolean allDays = normalizedDay.isEmpty() || normalizedDay.equals("all") || normalizedDay.equals("every day") || normalizedDay.equals("everyday");
                int duration = action.optInt("duration_minutes", 0);
                if ((!allDays && day < 1) || duration < 20 || duration > 240) continue;
                for (AppDb.ClassItem item : db.getAllClasses()) {
                    if (!isWeeklyOrFutureClass(item)) continue;
                    if (!allDays && routineDayForClass(item) != day) continue;
                    int start = timeToMinutes(item.startTime);
                    if (start < 0 || start + duration > 1439) continue;
                    String proposedEnd = minutesToTime(start + duration);
                    if (hasClassTimeConflict(routineDayForClass(item), safe(item.specificDate), item.startTime, proposedEnd, item.id)) continue;
                    item.endTime = proposedEnd;
                    db.saveClass(item);
                    applied++;
                }
                continue;
            }

            if ("shift_day_times".equals(type)) {
                String normalizedDay = dayLabel.toLowerCase(Locale.ROOT);
                boolean allDays = normalizedDay.isEmpty() || normalizedDay.equals("all") || normalizedDay.equals("every day") || normalizedDay.equals("everyday");
                if (!allDays && day < 1) continue;
                int offset = action.optInt("offset_minutes", 0);
                if (offset == 0 || Math.abs(offset) > 240) continue;
                for (AppDb.ClassItem item : db.getAllClasses()) {
                    if (!isWeeklyOrFutureClass(item)) continue;
                    if (!allDays && routineDayForClass(item) != day) continue;
                    int start = timeToMinutes(item.startTime), end = timeToMinutes(item.endTime);
                    if (start < 0 || end < 0) continue;
                    start += offset; end += offset;
                    if (start < 0 || end > 1439 || end <= start) continue;
                    item.startTime = minutesToTime(start);
                    item.endTime = minutesToTime(end);
                    db.saveClass(item);
                    applied++;
                }
            } else if ("add_class".equals(type)) {
                if (day < 1) continue;
                String subject = action.optString("subject", "").trim();
                String start = normalizeTime(action.optString("start_time", ""));
                String end = normalizeTime(action.optString("end_time", ""));
                String date = action.optString("date", "").trim();
                if (subject.isEmpty() || !isValidTime(start) || !isValidTime(end) || start.compareTo(end) >= 0) continue;
                if (!date.isEmpty() && dayFromIso(date) != day) continue;
                AppDb.ClassItem item = new AppDb.ClassItem();
                item.dayOfWeek = date.isEmpty() ? day : 0;
                item.specificDate = date.isEmpty() ? null : date;
                item.subject = subject;
                item.teacher = action.optString("teacher", "").trim();
                item.room = action.optString("room", "").trim();
                item.startTime = start;
                item.endTime = end;
                item.reminderMinutes = prefs().getInt("default_reminder_minutes", 20);
                if (hasClassTimeConflict(day, date, start, end, -1)) continue;
                boolean duplicate = false;
                for (AppDb.ClassItem existing : db.getAllClasses()) {
                    if (routineDayForClass(existing) == day && safe(existing.subject).equalsIgnoreCase(subject)
                            && safe(existing.startTime).equals(start) && safe(existing.specificDate).equals(date)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) { db.saveClass(item); applied++; }
            } else if ("update_class".equals(type)) {
                long matchId = action.optLong("match_class_id", -1);
                String matchSubject = action.optString("match_subject", "").trim();
                String matchStart = normalizeTime(action.optString("match_start_time", ""));
                if (matchId <= 0 && (day < 1 || matchSubject.isEmpty())) continue;
                List<AppDb.ClassItem> matches = new ArrayList<>();
                for (AppDb.ClassItem item : db.getAllClasses()) {
                    if (!isWeeklyOrFutureClass(item)) continue;
                    if (matchId > 0) { if (item.id != matchId) continue; }
                    else if (routineDayForClass(item) != day) continue;
                    String matchDate = action.optString("match_date", "").trim();
                    if (!matchDate.isEmpty() && !safe(item.specificDate).equals(matchDate)) continue;
                    if (!matchSubject.isEmpty() && !safe(item.subject).toLowerCase(Locale.ROOT).contains(matchSubject.toLowerCase(Locale.ROOT))) continue;
                    if (!matchStart.isEmpty() && !safe(item.startTime).equals(matchStart)) continue;
                    matches.add(item);
                }
                if (matches.size() != 1) continue;
                AppDb.ClassItem item = matches.get(0);
                String start = action.has("start_time") ? normalizeTime(action.optString("start_time", "")) : item.startTime;
                String end = action.has("end_time") ? normalizeTime(action.optString("end_time", "")) : item.endTime;
                if (!isValidTime(start) || !isValidTime(end) || start.compareTo(end) >= 0) continue;
                String targetDate = safe(item.specificDate);
                if (hasClassTimeConflict(routineDayForClass(item), targetDate, start, end, item.id)) continue;
                item.startTime = start;
                item.endTime = end;
                if (action.has("subject") && !action.optString("subject").trim().isEmpty()) item.subject = action.optString("subject").trim();
                if (action.has("teacher")) item.teacher = action.optString("teacher", "").trim();
                if (action.has("room")) item.room = action.optString("room", "").trim();
                if (action.has("reminder_minutes")) {
                    int reminder = action.optInt("reminder_minutes", item.reminderMinutes);
                    if (reminder == 0 || reminder == 5 || reminder == 10 || reminder == 15 || reminder == 20 || reminder == 30 || reminder == 60) item.reminderMinutes = reminder;
                }
                if (action.has("new_day")) {
                    int newDay = parseWeekday(action.optString("new_day", ""));
                    if (newDay < 1) continue;
                    String newDate = action.optString("new_date", "").trim();
                    if (!newDate.isEmpty()) {
                        if (dayFromIso(newDate) != newDay) continue;
                        item.dayOfWeek = 0; item.specificDate = newDate;
                    } else { item.dayOfWeek = newDay; item.specificDate = null; }
                    if (hasClassTimeConflict(newDay, safe(item.specificDate), start, end, item.id)) continue;
                }
                db.saveClass(item);
                applied++;
            }
        }
        if (applied > 0) { refreshAutoBackupSnapshot(); BackupWorkScheduler.enqueueAfterChange(this); }
        return applied;
    }

    private int timeToMinutes(String value) {
        if (!isValidTime(value)) return -1;
        try { return Integer.parseInt(value.substring(0, 2)) * 60 + Integer.parseInt(value.substring(3, 5)); }
        catch (Exception e) { return -1; }
    }

    private String minutesToTime(int value) {
        return String.format(Locale.US, "%02d:%02d", value / 60, value % 60);
    }

    private void renderDates() {
        addHeading("Date planner", "Manage holidays, college closures and special class dates");
        LinearLayout c = card();
        TextView from = text("From: " + formatDate(rangeStart), 14, WHITE, true);
        TextView to = text("To: " + formatDate(rangeEnd), 14, WHITE, true);
        from.setPadding(0, dp(8), 0, dp(8)); to.setPadding(0, dp(8), 0, dp(8));
        from.setOnClickListener(v -> pickDate(rangeStart, d -> { rangeStart = d; from.setText("From: " + formatDate(rangeStart)); }));
        to.setOnClickListener(v -> pickDate(rangeEnd, d -> { rangeEnd = d; to.setText("To: " + formatDate(rangeEnd)); }));
        c.addView(from); c.addView(to);
        Spinner kind = spinner(new String[]{"Official holiday", "No classes / college closed"}); c.addView(kind);
        c.addView(actionButton("Apply to every date in this range", CYAN, Color.rgb(3, 23, 45), v -> {
            Calendar a = (Calendar) rangeStart.clone(); Calendar b = (Calendar) rangeEnd.clone();
            a.set(Calendar.HOUR_OF_DAY, 0); b.set(Calendar.HOUR_OF_DAY, 0);
            if (a.after(b)) { Toast.makeText(this, "End date must be on or after start date", Toast.LENGTH_LONG).show(); return; }
            long days = (b.getTimeInMillis() - a.getTimeInMillis()) / 86400000L;
            if (days > 366) { Toast.makeText(this, "Choose a range of up to 367 days", Toast.LENGTH_LONG).show(); return; }
            String value = kind.getSelectedItemPosition() == 0 ? "OFFICIAL" : "NO_CLASS";
            while (!a.after(b)) { db.setHoliday(formatIso(a), value, ""); a.add(Calendar.DAY_OF_YEAR, 1); }
            Toast.makeText(this, "Date range saved", Toast.LENGTH_SHORT).show(); render();
        }));
        body.addView(c);

        LinearLayout one = card();
        one.addView(text("Selected date: " + formatDate(selectedDate), 15, WHITE, true));
        one.addView(actionButton("Choose a date to inspect", CARD_ALT, CYAN, v -> pickDate(selectedDate, d -> { selectedDate = d; render(); })));
        one.addView(actionButton("Remove holiday / closure from selected date", CARD_ALT, AMBER, v -> { db.clearHoliday(formatIso(selectedDate)); render(); }));
        one.addView(actionButton("Clear day-off settings for the whole range", CARD_ALT, RED, v -> new AlertDialog.Builder(this).setMessage("Remove all holiday and no-class settings from the selected date range?").setNegativeButton("Keep", null).setPositiveButton("Clear range", (d,w) -> { Calendar a = (Calendar) rangeStart.clone(); Calendar b = (Calendar) rangeEnd.clone(); while (!a.after(b)) { db.clearHoliday(formatIso(a)); a.add(Calendar.DAY_OF_YEAR, 1); } render(); }).show()));
        body.addView(one);

        addHeading("Upcoming date checks", "The next 21 days");
        Calendar x = Calendar.getInstance();
        for (int i = 0; i < 21; i++) {
            String ds = formatIso(x); String h = db.getHolidayKind(ds);
            Calendar dateCopy = (Calendar) x.clone();
            LinearLayout r = horizontal();
            r.addView(text(formatDate(x), 13, WHITE, true), new LinearLayout.LayoutParams(0, dp(40), 1));
            r.addView(text(h == null ? "Regular day" : ("OFFICIAL".equals(h) ? "Official holiday" : "No classes"), 12, h == null ? MUTED : AMBER, true));
            r.setOnClickListener(v -> { selectedDate.setTime(dateCopy.getTime()); activeTab = "Today"; render(); });
            body.addView(r);
            x.add(Calendar.DAY_OF_YEAR, 1);
        }
    }

    private void renderStats() {
        addHeading("Attendance analytics", "Track your overall and subject-wise attendance against your target");
        int[] counts = db.getAttendanceCounts();
        int attended = counts[0], missed = counts[1], off = counts[2];
        int held = attended + missed;
        double pct = held == 0 ? 0 : attended * 100.0 / held;
        LinearLayout big = card();
        big.addView(text("OVERALL ATTENDANCE", 11, MUTED, true));
        big.addView(text(String.format(Locale.getDefault(), "%.1f%%", pct), 38, CYAN, true));
        big.addView(text(attended + " attended  •  " + missed + " missed  •  " + off + " officially off", 13, WHITE, false));
        big.addView(text(held + " classes counted in the attendance rate", 11, MUTED, false));
        big.addView(text("Your target: " + attendanceGoal() + "%", 12, CYAN, true));
        ProgressBar goalBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        goalBar.setMax(100); goalBar.setProgress((int) Math.min(100, pct));
        if (Build.VERSION.SDK_INT >= 21) { goalBar.setProgressTintList(android.content.res.ColorStateList.valueOf(pct >= attendanceGoal() ? GREEN : CYAN)); goalBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(CARD_ALT)); }
        LinearLayout.LayoutParams goalParams = new LinearLayout.LayoutParams(-1, dp(8)); goalParams.topMargin = dp(8); goalParams.bottomMargin = dp(6); big.addView(goalBar, goalParams);
        big.addView(text(pct >= attendanceGoal() ? "Great! You are meeting your attendance goal." : "Keep going — you need " + attendanceGoal() + "% to reach your goal.", 11, MUTED, false));
        body.addView(big);
        LinearLayout row = horizontal();
        row.addView(metricCard("Attended", String.valueOf(attended), GREEN), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(metricCard("Not attended", String.valueOf(missed), RED), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(metricCard("Officially off", String.valueOf(off), AMBER), new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(row);
        body.addView(actionButton("How attendance is calculated", CARD_ALT, WHITE, v -> new AlertDialog.Builder(this).setTitle("Attendance calculation").setMessage("Attendance % = Attended ÷ (Attended + Not attended) × 100. Classes marked Officially off are not counted. Classes without a mark are pending and are not included yet.").setPositiveButton("OK", null).show()));
        LinearLayout subjectCard = card();
        subjectCard.addView(text("SUBJECT-WISE ATTENDANCE", 12, CYAN, true));
        List<AppDb.SubjectStats> subjectStats = db.getSubjectAttendance();
        if (subjectStats.isEmpty()) {
            subjectCard.addView(text("Mark attendance for your classes to see each subject's percentage here.", 12, MUTED, false));
        } else {
            for (AppDb.SubjectStats subject : subjectStats) {
                LinearLayout subjectRow = horizontal();
                LinearLayout details = new LinearLayout(this); details.setOrientation(LinearLayout.VERTICAL);
                details.addView(text(subject.subject, 14, WHITE, true));
                details.addView(text(subject.attended + " attended • " + subject.missed + " missed • " + subject.off + " off", 10, MUTED, false));
                subjectRow.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
                subjectRow.addView(text(subject.percentage() + "%", 16, subject.percentage() >= attendanceGoal() ? GREEN : CYAN, true));
                subjectCard.addView(subjectRow);
                ProgressBar subjectBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                subjectBar.setMax(100); subjectBar.setProgress(subject.percentage());
                if (Build.VERSION.SDK_INT >= 21) { subjectBar.setProgressTintList(android.content.res.ColorStateList.valueOf(subject.percentage() >= attendanceGoal() ? GREEN : CYAN)); subjectBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(CARD_ALT)); }
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(5)); bp.topMargin = dp(4); bp.bottomMargin = dp(10); subjectCard.addView(subjectBar, bp);
            }
        }
        body.addView(subjectCard);
    }

    private View metricCard(String label, String value, int color) {
        LinearLayout c = card(); c.addView(text(value, 24, color, true)); c.addView(text(label, 10, MUTED, true)); return c;
    }

    private void renderNotes() {
        addHeading("Notes & tasks", "Keep class notes, reminders and important college tasks together");
        body.addView(actionButton("＋ Create a note", CYAN, Color.rgb(3, 23, 45), v -> openNoteDialog(null)));
        List<AppDb.NoteItem> notes = db.getNotes();
        if (notes.isEmpty()) body.addView(text("No notes yet. Add your first note above.", 13, MUTED, false));
        for (AppDb.NoteItem n : notes) {
            LinearLayout c = card();
            c.addView(text(n.title, 16, WHITE, true));
            String meta = (n.date == null ? "" : n.date) + (n.subject == null || n.subject.isEmpty() ? "" : "  •  " + n.subject);
            c.addView(text(meta, 11, CYAN, false));
            c.addView(text(n.body, 13, MUTED, false));
            c.addView(actionButton("Delete note", CARD_ALT, RED, v -> new AlertDialog.Builder(this).setMessage("Delete this note?").setNegativeButton("Keep", null).setPositiveButton("Delete", (d,w) -> { db.deleteNote(n.id); render(); }).show()));
            body.addView(c);
        }
    }

    private void openClassDialog(AppDb.ClassItem existing, boolean dateOnlyDefault) {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18), dp(8), dp(18), dp(4));
        EditText subject = edit("Subject name *", existing == null ? "" : existing.subject);
        EditText teacher = edit("Teacher / Sir / Madam", existing == null ? "" : safe(existing.teacher));
        EditText room = edit("Room / Lab (optional)", existing == null ? "" : safe(existing.room));
        TextView start = formTime("Start: " + formatTime(existing == null ? "09:00" : existing.startTime));
        TextView end = formTime("End: " + formatTime(existing == null ? "10:00" : existing.endTime));
        start.setOnClickListener(v -> pickTime(start, "Start: "));
        end.setOnClickListener(v -> pickTime(end, "End: "));
        form.addView(subject); form.addView(teacher); form.addView(room); form.addView(start); form.addView(end);
        Spinner mode = spinner(new String[]{"Only selected date", "Repeat every week"});
        int defaultMode = existing != null ? (existing.dayOfWeek == 0 ? 0 : 1) : (dateOnlyDefault ? 0 : 1);
        mode.setSelection(defaultMode);
        form.addView(text("Schedule type", 12, MUTED, true)); form.addView(mode);
        Spinner weekday = spinner(DAY_NAMES);
        int day = existing != null && existing.dayOfWeek > 0 ? existing.dayOfWeek : selectedDate.get(Calendar.DAY_OF_WEEK);
        weekday.setSelection(Math.max(0, day - 1));
        form.addView(text("Repeat on", 12, MUTED, true)); form.addView(weekday);
        Spinner reminder = spinner(new String[]{"No reminder", "5 minutes before", "10 minutes before", "15 minutes before", "20 minutes before", "30 minutes before", "1 hour before"});
        int defaultLead = prefs().getInt("default_reminder_minutes", 20);
        int rem = existing == null ? (defaultLead == 0 ? 0 : defaultLead == 5 ? 1 : defaultLead == 10 ? 2 : defaultLead == 15 ? 3 : defaultLead == 20 ? 4 : defaultLead == 30 ? 5 : 6) : (existing.reminderMinutes == 0 ? 0 : existing.reminderMinutes == 5 ? 1 : existing.reminderMinutes == 10 ? 2 : existing.reminderMinutes == 15 ? 3 : existing.reminderMinutes == 20 ? 4 : existing.reminderMinutes == 30 ? 5 : 6);
        reminder.setSelection(rem); form.addView(text("Class reminder", 12, MUTED, true)); form.addView(reminder);
        ScrollView scroll = new ScrollView(this); scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(existing == null || existing.id <= 0 ? "Add class" : "Edit class").setView(scroll).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String s = subject.getText().toString().trim();
            if (s.isEmpty()) { subject.setError("Enter a subject name"); return; }
            AppDb.ClassItem item = new AppDb.ClassItem();
            if (existing != null) item.id = existing.id;
            item.subject = s; item.teacher = teacher.getText().toString().trim(); item.room = room.getText().toString().trim();
            item.startTime = normalizeTime(start.getText().toString().replace("Start: ", "").trim());
            item.endTime = normalizeTime(end.getText().toString().replace("End: ", "").trim());
            item.reminderMinutes = new int[]{0,5,10,15,20,30,60}[reminder.getSelectedItemPosition()];
            if (mode.getSelectedItemPosition() == 0) { item.dayOfWeek = 0; item.specificDate = formatIso(selectedDate); }
            else { item.dayOfWeek = weekday.getSelectedItemPosition() + 1; item.specificDate = null; }
            if (!isValidTime(item.startTime) || !isValidTime(item.endTime) || item.startTime.compareTo(item.endTime) >= 0) { Toast.makeText(this, "Choose valid start and end times. End must be later.", Toast.LENGTH_LONG).show(); return; }
            db.saveClass(item);
            AlarmScheduler.scheduleAll(this);
            dialog.dismiss(); Toast.makeText(this, "Class saved", Toast.LENGTH_SHORT).show(); render();
        }));
        dialog.show();
    }

    private void openClassNote(AppDb.ClassItem item, String date) {
        EditText input = edit("Write a note for this class", db.getAttendanceNote(date, item.id));
        new AlertDialog.Builder(this).setTitle("Class note • " + item.subject).setView(input).setNegativeButton("Cancel", null).setPositiveButton("Save note", (d,w) -> { db.setAttendanceNote(date, item.id, input.getText().toString().trim()); Toast.makeText(this, "Note saved", Toast.LENGTH_SHORT).show(); }).show();
    }

    private void openNoteDialog(String ignored) {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18), dp(6), dp(18), 0);
        EditText title = edit("Note title *", ""); EditText subject = edit("Subject (optional)", ""); EditText bodyInput = edit("Write your note...", "");
        bodyInput.setMinLines(4); bodyInput.setGravity(Gravity.TOP | Gravity.START);
        form.addView(title); form.addView(subject); form.addView(bodyInput);
        new AlertDialog.Builder(this).setTitle("New note").setView(form).setNegativeButton("Cancel", null).setPositiveButton("Save", (d,w) -> {
            if (title.getText().toString().trim().isEmpty() || bodyInput.getText().toString().trim().isEmpty()) { Toast.makeText(this, "Title and note are required", Toast.LENGTH_SHORT).show(); return; }
            db.addNote(title.getText().toString().trim(), bodyInput.getText().toString().trim(), formatIso(selectedDate), subject.getText().toString().trim());
            Toast.makeText(this, "Note saved", Toast.LENGTH_SHORT).show(); render();
        }).show();
    }

    private void openReminderSettings() {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18), dp(8), dp(18), dp(4));
        CheckBox reminders = new CheckBox(this); reminders.setText("Enable class reminder notifications"); reminders.setTextColor(WHITE); reminders.setButtonTintList(android.content.res.ColorStateList.valueOf(CYAN)); reminders.setChecked(prefs().getBoolean("reminders_enabled", true));
        CheckBox popup = new CheckBox(this); popup.setText("Ask for attendance 20 minutes before class"); popup.setTextColor(WHITE); popup.setButtonTintList(android.content.res.ColorStateList.valueOf(CYAN)); popup.setChecked(prefs().getBoolean("attendance_prompt_enabled", true));
        CheckBox vibration = new CheckBox(this); vibration.setText("Vibrate for important reminders"); vibration.setTextColor(WHITE); vibration.setButtonTintList(android.content.res.ColorStateList.valueOf(CYAN)); vibration.setChecked(prefs().getBoolean("reminder_vibration", true));
        form.addView(reminders); form.addView(popup); form.addView(vibration);
        String exact = "Exact alarm: ";
        if (Build.VERSION.SDK_INT >= 31) { AlarmManager manager = (AlarmManager) getSystemService(ALARM_SERVICE); exact += manager.canScheduleExactAlarms() ? "Allowed" : "Needs permission"; }
        else exact += "Supported";
        boolean allowed = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        form.addView(text("Notifications: " + (allowed ? "Allowed" : "Not allowed") + "  •  " + exact, 12, MUTED, false));
        form.addView(actionButton("Request notification permission", CARD_ALT, CYAN, v -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            else Toast.makeText(this, "Notification permission is already allowed", Toast.LENGTH_SHORT).show();
        }));
        form.addView(actionButton("Enable exact alarms", CARD_ALT, CYAN, v -> {
            if (Build.VERSION.SDK_INT >= 31) {
                AlarmManager manager = (AlarmManager) getSystemService(ALARM_SERVICE);
                if (!manager.canScheduleExactAlarms()) {
                    try { startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()))); }
                    catch (Exception e) { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
                } else Toast.makeText(this, "Exact alarms are already allowed", Toast.LENGTH_SHORT).show();
            } else Toast.makeText(this, "Exact alarms are supported on this Android version", Toast.LENGTH_SHORT).show();
        }));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Reminder & notification settings").setView(form).setNegativeButton("Close", null).setNeutralButton("Android settings", (d,w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))).setPositiveButton("Save settings", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            prefs().edit().putBoolean("reminders_enabled", reminders.isChecked()).putBoolean("attendance_prompt_enabled", popup.isChecked()).putBoolean("reminder_vibration", vibration.isChecked()).apply();
            refreshAutoBackupSnapshot();
            BackupWorkScheduler.enqueueAfterChange(this);
            AlarmScheduler.scheduleAll(this);
            if (Build.VERSION.SDK_INT >= 33 && !allowed) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            dialog.dismiss(); Toast.makeText(this, "Reminder settings saved", Toast.LENGTH_SHORT).show();
        }));
        dialog.show();
    }

    private String profileInitials() {
        String n = studentName();
        if (n.isEmpty()) return "CL";
        String[] parts = n.trim().split("\\s+");
        String out = parts[0].substring(0, 1).toUpperCase(Locale.getDefault());
        if (parts.length > 1 && !parts[1].isEmpty()) out += parts[1].substring(0, 1).toUpperCase(Locale.getDefault());
        return out;
    }

    private void showWelcomeSetup() {
        if (!studentName().isEmpty()) return;
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18), dp(8), dp(18), dp(4));
        TextView welcome = text("Let's set up your student profile. Your name will appear in your CLG MATE profile icon.", 13, MUTED, false); welcome.setPadding(0, 0, 0, dp(10));
        EditText name = edit("Your full name", "");
        EditText goal = edit("Attendance goal (%)", "75"); goal.setInputType(InputType.TYPE_CLASS_NUMBER);
        form.addView(welcome); form.addView(name); form.addView(goal);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Welcome to CLG MATE 🎓").setView(form).setCancelable(false).setPositiveButton("Create my profile", null).setNegativeButton("Later", (d,w) -> { }).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) { name.setError("Enter your name"); return; }
            int g = parseGoal(goal.getText().toString());
            prefs().edit().putString("student_name", n).putInt("attendance_goal", g).apply();
            refreshAutoBackupSnapshot();
            BackupWorkScheduler.enqueueAfterChange(this);
            dialog.dismiss(); buildShell(); render();
            if (pendingPromptClassId > 0) root.postDelayed(() -> showAttendancePrompt(pendingPromptClassId, pendingPromptDate), 250);
        }));
        dialog.show();
    }

    private int parseGoal(String raw) {
        try { return Math.max(1, Math.min(100, Integer.parseInt(raw.trim()))); }
        catch (Exception e) { return 75; }
    }

    private void openProfileSettings() {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18), dp(8), dp(18), dp(4));
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(false); scroll.addView(form);

        LinearLayout photoRow = horizontal();
        ImageView photo = new ImageView(this);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setBackground(rounded(CARD_ALT, 40, 0, 0, 0)); photo.setClipToOutline(true);
        String photoUri = prefs().getString("profile_photo_uri", "");
        boolean previewLoaded = false;
        if (!photoUri.isEmpty()) { try { previewLoaded = loadProfilePhoto(photo, Uri.parse(photoUri), 68); } catch (Exception ignored) { } }
        if (!previewLoaded) {
            TextView initials = text(profileInitials(), 18, Color.WHITE, true);
            initials.setGravity(Gravity.CENTER);
            FrameLayout preview = new FrameLayout(this);
            preview.setBackground(rounded(CYAN, 40, 0, 0, 0)); preview.setClipToOutline(true);
            preview.addView(initials, new FrameLayout.LayoutParams(-1, -1));
            photoRow.addView(preview, new LinearLayout.LayoutParams(dp(68), dp(68)));
        } else {
            photoRow.addView(photo, new LinearLayout.LayoutParams(dp(68), dp(68)));
        }
        LinearLayout photoButtons = new LinearLayout(this); photoButtons.setOrientation(LinearLayout.VERTICAL); photoButtons.setPadding(dp(12), 0, 0, 0);
        photoRow.addView(photoButtons, new LinearLayout.LayoutParams(0, -2, 1));
        form.addView(photoRow);

        EditText name = edit("Student name", studentName());
        EditText group = edit("Practical group (A / B / C / D)", studentGroup());
        EditText goal = edit("Attendance goal (%)", String.valueOf(attendanceGoal())); goal.setInputType(InputType.TYPE_CLASS_NUMBER);
        Spinner defaultLead = spinner(new String[]{"No reminder by default", "5 minutes before", "10 minutes before", "15 minutes before", "20 minutes before", "30 minutes before", "1 hour before"});
        int value = prefs().getInt("default_reminder_minutes", 20); int index = value == 0 ? 0 : value == 5 ? 1 : value == 10 ? 2 : value == 15 ? 3 : value == 20 ? 4 : value == 30 ? 5 : 6; defaultLead.setSelection(index);

        Spinner theme = spinner(new String[]{"Light theme", "Dark theme", "Use device theme"});
        String themeMode = prefs().getString("appearance_theme", "light");
        theme.setSelection("dark".equals(themeMode) ? 1 : "system".equals(themeMode) ? 2 : 0);
        Spinner timeMode = spinner(new String[]{"12-hour clock (AM / PM)", "24-hour clock"});
        timeMode.setSelection(use24HourTime() ? 1 : 0);

        form.addView(name); form.addView(group); form.addView(goal);
        form.addView(text("Default reminder for new classes", 12, MUTED, true)); form.addView(defaultLead);
        form.addView(text("Appearance", 12, MUTED, true)); form.addView(theme);
        form.addView(text("Time format", 12, MUTED, true)); form.addView(timeMode);
        boolean fbSignedIn = FirebaseAuthManager.isSignedIn(this);
        String fbEmail = FirebaseAuthManager.getCurrentEmail(this);
        String fbSyncStatus = prefs().getString("firebase_sync_status", fbSignedIn ? "CONNECTED" : "GUEST_MODE");
        long fbLastSync = prefs().getLong("firebase_last_sync_at", 0L);
        int fbPending = db.getPendingUploadCount();
        int fbConflicts = db.getPendingConflicts().size();
        LinearLayout fbBox = card();
        fbBox.addView(text("GOOGLE ACCOUNT & FIREBASE SYNC", 10, CYAN, true));
        fbBox.addView(text(fbSignedIn ? ("Signed in: " + (fbEmail.isEmpty() ? "Google account" : fbEmail)) : "Guest Mode (Offline-first SQLite)", 14, fbSignedIn ? GREEN : WHITE, true));
        String fbMeta = "Status: " + fbSyncStatus
                + (fbLastSync > 0 ? (" • Last sync: " + new SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(new Date(fbLastSync))) : "")
                + (fbPending > 0 ? (" • Pending: " + fbPending) : "")
                + (fbConflicts > 0 ? (" • Conflicts: " + fbConflicts) : "");
        fbBox.addView(text(fbMeta, 11, fbConflicts > 0 ? AMBER : MUTED, false));
        form.addView(fbBox);
        form.addView(actionButton(fbSignedIn ? "Google Account & Sync Controls" : "Sign in with Google (Safe Sync)", CYAN, Color.WHITE, v -> openFirebaseAccountDialog()));
        form.addView(actionButton("Reminder & notification settings", CARD_ALT, CYAN, v -> openReminderSettings()));
        form.addView(actionButton("Cloud backup & restore", CARD_ALT, CYAN, v -> openCloudBackupSettings()));

        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Student profile & app settings").setView(scroll).setNegativeButton("Cancel", null).setPositiveButton("Save settings", null).create();
        photoButtons.addView(actionButton("Choose profile photo", CARD_ALT, CYAN, v -> { dialog.dismiss(); openProfilePhotoPicker(); }));
        if (!photoUri.isEmpty()) photoButtons.addView(actionButton("Remove photo", CARD_ALT, RED, v -> {
            ProfilePhotoStore.remove(this); refreshAutoBackupSnapshot(); BackupWorkScheduler.enqueueAfterChange(this); dialog.dismiss(); buildShell(); render();
        }));
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (name.getText().toString().trim().isEmpty()) { name.setError("Name is required"); return; }
            String selectedGroup = group.getText().toString().trim().toUpperCase(Locale.ROOT);
            if (!(selectedGroup.equals("A") || selectedGroup.equals("B") || selectedGroup.equals("C") || selectedGroup.equals("D"))) { group.setError("Enter A, B, C or D"); return; }
            int[] leads = {0,5,10,15,20,30,60};
            String selectedTheme = new String[]{"light", "dark", "system"}[theme.getSelectedItemPosition()];
            prefs().edit().putString("student_name", name.getText().toString().trim())
                    .putString("student_group", selectedGroup).putInt("attendance_goal", parseGoal(goal.getText().toString()))
                    .putInt("default_reminder_minutes", leads[defaultLead.getSelectedItemPosition()])
                    .putString("appearance_theme", selectedTheme)
                    .putBoolean("time_format_24", timeMode.getSelectedItemPosition() == 1).apply();
            dialog.dismiss();
            refreshAutoBackupSnapshot();
            BackupWorkScheduler.enqueueAfterChange(this);
            FirestoreSyncWorker.enqueueAfterChange(this);
            applyThemePalette(); buildShell(); render(); AlarmScheduler.scheduleAll(this);
        }));
        dialog.show();
    }

    private void openFirebaseAccountDialog() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(8), dp(18), dp(8));
        boolean signedIn = FirebaseAuthManager.isSignedIn(this);
        String email = FirebaseAuthManager.getCurrentEmail(this);
        String displayName = FirebaseAuthManager.getCurrentDisplayName(this);
        String status = prefs().getString("firebase_sync_status", signedIn ? "CONNECTED" : "GUEST_MODE");
        long lastSync = prefs().getLong("firebase_last_sync_at", 0L);
        String lastError = prefs().getString("firebase_last_error", "");
        int pending = db.getPendingUploadCount();
        List<AppDb.SyncConflictItem> conflicts = db.getPendingConflicts();

        panel.addView(text(signedIn ? "Google Account Connected" : "Guest Mode (Offline Only)", 16, signedIn ? GREEN : AMBER, true));
        if (signedIn) {
            panel.addView(text((displayName.isEmpty() ? "Google User" : displayName) + (email.isEmpty() ? "" : " • " + email), 13, WHITE, true));
        }
        panel.addView(text("Sync status: " + status + " • Pending uploads: " + pending, 12, MUTED, false));
        panel.addView(text(lastSync > 0
                ? "Last successful sync: " + new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(new Date(lastSync))
                : "No cloud sync completed yet.", 12, MUTED, false));
        if (!lastError.isEmpty()) {
            panel.addView(text("Last sync notice: " + lastError, 11, AMBER, false));
        }
        panel.addView(text("Local SQLite remains your offline source of truth. Signing in creates a recoverable encrypted snapshot before migrating routine, attendance, holidays, and settings to your private Firebase Firestore space. Notes, Gemini API keys, and tokens are never uploaded. Signing out never deletes local data.", 11, MUTED, false));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Google Sign-In & Firebase Sync")
                .setView(panel)
                .setNegativeButton("Close", null)
                .create();

        if (!signedIn) {
            panel.addView(actionButton("Sign in with Google", CYAN, Color.WHITE, v -> {
                dialog.dismiss();
                startGoogleSignIn();
            }));
        } else {
            panel.addView(actionButton("Sync Now", CYAN, Color.WHITE, v -> {
                dialog.dismiss();
                runManualFirestoreSync();
            }));
            panel.addView(actionButton("Verify / Re-check Safe Migration", CARD_ALT, WHITE, v -> {
                dialog.dismiss();
                runSafeGuestMigrationAndSync();
            }));
            if (!conflicts.isEmpty()) {
                panel.addView(actionButton("Review Sync Conflicts (" + conflicts.size() + ")", CARD_ALT, AMBER, v -> {
                    dialog.dismiss();
                    openSyncConflictsDialog();
                }));
            }
            panel.addView(actionButton("Sign out (keeps all local data)", CARD_ALT, RED, v -> {
                new AlertDialog.Builder(this)
                        .setTitle("Sign out of Google?")
                        .setMessage("Your local attendance, routine, notes, profile, and settings will remain safely on this device in Guest Mode.")
                        .setNegativeButton("Stay signed in", null)
                        .setPositiveButton("Sign out", (d, w) -> {
                            FirebaseAuthManager.signOutPreservingLocalData(this);
                            dialog.dismiss();
                            Toast.makeText(this, "Signed out. All local data preserved.", Toast.LENGTH_LONG).show();
                            render();
                        }).show();
            }));
        }
        dialog.show();
    }

    private void startGoogleSignIn() {
        try {
            if (!FirebaseConfig.isFirebaseReady(this)) {
                new AlertDialog.Builder(this)
                        .setTitle("Firebase Android config needed")
                        .setMessage("Add app/google-services.json from Firebase Console (project " + FirebaseConfig.PROJECT_ID + ") and rebuild this app on Termux to enable Google Sign-In. Local Guest Mode continues working offline.")
                        .setPositiveButton("OK", null).show();
                return;
            }
            startActivityForResult(FirebaseAuthManager.getSignInIntent(this), REQUEST_GOOGLE_SIGN_IN);
        } catch (Exception e) {
            Toast.makeText(this, "Could not launch Google Sign-In: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void handleGoogleSignInResult(int resultCode, Intent data) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Completing Google Sign-In…");
        progress.setCancelable(false);
        progress.show();
        aiExecutor.execute(() -> {
            FirebaseAuthManager.AuthOutcome outcome = FirebaseAuthManager.handleSignInResultBlocking(this, resultCode, data);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                if (outcome.cancelled) {
                    Toast.makeText(this, "Google Sign-In cancelled. Guest Mode remains active.", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!outcome.success) {
                    new AlertDialog.Builder(this)
                            .setTitle("Google Sign-In failed")
                            .setMessage(outcome.errorMessage + "\n\nYour local attendance and routine data are completely unaffected.")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                FirestoreSyncWorker.schedulePeriodic(this);
                runSafeGuestMigrationAndSync();
            });
        });
    }

    private void runSafeGuestMigrationAndSync() {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Creating encrypted snapshot & safely syncing with Firebase…");
        progress.setCancelable(false);
        progress.show();
        aiExecutor.execute(() -> {
            try {
                GuestMigrationManager.MigrationReport report = GuestMigrationManager.runSafeMigrationBlocking(this, db);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progress.dismiss();
                    render();
                    String details = report.message
                            + "\n\nRoutines: " + report.uploadedOrVerifiedRoutines + " (local " + report.localRoutines + ")"
                            + "\nAttendance: " + report.uploadedOrVerifiedAttendance + " (local " + report.localAttendance + ")"
                            + "\nHolidays: " + report.uploadedOrVerifiedHolidays + " (local " + report.localHolidays + ")"
                            + "\nCancelled: " + report.uploadedOrVerifiedCancelled + " (local " + report.localCancelled + ")";
                    new AlertDialog.Builder(this)
                            .setTitle(report.verified ? "Cloud Migration Verified" : "Migration Paused (Local Data Safe)")
                            .setMessage(details)
                            .setPositiveButton("OK", null).show();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progress.dismiss();
                    new AlertDialog.Builder(this)
                            .setTitle("Sync will retry when online")
                            .setMessage("Could not complete cloud sync right now: " + e.getMessage() + "\n\nYour local SQLite data and pre-migration snapshot remain safe on this device.")
                            .setPositiveButton("OK", null).show();
                });
            }
        });
    }

    private void runManualFirestoreSync() {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Syncing with Firebase Firestore…");
        progress.setCancelable(false);
        progress.show();
        aiExecutor.execute(() -> {
            try {
                FirestoreSyncManager.SyncResult res = FirestoreSyncManager.syncNowBlocking(this, db, false);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progress.dismiss();
                    render();
                    Toast.makeText(this,
                            "Synced • Uploaded " + res.uploadedCount + ", Downloaded " + res.downloadedCount
                                    + (res.conflictCount > 0 ? (", Conflicts " + res.conflictCount) : ""),
                            Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progress.dismiss();
                    Toast.makeText(this, "Offline or sync failed (" + e.getMessage() + "). Local data preserved.", Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void openSyncConflictsDialog() {
        List<AppDb.SyncConflictItem> conflicts = db.getPendingConflicts();
        if (conflicts.isEmpty()) {
            Toast.makeText(this, "No unresolved sync conflicts.", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (AppDb.SyncConflictItem c : conflicts) {
            sb.append("[").append(c.entityType.toUpperCase(Locale.US)).append("] ").append(c.syncId)
                    .append("\nLocal: ").append(c.localJson)
                    .append("\nCloud: ").append(c.cloudJson).append("\n\n");
        }
        new AlertDialog.Builder(this)
                .setTitle("Preserved Sync Conflicts (" + conflicts.size() + ")")
                .setMessage(sb.toString().trim() + "\n\nYour local records were kept intact and never overwritten.")
                .setNegativeButton("Review later", null)
                .setPositiveButton("Keep local & mark reviewed", (d, w) -> {
                    for (AppDb.SyncConflictItem c : conflicts) db.resolveSyncConflict(c.id);
                    Toast.makeText(this, "Conflicts marked reviewed. Local records kept.", Toast.LENGTH_SHORT).show();
                }).show();
    }

    private void openCloudBackupSettings() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(8), dp(18), dp(8));
        boolean connected = prefs().getBoolean("drive_backup_enabled", false);
        long last = prefs().getLong("drive_backup_last_success", 0L);
        String status = prefs().getString("drive_backup_status", "NOT_CONNECTED");
        String message = prefs().getString("drive_backup_message", "");
        panel.addView(text(connected ? "Google Drive: connected" : "Google Drive: not connected", 15, connected ? GREEN : AMBER, true));
        panel.addView(text(last > 0 ? "Last successful backup: " + new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(new Date(last)) : "No successful cloud backup yet.", 12, MUTED, false));
        if (!message.isEmpty() && !"OK".equals(status)) panel.addView(text("Status: " + message, 11, AMBER, false));
        panel.addView(text("This phone's local SQLite data remains the source of truth. Connecting Google Drive does not sign out guest data, reset the database or remove attendance. If an older cloud backup exists, keeping this phone's data is the default. Cloud backups are encrypted before upload. Notes, Gemini API keys and Google authorization tokens are not included. Automatic backup runs after important changes and approximately daily when network is available. Android system backup is a separate recovery layer and is not instant.", 12, MUTED, false));
        CheckBox automatic = new CheckBox(this);
        automatic.setText("Automatic Google Drive backup");
        automatic.setTextColor(WHITE);
        automatic.setChecked(connected && prefs().getBoolean("drive_backup_auto", true));
        automatic.setOnCheckedChangeListener((button, checked) -> {
            if (checked && !prefs().getBoolean("drive_backup_enabled", false)) {
                automatic.setChecked(false);
                startDriveConnection("connect");
                return;
            }
            prefs().edit().putBoolean("drive_backup_auto", checked).apply();
            if (checked) {
                BackupWorkScheduler.scheduleDaily(this);
                BackupWorkScheduler.enqueueAfterChange(this);
            } else {
                BackupWorkScheduler.cancelDaily(this);
                Toast.makeText(this, "Automatic backup paused. Manual Backup Now is still available.", Toast.LENGTH_LONG).show();
            }
        });
        panel.addView(automatic);
        panel.addView(actionButton("Restore latest backup from Google Drive", CARD_ALT, CYAN, v -> startDriveConnection("restore")));
        panel.addView(actionButton("Backup history / Restore older version", CARD_ALT, CYAN, v -> startDriveConnection("history")));
        panel.addView(actionButton("Export encrypted backup file", CARD_ALT, CYAN, v -> {
            if (BackupCrypto.hasStoredPassword(this)) launchBackupExportPicker(); else openBackupPasswordDialog(false);
        }));
        panel.addView(actionButton("Import encrypted backup file", CARD_ALT, CYAN, v -> launchBackupImportPicker()));
        if (BackupArchive.hasRestoreSafetyCopy(this)) {
            panel.addView(actionButton("Recover data saved before the last restore", CARD_ALT, AMBER, v -> promptRestoreSafetyCopy()));
        }
        panel.addView(actionButton("Set / change Backup Password", CARD_ALT, CYAN, v -> openBackupPasswordDialog(false)));
        if (connected) panel.addView(actionButton("Disconnect Google Drive", CARD_ALT, RED, v -> disconnectDrive()));

        ScrollView scroll = new ScrollView(this); scroll.addView(panel);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Cloud backup & restore").setView(scroll)
                .setNegativeButton("Close", null).setPositiveButton("Connect Drive", null).setNeutralButton("Backup now", null).create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> { dialog.dismiss(); startDriveConnection("connect"); });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                dialog.dismiss();
                if (!BackupCrypto.hasStoredPassword(this)) openBackupPasswordDialog(true);
                else if (!prefs().getBoolean("drive_backup_enabled", false)) startDriveConnection("connect");
                else { BackupWorkScheduler.enqueueNow(this); Toast.makeText(this, "Backup queued for the next available network window.", Toast.LENGTH_LONG).show(); }
            });
        });
        dialog.show();
    }

    private void openBackupPasswordDialog(boolean connectAfterSave) {
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(dp(18), dp(8), dp(18), dp(4));
        panel.addView(text("Create a Backup Password with at least 10 characters. It encrypts your backup and is not recoverable if forgotten. Keep it safe; you will need it on a new phone.", 12, MUTED, false));
        EditText password = edit("Backup Password (10–128 characters)", ""); password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText confirm = edit("Confirm Backup Password", ""); confirm.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        panel.addView(password); panel.addView(confirm);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Secure Backup Password").setView(panel).setNegativeButton("Cancel", null).setPositiveButton("Save password", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            char[] first = password.getText().toString().toCharArray();
            char[] second = confirm.getText().toString().toCharArray();
            try {
                if (first.length < 10 || first.length > 128) { password.setError("Use 10 to 128 characters"); return; }
                if (!java.util.Arrays.equals(first, second)) { confirm.setError("Passwords do not match"); return; }
                BackupCrypto.storePassword(this, first);
                dialog.dismiss();
                Toast.makeText(this, "Backup password stored securely on this device.", Toast.LENGTH_LONG).show();
                if (connectAfterSave) startDriveConnection("connect");
                else if (prefs().getBoolean("drive_backup_enabled", false)) {
                    Toast.makeText(this, "The next backup will use the new password. Older retained cloud backup versions remain encrypted with the previous password. Keep it if you may need to restore an older version.", Toast.LENGTH_LONG).show();
                    BackupWorkScheduler.enqueueNow(this);
                }
            } catch (Exception e) { password.setError(e.getMessage() == null ? "Could not store backup password" : e.getMessage()); }
            finally { java.util.Arrays.fill(first, '\0'); java.util.Arrays.fill(second, '\0'); }
        }));
        dialog.show();
    }

    private void startDriveConnection(String action) {
        if ("connect".equals(action) && !BackupCrypto.hasStoredPassword(this)) { openBackupPasswordDialog(true); return; }
        pendingBackupAction = action;
        AuthorizationRequest request = AuthorizationRequest.builder().setRequestedScopes(Collections.singletonList(new Scope(DriveBackupWorker.DRIVE_SCOPE))).build();
        Identity.getAuthorizationClient(this).authorize(request)
                .addOnSuccessListener(result -> {
                    if (result.hasResolution()) {
                        try { startIntentSenderForResult(result.getPendingIntent().getIntentSender(), REQUEST_DRIVE_AUTH, null, 0, 0, 0); }
                        catch (Exception e) { showBackupError("Could not open Google authorization", e); }
                    } else if (result.getAccessToken() != null) onDriveAuthorized(result.getAccessToken(), pendingBackupAction);
                    else Toast.makeText(this, "Google did not return an access token.", Toast.LENGTH_LONG).show();
                })
                .addOnFailureListener(error -> showBackupError("Google Drive authorization failed", error));
    }

    private void onDriveAuthorized(String accessToken, String action) {
        if ("restore".equals(action)) { promptDriveRestorePassword(accessToken); return; }
        if ("history".equals(action)) { loadBackupHistory(accessToken); return; }
        if ("connect".equals(action)) {
            aiExecutor.execute(() -> {
                try {
                    String existing = DriveCloudClient.getLatestName(accessToken);
                    boolean localHasData = db.hasAnyBackupData();
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (existing.startsWith("CLG-MATE-Backup-")) {
                            AlertDialog.Builder choice = new AlertDialog.Builder(this).setTitle("Existing CLG MATE backup found");
                            if (localHasData) {
                                choice.setMessage("This Google account already contains " + existing + ".\n\nThis phone has saved Routine / Attendance data. The default is to keep this phone's guest/local data and upload it as a new encrypted backup. Nothing on this phone is deleted.\n\nChoose cloud restore only when you intentionally want to replace this phone's current Routine and Attendance with the older cloud copy. A protected local recovery copy is created before a restore.")
                                        .setPositiveButton("Keep this phone's data & upload", (d,w) -> enableDriveAndBackup())
                                        .setNegativeButton("Review cloud restore", (d,w) -> promptDriveRestorePassword(accessToken));
                            } else {
                                choice.setMessage("This Google account already contains " + existing + ", but this phone has no saved class / attendance records. To protect the older cloud attendance, CLG MATE will not upload an empty database by default. Restore the existing cloud backup after entering its Backup Password. Your local Notes remain unchanged.")
                                        .setPositiveButton("Restore existing cloud data", (d,w) -> promptDriveRestorePassword(accessToken));
                            }
                            choice.setNeutralButton("Cancel", null).show();
                        } else enableDriveAndBackup();
                    });
                } catch (Exception e) { mainHandler.post(() -> showBackupError("Could not check Google Drive backups", e)); }
            });
        } else if ("backup".equals(action)) {
            enableDriveAndBackup();
        }
    }

    private void loadBackupHistory(String accessToken) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Loading Google Drive backup history…");
        progress.setCancelable(false);
        progress.show();
        aiExecutor.execute(() -> {
            Exception failure = null;
            List<DriveCloudClient.BackupInfo> backups = null;
            try { backups = DriveCloudClient.getBackupHistory(accessToken); }
            catch (Exception e) { failure = e; }
            Exception result = failure;
            List<DriveCloudClient.BackupInfo> items = backups;
            mainHandler.post(() -> {
                if (progress.isShowing()) progress.dismiss();
                if (result != null) { showBackupError("Could not load backup history", result); return; }
                if (items == null || items.isEmpty()) {
                    new AlertDialog.Builder(this).setTitle("Backup history").setMessage("No CLG MATE cloud backups were found in this Google account.").setPositiveButton("OK", null).show();
                    return;
                }
                String[] labels = new String[items.size()];
                for (int i = 0; i < items.size(); i++) {
                    DriveCloudClient.BackupInfo item = items.get(i);
                    String when = item.modifiedTime;
                    try {
                        java.text.SimpleDateFormat source = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
                        source.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                        Date date = source.parse(item.modifiedTime);
                        when = new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(date);
                    } catch (Exception ignored) { }
                    labels[i] = (i == 0 ? "LATEST • " : "") + when + "\n" + item.name + " • " + Math.max(1, item.sizeBytes / 1024) + " KB";
                }
                new AlertDialog.Builder(this).setTitle("Choose a backup to restore")
                        .setItems(labels, (dialog, which) -> {
                            DriveCloudClient.BackupInfo selected = items.get(which);
                            promptDriveRestorePassword(accessToken, selected.id, labels[which].replace('\n', ' '));
                        }).setNegativeButton("Close", null).show();
            });
        });
    }

    private void enableDriveAndBackup() {
        // Local SQLite remains the source of truth when a guest account is linked to Drive.
        // Snapshot the current attendance/routine before scheduling the first upload.
        refreshAutoBackupSnapshot();
        prefs().edit().putBoolean("drive_backup_enabled", true).putBoolean("drive_backup_auto", true)
                .putString("drive_backup_status", "PENDING").putString("drive_backup_message", "Waiting for the first cloud backup.").apply();
        BackupWorkScheduler.scheduleDaily(this);
        BackupWorkScheduler.enqueueNow(this);
        Toast.makeText(this, "Google Drive connected. Encrypted backup queued.", Toast.LENGTH_LONG).show();
    }

    private void promptDriveRestorePassword(String accessToken) { promptDriveRestorePassword(accessToken, null, "latest backup"); }

    private void promptDriveRestorePassword(String accessToken, String backupId, String label) {
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(dp(18), dp(8), dp(18), dp(4));
        panel.addView(text("Selected backup: " + label + "\nRestore will replace the current Routine, Attendance, Profile and selected Settings on this phone. Notes will remain unchanged. The app first saves the current local data as an encrypted recovery copy on this phone; you can recover it later from Cloud Backup settings using this same password.\n\nEnter the Backup Password used when this cloud backup was created. The password is not sent to Google Drive.", 12, MUTED, false));
        EditText password = edit("Backup Password", ""); password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD); panel.addView(password);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Restore from Google Drive").setView(panel).setNegativeButton("Cancel", null).setPositiveButton("Verify & restore", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            char[] value = password.getText().toString().toCharArray();
            if (value.length < 10) { password.setError("Enter the original Backup Password"); return; }
            dialog.dismiss(); restoreFromDrive(accessToken, value, backupId);
        }));
        dialog.show();
    }

    private void restoreFromDrive(String accessToken, char[] password) { restoreFromDrive(accessToken, password, null); }

    private void restoreFromDrive(String accessToken, char[] password, String backupId) {
        ProgressDialog progress = new ProgressDialog(this); progress.setMessage("Downloading and verifying encrypted backup…"); progress.setCancelable(false); progress.show();
        aiExecutor.execute(() -> {
            Exception failure = null; File downloaded = new File(getCacheDir(), "cloud-restore.clgm");
            try {
                if (backupId == null) DriveCloudClient.downloadLatest(accessToken, downloaded);
                else DriveCloudClient.downloadBackup(accessToken, backupId, downloaded);
                // Preserve the current guest/local data before any remote restore can replace it.
                synchronized (BackupArchive.CLOUD_DATA_LOCK) {
                    BackupArchive.createRestoreSafetyCopy(this, db, password);
                    BackupArchive.restoreEncryptedArchive(this, db, downloaded, password);
                }
            } catch (Exception e) { failure = e; }
            finally { downloaded.delete(); java.util.Arrays.fill(password, '\0'); }
            Exception result = failure;
            mainHandler.post(() -> {
                if (progress.isShowing()) progress.dismiss();
                if (result != null) showBackupError("Cloud restore failed", result);
                else {
                    prefs().edit().putBoolean("drive_backup_enabled", true).putBoolean("drive_backup_auto", true)
                            .putString("drive_backup_status", "RESTORED").putString("drive_backup_message", "Backup restored successfully.").apply();
                    refreshAutoBackupSnapshot();
                    BackupWorkScheduler.scheduleDaily(this);
                    BackupWorkScheduler.enqueueNow(this);
                    AlarmScheduler.scheduleAll(this);
                    applyThemePalette(); buildShell(); render();
                    Toast.makeText(this, "Backup restored. Your local Notes were not changed.", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void launchBackupExportPicker() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/octet-stream");
        intent.putExtra(Intent.EXTRA_TITLE, "CLG-MATE-Backup-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".clgm");
        try { startActivityForResult(intent, REQUEST_BACKUP_EXPORT); }
        catch (Exception e) { showBackupError("No file provider is available for backup export", e); }
    }

    private void launchBackupImportPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("*/*");
        try { startActivityForResult(intent, REQUEST_BACKUP_IMPORT); }
        catch (Exception e) { showBackupError("No file provider is available for backup import", e); }
    }

    private void exportEncryptedBackup(Uri destination) {
        if (!BackupCrypto.hasStoredPassword(this)) { openBackupPasswordDialog(false); return; }
        ProgressDialog progress = new ProgressDialog(this); progress.setMessage("Preparing encrypted backup…"); progress.setCancelable(false); progress.show();
        aiExecutor.execute(() -> {
            Exception failure = null;
            try {
                File archive = BackupArchive.createEncryptedArchive(this, db);
                try (java.io.InputStream input = new java.io.FileInputStream(archive); java.io.OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
                    if (output == null) throw new IllegalStateException("Could not open the selected backup destination.");
                    byte[] buffer = new byte[8192]; int n; while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n); output.flush();
                } finally { archive.delete(); }
            } catch (Exception e) { failure = e; }
            Exception result = failure;
            mainHandler.post(() -> { if (progress.isShowing()) progress.dismiss(); if (result != null) showBackupError("Backup export failed", result); else Toast.makeText(this, "Encrypted backup file exported.", Toast.LENGTH_LONG).show(); });
        });
    }

    private void promptImportPassword(Uri source) {
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(dp(18), dp(8), dp(18), dp(4));
        panel.addView(text("This replaces the backed-up Routine, Attendance, Profile and selected Settings. Current Notes are left unchanged. Before importing, the app creates an encrypted recovery copy of the current local data inside this app. You can restore that copy later from Cloud Backup settings with the same password you enter below. This recovery copy is on this phone and is not a replacement for a separate cloud/export backup.", 12, MUTED, false));
        EditText password = edit("Backup Password", ""); password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD); panel.addView(password);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Import encrypted backup").setView(panel).setNegativeButton("Cancel", null).setPositiveButton("Verify & restore", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            char[] value = password.getText().toString().toCharArray();
            if (value.length < 10) { password.setError("Enter the Backup Password"); return; }
            dialog.dismiss(); restoreFromFile(source, value);
        }));
        dialog.show();
    }

    private void restoreFromFile(Uri source, char[] password) {
        ProgressDialog progress = new ProgressDialog(this); progress.setMessage("Verifying and restoring backup…"); progress.setCancelable(false); progress.show();
        aiExecutor.execute(() -> {
            Exception failure = null;
            File encrypted = new File(getCacheDir(), "manual-restore.clgm");
            try (java.io.InputStream input = getContentResolver().openInputStream(source); java.io.OutputStream output = new java.io.FileOutputStream(encrypted)) {
                if (input == null) throw new IllegalStateException("Cannot read the selected backup file.");
                byte[] buffer = new byte[8192]; int n; long total = 0;
                while ((n = input.read(buffer)) != -1) { total += n; if (total > 4L*1024L*1024L+128) throw new IllegalArgumentException("Backup file is larger than 4 MB."); output.write(buffer,0,n); }
            } catch (Exception e) { failure = e; }
            try {
                if (failure == null) {
                    synchronized (BackupArchive.CLOUD_DATA_LOCK) {
                        BackupArchive.createRestoreSafetyCopy(this, db, password);
                        BackupArchive.restoreEncryptedArchive(this, db, encrypted, password);
                    }
                }
            } catch (Exception e) { failure = e; }
            finally { encrypted.delete(); java.util.Arrays.fill(password, '\0'); }
            Exception result = failure;
            mainHandler.post(() -> { if (progress.isShowing()) progress.dismiss(); if (result != null) showBackupError("Backup import failed", result); else { refreshAutoBackupSnapshot(); AlarmScheduler.scheduleAll(this); if (prefs().getBoolean("drive_backup_enabled", false)) BackupWorkScheduler.enqueueAfterChange(this); applyThemePalette(); buildShell(); render(); Toast.makeText(this, "Backup restored successfully. Notes were left unchanged.", Toast.LENGTH_LONG).show(); } });
        });
    }

    private void promptRestoreSafetyCopy() {
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(dp(18), dp(8), dp(18), dp(4));
        panel.addView(text("This encrypted recovery copy contains the Routine, Attendance, Profile and selected Settings that were on this phone immediately before the last cloud/file restore. It does not contain Notes. Enter the Backup Password you used during that restore. Restoring it will replace the currently selected data again.", 12, MUTED, false));
        EditText password = edit("Backup Password", ""); password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD); panel.addView(password);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Recover previous local data").setView(panel).setNegativeButton("Cancel", null).setPositiveButton("Verify & recover", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            char[] value = password.getText().toString().toCharArray();
            if (value.length < 10) { password.setError("Enter the Backup Password used for the last restore"); return; }
            dialog.dismiss(); restoreSafetyCopy(value);
        }));
        dialog.show();
    }

    private void restoreSafetyCopy(char[] password) {
        ProgressDialog progress = new ProgressDialog(this); progress.setMessage("Verifying and recovering your previous local data…"); progress.setCancelable(false); progress.show();
        aiExecutor.execute(() -> {
            Exception failure = null;
            File stagedCopy = new File(getCacheDir(), "restore-safety-recovery.clgm");
            try {
                File source = BackupArchive.getRestoreSafetyCopy(this);
                try (java.io.InputStream input = new java.io.FileInputStream(source); java.io.OutputStream output = new java.io.FileOutputStream(stagedCopy)) {
                    byte[] buffer = new byte[8192]; int n; while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n); output.flush();
                }
                synchronized (BackupArchive.CLOUD_DATA_LOCK) {
                    BackupArchive.restoreEncryptedArchive(this, db, stagedCopy, password);
                }
            } catch (Exception e) { failure = e; }
            finally { stagedCopy.delete(); java.util.Arrays.fill(password, '\0'); }
            Exception result = failure;
            mainHandler.post(() -> {
                if (progress.isShowing()) progress.dismiss();
                if (result != null) showBackupError("Local recovery failed", result);
                else {
                    refreshAutoBackupSnapshot(); AlarmScheduler.scheduleAll(this);
                    if (prefs().getBoolean("drive_backup_enabled", false)) BackupWorkScheduler.enqueueAfterChange(this);
                    applyThemePalette(); buildShell(); render();
                    Toast.makeText(this, "Previous local Attendance and Routine recovered. Notes were not changed.", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void disconnectDrive() {
        new AlertDialog.Builder(this).setTitle("Disconnect Google Drive?")
                .setMessage("Automatic cloud backups will stop. Existing encrypted backup files will remain in your Google account. Your local data and Backup Password will not be deleted.")
                .setNegativeButton("Cancel", null).setPositiveButton("Disconnect", (d,w) -> {
                    RevokeAccessRequest request = RevokeAccessRequest.builder().setScopes(Collections.singletonList(new Scope(DriveBackupWorker.DRIVE_SCOPE))).build();
                    Identity.getAuthorizationClient(this).revokeAccess(request).addOnCompleteListener(task -> {
                        prefs().edit().putBoolean("drive_backup_enabled", false).putBoolean("drive_backup_auto", false).putString("drive_backup_status", "DISCONNECTED").apply();
                        BackupWorkScheduler.cancel(this);
                        Toast.makeText(this, "Google Drive disconnected. Existing cloud backups were kept.", Toast.LENGTH_LONG).show();
                    });
                }).show();
    }

    private void refreshAutoBackupSnapshot() {
        try { BackupArchive.refreshAutoBackupSnapshot(this, db); }
        catch (Exception e) { Toast.makeText(this, "Local Android backup snapshot could not be refreshed: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    private void showBackupError(String title, Exception error) {
        String details = error == null || error.getMessage() == null ? "Unknown error." : error.getMessage();
        new AlertDialog.Builder(this).setTitle(title).setMessage(details + "\n\nIf Google Drive cannot connect, verify that Drive API is enabled and the Android OAuth client includes this app's package name and signing SHA-1.")
                .setPositiveButton("OK", null).show();
    }

    private void openProfilePhotoPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try { startActivityForResult(intent, REQUEST_PROFILE_IMAGE); }
        catch (Exception e) { Toast.makeText(this, "No image picker is available on this device.", Toast.LENGTH_LONG).show(); }
    }

    private boolean loadProfilePhoto(ImageView imageView, Uri uri, int targetDp) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (java.io.InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) return false;
                BitmapFactory.decodeStream(input, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
            int targetPx = Math.max(96, dp(targetDp) * 2);
            int sample = 1;
            while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > targetPx * 2) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            try (java.io.InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) return false;
                Bitmap bitmap = BitmapFactory.decodeStream(input, null, options);
                if (bitmap == null) return false;
                imageView.setImageBitmap(bitmap);
                return true;
            }
        } catch (Exception e) { return false; }
    }

    private void addGoalCard() {
        int[] counts = db.getAttendanceCounts();
        int marked = counts[0] + counts[1];
        int pct = marked == 0 ? 0 : Math.round(counts[0] * 100f / marked);
        int goal = attendanceGoal();
        LinearLayout goalCard = card();
        LinearLayout row = horizontal();
        LinearLayout left = new LinearLayout(this); left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text("ATTENDANCE GOAL", 10, MUTED, true));
        left.addView(text(pct + "%  /  " + goal + "%", 21, pct >= goal ? GREEN : CYAN, true));
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(text(pct >= goal ? "Goal reached ✓" : Math.max(0, goal - pct) + "% to go", 11, pct >= goal ? GREEN : AMBER, true));
        goalCard.addView(row);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); bar.setMax(100); bar.setProgress(Math.min(100, pct));
        if (Build.VERSION.SDK_INT >= 21) { bar.setProgressTintList(android.content.res.ColorStateList.valueOf(pct >= goal ? GREEN : CYAN)); bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(CARD_ALT)); }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(7)); params.topMargin = dp(10); goalCard.addView(bar, params);
        goalCard.setOnClickListener(v -> { activeTab = "Stats"; render(); });
        body.addView(goalCard);
    }

    private void openTemplateDialog(boolean dateOnly) {
        String[] names = {"Lecture class", "Practical / Lab", "Tutorial", "Seminar / Workshop", "Custom blank class"};
        String[] subjects = {"Lecture subject", "Practical subject", "Tutorial subject", "Seminar topic", ""};
        String[] starts = {"09:00", "11:00", "14:00", "15:00", "09:00"};
        String[] ends = {"10:00", "13:00", "15:00", "16:00", "10:00"};
        new AlertDialog.Builder(this).setTitle("Choose an editable template").setItems(names, (d, which) -> {
            AppDb.ClassItem template = new AppDb.ClassItem();
            template.subject = subjects[which]; template.teacher = ""; template.room = which == 1 ? "Lab" : "";
            template.startTime = starts[which]; template.endTime = ends[which]; template.reminderMinutes = prefs().getInt("default_reminder_minutes", 20);
            template.dayOfWeek = dateOnly ? 0 : (timetableDaySpinner != null ? timetableDaySpinner.getSelectedItemPosition() + 1 : selectedDate.get(Calendar.DAY_OF_WEEK));
            openClassDialog(template, dateOnly);
        }).setNegativeButton("Cancel", null).show();
    }

    private void showAttendancePrompt(long classId, String date) {
        AppDb.ClassItem item = db.getClassById(classId);
        if (item == null) return;
        String useDate = date == null || date.trim().isEmpty() ? formatIso(Calendar.getInstance()) : date;
        setCalendarDate(selectedDate, useDate); activeTab = "Today"; render();
        if (db.getHolidayKind(useDate) != null || db.isClassCancelled(useDate, classId)) return;
        new AlertDialog.Builder(this).setTitle("Attendance check • " + item.subject)
                .setMessage("Your class starts soon. Will you attend?\n" + formatTime(item.startTime) + (item.teacher == null || item.teacher.isEmpty() ? "" : " • " + item.teacher))
                .setPositiveButton("✓ Attended", (d,w) -> { db.setStatus(useDate, classId, AppDb.ATTENDED); selectedDate.setTime(Calendar.getInstance().getTime()); render(); })
                .setNegativeButton("Not attended", (d,w) -> { db.setStatus(useDate, classId, AppDb.MISSED); render(); })
                .setNeutralButton("Officially off", (d,w) -> { db.setStatus(useDate, classId, AppDb.OFF); render(); }).show();
    }

    private void pickDate(Calendar initial, DateCallback callback) {
        Calendar c = (Calendar) initial.clone();
        new DatePickerDialog(this, (view, year, month, day) -> { Calendar out = Calendar.getInstance(); out.set(year, month, day, 0, 0, 0); out.set(Calendar.MILLISECOND, 0); callback.onDate(out); }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void pickTime(TextView target, String prefix) {
        String current = target.getText().toString().replace(prefix, "").trim();
        String normalized = normalizeTime(current);
        int h = 9, m = 0;
        try { if (!normalized.isEmpty()) { String[] a = normalized.split(":"); h = Integer.parseInt(a[0]); m = Integer.parseInt(a[1]); } } catch (Exception ignored) { }
        new TimePickerDialog(this, (view, hour, minute) -> target.setText(prefix + formatTime(String.format(Locale.US, "%02d:%02d", hour, minute))), h, m, use24HourTime()).show();
    }

    private void addHeading(String title, String subtitle) {
        TextView t = text(title, 24, WHITE, true); t.setPadding(0, dp(3), 0, dp(4)); body.addView(t);
        TextView s = text(subtitle, 13, MUTED, false); s.setPadding(0, 0, 0, dp(15)); body.addView(s);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(15), dp(13), dp(15), dp(13));
        c.setBackground(rounded(CARD, 18, 18, 18, 18));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(12); c.setLayoutParams(p); if (Build.VERSION.SDK_INT >= 21) c.setElevation(dp(1)); return c;
    }

    private LinearLayout horizontal() { LinearLayout x = new LinearLayout(this); x.setOrientation(LinearLayout.HORIZONTAL); x.setGravity(Gravity.CENTER_VERTICAL); return x; }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color); t.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD); t.setIncludeFontPadding(true); return t;
    }

    private Button actionButton(String label, int background, int foreground, View.OnClickListener click) {
        Button b = new Button(this); b.setText(label); b.setTextSize(14); b.setTextColor(foreground); b.setAllCaps(false); b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setBackground(rounded(background, 15, 0, 0, 0)); b.setGravity(Gravity.CENTER); b.setPadding(dp(10), dp(3), dp(10), dp(3)); b.setMinHeight(dp(54)); b.setMinimumHeight(dp(54)); b.setOnClickListener(click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(54)); p.topMargin = dp(7); p.rightMargin = dp(5); b.setLayoutParams(p); return b;
    }

    private GradientDrawable rounded(int color, int radius, int stroke, int ignored, int ignored2) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); d.setStroke(dp(1), LINE); return d;
    }

    private EditText edit(String hint, String value) {
        EditText e = new EditText(this); e.setSingleLine(false); e.setTextSize(14); e.setTextColor(WHITE); e.setHintTextColor(MUTED); e.setHint(hint); e.setText(value);
        e.setPadding(dp(14), dp(12), dp(14), dp(12)); e.setBackground(rounded(CARD_ALT, 14, 0, 0, 0));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(9); e.setLayoutParams(p); return e;
    }

    private TextView formTime(String value) {
        TextView t = text(value + "   ✎", 15, WHITE, true); t.setPadding(dp(14), dp(15), dp(14), dp(15)); t.setBackground(rounded(CARD_ALT, 14, 0, 0, 0));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(9); t.setLayoutParams(p); return t;
    }

    private Spinner spinner(String[] values) {
        Spinner s = new Spinner(this); ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values); a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); s.setAdapter(a);
        s.setBackground(rounded(CARD_ALT, 12, 0, 0, 0)); s.setPadding(dp(7), dp(4), dp(7), dp(4));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(48)); p.bottomMargin = dp(9); s.setLayoutParams(p); return s;
    }

    private int statusColor(int status) { return status == AppDb.ATTENDED ? GREEN : status == AppDb.MISSED ? RED : status == AppDb.OFF ? AMBER : MUTED; }
    private String statusLabel(int status) { return status == AppDb.ATTENDED ? "✓ ATTENDED" : status == AppDb.MISSED ? "✕ NOT ATTENDED" : status == AppDb.OFF ? "OFFICIALLY OFF" : "NOT MARKED YET"; }
    private String safe(String value) { return value == null ? "" : value; }
    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private String formatDate(Calendar c) { return new SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault()).format(c.getTime()); }
    private String formatIso(Calendar c) { return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime()); }
    private void setCalendarDate(Calendar c, String date) { try { Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date); if (d != null) c.setTime(d); } catch (Exception ignored) { } }

    private interface DateCallback { void onDate(Calendar date); }
}

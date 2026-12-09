package com.fantan.game;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.provider.MediaStore;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.InputFilter;
import android.text.Layout;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.DisplayCutout;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.CheckBox;
import android.widget.TextView;
import android.widget.Toast;
import android.webkit.ValueCallback;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import com.journeyapps.barcodescanner.BarcodeEncoder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int PICK_AVATAR = 701;
    private static final String ROOM_QR_PREFIX = "fantan-room:";
    private static final long CLAIM_SUMMARY_MS = 3500;
    private static final int INK = LobbyArt.INK, MUTED = 0xffc9bd9f, TABLE = LobbyArt.GREEN;
    private static final int GOLD = LobbyArt.GOLD, GOLD_DIM = 0xff776541;
    private static final int RED = 0xff952b30, GREEN = 0xff214739;
    private static final String[] SUITS = {"♠", "♥", "♣", "♦"};
    private static final int[] PORTRAIT_RESOURCES = {
            R.drawable.avatar_1, R.drawable.avatar_2, R.drawable.avatar_3, R.drawable.avatar_4
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private LinearLayout content;
    private HorizontalScrollView handScroll;
    private Bitmap menuIllustration, roomIllustration, matchIllustration;
    private final Bitmap[] portraits = new Bitmap[PORTRAIT_RESOURCES.length];
    private final LruCache<String, Bitmap> avatarCache = new LruCache<>(12);
    private Room room;
    private Room closingRoom;
    private ToneGenerator feedbackTone;
    private String savedSoloKey = "";
    private NearbyRooms advertisedRoom, roomBrowser;
    private JSONObject state;
    private String host, token, rendered = "";
    private String claimSummary = "";
    private long claimSummaryUntil, claimSummaryRevision = -1;
    private String nickname, defaultNickname, photo;
    private int avatar;
    private ValueCallback<String> photoCallback;
    private JSONObject pendingCommand;
    private boolean submittingMove;
    private TextView phaseStatus;
    private JSONObject stopConfirmation;
    private int count = 4, selected = -1, session, latestPlaced = -1;
    private int latestDrawn = -1;
    private long drawnUntil;
    private boolean revealDrawn;
    private boolean animatePlacement;
    private JSONObject claimEffect;
    private long claimStartedAt;
    private boolean busy, disconnected, immersive;
    private boolean foreground;
    private boolean rulesVisible;
    private Game practice;
    private Endgame endgame;
    private Game challenge;
    private int lesson;
    private int practiceStep;
    private TextView turnCountdown;
    private ProgressBar turnProgress;
    private int turnSeconds = -1;
    private int voteSeconds = -1;
    private TextView voteCountdown;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(TABLE);
        getWindow().setNavigationBarColor(TABLE);
        SharedPreferences profile = getSharedPreferences("profile", MODE_PRIVATE);
        defaultNickname = profile.getString("defaultNickname", "");
        if (defaultNickname.isEmpty()) {
            defaultNickname = "用户" + ThreadLocalRandom.current().nextInt(100, 1000);
            profile.edit().putString("defaultNickname", defaultNickname).apply();
        }
        nickname = Room.cleanName(profile.getString("nickname", ""));
        if (nickname.isEmpty()) nickname = defaultNickname;
        avatar = Math.max(0, Math.min(Room.CUSTOM_AVATAR, profile.getInt("avatar", 0)));
        photo = profile.getString("photo", "");
        if (avatar == Room.CUSTOM_AVATAR && photo.isEmpty()) avatar = 0;
        loadArtwork();
        if (saved != null) {
            host = saved.getString("lanHost");
            token = saved.getString("lanToken");
        }
        if (host == null || token == null) showMenu();
        else {
            disconnected = true;
            page();
            label(content, "正在返回局域网房间…", 17, INK);
            button(content, "退出房间", false, this::leave);
        }
        handler.postDelayed(pulse, 450);
    }

    @Override protected void onStart() {
        super.onStart();
        foreground = true;
        if (room != null) room.resumeSolo();
        if (host != null && !busy) remote(false, "");
    }

    @Override protected void onStop() {
        foreground = false;
        if (room != null) {
            room.pauseSolo();
            saveSolo();
        }
        pendingCommand = null;
        if (host != null && state != null && !disconnected) {
            disconnected = true;
            selected = -1;
            refresh();
        }
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (host != null && token != null && (state != null || disconnected)) {
            out.putString("lanHost", host);
            out.putString("lanToken", token);
        }
    }

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (room != null) {
                room.tick(Room.clockMillis());
                local("");
            } else if (foreground && host != null && !busy) {
                remote(false, "");
            }
            handler.postDelayed(this, 450);
        }
    };

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private GradientDrawable panel(int top, int bottom, int border, int radius) {
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        background.setCornerRadius(dp(radius));
        if (border != Color.TRANSPARENT) background.setStroke(dp(1), border);
        return background;
    }

    private void loadArtwork() {
        menuIllustration = BitmapFactory.decodeResource(getResources(), R.drawable.lobby_backdrop);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 4;
        for (int i = 0; i < portraits.length; i++) {
            portraits[i] = BitmapFactory.decodeResource(getResources(), PORTRAIT_RESOURCES[i], options);
        }
    }

    private void page() {
        if (immersive) {
            immersive = false;
            applySystemBars();
        }
        setContentView(scrollPage());
    }

    private ScrollView scrollPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(panel(0xff28191d, TABLE, Color.TRANSPARENT, 0));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(12), dp(14), dp(14));
        scroll.addView(content);
        return scroll;
    }

    private void applySystemBars() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams params = window.getAttributes();
            int cutoutMode = immersive ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            if (params.layoutInDisplayCutoutMode != cutoutMode) {
                params.layoutInDisplayCutoutMode = cutoutMode;
                window.setAttributes(params);
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(!immersive);
            WindowInsetsController controller = window.getDecorView().getWindowInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(immersive
                        ? WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        : WindowInsetsController.BEHAVIOR_DEFAULT);
                if (immersive) controller.hide(WindowInsets.Type.systemBars());
                else controller.show(WindowInsets.Type.systemBars());
            }
        } else {
            window.getDecorView().setSystemUiVisibility(immersive
                    ? View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && immersive) applySystemBars();
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (state != null && !state.optBoolean("lobby")) {
            refresh();
            return;
        }
        if (immersive) {
            if (state != null && state.optBoolean("lobby")) showReadyRoom();
            else showMenu();
        }
    }

    private TextView label(LinearLayout parent, String value, int size, int color) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setPadding(0, dp(4), 0, dp(4));
        parent.addView(text);
        return text;
    }

    private void heading(String value) {
        label(content, value, 32, INK).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout line = new LinearLayout(this);
        parent.addView(line);
        return line;
    }

    private Button button(LinearLayout parent, String caption, boolean primary, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(caption);
        button.setTextSize(15);
        button.setTextColor(INK);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40fff0c8),
                panel(primary ? RED : GREEN, primary ? 0xff531820 : TABLE, primary ? GOLD : GOLD_DIM, 12), null));
        button.setOnClickListener(view -> click.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(48));
        params.setMargins(0, dp(4), dp(6), dp(4));
        parent.addView(button, params);
        return button;
    }

    private HorizontalScrollView scroller(LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(true);
        parent.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        return scroll;
    }

    private void leave() {
        session++;
        saveSolo();
        if (advertisedRoom != null) advertisedRoom.close();
        advertisedRoom = null;
        if (room != null) {
            if (room.announceClosure()) {
                if (closingRoom != null) closingRoom.close();
                Room closing = room;
                closingRoom = closing;
                handler.postDelayed(() -> {
                    closing.close();
                    if (closingRoom == closing) closingRoom = null;
                }, 8000);
            } else room.close();
        }
        if (host != null && token != null) {
            String address = host, ticket = token;
            network.submit(() -> {
                try {
                    Room.exchange(address, new JSONObject().put("protocol", Room.PROTOCOL)
                            .put("token", ticket).put("action", "leave"));
                } catch (IOException | JSONException ignored) {
                    // Leaving remains available if the room is unreachable.
                }
            });
        }
        room = null;
        savedSoloKey = "";
        host = token = null;
        state = null;
        stopConfirmation = null;
        pendingCommand = null;
        submittingMove = false;
        selected = -1;
        latestPlaced = -1;
        latestDrawn = -1;
        revealDrawn = false;
        busy = disconnected = false;
        rendered = "";
        handScroll = null;
        showMenu();
    }

    private void requestLeave() {
        if (state != null && state.has("standings")) {
            leave();
            return;
        }
        if (room != null && state != null && !state.optBoolean("online")) {
            boolean saved = !state.optBoolean("lobby");
            leave();
            if (saved && playPreferences().contains("soloSave")) toast("单机进度已保存");
            return;
        }
        boolean closing = room != null;
        String title = closing ? "关闭房间" : "离开房间";
        confirm(title, closing ? "关闭后，本房间的其他玩家将断开连接。"
                : "离开后，这场牌局的原座位将不再保留。", "取消", title, this::leave);
    }

    private interface DialogAction {
        void run(Dialog dialog);
    }

    private void confirm(String title, String message, String cancel, String action, Runnable commit) {
        showGameDialog(gameDialog(title, message, null, cancel, null, action, dialog -> {
            dialog.dismiss();
            commit.run();
        }));
    }

    private Dialog gameDialog(String title, String message, View body, String secondary,
                              Runnable alternate, String primary, DialogAction action) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        float density = getResources().getDisplayMetrics().density;
        LinearLayout surface = new LinearLayout(this);
        surface.setOrientation(LinearLayout.VERTICAL);
        surface.setPadding(dp(16), dp(16), dp(16), dp(15));
        surface.setBackground(LobbyArt.matchFelt(density, false));
        surface.setFocusableInTouchMode(true);

        TextView heading = label(surface, title, 22, INK);
        heading.setTypeface(Typeface.create("serif", Typeface.BOLD));
        styleDialogHeading(heading, 48);

        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(-1, 0, 1);
        contentParams.topMargin = dp(12);
        surface.addView(scroll, contentParams);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(3), 0, dp(3), dp(5));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        if (message != null) {
            TextView note = label(content, message, 15, INK);
            note.setLineSpacing(dp(3), 1f);
        }
        if (body != null) content.addView(body, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = row(surface);
        actions.setPadding(0, dp(10), 0, 0);
        if (secondary != null) matchAction(actions, secondary, false, () -> {
            dialog.dismiss();
            if (alternate != null) alternate.run();
        });
        matchAction(actions, primary, secondary != null, () -> {
            if (action == null) dialog.dismiss();
            else action.run(dialog);
        });

        FrameLayout holder = new FrameLayout(this);
        holder.setPadding(0, dp(16), 0, dp(16));
        holder.addView(surface, new FrameLayout.LayoutParams(-1, -2));
        dialog.setContentView(holder);
        surface.requestFocus();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.67f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        return dialog;
    }

    private void styleDialogHeading(TextView title, int minHeight) {
        float density = getResources().getDisplayMetrics().density;
        title.setGravity(Gravity.CENTER);
        title.setPadding(dp(32), dp(7), dp(32), dp(7));
        title.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        title.setMinimumHeight(dp(minHeight));
        float textWidth = Layout.getDesiredWidth(title.getText(), title.getPaint()) / density;
        title.setBackground(LobbyArt.heading(density, textWidth));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
    }

    private void showGameDialog(Dialog dialog) {
        dialog.show();
        dialog.getWindow().setLayout(Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(32)), -2);
    }

    private EditText dialogInput(String hint) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(16);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(panel(0xff0b1915, 0xff10271f, GOLD_DIM, 8));
        return input;
    }

    private void showMenu() {
        rulesVisible = false;
        float density = getResources().getDisplayMetrics().density;
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        immersive = true;
        applySystemBars();
        FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackground(panel(TABLE, LobbyArt.BLACK, Color.TRANSPARENT, 0));
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        backdrop.addView(layout, new FrameLayout.LayoutParams(-1, -1));
        if (Build.VERSION.SDK_INT >= 28) {
            backdrop.setOnApplyWindowInsetsListener((view, insets) -> {
                DisplayCutout cutout = insets.getDisplayCutout();
                layout.setPadding(cutout == null ? 0 : cutout.getSafeInsetLeft(), 0,
                        cutout == null ? 0 : cutout.getSafeInsetRight(),
                        cutout == null ? 0 : cutout.getSafeInsetBottom());
                return insets;
            });
        }
        setContentView(backdrop);
        if (menuIllustration != null) {
            FrameLayout titleArt = new FrameLayout(this);
            titleArt.setContentDescription("贴7");
            titleArt.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            titleArt.addView(new LobbyMotion(this), new FrameLayout.LayoutParams(-1, -1));
            layout.addView(titleArt, landscape
                    ? new LinearLayout.LayoutParams(0, -1, 1)
                    : new LinearLayout.LayoutParams(-1, 0, 1));
            if (landscape) titleArt.setBackground(LobbyArt.illustration(density, menuIllustration));
        } else {
            label(layout, "贴7", 30, GOLD);
        }

        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setGravity(Gravity.CENTER_VERTICAL);
        menu.setPadding(dp(13), 0, dp(13), landscape ? 0 : dp(6));
        LinearLayout.LayoutParams menuParams = landscape ? new LinearLayout.LayoutParams(0, -1, 1.1f)
                : new LinearLayout.LayoutParams(-1, -2);
        menuParams.setMargins(dp(11), 0, dp(11), landscape ? 0 : dp(12));
        layout.addView(menu, menuParams);
        if (menuIllustration != null && !landscape) {
            menu.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (top != oldTop || right != oldRight) {
                    backdrop.setBackground(LobbyArt.backdrop(density, menuIllustration, top / density));
                }
            });
        }
        TextView seatsTitle = label(menu, "桌人数", 19, GOLD);
        seatsTitle.setGravity(Gravity.CENTER);
        seatsTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        seatsTitle.setBackground(LobbyArt.heading(density));
        seatsTitle.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(landscape ? 32 : 37)));
        LinearLayout choices = row(menu);
        for (int i = 2; i <= 6; i++) {
            final int seats = i;
            Button choice = button(choices, String.valueOf(i), i == count, () -> {
                count = seats;
                showMenu();
            });
            choice.setSelected(i == count);
            choice.setContentDescription(i + " 人" + (i == count ? "，已选" : ""));
            choice.setBackground(menuRipple(LobbyArt.seat(density, i == count)));
            LobbyMotion.addPressFeedback(choice);
            choice.setTypeface(Typeface.create("serif", Typeface.BOLD));
            choice.setTextSize(19);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
            params.setMargins(dp(3), dp(2), dp(3), dp(landscape ? 3 : 6));
            choice.setLayoutParams(params);
            choice.setPadding(0, 0, 0, dp(5));
        }
        boolean hasSave = playPreferences().contains("soloSave");
        if (hasSave) {
            LinearLayout solo = row(menu);
            Button resume = lobbyButton(solo, "继续上局", LobbyArt.Symbol.CARDS, true, this::restoreSolo);
            Button fresh = lobbyButton(solo, "新开单机", LobbyArt.Symbol.CARDS, false, this::confirmNewSolo);
            sizeHomeAction(resume, 1.25f, 54);
            sizeHomeAction(fresh, 1, 54);
        } else {
            lobbyButton(menu, "单机开局", LobbyArt.Symbol.CARDS, true, this::startSolo);
        }
        lobbyButton(menu, "创建局域网房间", LobbyArt.Symbol.HOST, false, () -> create(true));
        lobbyButton(menu, "加入局域网房间", LobbyArt.Symbol.JOIN, false, this::showJoin);
        LinearLayout tools = row(menu);
        Button rules = lobbyButton(tools, "玩法规则", LobbyArt.Symbol.CARDS, false, this::showRules);
        Button settings = lobbyButton(tools, "设置", LobbyArt.Symbol.EDIT, false, this::showSettings);
        Button history = lobbyButton(tools, "战绩", LobbyArt.Symbol.CARDS, false, this::showSavedResults);
        for (Button control : new Button[]{rules, settings, history}) sizeHomeAction(control, 1, 48);
        LinearLayout profileLine = row(menu);
        profileLine.setGravity(Gravity.CENTER_VERTICAL);
        profileLine.setBackground(LobbyArt.profile(density));
        profileLine.setPadding(dp(17), dp(3), dp(15), dp(3));
        LinearLayout.LayoutParams profileParams = new LinearLayout.LayoutParams(-1, dp(52));
        profileParams.setMargins(0, dp(3), 0, 0);
        profileLine.setLayoutParams(profileParams);
        profileLine.addView(avatarView(avatar, photo, null), new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView identity = label(profileLine, nickname, 14, INK);
        identity.setPadding(dp(8), 0, dp(6), 0);
        identity.setSingleLine(true);
        identity.setEllipsize(TextUtils.TruncateAt.END);
        identity.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        Button edit = button(profileLine, "编辑资料", false, this::editProfile);
        edit.setTextColor(GOLD);
        edit.setTextSize(13);
        edit.setPadding(dp(4), 0, dp(2), 0);
        edit.setCompoundDrawablePadding(dp(5));
        edit.setCompoundDrawablesRelative(lobbyIcon(LobbyArt.Symbol.EDIT, 14), null, null, null);
        edit.setBackground(new RippleDrawable(ColorStateList.valueOf(0x35f2d9a5), null,
                panel(0xffffffff, 0xffffffff, Color.TRANSPARENT, 6)));
    }

    private void showRules() {
        practice = null;
        endgame = null;
        rulesVisible = true;
        page();
        LinearLayout bar = row(content);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label(bar, "玩法规则", 24, GOLD);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        button(bar, "返回首页", false, this::showMenu);
        button(content, "动手练习 · 4 关", true, () -> startPractice(0));
        button(content, "离线残局 · 6 题", false, this::showChallenges);
        button(content, "输入开局码", false, this::showDealCodeEntry);

        ruleSection("开局与回合", "2～6 人使用一副含大小王的牌，每人先拿 6 张。第一局由房主先手，后续由上一局手牌分最低者先手。并列最低时，从上一局首家的下家起顺时针选；牌黄时，先手顺延一位。\n\n回合开始可贴一张、摸一张或叫停。贴出的非 7 可立即被顶。无人顶时，轮到下家。摸完后可从手里选一张 7 开列，贴完就交给下家，也可弃一张非 7 的牌。");
        LinearLayout attachment = ruleSection("贴牌", "7 只能贴，不能弃。贴出手里的 7 会开启该花色的牌列。开列后可接任一端的同花色相邻点数。每回合贴一张。刚贴的非 7 被顶时会从牌列移走。");
        LinearLayout example = row(attachment);
        example.setGravity(Gravity.CENTER_VERTICAL);
        for (int id = 19; id <= 22; id++) card(example, id, false, false, id == 22);
        label(attachment, "桌上有 ♥7～♥10 时，下一位可以接 ♥6 或 ♥J。", 13, MUTED);
        ruleSection("顶刚贴的牌", "非 7 只在刚贴出时能被顶。先贴 6、再贴 5 时，这次只能顶 5。用两张同点数牌顶，桌上那张和两张顶牌一起弃掉，由贴牌的人获得补摸机会。第三位玩家再出第四张时，改由打两张的人补摸。");
        ruleSection("顶牌与补摸", "A 弃一张 9 后，B 可用两张同点数牌顶 A。没有第四张时，A 获得补摸机会；有人出第四张则改由 B 获得机会。顶牌用掉的牌都离手。获得机会的人可直接贴一张结束回合、叫停或补摸一张。补摸后也可选择贴手里的一张 7，或者弃一张非 7 的牌。新弃出的牌还能再被顶。");
        ruleSection("手牌怎么算分", "A 算 1 分，2～10 按牌面计分，7 例外，算 25 分。J、Q、K 分别算 11、12、13 分。大小王各 30 分。同点数四张合计 0 分，大小王同时在手也合计 0 分。");
        ruleSection("叫停与结算", "累计点数从 0 开始。叫停者是唯一最低分才赢。如果有人手牌分低于或等于叫停者，叫停者向这些对手每人赔 12 点。\n\n叫停成功时，双人局的对手赔 1 点。三至六人局中，并列最高的对手各赔与对手人数相同的点数，并列最低的各赔 1 点。中间档赔 1 点加上手牌分比该对手低的对手人数。所有对手同分时，统一按最高档赔。");
        ruleSection("叫停成功举例", "以下按对手手牌分从高到低列出赔付。\n双人局　12 → 1 点\n三人局　12、8 → 2、1 点\n四人局　12、12、8 → 3、3、1 点\n五人局　15、12、12、8 → 4、2、2、1 点\n六人局　18、18、12、8、8 → 5、5、3、1、1 点");
        ruleSection("牌黄", "摸到最后一张牌时立即结束本局，无人获胜，累计点数不变。");
    }

    private void showChallenges() {
        endgame = null;
        rulesVisible = true;
        page();
        button(content, "返回规则", false, this::showRules);
        LinearLayout list = ruleSection("离线残局", "选一道题，试试不同的出牌决定。");
        for (Endgame item : Endgame.values()) {
            button(list, item.title, false, () -> startChallenge(item));
        }
    }

    private void startChallenge(Endgame item) {
        endgame = item;
        challenge = item.setup();
        showChallenge("");
    }

    private void showChallenge(String feedback) {
        page();
        button(content, "返回残局列表", false, this::showChallenges);
        LinearLayout section = ruleSection(endgame.title, endgame.prompt);
        if (!feedback.isEmpty()) {
            label(section, feedback, 15, GOLD);
            button(section, "再试一次", true, () -> startChallenge(endgame));
            return;
        }
        if (challenge.low[1] > 0) {
            LinearLayout board = row(section);
            for (int r = challenge.low[1]; r <= challenge.high[1]; r++) card(board, 12 + r, false, false, true);
        }
        LinearLayout hand = row(section);
        for (int id : challenge.hands.get(challenge.player)) {
            TextView tile = card(hand, id, true, false, false);
            if (endgame == Endgame.OPEN || endgame == Endgame.EDGE || endgame == Endgame.LAST) {
                tile.setOnClickListener(view -> tryChallenge("place", id));
            }
        }
        switch (endgame) {
            case PAIR:
            case FOURTH:
                card(row(section), challenge.discarded, false, false, true);
                button(section, endgame == Endgame.PAIR ? "两张顶牌" : "出第四张", true,
                        () -> tryChallenge(endgame == Endgame.PAIR ? "pair" : "fourth", -1));
                button(section, "跳过", false, () -> tryChallenge("pass", -1));
                break;
            case TIE:
                button(section, "叫停", false, () -> tryChallenge("stop", -1));
                button(section, "摸牌", true, () -> tryChallenge("draw", -1));
                break;
            default:
                button(section, "摸牌", false, () -> tryChallenge("draw", -1));
        }
    }

    private void tryChallenge(String action, int card) {
        boolean accepted = challenge.action(challenge.player, action, card);
        boolean solved = endgame.metGoal(challenge, action, accepted);
        String headline = solved ? "目标达成。" : accepted && challenge.phase == Game.Phase.OVER
                ? challenge.result + "。" : "这一步没有达成目标。";
        showChallenge(headline + endgame.explanation);
    }

    private void showDealCodeEntry() {
        EditText input = dialogInput("F1-人数-开局码");
        showGameDialog(gameDialog("输入开局码", "用同一副初始手牌和牌堆开始单机。发牌后会替换旧单机存档。",
                input, "取消", null, "准备开局", dialog -> {
            String code = input.getText().toString().trim().toUpperCase(java.util.Locale.ROOT);
            if (!code.matches("F1-[2-6]-[0-9A-F]{1,16}")) {
                input.setError("请输入完整的 F1 开局码");
                return;
            }
            try {
                long seed = Long.parseLong(code.substring(5), 16);
                count = code.charAt(3) - '0';
                dialog.dismiss();
                create(false, seed);
            } catch (NumberFormatException error) {
                input.setError("开局码无效");
            }
        }));
    }

    private void startPractice(int index) {
        lesson = index;
        practiceStep = 0;
        practice = new Game(new int[3], new String[]{"你", "小樱", "小月"});
        practice.deck.clear();
        practice.deck.add(0);
        practice.deck.add(1);
        for (java.util.List<Integer> hand : practice.hands) hand.clear();
        practice.phase = index == 2 ? Game.Phase.PLAY : Game.Phase.READY;
        if (index == 0) {
            practice.hands.get(0).add(19);
            practice.hands.get(0).add(18);
        } else if (index == 1) {
            practice.low[1] = practice.high[1] = 7;
            practice.hands.get(0).add(18);
            practice.hands.get(0).add(20);
            practice.hands.get(0).add(21);
        } else if (index == 2) {
            practice.hands.get(0).add(8);
            practice.hands.get(1).add(21);
            practice.hands.get(1).add(34);
            practice.hands.get(2).add(47);
            practice.action(0, "discard", 8);
        } else {
            practice.hands.get(0).add(4);
            practice.hands.get(0).add(12);
            practice.hands.get(1).add(17);
            practice.hands.get(1).add(25);
            practice.hands.get(2).add(32);
        }
        showPractice("");
    }

    private void startSolo() {
        if (busy) return;
        SharedPreferences profile = getSharedPreferences("profile", MODE_PRIVATE);
        if (profile.getBoolean("introOffered", false)) {
            create(false);
            return;
        }
        showGameDialog(gameDialog("先练一手？", "不限时练习开 7、直接贴牌、顶牌补摸和叫停。",
                null, "直接开局", () -> {
                    profile.edit().putBoolean("introOffered", true).apply();
                    create(false);
                }, "先练一手", dialog -> {
                    dialog.dismiss();
                    profile.edit().putBoolean("introOffered", true).apply();
                    rulesVisible = true;
                    startPractice(0);
                }));
    }

    private void showPractice(String feedback) {
        page();
        button(content, "返回规则", false, this::showRules);
        String[] titles = {"用 7 开列", "贴牌后交给下家", "顶牌与补摸", "选择是否叫停"};
        String hint;
        if (lesson == 0) hint = practiceStep == 0 ? "选一张牌开启红桃牌列。" : "红桃 7 已开列，回合立即交给下家。";
        else if (lesson == 1) {
            hint = practiceStep == 0 ? "桌上已有红桃 7。摸牌前，直接选一张同花色的相邻牌贴上。"
                    : "贴牌成功，没有摸牌，回合已交给小樱。";
        } else if (lesson == 2) {
            switch (practiceStep) {
                case 0: hint = "你弃了黑桃 9。以小樱的身份，用两张 9 顶牌。"; break;
                case 1: hint = "现在切到小月。她手里有第四张 9，会由谁补摸？选一个动作看看。"; break;
                default: hint = feedback;
            }
        } else {
            hint = practiceStep == 0 ? "你和小樱都是 18 分，小月是 25 分。现在叫停会赢吗？" : feedback;
        }
        LinearLayout section = ruleSection("练习 " + (lesson + 1) + " / 4 · " + titles[lesson], hint);
        boolean complete = practiceStep >= (lesson == 2 ? 2 : 1);
        if (lesson < 2) {
            LinearLayout board = row(section);
            for (int r = practice.low[1]; r > 0 && r <= practice.high[1]; r++) {
                card(board, 12 + r, false, false, true);
            }
            if (!complete) {
                LinearLayout choices = row(section);
                for (int id : practice.hands.get(0)) {
                    card(choices, id, true, false, false);
                    View tile = choices.getChildAt(choices.getChildCount() - 1);
                    tile.setOnClickListener(v -> practiceMove("place", id));
                }
            }
        } else if (lesson == 2 && !complete) {
            LinearLayout cards = row(section);
            card(cards, practice.discarded, true, false, true);
            for (int id : practice.hands.get(practice.player)) card(cards, id, true, false, false);
            if (practiceStep == 0) button(section, "两张顶牌", true, () -> practiceMove("pair", -1));
            else {
                button(section, "出第四张", true, () -> practiceMove("fourth", -1));
                button(section, "跳过", false, () -> practiceMove("pass", -1));
            }
        } else if (!complete) {
            button(section, "叫停", false, () -> practiceMove("stop", -1));
            button(section, "继续摸牌", true, () -> practiceMove("draw", -1));
        }
        if (!feedback.isEmpty() && !complete) label(section, feedback, 15, GOLD);
        if (complete) {
            button(section, "再练一次", false, () -> startPractice(lesson));
            if (lesson < 3) button(section, "下一关", true, () -> startPractice(lesson + 1));
            else button(section, "开始单机", true, () -> {
                practice = null;
                rulesVisible = false;
                create(false);
            });
        }
    }

    private void practiceMove(String action, int card) {
        int actor = practice.player;
        if (!practice.action(practice.player, action, card)) {
            showPractice(lesson == 0 ? "先用红桃 7 开列。" : "现在可以接红桃 6 或红桃 8。");
            return;
        }
        practiceStep++;
        if (lesson == 3) {
            showPractice(action.equals("stop") ? "叫停失败。小樱和你同分，你要赔给她 12 点。"
                    : "你选择继续。叫停要手牌分全场唯一最低，同分也会赔点。");
            return;
        }
        showPractice(lesson == 2 && practiceStep == 2
                ? practice.names[practice.player] + " 获得补摸机会，可贴牌、叫停或补摸。补摸后，可贴手里的一张 7 或弃一张非 7 的牌。" : "");
        if (action.equals("pair") || action.equals("fourth")) {
            showClaimEffect(practice.names[actor], action, practice.discarded, SystemClock.uptimeMillis());
        }
    }

    private LinearLayout ruleSection(String title, String copy) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(dp(16), dp(10), dp(16), dp(12));
        section.setBackground(panel(0xff20372c, 0xff10231b, GOLD_DIM, 12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(10);
        content.addView(section, params);
        label(section, title, 18, GOLD).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label(section, copy, 15, INK).setLineSpacing(dp(3), 1f);
        return section;
    }

    private RippleDrawable menuRipple(Drawable artwork) {
        return new RippleDrawable(ColorStateList.valueOf(0x3fffe4b3), artwork, null);
    }

    private Drawable lobbyIcon(LobbyArt.Symbol symbol, int size) {
        Drawable icon = LobbyArt.icon(getResources().getDisplayMetrics().density, symbol);
        icon.setBounds(0, 0, dp(size), dp(size));
        return icon;
    }

    private Button lobbyButton(LinearLayout parent, String title, LobbyArt.Symbol symbol, boolean primary, Runnable click) {
        Button control = button(parent, title, primary, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(primary ? 54 : 48));
        params.setMargins(0, dp(3), 0, dp(3));
        control.setLayoutParams(params);
        control.setTextSize(primary ? 18 : 15);
        control.setPadding(dp(14), 0, dp(24), 0);
        control.setCompoundDrawablePadding(dp(9));
        control.setCompoundDrawablesRelative(lobbyIcon(symbol, primary ? 23 : 20), null, null, null);
        control.setBackground(menuRipple(LobbyArt.button(getResources().getDisplayMetrics().density, primary)));
        LobbyMotion.addPressFeedback(control);
        return control;
    }

    private ImageView avatarView(int choice, String thumbnail, String description) {
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(panel(TABLE, TABLE, GOLD, 32));
        image.setClipToOutline(true);
        image.setContentDescription(description);
        displayAvatar(image, choice, thumbnail);
        return image;
    }

    private void displayAvatar(ImageView image, int choice, String thumbnail) {
        if (choice == Room.CUSTOM_AVATAR && !thumbnail.isEmpty()) {
            Bitmap bitmap = avatarCache.get(thumbnail);
            if (bitmap == null) {
                bitmap = AvatarPhoto.decodeThumbnail(thumbnail);
                if (bitmap != null) avatarCache.put(thumbnail, bitmap);
            }
            if (bitmap != null) {
                image.setImageBitmap(bitmap);
                return;
            }
        }
        int preset = choice >= 0 && choice < portraits.length ? choice : 0;
        image.setImageBitmap(portraits[preset]);
    }

    private void editProfile() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView body = new ScrollView(this);
        body.setVerticalScrollBarEnabled(false);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(17), dp(14), dp(17), dp(12));
        form.setBackground(panel(0xff352224, 0xff14191a, GOLD_DIM, 18));
        form.setFocusableInTouchMode(true);
        body.addView(form);
        dialog.setContentView(body);

        TextView title = label(form, "编辑资料", 21, GOLD);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        styleDialogHeading(title, 38);

        label(form, "昵称", 13, MUTED);
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(Room.NAME_LIMIT * 2)});
        input.setHint("昵称，最多 12 个字符");
        input.setText(nickname);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(16);
        input.setPadding(dp(11), 0, dp(11), 0);
        input.setBackground(panel(0xff161516, 0xff171c1b, GOLD_DIM, 7));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, dp(45));
        inputParams.bottomMargin = dp(8);
        form.addView(input, inputParams);
        label(form, "选择头像", 15, INK);
        LinearLayout choices = row(form);
        int[] picked = {avatar};
        String[] pickedPhoto = {photo};
        ImageView preview = avatarView(Room.CUSTOM_AVATAR, photo, null);
        FrameLayout customChoice = avatarOption(preview, "自定义头像预览");
        customChoice.setVisibility(photo.isEmpty() ? View.GONE : View.VISIBLE);
        Runnable refreshSelection = () -> {
            for (int index = 0; index < choices.getChildCount(); index++) {
                choices.getChildAt(index).setSelected(index == picked[0]);
            }
            customChoice.setSelected(picked[0] == Room.CUSTOM_AVATAR);
        };
        for (int i = 0; i < Room.AVATARS; i++) {
            int choice = i;
            FrameLayout cell = avatarOption(avatarView(i, "", null), "头像 " + (choice + 1));
            choices.addView(cell, new LinearLayout.LayoutParams(0, dp(57), 1));
            cell.setOnClickListener(view -> {
                picked[0] = choice;
                refreshSelection.run();
            });
        }
        refreshSelection.run();
        LinearLayout custom = row(form);
        custom.setGravity(Gravity.CENTER_VERTICAL);
        custom.addView(customChoice, new LinearLayout.LayoutParams(dp(55), dp(57)));
        ValueCallback<String> usePhoto = value -> {
            pickedPhoto[0] = value;
            picked[0] = Room.CUSTOM_AVATAR;
            displayAvatar(preview, Room.CUSTOM_AVATAR, value);
            customChoice.setVisibility(View.VISIBLE);
            refreshSelection.run();
        };
        customChoice.setOnClickListener(view -> usePhoto.onReceiveValue(pickedPhoto[0]));
        profileAction(custom, "从相册选择", false, () -> pickPhoto(usePhoto));

        LinearLayout actions = row(form);
        actions.setPadding(0, dp(7), 0, 0);
        profileAction(actions, "取消", false, dialog::dismiss);
        profileAction(actions, "保存", true, () -> {
            nickname = Room.cleanName(input.getText().toString());
            if (nickname.isEmpty()) nickname = defaultNickname;
            avatar = picked[0];
            photo = pickedPhoto[0];
            getSharedPreferences("profile", MODE_PRIVATE).edit()
                    .putString("nickname", nickname).putInt("avatar", avatar).putString("photo", photo).apply();
            dialog.dismiss();
            if (room != null) local("");
            else if (host == null) showMenu();
        });
        dialog.setOnDismissListener(ignored -> photoCallback = null);
        form.requestFocus();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        window.setLayout(Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(32)), -2);
    }

    private FrameLayout avatarOption(ImageView image, String description) {
        FrameLayout target = new FrameLayout(this);
        target.setContentDescription(description);
        target.setFocusable(true);
        FrameLayout rim = new FrameLayout(this);
        rim.setDuplicateParentStateEnabled(true);
        GradientDrawable selected = new GradientDrawable();
        selected.setShape(GradientDrawable.OVAL);
        selected.setColor(Color.TRANSPARENT);
        selected.setStroke(dp(2), GOLD);
        StateListDrawable selection = new StateListDrawable();
        selection.addState(new int[]{android.R.attr.state_selected}, selected);
        selection.addState(new int[]{android.R.attr.state_focused}, selected.getConstantState().newDrawable().mutate());
        selection.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        rim.setBackground(selection);
        rim.addView(image, new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER));
        target.addView(rim, new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER));
        return target;
    }

    private void profileAction(LinearLayout row, String text, boolean primary, Runnable click) {
        Button control = button(row, text, primary, click);
        control.setBackground(menuRipple(panel(primary ? 0xffa52b38 : 0xff312729,
                primary ? 0xff5c1e2b : 0xff201b1e, primary ? GOLD : GOLD_DIM, 9)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        control.setLayoutParams(params);
    }

    private void pickPhoto(ValueCallback<String> callback) {
        if (photoCallback != null) return;
        Intent[] pickers = {
                new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"),
                new Intent(Intent.ACTION_PICK).setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*"),
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        };
        photoCallback = callback;
        for (Intent picker : pickers) {
            try {
                startActivityForResult(picker, PICK_AVATAR);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Try the next picker on devices without this activity.
            }
        }
        photoCallback = null;
        toast("找不到可用的图片选择器");
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        IntentResult scan = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (scan != null) {
            if (room != null || host != null || busy) return;
            String value = scan.getContents();
            if (value != null && value.startsWith(ROOM_QR_PREFIX)) {
                String address = value.substring(ROOM_QR_PREFIX.length());
                if (validAddress(address)) {
                    showManualJoin(address);
                    return;
                }
            }
            if (value != null) toast("请扫描《贴7》的房间二维码");
            showJoin();
            return;
        }
        if (requestCode != PICK_AVATAR || photoCallback == null) return;
        Uri uri = resultCode == RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) {
            photoCallback = null;
            return;
        }
        ValueCallback<String> callback = photoCallback;
        network.submit(() -> {
            String thumbnail;
            try {
                thumbnail = AvatarPhoto.importPhoto(getContentResolver(), uri);
            } catch (IOException | RuntimeException ignored) {
                thumbnail = "";
            }
            String value = thumbnail;
            handler.post(() -> {
                if (photoCallback != callback) return;
                photoCallback = null;
                if (value.isEmpty()) toast("无法读取这张图片，请试试其他照片");
                else callback.onReceiveValue(value);
            });
        });
    }

    private void menuButton(LinearLayout parent, String title, boolean primary, Runnable click) {
        Button control = button(parent, title, primary, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(50));
        params.setMargins(0, dp(4), 0, dp(4));
        control.setLayoutParams(params);
        control.setTextSize(17);
    }

    private void showJoin() {
        if (busy || roomBrowser != null) return;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView status = label(body, "正在查找同一 Wi-Fi 下的房间…", 14, MUTED);
        LinearLayout shortcuts = row(body);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list, new LinearLayout.LayoutParams(-1, -2));
        Dialog dialog = gameDialog("附近房间", null, body, "取消", null, "手填 IP", popup -> {
            popup.dismiss();
            showManualJoin(playPreferences().getString("lastRoomAddress", ""));
        });
        matchAction(shortcuts, "扫码加入", false, () -> scanRoomInvite(dialog));
        NearbyRooms browser = new NearbyRooms(this);
        roomBrowser = browser;
        dialog.setOnDismissListener(d -> {
            browser.close();
            if (roomBrowser == browser) roomBrowser = null;
        });
        showGameDialog(dialog);
        long openedAt = SystemClock.uptimeMillis();
        browser.browse(rooms -> {
            if (!dialog.isShowing()) return;
            list.removeAllViews();
            status.setText(!rooms.isEmpty() ? "选择要加入的房间"
                    : SystemClock.uptimeMillis() - openedAt < 2500
                    ? "正在查找同一 Wi-Fi 下的房间…" : "暂未找到房间，可手填房主 IP");
            for (String address : rooms.keySet()) {
                JSONObject info = rooms.get(address);
                int joined = info.optInt("joined"), capacity = info.optInt("capacity");
                boolean started = info.optBoolean("started");
                boolean full = joined >= capacity;
                String stage = started ? "已开局" : full ? "已满" : "待开局";
                Button entry = button(list, info.optString("name") + " · " + joined + "/" + capacity + " · " + stage,
                        !started && !full, () -> joinAddress(address, dialog));
                entry.setEnabled(!started && !full);
                entry.setBackground(menuRipple(LobbyArt.roomPlate(getResources().getDisplayMetrics().density, false)));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(50));
                params.topMargin = dp(6);
                entry.setLayoutParams(params);
                if (!entry.isEnabled()) entry.setAlpha(.65f);
            }
        }, () -> status.setText("附近房间暂不可用，可手填房主 IP"));
    }

    private void scanRoomInvite(Dialog dialog) {
        dialog.dismiss();
        new IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setPrompt("对准房主的《贴7》房间二维码")
                .setBeepEnabled(false).setOrientationLocked(false).initiateScan();
    }

    private void showManualJoin(String address) {
        if (busy) return;
        EditText input = dialogInput("房主的 IPv4 地址");
        input.setInputType(InputType.TYPE_CLASS_PHONE);
        input.setText(address);
        input.setSelection(input.length());
        showGameDialog(gameDialog("加入局域网房间", null, input, "取消", null, "加入房间", dialog -> {
            String entered = input.getText().toString().trim();
            if (!validAddress(entered)) {
                input.setError("请输入房主的 IPv4 地址");
                return;
            }
            joinAddress(entered, dialog);
        }));
    }

    private void joinAddress(String address, Dialog dialog) {
        if (busy) return;
        dialog.dismiss();
        beginJoin(address, UUID.randomUUID().toString());
    }

    private void beginJoin(String address, String ticket) {
        if (busy || room != null || host != null) return;
        playPreferences().edit().putString("lastRoomAddress", address).apply();
        host = address;
        token = ticket;
        toast("正在连接房主…");
        remote(true, "");
    }

    private void showJoinFailure(String address, String ticket, JSONObject reply) {
        String message = reply == null
                ? "无法连接 " + address + "。请确认房间仍开着，且两部手机连接同一 Wi-Fi 或热点。"
                : reply.optString("error", "请与房主使用同一版本");
        boolean rejected = reply != null;
        showGameDialog(gameDialog(rejected ? "无法加入房间" : "连接失败", message, null,
                "修改 IP", () -> showManualJoin(address), "重试", dialog -> {
                    dialog.dismiss();
                    beginJoin(address, ticket);
                }));
    }

    private boolean validAddress(String address) {
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("[0-9]{1,3}") || Integer.parseInt(part) > 255) return false;
        }
        return true;
    }

    private void create(boolean online) {
        create(online, null);
    }

    private void create(boolean online, Long seed) {
        if (busy) return;
        try {
            if (online && closingRoom != null) {
                closingRoom.close();
                closingRoom = null;
            }
            room = new Room(count, online, fastComputers());
            if (seed != null) room.setDealSeed(seed);
            savedSoloKey = "";
            local("");
            if (online) {
                advertisedRoom = new NearbyRooms(this);
                advertisedRoom.advertise();
            }
        } catch (Exception error) {
            toast("无法创建房间：" + error.getMessage());
        }
    }

    private SharedPreferences playPreferences() {
        return getSharedPreferences("play", MODE_PRIVATE);
    }

    private void saveSolo() {
        if (room == null || state == null || state.optBoolean("online") || state.optBoolean("lobby")) return;
        try {
            JSONObject save = room.soloSave();
            if (save == null) playPreferences().edit().remove("soloSave").apply();
            else playPreferences().edit().putString("soloSave", save.toString()).apply();
        } catch (JSONException error) {
            toast("无法保存单机牌局");
        }
    }

    private void confirmNewSolo() {
        confirm("新开单机", "新一局发牌后会替换上次的单机存档。", "取消", "确认新开", this::startSolo);
    }

    private void restoreSolo() {
        if (busy || room != null || host != null) return;
        try {
            room = Room.restoreSolo(new JSONObject(playPreferences().getString("soloSave", "")));
            savedSoloKey = "";
            local("");
        } catch (IOException | JSONException | IllegalArgumentException error) {
            playPreferences().edit().remove("soloSave").apply();
            showMenu();
            toast("单机存档无法读取");
        }
    }

    private boolean fastComputers() {
        return getSharedPreferences("profile", MODE_PRIVATE).getBoolean("fastComputers", false);
    }

    private void sizeHomeAction(Button control, float weight, int height) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(height), weight);
        params.setMargins(dp(2), dp(3), dp(2), dp(3));
        control.setLayoutParams(params);
        control.setPadding(dp(8), 0, dp(8), 0);
        control.setCompoundDrawables(null, null, null, null);
        control.setTextSize(14);
        control.setBackground(menuRipple(LobbyArt.roomPlate(getResources().getDisplayMetrics().density, control.getText().equals("继续上局"))));
    }

    private void showSettings() {
        LinearLayout settings = new LinearLayout(this);
        settings.setOrientation(LinearLayout.VERTICAL);
        label(settings, "人机节奏", 15, GOLD);
        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        settings.addView(modes);
        RadioButton standard = paceChoice(modes, "标准");
        RadioButton fast = paceChoice(modes, "快速");
        modes.check(fastComputers() ? fast.getId() : standard.getId());
        modes.setOnCheckedChangeListener((group, selected) -> getSharedPreferences("profile", MODE_PRIVATE)
                .edit().putBoolean("fastComputers", selected == fast.getId()).apply());
        TextView hint = label(settings, "应用到之后创建的房间和单机牌局。", 12, MUTED);
        hint.setPadding(0, dp(8), 0, dp(12));
        label(settings, "牌桌与反馈", 15, GOLD);
        addFeedbackSwitch(settings, "大牌面", "largeCards", false);
        addFeedbackSwitch(settings, "对局音效", "sound", true);
        addFeedbackSwitch(settings, "轻震动", "haptics", false);
        showGameDialog(gameDialog("设置", null, settings, null, null, "完成", null));
    }

    private RadioButton paceChoice(RadioGroup group, String name) {
        RadioButton choice = new RadioButton(this);
        choice.setId(View.generateViewId());
        choice.setText(name);
        choice.setTextSize(15);
        choice.setTextColor(INK);
        choice.setGravity(Gravity.CENTER);
        choice.setPadding(dp(12), 0, dp(12), 0);
        choice.setButtonDrawable(null);
        choice.setBackground(dialogSelection());
        RadioGroup.LayoutParams params = new RadioGroup.LayoutParams(0, dp(48), 1);
        params.setMargins(dp(2), 0, dp(2), 0);
        group.addView(choice, params);
        return choice;
    }

    private Drawable dialogSelection() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_checked}, panel(0xff762630, 0xff491b23, GOLD, 9));
        states.addState(new int[0], panel(0xff193a30, 0xff0c221a, GOLD_DIM, 9));
        return menuRipple(states);
    }

    private void addFeedbackSwitch(LinearLayout parent, String title, String key, boolean fallback) {
        LinearLayout setting = row(parent);
        setting.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = label(setting, title, 15, INK);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        CheckBox toggle = new CheckBox(this);
        toggle.setButtonDrawable(null);
        toggle.setGravity(Gravity.CENTER);
        toggle.setTextSize(14);
        toggle.setTextColor(INK);
        toggle.setBackground(dialogSelection());
        toggle.setChecked(playPreferences().getBoolean(key, fallback));
        toggle.setText(toggle.isChecked() ? "开" : "关");
        toggle.setContentDescription(title);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            playPreferences().edit().putBoolean(key, checked).apply();
            toggle.setText(checked ? "开" : "关");
        });
        setting.addView(toggle, new LinearLayout.LayoutParams(dp(60), dp(48)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(6);
        setting.setLayoutParams(params);
        name.setOnClickListener(view -> toggle.performClick());
    }

    private void local(String move) {
        try {
            accept(room.host(move, selected, state == null ? 0 : state.optInt("round"),
                    state == null ? -1 : state.optLong("revision", -1), nickname, avatar, photo));
        } catch (JSONException error) {
            toast(error.getMessage());
        }
    }

    private void remote(boolean join, String move) {
        if (busy && (join || move.isEmpty() || state == null || submittingMove || pendingCommand != null)) return;
        JSONObject command = new JSONObject();
        try {
            command.put("protocol", Room.PROTOCOL).put("token", token).put("join", join).put("action", move).put("card", selected)
                    .put("name", nickname).put("avatar", avatar)
                    .put("round", state == null ? 0 : state.optInt("round"))
                    .put("revision", state == null ? -1 : state.optLong("revision", -1));
            if (avatar == Room.CUSTOM_AVATAR && (state == null || state.optBoolean("lobby")
                    || state.optString("phase").equals("OVER"))) command.put("photo", photo);
        } catch (JSONException error) {
            toast(error.getMessage());
            return;
        }
        if (busy) {
            pendingCommand = command;
            submissionStatus("提交中…");
            return;
        }
        sendRemote(join, command);
    }

    private void sendRemote(boolean join, JSONObject command) {
        String move = command.optString("action");
        busy = true;
        submittingMove = !join && !move.isEmpty();
        if (submittingMove) submissionStatus("提交中…");
        int requestSession = session;
        String address = host;
        network.submit(() -> {
            JSONObject response;
            try {
                response = Room.exchange(address, command);
            } catch (Exception error) {
                response = null;
            }
            JSONObject reply = response;
            handler.post(() -> {
                if (session != requestSession) return;
                busy = false;
                submittingMove = false;
                if (reply != null && !reply.has("error") && reply.optInt("protocol") == Room.PROTOCOL) {
                    boolean recovered = disconnected;
                    disconnected = false;
                    if (recovered) rendered = "";
                    accept(reply);
                    if (!move.isEmpty() && phaseStatus != null && phaseStatus.getText().toString().equals("提交中…")) refresh();
                    if (recovered) toast("已回到原座位");
                } else if (!join && reply != null && reply.optBoolean("seatLost")) {
                    String message = reply.optString("error");
                    host = token = null;
                    leave();
                    toast(message);
                    return;
                } else if (join) {
                    String ticket = command.optString("token");
                    host = token = null;
                    if (foreground) showJoinFailure(address, ticket, reply);
                    else toast(reply == null ? "连接失败，请检查 IP 和 Wi-Fi" : reply.optString("error", "无法加入房间"));
                } else if (!move.isEmpty()) {
                    submissionStatus(reply == null ? "连接中断，正在重连" : reply.optString("error"));
                }
                if (!join && reply == null && !disconnected) {
                    disconnected = true;
                    selected = -1;
                    pendingCommand = null;
                    refresh();
                }
                if (pendingCommand != null && foreground && !disconnected && state != null) {
                    JSONObject pending = pendingCommand;
                    pendingCommand = null;
                    if (state.optInt("round") == pending.optInt("round")
                            && state.optLong("revision", -1) == pending.optLong("revision", -1)) {
                        sendRemote(false, pending);
                    } else submissionStatus("牌局已更新，请重新选择");
                }
            });
        });
    }

    private void submissionStatus(String message) {
        if (phaseStatus == null) {
            if (!message.equals("提交中…")) toast(message);
            return;
        }
        TextView status = phaseStatus;
        status.setText(message);
        if (!message.equals("提交中…")) handler.postDelayed(() -> {
            if (phaseStatus == status && !submittingMove && pendingCommand == null) refresh();
        }, 1800);
    }

    private void accept(JSONObject update) {
        turnSeconds = update.optInt("turnSeconds", -1);
        update.remove("turnSeconds");
        voteSeconds = update.optInt("voteSeconds", -1);
        update.remove("voteSeconds");
        String undoResult = update.optString("undoResult");
        boolean newUndoResult = state != null && !undoResult.isEmpty()
                && (!undoResult.equals(state.optString("undoResult"))
                || state.optInt("undoRemaining") != update.optInt("undoRemaining"));
        if (newUndoResult) toast(undoResult);
        if (state == null || state.optInt("round") != update.optInt("round")) {
            latestDrawn = -1;
            revealDrawn = false;
            claimEffect = null;
        claimSummary = "";
        claimSummaryUntil = 0;
        claimSummaryRevision = -1;
            latestPlaced = -1;
            animatePlacement = false;
            claimSummary = "";
            claimSummaryUntil = 0;
            claimSummaryRevision = -1;
            handScroll = null;
        } else if (newUndoResult && undoResult.equals("全票通过，已回档")) {
            latestDrawn = -1;
            revealDrawn = false;
            claimEffect = null;
            latestPlaced = -1;
            animatePlacement = false;
            claimSummary = "";
            claimSummaryUntil = 0;
            claimSummaryRevision = -1;
            selected = -1;
        } else if (update.has("board") && state.has("board")) {
            findDrawnCard(update);
            JSONArray history = update.optJSONArray("history");
            rememberClaimSummary(update, history);
            if (history != null) for (int i = history.length() - 1; i >= 0; i--) {
                JSONObject event = history.optJSONObject(i);
                if (event.optLong("moveRevision", -1) <= state.optLong("revision", -1)) break;
                String kind = event.optString("moveKind");
                if (kind.equals("pair") || kind.equals("fourth")) {
                    claimEffect = event;
                    claimStartedAt = SystemClock.uptimeMillis();
                    break;
                }
            }
            JSONArray previous = state.optJSONArray("board"), next = update.optJSONArray("board");
            for (int suit = 0; suit < 4; suit++) {
                JSONArray before = previous.optJSONArray(suit), after = next.optJSONArray(suit);
                if (after.length() <= before.length()) continue;
                latestPlaced = before.length() == 0 || before.optInt(0) != after.optInt(0)
                        ? after.optInt(0) : after.optInt(after.length() - 1);
                animatePlacement = true;
            }
        }
        if (state != null && (state.optInt("round") != update.optInt("round")
                || state.optInt("turn") != update.optInt("turn")
                || isDelegated(state) != isDelegated(update)
                || !state.optString("phase").equals(update.optString("phase"))
                || !state.optString("hand").equals(update.optString("hand")))) selected = -1;
        playEventFeedback(update);
        state = update;
        if (!confirmingStop()) stopConfirmation = null;
        if (state.has("standings")) archiveResult();
        if (room != null && !state.optBoolean("online") && !state.optBoolean("lobby")) {
            String saveKey = state.optInt("round") + "/" + state.optLong("revision") + "/"
                    + state.optJSONArray("members").optJSONObject(0).optBoolean("ready") + "/" + state.has("standings");
            if (!saveKey.equals(savedSoloKey)) {
                savedSoloKey = saveKey;
                saveSolo();
            }
        }
        String key = update.toString() + selected + disconnected;
        if (!key.equals(rendered)) {
            rendered = key;
            refresh();
        }
        updateTurnCountdown();
        updateVoteCountdown();
    }

    private void rememberClaimSummary(JSONObject update, JSONArray history) {
        if (history == null) return;
        long revision = state.optLong("revision", -1);
        for (int i = history.length() - 1; i > 0; i--) {
            JSONObject bonus = history.optJSONObject(i);
            if (bonus.optLong("moveRevision", -1) <= revision) return;
            if (!bonus.optString("moveKind").equals("bonusTurn")) continue;
            JSONObject claim = history.optJSONObject(i - 1);
            String kind = claim.optString("moveKind");
            if (!kind.equals("pair") && !kind.equals("fourth")) return;
            String winner = tableName(update, bonus.optInt("moveSeat"));
            String actor = tableName(update, claim.optInt("moveSeat"));
            String verb = kind.equals("pair") ? "两张顶了" : "出了第四张";
            claimSummary = actor + verb + " " + cardName(claim.optInt("moveCard"))
                    + " · " + winner + "获得补摸机会";
            long until = SystemClock.uptimeMillis() + CLAIM_SUMMARY_MS;
            claimSummaryUntil = until;
            claimSummaryRevision = bonus.optLong("moveRevision");
            handler.postAtTime(() -> {
                if (claimSummaryUntil != until) return;
                if (state != null && !state.optBoolean("lobby") && !state.has("standings")
                        && !state.optString("phase").equals("OVER") && !state.optString("phase").equals("BONUS")) refresh();
            }, until);
            return;
        }
    }

    private String tableName(JSONObject snapshot, int seat) {
        return seat == snapshot.optInt("seat") ? "你"
                : snapshot.optJSONArray("members").optJSONObject(seat).optString("name");
    }

    private void findDrawnCard(JSONObject update) {
        JSONArray before = state.optJSONArray("hand"), after = update.optJSONArray("hand");
        if (before == null || after == null || after.length() != before.length() + 1) return;
        JSONArray events = update.optJSONArray("history");
        if (events == null) return;
        for (int i = events.length() - 1; i >= 0; i--) {
            JSONObject event = events.optJSONObject(i);
            if (event.optLong("moveRevision", -1) <= state.optLong("revision", -1)) return;
            String kind = event.optString("moveKind");
            if (event.optInt("moveSeat") != update.optInt("seat")
                    || (!kind.equals("draw") && !kind.equals("bonusDraw"))) continue;
            for (int j = 0; j < after.length(); j++) {
                int card = after.optInt(j);
                if (containsCard(before, card)) continue;
                latestDrawn = card;
                drawnUntil = SystemClock.uptimeMillis() + 2400;
                revealDrawn = true;
                return;
            }
        }
    }

    private void playEventFeedback(JSONObject update) {
        if (!foreground || state == null || state.optInt("round") != update.optInt("round")) return;
        JSONArray events = update.optJSONArray("history");
        if (events == null) return;
        for (int i = events.length() - 1; i >= 0; i--) {
            JSONObject event = events.optJSONObject(i);
            if (event.optLong("moveRevision", -1) <= state.optLong("revision", -1)) return;
            String kind = event.optString("moveKind");
            boolean notable = kind.equals("pair") || kind.equals("fourth") || kind.equals("stop");
            boolean ownDraw = kind.equals("draw") && event.optInt("moveSeat") == update.optInt("seat");
            if (!notable && !ownDraw) continue;
            if (notable && playPreferences().getBoolean("haptics", false)) {
                getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (playPreferences().getBoolean("sound", true) && audio != null
                    && audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL) {
                try {
                    if (feedbackTone == null) feedbackTone = new ToneGenerator(AudioManager.STREAM_MUSIC, 35);
                    feedbackTone.startTone(kind.equals("fourth") ? ToneGenerator.TONE_PROP_ACK
                            : kind.equals("stop") ? ToneGenerator.TONE_PROP_PROMPT : ToneGenerator.TONE_PROP_BEEP,
                            ownDraw ? 55 : 155);
                } catch (RuntimeException ignored) {
                    // Audio feedback is optional on devices without an available output.
                }
            }
            return;
        }
    }

    private void move(String name) {
        if (disconnected) return;
        stopConfirmation = null;
        if (room != null) local(name);
        else remote(false, name);
    }

    private boolean confirmingStop() {
        return stopConfirmation != null && state != null
                && stopConfirmation.optInt("round") == state.optInt("round")
                && stopConfirmation.optLong("revision") == state.optLong("revision")
                && state.optInt("seat") == state.optInt("turn")
                && state.optInt("undoRequester", -1) < 0
                && !disconnected && !isDelegated(state);
    }

    private boolean isDelegated(JSONObject snapshot) {
        return snapshot.optJSONArray("members").optJSONObject(snapshot.optInt("seat")).optBoolean("delegated");
    }

    private void refresh() {
        if (state == null) return;
        turnCountdown = null;
        turnProgress = null;
        voteCountdown = null;
        phaseStatus = null;
        if (state.has("standings")) {
            showSessionSummary();
            return;
        }
        if (state.optBoolean("lobby")) {
            showReadyRoom();
            return;
        }
        int handX = handScroll == null ? 0 : handScroll.getScrollX();
        if (!immersive) {
            immersive = true;
            applySystemBars();
        }
        ScrollView table = scrollPage();
        table.setBackground(null);
        content.setPadding(dp(10), 0, dp(10), dp(6));
        float density = getResources().getDisplayMetrics().density;
        int height = getResources().getConfiguration().screenHeightDp;
        int banner = Math.max(109, Math.min(190, height * (height < 670 ? 19 : 23) / 100));
        int footer = Math.max(13, Math.min(46, (height - 530) / 6));
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        if (matchIllustration == null) {
            matchIllustration = BitmapFactory.decodeResource(getResources(), R.drawable.match_backdrop);
        }
        screen.setBackground(LobbyArt.sceneBackdrop(density, matchIllustration, banner, .19f, 0x28080f0d));
        screen.addView(table, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(10), 0, dp(10), dp(footer));
        screen.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        setContentView(screen);
        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        FrameLayout hero = new FrameLayout(this);
        content.addView(hero, new LinearLayout.LayoutParams(-1, dp(banner)));
        hero.addView(new LobbyMotion(this), new FrameLayout.LayoutParams(-1, -1));
        hero.addView(heading, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout title = row(heading);
        title.setGravity(Gravity.TOP);
        title.setBaselineAligned(false);
        title.setPadding(0, dp(4), 0, 0);
        title.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        TextView tableTitle = label(title, "贴7", 26, GOLD);
        tableTitle.setTypeface(Typeface.create("serif", Typeface.BOLD));
        tableTitle.setPadding(dp(14), 0, dp(14), 0);
        tableTitle.setGravity(Gravity.CENTER);
        tableTitle.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(42)));
        tableTitle.setBackground(LobbyArt.roomPlate(density, true));
        String phase = state.optString("phase");
        boolean delegated = isDelegated(state);
        boolean voting = state.optInt("undoRequester", -1) >= 0;
        if (!phase.equals("OVER")) {
            Button toggle = button(title, delegated ? "取消托管" : "托管", delegated,
                    () -> move(delegated ? "resume" : "delegate"));
            toggle.getLayoutParams().height = dp(44);
            toggle.setEnabled(!disconnected && !voting);
            styleMatchToolbar(toggle, density, delegated);
        }
        Button exit = button(title, "退出", false, this::requestLeave);
        exit.setMinHeight(0);
        exit.getLayoutParams().height = dp(44);
        styleMatchToolbar(exit, density, false);
        exit.setCompoundDrawables(lobbyIcon(LobbyArt.Symbol.BACK, 15), null, null, null);
        LinearLayout counters = row(heading);
        counters.setPadding(0, 0, 0, dp(7));
        stat(counters, "第 " + state.optInt("round") + " 局");
        stat(counters, "牌堆 " + state.optInt("remaining"));
        if (!phase.equals("OVER")) {
            TextView undo = label(counters, "悔牌 " + state.optInt("undoRemaining") + "/3", 12, INK);
            undo.setPadding(dp(9), dp(4), dp(9), dp(4));
            undo.setBackground(menuRipple(LobbyArt.roomPlate(density, true)));
            undo.setOnClickListener(view -> move("undo"));
            undo.setEnabled(state.optBoolean("canUndo") && !disconnected && !voting);
            undo.setAlpha(undo.isEnabled() ? 1f : .66f);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            screen.setOnApplyWindowInsetsListener((view, insets) -> {
                DisplayCutout cutout = insets.getDisplayCutout();
                int left = cutout == null ? 0 : cutout.getSafeInsetLeft();
                int right = cutout == null ? 0 : cutout.getSafeInsetRight();
                title.setPadding(0, dp(4) + (cutout == null ? 0 : cutout.getSafeInsetTop()), 0, 0);
                screen.setPadding(left, 0, right, 0);
                controls.setPadding(dp(10), 0, dp(10), Math.max(dp(footer),
                        cutout == null ? 0 : cutout.getSafeInsetBottom()));
                return insets;
            });
        }
        if (disconnected) label(content, "连接中断 · 正在重连", 14, 0xffffbd80);

        int seat = state.optInt("seat"), turn = state.optInt("turn");
        boolean settled = phase.equals("OVER");
        boolean large = playPreferences().getBoolean("largeCards", false);
        boolean animate = animatePlacement && LobbyMotion.animationsEnabled(this);
        animatePlacement = false;
        if (settled) showSettlement();
        else {
            renderSeats(seat, turn);
            int rowHeight = height / (height < 670 ? 14 : 12);
            if (large && height < 670) rowHeight -= 4;
            renderBoard(Math.max(34, Math.min(72, rowHeight)), animate);
            showRecentMove(controls);
        }

        LinearLayout handPanel = new LinearLayout(this);
        handPanel.setOrientation(LinearLayout.VERTICAL);
        handPanel.setPadding(dp(3), 0, dp(3), dp(3));
        handPanel.setBackground(LobbyArt.matchFelt(density, false));
        (settled ? content : controls).addView(handPanel);
        LinearLayout handHeader = row(handPanel);
        handHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView handTitle = label(handHeader, "你的手牌", 12, INK);
        handTitle.setPadding(dp(10), dp(2), dp(10), dp(2));
        handTitle.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        handTitle.setBackground(LobbyArt.roomPlate(density, true));
        JSONObject me = state.optJSONArray("players").optJSONObject(seat);
        Button score = button(handHeader, me.optInt("score") + " 分", false, this::showHandScore);
        score.setTextSize(12);
        score.setTextColor(GOLD);
        score.setPadding(dp(8), 0, dp(8), 0);
        score.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(29)));
        score.setContentDescription("手牌 " + me.optInt("score") + " 分，查看计分明细");
        score.setBackground(menuRipple(LobbyArt.matchToolbarButton(density, false)));
        handHeader.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        boolean byRank = playPreferences().getBoolean("sortHandByRank", false);
        Button sort = button(handHeader, byRank ? "按点数" : "按花色", false, () -> {
            playPreferences().edit().putBoolean("sortHandByRank", !byRank).apply();
            handScroll = null;
            refresh();
        });
        sort.setContentDescription(byRank ? "按点数" : "按花色");
        sort.setTextSize(12);
        sort.setPadding(dp(10), 0, dp(10), 0);
        sort.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(29)));
        sort.setBackground(menuRipple(LobbyArt.matchToolbarButton(density, false)));
        JSONArray hand = state.optJSONArray("hand");
        java.util.List<Integer> sorted = new java.util.ArrayList<>();
        for (int i = 0; i < hand.length(); i++) sorted.add(hand.optInt(i));
        if (byRank) java.util.Collections.sort(sorted, (first, second) -> Integer.compare(Game.rank(first), Game.rank(second)));
        JSONArray legal = state.optJSONArray("placeable");
        handScroll = scroller(handPanel);
        LinearLayout handRow = new LinearLayout(this);
        handRow.setBaselineAligned(false);
        handRow.setPadding(dp(2), dp(5), dp(2), dp(3));
        handScroll.addView(handRow);
        boolean yourTurn = seat == turn && !disconnected && !delegated && !voting;
        TextView drawnTile = null;
        long drawTimeLeft = drawnUntil - SystemClock.uptimeMillis();
        for (int card : sorted) {
            boolean placeable = containsCard(legal, card);
            boolean selectable = yourTurn && (phase.equals("PLAY") || phase.equals("READY") || phase.equals("BONUS"));
            TextView tile = card(handRow, card, true, selectable, selectable && placeable);
            int width = getResources().getConfiguration().screenWidthDp;
            tile.getLayoutParams().width = dp(large ? 55 : Math.max(37, Math.min(56, (width - 24) / 7 - 4)));
            tile.getLayoutParams().height = dp(large ? height < 670 ? 62 : 74 : height < 640 ? 55 : 65);
            if (large) tile.setTextSize(21);
            boolean canAttach = selectable && placeable;
            boolean newCard = card == latestDrawn && drawTimeLeft > 0;
            if (canAttach || newCard) tile.setForeground(LobbyArt.handMark(density, canAttach, newCard));
            if (newCard) {
                drawnTile = tile;
                tile.postDelayed(() -> tile.setForeground(canAttach ? LobbyArt.handMark(density, true, false) : null),
                        drawTimeLeft);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                String status = selectable && selected == card ? "已选中" : canAttach ? "可贴牌" : "";
                tile.setStateDescription(newCard ? (status.isEmpty() ? "新摸的牌" : status + "，新摸的牌") : status);
            }
        }

        if (settled) {
            nextRoundControls(controls, seat);
        } else {
            showPhaseStatus(controls, seat, turn, phase, voting, delegated);
            if (voting) showUndoVote(controls, seat);
            else actions(controls, phase, seat == turn && !disconnected && !delegated);
        }

        restoreScroll(handScroll, handX);
        if (revealDrawn && drawnTile != null) {
            TextView tile = drawnTile;
            HorizontalScrollView scroll = handScroll;
            scroll.post(() -> {
                if (tile.getRight() > scroll.getScrollX() + scroll.getWidth()) {
                    scroll.scrollTo(tile.getRight() - scroll.getWidth() + dp(4), 0);
                } else if (tile.getLeft() < scroll.getScrollX()) {
                    scroll.scrollTo(tile.getLeft(), 0);
                }
            });
            revealDrawn = false;
        }
        if (claimEffect != null) {
            String actor = state.optJSONArray("members").optJSONObject(claimEffect.optInt("moveSeat")).optString("name");
            showClaimEffect(actor, claimEffect.optString("moveKind"), claimEffect.optInt("moveCard"), claimStartedAt);
        }
    }

    private void showClaimEffect(String actor, String kind, int card, long startedAt) {
        long elapsed = SystemClock.uptimeMillis() - startedAt;
        long remaining = 1500 - elapsed;
        if (remaining <= 0) return;
        boolean fourth = kind.equals("fourth");
        FrameLayout root = findViewById(android.R.id.content);
        FrameLayout banner = new FrameLayout(this);
        banner.setBackground(LobbyArt.claimBurst(getResources().getDisplayMetrics().density, fourth));
        FrameLayout.LayoutParams placement = new FrameLayout.LayoutParams(dp(230), dp(104), Gravity.CENTER);
        root.addView(banner, placement);
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(dp(21), 0, dp(21), 0);
        banner.addView(copy, new FrameLayout.LayoutParams(-1, -1));
        TextView headline = label(copy, fourth ? "第四张顶牌" : "两张顶牌", 23,
                fourth ? 0xffffc6e9 : 0xffffe0a6);
        headline.setTypeface(Typeface.create("serif", Typeface.BOLD));
        headline.setGravity(Gravity.CENTER);
        headline.setShadowLayer(dp(3), 0, dp(1), 0xff170c16);
        TextView detail = label(copy, actor + "  ·  " + cardName(card), 14, INK);
        detail.setPadding(0, 0, 0, 0);
        detail.setGravity(Gravity.CENTER);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        if (LobbyMotion.animationsEnabled(this)) {
            if (elapsed < 150) {
                banner.setScaleX(.84f);
                banner.setScaleY(.84f);
                banner.setAlpha(.4f);
                banner.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150).start();
            }
            banner.postDelayed(() -> banner.animate().alpha(0).setDuration(Math.min(220, remaining)).start(),
                    Math.max(0, remaining - 220));
        }
        banner.postDelayed(() -> root.removeView(banner), remaining);
    }

    private void showUndoVote(LinearLayout controls, int seat) {
        int requester = state.optInt("undoRequester");
        if (seat != requester && !state.optBoolean("voted") && !disconnected) {
            LinearLayout line = row(controls);
            matchAction(line, "同意", true, () -> move("undoYes"));
            matchAction(line, "不同意", false, () -> move("undoNo"));
        }
    }

    private void updateVoteCountdown() {
        if (voteCountdown == null) return;
        if (submittingMove || pendingCommand != null) {
            voteCountdown.setText("提交中…");
            return;
        }
        String name = state.optJSONArray("members").optJSONObject(state.optInt("undoRequester")).optString("name");
        voteCountdown.setText(name + "申请悔牌 · " + Math.max(0, voteSeconds) + " 秒 · "
                + state.optInt("undoApproved") + "/" + (state.optInt("capacity") - 1) + " 同意");
    }

    private void showPhaseStatus(LinearLayout controls, int seat, int turn, String phase, boolean voting, boolean delegated) {
        boolean yours = seat == turn && !delegated && !disconnected && !voting;
        TextView status = label(controls, "", 13, yours ? INK : GOLD);
        phaseStatus = status;
        if (yours) status.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(dp(3), dp(3), dp(3), dp(2));
        status.setGravity(Gravity.CENTER);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        if (submittingMove || pendingCommand != null) {
            status.setText("提交中…");
            if (voting) voteCountdown = status;
        } else if (disconnected) {
            status.setText("连接中断 · 正在重连");
        } else if (voting) {
            voteCountdown = status;
            updateVoteCountdown();
        } else if (confirmingStop()) {
            int score = state.optJSONArray("players").optJSONObject(seat).optInt("score");
            status.setText("你当前 " + score + " 分，叫停后立即结算。同分也会赔点。");
        } else if (delegated) {
            status.setText("托管中 · 点上方按钮接回");
        } else {
            String actor = yours ? "轮到你" : tableName(state, turn);
            boolean canPlace = yours && state.optJSONArray("placeable").length() > 0;
            String action;
            switch (phase) {
                case "PAIR":
                    int boardClaim = state.optInt("boardClaim", -1);
                    action = boardClaim >= 0
                            ? (yours ? "可顶刚贴的 " : "决定是否顶刚贴的 ") + cardName(boardClaim)
                            : yours ? "可用两张顶牌或跳过" : "决定是否两张顶牌";
                    break;
                case "FOURTH": action = yours ? "可出第四张或跳过" : "决定是否出第四张"; break;
                case "BONUS":
                    action = yours ? canPlace ? "贴牌、补摸或叫停" : "补摸或叫停"
                            : "获得补摸机会";
                    break;
                case "PLAY":
                    JSONArray history = state.optJSONArray("history");
                    JSONObject latest = history.optJSONObject(history.length() - 1);
                    boolean bonus = latest != null && latest.optString("moveKind").equals("bonusDraw");
                    if (!yours) action = bonus ? "已补摸，正在选牌" : "已摸牌，正在选牌";
                    else if (canPlace) {
                        action = "可贴任意一张 7" + (hasDiscardChoice() ? "，或弃一张非 7" : "");
                    } else action = (bonus ? "已补摸，" : "已摸牌，") + "只能弃一张，7 只能贴";
                    break;
                default:
                    action = yours ? canPlace ? "可贴牌、摸牌或叫停" : "可摸牌或叫停" : "行动中";
                    break;
            }
            String selection = yours && selected >= 0 ? selectedCardHint(phase) : "";
            status.setText(selection.isEmpty() ? actor + " · " + action : selection);
            if (selection.isEmpty() && yours && phase.equals("BONUS") && !playPreferences().getBoolean("bonusHintSeen", false)) {
                String hint = "补摸后仍可贴一张 7";
                status.setText(status.getText() + "\n" + hint);
                status.setContentDescription(status.getText() + "。点此收起提示");
                status.setOnClickListener(view -> {
                    playPreferences().edit().putBoolean("bonusHintSeen", true).apply();
                    refresh();
                });
            }
        }
    }

    private boolean hasDiscardChoice() {
        JSONArray hand = state.optJSONArray("hand");
        for (int i = 0; i < hand.length(); i++) {
            if (Game.canDiscard(hand.optInt(i, -1))) return true;
        }
        return false;
    }

    private String selectedCardHint(String phase) {
        String prefix = cardName(selected) + " · ";
        JSONArray legal = state.optJSONArray("placeable");
        if (containsCard(legal, selected)) {
            return prefix + (Game.rank(selected) == 7 ? "可贴，贴完轮到下家" : "可贴，无人顶时轮到下家");
        }
        if (phase.equals("PLAY")) {
            if (Game.canDiscard(selected)) return prefix + "可弃，弃完轮到下家或进入顶牌";
            return prefix + "7 只能贴，请换张牌弃";
        }
        if (!phase.equals("READY") && !phase.equals("BONUS")) return "";

        String next = phase.equals("BONUS") ? "，可补摸或叫停" : "，可摸牌或叫停";
        if (selected >= 52) return prefix + "大小王不能贴" + next;
        JSONArray suit = state.optJSONArray("board").optJSONArray(selected / 13);
        if (suit.length() == 0) return prefix + "要等同花色 7 开列" + next;
        return prefix + "要接同花色牌列的两端" + next;
    }

    private void styleMatchToolbar(Button control, float density, boolean active) {
        control.setTextSize(13);
        control.setPadding(dp(9), 0, dp(9), 0);
        control.setBackground(menuRipple(LobbyArt.matchToolbarButton(density, active)));
        LobbyMotion.addPressFeedback(control);
    }

    private void updateTurnCountdown() {
        if (turnCountdown == null) return;
        int color = turnSeconds >= 0 && turnSeconds <= 10 ? 0xffffa69d : GOLD;
        turnCountdown.setText(turnSeconds < 0 ? "行动中" : turnSeconds + " 秒");
        turnCountdown.setTextColor(color);
        turnProgress.setProgressTintList(ColorStateList.valueOf(color));
        turnProgress.setProgress(Math.max(0, turnSeconds));
    }

    private void showRecentMove(LinearLayout controls) {
        LinearLayout section = row(controls);
        section.setGravity(Gravity.CENTER_VERTICAL);
        section.setBaselineAligned(false);
        section.setPadding(dp(8), dp(2), dp(8), dp(2));
        section.setBackground(LobbyArt.matchFelt(getResources().getDisplayMetrics().density, false));
        LinearLayout discardSlot = new LinearLayout(this);
        discardSlot.setGravity(Gravity.CENTER_VERTICAL);
        section.addView(discardSlot, new LinearLayout.LayoutParams(dp(88), -2));
        int boardClaim = state.optInt("boardClaim", -1);
        TextView discardTitle = label(discardSlot, boardClaim >= 0 ? "待顶" : "弃牌", 11, INK);
        discardTitle.setPadding(dp(5), dp(2), dp(5), dp(2));
        discardTitle.setBackground(LobbyArt.roomPlate(getResources().getDisplayMetrics().density, true));
        int discard = boardClaim >= 0 ? boardClaim : state.optInt("discard", -1);
        if (discard >= 0) card(discardSlot, discard, false, false, true);
        else label(discardSlot, "—", 18, MUTED);
        LinearLayout log = new LinearLayout(this);
        log.setOrientation(LinearLayout.VERTICAL);
        section.addView(log, new LinearLayout.LayoutParams(0, -2, 1));
        JSONArray history = state.optJSONArray("history");
        JSONObject latestMove = history == null ? null : history.optJSONObject(history.length() - 1);
        boolean choosingBonus = state.optString("phase").equals("BONUS") && latestMove != null
                && latestMove.optLong("moveRevision") == claimSummaryRevision;
        if (boardClaim < 0 && !claimSummary.isEmpty() && (choosingBonus || SystemClock.uptimeMillis() < claimSummaryUntil)) {
            TextView outcome = label(log, claimSummary, 12, GOLD);
            outcome.setPadding(0, 0, 0, 0);
            outcome.setMaxLines(2);
            outcome.setEllipsize(TextUtils.TruncateAt.START);
            outcome.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        } else if (history == null) addMoveLine(log, state);
        else if (history.length() == 0) label(log, "等候首个动作", 12, MUTED);
        else {
            int latest = history.length() - 1;
            JSONObject last = history.optJSONObject(latest);
            if (latest > 0 && last.optString("moveKind").equals("bonusTurn")) {
                addMoveLine(log, history.optJSONObject(latest - 1));
                int seat = last.optInt("moveSeat");
                String name = state.optJSONArray("members").optJSONObject(seat).optString("name");
                TextView outcome = label(log, "补摸机会 → " + name, 12, GOLD);
                outcome.setPadding(0, 0, 0, 0);
                outcome.setSingleLine(true);
                outcome.setEllipsize(TextUtils.TruncateAt.END);
                outcome.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            } else {
                for (int i = latest; i >= Math.max(0, latest - 1); i--) {
                    addMoveLine(log, history.optJSONObject(i));
                }
            }
        }
        if (history != null && history.length() != 0) {
            Button historyButton = matchAction(section, "记录", false, this::showMoveHistory);
            historyButton.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(44)));
            historyButton.setTextSize(13);
            historyButton.setPadding(dp(5), 0, dp(5), 0);
            historyButton.setSingleLine(true);
        }
    }

    private void showMoveHistory() {
        showRoundLog(false);
    }

    private void showRoundLog(boolean review) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        Dialog dialog = gameDialog(review ? "本局复盘" : "本局公开记录", null, list, null, null, "关闭", null);
        showGameDialog(dialog);
        label(list, "正在读取…", 14, MUTED);
        int round = state.optInt("round");
        JSONObject finalState = review ? state : null;
        if (room != null) {
            try { renderMoveHistory(list, room.publicHistory(round), finalState); }
            catch (JSONException ignored) { renderMoveHistory(list, null, finalState); }
        } else {
            String address = host, ticket = token;
            network.submit(() -> {
                JSONObject history;
                try {
                    history = Room.exchange(address, new JSONObject().put("protocol", Room.PROTOCOL)
                            .put("action", "history").put("token", ticket).put("round", round));
                } catch (IOException | JSONException ignored) {
                    history = null;
                }
                JSONObject result = history;
                handler.post(() -> { if (dialog.isShowing()) renderMoveHistory(list, result, finalState); });
            });
        }
    }

    private void renderMoveHistory(LinearLayout list, JSONObject result, JSONObject finalState) {
        list.removeAllViews();
        if (finalState != null) {
            label(list, finalState.optString("result"), 17, GOLD);
            int caller = finalState.optInt("caller", -1);
            if (caller >= 0) {
                JSONArray players = finalState.optJSONArray("players");
                JSONObject called = players.optJSONObject(caller);
                String callerName = tableName(finalState, caller);
                boolean won = called.optInt("delta") > 0;
                label(list, callerName + "叫停时手牌 " + called.optInt("score") + " 分", 14, INK);
                label(list, "逐笔赔付", 15, GOLD);
                for (int i = 0; i < players.length(); i++) {
                    if (i == caller) continue;
                    JSONObject opponent = players.optJSONObject(i);
                    int delta = opponent.optInt("delta");
                    if (delta == 0) continue;
                    String opponentName = tableName(finalState, i);
                    String from = won ? opponentName : callerName;
                    String to = won ? callerName : opponentName;
                    label(list, from + " → " + to + "  " + Math.abs(delta)
                            + " 点（" + opponentName + "手牌 " + opponent.optInt("score") + " 分）", 13, INK);
                }
            }
        }
        JSONArray events = result == null ? null : result.optJSONArray("history");
        if (events == null || events.length() == 0) {
            label(list, events == null ? "暂时无法读取本局记录" : "本局暂无公开动作", 14, MUTED);
            return;
        }
        JSONArray names = result.optJSONArray("names");
        if (finalState != null) label(list, "关键公开动作", 15, GOLD);
        int highlights = 0;
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.optJSONObject(i);
            String kind = event.optString("moveKind");
            if (finalState != null && !kind.equals("pair") && !kind.equals("fourth")
                    && !kind.equals("bonusTurn") && !kind.equals("bonusDraw") && !kind.equals("rollback")) continue;
            String caption = moveCaption(event, names.optString(event.optInt("moveSeat")));
            if (!caption.isEmpty()) {
                highlights++;
                boolean marker = kind.equals("rollback") || kind.equals("bonusDraw");
                TextView line = label(list, caption, 14, marker ? GOLD : INK);
                if (kind.equals("bonusDraw")) line.setPadding(dp(14), dp(2), 0, dp(4));
            }
        }
        if (finalState != null && highlights == 0) label(list, "本局没有顶牌、补摸或悔牌。", 13, MUTED);
    }

    private void addMoveLine(LinearLayout log, JSONObject move) {
        int actor = move.optInt("moveSeat", -1);
        if (actor < 0) return;
        String name = state.optJSONArray("members").optJSONObject(actor).optString("name");
        String description = moveCaption(move, name);
        if (description.isEmpty()) return;
        TextView caption = label(log, description, 12, INK);
        caption.setPadding(0, 0, 0, 0);
        caption.setSingleLine(true);
        caption.setEllipsize(TextUtils.TruncateAt.START);
    }

    private String moveCaption(JSONObject move, String name) {
        String verb;
        switch (move.optString("moveKind")) {
            case "draw": verb = "摸了一张牌"; break;
            case "bonusDraw": verb = "补摸了一张牌"; break;
            case "bonusTurn": verb = "可贴牌、补摸或叫停"; break;
            case "place": verb = "贴出"; break;
            case "discard": verb = "弃出"; break;
            case "pair": verb = "两张顶牌"; break;
            case "fourth": verb = "第四张顶牌"; break;
            case "rollback": verb = "悔牌通过，已回档"; break;
            case "stop": verb = "叫停"; break;
            default: return "";
        }
        int played = move.optInt("moveCard", -1);
        return name + " · " + verb + (played >= 0 ? " " + cardName(played) : "");
    }

    private void showSettlement() {
        LinearLayout section = ruleSection("本局结算", state.optString("result"));
        int nextStarter = state.optInt("nextStarter", -1);
        if (nextStarter >= 0) {
            String name = nextStarter == state.optInt("seat") ? "你"
                    : state.optJSONArray("members").optJSONObject(nextStarter).optString("name");
            label(section, "下一局由 " + name + " 先手", 14, GOLD);
        }
        if (!disconnected) {
            LinearLayout links = row(section);
            Button edit = matchAction(links, "编辑资料", false, this::editProfile);
            Button history = matchAction(links, "本局记录", false, this::showMoveHistory);
            Button review = matchAction(links, "复盘与赔付", false, () -> showRoundLog(true));
            ((LinearLayout.LayoutParams) review.getLayoutParams()).weight = 1.25f;
            for (Button link : new Button[]{edit, history, review}) {
                link.setTextSize(12);
                link.setPadding(dp(5), 0, dp(5), 0);
                link.setSingleLine(true);
            }
        }
        JSONArray players = state.optJSONArray("players");
        int caller = state.optInt("caller", -1);
        if (caller >= 0) {
            JSONObject called = players.optJSONObject(caller);
            String actor = tableName(state, caller);
            int delta = called.optInt("delta");
            String outcome = delta > 0 ? "全桌最低，赢了 " + delta + " 点"
                    : "有对手分数更低或相同，赔了 " + Math.abs(delta) + " 点";
            label(section, actor + "以 " + called.optInt("score") + " 分叫停 · " + outcome, 14, GOLD);
        } else {
            label(section, "牌堆摸空，本局点数不变", 14, GOLD);
        }
        settlementRow(section, "玩家", "手牌分", "增减", "累计", GOLD);
        for (int i = 0; i < players.length(); i++) {
            JSONObject player = players.optJSONObject(i);
            String name = tableName(state, i);
            int delta = player.optInt("delta");
            settlementRow(section, name + (i == caller ? "（叫停）" : ""), player.optString("score"),
                    delta > 0 ? "+" + delta : String.valueOf(delta), player.optString("total"), INK);
            JSONArray zero = player.optJSONArray("zero");
            if (zero == null) continue;
            String[] ranks = {"", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K"};
            for (int j = 0; j < zero.length(); j++) {
                int rank = zero.optInt(j);
                label(section, (rank == 14 ? "大小王" : "四张 " + ranks[rank]) + " · 合计 0 分", 13, GOLD);
            }
        }
    }

    private void settlementRow(LinearLayout section, String name, String score, String delta, String total, int color) {
        LinearLayout line = row(section);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView player = label(line, name, 13, color);
        player.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        for (String value : new String[]{score, delta, total}) {
            TextView cell = label(line, value, 12, color);
            cell.setGravity(Gravity.CENTER);
            cell.setLayoutParams(new LinearLayout.LayoutParams(dp(53), -2));
        }
    }

    private void nextRoundControls(LinearLayout controls, int seat) {
        JSONArray members = state.optJSONArray("members");
        int ready = 0, humans = 0;
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            if (member.optBoolean("computer")) continue;
            humans++;
            if (member.optBoolean("ready")) ready++;
        }
        boolean localReady = members.optJSONObject(seat).optBoolean("ready");
        boolean canStart = state.optBoolean("canStart");
        boolean startHere = seat == 0 && canStart;
        String instruction = startHere ? "全员已准备"
                : canStart ? "全员已准备，等待房主开局"
                : localReady ? "等待其他玩家准备（" + ready + "/" + humans + "）"
                : "下一局准备 " + ready + "/" + humans;
        LinearLayout summary = row(controls);
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setMinimumHeight(dp(42));
        TextView progress = label(summary, instruction, 13, GOLD);
        progress.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        progress.setGravity(Gravity.CENTER);
        if (startHere) {
            Button cancel = button(summary, "取消准备", false, () -> move("unready"));
            cancel.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(42)));
            styleMatchToolbar(cancel, getResources().getDisplayMetrics().density, false);
            cancel.setEnabled(!disconnected);
        }
        LinearLayout actions = row(controls);
        String primary = startHere ? "开始下一局" : localReady ? "取消准备" : "准备下一局";
        Button next = matchAction(actions, primary, startHere || !localReady,
                () -> move(startHere ? "start" : localReady ? "unready" : "ready"));
        next.setSingleLine(true);
        next.setEnabled(!disconnected);
        if (seat == 0) {
            ((LinearLayout.LayoutParams) next.getLayoutParams()).weight = 1.65f;
            Button end = matchAction(actions, "结束整场", false, () ->
                    confirm("结束整场", "结束后，全桌将看到最终排名。", "继续玩", "结束整场",
                            () -> move("endSession")));
            end.setSingleLine(true);
            end.setEnabled(!disconnected);
        }
    }

    private void showSessionSummary() {
        ScrollView scroll = scrollPage();
        setContentView(scroll);
        LinearLayout summary = ruleSection("整场战绩", "共完成 " + state.optInt("round") + " 局");
        JSONArray standings = state.optJSONArray("standings");
        for (int i = 0; i < standings.length(); i++) {
            JSONObject entry = standings.optJSONObject(i);
            int rank = entry.optInt("rank");
            int score = entry.optInt("total");
            LinearLayout line = row(summary);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(8), dp(4), dp(8), dp(4));
            line.setBackground(LobbyArt.roomPlate(getResources().getDisplayMetrics().density, rank == 1));
            label(line, "第 " + rank + " 名", 13, GOLD).setLayoutParams(new LinearLayout.LayoutParams(dp(62), -2));
            String name = entry.optString("name");
            if (entry.optInt("seat") == state.optInt("seat")) name += "（你）";
            label(line, name, 15, INK).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            label(line, (score > 0 ? "+" : "") + score + " 点", 14, GOLD);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(5);
            line.setLayoutParams(params);
        }
        lobbyButton(content, "返回首页", LobbyArt.Symbol.BACK, true, this::leave);
        int rounds = state.optInt("round");
        lobbyButton(content, "分享战绩图", LobbyArt.Symbol.CARDS, false, () -> shareStandings(rounds, standings));
        String dealCode = state.optString("dealCode");
        if (!dealCode.isEmpty()) {
            label(content, "开局码  " + dealCode, 14, GOLD).setTextIsSelectable(true);
            button(content, "复制开局码", false, () -> {
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("贴7 开局码", dealCode));
                    toast("已复制开局码");
                }
            });
        }
    }

    private JSONArray savedResults() {
        try { return new JSONArray(playPreferences().getString("results", "[]")); }
        catch (JSONException ignored) { return new JSONArray(); }
    }

    private void archiveResult() {
        String id = state.optString("roomId");
        if (id.isEmpty()) return;
        JSONArray previous = savedResults();
        for (int i = 0; i < previous.length(); i++) {
            if (id.equals(previous.optJSONObject(i).optString("id"))) return;
        }
        try {
            JSONArray history = new JSONArray().put(new JSONObject().put("id", id)
                    .put("time", System.currentTimeMillis()).put("round", state.optInt("round"))
                    .put("standings", state.getJSONArray("standings")));
            for (int i = 0; i < Math.min(19, previous.length()); i++) history.put(previous.get(i));
            playPreferences().edit().putString("results", history.toString()).apply();
        } catch (JSONException ignored) {}
    }

    private void showSavedResults() {
        JSONArray history = savedResults();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        if (history.length() == 0) label(list, "结束整场后，战绩会保存在这里。", 14, MUTED);
        java.text.DateFormat date = java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
        for (int i = 0; i < history.length(); i++) {
            JSONObject entry = history.optJSONObject(i);
            if (entry == null) continue;
            JSONArray standings = entry.optJSONArray("standings");
            if (standings == null) continue;

            LinearLayout result = new LinearLayout(this);
            result.setOrientation(LinearLayout.VERTICAL);
            result.setPadding(dp(12), dp(7), dp(12), dp(10));
            result.setBackground(panel(0xff1a392f, 0xff0d231d, GOLD_DIM, 11));
            LinearLayout.LayoutParams card = new LinearLayout.LayoutParams(-1, -2);
            card.bottomMargin = dp(9);
            list.addView(result, card);

            label(result, date.format(new java.util.Date(entry.optLong("time"))) + " · "
                    + entry.optInt("round") + " 局", 14, GOLD).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            for (int j = 0; j < standings.length(); j++) {
                JSONObject player = standings.optJSONObject(j);
                if (player == null) continue;
                LinearLayout line = row(result);
                line.setGravity(Gravity.CENTER_VERTICAL);
                TextView place = label(line, "第 " + player.optInt("rank") + " 名", 13, GOLD);
                place.setPadding(0, dp(4), dp(9), dp(4));
                TextView name = label(line, player.optString("name"), 14, INK);
                name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                TextView score = label(line, player.optInt("total") + " 点", 14, INK);
                score.setPadding(dp(8), dp(4), 0, dp(4));
            }
            matchAction(row(result), "分享战绩图", false, () -> shareStandings(entry.optInt("round"), standings));
        }
        showGameDialog(gameDialog("本机战绩", null, list, null, null, "关闭", null));
    }

    private void shareStandings(int rounds, JSONArray standings) {
        network.submit(() -> {
            try {
                Uri image = StandingsShare.build(this, rounds, standings);
                handler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    try { startActivity(StandingsShare.chooser(this, image)); }
                    catch (ActivityNotFoundException ignored) { toast("没有可用的分享应用"); }
                });
            } catch (IOException | RuntimeException error) {
                handler.post(() -> { if (!isDestroyed()) toast("生成战绩图失败"); });
            }
        });
    }

    private void showReadyRoom() {
        if (!immersive) {
            immersive = true;
            applySystemBars();
        }
        float density = getResources().getDisplayMetrics().density;
        boolean online = state.optBoolean("online");
        if (roomIllustration == null) roomIllustration = BitmapFactory.decodeResource(getResources(), R.drawable.ready_room_backdrop);
        int width = getResources().getDisplayMetrics().widthPixels;
        int height = getResources().getDisplayMetrics().heightPixels;
        int artHeight = roomIllustration == null ? dp(120) : LobbyArt.roomHeaderHeight(roomIllustration, width);
        int headerHeight = Math.min(artHeight, Math.max(dp(72), height * 34 / 100));
        LinearLayout roomPage = new LinearLayout(this);
        roomPage.setOrientation(LinearLayout.VERTICAL);
        if (roomIllustration == null) roomIllustration = BitmapFactory.decodeResource(getResources(), R.drawable.ready_room_backdrop);
        if (roomIllustration != null) roomPage.setBackground(LobbyArt.roomBackdrop(density, roomIllustration, headerHeight / density));
        else roomPage.setBackgroundColor(TABLE);

        FrameLayout roomHero = new FrameLayout(this);
        roomPage.addView(roomHero, new LinearLayout.LayoutParams(-1, headerHeight));
        roomHero.addView(new LobbyMotion(this), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout header = new LinearLayout(this);
        roomHero.addView(header, new FrameLayout.LayoutParams(-1, -1));
        header.setGravity(Gravity.TOP);
        header.setPadding(dp(12), dp(9), dp(8), 0);
        TextView title = label(header, online ? "局域网房间" : "单机房间", 19, INK);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setBackground(LobbyArt.heading(density));
        title.setLayoutParams(new LinearLayout.LayoutParams(dp(150), dp(52)));
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        Button exit = button(header, "退出", false, this::requestLeave);
        exit.setTextColor(GOLD);
        exit.setTextSize(13);
        exit.setBackground(menuRipple(LobbyArt.roomPlate(density, false)));
        exit.setCompoundDrawablesRelative(lobbyIcon(LobbyArt.Symbol.BACK, 15), null, null, null);
        exit.setCompoundDrawablePadding(dp(4));
        LobbyMotion.addPressFeedback(exit);

        ScrollView seats = new ScrollView(this);
        seats.setFillViewport(true);
        roomPage.addView(seats, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setGravity(Gravity.CENTER_VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(4));
        seats.addView(list);
        if (disconnected) label(list, "连接中断 · 正在重连", 14, 0xffffbd80);
        if (online && room != null) {
            String addresses = Room.addresses();
            label(list, "房主 IP  " + addresses, 14, GOLD);
            LinearLayout inviteActions = row(list);
            boolean valid = validAddress(addresses.split(" / ")[0]);
            matchAction(inviteActions, "复制邀请", false, () -> copyRoomInvite(addresses)).setEnabled(valid);
            matchAction(inviteActions, "房间二维码", true, () -> showRoomInvite(addresses)).setEnabled(valid);
        }
        renderLobbyMembers(list);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(14), dp(5), dp(14), dp(12));
        footer.setBackground(panel(0x2010271f, 0xf0080f0d, Color.TRANSPARENT, 0));
        roomPage.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        roomPage.setOnApplyWindowInsetsListener((view, insets) -> {
            DisplayCutout cutout = Build.VERSION.SDK_INT >= 28 ? insets.getDisplayCutout() : null;
            int left = cutout == null ? 0 : cutout.getSafeInsetLeft();
            int right = cutout == null ? 0 : cutout.getSafeInsetRight();
            int top = cutout == null ? 0 : cutout.getSafeInsetTop();
            int bottom = cutout == null ? 0 : cutout.getSafeInsetBottom();
            if (Build.VERSION.SDK_INT >= 29) bottom = Math.max(bottom, insets.getMandatorySystemGestureInsets().bottom);
            header.setPadding(dp(12) + left, dp(9) + top, dp(8) + right, 0);
            list.setPadding(dp(14) + left, dp(4), dp(14) + right, dp(4));
            footer.setPadding(dp(14) + left, dp(5), dp(14) + right, dp(12) + bottom);
            return insets;
        });
        readyControls(footer);
        setContentView(roomPage);
    }

    private void showRoomInvite(String addresses) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        label(body, "同一 Wi-Fi 下，在《贴7》里点「扫码加入」。", 14, INK);
        ImageView code = new ImageView(this);
        code.setContentDescription("房间二维码");
        LinearLayout.LayoutParams qrSize = new LinearLayout.LayoutParams(dp(176), dp(176));
        qrSize.gravity = Gravity.CENTER;
        qrSize.topMargin = dp(8);
        body.addView(code, qrSize);
        TextView addressLabel = label(body, "", 14, GOLD);
        addressLabel.setGravity(Gravity.CENTER);
        ValueCallback<String> showCode = address -> {
            try {
                code.setImageBitmap(new BarcodeEncoder().encodeBitmap(ROOM_QR_PREFIX + address,
                        BarcodeFormat.QR_CODE, dp(176), dp(176)));
                addressLabel.setText(address);
            } catch (com.google.zxing.WriterException ignored) {
                code.setImageDrawable(null);
                addressLabel.setText("二维码生成失败，可复制邀请。");
            }
        };
        String[] options = addresses.split(" / ");
        showCode.onReceiveValue(options[0]);
        if (options.length > 1) {
            label(body, "可切换房主 IP", 12, MUTED);
            for (String address : options) {
                if (validAddress(address)) matchAction(row(body), address, false, () -> showCode.onReceiveValue(address));
            }
        }
        showGameDialog(gameDialog("房间二维码", null, body, "关闭", null, "复制邀请", dialog -> {
            copyRoomInvite(addresses);
            dialog.dismiss();
        }));
    }

    private void copyRoomInvite(String addresses) {
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        String invite = "一起来玩《贴7》\n房主：" + nickname + " · " + state.optInt("capacity") + " 人桌"
                + "\n房主 IP：" + addresses
                + "\n连接同一 Wi-Fi，打开《贴7》→ 加入局域网房间。搜不到时点「手填 IP」，输入上面的地址。";
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("贴7 房间邀请", invite));
        toast("已复制房间邀请");
    }

    private void renderLobbyMembers(LinearLayout list) {
        JSONArray members = state.optJSONArray("members");
        int localSeat = state.optInt("seat");
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            boolean self = i == localSeat;
            LinearLayout line = row(list);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(13), dp(4), dp(15), dp(4));
            line.setBackground(LobbyArt.roomPlate(getResources().getDisplayMetrics().density, self));
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(-1, dp(53));
            lineParams.bottomMargin = dp(5);
            line.setLayoutParams(lineParams);
            ImageView avatarImage = avatarView(member.optInt("avatar"), member.optString("photo"), null);
            avatarImage.setPadding(dp(1), dp(1), dp(1), dp(1));
            line.addView(avatarImage, new LinearLayout.LayoutParams(dp(43), dp(43)));
            String name = member.optString("name");
            if (self) name += "（你）";
            LinearLayout identity = new LinearLayout(this);
            identity.setOrientation(LinearLayout.VERTICAL);
            identity.setPadding(dp(8), 0, dp(4), 0);
            line.addView(identity, new LinearLayout.LayoutParams(0, -2, 1));
            TextView title = label(identity, name, 15, INK);
            title.setPadding(0, 0, 0, 0);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            if (i == 0) label(identity, "♛ 房主", 11, GOLD).setPadding(0, 0, 0, 0);
            TextView status = label(line, member.optBoolean("reconnecting") ? "重连中"
                    : member.optBoolean("computer") ? "自动准备"
                    : member.optBoolean("ready") ? "已准备" : "未准备", 13,
                    member.optBoolean("ready") ? 0xff9de9c6 : 0xffdfc9b2);
            status.setPadding(dp(7), dp(4), dp(7), dp(4));
            status.setBackground(panel(0x4908110e, 0x4908110e, Color.TRANSPARENT, 12));
        }
    }

    private void readyControls(LinearLayout parent) {
        if (disconnected) return;
        int seat = state.optInt("seat");
        boolean isReady = state.optJSONArray("members").optJSONObject(seat).optBoolean("ready");
        showReadyProgress(parent);
        LinearLayout row = row(parent);
        profileAction(row, "编辑资料", false, this::editProfile);
        profileAction(row, isReady ? "取消准备" : "准备", !isReady, () -> move(isReady ? "unready" : "ready"));
        boolean everyoneReady = state.optBoolean("canStart");
        if (seat == 0) {
            Button start = lobbyButton(parent, "开始游戏",
                    LobbyArt.Symbol.CARDS, everyoneReady, () -> move("start"));
            start.setEnabled(everyoneReady);
            if (!everyoneReady) start.setAlpha(.55f);
        }
    }

    private void showReadyProgress(LinearLayout parent) {
        JSONArray members = state.optJSONArray("members");
        java.util.List<String> waiting = new java.util.ArrayList<>();
        int computers = 0;
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            if (member.optBoolean("computer")) computers++;
            else if (!member.optBoolean("ready")) {
                waiting.add(i == state.optInt("seat") ? "你" : member.optString("name"));
            }
        }
        String lineup = (members.length() - computers) + " 位真人 · " + computers + " 位电脑补位";
        label(parent, lineup, 12, GOLD).setGravity(Gravity.CENTER);
        String summary = waiting.isEmpty() ? "全员已准备，等待房主开局" : "还差 " + waiting.get(0) + " 准备";
        if (waiting.size() > 1) summary += "（共 " + waiting.size() + " 位未准备）";
        TextView status = label(parent, summary, 12, INK);
        status.setGravity(Gravity.CENTER);
        if (!waiting.isEmpty()) status.setContentDescription("未准备：" + android.text.TextUtils.join("、", waiting));
    }

    private void restoreScroll(HorizontalScrollView view, int x) {
        if (x != 0) view.post(() -> view.scrollTo(x, 0));
    }

    private void stat(LinearLayout row, String value) {
        TextView chip = label(row, value, 12, INK);
        chip.setPadding(dp(6), dp(4), dp(6), dp(4));
        chip.setBackground(LobbyArt.roomPlate(getResources().getDisplayMetrics().density, true));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.gravity = Gravity.TOP;
        params.setMargins(dp(4), dp(7), 0, 0);
        chip.setLayoutParams(params);
    }

    private void renderSeats(int seat, int turn) {
        JSONArray players = state.optJSONArray("players");
        JSONArray members = state.optJSONArray("members");
        LinearLayout seats = row(content);
        float density = getResources().getDisplayMetrics().density;
        int avatarSize = players.length() > 4 ? 29 : 37;
        for (int i = 0; i < players.length(); i++) {
            JSONObject player = players.optJSONObject(i);
            JSONObject member = members.optJSONObject(i);
            String name = member.optString("name");
            boolean ownSeat = i == seat;
            boolean active = turn == i;
            boolean delegated = member.optBoolean("delegated");
            boolean reconnecting = member.optBoolean("reconnecting");
            String details = player.optInt("count") + " 张";
            String status = reconnecting ? "重连中" : delegated ? "托管中" : active ? "行动中" : "";
            LinearLayout badge = new LinearLayout(this);
            badge.setOrientation(LinearLayout.VERTICAL);
            badge.setGravity(Gravity.CENTER_HORIZONTAL);
            badge.setPadding(dp(3), dp(6), dp(3), dp(5));
            badge.setBackground(menuRipple(LobbyArt.matchSeat(density, active)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMargins(0, 0, i == players.length() - 1 ? 0 : dp(3), dp(5));
            seats.addView(badge, params);
            ImageView portrait = avatarView(member.optInt("avatar"), member.optString("photo"), null);
            FrameLayout ring = new FrameLayout(this);
            ring.setBackground(panel(active ? 0xffffe5a3 : 0xffc1a375,
                    active ? 0xffbd7745 : 0xff514a31, active ? GOLD : GOLD_DIM, avatarSize));
            ring.addView(portrait, new FrameLayout.LayoutParams(dp(avatarSize), dp(avatarSize), Gravity.CENTER));
            badge.addView(ring, new LinearLayout.LayoutParams(dp(avatarSize + 4), dp(avatarSize + 4)));
            TextView nameView = label(badge, ownSeat ? "你" : name, 11, INK);
            nameView.setPadding(0, 0, 0, 0);
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            nameView.setGravity(Gravity.CENTER);
            nameView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            TextView count = label(badge, details, 10, active ? GOLD : INK);
            count.setPadding(0, 0, 0, 0);
            count.setGravity(Gravity.CENTER);
            count.setSingleLine(true);
            badge.setContentDescription((ownSeat ? "你，" : "") + name + "，手牌 " + details
                    + (status.isEmpty() ? "" : "，" + status) + "，查看玩家资料与累计点数");
            badge.setOnClickListener(view -> showSeatDetails(player, name, ownSeat, status));

            TextView time = label(badge, status.isEmpty() ? " " : status, 10, active ? GOLD : MUTED);
            time.setPadding(0, 0, 0, 0);
            time.setGravity(Gravity.CENTER);
            time.setSingleLine(true);
            if (status.isEmpty()) time.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            boolean timed = active && !member.optBoolean("computer") && !delegated && !reconnecting && !disconnected
                    && state.optInt("undoRequester", -1) < 0;
            ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            progress.setMax(60);
            progress.setVisibility(timed ? View.VISIBLE : View.INVISIBLE);
            LinearLayout.LayoutParams meter = new LinearLayout.LayoutParams(-1, dp(3));
            meter.setMargins(dp(3), dp(1), dp(3), 0);
            badge.addView(progress, meter);
            if (timed) {
                turnCountdown = time;
                turnProgress = progress;
                updateTurnCountdown();
            }
        }
    }

    private void showSeatDetails(JSONObject player, String name, boolean ownSeat, String status) {
        String details = (ownSeat ? "你的座位\n" : "") + "手牌 " + player.optInt("count")
                + " 张\n累计 " + player.optInt("total") + " 点";
        if (!status.isEmpty()) details += "\n" + status;
        showGameDialog(gameDialog(name, details, null, ownSeat ? "关闭" : null, null,
                ownSeat ? "手牌计分" : "关闭", ownSeat ? dialog -> {
                    dialog.dismiss();
                    if (state != null && state.has("hand")) showHandScore();
                } : null));
    }

    private void showHandScore() {
        JSONArray cards = state.optJSONArray("hand");
        java.util.List<Integer> hand = new java.util.ArrayList<>();
        for (int i = 0; i < cards.length(); i++) hand.add(cards.optInt(i));
        int[] counts = Game.rankCounts(hand);
        int[] points = Game.scoreByRank(hand);
        StringBuilder detail = new StringBuilder();
        String[] ranks = {"", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K", "小王", "大王"};
        for (int rank = 1; rank <= 15; rank++) {
            if (counts[rank] == 0) continue;
            if (rank >= 14 && counts[14] == 1 && counts[15] == 1) {
                detail.append("大小王：合计 0 分\n");
                break;
            }
            detail.append(ranks[rank]);
            if (counts[rank] > 1) detail.append(" × ").append(counts[rank]);
            detail.append("：").append(points[rank]).append(" 分\n");
        }
        showGameDialog(gameDialog("你的手牌分 · " + Game.score(hand) + " 分",
                detail.length() == 0 ? "手上没有牌" : detail.toString().trim(),
                null, null, null, "关闭", null));
    }

    private void renderBoard(int rowHeight, boolean animate) {
        LinearLayout felt = new LinearLayout(this);
        felt.setOrientation(LinearLayout.VERTICAL);
        felt.setPadding(dp(7), dp(7), dp(7), dp(7));
        felt.setBackground(LobbyArt.matchFelt(getResources().getDisplayMetrics().density, true));
        content.addView(felt, new LinearLayout.LayoutParams(-1, -2));
        JSONArray board = state.optJSONArray("board");
        int boardClaim = state.optInt("boardClaim", -1);
        JSONArray legal = disconnected || isDelegated(state) || state.optInt("undoRequester", -1) >= 0
                ? null : state.optJSONArray("placeable");
        float density = getResources().getDisplayMetrics().density;
        int tileHeight = dp(Math.min(rowHeight - 5, Math.max(28,
                (getResources().getConfiguration().screenWidthDp - 58) * 2 / 13)));
        for (int suit = 0; suit < 4; suit++) {
            JSONArray cards = board.optJSONArray(suit);
            LinearLayout line = row(felt);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setBaselineAligned(false);
            line.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(rowHeight)));
            boolean redSuit = suit % 2 == 1;
            TextView marker = label(line, SUITS[suit] + "\ufe0e", 16, redSuit ? 0xffffa9a3 : GOLD);
            marker.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams markerParams = new LinearLayout.LayoutParams(dp(23), dp(23));
            markerParams.rightMargin = dp(4);
            marker.setLayoutParams(markerParams);
            marker.setBackground(panel(redSuit ? 0xff65313a : 0xff345447,
                    redSuit ? 0xff341a21 : 0xff152b23, redSuit ? 0xff946575 : GOLD_DIM, 14));
            marker.setPadding(0, 0, 0, 0);
            for (int rank = 0; rank < 13; rank++) {
                int id = suit * 13 + rank;
                if (containsCard(cards, id)) {
                    TextView tile = card(line, id, false, false, id == latestPlaced || id == boardClaim);
                    if (id == boardClaim) tile.setContentDescription(cardName(id) + "，当前可顶的桌面牌");
                    LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(0, tileHeight, 1);
                    tileParams.setMargins(dp(1), 0, dp(1), 0);
                    tile.setLayoutParams(tileParams);
                    if (animate && id == latestPlaced) {
                        tile.setAlpha(.65f);
                        tile.setTranslationY(-dp(5));
                        tile.animate().alpha(1f).translationY(0).setDuration(210).start();
                    }
                } else {
                    TextView slot = label(line, rank == 6 ? "7" : "·", 12, rank == 6 ? GOLD : 0xff74957f);
                    slot.setGravity(Gravity.CENTER);
                    slot.setLayoutParams(new LinearLayout.LayoutParams(0, tileHeight, 1));
                    slot.setPadding(0, 0, 0, 0);
                    if (legal != null && containsCard(legal, id) && (selected < 0 || selected == id)) {
                        slot.setText(cardName(id).substring(1));
                        slot.setTextColor(INK);
                        slot.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                        slot.setBackground(LobbyArt.matchSlot(density, true));
                        if (selected == id && !confirmingStop()) {
                            slot.setContentDescription("贴到 " + cardName(id) + " 落点");
                            slot.setOnClickListener(view -> move("place"));
                            line.post(() -> {
                                android.graphics.Rect hit = new android.graphics.Rect();
                                slot.getHitRect(hit);
                                hit.inset(-dp(8), -dp(4));
                                line.setTouchDelegate(new android.view.TouchDelegate(hit, slot));
                            });
                        }
                    } else if (rank == 6) {
                        slot.setTypeface(Typeface.create("serif", Typeface.BOLD));
                        slot.setBackground(LobbyArt.matchSlot(density, false));
                    }
                }
            }
        }
    }

    private void actions(LinearLayout controls, String phase, boolean available) {
        available = available && !submittingMove && pendingCommand == null;
        JSONArray placeable = state.optJSONArray("placeable");
        boolean selectedPlacement = containsCard(placeable, selected);
        boolean canDrawOrStop = available && (phase.equals("READY") || phase.equals("BONUS"));
        LinearLayout line = row(controls);
        if (confirmingStop()) {
            matchAction(line, "返回", false, () -> {
                stopConfirmation = null;
                refresh();
            });
            matchAction(line, "确认叫停", true, () -> {
                if (confirmingStop()) move("stop");
            });
        } else if (available && (phase.equals("PAIR") || phase.equals("FOURTH"))) {
            boolean pair = phase.equals("PAIR");
            matchAction(line, pair ? "两张顶牌" : "第四张顶牌", true, () -> move(pair ? "pair" : "fourth"));
            matchAction(line, "跳过", false, () -> move("pass"));
        } else {
            fixedAction(line, phase.equals("BONUS") ? "补摸" : "摸牌", "draw",
                    canDrawOrStop, !selectedPlacement);
            fixedAction(line, "贴牌", "place", available && selectedPlacement, true);
            fixedAction(line, "弃牌", "discard", available && phase.equals("PLAY") && Game.canDiscard(selected), true);
            fixedAction(line, "叫停", "stop", canDrawOrStop, false);
        }
    }

    private void fixedAction(LinearLayout line, String title, String action, boolean enabled, boolean primary) {
        Button control = matchAction(line, title, enabled && primary, () -> {
            if (action.equals("stop")) {
                if (submittingMove || pendingCommand != null) return;
                stopConfirmation = state;
                refresh();
            } else move(action);
        });
        control.setCompoundDrawables(null, null, null, null);
        control.setPadding(0, 0, 0, 0);
        control.setEnabled(enabled);
        control.setAlpha(enabled ? 1f : .56f);
    }

    private Button matchAction(LinearLayout line, String title, boolean primary, Runnable click) {
        Button control = button(line, title, primary, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(49), 1);
        params.setMargins(dp(2), 0, dp(2), 0);
        control.setLayoutParams(params);
        control.setBackground(menuRipple(LobbyArt.matchButton(getResources().getDisplayMetrics().density, primary)));
        LobbyMotion.addPressFeedback(control);
        if (title.equals("摸牌")) {
            control.setCompoundDrawables(lobbyIcon(LobbyArt.Symbol.CARDS, 20), null, null, null);
        }
        return control;
    }

    private boolean containsCard(JSONArray cards, int card) {
        for (int i = 0; i < cards.length(); i++) {
            if (cards.optInt(i) == card) return true;
        }
        return false;
    }

    private String cardName(int card) {
        if (card >= 52) return card == 52 ? "小王" : "大王";
        String[] ranks = {"", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K"};
        return SUITS[card / 13] + ranks[Game.rank(card)];
    }

    private TextView card(LinearLayout line, int card, boolean inHand, boolean selectable, boolean highlight) {
        int color = card == 53 || (card < 52 && card / 13 % 2 == 1) ? 0xffa63136 : 0xff182321;
        boolean picked = selectable && selected == card;
        String face = card >= 52 ? cardName(card) : cardName(card).substring(1) + "\n" + SUITS[card / 13] + "\ufe0e";
        TextView tile = label(line, face, inHand ? 17 : 12, color);
        tile.setContentDescription(cardName(card));
        tile.setTypeface(Typeface.create("serif", Typeface.BOLD));
        tile.setIncludeFontPadding(false);
        tile.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(inHand ? 47 : 27), dp(inHand ? 64 : 36));
        params.setMargins(0, dp(picked ? 0 : 5), dp(inHand ? 4 : 2), dp(picked ? 5 : 0));
        tile.setLayoutParams(params);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(panel(picked ? 0xffffd48b : 0xfffff4dd, picked ? 0xfff2bd67 : 0xffebd6b5,
                picked ? 0xff873d23 : highlight ? 0xffe49a27 : 0xffbba073, inHand ? 7 : 4));
        if (inHand) tile.setElevation(dp(picked ? 4 : 2));
        if (selectable) tile.setOnClickListener(view -> {
            if (submittingMove || pendingCommand != null || confirmingStop()) return;
            selected = selected == card ? -1 : card;
            rendered = state.toString() + selected + disconnected;
            refresh();
        });
        return tile;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    @Override public void onBackPressed() {
        if (confirmingStop()) {
            stopConfirmation = null;
            refresh();
        } else if (room != null || host != null) requestLeave();
        else if (endgame != null) showChallenges();
        else if (practice != null) showRules();
        else if (rulesVisible) showMenu();
        else super.onBackPressed();
    }

    @Override public void onDestroy() {
        session++;
        if (advertisedRoom != null) advertisedRoom.close();
        if (roomBrowser != null) roomBrowser.close();
        photoCallback = null;
        handler.removeCallbacks(pulse);
        if (room != null) room.close();
        if (closingRoom != null) closingRoom.close();
        if (feedbackTone != null) feedbackTone.release();
        network.shutdownNow();
        super.onDestroy();
    }
}

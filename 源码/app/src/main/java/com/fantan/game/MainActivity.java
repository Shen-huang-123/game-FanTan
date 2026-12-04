package com.fantan.game;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int INK = 0xffe5edde, MUTED = 0xffa9baac, TABLE = 0xff102c25;
    private static final String[] SUITS = {"♠", "♥", "♣", "♦"};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private LinearLayout content;
    private Room room;
    private JSONObject state;
    private String host, token, rendered = "";
    private int count = 4, selected = -1, session;
    private boolean busy, disconnected;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(TABLE);
        getWindow().setNavigationBarColor(TABLE);
        showMenu();
        handler.postDelayed(pulse, 450);
    }

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (room != null) {
                room.tick();
                local("");
            } else if (host != null && !busy) {
                remote(false, "");
            }
            handler.postDelayed(this, 450);
        }
    };

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private void page() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(TABLE);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(14), dp(20), dp(22));
        scroll.addView(content);
        setContentView(scroll);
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

    private void button(LinearLayout parent, String caption, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(caption);
        button.setTextSize(14);
        button.setOnClickListener(view -> click.run());
        parent.addView(button);
    }

    private LinearLayout rail() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        content.addView(scroll);
        LinearLayout line = new LinearLayout(this);
        scroll.addView(line);
        return line;
    }

    private void leave() {
        session++;
        if (room != null) room.close();
        room = null;
        host = token = null;
        state = null;
        selected = -1;
        busy = disconnected = false;
        rendered = "";
        showMenu();
    }

    private void showMenu() {
        page();
        heading("贴7");
        label(content, "选桌人数", 16, MUTED);
        LinearLayout choices = row(content);
        for (int i = 2; i <= 6; i++) {
            final int seats = i;
            button(choices, i == count ? "● " + i : String.valueOf(i), () -> {
                count = seats;
                showMenu();
            });
            View child = choices.getChildAt(choices.getChildCount() - 1);
            child.setLayoutParams(new LinearLayout.LayoutParams(0, dp(48), 1));
            child.setPadding(0, 0, 0, 0);
            child.setMinimumWidth(0);
        }
        button(content, "单机开局", () -> create(false));
        button(content, "创建局域网房间", () -> create(true));
        label(content, "加入局域网房间", 18, INK);
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("房主的 IPv4 地址");
        input.setHintTextColor(MUTED);
        input.setTextColor(INK);
        content.addView(input);
        button(content, "加入房间", () -> {
            if (busy) return;
            String address = input.getText().toString().trim();
            if (!validAddress(address)) {
                toast("请输入房主的 IPv4 地址");
                return;
            }
            host = address;
            token = UUID.randomUUID().toString();
            remote(true, "");
        });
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
        if (busy) return;
        try {
            room = new Room(count, online);
            local("");
        } catch (Exception error) {
            toast("无法创建房间：" + error.getMessage());
        }
    }

    private void local(String move) {
        try {
            accept(room.host(move, selected, state == null ? 0 : state.optInt("round"),
                    state == null ? -1 : state.optLong("revision", -1)));
        } catch (JSONException error) {
            toast(error.getMessage());
        }
    }

    private void remote(boolean join, String move) {
        if (busy) return;
        JSONObject command = new JSONObject();
        try {
            command.put("protocol", Room.PROTOCOL).put("token", token).put("join", join).put("action", move).put("card", selected)
                    .put("round", state == null ? 0 : state.optInt("round"))
                    .put("revision", state == null ? -1 : state.optLong("revision", -1));
        } catch (JSONException error) {
            toast(error.getMessage());
            return;
        }
        busy = true;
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
                if (reply != null && !reply.has("error") && reply.optInt("protocol") == Room.PROTOCOL) {
                    disconnected = false;
                    accept(reply);
                } else if (join) {
                    host = token = null;
                    toast(reply == null ? "连接失败，请检查 IP 和 Wi-Fi" : reply.optString("error", "请与房主使用同一版本"));
                } else if (!move.isEmpty()) {
                    toast(reply == null ? "连接中断，正在重连" : reply.optString("error"));
                }
                if (!join && reply == null && !disconnected) {
                    disconnected = true;
                    refresh();
                }
            });
        });
    }

    private void accept(JSONObject update) {
        if (state != null && (state.optInt("round") != update.optInt("round")
                || state.optInt("turn") != update.optInt("turn")
                || !state.optString("phase").equals(update.optString("phase"))
                || !state.optString("hand").equals(update.optString("hand")))) selected = -1;
        state = update;
        String key = update.toString() + selected + disconnected;
        if (!key.equals(rendered)) {
            rendered = key;
            refresh();
        }
    }

    private void move(String name) {
        if (room != null) local(name);
        else remote(false, name);
    }

    private void refresh() {
        if (state == null) return;
        page();
        LinearLayout title = row(content);
        label(title, "贴7  ", 24, INK);
        button(title, "退出", this::leave);
        if (disconnected) label(content, "连接中断 · 正在重连", 16, 0xffffbd80);
        if (state.optBoolean("lobby")) {
            heading("局域网房间");
            label(content, "已加入 " + state.optInt("joined") + " / " + state.optInt("capacity"), 19, INK);
            if (room != null) {
                label(content, "房主 IP  " + Room.addresses(), 16, MUTED);
                label(content, "请让好友连接同一 Wi-Fi，再输入这个地址。空位由电脑补齐。", 15, MUTED);
                button(content, "开始游戏", () -> { room.start(); local(""); });
            } else label(content, "等待房主开局", 16, MUTED);
            return;
        }

        int seat = state.optInt("seat"), turn = state.optInt("turn");
        String phase = state.optString("phase");
        label(content, "第 " + state.optInt("round") + " 局   ·   牌堆 " + state.optInt("remaining"), 16, MUTED);
        JSONArray players = state.optJSONArray("players");
        LinearLayout seats = rail();
        for (int i = 0; i < players.length(); i++) {
            JSONObject player = players.optJSONObject(i);
            String name = i == seat ? "你" : "玩家 " + (i + 1);
            String details = player.has("score") ? player.optInt("score") + " 分" : player.optInt("count") + " 张";
            TextView badge = label(seats, name + "  " + details + "\n累计 " + player.optInt("total") + " 点", 14, INK);
            badge.setPadding(dp(10), dp(8), dp(10), dp(8));
            badge.setBackground(shape(turn == i && !phase.equals("OVER") ? 0xff42634e : 0xff244237, 6));
        }

        JSONArray board = state.optJSONArray("board");
        for (int suit = 0; suit < 4; suit++) {
            LinearLayout line = rail();
            TextView marker = label(line, SUITS[suit] + "  ", 20, MUTED);
            marker.setMinWidth(dp(34));
            JSONArray cards = board.optJSONArray(suit);
            for (int i = 0; i < cards.length(); i++) card(line, cards.optInt(i), false);
        }

        int discard = state.optInt("discard", -1);
        if (discard >= 0) label(content, "最近弃牌  " + cardName(discard), 15, MUTED);
        if (phase.equals("OVER")) {
            label(content, state.optString("result"), 22, INK);
            if (room != null) button(content, "下一局", () -> { room.start(); local(""); });
            else label(content, "等待房主开始下一局", 15, MUTED);
        } else if (seat == turn && !disconnected) {
            actions(phase);
        } else label(content, "等待玩家 " + (turn + 1), 17, INK);

        label(content, "你的手牌", 16, MUTED);
        JSONArray hand = state.optJSONArray("hand");
        LinearLayout cards = rail();
        for (int i = 0; i < hand.length(); i++) card(cards, hand.optInt(i), phase.equals("PLAY") && seat == turn);
    }

    private void actions(String phase) {
        LinearLayout line = row(content);
        switch (phase) {
            case "READY":
                button(line, "摸牌", () -> move("draw"));
                button(line, "叫停", () -> move("stop"));
                break;
            case "PLAY":
                label(line, selected < 0 ? "选一张手牌" : cardName(selected) + "  ", 16, INK);
                if (selected >= 0) {
                    if (canPlace()) button(line, "贴牌", () -> move("place"));
                    button(line, "弃牌", () -> move("discard"));
                }
                break;
            case "PAIR":
            case "FOURTH":
                button(line, phase.equals("PAIR") ? "两张顶牌" : "第四张顶牌",
                        () -> move(phase.equals("PAIR") ? "pair" : "fourth"));
                button(line, "跳过", () -> move("pass"));
                break;
            default: break;
        }
    }

    private boolean canPlace() {
        if (selected >= 52) return false;
        JSONArray lane = state.optJSONArray("board").optJSONArray(selected / 13);
        if (lane.length() == 0) return Game.rank(selected) == 7 && !state.optBoolean("attached");
        return state.optJSONArray("hand").length() >= 2
                && (selected == lane.optInt(0) - 1 || selected == lane.optInt(lane.length() - 1) + 1);
    }

    private String cardName(int card) {
        if (card >= 52) return card == 52 ? "小王" : "大王";
        String[] ranks = {"", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K"};
        return SUITS[card / 13] + ranks[Game.rank(card)];
    }

    private void card(LinearLayout line, int card, boolean selectable) {
        int color = card == 53 || (card < 52 && card / 13 % 2 == 1) ? 0xffa63136 : 0xff182321;
        TextView tile = label(line, cardName(card), selectable ? 19 : 15, color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(selectable ? 55 : 38), dp(selectable ? 76 : 32));
        params.setMargins(0, dp(2), dp(3), dp(2));
        tile.setLayoutParams(params);
        tile.setGravity(android.view.Gravity.CENTER);
        tile.setBackground(shape(selectable && selected == card ? 0xfff1c976 : 0xfff4efdf, 5));
        if (selectable) tile.setOnClickListener(view -> {
            if (busy) return;
            selected = selected == card ? -1 : card;
            accept(state);
        });
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    @Override public void onBackPressed() {
        if (room != null || host != null) leave();
        else super.onBackPressed();
    }

    @Override public void onDestroy() {
        session++;
        handler.removeCallbacks(pulse);
        if (room != null) room.close();
        network.shutdownNow();
        super.onDestroy();
    }
}

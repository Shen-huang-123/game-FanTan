package com.fantan.game;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

final class Room implements AutoCloseable {
    static final int PORT = 42707;
    static final int PROTOCOL = 2;
    private final String[] tokens;
    private final int[] totals;
    private final boolean online;
    private ServerSocket listener;
    private Game game;
    private int round;
    private boolean closed;

    Room(int count, boolean online) throws IOException {
        this.online = online;
        totals = new int[count];
        tokens = new String[count];
        tokens[0] = UUID.randomUUID().toString();
        if (online) {
            listener = new ServerSocket();
            try {
                listener.setReuseAddress(true);
                listener.bind(new InetSocketAddress(PORT));
            } catch (IOException error) {
                listener.close();
                throw error;
            }
            new Thread(this::listen, "Fantan room").start();
        } else start();
    }

    synchronized void start() {
        if (closed || (game != null && game.phase != Game.Phase.OVER)) return;
        game = new Game(totals);
        game.player = round % totals.length;
        round++;
    }

    synchronized void tick() {
        if (!closed && game != null && game.phase != Game.Phase.OVER && tokens[game.player] == null) {
            game.playComputer();
        }
    }

    synchronized JSONObject host(String action, int card, int expectedRound, long revision) throws JSONException {
        apply(0, action, card, expectedRound, revision);
        return snapshot(0);
    }

    private void apply(int seat, String action, int card, int expectedRound, long revision) throws JSONException {
        if (game == null || action.isEmpty()) return;
        if (expectedRound != round || revision != game.revision || !game.action(seat, action, card)) {
            throw new JSONException("牌局已更新或当前不能执行该操作");
        }
    }

    private synchronized JSONObject request(JSONObject command) throws JSONException {
        if (closed) throw new JSONException("房间已关闭");
        if (command.optInt("protocol") != PROTOCOL) throw new JSONException("请与房主使用同一版本");
        String token = command.getString("token");
        if (token.length() != 36) throw new JSONException("无效的玩家令牌");
        int seat = -1;
        for (int i = 1; i < tokens.length; i++) if (token.equals(tokens[i])) seat = i;
        if (seat < 0 && command.optBoolean("join") && game == null) {
            for (int i = 1; i < tokens.length; i++) {
                if (tokens[i] == null) {
                    tokens[i] = token;
                    seat = i;
                    break;
                }
            }
        }
        if (seat < 0) throw new JSONException(game == null ? "房间已满" : "对局已开始，请创建新房间");
        apply(seat, command.optString("action"), command.optInt("card", -1),
                command.optInt("round"), command.optLong("revision", -1));
        return snapshot(seat);
    }

    private JSONObject snapshot(int seat) throws JSONException {
        int joined = 0;
        for (String token : tokens) if (token != null) joined++;
        JSONObject state = game == null ? new JSONObject() : game.view(seat);
        return state.put("protocol", PROTOCOL).put("seat", seat).put("capacity", tokens.length).put("joined", joined)
                .put("round", round).put("lobby", game == null).put("online", online);
    }

    private void listen() {
        while (!listener.isClosed()) {
            try (Socket socket = listener.accept()) {
                socket.setSoTimeout(1200);
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                JSONObject reply;
                try {
                    reply = request(new JSONObject(in.readUTF()));
                } catch (JSONException error) {
                    reply = new JSONObject();
                    reply.put("error", error.getMessage());
                }
                out.writeUTF(reply.toString());
            } catch (IOException | JSONException ignored) {
                // A failed peer request does not close the room.
            }
        }
    }

    static JSONObject exchange(String host, JSONObject request) throws IOException, JSONException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, PORT), 1500);
            socket.setSoTimeout(2000);
            new DataOutputStream(socket.getOutputStream()).writeUTF(request.toString());
            return new JSONObject(new DataInputStream(socket.getInputStream()).readUTF());
        }
    }

    static String addresses() {
        try {
            StringBuilder result = new StringBuilder();
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) continue;
                for (java.net.InetAddress ip : Collections.list(network.getInetAddresses())) {
                    if (ip instanceof Inet4Address && !ip.isLinkLocalAddress()) {
                        if (result.length() > 0) result.append(" / ");
                        result.append(ip.getHostAddress());
                    }
                }
            }
            if (result.length() > 0) return result.toString();
        } catch (IOException ignored) { }
        return "未检测到局域网 IPv4";
    }

    @Override public synchronized void close() {
        closed = true;
        if (listener != null) {
            try { listener.close(); } catch (IOException ignored) { }
        }
    }
}

package com.fantan.game;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Room implements AutoCloseable {
    static final int PORT = 42707;
    static final int PROTOCOL = 18;
    private static final int UNDO_LIMIT = 3;
    private static final long VOTE_LIMIT_MS = 20_000;
    private static final long TURN_LIMIT_MS = 60_000;
    private static final long PEER_SILENCE_MS = 5000;
    private long timedWindow = -1, turnDueAt;
    private static final long COMPUTER_STEP_MS = 1050;
    private static final long COMPUTER_CARD_MS = 1250;
    private long computerDueAt, computerRevision = -1;
    static final int AVATARS = 4;
    static final int CUSTOM_AVATAR = AVATARS;
    static final int MAX_AVATAR_TEXT = 8000;
    static final int NAME_LIMIT = 12;
    private final String[] tokens;
    private final long[] peerSeenAt;
    private final String[] names;
    private final String[] photos;
    private final int[] avatars;
    private final boolean[] ready;
    private final boolean[] delegated;
    private final Game[] undoPoints;
    private final boolean[] votes;
    private int undoRequests, undoRequester = -1;
    private long voteDueAt;
    private String undoResult = "";
    private final int[] totals;
    private final boolean online;
    private final boolean fastComputers;
    private String roomId = UUID.randomUUID().toString();
    private Long dealSeed = UUID.randomUUID().getLeastSignificantBits() & Long.MAX_VALUE;
    private long pausedAt = -1;
    private ServerSocket listener;
    private Game game;
    private JSONArray standings;
    private int round;
    private int roundStarter;
    private boolean closed;

    Room(int count, boolean online) throws IOException {
        this(count, online, false);
    }

    Room(int count, boolean online, boolean fastComputers) throws IOException {
        this.online = online;
        this.fastComputers = fastComputers;
        totals = new int[count];
        tokens = new String[count];
        peerSeenAt = new long[count];
        names = new String[count];
        photos = new String[count];
        avatars = new int[count];
        ready = new boolean[count];
        delegated = new boolean[count];
        undoPoints = new Game[count];
        votes = new boolean[count];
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
        }
    }

    private boolean waiting() {
        return game == null || game.phase == Game.Phase.OVER;
    }

    synchronized void pauseSolo() {
        if (!online && pausedAt < 0) pausedAt = clockMillis();
    }

    synchronized void setDealSeed(long seed) {
        if (game != null) throw new IllegalStateException("牌局已经开始");
        dealSeed = seed;
    }

    synchronized void resumeSolo() {
        if (pausedAt < 0) return;
        long offlineTime = clockMillis() - pausedAt;
        turnDueAt += offlineTime;
        computerDueAt += offlineTime;
        pausedAt = -1;
    }

    synchronized JSONObject soloSave() throws JSONException {
        if (online || game == null || standings != null) return null;
        long now = pausedAt >= 0 ? pausedAt : clockMillis();
        JSONObject save = new JSONObject().put("format", 1).put("id", roomId).put("round", round)
                .put("roundStarter", roundStarter)
                .put("fast", fastComputers).put("totals", new JSONArray(totals)).put("game", game.save())
                .put("ready", ready[0]).put("delegated", delegated[0]).put("undoRequests", undoRequests)
                .put("timeLeft", Math.max(0, turnDueAt - now)).put("avatar", avatars[0])
                .put("name", names[0] == null ? "" : names[0]).put("photo", photos[0] == null ? "" : photos[0]);
        if (undoPoints[0] != null) save.put("undo", undoPoints[0].save());
        if (dealSeed != null) save.put("dealSeed", dealSeed);
        return save;
    }

    static Room restoreSolo(JSONObject save) throws IOException, JSONException {
        JSONArray points = save.getJSONArray("totals");
        if (save.getInt("format") != 1 || points.length() < 2 || points.length() > 6) {
            throw new JSONException("存档格式不兼容");
        }
        Room room = new Room(points.length(), false, save.optBoolean("fast"));
        room.roomId = save.getString("id");
        room.round = save.getInt("round");
        room.roundStarter = save.optInt("roundStarter", (room.round - 1) % points.length());
        room.dealSeed = save.has("dealSeed") ? save.getLong("dealSeed") : null;
        for (int i = 0; i < points.length(); i++) room.totals[i] = points.getInt(i);
        room.game = new Game(save.getJSONObject("game"), room.totals);
        room.ready[0] = save.getBoolean("ready");
        room.delegated[0] = save.getBoolean("delegated");
        room.undoRequests = save.getInt("undoRequests");
        room.updateProfile(0, save.getString("name"), save.getInt("avatar"), save.getString("photo"));
        room.timedWindow = room.game.turnWindow;
        room.turnDueAt = clockMillis() + Math.max(0, Math.min(TURN_LIMIT_MS, save.getLong("timeLeft")));
        if (save.has("undo")) room.undoPoints[0] = new Game(save.getJSONObject("undo"), room.totals);
        return room;
    }

    private boolean canStart() {
        if (closed || standings != null || !waiting()) return false;
        for (int i = 0; i < tokens.length; i++) {
            if (tokens[i] != null && !ready[i]) return false;
        }
        return true;
    }

    private void start() {
        roundStarter = game == null ? 0 : game.nextStarter(roundStarter);
        String[] roundNames = new String[tokens.length];
        for (int i = 0; i < tokens.length; i++) roundNames[i] = displayName(i);
        game = dealSeed == null ? new Game(totals, roundNames)
                : new Game(totals, roundNames, new java.util.Random(dealSeed + 0x9e3779b97f4a7c15L * round));
        computerRevision = -1;
        timedWindow = -1;
        game.player = roundStarter;
        round++;
        Arrays.fill(ready, false);
        Arrays.fill(delegated, false);
        Arrays.fill(undoPoints, null);
        undoRequests = 0;
        undoRequester = -1;
        undoResult = "";
    }

    private boolean automated(int seat) {
        return tokens[seat] == null || delegated[seat];
    }

    synchronized void tick(long now) {
        if (pausedAt >= 0) return;
        if (undoRequester >= 0) {
            if (now >= voteDueAt) finishVote(now, "悔牌投票超时", false);
            return;
        }
        checkTurnDeadline(now);
        if (closed || waiting() || !automated(game.player)) {
            computerRevision = -1;
            return;
        }
        if (computerRevision != game.revision) {
            scheduleComputer(now);
        } else if (now >= computerDueAt) {
            game.playComputer(tokens[game.player] == null);
            scheduleComputer(now);
        }
    }

    static long clockMillis() {
        return System.nanoTime() / 1_000_000;
    }

    void checkTurnDeadline(long now) {
        if (closed || waiting() || undoRequester >= 0) return;
        syncTurnDeadline(now);
        if (!automated(game.player) && now >= turnDueAt) {
            game.expireTurn();
            syncTurnDeadline(now);
        }
    }

    private void syncTurnDeadline(long now) {
        if (timedWindow != game.turnWindow) {
            timedWindow = game.turnWindow;
            turnDueAt = now + TURN_LIMIT_MS;
        }
    }

    private void scheduleComputer(long now) {
        computerRevision = game.revision;
        long delay = game.moveCard >= 0 ? COMPUTER_CARD_MS : COMPUTER_STEP_MS;
        if (fastComputers) {
            boolean claim = game.moveKind.equals("pair") || game.moveKind.equals("fourth");
            delay = claim ? 1500 : game.moveCard >= 0 ? 650 : 450;
        }
        computerDueAt = now + delay;
    }

    synchronized JSONObject host(String action, int card, int expectedRound, long revision,
                                 String name, int avatar, String photo) throws JSONException {
        if (waiting()) updateProfile(0, name, avatar, photo);
        apply(0, action, card, expectedRound, revision);
        return snapshot(0);
    }

    synchronized JSONObject publicHistory(int expectedRound) throws JSONException {
        if (closed || game == null || round != expectedRound) throw new JSONException("本局已切换");
        return new JSONObject().put("round", round).put("history", new JSONArray(game.history))
                .put("names", new JSONArray(Arrays.asList(game.names)));
    }

    static String cleanName(String name) {
        String cleaned = name.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", "").trim();
        if (cleaned.codePointCount(0, cleaned.length()) <= NAME_LIMIT) return cleaned;
        return cleaned.substring(0, cleaned.offsetByCodePoints(0, NAME_LIMIT)).trim();
    }

    private void updateProfile(int seat, String name, int avatar, String photo) {
        names[seat] = cleanName(name);
        if (avatar >= 0 && avatar < AVATARS) {
            avatars[seat] = avatar;
            photos[seat] = null;
        } else if (avatar == CUSTOM_AVATAR) {
            if (photo.equals(photos[seat])) return;
            if (photo.length() >= 4 && photo.length() <= MAX_AVATAR_TEXT
                    && photo.length() % 4 == 0 && photo.matches("[A-Za-z0-9+/]+={0,2}")) {
                avatars[seat] = avatar;
                photos[seat] = photo;
            }
        }
    }

    private String displayName(int seat) {
        if (tokens[seat] == null) return "电脑 " + (seat + 1);
        return names[seat] == null || names[seat].isEmpty()
                ? String.format(Locale.ROOT, "用户%03d", seat + 1) : names[seat];
    }

    private void finishVote(long now, String result, boolean approved) {
        if (approved) {
            Game checkpoint = undoPoints[undoRequester];
            for (int i = 0; i < undoPoints.length; i++) {
                if (undoPoints[i] != null && undoPoints[i].revision >= checkpoint.revision) undoPoints[i] = null;
            }
            long nextRevision = game.revision + 1;
            game = checkpoint;
            game.remember(undoRequester, "rollback", -1);
            game.revision = nextRevision;
            timedWindow = -1;
            syncTurnDeadline(now);
        } else {
            turnDueAt += now - (voteDueAt - VOTE_LIMIT_MS);
            game.revision++;
        }
        computerRevision = -1;
        undoRequester = -1;
        undoResult = result;
    }

    private void approveIfUnanimous(long now) {
        for (boolean voted : votes) if (!voted) return;
        finishVote(now, "全票通过，已回档", true);
    }

    private void vote(int seat, String action, long revision, long now) throws JSONException {
        if (revision != game.revision) throw new JSONException("牌局已更新，请重试");
        if (action.equals("undo")) {
            if (undoRequester >= 0 || undoPoints[seat] == null || undoRequests >= UNDO_LIMIT) {
                throw new JSONException("当前无法申请悔牌");
            }
            syncTurnDeadline(now);
            undoRequests++;
            undoRequester = seat;
            voteDueAt = now + VOTE_LIMIT_MS;
            game.revision++;
            undoResult = "";
            for (int i = 0; i < votes.length; i++) votes[i] = i == seat || tokens[i] == null;
            approveIfUnanimous(now);
            return;
        }
        if (undoRequester < 0 || seat == undoRequester || votes[seat]) throw new JSONException("当前无法投票");
        if (action.equals("undoNo")) finishVote(now, "悔牌未通过", false);
        else {
            votes[seat] = true;
            approveIfUnanimous(now);
        }
    }

    private void apply(int seat, String action, int card, int expectedRound, long revision) throws JSONException {
        long now = clockMillis();
        if (undoRequester >= 0 && now >= voteDueAt) finishVote(now, "悔牌投票超时", false);
        if (action.isEmpty()) return;
        if (standings != null) throw new JSONException("本场已结束");
        if (action.equals("endSession")) {
            if (seat != 0 || game == null || !waiting() || expectedRound != round) {
                throw new JSONException("房主可在本局结算后结束整场");
            }
            finishSession();
            return;
        }
        if (!waiting() && expectedRound == round
                && (action.equals("undo") || action.equals("undoYes") || action.equals("undoNo"))) {
            vote(seat, action, revision, now);
            return;
        }
        if (undoRequester >= 0) throw new JSONException("请等待悔牌投票结束");
        checkTurnDeadline(now);
        if (expectedRound == round && waiting()) {
            if (action.equals("ready") || action.equals("unready")) {
                ready[seat] = action.equals("ready");
                return;
            }
            if (action.equals("start")) {
                if (seat != 0) throw new JSONException("请等待房主开局");
                if (!canStart()) throw new JSONException("还有玩家未准备");
                start();
                syncTurnDeadline(now);
                return;
            }
        }
        if (!waiting() && expectedRound == round && (action.equals("delegate") || action.equals("resume"))) {
            boolean enabled = action.equals("delegate");
            if (delegated[seat] != enabled) {
                delegated[seat] = enabled;
                long previousRevision = game.revision++;
                if (game.player == seat) {
                    computerRevision = -1;
                    timedWindow = -1;
                    syncTurnDeadline(now);
                } else if (computerRevision == previousRevision) {
                    computerRevision = game.revision;
                }
            }
            return;
        }
        if (waiting() || expectedRound != round || delegated[seat] || revision != game.revision) {
            throw new JSONException("牌局已更新或当前不能执行该操作");
        }
        Game checkpoint = action.equals("place") || action.equals("discard")
                || action.equals("pair") || action.equals("fourth") ? new Game(game) : null;
        if (!game.action(seat, action, card)) throw new JSONException("牌局已更新或当前不能执行该操作");
        if (checkpoint != null) undoPoints[seat] = checkpoint;
        syncTurnDeadline(now);
    }

    private void finishSession() throws JSONException {
        Integer[] order = new Integer[totals.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Integer.compare(totals[b], totals[a]));
        JSONArray result = new JSONArray();
        int rank = 0;
        for (int i = 0; i < order.length; i++) {
            int seat = order[i];
            if (i == 0 || totals[seat] != totals[order[i - 1]]) rank = i + 1;
            result.put(new JSONObject().put("seat", seat).put("rank", rank)
                    .put("name", game.names[seat]).put("total", totals[seat]));
        }
        standings = result;
    }

    private synchronized JSONObject request(JSONObject command) throws JSONException {
        if (closed) return new JSONObject().put("error", "房主已关闭房间").put("seatLost", true);
        if (command.optInt("protocol") != PROTOCOL) throw new JSONException("请与房主使用同一版本");
        if (command.optString("action").equals("describe")) {
            int joined = 0;
            for (String member : tokens) if (member != null) joined++;
            return new JSONObject().put("protocol", PROTOCOL).put("name", displayName(0))
                    .put("joined", joined).put("capacity", tokens.length).put("started", game != null);
        }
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
        if (seat < 0) {
            if (command.optBoolean("join")) throw new JSONException(game == null ? "房间已满" : "对局已开始，请创建新房间");
            return new JSONObject().put("error", "原座位已失效，请重新加入房间").put("seatLost", true);
        }
        peerSeenAt[seat] = clockMillis();
        if (command.optString("action").equals("history")) return publicHistory(command.optInt("round"));
        if (command.optString("action").equals("leave")) {
            if (undoRequester >= 0) finishVote(clockMillis(), "玩家退出，悔牌未通过", false);
            undoPoints[seat] = null;
            tokens[seat] = null;
            names[seat] = null;
            avatars[seat] = 0;
            photos[seat] = null;
            ready[seat] = false;
            delegated[seat] = false;
            return new JSONObject().put("protocol", PROTOCOL);
        }
        if (waiting() && command.has("name")) {
            updateProfile(seat, command.optString("name"), command.optInt("avatar", avatars[seat]),
                    command.optString("photo"));
        }
        apply(seat, command.optString("action"), command.optInt("card", -1),
                command.optInt("round"), command.optLong("revision", -1));
        return snapshot(seat);
    }

    synchronized boolean announceClosure() {
        if (!online || closed) return false;
        for (int seat = 1; seat < tokens.length; seat++) {
            if (tokens[seat] == null) continue;
            closed = true;
            return true;
        }
        return false;
    }

    private JSONObject snapshot(int seat) throws JSONException {
        long now = clockMillis();
        int joined = 0;
        JSONArray members = new JSONArray();
        for (int i = 0; i < tokens.length; i++) {
            boolean computer = tokens[i] == null;
            if (!computer) joined++;
            members.put(new JSONObject().put("name", displayName(i))
                    .put("avatar", computer ? 1 + (i - 1) % (AVATARS - 1) : avatars[i])
                    .put("computer", computer).put("delegated", !waiting() && delegated[i])
                    .put("reconnecting", i != 0 && !computer && now - peerSeenAt[i] >= PEER_SILENCE_MS)
                    .put("ready", computer || ready[i])
                    .put("photo", photos[i]));
        }
        JSONObject state = game == null ? new JSONObject() : game.view(seat);
        if (game != null && waiting() && standings == null) state.put("nextStarter", game.nextStarter(roundStarter));
        if (standings != null) {
            state.put("standings", standings);
            if (!online && dealSeed != null) state.put("dealCode", "F1-" + totals.length + "-" + Long.toHexString(dealSeed));
        }
        if (undoRequester >= 0) {
            state.put("voteSeconds", Math.max(0, (voteDueAt - clockMillis() + 999) / 1000));
            state.put("voted", votes[seat]);
            int approved = 0;
            for (boolean voted : votes) if (voted) approved++;
            state.put("undoApproved", approved - 1);
        } else if (!closed && !waiting() && !automated(game.player)) {
            syncTurnDeadline(now);
            state.put("turnSeconds", Math.max(0, (turnDueAt - now + 999) / 1000));
        }
        state.put("undoRequester", undoRequester).put("undoRemaining", UNDO_LIMIT - undoRequests)
                .put("undoResult", undoResult)
                .put("canUndo", !waiting() && undoRequester < 0 && undoRequests < UNDO_LIMIT && undoPoints[seat] != null);
        return state.put("protocol", PROTOCOL).put("roomId", roomId).put("seat", seat).put("capacity", tokens.length).put("joined", joined)
                .put("round", round).put("lobby", game == null).put("online", online)
                .put("members", members).put("canStart", canStart());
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
        return exchange(host, request, 1500, 2000);
    }

    static JSONObject describe(String host) throws IOException, JSONException {
        return exchange(host, new JSONObject().put("protocol", PROTOCOL).put("action", "describe"), 450, 650);
    }

    private static JSONObject exchange(String host, JSONObject request, int connectTimeout, int readTimeout)
            throws IOException, JSONException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, PORT), connectTimeout);
            socket.setSoTimeout(readTimeout);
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

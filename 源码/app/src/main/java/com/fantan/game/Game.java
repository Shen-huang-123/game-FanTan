package com.fantan.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Game {
    enum Phase { READY, BONUS, PLAY, PAIR, FOURTH, OVER }
    final int[] totals;
    final int[] startingTotals;
    final List<JSONObject> history = new ArrayList<>();
    final String[] names;
    final List<List<Integer>> hands = new ArrayList<>();
    final List<Integer> deck = new ArrayList<>();
    final int[] low = new int[4], high = new int[4];
    Phase phase = Phase.OVER;
    int player, discarded = -1, original, pair, passes;
    private int placedClaim = -1;
    int moveSeat = -1, moveCard = -1;
    String moveKind = "";
    int caller = -1;
    String result = "";
    long revision;
    long turnWindow;

    Game(int[] totals, String[] names) {
        this(totals, names, new Random());
    }

    Game(int[] totals, String[] names, Random random) {
        this.totals = totals;
        startingTotals = totals.clone();
        this.names = names;
        for (int ignored : totals) hands.add(new ArrayList<>());
        for (int card = 0; card < 54; card++) deck.add(card);
        Collections.shuffle(deck, random);
        for (int i = 0; i < 6; i++) for (List<Integer> hand : hands) hand.add(take());
        phase = Phase.READY;
    }

    Game(Game source) {
        totals = source.totals;
        startingTotals = source.startingTotals;
        names = source.names;
        for (List<Integer> hand : source.hands) hands.add(new ArrayList<>(hand));
        deck.addAll(source.deck);
        history.addAll(source.history);
        System.arraycopy(source.low, 0, low, 0, low.length);
        System.arraycopy(source.high, 0, high, 0, high.length);
        phase = source.phase;
        player = source.player;
        discarded = source.discarded;
        placedClaim = source.placedClaim;
        original = source.original;
        pair = source.pair;
        passes = source.passes;
        moveSeat = source.moveSeat;
        moveCard = source.moveCard;
        moveKind = source.moveKind;
        caller = source.caller;
        result = source.result;
        revision = source.revision;
        turnWindow = source.turnWindow;
    }

    Game(JSONObject saved, int[] totals) throws JSONException {
        this.totals = totals;
        startingTotals = new int[totals.length];
        names = new String[totals.length];
        for (int i = 0; i < totals.length; i++) {
            startingTotals[i] = saved.getJSONArray("starting").getInt(i);
            names[i] = saved.getJSONArray("names").getString(i);
            List<Integer> hand = new ArrayList<>();
            readCards(saved.getJSONArray("hands").getJSONArray(i), hand);
            hands.add(hand);
        }
        readCards(saved.getJSONArray("deck"), deck);
        for (int i = 0; i < 4; i++) {
            low[i] = saved.getJSONArray("low").getInt(i);
            high[i] = saved.getJSONArray("high").getInt(i);
        }
        JSONArray events = saved.getJSONArray("history");
        for (int i = 0; i < events.length(); i++) history.add(events.getJSONObject(i));
        phase = Phase.valueOf(saved.getString("phase"));
        player = saved.getInt("player");
        discarded = saved.getInt("discarded");
        placedClaim = saved.optInt("placedClaim", -1);
        original = saved.getInt("original");
        pair = saved.getInt("pair");
        passes = saved.getInt("passes");
        moveSeat = saved.getInt("moveSeat");
        moveCard = saved.getInt("moveCard");
        moveKind = saved.getString("moveKind");
        caller = saved.getInt("caller");
        result = saved.getString("result");
        revision = saved.getLong("revision");
        turnWindow = saved.getLong("turnWindow");
    }

    private static void readCards(JSONArray cards, List<Integer> result) throws JSONException {
        for (int i = 0; i < cards.length(); i++) result.add(cards.getInt(i));
    }

    JSONObject save() throws JSONException {
        JSONArray cards = new JSONArray();
        for (List<Integer> hand : hands) cards.put(new JSONArray(hand));
        return new JSONObject().put("starting", new JSONArray(startingTotals)).put("names", new JSONArray(names))
                .put("hands", cards).put("deck", new JSONArray(deck)).put("low", new JSONArray(low))
                .put("high", new JSONArray(high)).put("history", new JSONArray(history))
                .put("phase", phase.name()).put("player", player).put("discarded", discarded)
                .put("placedClaim", placedClaim)
                .put("original", original).put("pair", pair).put("passes", passes)
                .put("moveSeat", moveSeat).put("moveCard", moveCard).put("moveKind", moveKind)
                .put("caller", caller).put("result", result).put("revision", revision).put("turnWindow", turnWindow);
    }

    static int rank(int card) { return card >= 52 ? 14 + card - 52 : card % 13 + 1; }

    static boolean canDiscard(int card) {
        return card >= 0 && card < 54 && rank(card) != 7;
    }

    static int score(List<Integer> hand) {
        int score = 0;
        for (int points : scoreByRank(hand)) score += points;
        return score;
    }

    static int[] scoreByRank(List<Integer> hand) {
        int[] counts = rankCounts(hand);
        int[] points = new int[16];
        for (int r = 1; r <= 13; r++) {
            if (counts[r] != 4) points[r] = counts[r] * (r == 7 ? 25 : r);
        }
        if (counts[14] != counts[15]) points[counts[14] == 1 ? 14 : 15] = 30;
        return points;
    }

    static int[] rankCounts(List<Integer> hand) {
        int[] counts = new int[16];
        for (int card : hand) counts[rank(card)]++;
        return counts;
    }

    void remember(int seat, String kind, int card) {
        try {
            history.add(new JSONObject().put("moveSeat", seat).put("moveKind", kind).put("moveCard", card)
                    .put("moveRevision", revision + 1));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    int next(int seat) { return (seat + 1) % hands.size(); }

    int nextStarter(int previousStarter) {
        int starter = next(previousStarter);
        if (caller < 0) return starter;
        int lowest = Integer.MAX_VALUE;
        for (int seat = starter, i = 0; i < hands.size(); i++, seat = next(seat)) {
            int points = score(hands.get(seat));
            if (points < lowest) {
                lowest = points;
                starter = seat;
            }
        }
        return starter;
    }

    private int take() { return deck.remove(deck.size() - 1); }

    private void draw() {
        hands.get(player).add(take());
        phase = deck.isEmpty() ? Phase.OVER : Phase.PLAY;
        if (phase == Phase.OVER) result = "牌黄了 · 累计点数不变";
    }

    boolean canPlace(int card) {
        if (card < 0 || card >= 52) return false;
        int suit = card / 13, r = rank(card);
        if (r == 7) return low[suit] == 0;
        return low[suit] != 0 && (r == low[suit] - 1 || r == high[suit] + 1);
    }

    private boolean canPlaceThisTurn(int card) {
        return canPlace(card) && (phase == Phase.READY || phase == Phase.BONUS
                || (phase == Phase.PLAY && rank(card) == 7));
    }

    private int claimTarget() {
        return placedClaim >= 0 ? placedClaim : discarded;
    }

    int matches(int seat) {
        int targetRank = rank(claimTarget());
        int count = 0;
        for (int card : hands.get(seat)) if (rank(card) == targetRank) count++;
        return count;
    }

    private void readyAfter(int seat) {
        player = next(seat);
        phase = Phase.READY;
        placedClaim = -1;
    }

    private void startClaim(int seat) {
        original = seat;
        player = next(seat);
        phase = Phase.PAIR;
        passes = 0;
    }

    private void awardBonus(int seat) {
        player = seat;
        phase = Phase.BONUS;
        placedClaim = -1;
    }

    private void fourthAfter(int seat) {
        player = next(seat);
        if (placedClaim >= 0 && player == original) player = next(player);
        if (player == pair) awardBonus(original);
    }

    boolean action(int seat, String action, int card) {
        if (seat != player || phase == Phase.OVER) return false;
        Phase previousPhase = phase;
        List<Integer> hand = hands.get(player);
        switch (action) {
            case "draw":
                if (phase != Phase.READY && phase != Phase.BONUS) return false;
                draw();
                break;
            case "stop":
                if (phase != Phase.READY && phase != Phase.BONUS) return false;
                settle();
                break;
            case "place":
                if (!hand.contains(card) || !canPlaceThisTurn(card)) return false;
                int suit = card / 13, r = rank(card);
                hand.remove(Integer.valueOf(card));
                if (r == 7) {
                    low[suit] = high[suit] = 7;
                } else {
                    low[suit] = Math.min(low[suit], r);
                    high[suit] = Math.max(high[suit], r);
                }
                placedClaim = card;
                startClaim(seat);
                break;
            case "discard":
                if (phase != Phase.PLAY || !canDiscard(card)
                        || !hand.remove(Integer.valueOf(card))) return false;
                discarded = card;
                startClaim(seat);
                break;
            case "pass":
                if (phase == Phase.PAIR) {
                    if (++passes == hands.size() - 1) readyAfter(original);
                    else player = next(player);
                } else if (phase == Phase.FOURTH) {
                    fourthAfter(player);
                } else return false;
                break;
            case "pair":
                if (phase != Phase.PAIR || matches(player) < 2) return false;
                removeMatches(hand, 2);
                if (placedClaim >= 0) {
                    // The claim window targets the latest placement, which is still an end card.
                    int claimedSuit = placedClaim / 13;
                    int claimedRank = rank(placedClaim);
                    if (claimedRank == 7) low[claimedSuit] = high[claimedSuit] = 0;
                    else if (claimedRank < 7) low[claimedSuit]++;
                    else high[claimedSuit]--;
                    discarded = placedClaim;
                }
                pair = player;
                phase = Phase.FOURTH;
                fourthAfter(pair);
                break;
            case "fourth":
                if (phase != Phase.FOURTH || matches(player) == 0) return false;
                removeMatches(hand, 1);
                awardBonus(pair);
                break;
            default: return false;
        }
        skipUnavailableClaims();
        boolean continuedTurn = seat == player && phase == Phase.PLAY
                && (previousPhase == Phase.READY || previousPhase == Phase.BONUS);
        if (!continuedTurn) turnWindow++;
        if (action.equals("stop")) remember(seat, "stop", -1);
        if (action.equals("draw") || action.equals("place") || action.equals("discard")
                || action.equals("pair") || action.equals("fourth")) {
            moveSeat = seat;
            moveKind = action.equals("draw") && previousPhase == Phase.BONUS ? "bonusDraw" : action;
            moveCard = action.equals("draw") ? -1
                    : action.equals("place") || action.equals("discard") ? card : discarded;
            remember(moveSeat, moveKind, moveCard);
        }
        if (phase == Phase.BONUS && previousPhase != Phase.BONUS) remember(player, "bonusTurn", -1);
        revision++;
        return true;
    }

    private void skipUnavailableClaims() {
        while (phase == Phase.PAIR && matches(player) < 2) {
            if (++passes == hands.size() - 1) readyAfter(original);
            else player = next(player);
        }
        while (phase == Phase.FOURTH && matches(player) == 0) fourthAfter(player);
    }

    private void removeMatches(List<Integer> hand, int count) {
        int targetRank = rank(claimTarget());
        for (int i = hand.size() - 1; i >= 0 && count > 0; i--) {
            if (rank(hand.get(i)) == targetRank) {
                hand.remove(i);
                count--;
            }
        }
    }

    private void settle() {
        caller = player;
        int[] scores = new int[hands.size()];
        for (int i = 0; i < scores.length; i++) scores[i] = score(hands.get(i));
        int loss = 0;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (int i = 0; i < scores.length; i++) {
            if (i == player) continue;
            min = Math.min(min, scores[i]);
            max = Math.max(max, scores[i]);
            if (scores[i] <= scores[player]) {
                totals[i] += 12;
                loss += 12;
            }
        }
        if (loss != 0) {
            totals[player] -= loss;
            result = names[player] + " 叫停失败 · −" + loss + " 点";
        } else {
            int gain = 0;
            for (int i = 0; i < scores.length; i++) {
                if (i == player) continue;
                int payment = scores.length == 2 ? 1 : scores[i] == max ? scores.length - 1 : 1;
                if (scores[i] != min && scores[i] != max) {
                    for (int j = 0; j < scores.length; j++) {
                        if (j != player && scores[j] < scores[i]) payment++;
                    }
                }
                totals[i] -= payment;
                gain += payment;
            }
            totals[player] += gain;
            result = names[player] + " 叫停成功 · +" + gain + " 点";
        }
        phase = Phase.OVER;
    }

    void expireTurn() {
        int seat = player;
        if (phase == Phase.PAIR || phase == Phase.FOURTH) {
            action(seat, "pass", -1);
            return;
        }
        if (phase == Phase.READY || phase == Phase.BONUS) action(seat, "draw", -1);
        if (phase != Phase.PLAY) return;
        List<Integer> hand = hands.get(seat);
        for (int card : hand) {
            if (canDiscard(card)) {
                action(seat, "discard", card);
                return;
            }
        }
        if (placeSevenFromHand(seat)) return;
        readyAfter(seat);
        turnWindow++;
        revision++;
    }

    private boolean placeSevenFromHand(int seat) {
        for (int card : hands.get(seat)) {
            if (rank(card) == 7 && action(seat, "place", card)) return true;
        }
        return false;
    }

    void playComputer(boolean canCallStop) {
        List<Integer> hand = hands.get(player);
        switch (phase) {
            case READY:
            case BONUS:
                if (canCallStop && shouldCallStop()) {
                    action(player, "stop", -1);
                    break;
                }
                for (int card : hand) if (action(player, "place", card)) return;
                action(player, "draw", -1);
                break;
            case PLAY:
                if (placeSevenFromHand(player)) return;
                Integer best = null;
                int bestScore = Integer.MAX_VALUE;
                int[] exposed = exposedRanks();
                for (int card : new ArrayList<>(hand)) {
                    if (!canDiscard(card)) continue;
                    List<Integer> remainder = new ArrayList<>(hand);
                    remainder.remove(Integer.valueOf(card));
                    int candidate = discardValue(remainder, card, exposed);
                    if (candidate < bestScore) {
                        best = card;
                        bestScore = candidate;
                    }
                }
                if (best != null) action(player, "discard", best);
                else {
                    readyAfter(player);
                    turnWindow++;
                    revision++;
                }
                break;
            case PAIR:
            case FOURTH:
                boolean fourth = phase == Phase.FOURTH;
                List<Integer> remainder = new ArrayList<>(hand);
                removeMatches(remainder, fourth ? 1 : 2);
                int saved = score(hand) - score(remainder);
                boolean letOriginalDraw = fourth && saved <= 2
                        && hands.get(original).size() < hands.get(pair).size();
                action(player, saved <= 0 || letOriginalDraw ? "pass" : fourth ? "fourth" : "pair", -1);
                break;
            default: break;
        }
    }

    private int[] exposedRanks() {
        int[] exposed = new int[16];
        for (JSONObject event : history) {
            int card = event.optInt("moveCard", -1);
            if (card < 0) continue;
            switch (event.optString("moveKind")) {
                case "discard":
                case "place":
                case "fourth": exposed[rank(card)]++; break;
                case "pair": exposed[rank(card)] += 2; break;
                default: break;
            }
        }
        return exposed;
    }

    private int discardValue(List<Integer> hand, int discardedCard, int[] exposed) {
        int value = score(hand) * 2;
        int[] counts = rankCounts(hand);
        for (int r = 1; r <= 13; r++) {
            if (r == 7 || counts[r] < 2 || counts[r] + exposed[r] >= 4) continue;
            value -= deck.size() > 5 ? 5 : 2;
        }
        for (int card : hand) {
            if (card >= 52) continue;
            int suit = card / 13, rank = rank(card);
            int distance = low[suit] == 0 ? Math.abs(rank - 7)
                    : Math.min(Math.abs(rank - low[suit]), Math.abs(rank - high[suit]));
            if (distance <= 2) value--;
        }
        int rank = rank(discardedCard);
        if (exposed[rank] + counts[rank] <= 1 && rank <= 13) value++;
        return value;
    }

    private boolean shouldCallStop() {
        int points = score(hands.get(player));
        if (points == 0) return true;
        int smallestOpponentHand = 6;
        for (int seat = 0; seat < hands.size(); seat++) {
            if (seat != player) smallestOpponentHand = Math.min(smallestOpponentHand, hands.get(seat).size());
        }
        int threshold = smallestOpponentHand * 2 - (hands.size() - 2);
        if (deck.size() <= 5) threshold += 3;
        return points <= Math.max(1, threshold);
    }

    JSONObject view(int seat) throws JSONException {
        JSONObject state = new JSONObject();
        JSONArray players = new JSONArray(), hand = new JSONArray(), board = new JSONArray();
        JSONArray placeable = new JSONArray();
        for (int i = 0; i < hands.size(); i++) {
            JSONObject item = new JSONObject().put("count", hands.get(i).size()).put("total", totals[i]);
            if (phase == Phase.OVER || i == seat) item.put("score", score(hands.get(i)));
            if (phase == Phase.OVER) {
                int[] counts = rankCounts(hands.get(i));
                JSONArray zero = new JSONArray();
                for (int r = 1; r <= 13; r++) if (counts[r] == 4) zero.put(r);
                if (counts[14] == 1 && counts[15] == 1) zero.put(14);
                item.put("delta", totals[i] - startingTotals[i]).put("zero", zero);
            }
            players.put(item);
        }
        List<Integer> sorted = new ArrayList<>(hands.get(seat));
        Collections.sort(sorted);
        for (int card : sorted) {
            hand.put(card);
            if (seat == player && canPlaceThisTurn(card)) placeable.put(card);
        }
        for (int s = 0; s < 4; s++) {
            JSONArray row = new JSONArray();
            for (int r = low[s]; r != 0 && r <= high[s]; r++) row.put(s * 13 + r - 1);
            board.put(row);
        }
        return state.put("players", players).put("hand", hand).put("board", board)
                .put("remaining", deck.size()).put("turn", player).put("phase", phase.name())
                .put("discard", discarded).put("boardClaim", phase == Phase.PAIR ? placedClaim : -1)
                .put("result", result).put("revision", revision)
                .put("placeable", placeable)
                .put("caller", caller).put("history", new JSONArray(history.subList(Math.max(0, history.size() - 3), history.size())))
                .put("moveSeat", moveSeat).put("moveKind", moveKind).put("moveCard", moveCard);
    }
}

package com.fantan.game;

import java.util.Collections;

enum Endgame {
    OPEN("先开列","手里有红桃 7。目标是让它离手，并且让牌堆保持两张。",
            "直接贴红桃 7 开列，牌堆保持两张。"),
    EDGE("接哪张牌","桌上是红桃 7、8。手里有红桃 9 和黑桃 9。目标是贴一张后立即交给下家。",
            "红桃 9 接在红桃 8 后面。黑桃 9 花色不同，不能接。"),
    PAIR("让弃牌者补摸","上一位弃出黑桃 9。你有两张 9，另一位手里没有第四张。目标是让弃牌者补摸。",
            "两张顶牌后，没有第四张，弃牌者会补摸。"),
    FOURTH("改变补摸的人","上一位已用两张 9 顶牌，你有第四张 9。目标是让打两张的玩家补摸。",
            "打出第四张，补摸改由打两张牌的人完成。"),
    TIE("同分时叫停","你有 18 分。另一位也有 18 分，还有一位是 25 分。目标是避免叫停赔点。",
            "有对手和你同分，叫停会赔给他 12 点。选摸牌可以继续。"),
    LAST("牌堆只剩一张","桌上有红桃 7，你手里有红桃 8。目标是让牌局继续。",
            "直接贴红桃 8 可以继续。摸走最后一张会立即牌黄。");

    final String title, prompt, explanation;

    Endgame(String title, String prompt, String explanation) {
        this.title = title;
        this.prompt = prompt;
        this.explanation = explanation;
    }

    Game setup() {
        Game game = new Game(new int[3], new String[]{"你","小樱","小月"});
        for (var hand : game.hands) hand.clear();
        game.deck.clear();
        Collections.addAll(game.deck, 0, 1);
        switch (this) {
            case OPEN:
                game.hands.get(0).add(19);
                break;
            case EDGE:
            case LAST:
                game.low[1] = 7;
                game.high[1] = this == EDGE ? 8 : 7;
                Collections.addAll(game.hands.get(0), this == EDGE ? 21 : 20, 8);
                if (this == LAST) game.deck.remove(1);
                break;
            case PAIR:
            case FOURTH:
                game.player = 0;
                game.phase = Game.Phase.PLAY;
                game.hands.get(0).add(8);
                Collections.addAll(game.hands.get(1), 21, 34);
                if (this == FOURTH) game.hands.get(2).add(47);
                game.action(0, "discard", 8);
                if (this == FOURTH) game.action(1, "pair", -1);
                break;
            case TIE:
                Collections.addAll(game.hands.get(0), 4, 12);
                Collections.addAll(game.hands.get(1), 17, 25);
                game.hands.get(2).add(32);
                break;
        }
        return game;
    }

    boolean metGoal(Game game, String action, boolean accepted) {
        if (!accepted) return false;
        switch (this) {
            case OPEN: return game.low[1] == 7 && game.deck.size() == 2;
            case EDGE: return game.high[1] == 9 && game.player == 1;
            case PAIR: return action.equals("pair") && game.player == 0 && game.phase == Game.Phase.BONUS;
            case FOURTH: return action.equals("fourth") && game.player == 1 && game.phase == Game.Phase.BONUS;
            case TIE: return game.phase == Game.Phase.PLAY;
            case LAST: return game.phase == Game.Phase.READY && game.deck.size() == 1;
            default: return false;
        }
    }
}

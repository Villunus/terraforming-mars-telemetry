package dev.tmmissioncontrol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PlayerState {
    public final int id;
    public String name;
    public boolean human;
    public boolean seated;
    public String color;
    public String corporation = "Unknown";
    public String corpRules = "";
    /** The game's corporation id from setup; resources on the corporation are logged against its negative. */
    public int corpSteamId = -1;
    /** The corporation as a card, so floaters/animals on it count like any other card's. */
    public PlayedCard corpCard;
    public int startingMc = -1;
    public int tr = 20;

    public int megaCredits;
    public int steel;
    public int titanium;
    public int plants;
    public int energy;
    public int heat;

    public int megaCreditProd;
    public int steelProd;
    public int titaniumProd;
    public int plantProd;
    public int energyProd;
    public int heatProd;

    public int citiesOnMars;
    public int cities;
    public int greeneries;
    public int oceans;
    public int specialTiles;
    /** Colony tiles this player has a colony on (a name twice for two colonies there). */
    public final List<String> colonies = new ArrayList<>();
    public int tradeFleets = 1;
    /** Trade fleets sent out this generation; they come home at the end of it. */
    public int fleetsUsed;

    public final Map<String, Integer> tags = new LinkedHashMap<>();
    /** Cards in this player's hand, in the order they came in. Another player's shows once the game is over. */
    public final List<PlayedCard> hand = new ArrayList<>();
    /**
     * Another player's hand, kept out of the page until the game ends. The log names every card they keep,
     * just as it does yours. Transient, so it never goes out in a snapshot.
     */
    public final transient List<PlayedCard> unseenHand = new ArrayList<>();
    public final List<PlayedCard> blueCards = new ArrayList<>();
    public final List<PlayedCard> greenCards = new ArrayList<>();
    public final List<PlayedCard> events = new ArrayList<>();
    public final List<String> milestones = new ArrayList<>();
    public final List<String> awards = new ArrayList<>();

    public PlayerState(int id) {
        this.id = id;
        this.name = "Player " + id;
        this.color = PlayerColors.colorFor(id);
        for (String tag : List.of(
                "building", "space", "science", "power", "earth", "jovian",
                "plant", "microbe", "animal", "city", "event", NO_TAG)) {
            tags.put(tag, 0);
        }
    }

    /** An opponent before corporations are revealed: the seat only, with no corporation, resources or tags. */
    public PlayerState concealed() {
        PlayerState seat = new PlayerState(id);
        seat.name = name;
        seat.human = human;
        seat.seated = seated;
        seat.color = color;
        return seat;
    }

    public String displayName() {
        if (corporation != null && !corporation.isBlank() && !"Unknown".equals(corporation)) {
            return corporation;
        }
        if (name != null && !name.isBlank() && !"You".equals(name) && !name.matches("Player \\d+")) {
            return name;
        }
        if (name == null || name.isBlank() || "You".equals(name)) {
            return "Player " + id;
        }
        return name;
    }

    /** Steam account name. Falls back to the board title when the log has no name. */
    public String accountName() {
        if (name != null && !name.isBlank() && !"You".equals(name) && !name.matches("Player \\d+")) {
            return name;
        }
        return displayName();
    }

    public static String colorFor(int playerId) {
        return PlayerColors.colorFor(playerId);
    }

    public String label() {
        return accountName();
    }

    /** Played project cards with no tags at all, shown with the tags like the game does. */
    public static final String NO_TAG = "none";

    public void addTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return;
        }
        String key = tag.toLowerCase();
        tags.merge(key, 1, Integer::sum);
    }

    public void addCard(PlayedCard card) {
        if (card.blue) {
            blueCards.add(card);
        } else if ("red".equalsIgnoreCase(card.color)) {
            events.add(card);
        } else {
            greenCards.add(card);
        }
        // A played event goes face down: it counts as an event, but its other tags no longer count.
        boolean event = "red".equalsIgnoreCase(card.color);
        for (String tag : card.tags) {
            if (!event || "event".equalsIgnoreCase(tag)) {
                addTag(tag);
            }
        }
        if (card.tags.isEmpty() && card.color != null) { // a card missing from the catalog has no tags either
            addTag(NO_TAG);
        }
    }

    public PlayedCard cardByNumber(int number) {
        if (number < 0) {
            return corpCard != null && corpSteamId == -number ? corpCard : null;
        }
        if (number == 0) {
            return null;
        }
        for (PlayedCard card : blueCards) {
            if (card.number == number) {
                return card;
            }
        }
        for (PlayedCard card : greenCards) {
            if (card.number == number) {
                return card;
            }
        }
        for (PlayedCard card : events) {
            if (card.number == number) {
                return card;
            }
        }
        return null;
    }

    public List<PlayedCard> allCards() {
        List<PlayedCard> all = new ArrayList<>();
        all.addAll(blueCards);
        all.addAll(greenCards);
        all.addAll(events);
        if (corpCard != null) {
            all.add(corpCard);
        }
        return all;
    }
}

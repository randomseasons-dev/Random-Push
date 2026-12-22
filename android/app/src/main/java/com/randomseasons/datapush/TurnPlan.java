package com.randomseasons.datapush;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides when a turn is worth a buzz on the watch: once when it becomes the next turn, again after
 * every 2 km while it is still 2 km or more away, and a last time at 150 m. A turn that starts
 * within 200 m is announced once. The very first message of a trip is left out. Plain Java, so it can be tested on a PC.
 */
final class TurnPlan {
    static final int STEP = 2000, LAST = 150, NEAR = 200;
    private static final Pattern DIST = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(km|mi|ft|yd|m)(?![\\p{L}\\d])", Pattern.CASE_INSENSITIVE);
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern WORDS = Pattern.compile(
        "\\b(turn|keep|bear|slight|sharp|merge|exit)\\b.{0,24}\\b(left|right)\\b|u-turn|roundabout|(?<!\\p{L})(rẽ|quẹo|chếch|ngoặt)\\s.{0,16}(trái|phải)|quay đầu|vòng xuyến|bùng binh", FLAGS);

    private static final class Turn { String way, street; int said, last; boolean done; long seen;
        boolean is(String w, String s) { return way.equals(w) && street.equals(s); } }
    // whole English words only: Vietnamese street names (Nam, Đông...) must stay
    private static final Pattern COMPASS = Pattern.compile("\\b(north|south|east|west)(east|west)?(bound|wards?)?\\b", FLAGS);
    private static final Pattern STRAIGHT = Pattern.compile("\\bstraight\\b|đi thẳng", FLAGS);
    private static final Pattern JUNCTION = Pattern.compile(
        "\\b(intersection|junction|crossroads?|traffic lights?|lights)\\b|ngã (ba|tư|năm|sáu|bảy)|giao lộ|đèn (giao thông|đỏ|xanh|tín hiệu)", FLAGS);
    private Turn cur, prev;
    private boolean started;

    /**
     * True when a message is due. [way] is "" when the direction is not known.
     * Maps may change the street text or the arrow while the same turn comes closer, so a change of
     * text alone is not a new turn: the distance has to go up again too, as it does behind a turn.
     */
    boolean due(String way, String street, int m, long now) {
        street = DIST.matcher(street).replaceAll("").trim();
        boolean same = cur != null && !isNext(way, street, m);
        if (cur != null && !cur.is(way, street) && prev != null && prev.is(way, street) && m <= prev.last + 250 && now - prev.seen < 60_000) {
            Turn t = prev; prev = cur; cur = t; // position jumped between two turns: already announced
            same = true;
        }
        if (!same) {
            prev = cur;
            cur = new Turn();
            cur.said = m; cur.last = m; cur.seen = now; cur.done = m <= NEAR;
            cur.way = way; cur.street = street;
            boolean first = !started;
            started = true;
            return !first;
        }
        cur.last = m; cur.seen = now; cur.way = way; cur.street = street;
        if (cur.done) return false;
        if (m <= LAST) { cur.done = true; cur.said = m; return true; }
        if (m >= STEP && cur.said - m >= STEP) { cur.said = m; return true; }
        return false;
    }

    private boolean isNext(String way, String street, int m) {
        int last = cur.last;
        if (m > last + 250) return true;
        if (cur.is(way, street)) return false;
        if (m > last + 30 || last <= 60 && m > last) return true;
        // left became right: turns close together, the next one can be as near as this one was
        boolean otherWay = !way.isEmpty() && !cur.way.isEmpty() && !way.equals(cur.way);
        return otherWay && (m > last || last <= 60);
    }

    void reset() { cur = null; prev = null; started = false; }

    /** The trip was already running (the app was restarted on the way): nothing to leave out. */
    void resume() { started = true; }

    static boolean hasCompass(String s) { return COMPASS.matcher(s).find(); }
    static boolean saysStraight(String s) { return STRAIGHT.matcher(s).find(); }
    static boolean straightAtJunction(String s) { return saysStraight(s) && JUNCTION.matcher(s).find(); }

    /** First distance in the text as written ("180 m"), or "". */
    static String distance(String s) {
        Matcher m = DIST.matcher(clean(s));
        return m.find() ? m.group() : "";
    }

    static int meters(String dist) {
        Matcher m = DIST.matcher(dist);
        if (!m.find()) return -1;
        String n = m.group(1), u = m.group(2).toLowerCase();
        // "1,000 ft" is a thousands separator, "1,2 km" a decimal comma
        double d = Double.parseDouble(!u.equals("km") && n.matches("\\d+[.,]\\d{3}") ? n.replaceAll("[.,]", "") : n.replace(',', '.'));
        switch (u) {
            case "km": return (int) Math.round(d * 1000);
            case "mi": return (int) Math.round(d * 1609.34);
            case "ft": return (int) Math.round(d * 0.3048);
            case "yd": return (int) Math.round(d * 0.9144);
            default: return (int) Math.round(d);
        }
    }

    /** The text itself says which way to go. */
    static boolean saysWay(String s) { return WORDS.matcher(s).find(); }

    static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]", "").replaceAll("[\\s\\u00a0\\u202f\\u2009]+", " ").trim();
    }

    /** [way] = "turn RIGHT" or, when Maps writes it out, the whole instruction. */
    static String message(String dist, String way, String street, String left) {
        StringBuilder b = new StringBuilder(dist).append(": ").append(way);
        if (!street.isEmpty()) b.append(", ").append(street);
        if (!left.isEmpty()) b.append(", ").append(left).append(" left");
        return b.toString();
    }

    static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").replace('đ', 'd').replace('Đ', 'D');
    }
}

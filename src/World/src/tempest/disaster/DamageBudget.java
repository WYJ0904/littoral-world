package tempest.disaster;

/**
 * Limits work per server tick. A quiet river and a destructive surge get the same
 * chance to be measured. Only excess stress can turn a measurement into a cut.
 */
final class DamageBudget {
    enum Kind {
        CROP, FIELD, ROAD, BANK, TOE, FOOTING, PIER, DECK, MASONRY;

        boolean structural() {
            return this == FOOTING || this == PIER || this == DECK || this == MASONRY;
        }

        boolean terrain() {
            return this == ROAD || this == BANK || this == TOE || this == FIELD || this == FOOTING;
        }
    }

    private final int[] totals = new int[Kind.values().length];
    int survey, readings, remaining, total;
    long nanos;
    private int tick, nextLight;
    private boolean light;

    int count(Kind kind) {
        return totals[kind.ordinal()];
    }

    void begin(int mode, int age, long avg) {
        tick = age;
        light = mode == 1;
        // Always bound the number of probes, independently of the wall clock.
        boolean slow = avg >= 45_000_000L;
        boolean overloaded = avg >= 70_000_000L;
        nanos = overloaded ? 500_000L : slow ? 1_100_000L : 2_000_000L;
        survey = overloaded ? 80 : slow ? 192 : 448;
        readings = overloaded ? 56 : slow ? 124 : 240;
        remaining = switch (mode) {
            case 1 -> age >= nextLight ? 1 : 0;
            case 2 -> slow ? 1 : 2;
            case 3 -> overloaded ? 1 : slow ? 3 : 6;
            default -> 0;
        };
        if (mode <= 0 || avg >= 100_000_000L) survey = readings = remaining = 0;
    }

    void record(Kind kind) {
        if (remaining <= 0) throw new IllegalStateException("Flood tick budget exhausted");
        if (light) nextLight = tick + 10;
        --remaining;
        ++totals[kind.ordinal()];
        ++total;
    }
}

package littoral.flow;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;

/** Two capped, deduplicated FIFOs. Visits are staged by the caller and published afterwards. */
final class CellQueue {
    @FunctionalInterface interface Visit { void solve(long key, boolean signalled); }
    private final LongLinkedOpenHashSet pending = new LongLinkedOpenHashSet();
    private final LongLinkedOpenHashSet resident = new LongLinkedOpenHashSet();
    private final int queueCap, cellCap;

    CellQueue(int queueCap, int cellCap) {
        this.queueCap = queueCap;
        this.cellCap = cellCap;
    }

    void clear() { pending.clear(); resident.clear(); }
    void invalidate(long key) { resident.remove(key); }
    int queued() { return pending.size(); }
    int active() { return resident.size(); }

    boolean wake(long key) {
        if (pending.size() >= queueCap) return pending.contains(key);
        pending.add(key);
        return true;
    }

    Long publish(long key) {
        Long evicted = null;
        if (resident.size() >= cellCap && !resident.contains(key)) evicted = resident.removeFirstLong();
        resident.add(key);
        return evicted;
    }

    int visit(int cap, int tick, Visit visit) {
        int used = 0;
        // Round odd budgets in alternating directions so even a single slot stays fair.
        int first = resident.isEmpty() ? cap : (cap + (tick & 1)) / 2;
        while (used < first && !pending.isEmpty()) {
            long key = pending.removeFirstLong();
            resident.remove(key);
            visit.solve(key, true);
            used++;
        }
        while (used < cap && !resident.isEmpty()) {
            long key = resident.removeFirstLong();
            visit.solve(key, pending.remove(key));
            used++;
        }
        while (used < cap && !pending.isEmpty()) {
            visit.solve(pending.removeFirstLong(), true);
            used++;
        }
        return used;
    }
}

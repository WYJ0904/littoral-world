package tempest;
/** Compile only the public DTOs used by the pure solver. No client/server or saves. */
public final class Basin {
    public enum Source { RAIN, RIVER, COAST }
    public static final float WET = 1f / 64;
    public record Sample(double surface, double depth, double flowX, double flowZ) {}
    public static class Frame extends tempest.hydro.Snapshot {
        public Frame(tempest.hydro.Runoff g){super(g);}
    }
}

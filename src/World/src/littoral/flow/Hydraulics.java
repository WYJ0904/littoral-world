package littoral.flow;

/**
 * One four-face, free-surface stencil. Positions and heights are blocks, velocities blocks/tick.
 * Fluid amounts, sources and falls belong to the caller. Only a small sub-cell head correction
 * and horizontal momentum persist. All four faces read the previous tick, never a partial step.
 */
final class Hydraulics {
    record Motion(double height, double x, double z) {}

    private final boolean lava, anchored;
    private final double rest, head, vx, vz;
    private double slopeX, slopeZ, smooth, divergence, feed, incomingX, incomingZ;
    private boolean west, east, north, south;
    private int count;

    Hydraulics(boolean lava, boolean anchored, double rest, Motion old) {
        this.lava = lava;
        this.anchored = anchored;
        this.rest = rest;
        this.head = old == null || anchored ? rest : Math.clamp(old.height, rest - .052, rest + .052);
        this.vx = old == null ? 0 : old.x;
        this.vz = old == null ? 0 : old.z;
    }

    // An open dry edge accepts outgoing momentum but is never seeded as a fluid cell.
    void freeEdge(int dx, int dz) {
        if (dx < 0) west = true;
        if (dx > 0) east = true;
        if (dz < 0) north = true;
        if (dz > 0) south = true;
    }

    // Only open, connected faces are supplied. dx or dz is +/-1, the other is zero.
    void face(int dx, int dz, double neighbour, Motion previous) {
        freeEdge(dx, dz);
        count++;
        double other = previous == null ? neighbour
            : Math.clamp(previous.height, neighbour - .052, neighbour + .052);
        double drop = Math.clamp(head - other, -.45, .45);
        slopeX += dx * drop;
        slopeZ += dz * drop;
        smooth += Math.clamp(neighbour - rest, -.25, .25);
        double ux = previous == null ? 0 : previous.x;
        double uz = previous == null ? 0 : previous.z;
        // Centred flux with a pressure term. Opposite faces cancel in uniform channels.
        double flux = .5 * ((vx + ux) * dx + (vz + uz) * dz) + (lava ? .05 : .18) * drop;
        divergence += flux;
        if (flux < 0) {
            incomingX -= ux * flux;
            incomingZ -= uz * flux;
            feed -= flux;
        }
    }

    Motion finish(boolean fresh) {
        if (count == 0) return new Motion(rest, 0, 0);
        double target = rest + Math.clamp(smooth * .17 / count - .22 * divergence, -.052, .052);
        // Water and lava stay inside the occupied cell. Stacked cells and sources keep their head.
        double height = anchored ? rest : Math.clamp(fresh ? target
            : head + (target - head) * (lava ? .16 : .46), .045, .987);
        double pressure = lava ? .138 : .52;
        double mixing = (lava ? .18 : .43) / (.08 + feed);
        double x = pressure * slopeX + mixing * incomingX;
        double z = pressure * slopeZ + mixing * incomingZ;
        // A stagnant lateral face cannot accept momentum, including retained momentum after
        // a wall appears. Tangential momentum can continue around it into a lower open cell.
        double blend = fresh ? 1 : lava ? .18 : .46;
        x = vx + (x - vx) * blend;
        z = vz + (z - vz) * blend;
        if ((!west && x < 0) || (!east && x > 0)) x = 0;
        if ((!north && z < 0) || (!south && z > 0)) z = 0;
        double cap = lava ? .064 : .22;
        double norm = x*x + z*z;
        if (norm > cap*cap) {
            double ratio = cap / Math.sqrt(norm);
            x *= ratio;
            z *= ratio;
        }
        return new Motion(height, x, z);
    }
}

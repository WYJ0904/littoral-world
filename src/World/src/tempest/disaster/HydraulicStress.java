package tempest.disaster;

/** Velocities are blocks/tick. The erosion coefficients are gameplay values, not SI soil data. */
final class HydraulicStress {
    enum Material {
        CROP(.035, 3, 6), FURROW(.10, 17, 14),
        LOOSE(.18, 47, 22), MUD(.22, 60, 26), EARTH(.39, 102, 34),
        ROOTED(.58, 165, 48), SANDSTONE(.89, 220, 56),
        PATH(.27, 75, 28), PAVING(1.08, 272, 58),
        PLANK(.82, 216, 40), TIMBER(1.25, 345, 62), MASONRY(1.72, 480, 78);

        final double onset, work;
        final int minimumTicks;
        Material(double onset, double work, int minimumTicks) {
            this.onset = onset;
            this.work = work;
            this.minimumTicks = minimumTicks;
        }
    }

    static final int PERIOD = 5;
    private int last = -1, loaded = -1, exposure;
    private double lastDepth, lastSpeed, lastRate, work;

    boolean stressedSince(int age) {
        return loaded >= 0 && loaded >= age;
    }

    boolean unstable(Material material) {
        return lastRate > 0 && work >= material.work * .55 && exposure >= material.minimumTicks / 2;
    }

    static double footingResistance(Material material, int braces) {
        return 1 + Math.clamp(braces, 0, 4) * (material == Material.MASONRY ? .22 : .15);
    }

    boolean sample(int age, double depth, double vx, double vz, int dx, int dz,
                   Material material, double resistance, int mode, int severity) {
        if (mode == 0 || !(depth > .04) || !(resistance > 0)
                || !Double.isFinite(depth + vx + vz + resistance)) {
            last = loaded = -1;
            exposure = 0;
            work = 0;
            return false;
        }
        int dt = age - last;
        if (last >= 0 && dt == 0) return false;
        boolean start = last < 0 || dt < 0 || dt > 24;
        if (start) {
            loaded = -1;
            exposure = 0;
            work = 0;
        }
        boolean lateral = dx != 0 || dz != 0;
        double speed = lateral ? Math.max(0, 20 * (vx * dx + vz * dz)) : 20 * Math.hypot(vx, vz);
        double head = Math.min(depth, 6);
        double shear = speed * speed * (.62 + .17 * head);
        // A dry back face and a receding stream cannot deliver a forward impact.
        double thrust = lateral ? .35 * head * speed * speed + .20 * head * head * Math.min(1, speed) : 0;
        double impulse = start ? 0 : speed * (2.5 * Math.max(0, speed - lastSpeed)
                + 1.3 * Math.max(0, depth - lastDepth)) / dt;
        double scale = severity / 65.0 * (mode == 1 ? .28 : mode == 3 ? 2.05 : 1);
        double load = (shear + thrust + impulse) * Math.min(1, depth / .45);
        double rate = Math.max(0, load * scale / resistance - material.onset);
        if (rate > 0) loaded = age;
        if (!start) {
            work += .5 * (rate + lastRate) * dt;
            if (rate > 0 && lastRate > 0) exposure += dt;
        }
        lastDepth = depth;
        lastSpeed = speed;
        lastRate = rate;
        last = age;
        return rate > 0 && exposure >= material.minimumTicks && work >= material.work;
    }
}

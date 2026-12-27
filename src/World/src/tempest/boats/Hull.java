package tempest.boats;

/** One tick at 20 Hz. Positions in blocks, headings and heel in degrees. */
public final class Hull {
    private Hull() {}

    public record Surface(double y, double wave, double pitch, double roll,
                          double flowX, double flowZ, boolean flood, boolean river, double shear) {
        public double target() {
            // The block waterline is stationary. Keep the gunwale out of it in deep troughs.
            return flood ? y-.24 : Math.max(y-.24, y-wave-.49);
        }

        public double cross(double yaw) {
            double h=Math.toRadians(yaw);
            return flowX*Math.cos(h)+flowZ*Math.sin(h);
        }

    }

    public static Surface ocean(double x, double z, double yaw, double water, double wx, double wz,
                                double amplitude, double t, double storm, boolean crewed) {
        // Same two travelling waves as Wind.height and the water shader. Their spatial
        // derivatives are projected onto the bow (-sin, cos) and port (cos, sin).
        double a = (x*wx + z*wz)*.36 - t*1.7;
        double b = (z*wx - x*wz)*.52 - t*1.25;
        double wave = amplitude*(.72*Math.sin(a) + .28*Math.sin(b));
        double along = amplitude*.72*.36*Math.cos(a);
        double across = amplitude*.28*.52*Math.cos(b);
        double dx = wx*along - wz*across, dz = wz*along + wx*across;
        double h = Math.toRadians(yaw), c = Math.cos(h), s = Math.sin(h);
        double pitch = Math.toDegrees(Math.atan(dz*c - dx*s));
        double roll = -Math.toDegrees(Math.atan(dx*c + dz*s));
        // Calm water has mostly orbital motion. Gusts change the crosswind as crests pass.
        double gust = storm*(.8+.2*Math.cos(b));
        // Limit cumulative Stokes drift for unattended hulls, especially over long storms.
        double orbit = crewed ? 1 : .32;
        double wind = (crewed ? .035*amplitude + .068*gust : .003*gust) + orbit*(.10+.065*storm)*wave;
        double side = orbit*(.032+.045*storm)*amplitude*Math.sin(b);
        return new Surface(water+wave,wave,Math.clamp(pitch,-14.,14.),Math.clamp(roll,-16.,16.),
            wx*wind-wz*side,wz*wind+wx*side,false,false,0);
    }

    public static double difficulty(int setting) {
        return switch (setting) { case 1 -> .68; case 3 -> 1.2; default -> 1; };
    }

    public record Motion(double impulseX, double vertical, double impulseZ, double rudder) {}

    public static Motion step(Surface surface, Surface last, double y, double vy, double yaw, int difficulty,
                              boolean steering, boolean leashed) {
        double scale = difficulty(difficulty);
        double target = surface.target();
        // Feed the slope of the sampled trajectory into the spring. This includes encounter
        // speed when rowing against waves, without extrapolating across a shoreline.
        double rise = last==null || last.river || last.flood!=surface.flood ? 0 : target-last.target();
        double error=target-y;
        double vertical;
        if (surface.flood) {
            // A bore can overtake the gunwale. Additional displacement raises the
            // ascent limit only as the deck submerges. Never extend contact into air.
            double swamped=Math.clamp((error-.28)/.50,0.,1.);
            vertical=Math.clamp(.15*vy+.55*error+.30*Math.clamp(rise,-.12,.12),-.145,.115+.09*swamped);
        } else {
            vertical=Math.clamp(.4*vy+.34*error+.26*Math.clamp(rise,-.08,.08),-.095,.115);
            vertical=Math.max(vertical,Math.min(.115,surface.y-surface.wave-.51-y));
        }
        // Together with .90 hull drag, .10 of the fluid speed per tick establishes a
        // bounded drift towards the current. The oars still act after this correction.
        double q = leashed ? 0 : Math.min(.1*scale, .031/Math.max(.001, Math.hypot(surface.flowX,surface.flowZ)));
        double ax = q*surface.flowX, az = q*surface.flowZ;
        double helm = steering && !leashed ?
            Math.clamp(-(.62*surface.cross(yaw)+.48*surface.shear)*scale,-.26,.26) : 0;
        return new Motion(ax, vertical, az, helm);
    }

    /** Semi-implicit roll integration. Internal angles are radians and rates are per tick.
     * Moments are divided by hull inertia. The moving waterline itself is never filtered. */
    public static final class Stability {
        public enum Event { NONE, WARN, CAPSIZE }
        public record Attitude(double pitch, double roll, double rate, double warningSide, boolean righting) {}
        private static final double WARN=Math.toRadians(18), SPILL=Math.toRadians(82), LIMIT=Math.toRadians(110);
        private double pitch,roll,rate,warningSide;
        private boolean righting;

        public Event tick(Surface s, double yaw, boolean eligible) {
            double targetPitch=s==null ? 0 : s.pitch;
            pitch+=Math.clamp(.37*(targetPitch-pitch),-4.,4.);
            double slope=s==null ? 0 : Math.toRadians(s.roll);
            double cross=s==null || s.river ? 0 : s.cross(yaw);
            double speed=Math.abs(cross);
            boolean loaded=eligible && !righting && s!=null && !s.river;
            double pressure=0;
            if (loaded) {
                // A cross-current and a shear across the beam raise the overturning
                // moment. Offshore, the wave slope and crest are a quarter cycle apart.
                if (s.flood) {
                    double load=speed+.12*Math.abs(s.shear)+.15*Math.abs(slope);
                    pressure=-.33*cross*speed*Math.clamp((load-.18)/.10,0.,1.);
                } else {
                    double steepness=Math.hypot(Math.tan(slope),.30*s.wave);
                    pressure=-1.95*cross*speed*Math.clamp((steepness-.17)/.032,0.,1.)
                            *Math.clamp((speed-.085)/.055,0.,1.);
                }
            }
            // The righting arm shortens as the gunwale immerses. Unloading removes
            // crew-induced overturning pressure, preserving angular momentum.
            double beam=Math.cos(roll);
            double restoring=.062*(.32+.68*beam*beam)*Math.sin(slope-roll);
            double lateral=-(s!=null && s.flood ? .072 : .022)*cross*speed*beam*beam;
            double drag=-(.23+.15*speed+1.1*Math.abs(rate))*rate;
            double before=roll;
            // Smoothly bound acceleration to keep damping effective even for opposing surges.
            double torque=restoring+lateral+pressure+drag;
            rate=Math.clamp(rate+torque/(1+Math.abs(torque)/.010),-.068,.068);
            roll=Math.clamp(roll+rate,-LIMIT,LIMIT);
            if (Math.abs(roll)>=LIMIT) rate=0;
            // A hull can be settled on a sloping front while still inclined to the horizon.
            if (righting && Math.abs(roll-slope)<WARN && Math.abs(rate)<.025) righting=false;

            // Hysteresis belongs to the measured attitude. Removing the load or
            // reversing the cross-current invalidates a pending spill immediately.
            if (!loaded || pressure*warningSide<=0 || Math.abs(roll)<Math.toRadians(12)) warningSide=0;
            if (!loaded || roll*pressure<=0 || roll*rate<=0 || Math.abs(pressure)<.009) return Event.NONE;
            if (warningSide==0 && Math.abs(roll)>=WARN && Math.abs(roll)<Math.toRadians(50)) {
                warningSide=Math.signum(roll);
                return Event.WARN;
            }
            if (warningSide*roll>0 && Math.abs(before)<SPILL && Math.abs(roll)>=SPILL
                    && Math.abs(pressure)>.022) {
                righting=true;
                warningSide=0;
                return Event.CAPSIZE;
            }
            return Event.NONE;
        }

        public Attitude attitude() { return new Attitude(pitch,roll,rate,warningSide,righting); }
        public void adopt(Attitude value) {
            pitch=value.pitch; roll=value.roll; rate=value.rate;
            warningSide=value.warningSide; righting=value.righting;
        }
        public Surface deck(Surface s) {
            return s==null ? null : new Surface(s.y,s.wave,pitch,heel(),s.flowX,s.flowZ,s.flood,s.river,s.shear);
        }
        public double pitch() { return pitch; }
        public double heel() { return Math.toDegrees(roll); }
        public double angularVelocity() { return Math.toDegrees(rate); }
        public boolean recovering() { return righting; }

        public Motion rightingDrag(Motion m, double vx, double vz) {
            if (!righting) return m;
            double resistance=.05+.08*Math.abs(Math.sin(roll));
            return new Motion(m.impulseX-resistance*vx,m.vertical,m.impulseZ-resistance*vz,0);
        }
    }
}


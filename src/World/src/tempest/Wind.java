package tempest;

/** A stationary wind direction avoids phase jumps when travelling far from spawn. */
record Wind(float x,float z) {
    static final Wind DEFAULT=new Wind(.8f,.6f);
    static Wind from(long seed){
        double angle=new java.util.Random(seed^0x4c6974746f72616cL).nextDouble()*Math.TAU;
        return new Wind((float)Math.cos(angle),(float)Math.sin(angle));
    }
    static double phase(double ticks){return ticks*.05%(40*Math.PI);}
    static double amplitude(int quality,double ticks,float rain,float thunder,double storm){
        if(quality==0)return 0;
        double swell=.090+.024*Math.sin(ticks*.002)+.018*Math.sin(ticks*.0045);
        return Math.min(.46,swell+rain*.10+thunder*.08+storm*.33)*(.40+.2*quality);
    }
    double height(double px,double pz,double ticks,double amplitude){
        double t=phase(ticks);
        return amplitude*(.72*Math.sin((px*x+pz*z)*.36-t*1.7)
                         +.28*Math.sin((pz*x-px*z)*.52-t*1.25));
    }
}
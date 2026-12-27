package terra;

import static java.lang.Math.*;

/** Pure world-space field. All coordinates are in blocks, including negative quadrants. */
public record Landscape(long seed, boolean wonder, ClimateGrid climate) {
    static double smooth(double a,double b,double x) {
        double t=max(0,min(1,(x-a)/(b-a)));
        return t*t*(3-2*t);
    }
    private static long hash(long n) {
        n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
        n=(n^(n>>>27))*0x94d049bb133111ebL;
        return n^(n>>>31);
    }
    double lattice(int x,int z,int band) {
        return (hash(seed+341873128712L*x+132897987541L*z+0x632be59bd9b4e019L*band)>>>11)*0x1.0p-52-1;
    }
    private double noise(double x,double z,double scale,int band) {
        double u=(x+.374*z)/scale+.381, v=(z-.374*x)/scale+.612;
        int a=(int)floor(u),b=(int)floor(v);
        double s=smooth(0,1,u-a),t=smooth(0,1,v-b);
        return (1-t)*((1-s)*lattice(a,b,band)+s*lattice(a+1,b,band))
                  +t*((1-s)*lattice(a,b+1,band)+s*lattice(a+1,b+1,band));
    }
    public record Island(int x,int z,double radius,double rz,int y,boolean spring) {}
    public Island island(int cx,int cz) {
        int x=cx*304+152+(int)(43*lattice(cx,cz,32));
        int z=cz*304+152+(int)(42*lattice(cx,cz,33));
        double r=51+26*lattice(cx,cz,34);
        return new Island(x,z,r,r*(.9+.23*lattice(cx,cz,35)),194+(int)(32*lattice(cx,cz,36)),lattice(cx,cz,37)>-.44);
    }
    public record Column(double uplift,double cut,double floor,double ceiling,double low,double high,
                         double snow,double grain,double phase,double cliff) {
        public float apply(int y,float vanilla) {
            if(y<27) return vanilla;
            double d=vanilla;
            // Do not fill low caves under the additional rock mass.
            if(uplift>34 && y>29 && y<uplift+15)
                d=max(d,min(1,min((uplift-y)*.085,(y-30)*.08)));
            if(cut<337 && y>cut-19) {
                double ledge=cliff*(7*sin(y*.134+phase*.65)+3.2*sin(y*.33+phase*.35)+2*grain);
                d=min(d,max(-1,(cut-y+ledge)*.09));
            }
            if(ceiling>floor && y>floor-5 && y<ceiling+5) {
                double rib=2.6*sin(.185*y+phase)+1.3*cos(y*.46+grain);
                d=min(d,max(-1,(max(floor-y,y-ceiling)+rib)*.11));
            }
            if(high>low && y>low-5 && y<high+5)
                d=max(d,min(1,min(high-y,y-low)*.11));
            return (float)d;
        }
    }
    private Column legacy(int x,int z) {
        double u=x+91*noise(x,z,283,1)+23*noise(x,z,68,2);
        double v=z+83*noise(x,z,302,3)+21*noise(x,z,74,4);
        double plate=noise(u,v,397,5);
        double mass=smooth(-.34,.46,plate);
        double ridge=1-min(1,abs(noise(u,v,162,6))*1.52);
        double folds=1-abs(noise(u,v,57,7));
        double rock=noise(x,z,22,8), grain=noise(x,z,7,9);
        double detail=rock*9+grain*3.6+noise(x,z,3,10)*1.35;
        double relief=54+127*ridge*ridge+35*folds+19*noise(u,v,93,11)+detail;
        double top=min(306,15+mass*(47+relief*(wonder?1.07:1)));
        // A signed drainage field widens into lakes and steepens in the uplands.
        double drainage=abs(260*noise(u,v,238,12)+24*noise(x,z,72,13));
        double lake=smooth(.23,.76,noise(u,v,265,14));
        double width=15+7*noise(u,v,112,15)+66*lake;
        double bank=drainage-width+1.5*grain+3*rock;
        double lip=52-15*lake+2*grain+10*smooth(-11,2,bank);
        double cliff=smooth(-.08,.35,plate+noise(u,v,189,16)*.4);
        double face=smooth(0,99-61*cliff,bank);
        double cut=bank>105?400:lip+face*min(350,78+cliff*180+detail)+160*smooth(36,105,bank);
        double phase=3*noise(x,z,32,17);
        double floor=0, ceiling=0, lo=0,hi=0;
        if(wonder) {
            double hollow=1.0-abs(noise(u,v,193,18))*2.1;
            double pillar=smooth(.48,.78,noise(x,z,31,19));
            double span=52*hollow+detail*.45-56*pillar-9;
            double axis=93+17*noise(u,v,96,20);
            floor=axis-span*.76+grain*3;
            ceiling=axis+span*1.19+rock*7;
            Island a=island(floorDiv(x,304),floorDiv(z,304));
            double dx=(x-a.x)/a.radius,dz=(z-a.z)/a.rz;
            double core=1-sqrt(dx*dx+dz*dz)+.115*rock+.05*grain;
            // The support of the warped ellipse stays inside its cell, even at maximum radius.
            if(core>.025 && lattice(floorDiv(x,304),floorDiv(z,304),39)>-.62) {
                hi=a.y+core*(16+11*noise(x,z,45,21))+.43*detail;
                double buttress=abs(noise(x,z,24,38));
                lo=a.y-sqrt(core)*(14+a.radius*.27+34*buttress)-core*core*12+detail*.78;
            }
        }
        return new Column(top,cut,floor,ceiling,lo,hi,197+21*noise(x,z,68,22)+6*grain,grain,phase,cliff*smooth(68,103,cut));
    }

    // A jittered centre can be 109 blocks from its cell edge. The maximum
    // warped radius is 77 * 1.13 * 1.165, leaving a margin even on the long axis.
    boolean active(Island a) {
        if(!wonder || climate==null) return false;
        int i=floorDiv(a.x,304), j=floorDiv(a.z,304);
        if(lattice(i,j,39)<-.04 || hypot(a.x,a.z)<330) return false;
        var weather=climate.at(a.x,a.z);
        return weather.coast()>-.52 && weather.wet()>-.64 && weather.erosion()>-.43
            && noise(a.x,a.z,414,40)+weather.wet()*.32>-.42;
    }

    public Column at(int x,int z) {
        if(climate==null) return legacy(x,z);
        var weather=climate.at(x,z);
        double inland=smooth(-.20,.065,weather.coast());
        double alpine=smooth(-.50,.38,-weather.erosion());
        double wet=smooth(-.50,.57,weather.wet()-.26*weather.heat());
        // Follow stock spawn search around the origin with a smooth foothill apron.
        double wild=smooth(115,358,hypot(x,z));
        double u=x+84*noise(x,z,296,1)+18*noise(x,z,68,2);
        double v=z+78*noise(x,z,302,3)+17*noise(x,z,74,4);
        double plate=noise(u,v,358,5);
        double belt=smooth(-.17,.52,plate+.39*alpine-.16);
        double mass=wild*inland*belt*(.60+.4*alpine);
        double ridge=1-min(1,abs(noise(u,v,172,6))*1.61);
        double fold=1-abs(noise(u,v,55,7));
        double rock=noise(x,z,23,8),grain=noise(x,z,7,9);
        double detail=rock*8+grain*3.2+noise(x,z,3,10)*1.1;
        double spur=1-abs(noise(x+rock*6,z+rock*5,30,23));
        double relief=43+135*ridge*ridge+33*fold+18*noise(u,v,101,11)+13*spur+detail;
        // No blanket of extra solid stone under plains or ocean. Additional
        // relief rises from below sea level and blends with the stock foothills.
        double top=24+inland*(21+13*noise(u,v,138,24))+mass*relief*(wonder?1.13:1);
        top=top>275?275+33*tanh((top-275)/33):top;

        double channel=abs(235*noise(u,v,244,12)+19*noise(x,z,79,13));
        double lake=smooth(.24,.79,noise(u,v,251,14)+.24*wet-.16*alpine);
        double width=7+10*wet+6*noise(u,v,111,15)+lake*(40+36*wet);
        double bank=channel-width+grain+rock*2;
        double bed=51-12*lake+2*grain+10*smooth(-13,1,bank);
        double cliff=smooth(-.13,.39,plate+.47*noise(u,v,185,16)+.21*alpine-.13*wet);
        double wall=smooth(0,112-68*cliff,bank);
        double cut=bed+wall*(58+cliff*174+detail)+271*smooth(44,129,bank);
        // Never excavate a channel through the central spawn refuge.
        cut+=(400-cut)*(1-wild);
        double phase=3*noise(x,z,32,17);
        double floor=0,ceiling=0,lo=0,hi=0;
        if(wonder) {
            if(mass>.18) {
                double hollow=1-abs(noise(u,v,196,18))*2.18;
                double pillar=smooth(.41,.78,noise(x,z,31,19));
                double span=(57*hollow+detail*.56-60*pillar)*smooth(.18,.68,mass)-8;
                double axis=94+17*noise(u,v,96,20);
                floor=max(40,axis-span*.79+grain*3);
                ceiling=axis+span*1.15+rock*6;
            }
            Island a=island(floorDiv(x,304),floorDiv(z,304));
            double dx=(x-a.x)/a.radius,dz=(z-a.z)/a.rz;
            if(dx*dx+dz*dz<1.36 && active(a)) {
                double core=1-sqrt(dx*dx+dz*dz)+.115*rock+.05*grain;
                if(core>0) {
                    double level=a.y+18;
                    hi=level+core*(14+11*noise(x,z,45,21))+.43*detail;
                    double buttress=abs(noise(x,z,24,38));
                    lo=level-sqrt(core)*(14+a.radius*.25+32*buttress)-core*core*10+detail*.43;
                }
            }
        }
        double snow=179+70*weather.heat()-12*wet+18*noise(x,z,79,22)+6*grain;
        return new Column(top,cut,floor,ceiling,lo,hi,max(107,snow),grain,phase,cliff*smooth(68,103,cut));
    }

    record Spring(int x,int z,int dx,int dz,int lip) {}
    // The exit belongs to a world-space island, independent of chunk order.
    // Search each lane independently so the curtain follows the broken rim.
    Spring spring(Island a,int lane) {
        if(!a.spring || !active(a)) return null;
        int i=floorDiv(a.x,304),j=floorDiv(a.z,304);
        double direction=lattice(i,j,42);
        int dx=direction<-.5?-1:direction<0?1:0;
        int dz=direction<0?0:direction<.5?1:-1;
        int x=a.x+lane*dz,z=a.z+lane*dx;
        double r=dx==0?a.rz:a.radius;
        int k=(int)(r*.64);
        Column c=at(x+dx*k,z+dz*k);
        while(c.high>c.low && k<r*1.18) {
            k++;
            c=at(x+dx*k,z+dz*k);
        }
        // Reject shelves where the narrow lip would dam the stream.
        if(c.high>c.low || at(x+dx*(k+1),z+dz*(k+1)).high>0) return null;
        k--;
        var rim=at(x+dx*k,z+dz*k);
        if(rim.high-rim.low<2 || rim.high<rim.uplift+16 || c.uplift>rim.high-22) return null;
        return new Spring(x+dx*k,z+dz*k,dx,dz,(int)ceil(rim.high)-1);
    }
}


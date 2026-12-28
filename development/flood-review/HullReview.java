package tempest.boats;
import static tempest.boats.Hull.Stability.Event.*;
class HullReview {
    static Hull.Surface flood(double v,double angle){return new Hull.Surface(68,0,14,angle,v,0,true,false,0);}
    static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void sweep(double v,double angle){
        var model=new Hull.Stability();
        var flood=flood(v,angle);
        int w=-1,c=-1,recovery=-1;
        double max=0;
        for(int i=0;i<400;i++){
            var r=model.tick(flood,0,c<0);
            if(r==WARN)w=i;
            if(r==CAPSIZE){require(w>=0&&c<0,"without warning");c=i;}
            if(c>=0&&!model.recovering()&&recovery<0)recovery=i;
            max=Math.max(max,Math.abs(model.heel()));
            require(max<=110.0001&&Double.isFinite(model.angularVelocity()),"divergence");
        }
        System.out.printf("v=%.2f slope=%.2f warn=%d capsize=%d recovery=%d maxHeel=%.3f endHeel=%.3f%n",v,angle,w,c,recovery,max,model.heel());
        if(c>=0)require(recovery>c&&recovery-c<120,"righting did not complete");
        if(v==.36&&angle==-22.78)require(c>w&&w>=0&&recovery>c,"high-load control");
    }
    static void controls(){
        var high=flood(.36,-14);
        for(int cut=0;cut<120;cut++){
            var s=new Hull.Stability();
            boolean spill=false;
            for(int i=0;i<cut&&!spill;i++)spill=s.tick(high,0,true)==CAPSIZE;
            var copy=new Hull.Stability();copy.adopt(s.attitude());
            for(int i=0;i<250;i++){
                require(s.tick(i<50?high:null,0,false)==NONE,"disabled spill");
                require(copy.tick(i<50?high:null,0,false)==NONE,"copy spill");
                require(s.attitude().equals(copy.attitude()),"pose");
                require(s.attitude().warningSide()==0,"stale warning");
            }
            require(!s.recovering()&&Math.abs(s.heel())<1.e-3,"still recovering");
        }
        for(double yaw:new double[]{90,270}){
            var s=new Hull.Stability();
            for(int i=0;i<240;i++)require(s.tick(high,yaw,true)==NONE,"head-on spill");
        }
        var s=new Hull.Stability();
        for(int i=0;i<200;i++)require(s.tick(flood(i%2==0?.36:-.36,0),0,true)==NONE,"single spike");
        System.out.println("120 disable and restore sequences, 2 head-on headings, 200 alternating gusts passed");
    }
    public static void main(String...args){
        for(double v:new double[]{.26,.30,.32,.36})for(double angle:new double[]{-22.78,-14,0,14,22.78})sweep(v,angle);
        controls();
    }
}

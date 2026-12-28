/** Angles and phases of the actual two-wave ocean model, sampled at a fixed position. */
public class WaveProbe {
 public static void main(String[] args) {
  for(double amp:new double[]{.38,.46,.60,.68}) {
   int warns=0,tips=0,headOn=0,lead=Integer.MAX_VALUE;
   double grade=0,heel=0,rate=0;
   for(int yaw=0;yaw<360;yaw+=10) {
    var stability=new tempest.boats.Hull.Stability();
    int warned=-1;
    for(int tick=0;tick<2514;tick++){
       boolean aboard=!stability.recovering();
       var h=tempest.boats.Hull.ocean(0,0,yaw,63,1,0,amp,tick*.05,1,aboard);
       grade=Math.max(grade,Math.abs(h.roll()));
       var result=stability.tick(h,yaw,aboard);
       heel=Math.max(heel,Math.abs(stability.heel()));
       rate=Math.max(rate,Math.abs(stability.angularVelocity()));
       if(result==tempest.boats.Hull.Stability.Event.WARN) {warns++;warned=tick;}
       if(result==tempest.boats.Hull.Stability.Event.CAPSIZE) {
         if(warned<0 || tick<=warned || Math.abs(stability.heel())<82)
             throw new AssertionError("missing threshold or prewarning at "+tick);
         lead=Math.min(lead,tick-warned);
         warned=-1;
         tips++;
         if(yaw==90 || yaw==270) headOn++;
       }
    }
   }
   if (tips>0 && amp<=.60 || tips==0 && amp==.68 || tips>warns || headOn>0)
       throw new AssertionError("inconsistent wave response "+amp+" "+tips+" "+headOn);
   System.out.printf("A=%.2f maximum slope=%.3f heel=%.3f angularSpeed=%.3f deg/t warnings=%d tips=%d headOn=%d minLead=%s%n",
           amp,grade,heel,rate,warns,tips,headOn,tips==0?"-":Integer.toString(lead));
  }
 }
}

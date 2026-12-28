import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class TrackAudit {
    record Row(int age,double x,double y,double z,double bed,boolean dry,boolean wet) {
        boolean covered(){return Double.isFinite(bed) && bed>=y+1.8;}
        double d(Row other){return Math.hypot(x-other.x,z-other.z);}
    }
    static void report(int id, List<Row> rows, int start, int end){
        var seen=new HashSet<Long>();
        int covered=0,dry=0,wet=0,turns=0;
        double distance=0,wetDistance=0;
        List<Row> window=rows.stream().filter(r->r.age>=start && r.age<=end).toList();
        if(window.isEmpty())return;
        Row last=null;
        int runStart=0;
        for(int t=0;t<window.size();t++){
            var row=window.get(t);
            if(row.wet)wet++;
            if(row.dry){
                dry++;
                if(row.covered())covered++;
                seen.add((long)Math.floor(row.x)<<32 | ((long)Math.floor(row.z)&0xffffffffL));
            }
            if(last!=null && row.age==last.age+1){
                if(row.dry && last.dry)distance+=row.d(last);
                if(row.wet && last.wet)wetDistance+=row.d(last);
            }
            last=row;
            if(!row.dry || t==window.size()-1){
                int limit=row.dry?t+1:t;
                for(int a=runStart;a<limit-20;a++){
                    int b=a+1;
                    while(b<limit && b<=a+33 && window.get(a).d(window.get(b))<1.45)b++;
                    if(b==limit || b>a+33)continue;
                    int c=b+1;
                    while(c<limit && c<=b+34 && window.get(a).d(window.get(c))>.62)c++;
                    if(c>=limit || c>b+34)continue;
                    turns++;
                    a=c-1;
                }
                runStart=t+1;
            }
        }
        System.out.printf(Locale.ROOT,"%d,%d,%d,%d,%d,%d,%d,%d,%.3f,%.3f,%.3f,%d%n",id,start,end,
                window.size(),dry,covered,wet,seen.size(),distance,wetDistance,window.getFirst().d(window.getLast()),turns);
    }

    public static void main(String[] args)throws Exception{
        var lines=new TreeMap<Integer,List<Row>>();
        try(var in=Files.newBufferedReader(Path.of(args[0]))){
            var header=in.readLine().split(",");
            if(!header[21].equals("floodFeet") || !header[24].equals("realFeet") || !header[27].equals("inWater"))
                throw new IllegalArgumentException("unexpected telemetry schema");
            for(String line;(line=in.readLine())!=null;){
                if(!line.contains(",villager,"))continue;
                var r=line.split(",");
                int age=Integer.parseInt(r[1]);
                if(age<1 || age>1080)continue;
                boolean wet=Boolean.parseBoolean(r[21])||Boolean.parseBoolean(r[24])||Boolean.parseBoolean(r[27]);
                var row=new Row(age,Double.parseDouble(r[5]),Double.parseDouble(r[6]),Double.parseDouble(r[7]),
                        Double.parseDouble(r[16]),!wet&&Boolean.parseBoolean(r[12]),wet);
                lines.computeIfAbsent(Integer.parseInt(r[2]),_->new ArrayList<>()).add(row);
            }
        }
        System.out.println("id,start,end,observations,dryGroundTicks,dryCoveredTicks,wetTicks,dryCells,dryTravel,wetTravel,netTravel,dryReturns");
        lines.forEach((id,rows)->{report(id,rows,1,1080);report(id,rows,340,900);});
    }
}

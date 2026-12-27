package tempest;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record Storm(int kind,int age,int duration,int strength,double x,double y,double z,
                    int radius,int rise,int quality,float heat,Wind wind,Basin basin,
                    boolean compound,int drainStart) implements CustomPacketPayload {
    public static final Type<Storm> TYPE=new Type<>(Identifier.fromNamespaceAndPath("littoral_world","storm"));
    public static final StreamCodec<RegistryFriendlyByteBuf,Storm> CODEC=StreamCodec.of((b,s)->{
        b.writeInt(s.kind).writeInt(s.age).writeInt(s.duration).writeInt(s.strength);
        b.writeDouble(s.x).writeDouble(s.y).writeDouble(s.z);
        b.writeInt(s.radius).writeInt(s.rise).writeInt(s.quality).writeFloat(s.heat);
        b.writeFloat(s.wind.x()).writeFloat(s.wind.z());
        if(s.kind==4)b.writeBoolean(s.compound).writeInt(s.drainStart).writeLong(s.basin.id());
    },b->{
        int kind=b.readInt(),age=b.readInt(),duration=b.readInt(),strength=b.readInt();
        double x=b.readDouble(),y=b.readDouble(),z=b.readDouble();
        int radius=b.readInt(),rise=b.readInt(),quality=b.readInt();
        float heat=b.readFloat();
        Wind wind=new Wind(b.readFloat(),b.readFloat());
        Basin basin=null;
        boolean compound=false;
        int drainStart=-1;
        if(kind==4){
            compound=b.readBoolean();
            drainStart=b.readInt();
            // Single-player only. Keep the solver on its owner thread. Client readers can
            // access only the published, immutable snapshot for this exact weather event.
            long id=b.readLong();
            Storm active=Tempest.serverStorm();
            if(active!=null && active.hydraulic() && active.basin().id()==id)basin=active.basin();
        }
        return new Storm(kind,age,duration,strength,x,y,z,radius,rise,quality,heat,wind,basin,compound,drainStart);
    });
    public Type<Storm> type(){return TYPE;}
    static Storm clear(Wind wind){return new Storm(0,0,1,0,0,0,0,0,0,1,0,wind,null,false,-1);}

    Storm update(int ticks,int power,int detail,double base){
        return new Storm(kind,ticks,duration,power,x,base,z,radius,rise,detail,heat,wind,basin,compound,drainStart);
    }
    public int warningTicks(){return Math.min(100,duration/10);}
    public boolean hydraulic(){return kind==4 && basin!=null;}
    public boolean draining(){return drainStart>=0;}
    public int endTick(){return draining()&&hydraulic()?basin.frame().age()+Math.max(1,basin.drainTicks()):duration;}
    Storm drain(int ticks){
        return new Storm(kind,ticks,duration,strength,x,y,z,radius,rise,quality,heat,wind,basin,compound,ticks);
    }
    public boolean tornado(){return (kind==1 || compound) && !draining();}
    boolean thunder(){return (kind==2 || kind==4) && !draining();}
    public float height(float ticks){return hydraulic()?basin.frame().maxDepth():0;}
    private double travel(double t){return kind==1?t*.94+2*Math.sin(t*.33):compound?14*Math.sin(t*.087):0;}
    private double turn(double t){return kind==1?5*Math.sin(t*.21):compound?7*Math.sin(t*.19):0;}
    public double driftX(double t){return wind.x()*travel(t)-wind.z()*turn(t);}
    public double driftZ(double t){return wind.z()*travel(t)+wind.x()*turn(t);}
    public double power(double ticks){
        if(draining())return 0;
        return strength*.01*Math.clamp(Math.min(ticks-warningTicks(),duration-ticks)/Math.min(95.,duration*.25),0.,1.);
    }
    double seaPower(double px,double pz,double ticks){
        double d=Math.hypot(px-x-driftX(ticks*.05),pz-z-driftZ(ticks*.05));
        return power(ticks)*Math.clamp((190-d)/110,0.,1.)*(kind==3?.40:kind==4&&!compound?.55:1);
    }
}

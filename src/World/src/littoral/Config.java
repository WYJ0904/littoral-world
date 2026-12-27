package littoral;

import net.fabricmc.loader.api.FabricLoader;
import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;
import org.slf4j.LoggerFactory;

/** Published as a single immutable snapshot to both the integrated server and renderer. */
public record Config(int profile, int physics, int radius, int maxBodies, int chance, int strength,
                     int hazard, int resolution, int shader, int fluids, int weather, int difficulty, int severity,
                     boolean allowDamage) {
    private static final Path FILE=FabricLoader.getInstance().getConfigDir().resolve("littoral-world.properties");
    private static volatile Config current=preset(2);
    public static Config current(){return current;}
    /** Severity is persistent, permission is never inherited by a new session. */
    public int disaster(){return allowDamage?hazard:0;}
    public boolean destruction(){return disaster()>0;}
    public static Config preset(int id){
        return switch(id){
            case 1 -> new Config(1,2,48,192,15,75,2,64,1,2,1,2,65,false);
            case 3 -> new Config(3,2,48,192,15,75,2,128,3,2,3,2,65,false);
            default -> new Config(2,2,48,192,15,75,2,128,2,2,2,2,65,false);
        };
    }
    public Config {
        profile=Math.clamp(profile,1,3);
        physics=Math.clamp(physics,0,3);
        radius=Math.clamp(radius,16,96);
        maxBodies=Math.clamp(maxBodies,16,320);
        chance=Math.clamp(chance,0,100);
        strength=Math.clamp(strength,10,100);
        resolution=resolution==128?128:64;
        shader=Math.clamp(shader,1,3);
        fluids=Math.clamp(fluids,0,3);
        weather=Math.clamp(weather,1,3);
        difficulty=Math.clamp(difficulty,1,3);
        severity=Math.clamp(severity,1,100);
        if(hazard<0 || hazard>3)hazard=0;
        if(hazard==0)allowDamage=false;
    }
    private static int read(Properties values,String key,int fallback){
        try{return Integer.parseInt(values.getProperty(key,"").strip());}
        catch(NumberFormatException ex){return fallback;}
    }
    static void load(){
        try{
            if(!Files.isRegularFile(FILE)){save(preset(2));return;}
            Properties p=new Properties();
            try(var r=Files.newBufferedReader(FILE)){p.load(r);}
            Config d=preset(read(p,"profile",2));
            current=new Config(d.profile,read(p,"physics",d.physics),read(p,"radius",d.radius),
                read(p,"maxBodies",d.maxBodies),read(p,"chance",d.chance),read(p,"strength",d.strength),
                read(p,"hazard",d.hazard),read(p,"resolution",d.resolution),read(p,"shader",d.shader),read(p,"fluids",d.fluids),
                read(p,"weather",d.weather),read(p,"difficulty",d.difficulty),read(p,"severity",d.severity),false);
        }catch(IOException|IllegalArgumentException ex){
            current=preset(2);
            LoggerFactory.getLogger("Littoral").warn("Using safe defaults after configuration error",ex);
        }
    }
    static synchronized void save(Config next) throws IOException {
        Files.createDirectories(FILE.getParent());
        Path draft=Files.createTempFile(FILE.getParent(),"lw-",".tmp");
        try{
            Files.writeString(draft,"""
                # Littoral World 3.0. Disaster block damage is session-only and always starts off.
                profile=%d
                hazard=%d
                physics=%d
                radius=%d
                maxBodies=%d
                chance=%d
                strength=%d
                resolution=%d
                shader=%d
                fluids=%d
                weather=%d
                difficulty=%d
                severity=%d
                """.formatted(next.profile,next.hazard,next.physics,next.radius,next.maxBodies,next.chance,
                    next.strength,next.resolution,next.shader,next.fluids,next.weather,next.difficulty,next.severity));
            try{Files.move(draft,FILE,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException ex){Files.move(draft,FILE,StandardCopyOption.REPLACE_EXISTING);}
            current=next;
        }finally{Files.deleteIfExists(draft);}
    }
    public static synchronized void disarm(){
        Config c=current;
        if(c.allowDamage)current=new Config(c.profile,c.physics,c.radius,c.maxBodies,c.chance,c.strength,
            c.hazard,c.resolution,c.shader,c.fluids,c.weather,c.difficulty,c.severity,false);
    }
}


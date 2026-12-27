package survey;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.worldselection.*;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.phys.*;
import harbour.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.*;

public final class Lab implements ClientModInitializer {
    static final Path dir=Path.of("observations",System.getProperty("lw.tag"));
    static final Path file=Path.of("go");
    static final BlockingQueue<String> jobs=new LinkedBlockingQueue<>();
    static final String save=System.getProperty("lw.save");
    static final AtomicInteger shots=new AtomicInteger();
    static final ExecutorService io=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"Survey pictures");t.setDaemon(true);return t;});
    static boolean opened,ready,close,exiting,create,stopped;
    static boolean doReopen,reopened;
    static java.nio.channels.FileChannel heldConfig;
    static long deadline;
    static volatile boolean serverTask;
    static long pulse,next,until,activity;
    static String previous="";
    static void log(String s){System.out.println("[LW3QA] "+System.currentTimeMillis()+" "+s);}
    static final ArrayDeque<int[]> regions=new ArrayDeque<>();
    static final Map<String,List<Settlements.Found>> found=new HashMap<>();
    static final List<String> sample=new ArrayList<>();
    static int checked;
    static volatile boolean searching;
    static String poll="";
    static boolean reopenChecks=true;
    static double slowest;
    static long surveyNanos;
    @Override public void onInitializeClient(){
        if(!Boolean.getBoolean("lw.disposable") ||
           !Path.of("").toAbsolutePath().normalize().startsWith(Path.of(System.getProperty("lw.private")).toAbsolutePath().normalize()) ||
           !Files.isRegularFile(Path.of(".test-sentinel")))throw new IllegalStateException("disposable V3 QA only");
        dynamics.ResumeProbe.init();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server->RigidChecks.resetOnStop());
        ClientTickEvents.START_CLIENT_TICK.register(SeaProbe::input);
        ClientTickEvents.END_CLIENT_TICK.register(SeaProbe::clientTick);
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(server.getPlayerList().getPlayers().isEmpty())return;
            ServerPlayer p=server.getPlayerList().getPlayers().getFirst();
            if(!regions.isEmpty()){
                long start=System.nanoTime();
                do{
                    int[] q=regions.removeFirst();checked++;
                    var f=Settlements.survey(p.level(),q[0],q[1]);
                    if(f.isPresent()){
                        var r=f.get();String k=r.kind().name();
                        var list=found.computeIfAbsent(k,v->new ArrayList<>());list.add(r);
                        if(list.size()<=8)log("FOUND "+k+" "+list.size()+" region="+q[0]+","+q[1]+" "+r);
                    }
                }while(!regions.isEmpty() && System.nanoTime()-start<3_000_000L);
                long dt=System.nanoTime()-start;
                surveyNanos+=dt;slowest=Math.max(slowest,dt*1e-6);
                if(regions.isEmpty()){
                    var counts=new TreeMap<String,Integer>();
                    found.forEach((k,a)->counts.put(k,a.size()));
                    searching=false;
                    log("SURVEY_DONE "+checked+" candidates "+counts+" search_ms="+surveyNanos*1e-6+" slowestBatch="+slowest);
                }
            }
            if(server.getTickCount()%100==0){
                log("WEATHER "+tempest.Tempest.diagnostics()+" MSPT="+server.getAverageTickTimeNanos()*1e-6);
            }
            dynamics.ResumeProbe.resumed();
            Extra.tick(p);
            survey.rigidcheck.Sand.step(p);
            StormAudit.step(p);
            IslandCheck.step(p);
            RigidFrames.tickServer(p);
        });
    }
    static void inspect(ServerPlayer p){
        var l=p.level();var b=p.blockPosition();
        String generator=l.getChunkSource().getGenerator().getClass().getName();
        if(l.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator g)generator=g.generatorSettings().unwrapKey().toString();
        log("WORLD "+l.getSeed()+" generator="+generator+" mode="+p.gameMode.getGameModeForPlayer()+" position="+b+
              " ground="+l.getBlockState(b.below())+" feet="+l.getBlockState(b)+" head="+l.getBlockState(b.above())+" biome="+l.getBiome(b).unwrapKey()+" clock="+l.getOverworldClockTime()+
              " physics="+dynamics.Dynamics.active()+"/"+dynamics.Dynamics.pending()+" created="+dynamics.Dynamics.totalCreated());
    }
    static void travel(ServerPlayer p,double x,double y,double z,float yaw,float pitch){
        p.teleportTo(p.level(),x,y,z,Set.of(),yaw,pitch,true);
        log("TRAVEL "+x+","+y+","+z+" "+yaw+","+pitch);
    }
    static void run(ServerPlayer p,String line) throws Exception{
        String[] a=line.strip().split(" +");var l=p.level();
        switch(a[0]){
            case "survey" -> {
                searching=true;checked=0;slowest=surveyNanos=0;regions.clear();found.clear();
                int n=Integer.parseInt(a[1]);
                for(int r=0;r<=n;r++)for(int z=-r;z<=r;z++)for(int x=-r;x<=r;x++)if(Math.max(Math.abs(x),Math.abs(z))==r)
                    regions.addLast(new int[]{x,z});
            }
            case "site" -> PortSite.run(p,a);
            case "visit" -> {
                var r=found.get(a[1].toUpperCase(Locale.ROOT)).get(a.length>2?Integer.parseInt(a[2])-1:0);
                var b=r.center();l.getChunkAt(b);
                int x=b.getX(),z=b.getZ();int y=l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
                log("VISIT "+r+" actual_y="+y);
                travel(p,x+.5,Math.max(b.getY()+1,y)+.1,z+.5,0,12);
            }
            case "tp" -> travel(p,Double.parseDouble(a[1]),Double.parseDouble(a[2]),Double.parseDouble(a[3]),Float.parseFloat(a[4]),Float.parseFloat(a[5]));
            case "mode" -> p.setGameMode(GameType.valueOf(a[1].toUpperCase(Locale.ROOT)));
            case "inspect" -> inspect(p);
            case "sand" -> survey.rigidcheck.Sand.start(p);
            case "band" -> {if(a[1].equals("start"))IslandCheck.start(p);else IslandCheck.finish(p);}
            case "audit" -> StormAudit.command(p,a);
            case "ownership" -> dynamics.ResumeProbe.report();
            case "transit" -> {
                dynamics.ResumeProbe.arm();
                RigidChecks.run(p,new String[]{"rigid","iron"});
            }
            case "check" -> Mechanics.command(p,a);
            case "villages" -> VillageProbe.run(p,a);
            case "near" -> {
                var e=l.getEntity(Integer.parseInt(a[1]));if(e==null)break;
                for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL){
                    var b=e.blockPosition().relative(dir);
                    if(l.getBlockState(b).isAir() && l.getBlockState(b.above()).isAir() && !l.getBlockState(b.below()).isAir()){
                        travel(p,b.getX()+.5,b.getY(),b.getZ()+.5,dir.getOpposite().toYRot(),8);break;
                    }
                }
            }
            case "time" -> l.getServer().getCommands().performPrefixedCommand(l.getServer().createCommandSourceStack(),"time set "+a[1]);
            case "weather" -> log("WEATHER_NOW "+tempest.Tempest.diagnostics());
            default -> Extra.run(p,a);
        }
    }
    static void post(Minecraft m,String line){
        var s=m.getSingleplayerServer();
        if(s==null){log("NO_SERVER");return;}
        serverTask=true;
        s.execute(()->{
            try{run(s.getPlayerList().getPlayers().getFirst(),line);}
            catch(Throwable ex){log("SERVER_TEST_FAIL "+ex);ex.printStackTrace();}
            finally{serverTask=false;}
        });
    }
    static List<AbstractWidget> controls(Screen s){
        var out=new ArrayList<AbstractWidget>();
        for(var x:s.children())if(x instanceof AbstractWidget b && b.isVisible())out.add(b);
        return out;
    }
    static boolean click(Screen s,String label){
        var control=controls(s).stream().filter(x->x.active&&x.getMessage().getString().contains(label)).findFirst().orElse(null);
        if(control==null){log("MISSING_CONTROL "+label+" "+labels(s));return false;}
        var point=new MouseButtonEvent(control.getX()+control.getWidth()*.5,control.getY()+control.getHeight()*.5,new MouseButtonInfo(1,0));
        boolean clicked=s.mouseClicked(point,false);s.mouseReleased(point);
        String route="screen";
        if(!clicked && s==Minecraft.getInstance().gui.screen() && control instanceof Button b){
            b.onPress(point.buttonInfo());clicked=true;route="button";
        }
        log("PRESS "+label+" clicked="+clicked+" via="+route+" at="+control.getX()+","+control.getY());
        return clicked;
    }
    static String labels(Screen screen){
        if(screen==null)return "-";
        return controls(screen).stream().map(w->w.getMessage().getString()+"/"+w.active).toList().toString();
    }
    static void picture(Minecraft m,String name){
        shots.incrementAndGet();
        Screenshot.takeScreenshot(m.gameRenderer.mainRenderTarget(),im->io.submit(()->{
            try(im){im.writeToFile(dir.resolve(name+".png"));log("CHECK_IMAGE "+name);}
            catch(Exception e){log("IMAGE_FAILED "+e);}finally{shots.decrementAndGet();}
        }));
    }
    public static void tick(Minecraft m){
        if(stopped)return;
        try{
            m.getFramerateLimitTracker().onInputReceived();
            long t=System.nanoTime();
            RigidFrames.render(m);
            if(deadline==0 && Boolean.getBoolean("lw.smoke"))deadline=t+Long.getLong("lw.guardSeconds",300L)*1_000_000_000L;
            if(deadline>0 && t>deadline && !close){close=true;doReopen=false;until=0;log("TIME_LIMIT");}
            if(t<next && !poll.equals("release"))return;
            next=t+85_000_000L;
            var screen=m.gui.screen();var overlay=m.gui.overlay();
            var name=screen==null?"-":screen.getClass().getSimpleName();
            if(t>pulse || !name.equals(previous)){
                if(!name.equals(previous))log("PAGE "+name+" "+labels(screen));
                previous=name;pulse=t+15_000_000_000L;
                log("STATE "+name+" overlay="+(overlay==null?"-":overlay.getClass().getSimpleName())+
                    " activeChunks="+(m.level==null?0:m.level.getChunkSource().getLoadedChunksCount())+" pos="+(m.player==null?"-":m.player.position()));
            }
            if(Files.exists(Path.of("stop.qa"))){Files.delete(Path.of("stop.qa"));close=true;until=0;}
            if(close){
                if(t<until||shots.get()>0||serverTask)return;
                if(m.getSingleplayerServer()!=null && m.player!=null && !exiting){
                    exiting=true;log("SAVE_AND_LEAVE");m.disconnectWithSavingScreen();SeaProbe.finish();RigidFrames.finish();m.gui.setScreen(new TitleScreen());until=System.nanoTime()+2_300_000_000L;
                }else if(m.getSingleplayerServer()==null && overlay==null){
                    if(doReopen && !reopened){
                        doReopen=false;reopened=true;close=exiting=ready=opened=false;
                        SeaProbe.boatId=-1;
                        if(!Files.isRegularFile(Path.of("saves",save,"level.dat"))){log("NO_REOPEN");stopped=true;m.stop();}
                        return;
                    }
                    stopped=true;io.shutdown();log("EXIT");m.stop();
                }
                return;
            }
            if(serverTask || overlay!=null || t<until)return;
            if(screen instanceof DeathScreen && m.player!=null && ready){
                log("QA_PLAYER_DIED");m.player.respawn();m.gui.setScreen(null);until=t+2_000_000_000L;return;
            }
            if(!opened && screen instanceof TitleScreen){
                if(!"LW30QA".equals(m.getUser().getName()))throw new IllegalStateException("isolated profile only");
                Files.createDirectories(dir);opened=true;
                if(Files.isRegularFile(Path.of("saves",save,"level.dat"))){
                    log("REOPEN "+save);m.createWorldOpenFlows().openWorld(save,()->log("OPEN_CANCEL"));
                }else{log("FRESH_RANDOM "+save);CreateWorldScreen.openFresh(m,()->log("FRESH_CANCEL"));}
                return;
            }
            if(!ready && screen instanceof CreateWorldScreen c && !create){
                var ui=c.getUiState();
                log("NEW_UI preset="+ui.getWorldType().preset().unwrapKey()+" seedField="+ui.getSeed()+" gameMode="+ui.getGameMode());
                for(var v:controls(c))if(v instanceof EditBox e && e.active)e.setValue(save);
                ui.setName(save);
                click(c,Component.translatable("selectWorld.create").getString());create=true;
                until=t+1_100_000_000L;return;
            }
            if(!ready && m.player!=null&&m.level!=null&&m.getSingleplayerServer()!=null&&screen==null){
                ready=true;log("JOIN "+m.gameRenderer.mainRenderTarget().width+"x"+m.gameRenderer.mainRenderTarget().height+" "+littoral.Config.current());
                post(m,"inspect");until=t+2_300_000_000L;
                if(reopened && reopenChecks && jobs.isEmpty())jobs.addAll(List.of("cfg","inspect","hydro verify","quit"));return;
            }
            if(reopened && !ready)return;
            if(jobs.isEmpty() && Files.exists(file)){
                var batch=Files.readAllLines(file);
                if(ready || batch.getFirst().startsWith("now")){
                    Files.delete(file);jobs.addAll(batch);
                }
            }
            if(!poll.isEmpty()){
                if(switch(poll){
                    case "survey" -> searching;
                    case "collapse" -> RigidChecks.busy() && !RigidChecks.collapseReady();
                    case "sand" -> survey.rigidcheck.Sand.busy();
                    case "event" -> tempest.Tempest.serverStorm()==null;
                    case "fuse" -> RigidChecks.busy() && (RigidChecks.firstFuse()<0 || RigidChecks.firstFuse()>20);
                    case "release" -> RigidChecks.busy() && dynamics.Dynamics.moving()==0;
                    case "physics" -> RigidChecks.busy();
                    case "drain" -> tempest.Tempest.serverStorm()!=null;
                    case "quiet" -> dynamics.Dynamics.moving()!=0 || dynamics.Dynamics.pending()>0;
                    default -> throw new IllegalArgumentException(poll);
                })return;
                log("AWAITED "+poll);poll="";
            }
            if(jobs.isEmpty())return;
            String line=jobs.remove().strip();if(line.isEmpty()||line.equals("now"))return;
            String[] a=line.split(" +");log("RUN "+line);
            switch(a[0]){
                case "reopen" -> {doReopen=true;close=true;until=t+500_000_000L;}
                case "suspend" -> {
                    if(dynamics.Dynamics.moving()==0 || !RigidChecks.caseName().equals("iron"))throw new IllegalStateException("should close in flight");
                    doReopen=true;close=true;until=0;
                    next=0;
                }
                case "clientinfo" -> {
                    var w=tempest.WeatherView.localStorm();
                    log("RENDER kind="+(w==null?0:w.kind())+" "+tempest.WeatherView.diagnostics());
                }
                case "perf" -> Telemetry.command(m,a,dir);
                case "frames" -> RigidFrames.start(a);
                case "await" -> {poll=a[1];if(poll.equals("release"))next=0;}
                case "quit" -> {close=true;until=t+500_000_000L;}
                case "wait" -> until=t+Long.parseLong(a[1])*1_000_000L;
                case "mark" -> Files.writeString(dir.resolve(a[1]+".ok"),"done");
                case "shot" -> picture(m,a[1]);
                case "settings" -> m.gui.setScreen(new OptionsScreen(screen,m.options));
                case "press" -> click(screen,line.substring(6));
                case "lockconfig" -> {
                    Path local=Path.of("config","littoral-world.properties");
                    if(heldConfig!=null || Files.isSymbolicLink(local) || !Boolean.getBoolean("lw.disposable"))throw new IllegalStateException();
                    heldConfig=java.nio.channels.FileChannel.open(local,StandardOpenOption.READ,com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE);
                    log("read-only fixture held");
                }
                case "unlockconfig" -> {
                    heldConfig.close();heldConfig=null;
                    log("released fixture, disarmed="+!littoral.Config.current().allowDamage());
                }
                case "buttons" -> log("WIDGETS "+labels(screen));
                case "surface" -> m.options.keyJump.setDown(a[1].equals("on"));
                case "sneak" -> m.options.keyShift.setDown(a[1].equals("on"));
                case "back" -> {if(screen!=null)screen.onClose();}
                case "game" -> m.gui.setScreen(null);
                case "cfg" -> log("CFG "+littoral.Config.current()+" packs="+m.getResourcePackRepository().getSelectedIds()+" view="+m.options.renderDistance().get()+" sim="+m.options.simulationDistance().get());
                default -> post(m,line);
            }
        }catch(Throwable e){log("LAB_FAIL "+e);e.printStackTrace();jobs.clear();until=System.nanoTime()+1_000_000_000L;}
    }
}


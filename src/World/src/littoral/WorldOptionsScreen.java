package littoral;

import java.io.IOException;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

/** A draft survives GUI scale changes. Only Apply publishes settings to the running world. */
public final class WorldOptionsScreen extends Screen {
    private enum Value {
        PHYSICS("物理复杂度","低、中、高档每刻最多接收 8、16、24 格，繁忙时进一步限流。重力保持一致。关闭会停止新计算，在途资源按当前实际位置回收。",0,1,2,3),
        CHANCE("自然天气概率","每个空闲分钟尝试触发局地天气的概率。设为 0 仅停用新的局地事件，保留原版天气。",0,5,10,15,20,30,45,60,80,100),
        RADIUS("物理范围","围绕玩家的结构检测距离。过远的结构不参与新的连锁计算。",16,24,32,40,48,56,64,80,96),
        STRENGTH("天气强度","影响新风暴的风力和可见度。",10,25,40,55,65,75,85,90,100),
        CAP("动态方块上限","限制本模组正在模拟的真实方块。预算不足时不直接搬移方块。",16,32,48,64,80,96,112,128,160,192,240,320),
        HAZARD("灾害等级","关闭、轻度、真实、极端。强度与是否允许永久损坏方块分开设置。关闭时停用自动局地天气，洪水逐步退去。",0,1,2,3),
        FLUIDS("流体复杂度","调节水与熔岩的局部网格。下场洪水最多扩展到 128、192 或 256 个已加载区块。关闭后逐渐退水，原版流体保留。",0,1,2,3),
        WEATHER("天气画质","调节风暴体积采样和粒子预算。",1,2,3),
        RES("Surface 材质","切换 64× 或 128× 资源包。应用后会重新加载资源。",64,128),
        SHADER("Littoral 光影","切换 Littoral 光影的阴影、反射、云和环境采样。",1,2,3),
        DIFFICULTY("环境难度","影响风浪、航行与水流的作用力度，独立于原版生物难度。",1,2,3),
        SEVERITY("灾害强度","调节降水补给、侵蚀冲击和风毁强度。不会自动授予破坏权限。",1,10,25,40,55,65,75,85,95,100),
        DAMAGE("允许永久破坏","需进入单人世界后确认。轻度也可损伤农田。真实和极端可能冲毁整个聚落。仅限本次会话。",0,1);
        final String name,info;
        final int[] choices;
        Value(String n,String t,int... values){name=n;info=t;choices=values;}
        int next(int number){
            for(int v:choices)if(v>number)return v;
            return choices[0];
        }
        String caption(int n){
            return name+"   "+switch(this){
                case RADIUS -> n+" 格";
                case CAP -> String.valueOf(n);
                case CHANCE,STRENGTH,SEVERITY -> n+"%";
                case HAZARD -> switch(n){case 1->"轻度";case 2->"真实";case 3->"§c极端";default->"关闭";};
                case DAMAGE -> n==0?"否":"§c是（本次）";
                case DIFFICULTY -> n==1?"轻松":n==2?"标准":"挑战";
                case RES -> n+"×";
                default -> switch(n){case 1->"低";case 2->"中";case 3->"高";default->"关";};
            };
        }
    }
    private static final String[] TITLES={"","性能","均衡","高画质"};
    private final Screen parent;
    private final EnumMap<Value,Integer> values=new EnumMap<>(Value.class);
    private final EnumMap<Value,Button> buttons=new EnumMap<>(Value.class);
    private final Button[] presets=new Button[4];
    private int preset,noteY;
    private boolean warned,selectedPreset;
    private String note="天气破坏须单独授权。拆改承重或爆炸仍会改变方块。";
    private Button apply;
    public WorldOptionsScreen(Screen parent){
        super(Component.literal("Littoral World 3.0"));
        this.parent=parent;
        load(Config.current(),false);
    }
    private void load(Config c,boolean retain){
        preset=c.profile();
        values.put(Value.RES,c.resolution());
        values.put(Value.SHADER,c.shader());
        values.put(Value.WEATHER,c.weather());
        if(!retain){
            values.put(Value.PHYSICS,c.physics());
            values.put(Value.RADIUS,c.radius());
            values.put(Value.CAP,c.maxBodies());
            values.put(Value.FLUIDS,c.fluids());
            values.put(Value.HAZARD,c.hazard());
            values.put(Value.CHANCE,c.chance());
            values.put(Value.STRENGTH,c.strength());
            values.put(Value.DAMAGE,c.allowDamage()?1:0);
            values.put(Value.SEVERITY,c.severity());
            values.put(Value.DIFFICULTY,c.difficulty());
        }
    }
    private Config draft(){
        return new Config(preset,values.get(Value.PHYSICS),values.get(Value.RADIUS),values.get(Value.CAP),
            values.get(Value.CHANCE),values.get(Value.STRENGTH),values.get(Value.HAZARD),
            values.get(Value.RES),values.get(Value.SHADER),values.get(Value.FLUIDS),values.get(Value.WEATHER),values.get(Value.DIFFICULTY),values.get(Value.SEVERITY),values.get(Value.DAMAGE)==1);
    }
    private boolean local(){
        var server=minecraft.getSingleplayerServer();
        return server!=null && !server.isPublished() && minecraft.level!=null;
    }
    private void refresh(){
        for(int i=1;i<=3;i++)presets[i].setMessage(Component.literal((preset==i?"§b◆  ":"")+TITLES[i]));
        buttons.forEach((key,b)->b.setMessage(Component.literal(key.caption(values.get(key)))));
        buttons.get(Value.DAMAGE).active=local() && values.get(Value.HAZARD)>0;
        apply.setMessage(Component.literal(warned?"§c确认允许破坏":"应用设置"));
    }
    private void edit(Value key){
        values.put(key,key.next(values.get(key)));
        if(key==Value.HAZARD && values.get(key)==0)values.put(Value.DAMAGE,0);
        warned=false;
        note=key==Value.DAMAGE && values.get(key)>0?
            "§c永久损失无法自动撤销。请先备份。":"更改尚未应用";
        refresh();
    }
    private void commit(){
        Config before=Config.current();
        if(!local())values.put(Value.DAMAGE,0);
        Config after=draft();
        if(after.disaster()>before.disaster() && !warned){
            warned=true;note=after.disaster()>=2?"§c允许冲毁地基、建筑和道路？仅限本次会话。":"§6允许损伤作物和表土？仅限本次会话。";refresh();return;
        }
        // Revocation is immediate even on a read-only disk. Never retain the old,
        // higher damage level merely because a preferences file could not be replaced.
        boolean revoke=before.allowDamage() && (!after.allowDamage() || after.hazard()<before.hazard()
                || after.fluids()==0 && before.fluids()!=0 || after.severity()<before.severity());
        if(revoke)Config.disarm();
        try{
            Config.save(after);warned=false;note="设置已应用";refresh();
            Graphics.apply(before,after,selectedPreset,s->note=s);
            selectedPreset=false;
            LoggerFactory.getLogger("Littoral").info("Applied settings {}",after);
        }catch(IOException e){
            LoggerFactory.getLogger("Littoral").error("Could not save settings",e);
            if(revoke){
                values.put(Value.DAMAGE,0);warned=false;refresh();
            }
            note=revoke?"§c破坏已关闭，其余设置未保存。请检查目录权限。":"§c未能写入配置。请检查目录权限。";
        }
    }
    @Override protected void init(){
        int w=Math.min(332,width-16),x=(width-w)/2;
        int step=Math.min(24,Math.max(13,(height-69)/8)),h=Math.min(20,step-1);
        int top=Math.max(19,(height-(8*step+24))/2);
        for(int i=1;i<=3;i++){
            final int id=i;
            int a=(i-1)*(w+4)/3,b=i*(w+4)/3;
            presets[i]=addRenderableWidget(Button.builder(Component.literal(TITLES[i]),btn->{
                load(Config.preset(id),true);warned=false;selectedPreset=true;
                note="画质已选"+TITLES[id]+"。物理、灾害和授权保持不变。";refresh();
            }).tooltip(Component.literal("只调整画质、材质、视距和采样。不改变物理或灾害。")).bounds(x+a,top,b-a-4,h).build());
        }
        int cell=(w-6)/2;
        for(Value value:Value.values()){
            int id=value.ordinal();
            var b=Button.builder(Component.literal(value.name),btn->edit(value)).bounds(
                x+(id%2)*(cell+6),top+step+5+(id/2)*step,value==Value.DAMAGE?w:cell,h);
            b.tooltip(Component.literal(value==Value.DAMAGE&&!local()?"只可在已进入的单人世界授权":value.info));
            buttons.put(value,addRenderableWidget(b.build()));
        }
        noteY=top+8*step+7;
        int footer=noteY+16;
        apply=addRenderableWidget(Button.builder(Component.literal("应用设置"),b->commit()).bounds(x,footer,cell,20).build());
        addRenderableWidget(Button.builder(Component.literal("返回"),b->onClose()).bounds(x+cell+6,footer,cell,20).tooltip(Component.literal("放弃未应用的修改并返回")).build());
        refresh();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g){
        super.extractRenderState(g);
        g.centeredText(font,title,width/2,presets[1].getY()-16,0xfff0f6ff);
        g.centeredText(font,font.plainSubstrByWidth(note,Math.min(480,width-14)),width/2,noteY,0xffb6e4de);
    }
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
}


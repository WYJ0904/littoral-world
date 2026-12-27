package tempest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import littoral.Config;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import static net.minecraft.commands.arguments.IntegerArgument.getInteger;
import static net.minecraft.commands.arguments.IntegerArgument.integer;

/** Own only /tempest. Use the vanilla /weather permission check for every mutation. */
final class TempestCommands {
    private final Tempest weather;
    TempestCommands(Tempest weather){this.weather=weather;}

    void register(CommandDispatcher<CommandSourceStack> dispatcher){
        var root=Commands.literal("tempest").executes(c->{
            c.getSource().sendSuccess(()->Component.translatable("tempest.usage"),false);
            return 1;
        });
        root.then(Commands.literal("status").executes(c->weather.status(c.getSource())));
        root.then(Commands.literal("stop").executes(c->{
            var src=c.getSource();
            return permitted(src)?weather.cancel(src):0;
        }));
        for(int id=1;id<=6;id++){
            int kind=id==6?4:id;
            var event=Commands.literal(id==6?"compound":Tempest.KINDS[kind]);
            var intensity=Commands.argument("intensity",integer(10,100));
            var seconds=Commands.argument("seconds",integer(10,1800));
            var distance=Commands.argument("distance",integer(0,160));
            bind(event,kind,id==6,0);
            bind(intensity,kind,id==6,1);
            bind(seconds,kind,id==6,2);
            bind(distance,kind,id==6,3);
            root.then(event.then(intensity.then(seconds.then(distance))));
        }
        dispatcher.register(root);
    }

    private void bind(ArgumentBuilder<CommandSourceStack,?> node,int kind,boolean compound,int argc){
        node.executes(c->start(c,kind,compound,argc));
        if(kind==4 && !compound)
            node.then(Commands.literal("compound").executes(c->start(c,kind,true,argc)));
    }

    private boolean permitted(CommandSourceStack src){
        if(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS).test(src))return true;
        src.sendFailure(Component.translatable("tempest.permission"));
        return false;
    }

    private int start(CommandContext<CommandSourceStack> c,int kind,boolean compound,int argc){
        if(!permitted(c.getSource()))return 0;
        int strength=argc>=1?getInteger(c,"intensity"):Config.current().strength();
        int seconds=argc>=2?getInteger(c,"seconds"):kind==4?100:75;
        int distance=argc>=3?getInteger(c,"distance"):kind==1?32:24;
        return weather.start(c.getSource(),kind,compound,strength,seconds,distance);
    }
}

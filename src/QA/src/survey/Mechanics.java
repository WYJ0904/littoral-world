package survey;

import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import tempest.Tempest;
import static survey.Lab.log;

/** Disposable test fixtures only. Does not run from production entry points. */
final class Mechanics {
    static void command(ServerPlayer p,String[] a){
        if(!Boolean.getBoolean("lw.disposable"))throw new IllegalStateException("Test lab only");
        var level=p.level();
        var server=level.getServer();
        switch(a[1]){
            case "user","op" -> {
                var src=p.createCommandSourceStack();
                if(a[1].equals("op"))src=src.withPermission(server.createCommandSourceStack().permissions());
                String q=String.join(" ",Arrays.copyOfRange(a,2,a.length));
                server.getCommands().performPrefixedCommand(src.withCallback((ok,res)->log("BRIGADIER "+a[1]+" "+q+" result="+ok+","+res)),q);
                var s=Tempest.serverStorm();
                log("AFTER "+q+" kind="+(s==null?"none":s.kind()+" strength="+s.strength()+" duration="+s.duration()+" compound="+s.compound()));
            }
            default -> throw new IllegalArgumentException(a[1]);
        }
    }
}


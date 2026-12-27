package littoral;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

public final class Littoral implements ModInitializer {
    @Override public void onInitialize(){
        Config.load();
        ServerLifecycleEvents.SERVER_STARTING.register(server->Config.disarm());
        ServerLifecycleEvents.SERVER_STOPPING.register(server->Config.disarm());
    }
}


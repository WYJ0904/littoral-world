package littoral;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;

public final class LittoralClient implements ClientModInitializer {
    @Override public void onInitializeClient(){
        ScreenEvents.AFTER_INIT.register((mc,screen,width,height)->{
            if(!(screen instanceof OptionsScreen))return;
            var controls=Screens.getWidgets(screen);
            if(controls.stream().anyMatch(b->b.getMessage().getString().equals("Littoral World")))return;
            controls.add(Button.builder(Component.literal("Littoral World"),
                b->mc.gui.setScreen(new WorldOptionsScreen(screen)))
                .bounds(6,5,96,20).tooltip(Component.literal("生存、物理、天气、材质和光影设置")).build());
        });
    }
}


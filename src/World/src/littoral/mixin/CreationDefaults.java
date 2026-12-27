package littoral.mixin;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(CreateWorldScreen.class)
abstract class CreationDefaults {
    /** Use the same setter as the world type selector. Never touch loaded or recreated saves. */
    @ModifyArg(method="openCreateWorldScreen",at=@At(value="INVOKE",
        target="Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"),index=0)
    private static Screen littoral$newSurvival(Screen screen) {
        if(screen instanceof CreateWorldScreen create){
            var state=create.getUiState();
            var old=state.getWorldType().preset();
            if(old!=null && old.is(WorldPresets.NORMAL)){
                var key=Identifier.parse("terra_relief:wonder");
                state.getNormalPresetList().stream().filter(item->item.preset()!=null && item.preset().is(key))
                    .findFirst().ifPresent(state::setWorldType);
            }
        }
        return screen;
    }
}


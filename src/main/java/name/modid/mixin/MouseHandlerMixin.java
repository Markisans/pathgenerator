package name.modid.mixin;

import name.modid.PathGeneratorClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public class MouseHandlerMixin {
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void pathgenerator$onScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (vertical == 0.0) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (PathGeneratorClient.handleSneakScroll(client, vertical)) {
            ci.cancel();
        }
    }
}

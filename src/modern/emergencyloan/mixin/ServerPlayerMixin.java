//#if FABRIC
package emergencyloan.mixin;

import emergencyloan.Loan;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
    @Inject(method = "tick()V", at = @At("HEAD"))
    private void emergencyloan$tick(CallbackInfo ci) {
        Loan.tick((ServerPlayer) (Object) this);
    }
}
//#endif

//#if FABRIC
package emergencyloan.mixin;

import com.mojang.brigadier.CommandDispatcher;
import emergencyloan.Loan;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Commands.class)
public abstract class CommandsMixin {
    //#if MC >= 260400
    @Inject(method = "registerVanillaCommands", at = @At("RETURN"))
    private static void emergencyloan$register(CommandDispatcher<CommandSourceStack> dispatcher, Commands.CommandSelection selection,
            net.minecraft.commands.CommandBuildContext context, CallbackInfo ci) {
        Loan.register(dispatcher);
    }
    //#else
    @Shadow
    @Final
    private CommandDispatcher<CommandSourceStack> dispatcher;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void emergencyloan$register(CallbackInfo ci) {
        Loan.register(dispatcher);
    }
    //#endif
}
//#endif

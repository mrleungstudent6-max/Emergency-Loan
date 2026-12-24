//#if NEOFORGE
package emergencyloan;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
//#if MC >= 12005
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
//#else
import net.neoforged.neoforge.event.TickEvent;
//#endif

@Mod("emergency_loan")
public final class NeoForgeMod {
    public NeoForgeMod() {
        NeoForge.EVENT_BUS.addListener(NeoForgeMod::onCommands);
        NeoForge.EVENT_BUS.addListener(NeoForgeMod::onTick);
    }

    private static void onCommands(RegisterCommandsEvent event) {
        Loan.register(event.getDispatcher());
    }

    //#if MC >= 12005
    private static void onTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer) {
            Loan.tick((ServerPlayer) event.getEntity());
        }
    }
    //#else
    private static void onTick(TickEvent.PlayerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer) {
            Loan.tick((ServerPlayer) event.player);
        }
    }
    //#endif
}
//#endif

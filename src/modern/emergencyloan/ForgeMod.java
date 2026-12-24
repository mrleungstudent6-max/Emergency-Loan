//#if FORGE
package emergencyloan;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
//#if MC >= 11400
import net.minecraftforge.event.TickEvent;
//#else
import net.minecraftforge.fml.common.gameevent.TickEvent;
//#endif
//#if MC >= 11600
import net.minecraftforge.event.RegisterCommandsEvent;
//#else
import net.minecraftforge.fml.event.server.FMLServerStartingEvent;
//#endif
import net.minecraftforge.fml.common.Mod;
//#if MC < 11700
import net.minecraftforge.fml.ExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.network.FMLNetworkConstants;
import org.apache.commons.lang3.tuple.Pair;
//#elif MC < 12002
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
//#endif

@Mod("emergency_loan")
public final class ForgeMod {
    public ForgeMod() {
        // Server-side only: let vanilla clients join, and let modded clients join servers without it.
        //#if MC < 11700
        ModLoadingContext.get().registerExtensionPoint(ExtensionPoint.DISPLAYTEST,
            () -> Pair.of(() -> FMLNetworkConstants.IGNORESERVERONLY, (remote, network) -> true));
        //#elif MC < 12002
        ModLoadingContext.get().registerExtensionPoint(IExtensionPoint.DisplayTest.class,
            () -> new IExtensionPoint.DisplayTest(() -> "ANY", (remote, network) -> true));
        //#endif
        //#if MC >= 12106
        RegisterCommandsEvent.BUS.addListener(ForgeMod::onCommands);
        TickEvent.PlayerTickEvent.Post.BUS.addListener(ForgeMod::onTick);
        //#else
        MinecraftForge.EVENT_BUS.addListener(ForgeMod::onCommands);
        MinecraftForge.EVENT_BUS.addListener(ForgeMod::onTick);
        //#endif
    }

    //#if MC >= 11600
    private static void onCommands(RegisterCommandsEvent event) {
        Loan.register(event.getDispatcher());
    }
    //#else
    private static void onCommands(FMLServerStartingEvent event) {
        Loan.register(event.getCommandDispatcher());
    }
    //#endif

    //#if MC >= 12109
    private static void onTick(TickEvent.PlayerTickEvent.Post event) {
        if (event.player() instanceof ServerPlayer) {
            Loan.tick((ServerPlayer) event.player());
        }
    }
    //#elif MC >= 12106
    private static void onTick(TickEvent.PlayerTickEvent.Post event) {
        if (event.player instanceof ServerPlayer) {
            Loan.tick((ServerPlayer) event.player);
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

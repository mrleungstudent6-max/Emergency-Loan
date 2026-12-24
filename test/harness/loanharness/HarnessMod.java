//#if not FABRIC
package loanharness;

//#if FORGE
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.fml.common.Mod;
//#else
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
//#endif

@Mod("loan_harness")
public final class HarnessMod {
    public HarnessMod() {
        //#if FORGE
        RegisterCommandsEvent.BUS.addListener(HarnessMod::onCommands);
        //#else
        NeoForge.EVENT_BUS.addListener(HarnessMod::onCommands);
        //#endif
    }

    private static void onCommands(RegisterCommandsEvent event) {
        Harness.register(event.getDispatcher());
    }
}
//#endif

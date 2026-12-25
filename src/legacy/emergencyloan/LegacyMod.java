package emergencyloan;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.ArrayList;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
//#if MC >= 10900
import net.minecraft.network.play.server.SPacketSetExperience;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.ClickEvent;
//#else
import net.minecraft.event.ClickEvent;
import net.minecraft.network.play.server.S1FPacketSetExperience;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
//#endif
//#if MC >= 10900
import net.minecraft.util.math.BlockPos;
//#elif MC >= 10800
import net.minecraft.util.BlockPos;
//#endif
//#if MC >= 10800
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
//#else
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
//#endif

/**
 * Forge 1.7.10 - 1.12.2. The debt is the saved max-health modifier itself; an in-memory copy carries it over to the
 * new player entity after death. Method names are the MCP names of 1.12 for every version (see tools/build.py).
 */
@Mod(modid = "emergency_loan", name = "Emergency Loan", version = "@VERSION@", acceptableRemoteVersions = "*")
public final class LegacyMod {
    private static final UUID MODIFIER = UUID.fromString("6b1f0f0e-3c57-4d0a-9a53-2f1c0e5a7d11");
    private static final Map<Object, Map<UUID, Integer>> DEBTS = new WeakHashMap<>();
    private static LoanConfig config = new LoanConfig();

    @Mod.EventHandler
    public void start(FMLServerStartingEvent event) {
        config = LoanConfig.load();
        event.registerServerCommand(new LoanCommand());
    }

    @Mod.EventHandler
    //#if MC >= 10800
    public void init(net.minecraftforge.fml.common.event.FMLInitializationEvent event) {
    //#else
    public void init(cpw.mods.fml.common.event.FMLInitializationEvent event) {
    //#endif
        FMLCommonHandler.instance().bus().register(this);
    }

    /** Restores the debt after respawn and keeps the health modifier in step. */
    @SubscribeEvent
    public void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.player instanceof EntityPlayerMP && event.player.isEntityAlive()) {
            EntityPlayerMP player = (EntityPlayerMP) event.player;
            int debt = debt(player);
            clampHealth(player);
            if (debt > 0) {
                collect(player, debt);
            }
        }
    }

    public static final class LoanCommand extends CommandBase {
        @Override
        public String getName() {
            return "loan";
        }

        @Override
        public String getUsage(ICommandSender sender) {
            return "/loan [borrow <item>]";
        }

        @Override
        public int getRequiredPermissionLevel() {
            return 0;
        }

        //#if MC >= 10900
        @Override
        public boolean checkPermission(MinecraftServer server, ICommandSender sender) {
            return true;
        }

        @Override
        public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
            run(sender, args);
        }

        @Override
        public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, BlockPos pos) {
            return complete(args);
        }
        //#else
        @Override
        public boolean canCommandSenderUseCommand(ICommandSender sender) {
            return true;
        }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            run(sender, args);
        }

        //#if MC >= 10800
        @Override
        public List<String> addTabCompletionOptions(ICommandSender sender, String[] args, BlockPos pos) {
            return complete(args);
        }
        //#else
        @Override
        public List addTabCompletionOptions(ICommandSender sender, String[] args) {
            return complete(args);
        }
        //#endif
        //#endif

        //#if MC < 10808
        // The original class files carry no generics, so the compiler cannot see that CommandBase implements this.
        @Override
        public int compareTo(Object other) {
            return getName().compareTo(((net.minecraft.command.ICommand) other).getName());
        }
        //#endif

        private static List<String> complete(String[] args) {
            List<String> all = new ArrayList<>();
            if (args.length == 1) {
                all.add("borrow");
            } else if (args.length == 2 && args[0].equals("borrow")) {
                all.addAll(config.offers.keySet());
            }
            all.removeIf(s -> !s.startsWith(args[args.length - 1]));
            return all;
        }

        private void run(ICommandSender sender, String[] args) {
            if (!(sender instanceof EntityPlayerMP)) {
                sender.sendMessage(text("Players only", RED));
                return;
            }
            EntityPlayerMP player = (EntityPlayerMP) sender;
            if (args.length == 0) {
                menu(player);
            } else if (args.length == 2 && args[0].equals("borrow") && config.offers.containsKey(args[1])) {
                borrow(player, config.offers.get(args[1]));
            } else {
                fail(player, getUsage(sender));
            }
        }
    }

    private static void menu(EntityPlayerMP player) {
        int debt = debt(player);
        player.sendMessage(text(t("=== 緊急借貸 ===", "=== Emergency Loan ==="), GOLD));
        player.sendMessage(text(t("已抵押生命上限: ", "Max health owed: ") + hp(debt)
            + t(" | 你有 ", " | You have: ") + totalXp(player) + " XP", GRAY));
        for (LoanConfig.Offer offer : config.offers.values()) {
            ItemStack stack = stack(offer);
            if (stack != null) {
                player.sendMessage(button(t("[借] ", "[Borrow] "), "/loan borrow " + offer.name, GREEN)
                    .appendSibling(name(stack))
                    .appendSibling(text(" x" + offer.count + "  " + xpFor(offer.cost) + t(" XP 或 -", " XP or -") + hp(offer.cost)
                    + t(" 生命上限", " max health"), RED)));
            }
        }
        if (debt > 0) {
            player.sendMessage(text(t("之後賺到嘅 XP 會自動贖回生命上限。", "XP you earn now buys your max health back automatically."), AQUA));
        }
    }

    private static void borrow(EntityPlayerMP player, LoanConfig.Offer offer) {
        ItemStack stack = stack(offer);
        if (stack == null || !player.isEntityAlive()) {
            fail(player, t("而家借唔到呢樣嘢。", "You cannot borrow that right now."));
            return;
        }
        int debt = debt(player);
        IAttributeInstance health = maxHealth(player);
        int limit = (int) Math.round(Math.min(health.getBaseValue(), health.getAttributeValue() + debt / 100.0) * 100);
        // XP pays first; only what it cannot cover is taken from max health.
        int have = totalXp(player);
        int paid = (int) Math.min(offer.cost, (long) have * config.healthPerXp);
        int loan = offer.cost - paid;
        if (loan > 0 && limit - debt - loan < config.minMaxHealth) {
            fail(player, t("XP 同生命上限都唔夠,最少要剩返 ", "Not enough XP or max health; you must keep at least ")
                + hp(config.minMaxHealth) + t("。", "."));
            return;
        }
        if (paid > 0) {
            setTotalXp(player, have - xpFor(paid));
        }
        setDebt(player, debt + loan);
        //#if MC >= 10900
        ITextComponent name = name(stack);
        //#else
        IChatComponent name = name(stack);
        //#endif
        player.inventory.addItemStackToInventory(stack);
        //#if MC >= 11100
        int left = stack.getCount();
        //#else
        int left = stack.stackSize;
        //#endif
        if (left > 0) {
            player.dropItem(stack, false);
        }
        player.inventoryContainer.detectAndSendChanges();
        player.sendMessage(text(t("已借 ", "Borrowed "), GREEN).appendSibling(name)
            .appendSibling(text(" x" + offer.count + (paid > 0 ? ", -" + xpFor(paid) + " XP" : "")
                + (loan > 0 ? t(", 生命上限 -", ", max health -") + hp(loan) : "")
                + t("。共欠 ", ". Total owed: ") + hp(debt + loan), GREEN)));
    }

    /** While something is owed, every bit of XP goes straight into buying max health back. */
    private static void collect(EntityPlayerMP player, int debt) {
        if (player.experienceLevel == 0 && player.experience <= 0) {
            return;
        }
        int have = totalXp(player);
        int spend = Math.min(have, xpFor(debt));
        if (spend <= 0) {
            return;
        }
        int left = debt - (int) Math.min(debt, (long) spend * config.healthPerXp);
        setTotalXp(player, have - spend);
        setDebt(player, left);
        if (left == 0) {
            player.sendMessage(text(t("已還清,生命上限全部返晒嚟!", "Loan repaid. Your max health is fully restored!"), AQUA));
        }
    }

    // ---- debt ----

    private static int debt(EntityPlayerMP player) {
        AttributeModifier modifier = maxHealth(player).getModifier(MODIFIER);
        Map<UUID, Integer> debts = DEBTS.computeIfAbsent(player.server, k -> new HashMap<>());
        if (modifier != null) {
            int debt = (int) Math.round(-modifier.getAmount() * 100);
            debts.put(player.getUniqueID(), debt);
            return debt;
        }
        int debt = debts.getOrDefault(player.getUniqueID(), 0);
        if (debt > 0) {
            setDebt(player, debt);
        }
        return debt;
    }

    private static void setDebt(EntityPlayerMP player, int debt) {
        IAttributeInstance health = maxHealth(player);
        AttributeModifier old = health.getModifier(MODIFIER);
        if (old != null) {
            health.removeModifier(old);
        }
        if (debt > 0) {
            health.applyModifier(new AttributeModifier(MODIFIER, "Emergency loan", -debt / 100.0, 0));
        }
        DEBTS.computeIfAbsent(player.server, k -> new HashMap<>()).put(player.getUniqueID(), debt);
        clampHealth(player);
    }

    private static void clampHealth(EntityPlayerMP player) {
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static IAttributeInstance maxHealth(EntityPlayerMP player) {
        return player.getEntityAttribute(SharedMonsterAttributes.MAX_HEALTH);
    }

    // ---- experience: always counted in points, from level + progress bar ----

    private static int xpFor(int health) {
        return (health + config.healthPerXp - 1) / config.healthPerXp;
    }

    /** Points needed to finish the given level; Minecraft 1.8 changed the curve. */
    private static int cap(int level) {
        //#if MC >= 10800
        return level >= 30 ? 112 + (level - 30) * 9 : level >= 15 ? 37 + (level - 15) * 5 : 7 + level * 2;
        //#else
        return level >= 30 ? 62 + (level - 30) * 7 : level >= 15 ? 17 + (level - 15) * 3 : 17;
        //#endif
    }

    private static int totalXp(EntityPlayerMP player) {
        long total = Math.round(player.experience * (double) cap(player.experienceLevel));
        for (int i = 0; i < player.experienceLevel && total < Integer.MAX_VALUE; i++) {
            total += cap(i);
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    private static void setTotalXp(EntityPlayerMP player, int points) {
        int level = 0;
        while (points >= cap(level)) {
            points -= cap(level++);
        }
        player.experienceLevel = level;
        player.experience = points / (float) cap(level);
        //#if MC >= 10900
        player.connection.sendPacket(new SPacketSetExperience(player.experience, player.experienceTotal, level));
        //#else
        player.connection.sendPacket(new S1FPacketSetExperience(player.experience, player.experienceTotal, level));
        //#endif
    }

    // ---- items and text ----

    /** null when the configured item does not exist. */
    private static ItemStack stack(LoanConfig.Offer offer) {
        try {
            return new ItemStack(CommandBase.getItemByText(null, offer.item), offer.count);
        } catch (Exception e) {
            return null;
        }
    }

    private static String t(String chinese, String english) {
        return config.english ? english : chinese;
    }

    private static String hp(int hundredths) {
        return hundredths == 0 ? "0" : new java.math.BigDecimal(hundredths).movePointLeft(2).stripTrailingZeros().toPlainString();
    }

    private static void fail(EntityPlayerMP player, String message) {
        player.sendMessage(text(message, RED));
    }

    //#if MC >= 10900
    private static final TextFormatting GOLD = TextFormatting.GOLD, GRAY = TextFormatting.GRAY, GREEN = TextFormatting.GREEN,
        RED = TextFormatting.RED, AQUA = TextFormatting.AQUA;

    private static ITextComponent name(ItemStack stack) {
        return stack.getTextComponent();
    }

    private static ITextComponent text(String s, TextFormatting color) {
        ITextComponent c = new TextComponentString(s);
        c.getStyle().setColor(color);
        return c;
    }

    private static ITextComponent button(String s, String command, TextFormatting color) {
        ITextComponent c = text(s, color);
        c.getStyle().setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        return new TextComponentString("").appendSibling(c);
    }
    //#else
    private static final EnumChatFormatting GOLD = EnumChatFormatting.GOLD, GRAY = EnumChatFormatting.GRAY,
        GREEN = EnumChatFormatting.GREEN, RED = EnumChatFormatting.RED, AQUA = EnumChatFormatting.AQUA;

    private static IChatComponent name(ItemStack stack) {
        return stack.getTextComponent();
    }

    private static IChatComponent text(String s, EnumChatFormatting color) {
        IChatComponent c = new ChatComponentText(s);
        c.getStyle().setColor(color);
        return c;
    }

    private static IChatComponent button(String s, String command, EnumChatFormatting color) {
        IChatComponent c = text(s, color);
        //#if MC >= 10808
        c.getStyle().setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        //#else
        c.getStyle().setClickEvent(new ClickEvent(net.minecraft.event.ClickEvent$Action.RUN_COMMAND, command));
        //#endif
        return new ChatComponentText("").appendSibling(c);
    }
    //#endif
}

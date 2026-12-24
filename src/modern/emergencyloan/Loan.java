package emergencyloan;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
//#if MC >= 260400
import net.minecraft.commands.arguments.IntegerArgument;
//#else
import com.mojang.brigadier.arguments.IntegerArgumentType;
//#endif
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
//#if MC < 11900
import net.minecraft.network.chat.TextComponent;
//#endif
//#if MC >= 11600
import net.minecraft.network.chat.MutableComponent;
//#endif
//#if MC >= 12111
import net.minecraft.resources.Identifier;
//#else
import net.minecraft.resources.ResourceLocation;
//#endif
//#if MC >= 11903
import net.minecraft.core.registries.BuiltInRegistries;
//#else
import net.minecraft.core.Registry;
//#endif
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
//#if MC >= 11600
import net.minecraft.world.entity.ai.attributes.Attributes;
//#else
import net.minecraft.world.entity.monster.SharedMonsterAttributes;
//#endif
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The whole mod. The debt (in 1/100 HP) is stored on the player as an entity tag, which vanilla saves with the player;
 * an in-memory copy carries it over to the new player entity after death or leaving the End.
 */
public final class Loan {
    private static final String TAG = "emergency_loan.debt.";
    //#if MC >= 12111
    private static final Identifier MODIFIER = Identifier.parse("emergency_loan:debt");
    //#elif MC >= 12100
    private static final ResourceLocation MODIFIER = ResourceLocation.parse("emergency_loan:debt");
    //#else
    private static final UUID MODIFIER = UUID.fromString("6b1f0f0e-3c57-4d0a-9a53-2f1c0e5a7d11");
    //#endif

    /** Keyed by server so that single player worlds never share debts. */
    private static final Map<Object, Map<UUID, Integer>> DEBTS = new WeakHashMap<>();
    private static LoanConfig config = new LoanConfig();

    private Loan() {
    }

    // ---- commands ----

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        config = LoanConfig.load();
        LiteralArgumentBuilder<CommandSourceStack> borrow = Commands.literal("borrow");
        for (LoanConfig.Offer offer : config.offers.values()) {
            borrow.then(Commands.literal(offer.name)
                .executes(c -> borrow(c.getSource().getPlayerOrException(), offer)));
        }
        dispatcher.register(Commands.literal("loan")
            .executes(c -> menu(c.getSource().getPlayerOrException()))
            .then(borrow)
            .then(Commands.literal("repay")
                .then(Commands.literal("all")
                    .executes(c -> repay(c.getSource().getPlayerOrException(), Integer.MAX_VALUE)))
                //#if MC >= 260400
                .then(Commands.argument("xp", IntegerArgument.integer(1))
                    .executes(c -> repay(c.getSource().getPlayerOrException(), IntegerArgument.getInteger(c, "xp"))))));
                //#else
                .then(Commands.argument("xp", IntegerArgumentType.integer(1))
                    .executes(c -> repay(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "xp"))))));
                //#endif
    }

    private static int menu(ServerPlayer player) {
        int debt = debt(player);
        send(player, text(t("=== 緊急借貸 ===", "=== Emergency Loan ==="), ChatFormatting.GOLD));
        send(player, text(t("已抵押生命上限: ", "Max health owed: ") + hp(debt)
            + t(" | 還清需要 ", " | XP to clear: ") + xpFor(debt) + t(" XP | 你有 ", " | You have: ") + totalXp(player) + " XP",
            ChatFormatting.GRAY));
        for (LoanConfig.Offer offer : config.offers.values()) {
            ItemStack stack = stack(offer);
            if (stack.isEmpty()) {
                continue;
            }
            send(player, button(t("[借] ", "[Borrow] "), "/loan borrow " + offer.name, ChatFormatting.GREEN)
                .append(stack.getHoverName())
                .append(text(" x" + offer.count + "  -" + hp(offer.cost) + t(" 生命上限", " max health")
                    + " (" + xpFor(offer.cost) + " XP)", ChatFormatting.RED)));
        }
        if (debt > 0) {
            send(player, button(t("[全部還清]", "[Repay all]"), "/loan repay all", ChatFormatting.AQUA)
                .append(text(t("  或者用 /loan repay <XP>", "  or use /loan repay <XP>"), ChatFormatting.GRAY)));
        }
        return 1;
    }

    private static int borrow(ServerPlayer player, LoanConfig.Offer offer) {
        ItemStack stack = stack(offer);
        if (stack.isEmpty() || !player.isAlive() || player.isSpectator()) {
            return fail(player, t("而家借唔到呢樣嘢。", "You cannot borrow that right now."));
        }
        int debt = debt(player);
        AttributeInstance health = maxHealth(player);
        // Equipment or effects that add health are not collateral; ones that remove health do count.
        int limit = (int) Math.round(Math.min(health.getBaseValue(), health.getValue() + debt / 100.0) * 100);
        if (limit - debt - offer.cost < config.minMaxHealth) {
            return fail(player, t("生命上限唔夠抵押,最少要剩返 ", "Not enough max health; you must keep at least ")
                + hp(config.minMaxHealth) + t("。", "."));
        }
        setDebt(player, debt + offer.cost);
        Component name = stack.getHoverName();
        //#if MC >= 11700
        boolean added = player.getInventory().add(stack);
        //#else
        boolean added = player.inventory.add(stack);
        //#endif
        if (!added || !stack.isEmpty()) {
            //#if MC >= 260300
            player.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY);
            //#else
            player.drop(stack, false);
            //#endif
        }
        send(player, text(t("已借 ", "Borrowed "), ChatFormatting.GREEN).append(name)
            .append(text(" x" + offer.count + t(",生命上限 -", ", max health -") + hp(offer.cost)
                + t("。共欠 ", ". Total owed: ") + hp(debt + offer.cost), ChatFormatting.GREEN)));
        return 1;
    }

    private static int repay(ServerPlayer player, int xp) {
        int debt = debt(player);
        if (debt == 0) {
            return fail(player, t("你冇欠債。", "You have no debt."));
        }
        int have = totalXp(player);
        int spend = Math.min(Math.min(xp, have), xpFor(debt));
        if (spend <= 0) {
            return fail(player, t("你冇 XP 可以還。", "You have no XP to repay with."));
        }
        int restored = (int) Math.min(debt, (long) spend * config.healthPerXp);
        setTotalXp(player, have - spend);
        setDebt(player, debt - restored);
        send(player, text(t("用咗 ", "Spent ") + spend + t(" XP,贖回生命上限 +", " XP, max health +") + hp(restored)
            + t("。尚欠 ", ". Still owed: ") + hp(debt - restored), ChatFormatting.AQUA));
        return spend;
    }

    // ---- debt ----

    /** Called every tick for every player: restores the debt after respawn and keeps the health modifier in step. */
    public static void tick(ServerPlayer player) {
        if (player.isAlive()) {
            apply(player, debt(player));
        }
    }

    private static int debt(ServerPlayer player) {
        Integer saved = debts(player).get(player.getUUID());
        for (String tag : tags(player)) {
            if (tag.startsWith(TAG)) {
                try {
                    int value = Math.max(0, Integer.parseInt(tag.substring(TAG.length())));
                    if (saved == null || saved != value) {
                        debts(player).put(player.getUUID(), value);
                    }
                    return value;
                } catch (NumberFormatException e) {
                    break;
                }
            }
        }
        if (saved == null || saved == 0) {
            return 0;
        }
        setDebt(player, saved);
        return saved;
    }

    private static void setDebt(ServerPlayer player, int debt) {
        for (String tag : tags(player).toArray(new String[0])) {
            if (tag.startsWith(TAG)) {
                player.removeTag(tag);
            }
        }
        if (debt > 0) {
            player.addTag(TAG + debt);
        }
        debts(player).put(player.getUUID(), debt);
        apply(player, debt);
    }

    private static void apply(ServerPlayer player, int debt) {
        AttributeInstance health = maxHealth(player);
        AttributeModifier old = health.getModifier(MODIFIER);
        double amount = -debt / 100.0;
        //#if MC >= 12005
        double current = old == null ? 0 : old.amount();
        //#else
        double current = old == null ? 0 : old.getAmount();
        //#endif
        if (current != amount) {
            if (old != null) {
                health.removeModifier(MODIFIER);
            }
            if (debt > 0) {
                //#if MC >= 12100
                health.addPermanentModifier(new AttributeModifier(MODIFIER, amount, AttributeModifier.Operation.ADD_VALUE));
                //#elif MC >= 12005
                health.addPermanentModifier(new AttributeModifier(MODIFIER, "Emergency loan", amount, AttributeModifier.Operation.ADD_VALUE));
                //#elif MC >= 11600
                health.addPermanentModifier(new AttributeModifier(MODIFIER, "Emergency loan", amount, AttributeModifier.Operation.ADDITION));
                //#elif MC >= 11400
                health.addModifier(new AttributeModifier(MODIFIER, "Emergency loan", amount, AttributeModifier.Operation.ADDITION));
                //#else
                health.addModifier(new AttributeModifier(MODIFIER, "Emergency loan", amount, 0));
                //#endif
            }
        }
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static Map<UUID, Integer> debts(ServerPlayer player) {
        //#if MC >= 12106
        Object server = player.level().getServer();
        //#else
        Object server = player.getServer();
        //#endif
        return DEBTS.computeIfAbsent(server, k -> new HashMap<>());
    }

    private static java.util.Set<String> tags(ServerPlayer player) {
        //#if MC >= 260000
        return player.entityTags();
        //#else
        return player.getTags();
        //#endif
    }

    private static AttributeInstance maxHealth(ServerPlayer player) {
        //#if MC >= 11600
        return player.getAttribute(Attributes.MAX_HEALTH);
        //#else
        return player.getAttribute(SharedMonsterAttributes.MAX_HEALTH);
        //#endif
    }

    // ---- experience: always counted in points, from level + progress bar ----

    private static int xpFor(int health) {
        return (health + config.healthPerXp - 1) / config.healthPerXp;
    }

    private static long pointsAtLevel(long level) {
        if (level <= 16) {
            return level * level + 6 * level;
        }
        if (level <= 31) {
            return (5 * level * level - 81 * level + 720) / 2;
        }
        return (9 * level * level - 325 * level + 4440) / 2;
    }

    private static int totalXp(ServerPlayer player) {
        long total = pointsAtLevel(player.experienceLevel)
            + Math.round(player.experienceProgress * (double) player.getXpNeededForNextLevel());
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    private static void setTotalXp(ServerPlayer player, int points) {
        int level = 0;
        while (pointsAtLevel(level + 1L) <= points) {
            level++;
        }
        player.setExperienceLevels(level);
        player.setExperiencePoints((int) (points - pointsAtLevel(level)));
    }

    // ---- items and text ----

    private static ItemStack stack(LoanConfig.Offer offer) {
        Item item;
        try {
            //#if MC >= 12111
            item = BuiltInRegistries.ITEM.getValue(Identifier.parse(offer.item));
            //#elif MC >= 12102
            item = BuiltInRegistries.ITEM.getValue(ResourceLocation.parse(offer.item));
            //#elif MC >= 12100
            item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(offer.item));
            //#elif MC >= 11903
            item = BuiltInRegistries.ITEM.get(new ResourceLocation(offer.item));
            //#elif MC < 11400
            item = net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(new ResourceLocation(offer.item));
            //#else
            item = Registry.ITEM.get(new ResourceLocation(offer.item));
            //#endif
        } catch (RuntimeException e) {
            item = Items.AIR;
        }
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, offer.count);
    }

    private static String t(String chinese, String english) {
        return config.english ? english : chinese;
    }

    private static String hp(int hundredths) {
        return new java.math.BigDecimal(hundredths).movePointLeft(2).stripTrailingZeros().toPlainString();
    }

    private static int fail(ServerPlayer player, String message) {
        send(player, text(message, ChatFormatting.RED));
        return 0;
    }

    //#if MC >= 11600
    private static MutableComponent text(String s, ChatFormatting color) {
        //#if MC >= 11900
        return Component.literal(s).withStyle(color);
        //#else
        return new TextComponent(s).withStyle(color);
        //#endif
    }

    /** The empty root keeps the click event off the text appended after the button. */
    private static MutableComponent button(String s, String command, ChatFormatting color) {
        //#if MC >= 12105
        return text("", color).append(text(s, color).withStyle(style -> style.withClickEvent(new ClickEvent.RunCommand(command))));
        //#else
        return text("", color).append(text(s, color)
            .withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))));
        //#endif
    }
    //#else
    private static Component text(String s, ChatFormatting color) {
        return new TextComponent(s).withStyle(color);
    }

    private static Component button(String s, String command, ChatFormatting color) {
        return new TextComponent("").append(text(s, color)
            .withStyle(style -> style.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))));
    }
    //#endif

    private static void send(ServerPlayer player, Component message) {
        //#if MC >= 11900
        player.sendSystemMessage(message);
        //#elif MC >= 11600
        player.sendMessage(message, new UUID(0L, 0L));
        //#else
        player.sendMessage(message);
        //#endif
    }
}

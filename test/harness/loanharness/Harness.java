package loanharness;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;

/** Test-only mod for Minecraft versions the bot library cannot join yet. Driven from the console by test/run.js. */
public final class Harness {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("00000000-0000-4000-8000-00000000abcd"), "Mock");
    private static ServerPlayer player;
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        dispatcher = d;
        var root = Commands.literal("loantest");
        root.then(step("one", Harness::one)).then(step("two", Harness::two)).then(step("three", Harness::three)).then(step("four", Harness::four));
        dispatcher.register(root);
    }

    private interface Step {
        void run(MinecraftServer server) throws Exception;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> step(String name, Step step) {
        return Commands.literal(name).executes(c -> {
            try {
                step.run(c.getSource().getServer());
                System.out.println("LOANTEST " + name + " ok");
            } catch (Throwable t) {
                t.printStackTrace();
                System.out.println("LOANTEST " + name + " bad: " + t);
            }
            return 1;
        });
    }

    private static void join(MinecraftServer server) {
        var cookie = CommonListenerCookie.createInitial(PROFILE, false);
        player = new ServerPlayer(server, server.overworld(), PROFILE, cookie.clientInformation());
        server.getPlayerList().loadPlayerData(new NameAndId(PROFILE)).ifPresent(tag ->
            player.load(TagValueInput.create(ProblemReporter.DISCARDING, server.registryAccess(), tag)));
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(GameType.SURVIVAL);
        ticks();
    }

    private static void ticks() {
        for (int i = 0; i < 3; i++) {
            player.tick();
            player.doTick();
        }
    }

    /** Straight through the dispatcher: performPrefixedCommand would only queue it behind /loantest. */
    private static void loan(MinecraftServer server, String args) throws Exception {
        dispatcher.execute("loan " + args, player.createCommandSourceStack());
        ticks();
    }

    private static void check(String what, double got, double expected) {
        if (Math.abs(got - expected) > 0.011) {
            throw new AssertionError(what + ": expected " + expected + ", got " + got);
        }
    }

    private static void state(double max, int xp) {
        check("max health", player.getMaxHealth(), max);
        if (player.getHealth() > max + 0.011) {
            throw new AssertionError("health above max: " + player.getHealth());
        }
        check("xp", xp(), xp);
    }

    private static long xp() {
        int level = player.experienceLevel;
        double at = level <= 16 ? level * level + 6 * level
            : level <= 31 ? 2.5 * level * level - 40.5 * level + 360 : 4.5 * level * level - 162.5 * level + 2220;
        return Math.round(at + player.experienceProgress * player.getXpNeededForNextLevel());
    }

    private static int count(Item item) {
        int n = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            n += stack.is(item) ? stack.getCount() : 0;
        }
        return n;
    }

    private static void one(MinecraftServer server) throws Exception {
        join(server);
        state(20, 0);
        loan(server, "borrow pickaxe");
        state(17, 0);
        loan(server, "borrow axe");
        state(14, 0);
        loan(server, "borrow wood");
        state(12, 0);
        loan(server, "borrow dirt");
        state(11, 0);
        check("pickaxe", count(Items.IRON_PICKAXE), 1);
        check("axe", count(Items.IRON_AXE), 1);
        check("planks", count(Items.OAK_PLANKS), 64);
        check("dirt", count(Items.DIRT), 64);
        for (int i = 0; i < 3; i++) {
            loan(server, "borrow pickaxe");
        }
        state(2, 0);
        loan(server, "borrow dirt");
        state(2, 0);
        check("dirt refused", count(Items.DIRT), 64);
        loan(server, "repay 10");
        state(2, 0);
        player.giveExperiencePoints(350);
        loan(server, "repay 150");
        state(3.5, 200);
    }

    /** Death, then log out. */
    private static void two(MinecraftServer server) {
        player.setHealth(0);
        player = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
        check("fresh body", player.getMaxHealth(), 20);
        ticks();
        check("max health after death", player.getMaxHealth(), 3.5);
        server.getPlayerList().remove(player);
    }

    /** After a server restart. */
    private static void three(MinecraftServer server) throws Exception {
        join(server);
        check("max health after restart", player.getMaxHealth(), 3.5);
        int before = (int) xp();
        player.giveExperiencePoints(5000);
        loan(server, "repay all");
        state(20, before + 3350);
        player.getInventory().clearContent();
        for (int i = 0; i < 36; i++) {
            player.getInventory().add(new ItemStack(Items.STONE, 64));
        }
        loan(server, "borrow pickaxe");
        state(17, before + 3350);
        check("pickaxe in full inventory", count(Items.IRON_PICKAXE), 0);
    }

    /** A few ticks later, once the dropped item is really in the world. */
    private static void four(MinecraftServer server) {
        int dropped = 0;
        for (Entity e : server.overworld().getAllEntities()) {
            dropped += e instanceof ItemEntity item && item.getItem().is(Items.IRON_PICKAXE) ? 1 : 0;
        }
        check("dropped pickaxe", dropped, 1);
    }
}

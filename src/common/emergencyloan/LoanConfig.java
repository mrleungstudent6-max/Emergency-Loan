package emergencyloan;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** config/emergency_loan.properties. All health values are kept as integers in 1/100 HP so nothing is lost to rounding. */
public final class LoanConfig {
    public static final class Offer {
        public final String name;
        public final String item;
        public final int count;
        public final int cost;

        Offer(String name, String item, int count, int cost) {
            this.name = name;
            this.item = item;
            this.count = count;
            this.cost = cost;
        }
    }

    private static final String DEFAULTS = String.join("\n",
        "# Emergency Loan 緊急借貸",
        "# 1 生命上限 = 1 HP = 半粒心 / 1 max health = 1 HP = half a heart",
        "",
        "# en_us / zh_tw",
        "language=en_us",
        "",
        "# 每 1 點 XP 值幾多生命上限 (最少 0.01) / how much max health one XP point is worth (at least 0.01)",
        "health_per_xp=0.01",
        "",
        "# 借貸後最少要剩返幾多生命上限 (最少 1) / a loan may never take you below this (at least 1)",
        "min_max_health=2",
        "",
        "# offer.<指令名>=<物品 ID>,<數量>,<生命上限成本> / offer.<command name>=<item id>,<count>,<max health cost>",
        "offer.pickaxe=minecraft:iron_pickaxe,1,3",
        "offer.axe=minecraft:iron_axe,1,3",
        //#if MC >= 11300
        "offer.wood=minecraft:oak_planks,64,2",
        //#else
        "offer.wood=minecraft:planks,64,2",
        //#endif
        "offer.dirt=minecraft:dirt,64,1",
        "");

    public boolean english = true;
    public int healthPerXp = 1;
    public int minMaxHealth = 200;
    public final Map<String, Offer> offers = new LinkedHashMap<>();

    public static LoanConfig load() {
        LoanConfig config = new LoanConfig();
        Path file = Paths.get("config", "emergency_loan.properties");
        List<String> lines = new ArrayList<>();
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.write(file, DEFAULTS.getBytes(StandardCharsets.UTF_8));
            }
            try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                for (String line; (line = in.readLine()) != null; ) {
                    lines.add(line);
                }
            }
        } catch (IOException e) {
            warn("cannot use " + file + ", using defaults: " + e);
            lines.clear();
            for (String line : DEFAULTS.split("\n")) {
                lines.add(line);
            }
        }
        for (String line : lines) {
            config.parse(line.trim());
        }
        return config;
    }

    private void parse(String line) {
        int eq = line.indexOf('=');
        if (line.startsWith("#") || eq < 0) {
            return;
        }
        String key = line.substring(0, eq).trim();
        String value = line.substring(eq + 1).trim();
        try {
            if (key.equals("language")) {
                english = value.toLowerCase(java.util.Locale.ROOT).startsWith("en");
            } else if (key.equals("health_per_xp")) {
                healthPerXp = Math.max(1, hundredths(value));
            } else if (key.equals("min_max_health")) {
                minMaxHealth = Math.max(100, hundredths(value));
            } else if (key.startsWith("offer.")) {
                String name = key.substring(6);
                String[] p = value.split(",");
                int count = Integer.parseInt(p[1].trim());
                int cost = hundredths(p[2].trim());
                if (!name.matches("[A-Za-z0-9_.+-]+") || count < 1 || count > 64 || cost < 1) {
                    throw new IllegalArgumentException("count must be 1-64 and cost at least 0.01");
                }
                offers.put(name, new Offer(name, p[0].trim(), count, cost));
            }
        } catch (RuntimeException e) {
            warn("ignored bad config line '" + line + "': " + e.getMessage());
        }
    }

    private static int hundredths(String value) {
        double d = Double.parseDouble(value);
        if (!(d >= 0 && d <= 10000)) {
            throw new IllegalArgumentException("out of range");
        }
        return (int) Math.round(d * 100);
    }

    static void warn(String message) {
        System.err.println("[Emergency Loan] " + message);
    }
}

package kare.simplesorting;

import io.papermc.paper.event.inventory.PrepareHopperTransferEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Hopper;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SimpleSorting extends JavaPlugin implements Listener {
    private String guideUrl;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        guideUrl = readGuideUrl();
        // Register the event listener
        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("simplesort").setExecutor(this::onCommand);
    }

    @EventHandler
    public void prepareHopperTransfer(PrepareHopperTransferEvent event) {
        String filter = filterName(event.getDestination());
        if (filter.isEmpty()) {
            return;
        }

        Inventory source = event.getSource();
        for (int slot = 0; slot < source.getSize(); slot++) {
            ItemStack item = source.getItem(slot);
            if (item != null && !item.getType().isAir() && !checkFilter(item, filter).allowed()) {
                event.setSlotAllowed(slot, false);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopperMoveItem(InventoryMoveItemEvent event) {
        // Also check transfers from other blocks and items changed by another event listener.
        String filter = filterName(event.getDestination());
        if (!filter.isEmpty() && !checkFilter(event.getItem(), filter).allowed()) {
            event.setCancelled(true);
        }
    }

    private String filterName(Inventory destination) {
        if (destination.getType() != InventoryType.HOPPER || destination.getLocation() == null
                || !(destination.getLocation().getBlock().getState() instanceof Hopper hopper)) {
            return "";
        }

        Component name = hopper.customName();
        return name == null ? "" : PlainTextComponentSerializer.plainText().serialize(name).toLowerCase(Locale.ROOT);
    }

    private record FilterResult(boolean allowed, String reason) { }

    private FilterResult checkFilter(ItemStack item, String hopperName) {
        String itemName = item.getType().name().toLowerCase(Locale.ROOT);
        var itemMeta = item.getItemMeta();
        boolean checkedExclusion = false;
        boolean checkedAllowRule = false;

        for (String rule : hopperName.split(",")) {
            if (rule.startsWith("&")) {
                String match = rule.substring(1);
                var enchants = itemMeta instanceof EnchantmentStorageMeta stored
                        ? stored.getStoredEnchants() : item.getEnchantments();
                for (var enchant : enchants.entrySet()) {
                    String enchantment = enchant.getKey().getKey().getKey() + "_" + enchant.getValue();
                    if (match.startsWith("!")) {
                        checkedExclusion = true;
                        if (blacklistMatchLore(enchantment, match)) {
                            return new FilterResult(false, "Matched exclusion " + rule + ".");
                        }
                    } else {
                        checkedAllowRule = true;
                        if (whitelistMatchLore(enchantment, match)) {
                            return new FilterResult(true, "Matched allow rule " + rule + ".");
                        }
                    }
                }
            } else if (rule.startsWith("!")) {
                checkedExclusion = true;
                if (blacklistMatchMaterial(item.getType(), itemName, rule)) {
                    return new FilterResult(false, "Matched exclusion " + rule + ".");
                }
            } else {
                checkedAllowRule = true;
                if (whitelistMatchMaterial(item.getType(), itemName, rule)) {
                    return new FilterResult(true, "Matched allow rule " + rule + ".");
                }
            }
        }

        if (checkedExclusion && !checkedAllowRule) {
            return new FilterResult(true, "No exclusion matched.");
        }
        return new FilterResult(false, "No allow rule matched.");
    }

    private boolean blacklistMatchMaterial(Material item, String itemName, String match) {
        return whitelistMatchMaterial(item, itemName, match.substring(1));
    }

    private boolean blacklistMatchLore(String loreText, String match) {
        return whitelistMatchLore(loreText, match.substring(1));
    }

    private boolean whitelistMatchMaterial(Material item, String itemName, String match) {
        if (match.equals("*")) {
            return true;
        }
        if (match.endsWith("*") && match.startsWith("*")) {
            return itemName.contains(match.substring(1, match.length() - 1));
        } else if (match.endsWith("*")) {
            return itemName.startsWith(match.substring(0, match.length() - 1));
        } else if (match.startsWith("*")) {
            return itemName.endsWith(match.substring(1));
        } else if (match.startsWith("#")) {
            NamespacedKey key = NamespacedKey.fromString("minecraft:" + match.substring(1));
            if (key == null) {
                return false;
            }
            Tag<Material> blocks = Bukkit.getTag("blocks", key, Material.class);
            Tag<Material> items = Bukkit.getTag("items", key, Material.class);
            return (blocks != null && blocks.isTagged(item)) || (items != null && items.isTagged(item));
        } else return itemName.equalsIgnoreCase(match);
    }

    private boolean whitelistMatchLore(String loreText, String match) {
        if (match.equals("*")) {
            return true;
        }
        if (match.endsWith("*") && match.startsWith("*")) {
            return loreText.contains(match.substring(1, match.length() - 1));
        } else if (match.endsWith("*")) {
            return loreText.startsWith(match.substring(0, match.length() - 1));
        } else if (match.startsWith("*")) {
            return loreText.endsWith(match.substring(1));
        } else return loreText.equalsIgnoreCase(match);
    }

    private String readGuideUrl() {
        String value = getConfig().getString("guide-url", "").trim();
        if (value.isEmpty()) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null) {
                return uri.toASCIIString();
            }
        } catch (IllegalArgumentException ignored) {
            // Report the invalid configuration below.
        }
        getLogger().warning("guide-url must be a valid HTTPS URL. Using the in-game book.");
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(Component.text("Only players can use this command."));
            return true;
        }

        Player player = (Player) sender;

        if (args.length > 0 && args[0].equalsIgnoreCase("test")) {
            if (args.length != 2) {
                return false;
            }
            ItemStack item = player.getInventory().getItemInMainHand();
            if (item.getType().isAir()) {
                player.sendMessage(Component.text("Hold the item you want to test.", NamedTextColor.YELLOW));
                return true;
            }
            FilterResult result = checkFilter(item, args[1].toLowerCase(Locale.ROOT));
            player.sendMessage(Component.text(result.allowed() ? "Passes. " : "Stays in the input. ",
                            result.allowed() ? NamedTextColor.GREEN : NamedTextColor.RED)
                    .append(Component.text(result.reason(), NamedTextColor.GRAY)));
            return true;
        }

        if (guideUrl != null && args.length == 0) {
            Component bookLink = Component.text("[Open the in-game book]", NamedTextColor.AQUA)
                    .decorate(TextDecoration.UNDERLINED)
                    .clickEvent(ClickEvent.runCommand("/simplesort book"));
            Component webLink = Component.text("[Open the illustrated guide]", NamedTextColor.GREEN)
                    .decorate(TextDecoration.UNDERLINED)
                    .clickEvent(ClickEvent.openUrl(guideUrl));
            player.sendMessage(Component.empty().append(bookLink, Component.text("  ·  ", NamedTextColor.GRAY), webLink));
            return true;
        }
        Component pageOne = Component.text("===")
                .decorate(TextDecoration.BOLD)
                .decorate(TextDecoration.ITALIC)
                .toBuilder()
                .append(Component.text(" SimpleSort ").decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false),
                        Component.text("===").decorate(TextDecoration.BOLD).decorate(TextDecoration.ITALIC))
                .append(Component.text("\n\nThis plugin allows for a simpler sorting system without using redstone.\n" + "\n" +
                        "By renaming hoppers according to specific rules you can control what items the hopper allows to pass through.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component extra = Component.text("===")
                .decorate(TextDecoration.BOLD)
                .decorate(TextDecoration.ITALIC)
                .toBuilder()
                .append(Component.text(" SimpleSort ").decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false),
                        Component.text("===").decorate(TextDecoration.BOLD).decorate(TextDecoration.ITALIC))
                .append(Component.text("\n\nItems that are dropped directly on the hopper will pass through ignoring the rules.\n" + "\n" +
                        "The following pages will list a few examples so you can understand the naming rules.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        var basic = "    BASIC USAGE";

        Component pageTwo = Component.text(basic)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\ndiamond\n\n" +
                        "Allows: diamond\n\n" +
                        "Everything else will not be accepted.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component pageThree = Component.text("    BASIC USAGE")
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\ndiamond*\n\n" +
                        "Allows: diamond, diamond_leggings, diamond_axe, etc\n\n" +
                        "Everything that starts with diamond will be accepted.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component pageFour = Component.text(basic)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n*stone\n\n" +
                        "Allows: cobblestone, sandstone, stone, etc\n\n" +
                        "Everything that ends with stone will be accepted.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component pageFive = Component.text(basic)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n*oak*\n\n" +
                        "Allows: oak_log, oak_planks, dark_oak_log, etc\n\n" +
                        "Everything that contains oak somewhere in name will be accepted.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component pageSix = Component.text(basic)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n*ingot,diamond,emerald\n\n" +
                        "Allows: iron_ingot, diamond, emerald, gold_ingot, etc\n\n" +
                        "You can list multiple rules with a \",\" separating each item. No spaces between!")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        var advanced = " ADVANCED USAGE";

        Component pageSeven = Component.text(advanced)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n#fishes\n\n" +
                        "Allows: cod, cooked_cod, tropical_fish, etc\n\n" +
                        "Minecraft tag groups that contain specific items.\n")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .append(Component.text("More on the wiki.")
                        .color(NamedTextColor.DARK_AQUA)
                        .decorate(TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.openUrl("https://minecraft.fandom.com/wiki/Tag#Items")))
                .build();

        Component pageEight = Component.text(advanced)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n!diamond\n\n" +
                        "Blocks: diamond\n\n" +
                        "You can invert any of the basic rules to become blacklists with a \"!\" at the start.\n")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component pageNine = Component.text(advanced)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n!diamond,diamond*\n\n" +
                        "Allows: diamond_sword, diamond_legging, etc\n\n" +
                        "You can put blacklist and whitelists on the same hopper.\nBlacklists need to be written first.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component pageTen = Component.text(advanced)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n&fire_aspect_2\n\n" +
                        "Allows: Item enchanted with Fire Aspect II\n\n" +
                        "You can use \"&\" to filter enchants. Only works on enchanted items.")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();

        Component pageEleven = Component.text(advanced)
                .decorate(TextDecoration.BOLD)
                .toBuilder()
                .append(Component.text("\n\nHopper named:\n&!punch*\n\n" +
                        "Allows: Any enchanted item without Punch\n\n" +
                        "You can use blacklists and wildcards. Items without enchants will not pass!")
                        .decoration(TextDecoration.BOLD, false)
                        .decoration(TextDecoration.ITALIC, false))
                .build();


        List<Component> pages = new ArrayList<>();
        pages.add(pageOne);
        pages.add(extra);
        pages.add(pageTwo);
        pages.add(pageThree);
        pages.add(pageFour);
        pages.add(pageFive);
        pages.add(pageSix);
        pages.add(pageSeven);
        pages.add(pageEight);
        pages.add(pageNine);
        pages.add(pageTen);
        pages.add(pageEleven);

        var a = Audience.audience(player);

        // Open the book for the player
        a.openBook(Book.book(Component.text("SimpleSort"), Component.text("Kare"), pages));

        return true;
    }
}

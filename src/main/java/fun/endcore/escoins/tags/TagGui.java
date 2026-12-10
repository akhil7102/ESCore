package fun.endcore.escoins.tags;

import fun.endcore.escoins.ESCoins;
import fun.endcore.escoins.util.DurationParser;
import fun.endcore.escoins.util.MessageManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds, displays, and refreshes the interactive Tags GUI containing only a player's owned tags.
 */
public class TagGui {
    public static final int MAX_TAGS_PER_PAGE = 28;
    private static final int EMPTY_CENTER_SLOT = 13;
    private static final int PREV_PAGE_SLOT = 48;
    private static final int PAGE_INFO_SLOT = 49;
    private static final int NEXT_PAGE_SLOT = 50;

    private final ESCoins plugin;
    private final NamespacedKey tagKey;

    public TagGui(ESCoins plugin) {
        this.plugin = plugin;
        this.tagKey = new NamespacedKey(plugin, "tag_id");
    }

    public void open(Player player) {
        open(player, 0);
    }

    public void open(Player player, int requestedPage) {
        if (player == null || plugin.getTagManager() == null) {
            return;
        }

        List<OwnedTag> ownedTags = plugin.getTagManager().getOwnedTags(player);
        int totalPages = calculateTotalPages(ownedTags.size());
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
        List<OwnedTag> pageTags = slicePage(ownedTags, page);
        int size = calculateInventorySize(pageTags.size());

        TagMenuHolder holder = new TagMenuHolder(player.getUniqueId());
        Component title = noItalic(plugin.getMessageManager().parse(
                plugin.getMessageManager().getRawMessage("tags.gui.title", "&8&lPlayer Tags")
        ));

        Inventory inventory = Bukkit.createInventory(holder, size, title);
        holder.setInventory(inventory);
        populateInventory(holder, ownedTags, page, totalPages);
        player.openInventory(inventory);
    }

    public void refresh(Player player, TagMenuHolder holder) {
        if (player == null || holder == null || plugin.getTagManager() == null) {
            return;
        }

        List<OwnedTag> ownedTags = plugin.getTagManager().getOwnedTags(player);
        int totalPages = calculateTotalPages(ownedTags.size());
        int page = Math.max(0, Math.min(holder.getPage(), totalPages - 1));
        List<OwnedTag> pageTags = slicePage(ownedTags, page);
        int neededSize = calculateInventorySize(pageTags.size());

        if (holder.getInventory().getSize() == neededSize) {
            populateInventory(holder, ownedTags, page, totalPages);
        } else {
            open(player, page);
        }
    }

    public void refreshIfOpen(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Inventory top = player.getOpenInventory().getTopInventory();
        if (top.getHolder() instanceof TagMenuHolder holder && holder.getOwnerUuid().equals(player.getUniqueId())) {
            refresh(player, holder);
        }
    }

    public void closeAllOpenMenus() {
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.getOpenInventory().getTopInventory().getHolder() instanceof TagMenuHolder) {
                online.closeInventory();
            }
        }
    }

    public void handleClick(Player player, TagMenuHolder holder, int rawSlot) {
        if (player == null || holder == null || plugin.getTagManager() == null) {
            return;
        }

        if (rawSlot == holder.getPrevPageSlot() && holder.getPage() > 0) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.0f);
            open(player, holder.getPage() - 1);
            return;
        }

        if (rawSlot == holder.getNextPageSlot() && holder.getPage() < holder.getTotalPages() - 1) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.0f);
            open(player, holder.getPage() + 1);
            return;
        }

        String tagId = holder.getTagAtSlot(rawSlot);
        if (tagId == null) {
            return;
        }

        TagManager tm = plugin.getTagManager();
        MessageManager mm = plugin.getMessageManager();

        if (!tm.hasTagAccess(player, tagId)) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 0.7f);
            mm.sendMessage(player, "tags.not-owned",
                    "{PREFIX}&cYou do not have access to the '&e{TAG}&c' tag.",
                    "{TAG}", tagId);
            refresh(player, holder);
            return;
        }

        String currentActive = tm.getActiveTag(player.getUniqueId());
        TagDefinition def = tm.getTag(tagId);
        String tagDisplay = def != null ? def.getFormatted() : tagId;

        if (currentActive != null && currentActive.equalsIgnoreCase(tagId)) {
            // Clicking the currently equipped tag unequips it
            tm.unequipTag(player);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.0f);
            mm.sendMessage(player, "tags.unequipped",
                    "{PREFIX}&cUnequipped your &r{TAG_DISPLAY} &ctag.",
                    "{TAG_DISPLAY}", tagDisplay,
                    "{TAG_NAME}", tagId);
        } else {
            // Clicking an unequipped tag auto-swaps any currently equipped tag and equips this one
            tm.equipTag(player, tagId);
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
            mm.sendMessage(player, "tags.selected",
                    "{PREFIX}&aSelected &r{TAG_DISPLAY} &aas your active tag!",
                    "{TAG_DISPLAY}", tagDisplay,
                    "{TAG_NAME}", tagId);
        }

        refresh(player, holder);
    }

    private void populateInventory(TagMenuHolder holder, List<OwnedTag> allOwnedTags, int page, int totalPages) {
        Inventory inv = holder.getInventory();
        int size = inv.getSize();
        int rows = size / 9;

        holder.clearSlots();
        holder.setPage(page);
        holder.setTotalPages(totalPages);

        ItemStack borderPane = createFillerPane(Material.BLACK_STAINED_GLASS_PANE);
        ItemStack innerPane = createFillerPane(Material.GRAY_STAINED_GLASS_PANE);

        for (int slot = 0; slot < size; slot++) {
            int row = slot / 9;
            int col = slot % 9;
            boolean isBorder = (row == 0 || row == rows - 1 || col == 0 || col == 8);
            inv.setItem(slot, isBorder ? borderPane : innerPane);
        }

        if (allOwnedTags.isEmpty()) {
            inv.setItem(EMPTY_CENTER_SLOT, buildEmptyItem());
            return;
        }

        List<OwnedTag> pageTags = slicePage(allOwnedTags, page);
        List<Integer> slots = calculateItemSlots(pageTags.size(), size);

        for (int i = 0; i < pageTags.size(); i++) {
            OwnedTag owned = pageTags.get(i);
            int slot = slots.get(i);
            inv.setItem(slot, buildTagItem(owned));
            holder.putTagSlot(slot, owned.definition().id());
        }

        if (totalPages > 1 && size == 54) {
            if (page > 0) {
                inv.setItem(PREV_PAGE_SLOT, createNavItem("&e&l← Previous Page", "&7Click to view page " + page));
                holder.setPrevPageSlot(PREV_PAGE_SLOT);
            }
            inv.setItem(PAGE_INFO_SLOT, createPageIndicator(page + 1, totalPages));
            if (page < totalPages - 1) {
                inv.setItem(NEXT_PAGE_SLOT, createNavItem("&e&lNext Page →", "&7Click to view page " + (page + 2)));
                holder.setNextPageSlot(NEXT_PAGE_SLOT);
            }
        }
    }

    private ItemStack buildTagItem(OwnedTag owned) {
        MessageManager mm = plugin.getMessageManager();
        TagDefinition def = owned.definition();

        ItemStack item = new ItemStack(Material.NAME_TAG);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }

        meta.displayName(noItalic(mm.parse(def.tag())));

        List<Component> lore = new ArrayList<>();
        if (def.description() != null && !def.description().isEmpty()) {
            lore.add(noItalic(mm.parse(def.description())));
            lore.add(Component.empty());
        }

        if (owned.isPermanent()) {
            lore.add(noItalic(mm.parse("&7Duration: &aPermanent")));
        } else {
            String remaining = DurationParser.formatRemaining(owned.getRemainingMillis());
            lore.add(noItalic(mm.parse("&7Remaining: &e" + remaining)));
        }

        lore.add(Component.empty());

        if (owned.equipped()) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            lore.add(noItalic(mm.parse("&a&l✔ EQUIPPED")));
            lore.add(noItalic(mm.parse("&eClick to unequip")));
        } else {
            lore.add(noItalic(mm.parse("&aClick to equip")));
        }

        meta.lore(lore);
        meta.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, def.id());
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack buildEmptyItem() {
        MessageManager mm = plugin.getMessageManager();
        ItemStack item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String name = mm.getRawMessage("tags.gui.empty-name", "&c&lNo Tags Owned");
            List<String> rawLore = mm.getRawList("tags.gui.empty-lore");
            if (rawLore.isEmpty()) {
                rawLore = List.of("&7You do not own any tags yet.", "&7Unlock tags from crates or the shop!");
            }

            meta.displayName(noItalic(mm.parse(name)));
            List<Component> lore = new ArrayList<>();
            lore.add(Component.empty());
            for (String line : rawLore) {
                lore.add(noItalic(mm.parse(line)));
            }
            meta.lore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createFillerPane(Material material) {
        ItemStack pane = new ItemStack(material);
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.empty());
            meta.setHideTooltip(true);
            pane.setItemMeta(meta);
        }
        return pane;
    }

    private ItemStack createNavItem(String name, String loreLine) {
        MessageManager mm = plugin.getMessageManager();
        ItemStack item = new ItemStack(Material.ARROW);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(noItalic(mm.parse(name)));
            meta.lore(List.of(noItalic(mm.parse(loreLine))));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createPageIndicator(int currentPage, int totalPages) {
        MessageManager mm = plugin.getMessageManager();
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(noItalic(mm.parse("&bPage &f" + currentPage + " &7/ &f" + totalPages)));
            item.setItemMeta(meta);
        }
        return item;
    }

    private Component noItalic(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private static List<OwnedTag> slicePage(List<OwnedTag> ownedTags, int page) {
        if (ownedTags.isEmpty()) {
            return List.of();
        }
        int from = page * MAX_TAGS_PER_PAGE;
        int to = Math.min(ownedTags.size(), from + MAX_TAGS_PER_PAGE);
        if (from >= to) {
            return List.of();
        }
        return ownedTags.subList(from, to);
    }

    /**
     * Dynamically calculates chest inventory size (27, 36, 45, or 54 slots)
     * with a 1-slot border around 7-column interior rows.
     */
    public static int calculateInventorySize(int itemCount) {
        if (itemCount <= 7) {
            return 27;
        }
        if (itemCount <= 14) {
            return 36;
        }
        if (itemCount <= 21) {
            return 45;
        }
        return 54;
    }

    public static int calculateTotalPages(int totalTags) {
        if (totalTags <= 0) {
            return 1;
        }
        return (totalTags + MAX_TAGS_PER_PAGE - 1) / MAX_TAGS_PER_PAGE;
    }

    /**
     * Returns symmetric, centered column offsets (0..6 within inner columns 1..7) for 1..7 items.
     */
    public static int[] getCenteredRowOffsets(int rowItemCount) {
        return switch (rowItemCount) {
            case 1 -> new int[]{3};
            case 2 -> new int[]{2, 4};
            case 3 -> new int[]{2, 3, 4};
            case 4 -> new int[]{1, 2, 4, 5};
            case 5 -> new int[]{1, 2, 3, 4, 5};
            case 6 -> new int[]{0, 1, 2, 4, 5, 6};
            case 7 -> new int[]{0, 1, 2, 3, 4, 5, 6};
            default -> new int[0];
        };
    }

    /**
     * Computes ordered inventory slot indices for items inside a bordered chest inventory.
     */
    public static List<Integer> calculateItemSlots(int pageItemCount, int inventorySize) {
        if (pageItemCount <= 0) {
            return List.of();
        }
        int innerRows = Math.max(1, (inventorySize / 9) - 2);
        List<Integer> slots = new ArrayList<>(pageItemCount);
        int remaining = pageItemCount;

        for (int row = 0; row < innerRows && remaining > 0; row++) {
            int rowCount = Math.min(7, remaining);
            int rowStart = (row + 1) * 9 + 1;
            for (int offset : getCenteredRowOffsets(rowCount)) {
                slots.add(rowStart + offset);
            }
            remaining -= rowCount;
        }

        return slots;
    }
}

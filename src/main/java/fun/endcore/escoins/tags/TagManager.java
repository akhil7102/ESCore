package fun.endcore.escoins.tags;

import fun.endcore.escoins.ESCoins;
import fun.endcore.escoins.cosmetics.CosmeticEntry;
import fun.endcore.escoins.cosmetics.CosmeticManager;
import fun.endcore.escoins.cosmetics.CosmeticType;
import fun.endcore.escoins.cosmetics.OwnershipType;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Manages player tags loaded from tags.yml and integrates with CosmeticManager.
 */
public class TagManager {
    private final ESCoins plugin;
    private final File tagsFile;
    private final Map<String, TagDefinition> registeredTags = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    public TagManager(ESCoins plugin) {
        this.plugin = plugin;
        this.tagsFile = new File(plugin.getDataFolder(), "tags.yml");
        loadConfig();
    }

    public synchronized void loadConfig() {
        if (!tagsFile.exists()) {
            try {
                plugin.saveResource("tags.yml", false);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Could not save default tags.yml", e);
            }
        }

        registeredTags.clear();
        if (tagsFile.exists()) {
            YamlConfiguration config = YamlConfiguration.loadConfiguration(tagsFile);
            ConfigurationSection section = config.getConfigurationSection("tags");
            if (section != null) {
                for (String key : section.getKeys(false)) {
                    int order = section.getInt(key + ".order", 999);
                    String tag = section.getString(key + ".tag", "[" + key + "]");
                    String desc = section.getString(key + ".description", "");
                    String perm = section.getString(key + ".permission", "tags.use." + key.toLowerCase());
                    registeredTags.put(key.toLowerCase(), new TagDefinition(key.toLowerCase(), order, tag, desc, perm));
                }
            }
        }

        plugin.getLogger().info("Loaded " + registeredTags.size() + " player tags from tags.yml.");
    }

    public void reloadConfig() {
        loadConfig();
    }

    public void stop() {
        registeredTags.clear();
    }

    public TagDefinition getTag(String tagId) {
        if (tagId == null) return null;
        return registeredTags.get(tagId.trim().toLowerCase());
    }

    public boolean isValidTag(String tagId) {
        return getTag(tagId) != null;
    }

    public Collection<TagDefinition> getAllTags() {
        return Collections.unmodifiableCollection(registeredTags.values());
    }

    public List<TagDefinition> getTagsSorted() {
        List<TagDefinition> list = new ArrayList<>(registeredTags.values());
        list.sort(Comparator.comparingInt(TagDefinition::order));
        return list;
    }

    public Set<String> getAllTagIds() {
        return Collections.unmodifiableSet(registeredTags.keySet());
    }

    /**
     * Gets the player's active tag ID (lowercase), or null if none is active or expired.
     */
    public String getActiveTag(UUID uuid) {
        if (plugin.getCosmeticManager() == null) return null;
        return plugin.getCosmeticManager().getActiveCosmetic(uuid, CosmeticType.TAG)
                .map(CosmeticEntry::color)
                .orElse(null);
    }

    /**
     * Gets the formatted display string of the active tag, or empty string "" if none.
     */
    public String getActiveTagDisplay(UUID uuid) {
        String active = getActiveTag(uuid);
        if (active == null) return "";
        TagDefinition def = getTag(active);
        return def != null ? def.getFormatted() : "";
    }

    /**
     * Checks if a player has permission-based access to a tag.
     */
    public boolean hasPermissionAccess(Player player, String tagId) {
        if (player == null || tagId == null) return false;
        String clean = tagId.trim().toLowerCase();
        TagDefinition def = getTag(clean);
        if (def == null) return false;

        return player.hasPermission(def.permission()) ||
               player.hasPermission("tags.use.*") ||
               player.hasPermission("escore.tags.use." + clean) ||
               player.hasPermission("escore.tags.*") ||
               player.hasPermission("escoins.admin") ||
               player.isOp();
    }

    /**
     * Checks if a player has access to equip a tag (either via active cosmetic ownership or permission).
     */
    public boolean hasTagAccess(Player player, String tagId) {
        if (player == null || tagId == null) return false;
        String clean = tagId.trim().toLowerCase();
        if (getTag(clean) == null) return false;

        // 1. Permission check
        if (hasPermissionAccess(player, clean)) {
            return true;
        }

        // 2. Database-backed tag ownership check (non-expired permanent or temporary)
        if (plugin.getCosmeticManager() != null && plugin.getCosmeticManager().hasOwnedTag(player.getUniqueId(), clean)) {
            return true;
        }

        return false;
    }

    /**
     * Returns all tags currently owned by the player (sorted by tags.yml order).
     * Includes permanent (permission or DB) and active non-expired temporary tags.
     * Excludes locked/unowned and expired tags.
     */
    public List<OwnedTag> getOwnedTags(Player player) {
        if (player == null) return List.of();
        CosmeticManager cm = plugin.getCosmeticManager();
        Map<String, CosmeticEntry> dbTags = cm != null
                ? cm.getOwnedTagsMap(player.getUniqueId())
                : Collections.emptyMap();
        String activeTagId = getActiveTag(player.getUniqueId());

        List<OwnedTag> result = new ArrayList<>();
        boolean activeStillOwned = false;

        for (TagDefinition def : getTagsSorted()) {
            String id = def.id().toLowerCase();
            CosmeticEntry dbEntry = dbTags.get(id);
            boolean hasPerm = hasPermissionAccess(player, id);

            if (dbEntry == null && !hasPerm) {
                continue;
            }

            OwnershipType ownership = OwnershipType.PERMANENT;
            Long expiresAt = null;
            if (dbEntry != null && !dbEntry.isExpired()) {
                ownership = dbEntry.ownershipType();
                expiresAt = dbEntry.expiresAt();
            }

            boolean equipped = activeTagId != null && activeTagId.equalsIgnoreCase(id);
            if (equipped) {
                activeStillOwned = true;
            }

            result.add(new OwnedTag(def, ownership, expiresAt, equipped));
        }

        if (activeTagId != null && !activeStillOwned && cm != null) {
            cm.clearActiveTagIfMatches(player.getUniqueId(), activeTagId);
        }

        return result;
    }

    /**
     * Equips an owned tag for the player, updating active state immediately in memory
     * while preserving ownership metadata (including temporary expiration) and other owned tags.
     */
    public CompletableFuture<Boolean> equipTag(Player player, String tagId) {
        if (player == null || tagId == null) {
            return CompletableFuture.completedFuture(false);
        }
        String clean = tagId.trim().toLowerCase();
        TagDefinition def = getTag(clean);
        CosmeticManager cm = plugin.getCosmeticManager();
        if (def == null || cm == null) {
            return CompletableFuture.completedFuture(false);
        }

        Optional<CosmeticEntry> dbOwned = cm.getOwnedTag(player.getUniqueId(), clean);
        boolean hasPerm = hasPermissionAccess(player, clean);
        if (dbOwned.isEmpty() && !hasPerm) {
            return CompletableFuture.completedFuture(false);
        }

        OwnershipType ownership = OwnershipType.PERMANENT;
        Long expiresAt = null;
        if (dbOwned.isPresent() && !dbOwned.get().isExpired()) {
            ownership = dbOwned.get().ownershipType();
            expiresAt = dbOwned.get().expiresAt();
        }

        return cm.equipTag(player.getUniqueId(), def.id(), ownership, expiresAt);
    }

    /**
     * Unequips the player's currently active tag, updating active state immediately in memory.
     */
    public CompletableFuture<Boolean> unequipTag(Player player) {
        if (player == null || plugin.getCosmeticManager() == null) {
            return CompletableFuture.completedFuture(false);
        }
        return plugin.getCosmeticManager().setCosmeticActive(player.getUniqueId(), CosmeticType.TAG, false);
    }
}

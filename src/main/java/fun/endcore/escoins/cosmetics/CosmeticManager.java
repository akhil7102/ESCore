package fun.endcore.escoins.cosmetics;

import fun.endcore.escoins.ESCoins;
import fun.endcore.escoins.util.DurationParser;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Manages player cosmetic entitlements: Chat Colors and Player Glow.
 * Provides thread-safe caching, persistence, scoreboard glow teams, and expiration handling.
 */
public class CosmeticManager {
    public static final String GLOW_TEAM_PREFIX = "es_glow_";

    private final ESCoins plugin;

    // Configuration caches
    private boolean chatColorEnabled = true;
    private String defaultChatColor = "white";
    private final Map<String, CosmeticColor> availableChatColors = new LinkedHashMap<>();

    private boolean playerGlowEnabled = true;
    private final Set<String> availableGlowColors = new LinkedHashSet<>();

    // Active in-memory cosmetic entitlements per player: UUID -> (CosmeticType -> CosmeticEntry)
    private final Map<UUID, Map<CosmeticType, CosmeticEntry>> activeCosmetics = new ConcurrentHashMap<>();

    // All owned tag entitlements per online player: UUID -> (tagIdLower -> CosmeticEntry)
    private final Map<UUID, Map<String, CosmeticEntry>> ownedTags = new ConcurrentHashMap<>();

    // Per-player serialized DB write chains to keep rapid equip/unequip persistence ordered
    private final Map<UUID, CompletableFuture<Void>> pendingCosmeticWrites = new ConcurrentHashMap<>();

    // Periodic task for checking online player temporary expirations
    private BukkitTask expirationTask;

    public CosmeticManager(ESCoins plugin) {
        this.plugin = plugin;
        loadConfig();
        startExpirationTask();

        // On plugin load/reload, warm up cache for already online players
        for (Player online : Bukkit.getOnlinePlayers()) {
            onPlayerJoin(online);
        }
    }

    public synchronized void loadConfig() {
        FileConfiguration config = plugin.getConfigManager().getConfig();

        // 1. Chat Colors
        this.chatColorEnabled = config.getBoolean("cosmetics.chat-color.enabled", true);
        this.defaultChatColor = config.getString("cosmetics.chat-color.default-color", "white").toLowerCase();
        this.availableChatColors.clear();

        ConfigurationSection ccSec = config.getConfigurationSection("cosmetics.chat-color.colors");
        if (ccSec != null) {
            for (String key : ccSec.getKeys(false)) {
                String display = ccSec.getString(key + ".display");
                String chatCode = ccSec.getString(key + ".chat-code");
                CosmeticColor def = CosmeticColor.getDefault(key);
                if (display == null && def != null) display = def.displayName();
                if (chatCode == null && def != null) chatCode = def.chatCode();
                NamedTextColor ntc = def != null ? def.namedTextColor() : NamedTextColor.WHITE;
                org.bukkit.ChatColor bc = def != null ? def.bukkitColor() : org.bukkit.ChatColor.WHITE;
                this.availableChatColors.put(key.toLowerCase(), new CosmeticColor(key.toLowerCase(), display, chatCode, ntc, bc));
            }
        }
        if (this.availableChatColors.isEmpty()) {
            this.availableChatColors.putAll(CosmeticColor.getDefaults());
        }

        // 2. Player Glow
        this.playerGlowEnabled = config.getBoolean("cosmetics.player-glow.enabled", true);
        this.availableGlowColors.clear();

        List<String> glowList = config.getStringList("cosmetics.player-glow.colors");
        if (glowList != null && !glowList.isEmpty()) {
            for (String c : glowList) {
                this.availableGlowColors.add(c.toLowerCase());
            }
        }
        if (this.availableGlowColors.isEmpty()) {
            this.availableGlowColors.addAll(CosmeticColor.getDefaults().keySet());
        }
    }

    public void reloadConfig() {
        loadConfig();
    }

    public void stop() {
        if (expirationTask != null) {
            expirationTask.cancel();
            expirationTask = null;
        }

        // Clean up glow on online players to prevent leftover glowing status
        for (Player online : Bukkit.getOnlinePlayers()) {
            removePlayerGlow(online);
        }
        activeCosmetics.clear();
        ownedTags.clear();
        pendingCosmeticWrites.clear();
    }

    // ========================================================
    // Lifecycle Listeners
    // ========================================================

    public void onPlayerJoin(Player player) {
        UUID uuid = player.getUniqueId();
        CompletableFuture.runAsync(() -> {
            try {
                List<CosmeticEntry> entries = plugin.getDatabaseManager().loadCosmetics(uuid);
                Map<CosmeticType, CosmeticEntry> map = new ConcurrentHashMap<>();

                for (CosmeticEntry entry : entries) {
                    if (entry.isExpired()) {
                        plugin.getDatabaseManager().deleteCosmetic(uuid, entry.type());
                    } else {
                        map.put(entry.type(), entry);
                    }
                }

                List<CosmeticEntry> tagEntries = plugin.getDatabaseManager().loadPlayerTags(uuid);
                Map<String, CosmeticEntry> tagMap = new ConcurrentHashMap<>();
                for (CosmeticEntry tagEntry : tagEntries) {
                    if (tagEntry.isExpired()) {
                        plugin.getDatabaseManager().deletePlayerTag(uuid, tagEntry.color());
                    } else {
                        tagMap.put(tagEntry.color().toLowerCase(), tagEntry);
                    }
                }

                activeCosmetics.put(uuid, map);
                ownedTags.put(uuid, tagMap);

                // Apply player glow if active & validate equipped tag ownership
                CosmeticEntry glow = map.get(CosmeticType.PLAYER_GLOW);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;

                    CosmeticEntry activeTagEntry = map.get(CosmeticType.TAG);
                    if (activeTagEntry != null) {
                        String tagId = activeTagEntry.color().toLowerCase();
                        CosmeticEntry dbOwnedTag = tagMap.get(tagId);
                        boolean hasPerm = plugin.getTagManager() != null && plugin.getTagManager().hasPermissionAccess(player, tagId);
                        boolean tagExists = plugin.getTagManager() != null && plugin.getTagManager().isValidTag(tagId);

                        if (!tagExists || (dbOwnedTag == null && !hasPerm)) {
                            map.remove(CosmeticType.TAG);
                            enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().deleteCosmetic(uuid, CosmeticType.TAG));
                        } else if (dbOwnedTag != null && (dbOwnedTag.ownershipType() != activeTagEntry.ownershipType()
                                || !Objects.equals(dbOwnedTag.expiresAt(), activeTagEntry.expiresAt()))) {
                            CosmeticEntry synced = new CosmeticEntry(
                                    uuid,
                                    CosmeticType.TAG,
                                    tagId,
                                    dbOwnedTag.ownershipType(),
                                    dbOwnedTag.expiresAt(),
                                    activeTagEntry.active(),
                                    dbOwnedTag.createdAt()
                            );
                            map.put(CosmeticType.TAG, synced);
                            enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().saveCosmetic(synced));
                        }
                    }

                    if (glow != null && !glow.isExpired() && glow.active() && playerGlowEnabled) {
                        applyPlayerGlow(player, glow.color());

                        // Schedule a 10-tick retry to guarantee TAB has loaded the TabPlayer and finished its own join setup
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (player.isOnline() && isCosmeticActive(player.getUniqueId(), CosmeticType.PLAYER_GLOW)) {
                                getActiveCosmetic(player.getUniqueId(), CosmeticType.PLAYER_GLOW).ifPresent(entry -> {
                                    applyPlayerGlow(player, entry.color());
                                });
                            }
                        }, 10L);
                    }

                    // Synchronize any other currently glowing online players into this player's scoreboard
                    Scoreboard playerSb = player.getScoreboard();
                    for (Player other : Bukkit.getOnlinePlayers()) {
                        if (other.equals(player)) continue;
                        Optional<CosmeticEntry> otherGlow = getActiveCosmetic(other.getUniqueId(), CosmeticType.PLAYER_GLOW);
                        if (otherGlow.isPresent() && !otherGlow.get().isExpired()) {
                            CosmeticColor cc = getGlowColor(otherGlow.get().color());
                            if (cc != null) {
                                syncPlayerGlowToScoreboard(other, cc, playerSb);
                            }
                        }
                    }
                });
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "Failed to load cosmetics for " + player.getName(), e);
            }
        });
    }

    public void onPlayerQuit(Player player) {
        removePlayerGlow(player);
        // Clean up in-memory cache on quit
        UUID uuid = player.getUniqueId();
        activeCosmetics.remove(uuid);
        ownedTags.remove(uuid);
        CompletableFuture<Void> tail = pendingCosmeticWrites.get(uuid);
        if (tail == null || tail.isDone()) {
            pendingCosmeticWrites.remove(uuid, tail);
        }
    }

    public void onPlayerWorldChange(Player player) {
        if (player == null || !player.isOnline()) return;
        Optional<CosmeticEntry> glow = getActiveCosmetic(player.getUniqueId(), CosmeticType.PLAYER_GLOW);
        if (glow.isPresent() && !glow.get().isExpired() && playerGlowEnabled) {
            applyPlayerGlow(player, glow.get().color());

            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && isCosmeticActive(player.getUniqueId(), CosmeticType.PLAYER_GLOW)) {
                    getActiveCosmetic(player.getUniqueId(), CosmeticType.PLAYER_GLOW).ifPresent(entry -> {
                        applyPlayerGlow(player, entry.color());
                    });
                }
            }, 5L);
        }

        // Sync other glowing players into this player's scoreboard in the new world
        Scoreboard playerSb = player.getScoreboard();
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(player)) continue;
            Optional<CosmeticEntry> otherGlow = getActiveCosmetic(other.getUniqueId(), CosmeticType.PLAYER_GLOW);
            if (otherGlow.isPresent() && !otherGlow.get().isExpired()) {
                CosmeticColor cc = getGlowColor(otherGlow.get().color());
                if (cc != null) {
                    syncPlayerGlowToScoreboard(other, cc, playerSb);
                }
            }
        }
    }

    // ========================================================
    // Expiration Management (Lightweight)
    // ========================================================

    private void startExpirationTask() {
        // Runs every 200 ticks (10 seconds) on main thread - only checks online players with temporary cosmetics
        this.expirationTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                UUID uuid = player.getUniqueId();
                boolean tagExpired = false;
                String expiredActiveTagId = null;

                Map<CosmeticType, CosmeticEntry> map = activeCosmetics.get(uuid);
                if (map != null && !map.isEmpty()) {
                    for (CosmeticType type : CosmeticType.values()) {
                        CosmeticEntry entry = map.get(type);
                        if (entry != null && entry.ownershipType() == OwnershipType.TEMPORARY && entry.isExpired()) {
                            // Expired!
                            map.remove(type);
                            if (type == CosmeticType.PLAYER_GLOW) {
                                removePlayerGlow(player);
                            }

                            if (type == CosmeticType.TAG) {
                                tagExpired = true;
                                expiredActiveTagId = entry.color().toLowerCase();
                                Map<String, CosmeticEntry> tagMap = ownedTags.get(uuid);
                                if (tagMap != null) {
                                    tagMap.remove(expiredActiveTagId);
                                }
                                String removedTagId = expiredActiveTagId;
                                enqueueCosmeticDbWrite(uuid, () -> {
                                    plugin.getDatabaseManager().deletePlayerTag(uuid, removedTagId);
                                    return plugin.getDatabaseManager().deleteCosmetic(uuid, type);
                                });
                            } else {
                                enqueueCosmeticDbWrite(uuid, () ->
                                        plugin.getDatabaseManager().deleteCosmetic(uuid, type)
                                );
                            }

                            if (plugin.isDebugCosmeticsEnabled()) {
                                plugin.getLogger().info("[DEBUG Cosmetics] Expired " + type + " for player " + player.getName());
                            }

                            // Notify player
                            plugin.getMessageManager().sendMessage(player, "cosmetics.expired",
                                    "{PREFIX}&cYour &e{TYPE} &ccosmetic has expired.",
                                    "{TYPE}", type.getDisplayName()
                            );
                        }
                    }
                }

                // Also check unequipped temporary tags in ownedTags
                Map<String, CosmeticEntry> tagMap = ownedTags.get(uuid);
                if (tagMap != null && !tagMap.isEmpty()) {
                    List<String> expiredTagIds = new ArrayList<>();
                    for (Map.Entry<String, CosmeticEntry> te : tagMap.entrySet()) {
                        CosmeticEntry entry = te.getValue();
                        if (entry.ownershipType() == OwnershipType.TEMPORARY && entry.isExpired()) {
                            expiredTagIds.add(te.getKey());
                        }
                    }
                    for (String expiredId : expiredTagIds) {
                        tagMap.remove(expiredId);
                        tagExpired = true;
                        enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().deletePlayerTag(uuid, expiredId));
                        if (plugin.isDebugCosmeticsEnabled()) {
                            plugin.getLogger().info("[DEBUG Cosmetics] Expired owned tag " + expiredId + " for player " + player.getName());
                        }
                        if (!expiredId.equalsIgnoreCase(expiredActiveTagId)) {
                            plugin.getMessageManager().sendMessage(player, "cosmetics.expired",
                                    "{PREFIX}&cYour &e{TYPE} &ccosmetic has expired.",
                                    "{TYPE}", CosmeticType.TAG.getDisplayName()
                            );
                        }
                    }
                }

                if (tagExpired && plugin.getTagGui() != null) {
                    plugin.getTagGui().refreshIfOpen(player);
                }
            }
        }, 200L, 200L);
    }

    // ========================================================
    // Scoreboard Glowing Management
    // ========================================================

    /**
     * Applies the glowing color to the player via scoreboard teams across all viewers.
     * Reuses existing teams and does not interfere with teams of other plugins.
     */
    public void applyPlayerGlow(Player player, String colorName) {
        if (!playerGlowEnabled || player == null || !player.isOnline()) {
            return;
        }

        CosmeticColor cosmeticColor = getGlowColor(colorName);
        if (cosmeticColor == null) return;

        Set<Scoreboard> scoreboards = getAllActiveScoreboards();
        for (Scoreboard sb : scoreboards) {
            syncPlayerGlowToScoreboard(player, cosmeticColor, sb);
        }

        // Apply external nametag hooks (TAB by NEZNAMY, NametagEdit)
        TabHook.applyGlow(player, cosmeticColor);

        // Set glowing
        player.setGlowing(true);

        if (plugin.isDebugCosmeticsEnabled()) {
            plugin.getLogger().info("[DEBUG Cosmetics] Applied glow color " + cosmeticColor.name() + " to " + player.getName() + " on " + scoreboards.size() + " scoreboards.");
        }
    }

    /**
     * Disables glow and removes player from ESCore glow teams across all scoreboards.
     */
    public void removePlayerGlow(Player player) {
        if (player == null) return;

        Set<Scoreboard> scoreboards = getAllActiveScoreboards();
        for (Scoreboard sb : scoreboards) {
            removePlayerFromGlowTeams(player, sb);
        }

        // Reset external nametag hooks (TAB by NEZNAMY, NametagEdit)
        TabHook.removeGlow(player);

        if (player.isOnline()) {
            player.setGlowing(false);
        }

        if (plugin.isDebugCosmeticsEnabled()) {
            plugin.getLogger().info("[DEBUG Cosmetics] Removed glow from " + player.getName() + " across " + scoreboards.size() + " scoreboards.");
        }
    }

    public void syncPlayerGlowToScoreboard(Player target, CosmeticColor cosmeticColor, Scoreboard scoreboard) {
        if (target == null || scoreboard == null || cosmeticColor == null) return;
        removePlayerFromGlowTeams(target, scoreboard);

        String teamName = GLOW_TEAM_PREFIX + cosmeticColor.name();
        Team team = scoreboard.getTeam(teamName);
        if (team == null) {
            try {
                team = scoreboard.registerNewTeam(teamName);
            } catch (IllegalArgumentException e) {
                team = scoreboard.getTeam(teamName);
            }
        }

        if (team != null) {
            team.color(cosmeticColor.namedTextColor());
            try {
                team.setColor(cosmeticColor.bukkitColor());
            } catch (Throwable ignored) {}

            String name = target.getName();
            if (!team.hasEntry(name)) {
                team.addEntry(name);
            }
        }
    }

    private void removePlayerFromGlowTeams(Player player, Scoreboard scoreboard) {
        if (scoreboard == null || player == null) return;
        String name = player.getName();
        try {
            Team currentTeam = scoreboard.getEntryTeam(name);
            if (currentTeam != null) {
                if (currentTeam.getName().startsWith(GLOW_TEAM_PREFIX) || currentTeam.getName().startsWith("escore_glow_")) {
                    currentTeam.removeEntry(name);
                }
                return;
            }
        } catch (Throwable ignored) {
            // Fallback to loop if getEntryTeam is unsupported or throws
        }
        for (Team team : scoreboard.getTeams()) {
            // ONLY inspect and remove from teams belonging to ESCore glow system!
            if ((team.getName().startsWith(GLOW_TEAM_PREFIX) || team.getName().startsWith("escore_glow_")) && team.hasEntry(name)) {
                team.removeEntry(name);
            }
        }
    }

    private Set<Scoreboard> getAllActiveScoreboards() {
        Set<Scoreboard> set = Collections.newSetFromMap(new IdentityHashMap<>());
        if (Bukkit.getScoreboardManager() != null) {
            Scoreboard main = Bukkit.getScoreboardManager().getMainScoreboard();
            if (main != null) set.add(main);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            try {
                Scoreboard sb = p.getScoreboard();
                if (sb != null) set.add(sb);
            } catch (Exception ignored) {}
        }
        return set;
    }

    // ========================================================
    // Cosmetic Query Methods
    // ========================================================

    /**
     * Gets a player's cosmetic entitlement record (whether enabled or disabled, but not expired).
     */
    public Optional<CosmeticEntry> getCosmetic(UUID uuid, CosmeticType type) {
        Map<CosmeticType, CosmeticEntry> map = activeCosmetics.get(uuid);
        if (map != null) {
            CosmeticEntry entry = map.get(type);
            if (entry != null) {
                if (entry.isExpired()) {
                    map.remove(type);
                    CompletableFuture.runAsync(() -> plugin.getDatabaseManager().deleteCosmetic(uuid, type));
                    return Optional.empty();
                }
                return Optional.of(entry);
            }
        }

        // If offline or not in cache, load from DB
        List<CosmeticEntry> list = plugin.getDatabaseManager().loadCosmetics(uuid);
        for (CosmeticEntry entry : list) {
            if (entry.type() == type) {
                if (entry.isExpired()) {
                    CompletableFuture.runAsync(() -> plugin.getDatabaseManager().deleteCosmetic(uuid, type));
                    return Optional.empty();
                }
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    /**
     * Gets a player's active cosmetic entry if active (enabled) and not expired.
     */
    public Optional<CosmeticEntry> getActiveCosmetic(UUID uuid, CosmeticType type) {
        return getCosmetic(uuid, type).filter(CosmeticEntry::active);
    }

    /**
     * Checks if a player has unlocked/owns this cosmetic entitlement (not expired, regardless of toggle status).
     */
    public boolean hasCosmetic(UUID uuid, CosmeticType type) {
        return getCosmetic(uuid, type).isPresent();
    }

    /**
     * Checks if a player's cosmetic entitlement is currently enabled and active.
     */
    public boolean isCosmeticActive(UUID uuid, CosmeticType type) {
        return getActiveCosmetic(uuid, type).isPresent();
    }

    /**
     * Toggles a player's cosmetic perk active status (on or off).
     * Updates in-memory state, scoreboards/glow if applicable, and persists to database asynchronously.
     */
    public CompletableFuture<Boolean> setCosmeticActive(UUID uuid, CosmeticType type, boolean active) {
        Optional<CosmeticEntry> opt = getCosmetic(uuid, type);
        if (opt.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }

        CosmeticEntry current = opt.get();
        CosmeticEntry updated = current.withActive(active);

        // Update in-memory cache
        activeCosmetics.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>()).put(type, updated);

        // If player glow, update glow and scoreboard teams immediately on main thread
        Player player = Bukkit.getPlayer(uuid);
        if (player != null && player.isOnline() && type == CosmeticType.PLAYER_GLOW) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (active && playerGlowEnabled) {
                    applyPlayerGlow(player, updated.color());
                } else {
                    removePlayerGlow(player);
                }
            });
        }

        // Persist active state to database asynchronously (ordered per player)
        return enqueueCosmeticDbWrite(uuid, () ->
                plugin.getDatabaseManager().updateCosmeticActive(uuid, type, active)
        );
    }

    /**
     * Gets all active, non-expired DB-owned tags for a player (keyed by lowercase tag ID).
     */
    public Map<String, CosmeticEntry> getOwnedTagsMap(UUID uuid) {
        if (uuid == null) return Collections.emptyMap();

        Map<String, CosmeticEntry> cached = ownedTags.get(uuid);
        if (cached != null) {
            Map<String, CosmeticEntry> valid = new LinkedHashMap<>();
            List<String> expiredKeys = null;
            for (Map.Entry<String, CosmeticEntry> e : cached.entrySet()) {
                if (e.getValue().isExpired()) {
                    if (expiredKeys == null) expiredKeys = new ArrayList<>();
                    expiredKeys.add(e.getKey());
                } else {
                    valid.put(e.getKey(), e.getValue());
                }
            }
            if (expiredKeys != null) {
                for (String key : expiredKeys) {
                    cached.remove(key);
                    enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().deletePlayerTag(uuid, key));
                }
            }
            return Collections.unmodifiableMap(valid);
        }

        // Offline or not yet cached: load from DB
        List<CosmeticEntry> loaded = plugin.getDatabaseManager().loadPlayerTags(uuid);
        Map<String, CosmeticEntry> valid = new LinkedHashMap<>();
        for (CosmeticEntry entry : loaded) {
            if (entry.isExpired()) {
                enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().deletePlayerTag(uuid, entry.color()));
            } else {
                valid.put(entry.color().toLowerCase(), entry);
            }
        }
        return Collections.unmodifiableMap(valid);
    }

    /**
     * Gets a specific active, non-expired DB-owned tag entry for a player.
     */
    public Optional<CosmeticEntry> getOwnedTag(UUID uuid, String tagId) {
        if (uuid == null || tagId == null) return Optional.empty();
        return Optional.ofNullable(getOwnedTagsMap(uuid).get(tagId.trim().toLowerCase()));
    }

    /**
     * Checks if a player owns a specific non-expired DB tag entitlement.
     */
    public boolean hasOwnedTag(UUID uuid, String tagId) {
        return getOwnedTag(uuid, tagId).isPresent();
    }

    /**
     * Synchronously equips a tag in memory and persists the active tag selection asynchronously.
     * Preserves all other owned tags in escore_player_tags.
     */
    public CompletableFuture<Boolean> equipTag(UUID uuid, String tagId, OwnershipType ownershipType, Long expiresAt) {
        if (uuid == null || tagId == null) {
            return CompletableFuture.completedFuture(false);
        }
        String clean = tagId.trim().toLowerCase();
        OwnershipType resolvedType = ownershipType != null ? ownershipType : OwnershipType.PERMANENT;
        Long resolvedExpiry = resolvedType == OwnershipType.TEMPORARY ? expiresAt : null;

        CosmeticEntry equipped = new CosmeticEntry(
                uuid,
                CosmeticType.TAG,
                clean,
                resolvedType,
                resolvedExpiry,
                true,
                System.currentTimeMillis()
        );

        activeCosmetics.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>()).put(CosmeticType.TAG, equipped);
        return enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().saveCosmetic(equipped));
    }

    /**
     * Clears the player's equipped tag if it matches the given tag ID (used when a permission is revoked).
     */
    public void clearActiveTagIfMatches(UUID uuid, String tagId) {
        if (uuid == null || tagId == null) return;
        Map<CosmeticType, CosmeticEntry> map = activeCosmetics.get(uuid);
        if (map != null) {
            CosmeticEntry current = map.get(CosmeticType.TAG);
            if (current != null && current.color().equalsIgnoreCase(tagId)) {
                map.remove(CosmeticType.TAG);
                enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().deleteCosmetic(uuid, CosmeticType.TAG));
            }
        }
    }

    /**
     * Removes a single owned tag from a player, unequipping it if it was currently active.
     */
    public CompletableFuture<Boolean> removePlayerTag(UUID uuid, String tagId) {
        if (uuid == null || tagId == null) {
            return CompletableFuture.completedFuture(false);
        }
        String clean = tagId.trim().toLowerCase();

        Map<String, CosmeticEntry> tagMap = ownedTags.get(uuid);
        if (tagMap != null) {
            tagMap.remove(clean);
        }

        Map<CosmeticType, CosmeticEntry> map = activeCosmetics.get(uuid);
        boolean unequipInCache = false;
        if (map != null) {
            CosmeticEntry current = map.get(CosmeticType.TAG);
            if (current != null && current.color().equalsIgnoreCase(clean)) {
                map.remove(CosmeticType.TAG);
                unequipInCache = true;
            }
        }

        final boolean cacheWasLoaded = (map != null);
        final boolean shouldDeleteEquipped = unequipInCache;

        return enqueueCosmeticDbWrite(uuid, () -> {
            boolean deletedTag = plugin.getDatabaseManager().deletePlayerTag(uuid, clean);
            boolean deletedEquipped = false;
            if (shouldDeleteEquipped) {
                deletedEquipped = plugin.getDatabaseManager().deleteCosmetic(uuid, CosmeticType.TAG);
            } else if (!cacheWasLoaded) {
                List<CosmeticEntry> dbCosmetics = plugin.getDatabaseManager().loadCosmetics(uuid);
                for (CosmeticEntry ce : dbCosmetics) {
                    if (ce.type() == CosmeticType.TAG && ce.color().equalsIgnoreCase(clean)) {
                        deletedEquipped = plugin.getDatabaseManager().deleteCosmetic(uuid, CosmeticType.TAG);
                        break;
                    }
                }
            }
            return deletedTag || deletedEquipped;
        });
    }

    public CosmeticColor getChatColor(String name) {
        if (name == null) return null;
        CosmeticColor color = availableChatColors.get(name.toLowerCase());
        if (color == null) {
            color = CosmeticColor.getDefault(name);
        }
        return color;
    }

    public CosmeticColor getGlowColor(String name) {
        if (name == null) return null;
        String lower = name.toLowerCase();
        if (!availableGlowColors.contains(lower)) {
            // Check default registry fallback
            if (!CosmeticColor.getDefaults().containsKey(lower)) {
                return null;
            }
        }
        return CosmeticColor.getDefault(lower);
    }

    public Collection<CosmeticColor> getAvailableChatColors() {
        return Collections.unmodifiableCollection(availableChatColors.values());
    }

    public Set<String> getAvailableGlowColors() {
        return Collections.unmodifiableSet(availableGlowColors);
    }

    public boolean isValidColor(CosmeticType type, String colorName) {
        if (colorName == null) return false;
        if (type == CosmeticType.CHAT_COLOR) {
            return getChatColor(colorName) != null;
        } else if (type == CosmeticType.PLAYER_GLOW) {
            return getGlowColor(colorName) != null;
        } else if (type == CosmeticType.TAG) {
            return plugin.getTagManager() != null && plugin.getTagManager().isValidTag(colorName);
        }
        return false;
    }

    // ========================================================
    // Administrative Operations (Permanent & Temporary)
    // ========================================================

    public CompletableFuture<Boolean> givePermanentCosmetic(UUID uuid, CosmeticType type, String color) {
        String cleanColor = color.toLowerCase();
        CosmeticEntry entry = new CosmeticEntry(uuid, type, cleanColor, OwnershipType.PERMANENT, null);
        return saveAndApply(uuid, entry);
    }

    public CompletableFuture<Boolean> giveTemporaryCosmetic(UUID uuid, CosmeticType type, String color, long durationMillis) {
        String cleanColor = color.toLowerCase();
        long expiresAt = System.currentTimeMillis() + durationMillis;
        CosmeticEntry entry = new CosmeticEntry(uuid, type, cleanColor, OwnershipType.TEMPORARY, expiresAt);
        return saveAndApply(uuid, entry);
    }

    private CompletableFuture<Boolean> saveAndApply(UUID uuid, CosmeticEntry entry) {
        if (entry.type() == CosmeticType.TAG) {
            Map<String, CosmeticEntry> tagMap = ownedTags.get(uuid);
            if (tagMap != null) {
                tagMap.put(entry.color().toLowerCase(), entry);
            }
            activeCosmetics.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>()).put(CosmeticType.TAG, entry);
            return enqueueCosmeticDbWrite(uuid, () -> {
                boolean savedOwned = plugin.getDatabaseManager().savePlayerTag(entry);
                boolean savedEquipped = plugin.getDatabaseManager().saveCosmetic(entry);
                return savedOwned && savedEquipped;
            });
        }

        return enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().saveCosmetic(entry))
                .thenApply(success -> {
                    if (success) {
                        // Update in-memory cache
                        activeCosmetics.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>()).put(entry.type(), entry);

                        // If player is online, apply on main thread
                        Player player = Bukkit.getPlayer(uuid);
                        if (player != null && player.isOnline()) {
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                if (entry.type() == CosmeticType.PLAYER_GLOW) {
                                    applyPlayerGlow(player, entry.color());
                                }
                            });
                        }
                    }
                    return success;
                });
    }

    public CompletableFuture<Boolean> removeCosmetic(UUID uuid, CosmeticType type) {
        Map<CosmeticType, CosmeticEntry> map = activeCosmetics.get(uuid);
        if (map != null) {
            map.remove(type);
        }
        if (type == CosmeticType.TAG) {
            Map<String, CosmeticEntry> tagMap = ownedTags.get(uuid);
            if (tagMap != null) {
                tagMap.clear();
            }
            return enqueueCosmeticDbWrite(uuid, () -> {
                boolean deletedTags = plugin.getDatabaseManager().deleteAllPlayerTags(uuid);
                boolean deletedActive = plugin.getDatabaseManager().deleteCosmetic(uuid, CosmeticType.TAG);
                return deletedTags || deletedActive;
            });
        }

        return enqueueCosmeticDbWrite(uuid, () -> plugin.getDatabaseManager().deleteCosmetic(uuid, type))
                .thenApply(success -> {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null && player.isOnline()) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (type == CosmeticType.PLAYER_GLOW) {
                                removePlayerGlow(player);
                            }
                        });
                    }
                    return success;
                });
    }

    private CompletableFuture<Boolean> enqueueCosmeticDbWrite(UUID uuid, Supplier<Boolean> dbWrite) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        pendingCosmeticWrites.compute(uuid, (id, prev) -> {
            CompletableFuture<Void> base = (prev == null)
                    ? CompletableFuture.completedFuture(null)
                    : prev.exceptionally(ex -> null);
            return base.thenRunAsync(() -> {
                try {
                    result.complete(Boolean.TRUE.equals(dbWrite.get()));
                } catch (Throwable t) {
                    plugin.getLogger().log(Level.SEVERE, "Failed async cosmetic DB operation for " + uuid, t);
                    result.complete(false);
                }
            });
        });
        return result;
    }

    public boolean isChatColorEnabled() {
        return chatColorEnabled;
    }

    public boolean isPlayerGlowEnabled() {
        return playerGlowEnabled;
    }

    public String getDefaultChatColor() {
        return defaultChatColor;
    }
}

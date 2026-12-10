package fun.endcore.escoins.cosmetics;

import fun.endcore.escoins.ESCoins;
import fun.endcore.escoins.database.PlayerData;
import fun.endcore.escoins.util.DurationParser;
import fun.endcore.escoins.util.MessageManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Handles administrative grant and remove command flows for:
 * - glow
 * - chatcolor
 *
 * Syntax: /escore give <player> <feature> <value> <duration>
 * Subcommand aliases supported for backwards compatibility.
 */
public class CosmeticCommandHandler {
    private final ESCoins plugin;

    public CosmeticCommandHandler(ESCoins plugin) {
        this.plugin = plugin;
    }

    public boolean hasPermission(CommandSender sender) {
        return sender.hasPermission("escore.cosmetics.admin") ||
               sender.hasPermission("escoins.admin") ||
               sender.isOp();
    }

    /**
     * Handles /escore give <player> <feature> <value> <duration>
     */
    public boolean handleGive(CommandSender sender, String[] args, CosmeticType fallbackType) {
        MessageManager mm = plugin.getMessageManager();

        if (!hasPermission(sender)) {
            mm.sendMessage(sender, "no-permission", "{PREFIX}&cYou do not have permission to execute this command.");
            return true;
        }

        // Check argument progress and guide administrator at every step
        if (args.length < 2) {
            mm.sendMessage(sender, "escore.give.usage",
                    "{PREFIX}&cUsage: /escore give <player> <feature> <value> <duration>\n&7Next argument: &e<player> &7(Online or offline player name)");
            return true;
        }

        String targetName = args[1];

        // If shorthand command like /cc give <player> ... or /tag give <player> ... where feature is omitted
        String feature;
        int valueIndex;
        int durationTypeIndex;
        int durationValueIndex;

        if (fallbackType != null && args.length >= 3 && !isFeatureKeyword(args[2])) {
            feature = switch (fallbackType) {
                case CHAT_COLOR -> "chatcolor";
                case PLAYER_GLOW -> "glow";
                case TAG -> "tag";
            };
            valueIndex = 2;
            durationTypeIndex = 3;
            durationValueIndex = 4;
        } else {
            if (args.length < 3) {
                mm.sendMessage(sender, "escore.give.hint-feature",
                        "{PREFIX}&cUsage: /escore give " + targetName + " <feature> <value> <duration>\n&7Next argument: &e<feature> &7(Options: &aglow&7, &achatcolor&7, &atag&7)");
                return true;
            }
            feature = normalizeFeature(args[2]);
            valueIndex = 3;
            durationTypeIndex = 4;
            durationValueIndex = 5;
        }

        if (feature == null) {
            mm.sendMessage(sender, "escore.give.invalid-feature",
                    "{PREFIX}&cInvalid feature '&e{FEATURE}&c'. Valid features: &aglow&c, &achatcolor&c, &atag&c.",
                    "{FEATURE}", args[2]);
            return true;
        }

        // Validate value presence
        if (args.length <= valueIndex) {
            sendValueHint(sender, targetName, feature);
            return true;
        }

        String rawValue = args[valueIndex];

        // Validate value against feature options
        if (feature.equals("glow")) {
            CosmeticManager cm = plugin.getCosmeticManager();
            if (cm == null || !cm.isValidColor(CosmeticType.PLAYER_GLOW, rawValue)) {
                String available = cm != null ? String.join(", ", cm.getAvailableGlowColors()) : "None";
                mm.sendMessage(sender, "cosmetics.invalid-color",
                        "{PREFIX}&cInvalid glow color '&e{COLOR}&c'. Available: &7{COLORS}",
                        "{COLOR}", rawValue.toLowerCase(),
                        "{COLORS}", available);
                return true;
            }
        } else if (feature.equals("chatcolor")) {
            CosmeticManager cm = plugin.getCosmeticManager();
            if (cm == null || !cm.isValidColor(CosmeticType.CHAT_COLOR, rawValue)) {
                String available = cm != null ? String.join(", ", cm.getAvailableChatColors().stream().map(CosmeticColor::name).toList()) : "None";
                mm.sendMessage(sender, "cosmetics.invalid-color",
                        "{PREFIX}&cInvalid chat color '&e{COLOR}&c'. Available: &7{COLORS}",
                        "{COLOR}", rawValue.toLowerCase(),
                        "{COLORS}", available);
                return true;
            }
        } else if (feature.equals("tag")) {
            fun.endcore.escoins.tags.TagManager tm = plugin.getTagManager();
            if (tm == null || !tm.isValidTag(rawValue)) {
                String available = tm != null ? String.join(", ", tm.getAllTagIds()) : "None";
                mm.sendMessage(sender, "tags.invalid-tag",
                        "{PREFIX}&cInvalid tag '&e{TAG}&c'. Available: &7{TAGS}",
                        "{TAG}", rawValue.toLowerCase(),
                        "{TAGS}", available);
                return true;
            }
        }

        // Validate duration type presence
        if (args.length <= durationTypeIndex) {
            mm.sendMessage(sender, "escore.give.hint-duration-type",
                    "{PREFIX}&cUsage: /escore give " + targetName + " " + feature + " " + rawValue + " <duration>\n&7Next argument: &e<duration> &7(Options: &aperm &7or &atemp <duration>&7)");
            return true;
        }

        String durationTypeStr = args[durationTypeIndex].toLowerCase();
        OwnershipType ownership = OwnershipType.fromString(durationTypeStr);
        if (ownership == null) {
            mm.sendMessage(sender, "cosmetics.invalid-ownership",
                    "{PREFIX}&cInvalid duration type '&e{TYPE}&c'. Use &eperm &cor &etemp <duration>&c.",
                    "{TYPE}", durationTypeStr);
            return true;
        }

        long durationMillis = 0;
        Long expiresAt = null;
        if (ownership == OwnershipType.TEMPORARY) {
            if (args.length <= durationValueIndex) {
                mm.sendMessage(sender, "escore.give.hint-duration-value",
                        "{PREFIX}&cUsage: /escore give " + targetName + " " + feature + " " + rawValue + " temp <duration>\n&7Next argument: &e<duration> &7(Examples: &a1h&7, &a12h&7, &a1d&7, &a5d&7, &a7d&7, &a30d&7)");
                return true;
            }

            String durationStr = args[durationValueIndex];
            try {
                durationMillis = DurationParser.parseToMillis(durationStr);
                expiresAt = System.currentTimeMillis() + durationMillis;
            } catch (IllegalArgumentException e) {
                mm.sendMessage(sender, "cosmetics.invalid-duration",
                        "{PREFIX}&c{ERROR}",
                        "{ERROR}", e.getMessage());
                return true;
            }
        }

        final String finalFeature = feature;
        final String finalValue = rawValue.toLowerCase();
        final OwnershipType finalOwnership = ownership;
        final long finalDuration = durationMillis;
        final Long finalExpiresAt = expiresAt;
        final String finalDurationFormatted = ownership == OwnershipType.TEMPORARY ? DurationParser.formatRemaining(durationMillis) : "Permanent";

        if (plugin.isDebugCosmeticsEnabled()) {
            plugin.getLogger().info("[DEBUG Cosmetics] Parsed grant command: player=" + targetName +
                    ", feature=" + finalFeature + ", value=" + finalValue +
                    ", ownership=" + finalOwnership + ", duration=" + finalDurationFormatted);
        }

        // Resolve player asynchronously (supports online and offline players)
        resolvePlayerAsync(targetName).thenAccept(optPlayer -> {
            if (optPlayer.isEmpty()) {
                mm.sendMessage(sender, "player-not-found", "{PREFIX}&cPlayer &e{PLAYER} &cnot found.",
                        "{PLAYER}", targetName);
                return;
            }

            TargetProfile target = optPlayer.get();

            CosmeticType cosmeticType = switch (finalFeature) {
                case "glow" -> CosmeticType.PLAYER_GLOW;
                case "chatcolor" -> CosmeticType.CHAT_COLOR;
                case "tag" -> CosmeticType.TAG;
                default -> CosmeticType.TAG;
            };
            CosmeticManager cm = plugin.getCosmeticManager();
            CompletableFuture<Boolean> future;

            if (finalOwnership == OwnershipType.PERMANENT) {
                future = cm.givePermanentCosmetic(target.uuid(), cosmeticType, finalValue);
            } else {
                future = cm.giveTemporaryCosmetic(target.uuid(), cosmeticType, finalValue, finalDuration);
            }

            future.thenAccept(success -> {
                if (success) {
                    String featureLabel = cosmeticType.getDisplayName();
                    String valueDisplay = finalValue;
                    if (cosmeticType == CosmeticType.TAG && plugin.getTagManager() != null) {
                        fun.endcore.escoins.tags.TagDefinition td = plugin.getTagManager().getTag(finalValue);
                        if (td != null) {
                            valueDisplay = td.getFormatted();
                        }
                    }

                    if (finalOwnership == OwnershipType.PERMANENT) {
                        mm.sendMessage(sender, "cosmetics.given-perm",
                                "{PREFIX}&aGranted permanent &e{COLOR} {TYPE} &ato &e{PLAYER}&a.",
                                "{COLOR}", valueDisplay,
                                "{TYPE}", featureLabel,
                                "{PLAYER}", target.name());
                    } else {
                        mm.sendMessage(sender, "cosmetics.given-temp",
                                "{PREFIX}&aGranted temporary &e{COLOR} {TYPE} &ato &e{PLAYER} &afor &e{DURATION}&a.",
                                "{COLOR}", valueDisplay,
                                "{TYPE}", featureLabel,
                                "{PLAYER}", target.name(),
                                "{DURATION}", finalDurationFormatted);
                    }

                    Player online = Bukkit.getPlayer(target.uuid());
                    if (online != null && online.isOnline()) {
                        if (finalOwnership == OwnershipType.PERMANENT) {
                            mm.sendMessage(online, "cosmetics.received-perm",
                                    "{PREFIX}&aYou received permanent &e{COLOR} {TYPE}&a!",
                                    "{COLOR}", valueDisplay,
                                    "{TYPE}", featureLabel);
                        } else {
                            mm.sendMessage(online, "cosmetics.received-temp",
                                    "{PREFIX}&aYou received temporary &e{COLOR} {TYPE} &afor &e{DURATION}&a!",
                                    "{COLOR}", valueDisplay,
                                    "{TYPE}", featureLabel,
                                    "{DURATION}", finalDurationFormatted);
                        }
                        if (cosmeticType == CosmeticType.TAG && plugin.getTagGui() != null) {
                            Bukkit.getScheduler().runTask(plugin, () -> plugin.getTagGui().refreshIfOpen(online));
                        }
                    }
                } else {
                    mm.sendMessage(sender, "cosmetics.error", "{PREFIX}&cFailed to save cosmetic entitlement.");
                }
            });
        });

        return true;
    }

    private void sendValueHint(CommandSender sender, String player, String feature) {
        MessageManager mm = plugin.getMessageManager();
        if (feature.equals("glow")) {
            String available = plugin.getCosmeticManager() != null ? String.join(", ", plugin.getCosmeticManager().getAvailableGlowColors()) : "None";
            mm.sendMessage(sender, "escore.give.hint-glow",
                    "{PREFIX}&cUsage: /escore give " + player + " glow <color> <duration>\n&7Next argument: &e<color> &7(Available glow colors: &f" + available + "&7)");
        } else if (feature.equals("chatcolor")) {
            String available = plugin.getCosmeticManager() != null ? String.join(", ", plugin.getCosmeticManager().getAvailableChatColors().stream().map(CosmeticColor::name).toList()) : "None";
            mm.sendMessage(sender, "escore.give.hint-chatcolor",
                    "{PREFIX}&cUsage: /escore give " + player + " chatcolor <color> <duration>\n&7Next argument: &e<color> &7(Available chat colors: &f" + available + "&7)");
        } else if (feature.equals("tag")) {
            String available = plugin.getTagManager() != null ? String.join(", ", plugin.getTagManager().getAllTagIds()) : "None";
            mm.sendMessage(sender, "escore.give.hint-tag",
                    "{PREFIX}&cUsage: /escore give " + player + " tag <tag_id> <duration>\n&7Next argument: &e<tag_id> &7(Available tags: &f" + available + "&7)");
        }
    }

    /**
     * Handles /escore remove <player> <feature> [value]
     */
    public boolean handleRemove(CommandSender sender, String[] args, CosmeticType fallbackType) {
        MessageManager mm = plugin.getMessageManager();

        if (!hasPermission(sender)) {
            mm.sendMessage(sender, "no-permission", "{PREFIX}&cYou do not have permission to execute this command.");
            return true;
        }

        if (args.length < 2) {
            mm.sendMessage(sender, "cosmetics.usage-remove",
                    "{PREFIX}&cUsage: /escore remove <player> <glow|chatcolor|tag>");
            return true;
        }

        String targetName = args[1];
        String feature;
        String optionalValue = null;

        if (fallbackType != null && (args.length < 3 || !isFeatureKeyword(args[2]))) {
            feature = switch (fallbackType) {
                case CHAT_COLOR -> "chatcolor";
                case PLAYER_GLOW -> "glow";
                case TAG -> "tag";
            };
            if (args.length >= 3) {
                optionalValue = args[2];
            }
        } else {
            if (args.length < 3) {
                mm.sendMessage(sender, "cosmetics.usage-remove",
                        "{PREFIX}&cUsage: /escore remove " + targetName + " <glow|chatcolor|tag>");
                return true;
            }
            feature = normalizeFeature(args[2]);
            if (args.length >= 4) {
                optionalValue = args[3];
            }
        }

        if (feature == null) {
            mm.sendMessage(sender, "cosmetics.usage-remove",
                    "{PREFIX}&cUsage: /escore remove " + targetName + " <glow|chatcolor|tag>");
            return true;
        }

        final String finalFeature = feature;
        final String finalValue = optionalValue != null ? optionalValue.toLowerCase() : null;

        if (finalFeature.equals("tag") && finalValue != null) {
            fun.endcore.escoins.tags.TagManager tm = plugin.getTagManager();
            if (tm == null || !tm.isValidTag(finalValue)) {
                String available = tm != null ? String.join(", ", tm.getAllTagIds()) : "None";
                mm.sendMessage(sender, "tags.invalid-tag",
                        "{PREFIX}&cInvalid tag '&e{TAG}&c'. Available: &7{TAGS}",
                        "{TAG}", finalValue,
                        "{TAGS}", available);
                return true;
            }
        }

        resolvePlayerAsync(targetName).thenAccept(optPlayer -> {
            if (optPlayer.isEmpty()) {
                mm.sendMessage(sender, "player-not-found", "{PREFIX}&cPlayer &e{PLAYER} &cnot found.",
                        "{PLAYER}", targetName);
                return;
            }

            TargetProfile target = optPlayer.get();

            CosmeticType cosmeticType = switch (finalFeature) {
                case "glow" -> CosmeticType.PLAYER_GLOW;
                case "chatcolor" -> CosmeticType.CHAT_COLOR;
                case "tag" -> CosmeticType.TAG;
                default -> CosmeticType.TAG;
            };
            CosmeticManager cm = plugin.getCosmeticManager();

            if (cosmeticType == CosmeticType.TAG && finalValue != null) {
                cm.removePlayerTag(target.uuid(), finalValue).thenAccept(success -> {
                    String tagDisplay = finalValue;
                    if (plugin.getTagManager() != null) {
                        fun.endcore.escoins.tags.TagDefinition td = plugin.getTagManager().getTag(finalValue);
                        if (td != null) {
                            tagDisplay = td.getFormatted();
                        }
                    }
                    mm.sendMessage(sender, "tags.removed-specific",
                            "{PREFIX}&aRemoved &r{TAG} &atag from &e{PLAYER}&a.",
                            "{TAG}", tagDisplay,
                            "{PLAYER}", target.name());

                    Player online = Bukkit.getPlayer(target.uuid());
                    if (online != null && online.isOnline()) {
                        mm.sendMessage(online, "tags.target-removed-specific",
                                "{PREFIX}&cYour &r{TAG} &ctag has been removed.",
                                "{TAG}", tagDisplay);
                        if (plugin.getTagGui() != null) {
                            Bukkit.getScheduler().runTask(plugin, () -> plugin.getTagGui().refreshIfOpen(online));
                        }
                    }
                });
                return;
            }

            cm.removeCosmetic(target.uuid(), cosmeticType).thenAccept(success -> {
                mm.sendMessage(sender, "cosmetics.removed",
                        "{PREFIX}&aRemoved &e{TYPE} &afrom &e{PLAYER}&a.",
                        "{TYPE}", cosmeticType.getDisplayName(),
                        "{PLAYER}", target.name());

                Player online = Bukkit.getPlayer(target.uuid());
                if (online != null && online.isOnline()) {
                    mm.sendMessage(online, "cosmetics.target-removed",
                            "{PREFIX}&cYour &e{TYPE} &ccosmetic has been removed.",
                            "{TYPE}", cosmeticType.getDisplayName());
                    if (cosmeticType == CosmeticType.TAG && plugin.getTagGui() != null) {
                        Bukkit.getScheduler().runTask(plugin, () -> plugin.getTagGui().refreshIfOpen(online));
                    }
                }
            });
        });

        return true;
    }

    private boolean isFeatureKeyword(String str) {
        if (str == null) return false;
        String lower = str.toLowerCase().replace("-", "").replace("_", "");
        return lower.equals("glow") || lower.equals("playerglow") || lower.equals("pg") ||
               lower.equals("chatcolor") || lower.equals("color") || lower.equals("cc") ||
               lower.equals("tag") || lower.equals("tags") || lower.equals("playertag");
    }

    private String normalizeFeature(String str) {
        if (str == null) return null;
        String lower = str.toLowerCase().replace("-", "").replace("_", "");
        if (lower.equals("glow") || lower.equals("playerglow") || lower.equals("pg")) return "glow";
        if (lower.equals("chatcolor") || lower.equals("color") || lower.equals("cc")) return "chatcolor";
        if (lower.equals("tag") || lower.equals("tags") || lower.equals("playertag")) return "tag";
        return null;
    }

    /**
     * Resolves a player by username asynchronously across online players, database, and OfflinePlayer.
     */
    public CompletableFuture<Optional<TargetProfile>> resolvePlayerAsync(String username) {
        Player online = Bukkit.getPlayerExact(username);
        if (online != null) {
            return CompletableFuture.completedFuture(Optional.of(new TargetProfile(online.getUniqueId(), online.getName())));
        }

        return CompletableFuture.supplyAsync(() -> {
            Optional<PlayerData> optData = plugin.getDatabaseManager().loadPlayerByName(username);
            if (optData.isPresent()) {
                PlayerData pd = optData.get();
                return Optional.of(new TargetProfile(pd.uuid(), pd.username()));
            }

            OfflinePlayer off = Bukkit.getOfflinePlayer(username);
            if (off.getName() != null) {
                return Optional.of(new TargetProfile(off.getUniqueId(), off.getName()));
            }

            // Fallback for offline player
            if (off.getUniqueId() != null) {
                return Optional.of(new TargetProfile(off.getUniqueId(), username));
            }

            return Optional.empty();
        });
    }

    // ========================================================
    // Tab Completion Helpers
    // ========================================================

    public List<String> onTabComplete(CommandSender sender, String[] args, CosmeticType fixedType) {
        if (!hasPermission(sender)) {
            return List.of();
        }

        if (args.length == 1) {
            return List.of("give", "remove").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase()))
                    .toList();
        }

        String sub = args[0].toLowerCase();
        if (sub.equals("give")) {
            return completeGive(args, fixedType);
        } else if (sub.equals("remove") || sub.equals("take") || sub.equals("clear")) {
            return completeRemove(args, fixedType);
        }

        return List.of();
    }

    private List<String> completeGive(String[] args, CosmeticType fixedType) {
        // 1. /escore give <TAB> -> Online player names
        if (args.length == 2) {
            String current = args[1].toLowerCase();
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(n -> n.toLowerCase().startsWith(current))
                    .toList();
        }

        if (fixedType != null) {
            String featureName = switch (fixedType) {
                case CHAT_COLOR -> "chatcolor";
                case PLAYER_GLOW -> "glow";
                case TAG -> "tag";
            };
            if (args.length == 3) {
                List<String> list = new ArrayList<>();
                list.add(featureName);
                list.addAll(getColorsForFeature(featureName));
                return list.stream().filter(s -> s.startsWith(args[2].toLowerCase())).toList();
            }
            if (args[2].equalsIgnoreCase(featureName)) {
                if (args.length == 4) {
                    return getColorsForFeature(featureName).stream().filter(s -> s.startsWith(args[3].toLowerCase())).toList();
                }
                if (args.length == 5) {
                    return List.of("perm", "temp").stream().filter(s -> s.startsWith(args[4].toLowerCase())).toList();
                }
                if (args.length == 6 && args[4].equalsIgnoreCase("temp")) {
                    return List.of("1h", "2h", "1d", "5d", "7d", "30d").stream().filter(s -> s.startsWith(args[5].toLowerCase())).toList();
                }
            } else {
                if (args.length == 4) {
                    return List.of("perm", "temp").stream().filter(s -> s.startsWith(args[3].toLowerCase())).toList();
                }
                if (args.length == 5 && args[3].equalsIgnoreCase("temp")) {
                    return List.of("1h", "2h", "1d", "5d", "7d", "30d").stream().filter(s -> s.startsWith(args[4].toLowerCase())).toList();
                }
            }
            return List.of();
        }

        // Standard /escore give <player> ...
        // 2. /escore give <player> <TAB> -> glow, chatcolor, tag
        if (args.length == 3) {
            return List.of("glow", "chatcolor", "tag").stream()
                    .filter(s -> s.startsWith(args[2].toLowerCase()))
                    .toList();
        }

        String feature = normalizeFeature(args[2]);
        if (feature != null) {
            // 3. /escore give <player> <feature> <TAB> -> Values (colors or tags)
            if (args.length == 4) {
                String current = args[3].toLowerCase();
                return getColorsForFeature(feature).stream()
                        .filter(s -> s.toLowerCase().startsWith(current))
                        .toList();
            }

            // 4. /escore give <player> <feature> <value> <TAB> -> perm, temp
            if (args.length == 5) {
                return List.of("perm", "temp").stream()
                        .filter(s -> s.startsWith(args[4].toLowerCase()))
                        .toList();
            }

            // 5. /escore give <player> <feature> <value> temp <TAB> -> duration examples
            if (args.length == 6 && args[4].equalsIgnoreCase("temp")) {
                return List.of("1h", "2h", "1d", "5d", "7d", "30d").stream()
                        .filter(s -> s.startsWith(args[5].toLowerCase()))
                        .toList();
            }
        }

        return List.of();
    }

    private List<String> completeRemove(String[] args, CosmeticType fixedType) {
        if (args.length == 2) {
            String current = args[1].toLowerCase();
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(n -> n.toLowerCase().startsWith(current))
                    .toList();
        }
        if (args.length == 3) {
            if (fixedType != null) {
                String featureName = switch (fixedType) {
                    case CHAT_COLOR -> "chatcolor";
                    case PLAYER_GLOW -> "glow";
                    case TAG -> "tag";
                };
                if (fixedType == CosmeticType.TAG) {
                    List<String> list = new ArrayList<>();
                    list.add(featureName);
                    list.addAll(getColorsForFeature("tag"));
                    return list.stream().filter(s -> s.startsWith(args[2].toLowerCase())).toList();
                }
                return List.of(featureName).stream().filter(s -> s.startsWith(args[2].toLowerCase())).toList();
            }
            return List.of("glow", "chatcolor", "tag").stream()
                    .filter(s -> s.startsWith(args[2].toLowerCase()))
                    .toList();
        }
        if (args.length == 4) {
            String feature = fixedType == CosmeticType.TAG && args[2].equalsIgnoreCase("tag")
                    ? "tag"
                    : (fixedType == null ? normalizeFeature(args[2]) : null);
            if ("tag".equals(feature)) {
                return getColorsForFeature("tag").stream()
                        .filter(s -> s.toLowerCase().startsWith(args[3].toLowerCase()))
                        .toList();
            }
        }
        return List.of();
    }

    private List<String> getColorsForFeature(String feature) {
        if (feature.equals("glow")) {
            if (plugin.getCosmeticManager() == null) return List.of();
            return new ArrayList<>(plugin.getCosmeticManager().getAvailableGlowColors());
        } else if (feature.equals("chatcolor")) {
            if (plugin.getCosmeticManager() == null) return List.of();
            return plugin.getCosmeticManager().getAvailableChatColors().stream().map(CosmeticColor::name).toList();
        } else if (feature.equals("tag")) {
            if (plugin.getTagManager() == null) return List.of();
            return new ArrayList<>(plugin.getTagManager().getAllTagIds());
        }
        return List.of();
    }

    public record TargetProfile(UUID uuid, String name) {}
}

package fun.endcore.escoins.tags;

import fun.endcore.escoins.cosmetics.OwnershipType;

/**
 * Snapshot of a player's owned tag for display in the Tags GUI and ownership checks.
 */
public record OwnedTag(
        TagDefinition definition,
        OwnershipType ownershipType,
        Long expiresAt,
        boolean equipped
) {
    public boolean isPermanent() {
        return ownershipType == OwnershipType.PERMANENT || expiresAt == null;
    }

    public boolean isExpired() {
        if (isPermanent()) {
            return false;
        }
        return System.currentTimeMillis() >= expiresAt;
    }

    public long getRemainingMillis() {
        if (isPermanent()) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, expiresAt - System.currentTimeMillis());
    }
}

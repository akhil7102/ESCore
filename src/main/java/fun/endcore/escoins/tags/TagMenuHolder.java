package fun.endcore.escoins.tags;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Custom InventoryHolder identifying an open ESCore Tags GUI menu and storing its slot mappings.
 */
public class TagMenuHolder implements InventoryHolder {
    private final UUID ownerUuid;
    private int page;
    private int totalPages = 1;
    private final Map<Integer, String> slotTagIds = new HashMap<>();
    private int prevPageSlot = -1;
    private int nextPageSlot = -1;
    private Inventory inventory;

    public TagMenuHolder(UUID ownerUuid) {
        this.ownerUuid = ownerUuid;
    }

    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public int getTotalPages() {
        return totalPages;
    }

    public void setTotalPages(int totalPages) {
        this.totalPages = totalPages;
    }

    public void clearSlots() {
        slotTagIds.clear();
        prevPageSlot = -1;
        nextPageSlot = -1;
    }

    public void putTagSlot(int slot, String tagId) {
        slotTagIds.put(slot, tagId);
    }

    public String getTagAtSlot(int slot) {
        return slotTagIds.get(slot);
    }

    public int getPrevPageSlot() {
        return prevPageSlot;
    }

    public void setPrevPageSlot(int prevPageSlot) {
        this.prevPageSlot = prevPageSlot;
    }

    public int getNextPageSlot() {
        return nextPageSlot;
    }

    public void setNextPageSlot(int nextPageSlot) {
        this.nextPageSlot = nextPageSlot;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}

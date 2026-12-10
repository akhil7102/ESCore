package fun.endcore.escoins.listener;

import fun.endcore.escoins.ESCoins;
import fun.endcore.escoins.tags.TagMenuHolder;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/**
 * Handles inventory protection and click interactions for the interactive Tags GUI.
 */
public class TagGuiListener implements Listener {
    private final ESCoins plugin;

    public TagGuiListener(ESCoins plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory topInventory = event.getView().getTopInventory();
        if (!(topInventory.getHolder() instanceof TagMenuHolder holder)) {
            return;
        }

        // Cancel all click types (normal, shift-click, number keys, drop, double-click, etc.)
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        Inventory clicked = event.getClickedInventory();
        if (clicked == null || !clicked.equals(topInventory)) {
            return;
        }

        if (plugin.getTagGui() != null) {
            plugin.getTagGui().handleClick(player, holder, event.getRawSlot());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof TagMenuHolder) {
            event.setCancelled(true);
        }
    }
}

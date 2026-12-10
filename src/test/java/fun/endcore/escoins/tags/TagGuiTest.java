package fun.endcore.escoins.tags;

import fun.endcore.escoins.cosmetics.OwnershipType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TagGuiTest {

    @Test
    void testDynamicInventorySizes() {
        assertEquals(27, TagGui.calculateInventorySize(0));
        assertEquals(27, TagGui.calculateInventorySize(1));
        assertEquals(27, TagGui.calculateInventorySize(7));

        assertEquals(36, TagGui.calculateInventorySize(8));
        assertEquals(36, TagGui.calculateInventorySize(14));

        assertEquals(45, TagGui.calculateInventorySize(15));
        assertEquals(45, TagGui.calculateInventorySize(21));

        assertEquals(54, TagGui.calculateInventorySize(22));
        assertEquals(54, TagGui.calculateInventorySize(28));
    }

    @Test
    void testPaginationCalculation() {
        assertEquals(1, TagGui.calculateTotalPages(0));
        assertEquals(1, TagGui.calculateTotalPages(1));
        assertEquals(1, TagGui.calculateTotalPages(28));
        assertEquals(2, TagGui.calculateTotalPages(29));
        assertEquals(2, TagGui.calculateTotalPages(36));
        assertEquals(2, TagGui.calculateTotalPages(56));
        assertEquals(3, TagGui.calculateTotalPages(57));
    }

    @Test
    void testCenteredPaddedSlotPlacement() {
        // 1 item in 27-slot chest -> exact center slot 13
        assertEquals(List.of(13), TagGui.calculateItemSlots(1, 27));

        // 2 items in 27-slot chest -> symmetric slots 12 and 14
        assertEquals(List.of(12, 14), TagGui.calculateItemSlots(2, 27));

        // 3 items in 27-slot chest -> centered slots 12, 13, 14
        assertEquals(List.of(12, 13, 14), TagGui.calculateItemSlots(3, 27));

        // 7 items in 27-slot chest -> full inner row 10..16
        assertEquals(List.of(10, 11, 12, 13, 14, 15, 16), TagGui.calculateItemSlots(7, 27));

        // 8 items in 36-slot chest -> 7 in row 1 (10..16), 1 centered in row 2 (22)
        assertEquals(List.of(10, 11, 12, 13, 14, 15, 16, 22), TagGui.calculateItemSlots(8, 36));

        // Never places items on outer border rows or outer columns (0 or 8)
        List<Integer> fullPage = TagGui.calculateItemSlots(28, 54);
        assertEquals(28, fullPage.size());
        for (int slot : fullPage) {
            int row = slot / 9;
            int col = slot % 9;
            assertTrue(row >= 1 && row <= 4, "Slot row must be inner row: " + slot);
            assertTrue(col >= 1 && col <= 7, "Slot col must be inner col: " + slot);
        }
    }

    @Test
    void testOwnedTagStateAndExpiration() {
        TagDefinition def = new TagDefinition("pro", 3, "&8[&#FFD700&lPro&8]", "&7Unlocked from crates or shop", "tags.use.pro");

        OwnedTag perm = new OwnedTag(def, OwnershipType.PERMANENT, null, true);
        assertTrue(perm.isPermanent());
        assertFalse(perm.isExpired());
        assertTrue(perm.equipped());
        assertEquals(Long.MAX_VALUE, perm.getRemainingMillis());

        OwnedTag tempActive = new OwnedTag(def, OwnershipType.TEMPORARY, System.currentTimeMillis() + 60_000L, false);
        assertFalse(tempActive.isPermanent());
        assertFalse(tempActive.isExpired());
        assertFalse(tempActive.equipped());
        assertTrue(tempActive.getRemainingMillis() > 0L);

        OwnedTag tempExpired = new OwnedTag(def, OwnershipType.TEMPORARY, System.currentTimeMillis() - 1000L, false);
        assertFalse(tempExpired.isPermanent());
        assertTrue(tempExpired.isExpired());
        assertEquals(0L, tempExpired.getRemainingMillis());
    }
}

package net.tfminecraft.geminfusion.goldsmith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import net.kyori.adventure.text.Component;
import net.tfminecraft.geminfusion.InfusionMain;
import net.tfminecraft.geminfusion.Texts;
import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.tlibs.feedback.Arg;

public class GoldsmithInventoryManager {

	/** Marks the project menu, so clicks in it are recognised whatever its title says. */
	static final class Menu implements InventoryHolder {
		private final Inventory inventory = InfusionMain.plugin.getServer().createInventory(this, 27, Texts.title("menu.title"));

		@Override
		public Inventory getInventory() {
			return inventory;
		}
	}

	public static NamespacedKey projectKey() {
		return new NamespacedKey(InfusionMain.plugin, "gi_project");
	}

	public int openMenu(Player player) {
		Inventory inv = new Menu().getInventory();
		int slot = 0;
		for (JewelryProject project : JewelryProjectLoader.get().values()) {
			ItemStack icon = iconFromPath(project.getItem(), "project " + project.getId());
			if (icon == null) continue;
			if (slot >= inv.getSize()) break;
			inv.setItem(slot, decorate(icon, project));
			slot++;
		}
		if (slot == 0) {
			GoldsmithLog.warn("Goldsmithing project menu opened with zero valid project icons.");
		}
		fillEmpty(inv);
		player.openInventory(inv);
		return slot;
	}

	// Keep the existing legacy text representation, formatting, and exact-string comparisons.
	@SuppressWarnings("deprecation")
	private ItemStack decorate(ItemStack icon, JewelryProject project) {
		ItemMeta meta = icon.getItemMeta();
		meta.setDisplayName(project.getName());
		List<Component> lore = new ArrayList<>();
		if (project.requiresGem()) {
			lore.addAll(Texts.lore("menu.tier", Arg.text("tier", formatTierName(project.getTierId()))));
		}
		for (Map.Entry<String, Integer> e : project.getMaterialsByType().entrySet()) {
			lore.addAll(Texts.lore("menu.needs-material", Arg.text("amount", e.getValue()),
					Arg.trusted("material", GoldsmithMaterialTypeLoader.display(e.getKey()))));
		}
		if (project.requiresGem()) {
			lore.addAll(Texts.lore("menu.needs-gem"));
		} else {
			lore.addAll(Texts.lore("menu.needs-exact-work"));
		}
		meta.lore(lore);
		meta.getPersistentDataContainer().set(projectKey(), PersistentDataType.STRING, project.getId());
		icon.setItemMeta(meta);
		return icon;
	}

	private static String formatTierName(String tierId) {
		if (tierId == null || tierId.isBlank()) return "Greater";
		return tierId.substring(0, 1).toUpperCase() + tierId.substring(1).toLowerCase();
	}

	private ItemStack iconFromPath(String path, String label) {
		if (path == null || path.isBlank()) {
			GoldsmithLog.warn("Missing item path for " + label + ", skipping menu slot.");
			return null;
		}
		ItemStack stack = TLibs.getItemAPI().getCreator().getItemFromPath(path);
		if (stack == null || stack.getItemMeta() == null) {
			GoldsmithLog.warn("Could not build item for " + label + " (" + path + "), skipping menu slot.");
			return null;
		}
		if (path.toLowerCase().startsWith("ia.") && stack.getType() == Material.DIRT) {
			GoldsmithLog.warn("Could not resolve ItemsAdder item for " + label + " (" + path + "), skipping menu slot.");
			return null;
		}
		ItemStack copy = stack.clone();
		copy.setAmount(1);
		return copy;
	}

	// Keep the existing legacy text representation, formatting, and exact-string comparisons.
	@SuppressWarnings("deprecation")
	private void fillEmpty(Inventory inv) {
		ItemStack fill = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
		ItemMeta meta = fill.getItemMeta();
		meta.setDisplayName("§8 ");
		fill.setItemMeta(meta);
		for (int i = 0; i < inv.getSize(); i++) {
			if (inv.getItem(i) == null) {
				inv.setItem(i, fill.clone());
			}
		}
	}
}

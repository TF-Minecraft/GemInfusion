package net.tfminecraft.geminfusion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import net.tfminecraft.geminfusion.goldsmith.GoldsmithStation;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithStationManager;
import net.tfminecraft.geminfusion.goldsmith.JewelryProject;
import net.tfminecraft.geminfusion.goldsmith.JewelryProjectLoader;
import net.tfminecraft.tlibs.feedback.Arg;

public class CommandManager implements CommandExecutor, TabCompleter {

	public String cmd1 = "geminfusion";
	private static final List<String> SUB_COMMANDS = Arrays.asList("reload", "select");

	@Override
	public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
		if (!cmd.getName().equalsIgnoreCase(cmd1)) return false;

		if (args.length == 0) {
			sendHelp(sender);
			return true;
		}

		if (args[0].equalsIgnoreCase("reload")) {
			if (!Permissions.requireAdmin(sender)) return true;
			if (sender instanceof Player p) {
				InfusionMain.plugin.reloadConfigPCommand(p);
			} else {
				InfusionMain.plugin.reloadConfigCommand();
			}
			return true;
		}

		if (args[0].equalsIgnoreCase("select")) {
			if (!Permissions.requireAdmin(sender)) return true;
			if (!(sender instanceof Player p)) {
				Texts.send(sender, "command.players-only");
				return true;
			}
			if (!Permissions.requireUseGoldsmith(p)) return true;
			if (args.length < 2) {
				Texts.send(p, "command.select-usage");
				return true;
			}
			handleSelect(p, args[1]);
			return true;
		}

		sendHelp(sender);
		return true;
	}

	private static void sendHelp(CommandSender sender) {
		Texts.send(sender, "command.help-reload");
		Texts.send(sender, "command.help-select");
	}

	private void handleSelect(Player p, String projectId) {
		JewelryProject project = JewelryProjectLoader.getByString(projectId);
		if (project == null) {
			Texts.send(p, "command.unknown-project", Arg.text("project", projectId));
			return;
		}

		Block target = p.getTargetBlockExact(6);
		GoldsmithStationManager stations = InfusionMain.plugin.getGoldsmithStations();
		if (target == null || !stations.isGoldsmithStation(target)) {
			Texts.send(p, "command.no-bench-in-sight");
			return;
		}

		GoldsmithStation station = stations.getOrCreate(target.getLocation());
		if (station.hasProject()) {
			Texts.send(p, "goldsmithing.bench-has-project");
			return;
		}

		station.setProject(project);
		stations.markDirty();
		Texts.send(p, "goldsmithing.selected", Arg.trusted("project", project.getName()));
		p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.8f, 2f);
	}

	@Override
	public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
		if (!cmd.getName().equalsIgnoreCase(cmd1)) return null;
		if (!Permissions.isAdmin(sender)) return List.of();

		if (args.length == 1) {
			String prefix = args[0].toLowerCase(Locale.ROOT);
			List<String> out = new ArrayList<>();
			for (String s : SUB_COMMANDS) {
				if (s.equals("select") && !(sender instanceof Player)) continue;
				if (s.startsWith(prefix)) out.add(s);
			}
			return out;
		}

		if (args.length == 2 && args[0].equalsIgnoreCase("select")) {
			if (!(sender instanceof Player)) return List.of();
			String prefix = args[1].toLowerCase(Locale.ROOT);
			List<String> out = new ArrayList<>();
			for (String id : JewelryProjectLoader.get().keySet()) {
				if (id.toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(id);
				if (out.size() >= 40) break;
			}
			return out;
		}

		return new ArrayList<>();
	}
}

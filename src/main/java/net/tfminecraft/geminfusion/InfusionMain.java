package net.tfminecraft.geminfusion;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import net.tfminecraft.geminfusion.goldsmith.GoldsmithConfigLoader;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithHitLoader;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithHitTypeLoader;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithLog;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithMaterialLoader;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithMaterialTypeLoader;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithStationManager;
import net.tfminecraft.geminfusion.goldsmith.JewelryProjectLoader;
import net.tfminecraft.geminfusion.goldsmith.ProjectTierLoader;
import net.tfminecraft.geminfusion.goldsmith.QualityLoader;
import net.tfminecraft.tlibs.feedback.Arg;

public class InfusionMain extends JavaPlugin {
	public static InfusionMain plugin;
	public FileConfiguration config = getConfig();

	private final ConfigLoader loader = new ConfigLoader();
	private final InfusionEvents events = new InfusionEvents();
	private final CommandManager commands = new CommandManager();
	private final GoldsmithStationManager goldsmithStations = new GoldsmithStationManager();
	private final GoldsmithConfigLoader goldsmithConfig = new GoldsmithConfigLoader();
	private final GoldsmithHitTypeLoader goldsmithHitTypes = new GoldsmithHitTypeLoader();
	private final GoldsmithHitLoader goldsmithHits = new GoldsmithHitLoader();
	private final GoldsmithMaterialLoader goldsmithMaterials = new GoldsmithMaterialLoader();
	private final GoldsmithMaterialTypeLoader goldsmithMaterialTypes = new GoldsmithMaterialTypeLoader();
	private final ProjectTierLoader projectTiers = new ProjectTierLoader();
	private final QualityLoader qualities = new QualityLoader();
	private final JewelryProjectLoader jewelryProjects = new JewelryProjectLoader();
	private boolean benchesLoaded;

	@Override
	public void onEnable() {
		plugin = this;
		benchesLoaded = false;

		Texts.load(this);
		saveDefaultConfig();
		createGoldsmithFiles();
		reloadConfig();
		config = getConfig();
		loader.loadConfig(config);
		loadGoldsmithConfigs();
		events.loadPersisted();

		getServer().getPluginManager().registerEvents(events, this);
		getServer().getPluginManager().registerEvents(goldsmithStations, this);
		if (Bukkit.getPluginManager().getPlugin("TLibs") != null) {
			getServer().getPluginManager().registerEvents(new GemSocketRebuildListener(), this);
			getServer().getPluginManager().registerEvents(new GemUnsocketSnapshotListener(), this);
		}
		getCommand(commands.cmd1).setExecutor(commands);
		getCommand(commands.cmd1).setTabCompleter(commands);
		goldsmithStations.loadPersisted();
		benchesLoaded = true;
		getServer().getScheduler().runTaskTimer(this, () -> {
			events.flush();
			goldsmithStations.flush(false);
		}, 20L * 60, 20L * 60);
		GoldsmithLog.info("Loaded " + JewelryProjectLoader.get().size() + " goldsmithing projects");
	}

	@Override
	public void onDisable() {
		events.shutdown();
		// Saving deletes the files of benches it does not know, so a failed start must not save.
		if (benchesLoaded) goldsmithStations.flush(true);
	}

	public GoldsmithStationManager getGoldsmithStations() {
		return goldsmithStations;
	}

	public void reloadConfigCommand() {
		// The benches are read back from disk below, so an unsaved one would lose its newest work.
		if (!goldsmithStations.flush(true)) {
			throw new IllegalStateException("Reload stopped: the goldsmith stations could not be saved");
		}
		Texts.reload();
		reloadConfig();
		config = getConfig();
		loader.loadConfig(config);
		// A reload that fails keeps the benches in memory, and puts back the hits and materials their counts belong to.
		List<Runnable> previous = List.of(remember(GoldsmithHitTypeLoader.get()), remember(GoldsmithHitLoader.get()),
				remember(GoldsmithMaterialTypeLoader.get()), remember(GoldsmithMaterialLoader.get()),
				remember(ProjectTierLoader.get()), remember(QualityLoader.get()), remember(JewelryProjectLoader.get()));
		try {
			loadGoldsmithConfigs();
			goldsmithStations.loadPersisted();
		} catch (RuntimeException failed) {
			previous.forEach(Runnable::run);
			throw failed;
		}
	}

	/** Returns what puts the current entries back. */
	private static <V> Runnable remember(Map<String, V> registry) {
		Map<String, V> entries = new LinkedHashMap<>(registry);
		return () -> {
			registry.clear();
			registry.putAll(entries);
		};
	}

	public void reloadConfigPCommand(Player p) {
		Texts.send(p, "reload.started");
		reloadConfigCommand();
		Texts.send(p, "reload.done");
		Texts.send(p, "reload.projects", Arg.text("count", JewelryProjectLoader.get().size()));
		List<String> problems = Texts.problems();
		if (problems.isEmpty()) return;
		Texts.send(p, "reload.problems", Arg.text("count", problems.size()));
		for (String problem : problems) Texts.send(p, "reload.problem", Arg.text("problem", problem));
	}

	private void loadGoldsmithConfigs() {
		File folder = new File(getDataFolder(), "goldsmithing");
		goldsmithHitTypes.load(new File(folder, "hit-types.yml"));
		goldsmithHits.load(new File(folder, "hits.yml"));
		goldsmithMaterialTypes.load(new File(folder, "material-types.yml"));
		goldsmithMaterials.load(new File(folder, "materials.yml"));
		projectTiers.load(new File(folder, "tiers.yml"));
		qualities.load(new File(folder, "qualities.yml"));
		jewelryProjects.load(new File(folder, "projects.yml"));
		goldsmithConfig.load(new File(getDataFolder(), "goldsmithing.yml"));
	}

	private void createGoldsmithFiles() {
		String[] files = {
				"goldsmithing.yml",
				"goldsmithing/hit-types.yml",
				"goldsmithing/hits.yml",
				"goldsmithing/materials.yml",
				"goldsmithing/material-types.yml",
				"goldsmithing/tiers.yml",
				"goldsmithing/qualities.yml",
				"goldsmithing/projects.yml"
		};
		for (String s : files) {
			File out = new File(getDataFolder(), s);
			if (!out.exists()) {
				out.getParentFile().mkdirs();
				saveResource(s, false);
			}
		}
	}
}

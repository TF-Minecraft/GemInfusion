package net.tfminecraft.geminfusion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.*;
import net.tfminecraft.geminfusion.goldsmith.*;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.mockbukkit.mockbukkit.*;

class LifecycleCommandsTest {
  ServerMock server;
  InfusionMain previous;
  SentMessages sent;

  @BeforeEach
  void setup() {
    sent = SentMessages.record();
    server = MockBukkit.mock();
    previous = InfusionMain.plugin;
  }

  @AfterEach
  void cleanup() {
    sent.close();
    MockBukkit.unmock();
    InfusionMain.plugin = previous;
    JewelryProjectLoader.get().clear();
  }

  @Test
  void pluginLoadsResourcesRegistersCommandAutosavesReloadsAndFlushesOnDisable() throws Exception {
    MockBukkit.createMockPlugin("TLibs");
    MockBukkit.createMockPlugin("MMOItems");
    MockBukkit.createMockPlugin("MythicLib");
    try (var stations = mockConstruction(GoldsmithStationManager.class,
            (made, context) -> when(made.flush(anyBoolean())).thenReturn(true));
        var log = mockStatic(GoldsmithLog.class)) {
      InfusionMain plugin = MockBukkit.load(InfusionMain.class);
      assertSame(plugin, InfusionMain.plugin);
      assertSame(stations.constructed().getFirst(), plugin.getGoldsmithStations());
      assertNotNull(plugin.getCommand("geminfusion").getExecutor());
      assertNotNull(plugin.getCommand("geminfusion").getTabCompleter());
      assertTrue(new java.io.File(plugin.getDataFolder(), "goldsmithing/projects.yml").exists());
      verify(plugin.getGoldsmithStations()).loadPersisted();
      // A first start leaves an empty file for the server's changes and the shipped texts beside it.
      java.nio.file.Path live = plugin.getDataFolder().toPath().resolve("messages.yml");
      assertTrue(java.nio.file.Files.readAllLines(live).stream().allMatch(line -> line.startsWith("#")));
      assertTrue(
          java.nio.file.Files.readString(live.resolveSibling("messages-default.yml"))
              .contains("Its glow returns."));
      server.getScheduler().performTicks(1200);
      verify(plugin.getGoldsmithStations()).flush(false);
      Player admin = server.addPlayer();
      java.nio.file.Files.writeString(live, "reload: {done: 'All set'}\n");
      plugin.reloadConfigPCommand(admin);
      sent.assertSent(admin, MessageType.STAFF, "Reloading plugin...");
      sent.assertSent(admin, MessageType.STAFF, "All set");
      sent.assertSent(
          admin, MessageType.STAFF, "Goldsmithing projects: " + JewelryProjectLoader.get().size());
      assertEquals(3, sent.all().size());
      verify(plugin.getGoldsmithStations(), times(2)).loadPersisted();
      // A mistake in the file is told to whoever reloads.
      java.nio.file.Files.writeString(live, "reload: {done: {type: nonsense}}\n");
      plugin.reloadConfigPCommand(admin);
      sent.assertSent(admin, MessageType.STAFF, "messages.yml has 1 problem(s):");
      sent.assertSent(admin, MessageType.STAFF, "reload.done: there is no type 'nonsense'");
      java.nio.file.Files.writeString(live, "");
      try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
        var plugins = mock(org.bukkit.plugin.PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        plugin.onEnable();
      }
      plugin.onDisable();
      verify(plugin.getGoldsmithStations(), atLeast(2)).flush(true);
    }
  }

  @Test
  void unfinishedInfusionSurvivesPluginRestart() throws Exception {
    MockBukkit.createMockPlugin("TLibs");
    MockBukkit.createMockPlugin("MMOItems");
    MockBukkit.createMockPlugin("MythicLib");
    InfusionMain plugin = MockBukkit.load(InfusionMain.class);
    var field = InfusionMain.class.getDeclaredField("events");
    field.setAccessible(true);
    InfusionEvents events = (InfusionEvents) field.get(plugin);
    InfusionBlock station = new InfusionBlock();
    Location location = server.addSimpleWorld("world").getBlockAt(1, 2, 3).getLocation();
    station.setLocation(location);
    station.setParticleLocation(location.clone().add(.5, 1, .5));
    station.setInfustionHits(0);
    for (int i = 0; i < 10; i++) station.addGem(ConfigLoader.loadedGems.get(i % 4));
    List<String> expected = station.getCurrentItems().stream().map(Gemstone::getId).toList();
    events.currentStations.add(station);
    plugin.onDisable();
    events.currentStations.clear();
    plugin.onEnable();
    assertEquals(1, events.currentStations.size(), "Restart must restore deposited gems");
    InfusionBlock restored = events.currentStations.getFirst();
    assertEquals(location, restored.getLocation());
    assertEquals(0, restored.getInfusionHits());
    assertEquals(expected, restored.getCurrentItems().stream().map(Gemstone::getId).toList());
  }

  @Test
  void failedStartOrReloadKeepsSavedBenches() throws Exception {
    MockBukkit.createMockPlugin("TLibs");
    MockBukkit.createMockPlugin("MMOItems");
    MockBukkit.createMockPlugin("MythicLib");
    InfusionMain plugin = MockBukkit.load(InfusionMain.class);
    GoldsmithStation station = new GoldsmithStation(server.addSimpleWorld("world").getBlockAt(4, 5, 6).getLocation());
    plugin.getGoldsmithStations().put(station);
    try (var texts = mockStatic(Texts.class)) {
      texts.when(Texts::reload).thenThrow(new IllegalStateException("broken"));
      assertThrows(IllegalStateException.class, plugin::reloadConfigCommand);
    }
    try (var store = mockStatic(GoldsmithStationStore.class)) {
      store.when(() -> GoldsmithStationStore.saveAll(any())).thenReturn(false);
      assertThrows(IllegalStateException.class, plugin::reloadConfigCommand);
      store.verify(GoldsmithStationStore::loadAll, never());
    }
    // One entry that is no section stops the reload halfway: the old objects come back, so counts keep their keys.
    var hits = Map.copyOf(GoldsmithHitLoader.get());
    var materials = Map.copyOf(GoldsmithMaterialLoader.get());
    assertFalse(hits.isEmpty() || materials.isEmpty());
    java.nio.file.Path config = plugin.getDataFolder().toPath().resolve("goldsmithing/materials.yml");
    String shipped = java.nio.file.Files.readString(config);
    java.nio.file.Files.writeString(config, shipped + "\nbroken: text\n");
    assertThrows(RuntimeException.class, plugin::reloadConfigCommand);
    java.nio.file.Files.writeString(config, shipped);
    assertEquals(hits, GoldsmithHitLoader.get());
    assertEquals(materials, GoldsmithMaterialLoader.get());
    assertTrue(plugin.getGoldsmithStations().getStations().contains(station), "A failed reload keeps the benches");
    plugin.onDisable();
    java.nio.file.Path bench = GoldsmithStationStore.folder().toPath().resolve("world_1_2_3.json");
    java.nio.file.Files.createDirectories(bench.getParent());
    java.nio.file.Files.writeString(bench, "{}");
    try (var texts = mockStatic(Texts.class)) {
      texts.when(() -> Texts.load(plugin)).thenThrow(new NoClassDefFoundError("PluginMessages"));
      assertThrows(NoClassDefFoundError.class, plugin::onEnable);
    }
    plugin.onDisable();
    assertTrue(java.nio.file.Files.exists(bench));
  }

  @Test
  void commandsCoverUsageReloadPermissionsAndProjectSelection() {
    CommandManager commands = new CommandManager();
    Command command = mock(Command.class);
    when(command.getName()).thenReturn("other");
    Player player = mock(Player.class);
    CommandSender console = mock(CommandSender.class);
    InfusionMain.plugin = mock(InfusionMain.class);
    assertFalse(commands.onCommand(player, command, "x", new String[0]));
    when(command.getName()).thenReturn("geminfusion");
    assertTrue(commands.onCommand(console, command, "x", new String[0]));
    sent.assertSent(console, MessageType.USAGE, "/geminfusion reload");
    sent.assertSent(console, MessageType.USAGE, "/geminfusion select <projectId>");
    commands.onCommand(console, command, "x", new String[] {"unknown"});
    commands.onCommand(console, command, "x", new String[] {"reload"});
    verify(InfusionMain.plugin, never()).reloadConfigCommand();
    when(console.hasPermission(Permissions.ADMIN)).thenReturn(true);
    commands.onCommand(console, command, "x", new String[] {"reload"});
    verify(InfusionMain.plugin).reloadConfigCommand();
    when(player.hasPermission(Permissions.ADMIN)).thenReturn(true);
    commands.onCommand(player, command, "x", new String[] {"reload"});
    verify(InfusionMain.plugin).reloadConfigPCommand(player);
    when(player.hasPermission(Permissions.ADMIN)).thenReturn(false);
    commands.onCommand(player, command, "x", new String[] {"select"});
    when(player.hasPermission(Permissions.ADMIN)).thenReturn(true);
    commands.onCommand(console, command, "x", new String[] {"select"});
    sent.assertSent(console, MessageType.ERROR, "Only players can select a project on a bench.");
    try (var perms = mockStatic(Permissions.class, CALLS_REAL_METHODS)) {
      perms.when(() -> Permissions.requireUseGoldsmith(player)).thenReturn(false);
      commands.onCommand(player, command, "x", new String[] {"select"});
    }
    commands.onCommand(player, command, "x", new String[] {"select"});
    sent.assertSent(player, MessageType.USAGE, "Usage: /geminfusion select <projectId>");
    commands.onCommand(player, command, "x", new String[] {"select", "missing"});
    sent.assertSent(player, MessageType.ERROR, "Unknown project missing.");
    JewelryProject project = mock(JewelryProject.class);
    when(project.getName()).thenReturn("Ring");
    JewelryProjectLoader.get().put("ring", project);
    GoldsmithStationManager stations = mock(GoldsmithStationManager.class);
    when(InfusionMain.plugin.getGoldsmithStations()).thenReturn(stations);
    commands.onCommand(player, command, "x", new String[] {"select", "ring"});
    sent.assertSent(player, MessageType.ERROR, "Look at a goldsmithing table within 6 blocks.");
    Block target = server.addSimpleWorld("world").getBlockAt(1, 2, 3);
    when(player.getTargetBlockExact(6)).thenReturn(target);
    commands.onCommand(player, command, "x", new String[] {"select", "ring"});
    when(stations.isGoldsmithStation(target)).thenReturn(true);
    GoldsmithStation station = new GoldsmithStation(target.getLocation());
    when(stations.getOrCreate(target.getLocation())).thenReturn(station);
    commands.onCommand(player, command, "x", new String[] {"select", "ring"});
    assertSame(project, station.getProject());
    verify(stations).markDirty();
    sent.assertSent(player, MessageType.SUCCESS, "Selected Ring as the current goldsmithing project.");
    commands.onCommand(player, command, "x", new String[] {"select", "ring"});
    sent.assertSent(
        player,
        MessageType.ERROR,
        "This bench already has a project. Shift + left-click with the branding tool to cancel it first.");
  }

  @Test
  void tabCompletionFiltersPrefixesPermissionsAndLimitsResults() {
    CommandManager commands = new CommandManager();
    Command command = mock(Command.class);
    CommandSender sender = mock(CommandSender.class);
    when(command.getName()).thenReturn("other");
    assertNull(commands.onTabComplete(sender, command, "x", new String[0]));
    when(command.getName()).thenReturn("geminfusion");
    assertTrue(commands.onTabComplete(sender, command, "x", new String[] {""}).isEmpty());
    assertTrue(commands.onTabComplete(sender, command, "x", new String[] {"RE"}).isEmpty());
    when(sender.hasPermission(Permissions.ADMIN)).thenReturn(true);
    assertEquals(
        List.of("reload"),
        commands.onTabComplete(sender, command, "x", new String[] {""}));
    assertEquals(
        List.of("reload"), commands.onTabComplete(sender, command, "x", new String[] {"RE"}));
    assertTrue(
        commands.onTabComplete(sender, command, "x", new String[] {"unknown", ""}).isEmpty());
    assertTrue(commands.onTabComplete(sender, command, "x", new String[0]).isEmpty());
    assertTrue(commands.onTabComplete(sender, command, "x", new String[] {"select", ""}).isEmpty());
    Player player = mock(Player.class);
    when(player.hasPermission(Permissions.ADMIN)).thenReturn(true);
    assertEquals(List.of("reload", "select"), commands.onTabComplete(player, command, "x", new String[] {""}));
    assertEquals(List.of("select"), commands.onTabComplete(player, command, "x", new String[] {"SE"}));
    JewelryProjectLoader.get().put("other", mock(JewelryProject.class));
    for (int i = 0; i < 45; i++)
      JewelryProjectLoader.get().put("ring" + i, mock(JewelryProject.class));
    assertEquals(
        40, commands.onTabComplete(player, command, "x", new String[] {"select", "RING"}).size());
    assertEquals(
        List.of("other"),
        commands.onTabComplete(player, command, "x", new String[] {"select", "o"}));
  }

  @Test
  void goldsmithPermissionsRespectAdminOptionalPermissionAndDenialMessages() {
    String previousPermission = GoldsmithCache.permission;
    Player player = mock(Player.class);
    try {
      assertFalse(Permissions.requireAdmin(player));
      sent.assertSent(player, MessageType.ERROR, "You do not have access to this command!");
      when(player.hasPermission(Permissions.ADMIN)).thenReturn(true);
      assertTrue(Permissions.requireAdmin(player));
      assertTrue(Permissions.canUseGoldsmith(player));
      when(player.hasPermission(Permissions.ADMIN)).thenReturn(false);
      GoldsmithCache.permission = null;
      assertTrue(Permissions.canUseGoldsmith(player));
      GoldsmithCache.permission = " ";
      assertTrue(Permissions.canUseGoldsmith(player));
      GoldsmithCache.permission = "goldsmith";
      assertFalse(Permissions.requireUseGoldsmith(player));
      sent.assertSent(
          player, MessageType.ERROR, "You are not skilled enough to practise goldsmithing.");
      when(player.hasPermission("goldsmith")).thenReturn(true);
      assertTrue(Permissions.requireUseGoldsmith(player));
    } finally {
      GoldsmithCache.permission = previousPermission;
    }
    new Permissions();
  }
}

package net.tfminecraft.geminfusion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.util.*;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithLog;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.*;

class InfusionStationStoreTest {
  @TempDir Path temp;
  ServerMock server;
  World world;
  InfusionMain previous;
  InfusionStationStore store;
  Gemstone onyx, pearl, sunstone, green;

  @BeforeEach
  void setup() {
    server = MockBukkit.mock();
    world = server.addSimpleWorld("world");
    previous = InfusionMain.plugin;
    InfusionMain.plugin = mock(InfusionMain.class);
    when(InfusionMain.plugin.getDataFolder()).thenReturn(temp.toFile());
    when(InfusionMain.plugin.getLogger()).thenReturn(mock(java.util.logging.Logger.class));
    ConfigLoader.loadedGems.clear();
    onyx = gem("onyx");
    pearl = gem("pearl");
    sunstone = gem("sunstone");
    green = gem("malachite");
    store = new InfusionStationStore();
  }

  @AfterEach
  void cleanup() {
    MockBukkit.unmock();
    InfusionMain.plugin = previous;
    ConfigLoader.loadedGems.clear();
  }

  Gemstone gem(String id) {
    Gemstone gem = new Gemstone();
    gem.setId(id);
    ConfigLoader.loadedGems.add(gem);
    return gem;
  }

  InfusionBlock station(int hits) {
    InfusionBlock station = new InfusionBlock();
    station.setLocation(new Location(world, -1, 64, 3));
    station.setParticleLocation(new Location(world, -.5, 65, 3.5));
    station.setInfustionHits(hits);
    station.setCurrentGems(new ArrayList<>(List.of(onyx, onyx, onyx, pearl, pearl, pearl, pearl, sunstone, green, green)));
    return station;
  }

  @Test
  void savesAndRestoresReportedMixedBatchAndProgressInSeparateWorlds() {
    assertTrue(store.loadAll().isEmpty());
    InfusionBlock original = station(3);
    InfusionBlock otherWorld = station(0);
    World second = server.addSimpleWorld("second");
    otherWorld.getLocation().setWorld(second);
    otherWorld.getParticleLocation().setWorld(second);
    assertTrue(store.save(original));
    assertTrue(store.save(otherWorld));
    // Recreate the configured definitions, as startup does.
    ConfigLoader.loadedGems.clear();
    for (String id : List.of("onyx", "pearl", "sunstone", "malachite")) gem(id);
    List<InfusionBlock> restored = new InfusionStationStore().loadAll();
    assertEquals(2, restored.size());
    InfusionBlock loaded = restored.stream().filter(s -> s.getLocation().getWorld().equals(world)).findFirst().orElseThrow();
    assertEquals(original.getLocation(), loaded.getLocation());
    assertEquals(original.getParticleLocation(), loaded.getParticleLocation());
    assertEquals(3, loaded.getInfusionHits());
    assertEquals(original.currentGems.stream().map(Gemstone::getId).toList(), loaded.currentGems.stream().map(Gemstone::getId).toList());
    assertSame(ConfigLoader.loadedGems.getFirst(), loaded.currentGems.getFirst());
    assertTrue(loaded.pendingDrops.isEmpty());
  }

  @Test
  void preservesRolledItemMetadataAndOnlyRemainingDropsAndDeletesFinishedSnapshots() {
    InfusionBlock completed = station(5);
    ItemStack item = new ItemStack(Material.EMERALD);
    var meta = item.getItemMeta();
    NamespacedKey key = new NamespacedKey("geminfusion", "test-roll");
    meta.getPersistentDataContainer().set(key, PersistentDataType.DOUBLE, 1.234);
    item.setItemMeta(meta);
    completed.pendingDrops.add(new InfusionBlock.Drop(item, "announcement"));
    completed.pendingDrops.add(new InfusionBlock.Drop(new ItemStack(Material.DIAMOND), ""));
    assertTrue(store.save(completed));
    InfusionBlock restored = new InfusionStationStore().loadAll().getFirst();
    assertEquals(completed.pendingDrops, restored.pendingDrops);
    assertEquals(1.234, restored.pendingDrops.getFirst().item().getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.DOUBLE));
    restored.pendingDrops.removeFirst();
    assertTrue(store.save(restored));
    assertEquals(List.of(new InfusionBlock.Drop(new ItemStack(Material.DIAMOND), "")), new InfusionStationStore().loadAll().getFirst().pendingDrops);
    restored.pendingDrops.clear();
    assertTrue(store.save(restored));
    assertTrue(new InfusionStationStore().loadAll().getFirst().pendingDrops.isEmpty());
    assertTrue(store.delete(restored));
    assertTrue(store.delete(restored));
    assertTrue(store.loadAll().isEmpty());
  }

  @Test
  void rejectedFilesRemainIntactAndBlockNewDepositsAtThatTable() throws Exception {
    InfusionBlock original = station(0);
    assertTrue(store.save(original));
    Path file = store.fileFor(original.getLocation());
    List<java.util.function.Consumer<YamlConfiguration>> invalid = List.of(
        y -> y.set("world", "missing"),
        y -> y.set("world", null),
        y -> y.set("x", 10),
        y -> y.set("hits", -1),
        y -> y.set("hits", 6),
        y -> y.set("gems", List.of("unknown")),
        y -> y.set("gems", List.of()),
        y -> y.set("gems", Collections.nCopies(11, "onyx")),
        y -> y.set("drops.0.announcement", "missing item"),
        y -> y.set("drops.0.item", new ItemStack(Material.EMERALD)),
        y -> {
          y.set("hits", 5);
          for (int i = 0; i < 11; i++) y.set("drops." + i + ".item", new ItemStack(Material.EMERALD));
        });
    String valid = Files.readString(file);
    try (var log = mockStatic(GoldsmithLog.class)) {
      for (var corrupt : invalid) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(valid);
        corrupt.accept(yaml);
        yaml.save(file.toFile());
        String rejected = Files.readString(file);
        InfusionStationStore reloaded = new InfusionStationStore();
        assertTrue(reloaded.loadAll().isEmpty());
        assertFalse(reloaded.save(original));
        assertEquals(rejected, Files.readString(file));
      }
      Files.writeString(file, "world: [");
      assertTrue(store.loadAll().isEmpty());
      assertFalse(store.save(original));
      assertEquals("world: [", Files.readString(file));
      Files.writeString(file, valid);
      assertEquals(1, store.loadAll().size());
      assertTrue(store.save(original));
    }
  }

  @Test
  void reportsIoFailuresWithoutReplacingLastGoodSnapshotOrLeakingTemporaryFiles() throws Exception {
    InfusionBlock original = station(0);
    assertTrue(store.save(original));
    Path file = store.fileFor(original.getLocation());
    String saved = Files.readString(file);
    var permissions = Files.getPosixFilePermissions(store.folder());
    try (var log = mockStatic(GoldsmithLog.class)) {
      try {
        Files.setPosixFilePermissions(store.folder(), Set.of());
        assertThrows(IllegalStateException.class, store::loadAll);
        assertFalse(store.save(original));
        assertFalse(store.delete(original));
      } finally {
        Files.setPosixFilePermissions(store.folder(), permissions);
      }
      assertEquals(saved, Files.readString(file));
      var readable = Files.getPosixFilePermissions(file);
      try {
        Files.setPosixFilePermissions(file, Set.of());
        assertTrue(store.loadAll().isEmpty());
      } finally {
        Files.setPosixFilePermissions(file, readable);
      }
      store.loadAll();
      Files.delete(file);
      Files.createDirectory(file);
      Files.writeString(file.resolve("occupied"), "keep");
      assertFalse(store.save(original));
      try (var paths = Files.list(store.folder())) {
        assertEquals(List.of(file), paths.toList());
      }
      Files.writeString(store.folder().resolve("ignored.tmp"), "ignored");
      assertTrue(store.loadAll().isEmpty());
    }
  }

  @Test
  void directorySyncFailureAfterRenameKeepsTheCommittedStateAccepted() throws Exception {
    InfusionBlock original = station(0);
    assertTrue(store.save(original));
    original.setInfustionHits(1);
    try (var channels = mockStatic(FileChannel.class, CALLS_REAL_METHODS);
        var log = mockStatic(GoldsmithLog.class)) {
      channels.when(() -> FileChannel.open(store.folder(), StandardOpenOption.READ))
          .thenThrow(new java.io.IOException("Directory sync failed"));
      assertTrue(store.save(original), "A committed deposit must still consume its held gem");
      assertEquals(1, new InfusionStationStore().loadAll().getFirst().getInfusionHits());
      log.verify(() -> GoldsmithLog.warn(contains("Directory sync failed")));
    }
  }

  @Test
  void flushWritesOnlyTablesThatDifferFromTheirLastSave() throws Exception {
    InfusionBlock table = station(2);
    Path file = store.fileFor(table.getLocation());
    assertTrue(store.saveIfChanged(table));
    // An old timestamp shows whether the file was rewritten.
    var old = java.nio.file.attribute.FileTime.fromMillis(0);
    Files.setLastModifiedTime(file, old);
    assertTrue(store.saveIfChanged(table));
    assertEquals(old, Files.getLastModifiedTime(file));
    assertTrue(store.save(table), "deposits, hits and drops always write");
    assertNotEquals(old, Files.getLastModifiedTime(file));

    table.setInfustionHits(3);
    assertTrue(store.saveIfChanged(table));
    assertEquals(3, new InfusionStationStore().loadAll().getFirst().getInfusionHits());
    table.setInfustionHits(5);
    ItemStack rolled = new ItemStack(Material.EMERALD);
    table.pendingDrops.add(new InfusionBlock.Drop(rolled, "a"));
    assertTrue(store.saveIfChanged(table));
    assertEquals(table.pendingDrops, new InfusionStationStore().loadAll().getFirst().pendingDrops);
  }

  @Test
  void flushRetriesASaveThatFailedOrWasNotFullySynced() throws Exception {
    InfusionBlock table = station(1);
    Path file = store.fileFor(table.getLocation());
    assertTrue(store.save(table));
    try (var channels = mockStatic(FileChannel.class, CALLS_REAL_METHODS);
        var log = mockStatic(GoldsmithLog.class)) {
      channels.when(() -> FileChannel.open(any(Path.class), eq(StandardOpenOption.WRITE)))
          .thenThrow(new java.io.IOException("Disk full"));
      table.setInfustionHits(2);
      assertFalse(store.saveIfChanged(table));
      // Back at the state saved first: the failure in between still makes the next flush write.
      table.setInfustionHits(1);
      assertFalse(store.saveIfChanged(table));
    }
    assertEquals(1, new InfusionStationStore().loadAll().getFirst().getInfusionHits());
    var old = java.nio.file.attribute.FileTime.fromMillis(0);
    Files.setLastModifiedTime(file, old);
    assertTrue(store.saveIfChanged(table));
    assertNotEquals(old, Files.getLastModifiedTime(file), "the failed save is written again");

    try (var channels = mockStatic(FileChannel.class, CALLS_REAL_METHODS);
        var log = mockStatic(GoldsmithLog.class)) {
      channels.when(() -> FileChannel.open(store.folder(), StandardOpenOption.READ))
          .thenThrow(new java.io.IOException("Directory sync failed"));
      table.setInfustionHits(2);
      assertTrue(store.save(table));
    }
    Files.setLastModifiedTime(file, old);
    assertTrue(store.saveIfChanged(table));
    assertNotEquals(old, Files.getLastModifiedTime(file), "a save without its directory sync is written again");
    assertEquals(2, new InfusionStationStore().loadAll().getFirst().getInfusionHits());
  }

  @Test
  void removedAndReloadedTablesDoNotMatchAnEarlierSave() throws Exception {
    InfusionBlock table = station(0);
    Path file = store.fileFor(table.getLocation());
    assertTrue(store.save(table));
    assertTrue(store.delete(table));
    assertTrue(store.saveIfChanged(station(0)), "a new table with the same gems at the same place");
    assertTrue(Files.exists(file));
    Files.delete(file);
    assertTrue(store.saveIfChanged(table));
    assertTrue(Files.exists(file), "a file removed by hand is written again");
    Files.writeString(file, "replaced by hand");
    assertTrue(store.saveIfChanged(table));
    InfusionBlock restored = store.loadAll().getFirst();
    var old = java.nio.file.attribute.FileTime.fromMillis(0);
    Files.setLastModifiedTime(file, old);
    assertTrue(store.saveIfChanged(restored));
    assertNotEquals(old, Files.getLastModifiedTime(file), "the first flush after loading writes");
    assertEquals(0, new InfusionStationStore().loadAll().getFirst().getInfusionHits());
  }
}

package net.tfminecraft.geminfusion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.regex.*;
import java.util.stream.Stream;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.tfminecraft.tlibs.feedback.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class TextsTest {
  static final Pattern KEY = Pattern.compile("\"([a-z-]+\\.(?!yml\")[a-z-]+)\"");
  static final Set<String> SETTINGS =
      Set.of("text", "subtitle", "type", "theme", "prefix", "channel", "sound");
  static final Set<String> TITLES = Set.of("result.made", "result.ruined");
  static final Set<String> ALWAYS =
      Set.of(
          "infusion.table-not-saved",
          "infusion.not-prepared",
          "infusion.progress-not-saved",
          "goldsmithing.not-created");

  @TempDir Path folder;
  final Player player = mock(Player.class);
  SentMessages sent;

  @BeforeEach
  void setup() throws IOException {
    load("");
    sent = SentMessages.record();
  }

  @AfterEach
  void cleanup() throws IOException {
    sent.close();
    load("");
  }

  void load(String live) throws IOException {
    Files.writeString(folder.resolve("messages.yml"), live);
    Plugin plugin = mock(Plugin.class);
    when(plugin.getName()).thenReturn("GemInfusion");
    when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
    when(plugin.getDataFolder()).thenReturn(folder.toFile());
    when(plugin.getResource(anyString()))
        .thenAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0)));
    Texts.load(plugin);
  }

  static YamlConfiguration shipped() {
    return YamlConfiguration.loadConfiguration(
        new InputStreamReader(
            TextsTest.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
  }

  static Set<String> keys() {
    YamlConfiguration yaml = shipped();
    Set<String> keys = new TreeSet<>();
    for (String group : yaml.getKeys(false))
      for (String key : yaml.getConfigurationSection(group).getKeys(false)) keys.add(group + "." + key);
    return keys;
  }

  static String all(String value) {
    YamlConfiguration merged = new YamlConfiguration();
    for (String key : keys()) merged.set(key, value);
    return merged.saveToString();
  }

  @Test
  void everyKeyInCodeExistsAndEveryKeyInTheFileIsUsed() throws IOException {
    Set<String> used = new TreeSet<>();
    try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
      for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
        String code = Files.readString(file);
        if (!code.contains("Texts.")) continue; // The others read config paths, which look the same.
        Matcher key = KEY.matcher(code);
        while (key.find()) if (!key.group(1).equals(Permissions.ADMIN)) used.add(key.group(1));
      }
    }
    assertEquals(keys(), used);
    YamlConfiguration yaml = shipped();
    for (String key : keys())
      assertEquals(!key.startsWith("menu."), yaml.isSet(key + ".type"), key + " type");
  }

  @Test
  void noTextIsNamedLikeASetting() {
    YamlConfiguration yaml = shipped();
    for (String key : yaml.getKeys(true)) {
      ConfigurationSection section = yaml.getConfigurationSection(key);
      if (section != null && !section.isSet("text"))
        assertTrue(Collections.disjoint(SETTINGS, section.getKeys(false)), key);
    }
  }

  @Test
  void channelsAndSoundsFollowTheTypeAndOnlyStaffTextsNameThePlugin() {
    YamlConfiguration yaml = shipped();
    for (String key : keys()) {
      Message message = Texts.get(key);
      MessageType type = message.type();
      boolean bar = type == MessageType.DENIED || type == MessageType.PROGRESS;
      Channel expected =
          TITLES.contains(key) ? Channel.TITLE : bar ? Channel.ACTION_BAR : Channel.CHAT;
      assertEquals(Set.of(expected), message.channels(), key);
      // No text had a sound of its own; the plugin plays them.
      if (type == MessageType.ERROR) assertEquals("none", yaml.getString(key + ".sound"), key);
      assertEquals(key.startsWith("reload."), type == MessageType.STAFF, key);
      assertFalse(message.plain().contains("GemInfusion"), key);
    }
    for (String key : ALWAYS) assertEquals(Set.of(Channel.CHAT), Texts.get(key).channels(), key);
  }

  @Test
  void refusalsAboveTheHotbarColourOnlyTheirKeyWords() {
    YamlConfiguration yaml = shipped();
    for (String key : keys()) {
      if (Texts.get(key).type() != MessageType.DENIED) continue;
      String text = yaml.getString(key + ".text");
      assertTrue(text.startsWith("<text>") && text.contains("<denied>") && !text.endsWith("."), key);
    }
  }

  @Test
  void blankTextsAreNotShownUnlessItemsAreAtStake() throws IOException {
    for (String blank : List.of("", " ")) {
      load(all(blank));
      sent.clear();
      for (String key : keys()) {
        Texts.send(player, key);
        assertEquals("", Texts.legacy(key), key);
        assertEquals(List.of(), Texts.lore(key), key);
      }
      sent.assertNothingSent();
      for (String key : ALWAYS) {
        Texts.sendAlways(player, key);
        sent.assertSent(player, MessageType.ERROR, shipped().getString(key + ".text"));
      }
    }
  }

  @Test
  void aServerCanRewordTheTextsAboutItems() throws IOException {
    load("goldsmithing: {not-created: 'Ask a helper.'}");
    Texts.sendAlways(player, "goldsmithing.not-created");
    sent.assertSent(player, MessageType.ERROR, "Ask a helper.");
  }

  @Test
  void aBrokenFileKeepsTheTextsItHadAndIsReported() throws IOException {
    load("goldsmithing: {cancelled: Stopped}");
    assertTrue(Texts.problems().isEmpty());
    Files.writeString(folder.resolve("messages.yml"), "goldsmithing: [\n");
    Texts.reload();
    assertFalse(Texts.problems().isEmpty());
    assertEquals("Stopped", Texts.get("goldsmithing.cancelled").plain());
  }

  @Test
  void namesKeepTheirColoursAndTypedTextStaysPlain() {
    String made = Texts.legacy("result.made", Arg.trusted("project", "§6Golden Key"));
    assertTrue(made.endsWith("§6Golden Key"), made);
    String unknown =
        Texts.legacy("command.unknown-project", Arg.text("project", "<red>§cring<click:run_command:x>"));
    assertTrue(unknown.contains("<red>ring<click:run_command:x>"), unknown);
  }

  @Test
  void theMenuTitleUsesTheDarkPalette() {
    assertEquals(
        "§x§6§b§4§a§1§2Goldsmithing",
        LegacyComponentSerializer.builder()
            .character('§')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build()
            .serialize(Texts.title("menu.title")));
  }
}

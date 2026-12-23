package net.tfminecraft.geminfusion;

import java.util.List;

import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.tfminecraft.geminfusion.goldsmith.GoldsmithLog;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;

/**
 * Every text GemInfusion shows, from {@code messages.yml}. The file gives each sent text its type, and with it the
 * colour and the place on screen. Until {@link #load} the copy in the jar is used.
 */
public final class Texts {

	private static final PluginMessages BUNDLED = PluginMessages.bundled(InfusionMain.class);
	private static PluginMessages messages = BUNDLED;

	private Texts() {}

	public static void load(Plugin plugin) {
		messages = PluginMessages.load(plugin);
	}

	/** Reads the server's file again. A file that cannot be read keeps the texts it had. */
	public static void reload() {
		messages.reload();
	}

	/** Everything wrong with the server's file, for staff. */
	public static List<String> problems() {
		return messages.problems();
	}

	public static Message get(String key, Arg... args) {
		return messages.get(key, MessageType.INFO, args);
	}

	/**
	 * Sends a text, unless it is empty or only spaces. Never throws: gems and gold change hands around these calls,
	 * and a message that fails must not leave that half done.
	 */
	public static void send(CommandSender to, String key, Arg... args) {
		send(to, key, false, args);
	}

	/** Sends a text about items that did not go through. A blank one in the server's file does not silence it. */
	public static void sendAlways(CommandSender to, String key) {
		send(to, key, true);
	}

	private static void send(CommandSender to, String key, boolean always, Arg... args) {
		try {
			Message message = get(key, args);
			if (always && message.plain().isBlank()) message = BUNDLED.get(key, MessageType.ERROR);
			if (!message.plain().isBlank()) message.send(to);
		} catch (RuntimeException failed) {
			GoldsmithLog.warn("Could not show message '" + key + "': " + failed);
		}
	}

	/** The text with section codes, or "" when it is blank. */
	public static String legacy(String key, Arg... args) {
		Message message = get(key, args);
		return message.plain().isBlank() ? "" : message.legacy();
	}

	/** The text as lore: no line at all when it is blank. */
	public static List<Component> lore(String key, Arg... args) {
		Message message = get(key, args);
		return message.plain().isBlank() ? List.of() : message.itemLines();
	}

	/** The text for a menu title, in the colours for light backgrounds. */
	public static Component title(String key) {
		return get(key).onLightBackground().component();
	}
}

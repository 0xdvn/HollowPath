package dev.hollowpath.config;

import dev.hollowpath.text.TextFormatter;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

public final class MessageConfig {

    private final Plugin plugin;
    private YamlConfiguration yaml;
    private String prefix;

    public MessageConfig(Plugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        this.yaml = YamlConfiguration.loadConfiguration(file);
        this.prefix = yaml.getString("prefix", "<green><bold>HOLLOWPATH</bold></green> <dark_gray>»</dark_gray> ");
    }

    public String raw(String path) {
        return yaml.getString(path, "<red>Missing message: " + path + "</red>");
    }

    public Component prefixed(String path, TagResolver... resolvers) {
        return TextFormatter.parse(prefix + raw(path), resolvers);
    }

    public Component component(String path, TagResolver... resolvers) {
        return TextFormatter.parse(raw(path), resolvers);
    }

    public Component guiComponent(String path, TagResolver... resolvers) {
        return TextFormatter.parseNoItalic(raw(path), resolvers);
    }

    public List<Component> guiLore(String path, TagResolver... resolvers) {
        List<String> lines = yaml.getStringList(path);
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(TextFormatter.parseNoItalic(line, resolvers));
        }
        return out;
    }

    public void send(Audience audience, String path, TagResolver... resolvers) {
        audience.sendMessage(prefixed(path, resolvers));
    }

    public void sendRaw(Audience audience, String path, TagResolver... resolvers) {
        audience.sendMessage(component(path, resolvers));
    }
}

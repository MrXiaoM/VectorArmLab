package top.mrxiaom.hologram.vector.armlab.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/** 加载并校验后一次性替换；玩家加入时只读取当前有效的皮肤来源。 */
public final class LabConfig {
    public enum SkinSource {
        SKINSRESTORER, MOJANG;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final Path file;
    private volatile SkinSource skinSource = SkinSource.SKINSRESTORER;

    public LabConfig(Path file) {
        this.file = file;
    }

    public SkinSource skinSource() {
        return skinSource;
    }

    public synchronized SkinSource reload() throws IOException, InvalidConfigurationException {
        // 静态 loadConfiguration 会吞掉 YAML 错误，不能用它做可回退的重载。
        var input = new YamlConfiguration();
        input.load(file.toFile());
        Object value = input.get("skin-source");
        SkinSource parsed = SkinSource.SKINSRESTORER;
        if (value != null) {
            if (value instanceof String name) {
                parsed = switch (name.strip().toLowerCase(Locale.ROOT)) {
                    case "skinsrestorer" -> SkinSource.SKINSRESTORER;
                    case "mojang" -> SkinSource.MOJANG;
                    default -> throw invalidSource();
                };
            } else {
                throw invalidSource();
            }
        }
        skinSource = parsed;
        return parsed;
    }

    private static InvalidConfigurationException invalidSource() {
        return new InvalidConfigurationException("skin-source 只接受 skinsrestorer 或 mojang");
    }
}

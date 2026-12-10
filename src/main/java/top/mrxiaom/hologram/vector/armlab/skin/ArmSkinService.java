package top.mrxiaom.hologram.vector.armlab.skin;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** 仅在后台调用。皮肤属性与 PNG 的下载彼此独立，同一张 PNG 可供多个来源复用。 */
public final class ArmSkinService {
    private static final int MAX_PROFILE_BYTES = 32 * 1024;
    private static final int MAX_PNG_BYTES = 128 * 1024;
    private static final int MOJANG_ATTEMPTS = 3;
    private static final long MOJANG_RETRY_DELAY_MS = 500;
    static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{32}|[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern TEXTURE_PATH = Pattern.compile("/texture/[0-9a-fA-F]{32,64}");

    @FunctionalInterface
    interface Fetcher {
        byte[] fetch(URI uri, int limit) throws IOException;
    }

    private record Texture(URI uri, boolean slim) { }

    private final Fetcher fetcher;
    private final Cache<String, Texture> profiles = new Cache<>(128, Duration.ofMinutes(1));
    private final Cache<URI, BufferedImage> images = new Cache<>(128, Duration.ofMinutes(30));

    public ArmSkinService() {
        this(ArmSkinService::fetch);
    }

    ArmSkinService(Fetcher fetcher) {
        this.fetcher = fetcher;
    }

    public ArmSkin fromMojang(UUID onlineId, String name) throws IOException {
        if (onlineId == null && (name == null || !NAME.matcher(name).matches())) {
            throw new IOException("名称不是有效的 Java 版玩家名，无法查询 Mojang 正版皮肤");
        }
        String key = onlineId == null ? name.toLowerCase(Locale.ROOT) : compact(onlineId);
        Texture texture = profiles.get(key);
        if (texture == null) {
            UUID id = onlineId;
            if (id == null) {
                URI nameEndpoint = URI.create("https://api.mojang.com/users/profiles/minecraft/" + name);
                String idText = string(json(fetchMojang(nameEndpoint, MAX_PROFILE_BYTES)).get("id"));
                id = parseUuid(idText);
                if (id == null) throw new IOException("Mojang 未返回有效的正版玩家 UUID");
            }
            URI profileEndpoint = URI.create("https://sessionserver.mojang.com/session/minecraft/profile/" + compact(id));
            JsonElement properties = json(fetchMojang(profileEndpoint, MAX_PROFILE_BYTES)).get("properties");
            if (properties != null && properties.isJsonArray()) {
                for (JsonElement entry : properties.getAsJsonArray()) {
                    if (entry.isJsonObject() && "textures".equals(string(entry.getAsJsonObject().get("name")))) {
                        texture = decodeTexture(string(entry.getAsJsonObject().get("value")));
                        break;
                    }
                }
            }
            if (texture == null) throw new IOException("Mojang 未返回皮肤属性");
            profiles.put(key, texture);
        }
        return sample(texture, this::fetchMojang);
    }

    public ArmSkin fromProperty(String value) throws IOException {
        return sample(decodeTexture(value), fetcher);
    }

    private byte[] fetchMojang(URI uri, int limit) throws IOException {
        // 每个网络步骤独立重试，PNG 超时不会重新查询玩家资料。
        for (int attempt = 1; ; attempt++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已取消皮肤下载");
            try {
                return fetcher.fetch(uri, limit);
            } catch (SocketTimeoutException | SocketException | UnknownHostException | EOFException | RetryableResponse e) {
                if (attempt >= MOJANG_ATTEMPTS || Thread.currentThread().isInterrupted()) throw e;
                try {
                    Thread.sleep(MOJANG_RETRY_DELAY_MS << (attempt - 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    var cancelled = new InterruptedIOException("已取消皮肤下载重试");
                    cancelled.initCause(interrupted);
                    throw cancelled;
                }
            }
        }
    }

    static UUID parseUuid(String value) {
        if (value == null || !UUID_TEXT.matcher(value).matches()) return null;
        if (value.length() == 32) {
            value = value.substring(0, 8) + '-' + value.substring(8, 12) + '-' + value.substring(12, 16)
                    + '-' + value.substring(16, 20) + '-' + value.substring(20);
        }
        return UUID.fromString(value);
    }

    private static String compact(UUID uuid) {
        return uuid.toString().replace("-", "");
    }

    private ArmSkin sample(Texture texture, Fetcher download) throws IOException {
        BufferedImage image = images.get(texture.uri());
        if (image == null) {
            image = decodePng(download.fetch(texture.uri(), MAX_PNG_BYTES));
            images.put(texture.uri(), image);
        }
        return ArmSkin.fromSkin(image, texture.slim());
    }

    private static Texture decodeTexture(String value) throws IOException {
        if (value == null || value.length() > MAX_PROFILE_BYTES) throw new IOException("皮肤属性不存在或过大");
        byte[] body;
        try {
            body = Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            throw new IOException("皮肤属性不是有效的 Base64", e);
        }
        JsonObject textures = object(json(body).get("textures"));
        JsonObject skin = textures == null ? null : object(textures.get("SKIN"));
        if (skin == null) throw new IOException("该账户没有自定义的皮肤纹理");
        String rawUrl = string(skin.get("url"));
        if (rawUrl == null) throw new IOException("皮肤属性没有有效的纹理 URL");
        URI url;
        try {
            url = URI.create(rawUrl);
        } catch (IllegalArgumentException e) {
            throw new IOException("皮肤纹理 URL 格式不正确", e);
        }
        // 正版以及 SkinsRestorer 的 MineSkin 皮肤使用同一 CDN；不访问属性里的任意站点。
        if (!("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme()))
                || !"textures.minecraft.net".equalsIgnoreCase(url.getHost()) || url.getPort() != -1
                || url.getRawUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null
                || url.getRawPath() == null || !TEXTURE_PATH.matcher(url.getRawPath()).matches()) {
            throw new IOException("皮肤纹理须来自 textures.minecraft.net");
        }
        JsonObject metadata = object(skin.get("metadata"));
        boolean slim = metadata != null && "slim".equals(string(metadata.get("model")));
        return new Texture(URI.create("https://textures.minecraft.net" + url.getRawPath()), slim);
    }

    private static JsonObject json(byte[] bytes) throws IOException {
        try {
            JsonObject object = object(JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)));
            if (object != null) return object;
        } catch (JsonParseException e) {
            throw new IOException("皮肤服务返回了无效 JSON", e);
        }
        throw new IOException("皮肤服务未返回 JSON 对象");
    }

    private static JsonObject object(JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                ? element.getAsString() : null;
    }

    private static BufferedImage decodePng(byte[] data) throws IOException {
        ImageReader reader = ImageIO.getImageReadersByFormatName("PNG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(input, true, true);
            if (!ArmPixels.validSize(reader.getWidth(0), reader.getHeight(0))) {
                throw new IOException("皮肤 PNG 必须是 64×64 或 64×32");
            }
            return reader.read(0);
        } finally {
            reader.dispose();
        }
    }

    private static byte[] fetch(URI uri, int limit) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setConnectTimeout(5_000);
        connection.setReadTimeout(5_000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", "VectorArmLab/1");
        try {
            int status = connection.getResponseCode();
            if (status == 204 || status == 404) throw new IOException(uri.getHost() + " 未找到玩家或皮肤");
            if (status == 429) throw new IOException(uri.getHost() + " 请求过于频繁，请稍后重试");
            if (status == 408 || (status >= 500 && status < 600)) {
                throw new RetryableResponse(uri.getHost() + " 返回 HTTP " + status);
            }
            if (status != 200) throw new IOException(uri.getHost() + " 返回 HTTP " + status);
            long length = connection.getContentLengthLong();
            if (length > limit) throw new IOException("皮肤服务响应过大");
            try (var input = connection.getInputStream()) {
                byte[] bytes = input.readNBytes(limit + 1);
                if (bytes.length > limit) throw new IOException("皮肤服务响应过大");
                if (length >= 0 && bytes.length < length) throw new EOFException("皮肤服务响应提前中断");
                return bytes;
            }
        } finally {
            connection.disconnect();
        }
    }

    private static final class RetryableResponse extends IOException {
        RetryableResponse(String message) {
            super(message);
        }
    }

    private static final class Cache<K, V> {
        private record Entry<V>(V value, long created) { }

        private final Map<K, Entry<V>> entries = new LinkedHashMap<>(16, 0.75f, true);
        private final int capacity;
        private final long ttl;

        Cache(int capacity, Duration ttl) {
            this.capacity = capacity;
            this.ttl = ttl.toNanos();
        }

        synchronized V get(K key) {
            Entry<V> entry = entries.get(key);
            if (entry == null) return null;
            if (System.nanoTime() - entry.created() < ttl) return entry.value();
            entries.remove(key);
            return null;
        }

        synchronized void put(K key, V value) {
            entries.put(key, new Entry<>(value, System.nanoTime()));
            if (entries.size() > capacity) entries.remove(entries.keySet().iterator().next());
        }
    }
}

package top.mrxiaom.hologram.vector.armlab.skin;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Optional;
import java.util.UUID;

/** 使用 SkinsRestorer 的公开存储 API，不依赖实现类或服务端玩家实体。 */
final class ArmSkinsRestorer {
    private static final String API = "net.skinsrestorer.api.";

    private ArmSkinsRestorer() { }

    static String property(ClassLoader loader, UUID uuid, String name, boolean onlineMode) throws IOException {
        try {
            var provider = Class.forName(API + "SkinsRestorerProvider", true, loader);
            var api = Class.forName(API + "SkinsRestorer", false, loader);
            var storageApi = Class.forName(API + "storage.PlayerStorage", false, loader);
            Object storage = api.getMethod("getPlayerStorage").invoke(provider.getMethod("get").invoke(null));
            // 已选皮肤优先。未手动选皮肤时，询问 SkinsRestorer 在加入时会使用哪张皮肤。
            Optional<?> skin = (Optional<?>) storageApi.getMethod("getSkinOfPlayer", UUID.class).invoke(storage, uuid);
            if (skin.isEmpty()) {
                skin = (Optional<?>) storageApi.getMethod("getSkinForPlayer", UUID.class, String.class, boolean.class)
                        .invoke(storage, uuid, name, onlineMode);
            }
            if (skin.isEmpty()) throw new IOException("SkinsRestorer 没有为该玩家返回皮肤");
            var property = Class.forName(API + "property.SkinProperty", false, loader);
            return (String) property.getMethod("getValue").invoke(skin.get());
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            String message = cause.getMessage();
            throw new IOException("SkinsRestorer API 调用失败" + (message == null ? "" : "：" + message), cause);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            throw new IOException("需要提供公开 PlayerStorage API 的 SkinsRestorer 15.x 或更新版本", e);
        }
    }
}

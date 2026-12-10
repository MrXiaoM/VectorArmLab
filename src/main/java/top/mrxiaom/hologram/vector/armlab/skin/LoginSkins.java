package top.mrxiaom.hologram.vector.armlab.skin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import top.mrxiaom.hologram.vector.armlab.config.LabConfig.SkinSource;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** 按登录预取并缓存左右臂色表；展示仅从缓存读取。 */
public final class LoginSkins implements Listener, AutoCloseable {
    private final Logger logger;
    private final Supplier<SkinSource> source;
    private final ArmSkinService skins;
    private final ArmSkin steve = ArmSkin.loadSteve();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), task -> {
                Thread thread = new Thread(task, "VectorArmLab-skin");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<UUID, LoginSkin> logins = new HashMap<>();
    private volatile boolean closed;

    public LoginSkins(Logger logger, Supplier<SkinSource> source, ArmSkinService skins) {
        this.logger = logger;
        this.source = source;
        this.skins = skins;
    }

    /** 读取当前连接的缓存，不触发下载。 */
    public synchronized ArmSkin current(Player player) {
        var login = logins.get(player.getUniqueId());
        return login != null && login.player == player ? login.pixels : steve;
    }

    private static final class LoginSkin {
        final Player player;
        ArmSkin pixels;
        Future<?> future;

        LoginSkin(Player player, ArmSkin steve) {
            this.player = player;
            this.pixels = steve;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        prefetch(event.getPlayer());
    }

    public synchronized void prefetch(Player player) {
        if (closed || !player.isOnline()) return;
        UUID id = player.getUniqueId();
        var previous = logins.get(id);
        if (previous != null && previous.player == player) return;
        if (previous != null) cancel(previous);
        var login = new LoginSkin(player, steve);
        logins.put(id, login);
        var sr = source.get() == SkinSource.SKINSRESTORER ? Bukkit.getPluginManager().getPlugin("SkinsRestorer") : null;
        var loader = sr != null && sr.isEnabled() ? sr.getClass().getClassLoader() : null;
        String name = player.getName();
        boolean onlineMode = Bukkit.getOnlineMode();
        try {
            login.future = workers.submit(() -> fetch(id, name, onlineMode, loader, login));
        } catch (RejectedExecutionException e) {
            logger.fine("皮肤下载队列已满；本次登录使用 Steve 手臂：" + id);
        }
    }

    private void fetch(UUID id, String name, boolean onlineMode, ClassLoader loader, LoginSkin login) {
        ArmSkin pixels = null;
        try {
            pixels = loader == null ? skins.fromMojang(onlineMode ? id : null, name)
                    : skins.fromProperty(ArmSkinsRestorer.property(loader, id, name, onlineMode));
        } catch (IOException | RuntimeException e) {
            if (!closed && !Thread.currentThread().isInterrupted()) {
                logger.log(Level.FINE, "皮肤预取失败；保留 Steve 手臂：" + id, e);
            }
        }
        if (!Thread.currentThread().isInterrupted()) finishSkin(id, login, pixels);
    }

    private synchronized void finishSkin(UUID id, LoginSkin login, ArmSkin pixels) {
        // 后台线程只发布缓存，不访问玩家 API，也不覆盖退出或重登后的缓存。
        if (closed || logins.get(id) != login) return;
        login.future = null;
        if (pixels != null) login.pixels = pixels;
    }

    @EventHandler
    public synchronized void onQuit(PlayerQuitEvent event) {
        var player = event.getPlayer();
        UUID id = player.getUniqueId();
        var login = logins.get(id);
        if (login != null && login.player == player) {
            logins.remove(id);
            cancel(login);
        }
    }

    private void cancel(LoginSkin login) {
        Future<?> future = login.future;
        login.future = null;
        if (future != null) {
            future.cancel(true);
            if (future instanceof Runnable task) workers.remove(task);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        for (var login : logins.values()) cancel(login);
        logins.clear();
        workers.shutdownNow();
    }
}

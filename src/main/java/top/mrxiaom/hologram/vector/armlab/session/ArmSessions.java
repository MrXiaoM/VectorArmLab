package top.mrxiaom.hologram.vector.armlab.session;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MainHand;
import org.bukkit.plugin.java.JavaPlugin;
import top.mrxiaom.hologram.vector.armlab.action.ArmAction;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionContext;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionProvider;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionProvider.Trigger;
import top.mrxiaom.hologram.vector.armlab.display.ArmDisplay;
import top.mrxiaom.hologram.vector.armlab.item.ArmBlocker;
import top.mrxiaom.hologram.vector.armlab.scheduler.PlayerTasks;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels.Side;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;
import top.mrxiaom.hologram.vector.displays.api.IRunTask;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Level;

/** 每个玩家一条区域任务、一个活动展示。选择动作、输入和终止都在同一实例锁下。 */
public final class ArmSessions implements Listener, AutoCloseable {
    private final JavaPlugin plugin;
    private final PlayerTasks tasks;
    private final Function<Player, ArmSkin> skins;
    private final Map<String, ArmActionProvider> providers = new LinkedHashMap<>();
    private final Map<UUID, View> viewers = new HashMap<>();
    private boolean closed;

    private static final class View {
        final Player player;
        IRunTask task;
        Active active;
        ItemStack hidden;
        int retry;
        int equipDelay;
        // 显式选择的方向和诊断皮肤保留到下一次选择、隐藏或重置。
        Selection selection;

        View(Player player) { this.player = player; }
    }

    private record Selection(ArmActionProvider provider, Side side, ArmSkin fixedSkin) { }

    private static final class Active {
        final Selection selection;
        final ArmActionContext context;
        final ArmAction action;
        final ItemStack original;
        final int slot;
        final MainHand hand;
        ArmSkin skin;
        int remaining;

        Active(Selection selection, ArmActionContext context, ArmAction action) {
            this.selection = selection;
            this.context = context;
            this.action = action;
            original = context.heldItem();
            slot = context.player().getInventory().getHeldItemSlot();
            hand = context.player().getMainHand();
            skin = context.skin();
        }

        boolean current(Player player) {
            var inventory = player.getInventory();
            return remaining == 0 && slot == inventory.getHeldItemSlot() && hand == player.getMainHand()
                    && original.equals(inventory.getItemInMainHand());
        }
    }

    public ArmSessions(JavaPlugin plugin, PlayerTasks tasks, Function<Player, ArmSkin> skins) {
        this.plugin = plugin;
        this.tasks = tasks;
        this.skins = skins;
    }

    /** 在插件启用时注册，生命周期与本插件一致。 */
    public synchronized void register(ArmActionProvider provider) {
        if (closed) throw new IllegalStateException("会话已关闭");
        String id = provider.id();
        if (id == null || id.isBlank() || providers.putIfAbsent(id, provider) != null) {
            throw new IllegalArgumentException("空或重复的动作 ID：" + id);
        }
        if (provider instanceof Listener listener) plugin.getServer().getPluginManager().registerEvents(listener, plugin);
    }

    public synchronized List<ArmActionProvider> providers() { return List.copyOf(providers.values()); }

    public synchronized void watch(Player player) {
        if (closed || !player.isOnline()) return;
        var id = player.getUniqueId();
        var old = viewers.get(id);
        if (old != null && old.player != player) discard(old, false);
        var view = viewers.computeIfAbsent(id, ignored -> new View(player));
        if (view.task == null) view.task = tasks.everyTick(player, () -> tick(view));
    }

    private View viewOf(Player player) {
        var view = viewers.get(player.getUniqueId());
        return view != null && view.player == player ? view : null;
    }

    public boolean start(Player player, String id) { return start(player, id, null, null); }

    /** 空方向/皮肤表示跟随玩家；显式启动先校验再接管，失败不打断当前有效动作。 */
    public synchronized boolean start(Player player, String id, Side side, ArmSkin fixedSkin) {
        var provider = providers.get(id);
        if (closed || provider == null || !player.isOnline()) return false;
        watch(player);
        var view = viewOf(player);
        if (view == null) return false;
        try {
            var reason = blocked(player);
            if (reason == null) reason = unsupportedReason();
            if (reason != null) { player.sendMessage(reason); return false; }
            var item = player.getInventory().getItemInMainHand();
            if (!provider.matches(item)) return false;
            var selection = new Selection(provider, side, fixedSkin);
            if (!activate(view, selection, item, false)) return false;
            view.selection = provider.trigger() == Trigger.SWAP ? null : selection;
            return true;
        } catch (RuntimeException e) {
            failed(view, e);
            return false;
        }
    }

    private boolean activate(View view, Selection choice, ItemStack item, boolean automatic) {
        Player player = view.player;
        if (choice.provider().trigger() == Trigger.SWAP && ready(view)
                && view.active.selection.provider() == choice.provider()) return false;
        String reason = choice.provider().blocked(player);
        if (reason != null) {
            if (!automatic) player.sendMessage(reason);
            return false;
        }
        var side = choice.side() != null ? choice.side() : player.getMainHand() == MainHand.LEFT ? Side.LEFT : Side.RIGHT;
        var skin = choice.fixedSkin() != null ? choice.fixedSkin() : skins.apply(player);
        var context = new ArmActionContext(player, item, side, skin, new ArmDisplay(), automatic);
        var action = choice.provider().create(context);
        if (action == null) return false;
        stop(view, true);
        view.hidden = null;
        view.retry = 0;
        view.equipDelay = 0;
        view.active = new Active(choice, context, action);
        action.start();
        return true;
    }

    private synchronized void tick(View view) {
        var player = view.player;
        if (closed || viewOf(player) != view) return;
        if (!player.isOnline()) { discard(view, false); return; }
        try {
            if (view.equipDelay > 0) view.equipDelay--;
            if (view.retry > 0 && --view.retry > 0) return;
            var active = view.active;
            if (active != null) {
                if (blocked(player) != null) { stop(view, true); return; }
                // 一旦进入收纳，旧姿势不能再当成可用状态；快速切回同一格也要重新生成。
                if (active.remaining > 0) {
                    if (--active.remaining > 0) return;
                } else if (active.current(player)) {
                    if (active.selection.fixedSkin() == null) {
                        var latest = skins.apply(player);
                        if (latest != active.skin) {
                            active.action.skinChanged(latest);
                            active.skin = latest;
                        }
                    }
                    active.context.display().refreshAnchor(player);
                    if (!active.action.tick() && view.active == active) {
                        view.selection = null;
                        stop(view, true);
                    }
                    return;
                }
                stop(view, true);
            }
            var item = player.getInventory().getItemInMainHand();
            if (view.hidden != null && view.hidden.equals(item)) return;
            view.hidden = null;
            if (view.equipDelay > 0 || item.getType().isAir()) return;
            var choice = view.selection;
            if (choice == null || !choice.provider().matches(item)) {
                choice = match(Trigger.HELD, item);
            }
            if (choice == null || blocked(player) != null) return;
            if (unsupportedReason() != null) { view.retry = 20; return; }
            if (activate(view, choice, item, true)) view.selection = choice;
            else view.retry = 20;
        } catch (RuntimeException e) { failed(view, e); }
    }

    private Selection match(Trigger trigger, ItemStack item) {
        for (var provider : providers.values()) {
            if (provider.trigger() == trigger && provider.matches(item)) return new Selection(provider, null, null);
        }
        return null;
    }

    public synchronized void hide(Player player) {
        var view = viewOf(player);
        if (view == null) return;
        reset(view);
        view.hidden = player.getInventory().getItemInMainHand().clone();
    }

    public synchronized boolean swing(Player player) {
        var view = viewOf(player);
        if (!ready(view)) return false;
        try { return view.active.action.swing(); }
        catch (RuntimeException e) { failed(view, e); return false; }
    }

    /** 让提供器的命令访问对应的玩家实例，不需要另建静态玩家表。 */
    public synchronized boolean withActive(Player player, ArmActionProvider provider,
                                           java.util.function.Predicate<ArmAction> handler) {
        var view = viewOf(player);
        if (!ready(view) || view.active.selection.provider() != provider) return false;
        try { return handler.test(view.active.action); }
        catch (RuntimeException e) { failed(view, e); return false; }
    }

    private static boolean ready(View view) {
        return view != null && view.active != null && view.active.current(view.player) && blocked(view.player) == null;
    }

    private synchronized void input(Player player, Event event) {
        var view = viewOf(player);
        if (!ready(view)) return;
        try { view.active.action.input(event); }
        catch (RuntimeException e) { failed(view, e); }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public synchronized void onSwap(PlayerSwapHandItemsEvent event) {
        var player = event.getPlayer();
        var view = viewOf(player);
        if (view == null || blocked(player) != null) return;
        if (ready(view)) { input(player, event); return; }
        try {
            var item = player.getInventory().getItemInMainHand();
            var choice = match(Trigger.SWAP, item);
            if (choice == null || unsupportedReason() != null) return;
            if (activate(view, choice, item, false)) {
                view.selection = null;
                event.setCancelled(true);
            }
        } catch (RuntimeException e) { failed(view, e); }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void onHeld(PlayerItemHeldEvent event) {
        var view = viewOf(event.getPlayer());
        if (view == null || event.getNewSlot() == event.getPreviousSlot()) return;
        view.hidden = null;
        view.equipDelay = 3;
        var active = view.active;
        if (active == null || active.remaining > 0) return;
        try {
            active.remaining = active.action.stow();
            if (active.remaining <= 0 && view.active == active) stop(view, true);
        } catch (RuntimeException e) { failed(view, e); }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) { input(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntity(PlayerInteractEntityEvent event) { input(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEntityAt(PlayerInteractAtEntityEvent event) { input(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) input(player, event);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent event) { input(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent event) { input(event.getPlayer(), event); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) { watch(event.getPlayer()); }
    @EventHandler
    public synchronized void onQuit(PlayerQuitEvent event) {
        var view = viewOf(event.getPlayer());
        if (view != null) discard(view, false);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) { interrupt(event.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) { interrupt(event.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventory(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) interrupt(player);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) { interrupt(event.getEntity()); }
    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) { interrupt(event.getPlayer()); }
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) { interrupt(event.getPlayer()); }

    public synchronized void interrupt(Player player) {
        var view = viewOf(player);
        if (view != null && view.active != null) reset(view);
    }

    private static String blocked(Player player) {
        if (player.isDead() || player.isSleeping() || player.getGameMode() == GameMode.SPECTATOR) return "当前状态无法展示手臂。";
        if (!player.getInventory().getItemInOffHand().getType().isAir()) return "请清空副手后重试。";
        var type = player.getOpenInventory().getType();
        return type == InventoryType.CRAFTING || type == InventoryType.CREATIVE ? null : "请关闭容器后重试。";
    }

    public static String unsupportedReason() {
        var server = PacketEvents.getAPI().getServerManager().getVersion().toClientVersion();
        if (ComponentTypes.ITEM_MODEL.getId(server) < 0 || ComponentTypes.CUSTOM_MODEL_DATA_LISTS.getId(server) < 0) {
            return "当前 PacketEvents 不支持本版物品模型组件，请更新 PacketEvents";
        }
        if (!ArmBlocker.supported()) return "服务端 Bukkit API 不支持物品模型组件";
        return null;
    }

    private void failed(View view, RuntimeException error) {
        reset(view);
        view.retry = 20;
        view.hidden = view.player.getInventory().getItemInMainHand().clone();
        plugin.getLogger().log(Level.WARNING, "第一人称动作执行失败", error);
        view.player.sendMessage("手臂显示失败，请检查服务端日志与 PacketEvents 版本。");
    }

    private void reset(View view) {
        stop(view, true);
        view.selection = null;
        view.equipDelay = 0;
        view.hidden = null;
    }

    private void stop(View view, boolean connected) {
        var active = view.active;
        if (active == null) return;
        view.active = null;
        try { active.action.stop(connected); }
        catch (RuntimeException e) { plugin.getLogger().log(Level.WARNING, "清理动作状态失败", e); }
        finally {
            try { active.context.display().remove(view.player, connected); }
            catch (RuntimeException e) { plugin.getLogger().log(Level.FINE, "移除展示失败", e); }
        }
    }

    private void discard(View view, boolean connected) {
        viewers.remove(view.player.getUniqueId(), view);
        if (view.task != null) view.task.cancel();
        stop(view, connected);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        for (var view : List.copyOf(viewers.values())) discard(view, view.player.isOnline());
        for (var provider : providers.values()) {
            if (provider instanceof Listener listener) HandlerList.unregisterAll(listener);
            try { provider.close(); }
            catch (RuntimeException e) { plugin.getLogger().log(Level.WARNING, "关闭动作失败：" + provider.id(), e); }
        }
        providers.clear();
    }
}

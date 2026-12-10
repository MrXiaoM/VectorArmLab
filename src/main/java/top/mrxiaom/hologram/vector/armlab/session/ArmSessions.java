package top.mrxiaom.hologram.vector.armlab.session;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import org.bukkit.GameMode;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MainHand;
import org.bukkit.plugin.java.JavaPlugin;
import top.mrxiaom.hologram.vector.displays.api.IRunTask;
import top.mrxiaom.hologram.vector.armlab.animation.ArmPose;
import top.mrxiaom.hologram.vector.armlab.animation.RifleMotion;
import top.mrxiaom.hologram.vector.armlab.animation.RiflePose;
import top.mrxiaom.hologram.vector.armlab.display.ArmDisplay;
import top.mrxiaom.hologram.vector.armlab.display.RifleZoom;
import top.mrxiaom.hologram.vector.armlab.item.ArmBlocker;
import top.mrxiaom.hologram.vector.armlab.scheduler.PlayerTasks;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Level;

/** 管理每位观看者的预览状态、游戏输入和展示生命周期，不读取配置或下载皮肤。 */
public final class ArmSessions implements Listener, AutoCloseable {
    // 原版非持用物品每 4 个客户端 tick 重试；至少保留一刻，避免续期与计时任务同刻时退回腰射。
    static final int AIM_TIMEOUT_TICKS = 5;
    // 收起必须比拿出更快，给原版下一件物品的抬手留出时间。
    private static final int DRAW_DELAY = 3;
    private static final int RETRY_DELAY = 20;

    private final JavaPlugin plugin;
    private final PlayerTasks tasks;
    private final Function<Player, ArmSkin> playerSkin;
    private final RifleZoom rifleZoom = new RifleZoom();
    // Folia 上不同玩家的区域线程可以同时进入。包内对会话的修改统一在此实例锁下。
    private final Map<UUID, View> viewers = new HashMap<>();
    private boolean closed;

    public ArmSessions(JavaPlugin plugin, PlayerTasks tasks, Function<Player, ArmSkin> playerSkin) {
        this.plugin = plugin;
        this.tasks = tasks;
        this.playerSkin = playerSkin;
    }

    private static final class View {
        final Player player;
        ArmDisplay display;
        ArmSkin skin;
        boolean followsPlayerSkin;
        ArmPixels.Side side;
        RifleMotion rifle;
        User zoomUser;
        boolean toggleAim;
        boolean aimLatched;
        int aimPulseTicks;
        int stowTicks;
        int drawDelay;
        boolean drawPending;
        boolean rifleHidden;
        int retryDelay;
        IRunTask task;
        List<ArmPose.Keyframe> motion = List.of();
        int frameIndex;
        int frameTicks;

        View(Player player) {
            this.player = player;
        }
    }

    public synchronized void hide(Player player) {
        var view = viewOf(player);
        if (view == null) return;
        clearPreview(view);
        // 拿着同一件演示道具时不立即重建；换走道具后解除隐藏。
        view.rifleHidden = true;
    }

    public synchronized boolean swing(Player player) {
        var view = viewOf(player);
        if (closed || view == null || !readyToAnimate(view) || !canRender(player, view.rifle != null)) return false;
        if (view.rifle != null) playRifleFeedback(view);
        else playSwing(view);
        return true;
    }

    public synchronized boolean setToggleAim(Player player, boolean toggle) {
        var view = activeRifle(player);
        if (view == null) return false;
        if (view.toggleAim != toggle) {
            view.toggleAim = toggle;
            view.aimLatched = false;
            view.aimPulseTicks = 0;
            applyRifleFrame(view, riflePosture(view));
        }
        return true;
    }

    public synchronized void show(Player player, boolean rifle, ArmPixels.Side side, ArmSkin skin, boolean followsSkin) {
        if (closed) return;
        try {
            String blocked = previewBlocked(player, rifle);
            if (blocked != null) {
                player.sendMessage(blocked);
                return;
            }
        } catch (RuntimeException e) {
            player.sendMessage("无法读取手中道具的物品组件，请检查服务端日志。无需重复领取。");
            plugin.getLogger().log(Level.WARNING, "无法识别手臂演示道具", e);
            return;
        }
        var view = watchPlayer(player);
        view.rifleHidden = false;
        startPreview(view, rifle, side, skin, followsSkin);
    }

    private View viewOf(Player player) {
        var view = viewers.get(player.getUniqueId());
        return view != null && view.player == player ? view : null;
    }

    private void discardStaleView(Player player) {
        var view = viewers.get(player.getUniqueId());
        if (view != null && view.player != player) discardViewer(player.getUniqueId(), false);
    }

    private View watchPlayer(Player player) {
        discardStaleView(player);
        var view = viewers.computeIfAbsent(player.getUniqueId(), key -> new View(player));
        if (view.task == null) view.task = tasks.everyTick(player, () -> tick(view));
        return view;
    }

    public synchronized void watch(Player player) {
        if (!closed && player.isOnline()) watchPlayer(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        watch(event.getPlayer());
    }

    @EventHandler
    public synchronized void onQuit(PlayerQuitEvent event) {
        var player = event.getPlayer();
        if (viewOf(player) != null) discardViewer(player.getUniqueId(), false);
    }

    private void startPreview(View view, boolean rifle, ArmPixels.Side side, ArmSkin skin, boolean followsSkin) {
        var player = view.player;
        try {
            if ((view.rifle != null) != rifle) removeDisplay(view, true);
            boolean changedSide = view.side != side;
            if (rifle && (view.rifle == null || changedSide)) {
                view.rifle = new RifleMotion(side);
                var posture = riflePosture(view);
                if (readyToAnimate(view) && !applyRifleFrame(view,
                        posture != null ? posture : new RiflePose.Keyframe(view.rifle.idle(), 4))) return;
            } else if (!rifle) view.rifle = null;
            refreshSkin(view, skin, side);
            view.side = side;
            view.followsPlayerSkin = followsSkin;
            if (view.display == null) {
                view.drawDelay = 0;
                spawnDisplay(view, false);
            } else if (!rifle && changedSide) {
                view.motion = List.of();
                view.display.animate(player, new ArmPose.Keyframe(ArmPose.idle(side), 2));
            }
            player.sendMessage(rifle ? "双手演示已就绪：右键瞄准，左键上跳，F 换弹，Shift 护面。"
                    : "第一人称手臂已就绪。");
        } catch (RuntimeException e) {
            previewError(view, e);
        }
    }

    private void refreshSkin(View view, ArmSkin skin, ArmPixels.Side side) {
        if (view.display != null) {
            var primary = skin.arm(side);
            if (!primary.equals(view.skin.arm(view.side))) view.display.recolor(view.player, primary);
            if (view.rifle != null) {
                var support = skin.arm(opposite(side));
                if (!support.equals(view.skin.arm(opposite(view.side)))) view.display.recolor(view.player, 1, support);
            }
        }
        view.skin = skin;
    }

    private static ArmPixels.Side opposite(ArmPixels.Side side) {
        return side == ArmPixels.Side.RIGHT ? ArmPixels.Side.LEFT : ArmPixels.Side.RIGHT;
    }

    private static boolean canRender(Player player, boolean rifle) {
        return previewBlocked(player, rifle) == null;
    }

    private static String previewBlocked(Player player, boolean rifle) {
        if (player.getGameMode() == GameMode.SPECTATOR) return "旁观模式下无法启用第一人称手臂演示。";
        if (player.isSleeping() || player.isDead()) return "请先起床或重生，再启用第一人称手臂演示。";
        var inventory = player.getInventory();
        // 副手地图会走原版专用手臂渲染分支；实验要求空副手，避免原版内容叠在展示臂上。
        if (!inventory.getItemInOffHand().getType().isAir()) return "请清空副手后重试；不需要重新领取道具。";
        var item = inventory.getItemInMainHand();
        if (!rifle) return ArmBlocker.matches(item) ? null : "请在主手拿起 /varm give arm 发放的隐手纸张。";
        if (ArmBlocker.isRifleControl(item)) return null;
        return ArmBlocker.matchesRifle(item) ? "主手是可持用的旧版或定制道具。可用 /varm give rifle 升级原版实验道具。"
                : "请把演示纸张拿到主手；没有时才需要用 /varm give rifle 领取。";
    }

    private static boolean holdsRifle(ItemStack item) {
        return ArmBlocker.supportsRifleControl() && ArmBlocker.isRifleControl(item);
    }

    private void selectAutomaticRifle(View view) {
        int delay = view.drawDelay;
        removeDisplay(view, true);
        view.drawDelay = delay;
        view.side = view.player.getMainHand() == MainHand.LEFT ? ArmPixels.Side.LEFT : ArmPixels.Side.RIGHT;
        view.rifle = new RifleMotion(view.side);
        view.skin = playerSkin.apply(view.player);
        view.followsPlayerSkin = true;
    }

    private static RiflePose.Keyframe riflePosture(View view) {
        return riflePosture(view, view.player.isSneaking());
    }

    private static RiflePose.Keyframe riflePosture(View view, boolean sneaking) {
        boolean aim = view.toggleAim ? view.aimLatched : view.aimPulseTicks > 0;
        return view.rifle.posture(aim, sneaking);
    }

    private void aimPulse(View view) {
        if (view.toggleAim && view.aimPulseTicks == 0) view.aimLatched = !view.aimLatched;
        view.aimPulseTicks = AIM_TIMEOUT_TICKS;
        if (readyToAnimate(view)) applyRifleFrame(view, riflePosture(view));
    }

    public static String unsupportedReason() {
        var server = PacketEvents.getAPI().getServerManager().getVersion().toClientVersion();
        if (ComponentTypes.ITEM_MODEL.getId(server) < 0 || ComponentTypes.CUSTOM_MODEL_DATA_LISTS.getId(server) < 0) {
            return "当前 PacketEvents 不支持本版物品模型组件，请更新 PacketEvents";
        }
        if (!ArmBlocker.supported()) return "服务端 Bukkit API 不支持物品模型组件";
        return null;
    }

    private void spawnDisplay(View view, boolean draw) {
        view.display = new ArmDisplay(view.rifle != null);
        if (view.rifle == null) {
            view.display.spawn(view.player, view.skin.arm(view.side), view.side);
        } else {
            var start = draw ? RiflePose.stowed(view.side) : view.rifle.idle();
            view.display.spawnRifle(view.player, view.skin.arm(view.side), view.skin.arm(opposite(view.side)), start);
            if (draw) {
                // Display 首次 tick 才建立起始 RenderState；不能跟生成包一起发抬起关键帧。
                view.drawPending = true;
                view.drawDelay = Math.max(view.drawDelay, 2);
            }
        }
    }

    private void drawRifle(View view) {
        view.stowTicks = 0;
        view.drawPending = false;
        riflePosture(view);
        applyRifleFrame(view, new RiflePose.Keyframe(view.rifle.idle(), RifleMotion.DRAW_TICKS));
    }

    private synchronized void tick(View view) {
        Player player = view.player;
        if (closed || viewers.get(player.getUniqueId()) != view) return;
        if (!player.isOnline()) {
            discardViewer(player.getUniqueId(), false);
            return;
        }
        if (view.retryDelay > 0 && --view.retryDelay > 0) return;
        try {
            if (view.aimPulseTicks > 0) --view.aimPulseTicks;
            if (view.drawDelay > 0) --view.drawDelay;
            // 读取实际主手，而非仅靠快捷栏事件：进服时已拿着、拾取、拖入或插件修改物品均生效。
            var inventory = player.getInventory();
            var item = inventory.getItemInMainHand();
            boolean rifleHeld = holdsRifle(item);
            if (!rifleHeld) view.rifleHidden = false;
            if (view.side == null && (!rifleHeld || view.rifleHidden)) return;
            boolean canHold = !player.isDead() && !player.isSleeping() && player.getGameMode() != GameMode.SPECTATOR;
            boolean offHandEmpty = inventory.getItemInOffHand().getType().isAir();
            if (rifleHeld && !view.rifleHidden && view.rifle == null && canHold && offHandEmpty) {
                if (unsupportedReason() == null) selectAutomaticRifle(view);
                else if (view.side == null) view.retryDelay = RETRY_DELAY;
            }
            if (view.side == null) return;
            boolean available = canHold && offHandEmpty && (view.rifle != null ? rifleHeld : ArmBlocker.matches(item));
            if (available && view.followsPlayerSkin) {
                var current = playerSkin.apply(player);
                if (current != view.skin) refreshSkin(view, current, view.side);
            }
            if (view.stowTicks > 0) {
                if (available) {
                    if (view.drawDelay == 0) {
                        view.display.refreshAnchor(player);
                        drawRifle(view);
                    }
                } else if (!canHold || --view.stowTicks == 0) removeDisplay(view, true);
            } else if (!available) {
                if (view.display != null) removeDisplay(view, true);
            } else if (view.display == null) {
                if (view.drawDelay == 0) spawnDisplay(view, view.rifle != null);
            } else {
                view.display.refreshAnchor(player);
                if (view.drawPending) {
                    if (view.drawDelay == 0) drawRifle(view);
                } else if (view.rifle != null) {
                    var posture = riflePosture(view);
                    applyRifleFrame(view, posture != null ? posture : view.rifle.tick());
                } else if (!view.motion.isEmpty() && --view.frameTicks <= 0) nextFrame(view);
            }
        } catch (RuntimeException e) {
            previewError(view, e);
        }
    }

    private void previewError(View view, RuntimeException error) {
        clearPreview(view);
        view.rifleHidden = true;
        view.retryDelay = RETRY_DELAY;
        plugin.getLogger().log(Level.WARNING, "发送手臂展示包失败", error);
        view.player.sendMessage("手臂显示失败，请检查服务端日志与 PacketEvents 版本");
    }

    private void playSwing(View view) {
        if (!view.motion.isEmpty()) return; // 不叠加客户端发来的连续挥手；当前动作完成后再接下一次。
        try {
            view.motion = ArmPose.swing(view.side);
            view.frameIndex = 0;
            nextFrame(view);
        } catch (RuntimeException e) {
            previewError(view, e);
        }
    }

    private void nextFrame(View view) {
        if (view.frameIndex >= view.motion.size()) {
            view.motion = List.of();
            return;
        }
        var frame = view.motion.get(view.frameIndex++);
        view.display.animate(view.player, frame);
        view.frameTicks = frame.ticks();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public synchronized void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Player player = event.getPlayer();
        View view = viewOf(player);
        if (!closed && view != null && readyToAnimate(view) && canRender(player, view.rifle != null)) {
            // 展示只消费左键意图，不依赖服务端最后是否允许原版挥手。
            if (view.rifle != null) playRifleFeedback(view);
            else if (!event.isCancelled()) playSwing(view);
        }
    }

    private static boolean readyToAnimate(View view) {
        return view.display != null && view.stowTicks == 0 && !view.drawPending;
    }

    private View equippedRifle(Player player) {
        View view = viewOf(player);
        return !closed && view != null && view.rifle != null && canRender(player, true) ? view : null;
    }

    private View activeRifle(Player player) {
        var view = equippedRifle(player);
        return view != null && readyToAnimate(view) ? view : null;
    }

    private void playRifleFeedback(View view) {
        if (!view.rifle.canRecoil()) return; // 左键和挥手可能是同一次输入。
        // 复制示例时，可在这里检查本次是否允许触发；直接返回会同时跳过上跳和音效。
        if (!applyRifleFrame(view, view.rifle.recoil())) return;
        var origin = view.player.getEyeLocation();
        origin.add(origin.getDirection()); // 按视线方向从眼前一格播放，仅本人听到。
        view.player.playSound(origin, "minecraft:entity.zombie.attack_wooden_door", SoundCategory.PLAYERS, 1.8f, 2.0f);
    }

    private boolean applyRifleFrame(View view, RiflePose.Keyframe frame) {
        try {
            if (frame != null) view.display.animateRifle(view.player, frame);
            if (view.rifle.zooming()) {
                if (view.zoomUser == null) view.zoomUser = rifleZoom.enter(view.player);
            } else clearZoom(view, true);
            return true;
        } catch (RuntimeException e) {
            previewError(view, e);
            return false;
        }
    }

    private void clearZoom(View view, boolean connected) {
        var user = view.zoomUser;
        view.zoomUser = null;
        if (user != null) rifleZoom.leave(user, connected);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public synchronized void onRifleClick(PlayerInteractEvent event) {
        var view = equippedRifle(event.getPlayer());
        if (view == null) return;
        switch (event.getAction()) {
            case RIGHT_CLICK_AIR, RIGHT_CLICK_BLOCK -> {
                event.setUseInteractedBlock(Event.Result.DENY);
                event.setUseItemInHand(Event.Result.DENY);
                if (event.getHand() == EquipmentSlot.HAND) aimPulse(view);
            }
            case LEFT_CLICK_AIR, LEFT_CLICK_BLOCK -> {
                if (event.getAction() == Action.LEFT_CLICK_BLOCK) event.setCancelled(true);
                // 非实体点击通常先触发交互事件、后触发挥手；动作队列会吃掉同一次的第二个事件。
                if (event.getHand() == EquipmentSlot.HAND && readyToAnimate(view)) playRifleFeedback(view);
            }
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void onRifleSneak(PlayerToggleSneakEvent event) {
        if (event.isCancelled()) return;
        var view = activeRifle(event.getPlayer());
        // 事件发生时实体可能仍是上一姿态；用事件的新输入，不触碰独立的眼锚补偿。
        if (view != null) applyRifleFrame(view, riflePosture(view, event.isSneaking()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void onRifleHeld(PlayerItemHeldEvent event) {
        var player = event.getPlayer();
        var view = viewOf(player);
        if (closed || view == null || event.isCancelled() || event.getNewSlot() == event.getPreviousSlot()) return;
        var inventory = player.getInventory();
        try {
            if (holdsRifle(inventory.getItem(event.getNewSlot()))) {
                // 客户端先放下上一件原版物品，等到换手动画的低点附近才抬起展示套件。
                if (view.rifle == null || !readyToAnimate(view)) view.drawDelay = DRAW_DELAY;
            } else {
                view.rifleHidden = false;
                view.drawDelay = 0;
                if (view.rifle == null) return;
                view.aimPulseTicks = 0;
                view.aimLatched = false;
                if (view.drawPending) {
                    removeDisplay(view, true);
                } else if (readyToAnimate(view)) {
                    view.rifle.stop();
                    view.stowTicks = RifleMotion.STOW_TICKS + 1;
                    applyRifleFrame(view, new RiflePose.Keyframe(RiflePose.stowed(view.side), RifleMotion.STOW_TICKS));
                }
            }
        } catch (RuntimeException e) {
            previewError(view, e);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public synchronized void onRifleSwap(PlayerSwapHandItemsEvent event) {
        var view = equippedRifle(event.getPlayer());
        if (view == null) return;
        event.setCancelled(true);
        if (readyToAnimate(view)) applyRifleFrame(view, view.rifle.reload());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public synchronized void onRifleInteractEntity(PlayerInteractEntityEvent event) {
        var view = equippedRifle(event.getPlayer());
        if (view == null) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) aimPulse(view);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRifleInteractAtEntity(PlayerInteractAtEntityEvent event) {
        onRifleInteractEntity(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public synchronized void onRifleDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && equippedRifle(player) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRifleConsume(PlayerItemConsumeEvent event) {
        if (ArmBlocker.supported() && ArmBlocker.matchesRifle(event.getItem())) event.setCancelled(true);
    }

    private void removeDisplay(View view, boolean sendDestroy) {
        ArmDisplay display = view.display;
        view.display = null;
        view.stowTicks = 0;
        view.drawDelay = 0;
        view.drawPending = false;
        view.motion = List.of();
        view.aimPulseTicks = 0;
        view.aimLatched = false;
        if (view.rifle != null) view.rifle.stop();
        try {
            clearZoom(view, sendDestroy && view.player.isOnline());
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.FINE, "恢复客户端视野失败（连接可能已断开）", e);
        }
        if (display != null) {
            try {
                display.remove(view.player, sendDestroy);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.FINE, "移除客户端手臂预览失败（连接可能已断开）", e);
            }
        }
    }

    private void discardViewer(UUID uuid, boolean sendDestroy) {
        View view = viewers.remove(uuid);
        if (view != null) {
            if (view.task != null) view.task.cancel();
            removeDisplay(view, sendDestroy);
        }
    }

    private void clearPreview(View view) {
        removeDisplay(view, true);
        view.side = null;
        view.skin = null;
        view.rifle = null;
        view.followsPlayerSkin = false;
        view.toggleAim = false;
    }

    @EventHandler
    public synchronized void onWorldChange(PlayerChangedWorldEvent event) {
        var view = viewOf(event.getPlayer());
        if (view != null) clearPreview(view);
    }

    @EventHandler
    public synchronized void onRespawn(PlayerRespawnEvent event) {
        var view = viewOf(event.getPlayer());
        if (view != null) clearPreview(view);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        for (UUID uuid : List.copyOf(viewers.keySet())) discardViewer(uuid, true);
        rifleZoom.close();
    }
}

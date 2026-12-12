package top.mrxiaom.hologram.vector.armlab.example;

import com.github.retrooper.packetevents.protocol.player.User;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import top.mrxiaom.hologram.vector.armlab.action.ArmAction;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionContext;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionProvider;
import top.mrxiaom.hologram.vector.armlab.animation.ArmPose;
import top.mrxiaom.hologram.vector.armlab.animation.RifleMotion;
import top.mrxiaom.hologram.vector.armlab.animation.RiflePose;
import top.mrxiaom.hologram.vector.armlab.display.ArmDisplay;
import top.mrxiaom.hologram.vector.armlab.display.ArmDisplay.Part;
import top.mrxiaom.hologram.vector.armlab.display.RifleZoom;
import top.mrxiaom.hologram.vector.armlab.item.RifleItem;
import top.mrxiaom.hologram.vector.armlab.session.ArmSessions;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 自动展示示例。提供器持有共享的连接监听器，动作实例只保存本次演示的状态。 */
public final class RifleActionProvider implements ArmActionProvider, Listener {
    private static final List<String> MODES = List.of("hold", "toggle");
    private final RifleZoom zoom = new RifleZoom();
    private final Set<UUID> toggleUsers = ConcurrentHashMap.newKeySet();

    @Override public String id() { return "rifle"; }
    @Override public Trigger trigger() { return Trigger.HELD; }
    @Override public boolean matches(ItemStack item) {
        return RifleItem.supportsRifleControl() && RifleItem.isRifleControl(item);
    }
    @Override public ArmAction create(ArmActionContext context) { return new Preview(context); }
    @Override public void close() {
        toggleUsers.clear();
        zoom.close();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { toggleUsers.remove(event.getPlayer().getUniqueId()); }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (RifleItem.matchesRifle(event.getItem())) event.setCancelled(true);
    }

    @Override public List<String> help() {
        return List.of("/varm give rifle — 领取双手演示道具，主手拿起时自动展示",
                "/varm rifle [skin|test-classic|test-slim] — 选择双手演示的皮肤或诊断图案",
                "/varm aim <hold|toggle> — 切换瞄准方式");
    }

    @Override public List<String> complete(List<String> args) {
        if (args.size() == 1) return List.of("give", id(), "aim");
        if (args.size() != 2) return List.of();
        return switch (args.get(0)) {
            case "give" -> List.of(id());
            case "rifle" -> PreviewSkin.OPTIONS;
            case "aim" -> MODES;
            default -> List.of();
        };
    }

    @Override public boolean command(ArmSessions sessions, Player player, List<String> args) {
        if (args.get(0).equals("aim")) {
            if (args.size() != 2 || !MODES.contains(args.get(1))) player.sendMessage(help().get(2));
            else {
                boolean toggle = args.get(1).equals("toggle");
                if (!sessions.withActive(player, this, action -> ((Preview) action).setToggle(toggle))) {
                    player.sendMessage("请在主手拿起双手演示道具、清空副手，等展示就绪后重试。");
                } else player.sendMessage(toggle ? "瞄准模式：单击切换；长按不会重复切换。" : "瞄准模式：按住瞄准，松手后归位。");
            }
            return true;
        }
        boolean give = args.equals(List.of("give", id()));
        if (!give && !args.get(0).equals(id())) return false;
        var skin = args.size() > 1 ? args.get(1) : "skin";
        var reason = ArmSessions.unsupportedReason();
        var held = player.getInventory().getItemInMainHand();
        if (reason != null) player.sendMessage(reason);
        else if (!RifleItem.supportsRifleControl()) player.sendMessage("当前服务端 API 无法识别演示道具的持用组件。");
        else if (give) RifleItem.give(player, player.getServer().getLogger());
        else if (args.size() > 2 || !PreviewSkin.OPTIONS.contains(skin)) player.sendMessage(help().get(1));
        else if (!matches(held)) player.sendMessage(RifleItem.matchesRifle(held)
                ? "主手为旧版或定制道具。可用 /varm give rifle 升级原版实验道具。" : "请在主手拿起 /varm give rifle 发放的演示道具。");
        else if (sessions.start(player, id(), null, PreviewSkin.pattern(skin))) player.sendMessage("双手演示已就绪。");
        return true;
    }

    private final class Preview implements ArmAction {
        private static final int AIM_TIMEOUT_TICKS = 5;
        private final ArmActionContext context;
        private final RifleMotion motion;
        private User zoomUser;
        private boolean toggleAim;
        private boolean aimLatched;
        private int pulse;
        private int warmup;

        Preview(ArmActionContext context) {
            this.context = context;
            motion = new RifleMotion(context.side());
            toggleAim = toggleUsers.contains(context.player().getUniqueId());
        }

        @Override public void start() {
            var pose = context.automatic() ? RiflePose.stowed(context.side()) : motion.idle();
            var skin = context.skin();
            context.display().spawn(context.player(), List.of(
                    Part.arm(skin.arm(context.side()), pose.primary(), pose.armScale()),
                    Part.arm(skin.arm(context.opposite()), pose.support(), pose.armScale()),
                    Part.item(ArmDisplay.modelItem("vectordisplays:arm_rifle_body"), pose.body(), pose.propScale()),
                    Part.item(ArmDisplay.modelItem("vectordisplays:arm_rifle_mag"), pose.magazine(), pose.propScale())));
            // 等客户端建立生成帧的 RenderState 再发送变换。
            if (context.automatic()) warmup = 2;
        }

        @Override public void skinChanged(ArmSkin skin) {
            context.display().recolorArm(context.player(), 0, skin.arm(context.side()));
            context.display().recolorArm(context.player(), 1, skin.arm(context.opposite()));
        }

        @Override public boolean tick() {
            if (pulse > 0) pulse--;
            if (warmup > 0) {
                if (--warmup == 0) {
                    posture(context.player().isSneaking());
                    apply(new RiflePose.Keyframe(motion.idle(), RifleMotion.DRAW_TICKS));
                }
            } else {
                var frame = posture(context.player().isSneaking());
                apply(frame == null ? motion.tick() : frame);
            }
            return true;
        }

        private RiflePose.Keyframe posture(boolean sneaking) {
            return motion.posture(toggleAim ? aimLatched : pulse > 0, sneaking);
        }

        private void aimPulse() {
            if (toggleAim && pulse == 0) aimLatched = !aimLatched;
            pulse = AIM_TIMEOUT_TICKS;
            if (warmup == 0) apply(posture(context.player().isSneaking()));
        }

        boolean setToggle(boolean toggle) {
            if (warmup > 0) return false;
            if (toggleAim != toggle) {
                var uuid = context.player().getUniqueId();
                if (toggle) toggleUsers.add(uuid);
                else toggleUsers.remove(uuid);
                toggleAim = toggle;
                aimLatched = false;
                pulse = 0;
                apply(posture(context.player().isSneaking()));
            }
            return true;
        }

        @Override public void input(Event event) {
            if (event instanceof PlayerSwapHandItemsEvent swap) {
                swap.setCancelled(true);
                if (warmup == 0) apply(motion.reload());
            } else if (event instanceof PlayerToggleSneakEvent sneak) {
                if (warmup == 0) apply(posture(sneak.isSneaking()));
            } else if (event instanceof PlayerAnimationEvent animation) {
                if (animation.getAnimationType() == PlayerAnimationType.ARM_SWING) swing();
            } else if (event instanceof EntityDamageByEntityEvent damage) {
                damage.setCancelled(true);
            } else if (event instanceof PlayerInteractEntityEvent interact) {
                interact.setCancelled(true);
                if (interact.getHand() == EquipmentSlot.HAND) aimPulse();
            } else if (event instanceof PlayerInteractEvent click) {
                switch (click.getAction()) {
                    case RIGHT_CLICK_AIR, RIGHT_CLICK_BLOCK -> {
                        click.setUseInteractedBlock(Event.Result.DENY);
                        click.setUseItemInHand(Event.Result.DENY);
                        if (click.getHand() == EquipmentSlot.HAND) aimPulse();
                    }
                    case LEFT_CLICK_AIR, LEFT_CLICK_BLOCK -> {
                        if (click.getAction() == Action.LEFT_CLICK_BLOCK) click.setCancelled(true);
                        if (click.getHand() == EquipmentSlot.HAND) swing();
                    }
                    default -> { }
                }
            }
        }

        @Override public boolean swing() {
            if (warmup > 0) return false;
            if (!motion.canRecoil()) return true;
            apply(motion.recoil());
            var player = context.player();
            var origin = player.getEyeLocation();
            player.playSound(origin.add(origin.getDirection()), "minecraft:entity.zombie.attack_wooden_door",
                    SoundCategory.PLAYERS, 1.8f, 2.0f);
            return true;
        }

        private void apply(RiflePose.Keyframe frame) {
            var player = context.player();
            if (frame != null) {
                var p = frame.pose();
                var parts = List.of(p.primary(), p.support(), p.body(), p.magazine());
                for (int i = 0; i < parts.size(); i++) {
                    context.display().animate(player, i, new ArmPose.Keyframe(parts.get(i), frame.ticks()),
                            i < 2 ? p.armScale() : p.propScale());
                }
            }
            if (motion.zooming()) {
                if (zoomUser == null) zoomUser = zoom.enter(player);
            } else clearZoom(true);
        }

        private void clearZoom(boolean connected) {
            var user = zoomUser;
            zoomUser = null;
            if (user != null) zoom.leave(user, connected);
        }

        @Override public int stow() {
            if (warmup > 0) return 0;
            motion.stop();
            apply(new RiflePose.Keyframe(RiflePose.stowed(context.side()), RifleMotion.STOW_TICKS));
            return RifleMotion.STOW_TICKS + 1;
        }

        @Override public void stop(boolean connected) {
            motion.stop();
            clearZoom(connected);
        }
    }
}

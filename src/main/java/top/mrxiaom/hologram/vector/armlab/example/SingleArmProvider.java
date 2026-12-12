package top.mrxiaom.hologram.vector.armlab.example;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.inventory.ItemStack;
import top.mrxiaom.hologram.vector.armlab.action.ArmAction;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionContext;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionProvider;
import top.mrxiaom.hologram.vector.armlab.animation.ArmPose;
import top.mrxiaom.hologram.vector.armlab.display.ArmDisplay.Part;
import top.mrxiaom.hologram.vector.armlab.item.ArmBlocker;
import top.mrxiaom.hologram.vector.armlab.session.ArmSessions;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;

import java.util.ArrayDeque;
import java.util.List;

/** 手动启动、单部件的最小示例。 */
public final class SingleArmProvider implements ArmActionProvider {
    private static final List<String> SIDES = List.of("main", "left", "right");

    @Override public String id() { return "arm"; }
    @Override public boolean matches(ItemStack item) { return ArmBlocker.supported() && ArmBlocker.matches(item); }

    @Override public List<String> help() {
        return List.of("/varm give arm — 领取隐手纸张", "/varm show [main|right|left] [skin|test-classic|test-slim] — 显示单臂");
    }

    @Override public List<String> complete(List<String> args) {
        if (args.size() == 1) return List.of("give", "show");
        if (args.size() == 2 && args.get(0).equals("give")) return List.of(id());
        if (!args.get(0).equals("show")) return List.of();
        return args.size() == 2 ? SIDES : args.size() == 3 ? PreviewSkin.OPTIONS : List.of();
    }

    @Override public boolean command(ArmSessions sessions, Player player, List<String> args) {
        boolean give = args.equals(List.of("give", id()));
        if (!give && !args.get(0).equals("show")) return false;
        var side = args.size() > 1 ? args.get(1) : "main";
        var skin = args.size() > 2 ? args.get(2) : "skin";
        var reason = ArmSessions.unsupportedReason();
        if (reason != null) player.sendMessage(reason);
        else if (give) ArmBlocker.give(player, player.getServer().getLogger());
        else if (args.size() > 3 || !SIDES.contains(side) || !PreviewSkin.OPTIONS.contains(skin)) player.sendMessage(help().get(1));
        else if (!matches(player.getInventory().getItemInMainHand())) player.sendMessage("请在主手拿起 /varm give arm 发放的隐手纸张。");
        else {
            var chosen = switch (side) {
                case "left" -> ArmPixels.Side.LEFT;
                case "right" -> ArmPixels.Side.RIGHT;
                default -> null;
            };
            if (sessions.start(player, id(), chosen, PreviewSkin.pattern(skin))) player.sendMessage("第一人称手臂已就绪。");
        }
        return true;
    }

    @Override public ArmAction create(ArmActionContext context) {
        return new ArmAction() {
            private final ArrayDeque<ArmPose.Keyframe> frames = new ArrayDeque<>();
            private int ticks;

            @Override public void start() {
                context.display().spawn(context.player(), List.of(Part.arm(context.skin().arm(context.side()),
                        ArmPose.idle(context.side()), ArmPose.SCALE)));
            }

            @Override public void skinChanged(ArmSkin skin) {
                context.display().recolorArm(context.player(), 0, skin.arm(context.side()));
            }

            @Override public void input(Event event) {
                if (event instanceof PlayerAnimationEvent swing && !swing.isCancelled()
                        && swing.getAnimationType() == PlayerAnimationType.ARM_SWING) swing();
            }

            @Override public boolean swing() {
                if (ticks == 0) {
                    frames.addAll(ArmPose.swing(context.side()));
                    advance();
                }
                return true;
            }

            @Override public boolean tick() {
                if (ticks > 0 && --ticks == 0) advance();
                return true;
            }

            private void advance() {
                if (frames.isEmpty()) return;
                var frame = frames.remove();
                context.display().animate(context.player(), 0, frame);
                ticks = frame.ticks();
            }
        };
    }
}
